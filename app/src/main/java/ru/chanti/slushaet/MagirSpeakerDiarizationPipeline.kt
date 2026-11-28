package ru.chanti.slushaet

import com.k2fsa.sherpa.onnx.WaveReader
import java.io.Closeable
import java.io.File

/**
 * Processes one five-minute WAV part at a time while retaining a single identity
 * matcher for the complete game session. This avoids loading a multi-hour game
 * into one giant FloatArray and prevents per-part speaker numbering resets.
 */
class MagirSpeakerDiarizationPipeline(
    segmentationModel: File,
    embeddingModel: File,
    numThreads: Int = 2,
    clusterThreshold: Float = 0.5f,
    identityThreshold: Float = 0.5f,
    identityAmbiguityMargin: Float = 0.06f
) : Closeable {
    private val diarizer = SherpaSpeakerDiarizer(
        segmentationModel, embeddingModel, numThreads, clusterThreshold
    )
    private val embeddings = SherpaSpeakerEmbeddingEngine(
        embeddingModel, numThreads
    )
    private val identities = SpeakerIdentityMatcher(
        identityThreshold, identityAmbiguityMargin
    )

    private var fixed: FixedVoiceMatcher? = null
    private val matched = mutableSetOf<String>()
    val speakerCount: Int get() = if(fixed!=null)matched.size else identities.speakerCount

    fun configureProfiles(wavFiles: Array<File>) {
        require(wavFiles.size==3)
        val references=wavFiles.map { wav ->
            val wave=WaveReader.readWave(wav.absolutePath)
            require(wave.sampleRate==16000)
            embeddings.extractReference(wave.samples)
        }
        fixed=FixedVoiceMatcher(references)
    }

    @JvmOverloads
    fun processPart(wavFile: File, onStage: ((String) -> Unit)? = null): List<DetectedSpeakerTurn> {
        require(wavFile.isFile && wavFile.length() > 44L) { "Part WAV is missing or empty" }
        onStage?.invoke("чтение WAV")
        val wave = WaveReader.readWave(wavFile.absolutePath)
        require(wave.sampleRate == 16000) { "Expected 16 kHz mono WAV" }
        val samples = wave.samples
        onStage?.invoke("разделение речи Sherpa")
        val localTurns = diarizer.process(samples)
        onStage?.invoke("вычисление голосовых признаков")
        val vectorsByLocalSpeaker = embeddings.extractByLocalSpeaker(samples, localTurns)
        onStage?.invoke("сопоставление голосов между частями")
        val resolved = HashMap<String, String>()
        for ((localSpeaker, vectors) in vectorsByLocalSpeaker) {
            val matcher=fixed
            val id=if(matcher!=null) matcher.assign(vectors) else identities.assign(vectors).speakerId
            if(id!=null)matched.add(id)
            resolved[localSpeaker] = id ?: "unknown"
        }
        return localTurns.map { turn ->
            DetectedSpeakerTurn(
                startMs = turn.startMs,
                endMs = turn.endMs,
                speakerId = resolved[turn.speakerId] ?: "unknown",
                confidence = turn.confidence
            )
        }
    }

    override fun close() {
        try {
            embeddings.close()
        } finally {
            diarizer.close()
        }
    }
}
