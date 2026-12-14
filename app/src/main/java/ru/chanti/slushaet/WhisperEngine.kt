package ru.chanti.slushaet

import android.content.Context
import dev.ffmpegkit.whisper.Whisper
import dev.ffmpegkit.whisper.WhisperConfig
import dev.ffmpegkit.whisper.WhisperModel
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileWriter
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.function.Consumer
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Runs Whisper.cpp offline; one model loaded for all five-minute session fragments. */
class WhisperEngine(private val ctx: Context, private val path: String) : AutoCloseable {
    private var model: WhisperModel? = null
    // User choice is a ceiling. Adapt between native calls, not during inference.
    private val configuredThreads: Int = ctx.getSharedPreferences("magir_performance", Context.MODE_PRIVATE)
        .getInt("whisper_threads", 6).coerceIn(2, 6)
    var threads: Int = configuredThreads
        private set
    fun adaptThreads(): Int {
        threads = ProcessingTelemetry.recommendedThreads(configuredThreads,
            ProcessingTelemetry.temperature(ctx), ProcessingTelemetry.thermal(ctx))
        return threads
    }

    fun open() = runBlocking {
        model = Whisper.loadModel(ctx, path)
    }

    private data class Pass(val segments: List<WhisperRepetitionGuard.Segment>, val text: String)
    private fun flags(pass: Pass): BooleanArray = WhisperRepetitionGuard.detect(pass.segments)
    private fun suspicious(pass: Pass): Boolean =
        flags(pass).any { it } || (pass.segments.isEmpty() && WhisperRepetitionGuard.hasInternalLoop(pass.text))
    private fun asJson(pass: Pass): JSONObject {
        val spans = JSONArray()
        for (seg in pass.segments) spans.put(JSONObject().put("startMs", seg.startMs)
            .put("endMs", seg.endMs).put("text", seg.text))
        return JSONObject().put("segments", spans).put("text", pass.text)
    }

    /** The converter produces canonical 44-byte 16kHz mono PCM WAV files. */
    private fun slice(source: File, startMs: Long, endMs: Long): File {
        val result = File.createTempFile("whisper-retry-", ".wav", source.parentFile)
        try {
            RandomAccessFile(source, "r").use { input ->
                val header = ByteArray(44)
                input.readFully(header)
                val from = startMs * 32L
                val count = minOf((endMs - startMs) * 32L, input.length() - 44L - from)
                require(count > 0L && count <= Int.MAX_VALUE - 36L && count % 2L == 0L)
                RandomAccessFile(result, "rw").use { output ->
                    output.write(header)
                    output.seek(4); output.writeInt(Integer.reverseBytes((count + 36L).toInt()))
                    output.seek(40); output.writeInt(Integer.reverseBytes(count.toInt()))
                    input.seek(44L + from)
                    val buffer = ByteArray(65536)
                    var left = count
                    while (left > 0L) {
                        val n = minOf(left, buffer.size.toLong()).toInt()
                        input.readFully(buffer, 0, n); output.write(buffer, 0, n); left -= n
                    }
                }
            }
            return result
        } catch (e: Exception) {
            result.delete(); throw e
        }
    }

