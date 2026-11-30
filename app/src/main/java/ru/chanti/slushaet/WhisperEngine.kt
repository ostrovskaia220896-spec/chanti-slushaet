package ru.chanti.slushaet

import android.content.Context
import dev.ffmpegkit.whisper.Whisper
import dev.ffmpegkit.whisper.WhisperConfig
import dev.ffmpegkit.whisper.WhisperModel
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileWriter
import java.io.FileOutputStream
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Runs Whisper.cpp offline; one model loaded for all five-minute session fragments. */
class WhisperEngine(private val ctx: Context, private val path: String) : AutoCloseable {
    private var model: WhisperModel? = null
    // Keep the choice constant during a session; quality/model settings are unchanged.
    val threads: Int = ctx.getSharedPreferences("magir_performance", Context.MODE_PRIVATE)
        .getInt("whisper_threads", 6).coerceIn(4, 6)

    fun open() = runBlocking {
        model = Whisper.loadModel(ctx, path)
    }

    fun transcribe(wav: File, target: File, timedTarget: File, offsetSeconds: Double) = runBlocking {
        val m = model ?: throw IllegalStateException("Whisper model not loaded")
        val result = Whisper.transcribe(
            m, wav.absolutePath,
            WhisperConfig(language = "ru", translate = false, threads = threads)
        )
        val spans = JSONArray()
        val untimed = JSONArray()
        val untimedFlags = JSONArray()
        val candidates = result.segments.filter { it.text.isNotBlank() }
        val repeated = WhisperRepetitionGuard.detect(candidates.map {
            WhisperRepetitionGuard.Segment(it.startMs.toLong(), it.endMs.toLong(), it.text)
        })
        var candidateIndex = 0
        FileWriter(target, false).use { file ->
            if (candidates.isEmpty()) {
                if (result.text.isNotBlank()) {
                    file.write(format(offsetSeconds, result.text))
                    untimed.put(result.text)
                    val flags = JSONArray()
                    if (WhisperRepetitionGuard.hasInternalLoop(result.text))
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
        // The source TXT is deliberately kept verbatim. Quality flags are metadata only.
        // Local times are relative to the audio part; offset is accumulated session audio time.
        val data = JSONObject().put("schema", 1)
            .put("offsetMs", Math.round(offsetSeconds * 1000.0))
            .put("segments", spans).put("untimedText", untimed)
            .put("untimedQualityFlags", untimedFlags)
            .put("suspectedRepetitionSegments", repeated.count { it })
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
