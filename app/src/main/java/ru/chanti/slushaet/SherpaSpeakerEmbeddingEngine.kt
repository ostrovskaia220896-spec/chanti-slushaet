package ru.chanti.slushaet

import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import java.io.Closeable
import java.io.File

/**
 * Extracts several clean voice embeddings for each local diarization cluster.
 * The caller keeps one SpeakerIdentityMatcher for the whole session, so local
 * speaker_00 labels can be reconciled between five-minute audio parts.
 */
class SherpaSpeakerEmbeddingEngine(
    modelFile: File,
    numThreads: Int = 2,
    private val minTurnMs: Long = 1200L,
    private val maxEmbeddingsPerSpeaker: Int = 6,
    private val maxSecondsPerEmbedding: Int = 6,
    private val onCheckpoint: (() -> Unit)? = null
) : Closeable {
    private val extractor: SpeakerEmbeddingExtractor
    private val turnCache = HashMap<Pair<Int,Int>, FloatArray?>()
    fun beginPart() { turnCache.clear() }
    private fun computeRange(samples: FloatArray,start: Int,end: Int): FloatArray? {
        val key=start to end
        if(turnCache.containsKey(key))return turnCache[key]
        return compute(samples.copyOfRange(start,end)).also { turnCache[key]=it }
    }
    fun eligibleTurn(samples: FloatArray,turn: DetectedSpeakerTurn,all: List<DetectedSpeakerTurn>): Boolean =
        turn.endMs-turn.startMs>=1000L && turn.startMs>=0 &&
            turn.endMs<=samples.size/16L && !overlapsAnotherSpeaker(turn,all)

    init {
        require(modelFile.isFile && modelFile.length() > 0L) { "Speaker embedding model is missing" }
        require(numThreads in 1..8)
        require(minTurnMs >= 1000L)
        require(maxEmbeddingsPerSpeaker in 1..8)
        require(maxSecondsPerEmbedding in 2..10)
        extractor = SpeakerEmbeddingExtractor(
            config = SpeakerEmbeddingExtractorConfig(
                model = modelFile.absolutePath,
                numThreads = numThreads,
                debug = false,
                provider = "cpu"
            )
        )
    }

    fun extractByLocalSpeaker(
        samples: FloatArray,
        turns: List<DetectedSpeakerTurn>
    ): Map<String, List<FloatArray>> {
        require(samples.isNotEmpty())
        val sampleCount = samples.size
        val grouped = turns.groupBy { it.speakerId }
        val result = linkedMapOf<String, List<FloatArray>>()
        for ((speakerId, candidates) in grouped) {
            val clean = candidates
                .filter { turn ->
                    turn.endMs - turn.startMs >= minTurnMs &&
                        turn.startMs >= 0L &&
                        turn.endMs <= sampleCount / 16L &&
                        !overlapsAnotherSpeaker(turn, turns)
                }
                .sortedByDescending { it.endMs - it.startMs }
                .take(maxEmbeddingsPerSpeaker)

            val vectors = mutableListOf<FloatArray>()
            for (turn in clean) {
                val start = (turn.startMs * 16L).toInt().coerceIn(0, sampleCount)
                val maxEnd = start + maxSecondsPerEmbedding * 16000
                val end = (turn.endMs * 16L).toInt().coerceIn(start, minOf(sampleCount, maxEnd))
                if (end - start < 16000) continue
                computeRange(samples,start,end)?.let { vectors.add(it) }
            }
            result[speakerId] = vectors
        }
        return result
    }

    // Recover evidence from brief, non-overlapping speech of the same local cluster.
    // Concatenate only speech intervals, not the intervening silence or another voice.
    fun extractShortEvidence(samples: FloatArray, turns: List<DetectedSpeakerTurn>,
                             all: List<DetectedSpeakerTurn>): List<FloatArray> {
        val clean=turns.filter { it.endMs-it.startMs>=350L &&
            it.startMs>=0 && it.endMs<=samples.size/16L &&
            !overlapsAnotherSpeaker(it,all) }.sortedBy { it.startMs }
        val vectors=mutableListOf<FloatArray>()
        val buffer=FloatArray(48000)
        var used=0
        for(turn in clean){
            val start=(turn.startMs*16).toInt()
            val end=(turn.endMs*16).toInt()
            var pos=start
            while(pos<end && vectors.size<6){
                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                val n=minOf(end-pos,buffer.size-used)
                samples.copyInto(buffer,used,pos,pos+n)
                used+=n;pos+=n
                if(used==buffer.size){
                    compute(buffer.copyOf())?.let { vectors.add(it) }
                    used=0
                }
            }
            if(vectors.size>=6)break
        }
        if(used>=16000&&vectors.size<6)compute(buffer.copyOf(used))?.let { vectors.add(it) }
        return vectors
    }

    fun extractTurnEvidence(samples: FloatArray, turn: DetectedSpeakerTurn,
                            all: List<DetectedSpeakerTurn>): List<FloatArray> {
        if(!eligibleTurn(samples,turn,all))return emptyList()
        val start=(turn.startMs*16).toInt()
        val end=minOf((turn.endMs*16).toInt(),start+64000)
        return listOfNotNull(computeRange(samples,start,end))
    }

    private fun compute(samples: FloatArray): FloatArray? {
        if(Thread.currentThread().isInterrupted)throw InterruptedException()
        onCheckpoint?.invoke()
        val stream: OnlineStream = extractor.createStream()
        try {
            stream.acceptWaveform(samples, 16000)
            stream.inputFinished()
            if (!extractor.isReady(stream)) return null
            return extractor.compute(stream).takeIf { it.isNotEmpty() && it.all { x -> x.isFinite() } }
        } finally { stream.release() }
    }

    // Multiple windows capture variation in delivery. Avoid near-silent windows.
    fun extractReference(samples: FloatArray): List<FloatArray> {
        val size = 64000
        val windows = (0..maxOf(0, samples.size-size) step 48000).mapNotNull { start ->
            if (start+size>samples.size) null else {
                val chunk=samples.copyOfRange(start,start+size)
                var active=0
                for (frame in 0 until 200) {
                    var energy=0.0
                    for (i in frame*320 until (frame+1)*320) energy+=chunk[i].toDouble()*chunk[i]
                    if (energy/320>0.00001) active++
                }
                if(active>=60) Pair(start,active) else null
            }
        }
        if(windows.isEmpty())return emptyList()
        val stride=maxOf(1, (windows.size+15)/16)
        return windows.filterIndexed { index,_ -> index%stride==0 }.mapNotNull {
            compute(samples.copyOfRange(it.first,it.first+size))
        }
    }

    private fun overlapsAnotherSpeaker(
        turn: DetectedSpeakerTurn,
        all: List<DetectedSpeakerTurn>
    ): Boolean = all.any { other ->
        other.speakerId != turn.speakerId &&
            other.startMs < turn.endMs && turn.startMs < other.endMs
    }

    override fun close() {
        extractor.release()
    }
}