    @JvmOverloads
    fun transcribe(wav: File, target: File, timedTarget: File, offsetSeconds: Double,
                   checkpoint: Callable<Int>? = null, onRetry: Consumer<String>? = null) = runBlocking {
        val m = model ?: throw IllegalStateException("Whisper model not loaded")
        suspend fun recognize(file: File): Pass {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val n = checkpoint?.call() ?: adaptThreads()
            val result = Whisper.transcribe(m, file.absolutePath,
                WhisperConfig(language = "ru", translate = false, threads = n))
            return Pass(result.segments.filter { it.text.isNotBlank() }.map {
                WhisperRepetitionGuard.Segment(it.startMs.toLong(), it.endMs.toLong(), it.text)
            }, result.text)
        }
        val original = recognize(wav)
        var selected = original
        var retryState = "not_needed"
        var retryDiagnostic: Pass? = null
        if (suspicious(original)) {
            retryState = "unresolved"
            try {
                // A bounded second pass resets Whisper context at each minute.
                // Two seconds of overlap on each side protects words near a cut.
                val duration = (wav.length() - 44L) / 32L
                val combined = mutableListOf<WhisperRepetitionGuard.Segment>()
                val originalFlags = flags(original)
                var coreStart = 0L
                while (coreStart < duration) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val coreEnd = minOf(duration, coreStart + 60_000L)
                    // Do not rerun already clean minutes of a five-minute fragment.
                    if (!WhisperRepetitionGuard.needsRetryWindow(original.segments, originalFlags, coreStart, coreEnd)) {
                        coreStart = coreEnd; continue
                    }
                    val from = maxOf(0L, coreStart - 2_000L)
                    val to = minOf(duration, coreEnd + 2_000L)
                    onRetry?.accept("Повторная проверка Whisper: ${coreStart / 1000}–${coreEnd / 1000} с")
                    val clip = slice(wav, from, to)
                    try {
                        val pass = recognize(clip)
                        for (seg in pass.segments) {
                            if (seg.startMs < 0L || seg.endMs <= seg.startMs) continue
                            val start = (from + seg.startMs).coerceIn(from, to)
                            val end = (from + seg.endMs).coerceIn(from, to)
                            val mid = start + (end - start) / 2L
                            if (end > start && mid >= coreStart && mid < coreEnd)
                                combined.add(WhisperRepetitionGuard.Segment(start, end, seg.text))
                        }
                    } finally { clip.delete() }
                    coreStart = coreEnd
                }
                val retry = Pass(combined.sortedBy { it.startMs }, combined.joinToString(" ") { it.text })
                retryDiagnostic = retry
                // Retain original speech outside suspect time ranges. If a
                // retry lacks adequate speech coverage, keep the warning.
                if (original.segments.isNotEmpty()) {
                    val merged = WhisperRepetitionGuard.mergeRetry(original.segments, retry.segments)
                    if (merged != original.segments) {
                        selected = Pass(merged, merged.joinToString(" ") { it.text })
                        retryState = if (suspicious(selected)) "partial_candidate" else "recovered_candidate"
                    }
                }
                // An untimed first pass cannot be safely aligned. Keep it
                // flagged and retain the alternative in diagnostic metadata.
            } catch (e: InterruptedException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                retryState = "retry_failed_" + e.javaClass.simpleName
            }
        }
        val spans = JSONArray()
        val untimed = JSONArray()
        val untimedFlags = JSONArray()
        val candidates = selected.segments
        val repeated = flags(selected)
        var candidateIndex = 0
        FileWriter(target, false).use { file ->
            if (candidates.isEmpty()) {
                if (selected.text.isNotBlank()) {
                    file.write(format(offsetSeconds, selected.text))
                    untimed.put(selected.text)
                    val flags = JSONArray()
                    if (WhisperRepetitionGuard.hasInternalLoop(selected.text))
                        flags.put(WhisperRepetitionGuard.FLAG_REPETITION_LOOP)
                    untimedFlags.put(flags)
                }
            } else {
                for (segment in candidates) {
                    val sec = offsetSeconds + (segment.startMs / 1000.0)
                    file.write(format(sec, segment.text))
                    val start = segment.startMs.toLong()
                    val end = segment.endMs.toLong()
                    if (start >= 0 && end > start) {
                        val item = JSONObject().put("startMs", start).put("endMs", end)
                            .put("text", segment.text)
                        if (repeated[candidateIndex])
                            item.put("qualityFlags", JSONArray().put(
                                WhisperRepetitionGuard.FLAG_REPETITION_LOOP
                            ))
                        spans.put(item)
                    } else {
                        untimed.put(segment.text)
                        val flags = JSONArray()
                        if (WhisperRepetitionGuard.hasInternalLoop(segment.text))
                            flags.put(WhisperRepetitionGuard.FLAG_REPETITION_LOOP)
                        untimedFlags.put(flags)
                    }
                    candidateIndex++
                }
            }
        }
        // The chosen pass stays verbatim; preserve the first pass and any retry for audit.
        // Local times are relative to the audio part; offset is accumulated session audio time.
        val data = JSONObject().put("schema", 1)
            .put("offsetMs", Math.round(offsetSeconds * 1000.0))
            .put("modelFile", File(path).name)
            .put("segments", spans).put("untimedText", untimed)
            .put("untimedQualityFlags", untimedFlags)
            .put("suspectedRepetitionSegments", repeated.count { it })
            .put("retryState", retryState)
        if (retryState != "not_needed") data.put("initialRecognition", asJson(original))
        retryDiagnostic?.let { data.put("retryRecognition", asJson(it)) }
        FileOutputStream(timedTarget, false).use {
            it.write(data.toString().toByteArray(Charsets.UTF_8))
            it.fd.sync()
        }
    }

    private fun format(seconds: Double, text: String): String {
        val t = seconds.toLong().coerceAtLeast(0L)
        return String.format(
            Locale.US, "[%02d:%02d:%02d] %s\n",
            t / 3600, (t / 60) % 60, t % 60,
            text.trim().replace(Regex("[\r\n]+"), " ")
        )
    }

    override fun close() {
        model?.let { Whisper.releaseModel(it) }
        model = null
    }
}
