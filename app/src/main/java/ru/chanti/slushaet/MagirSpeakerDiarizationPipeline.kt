package ru.chanti.slushaet

import com.k2fsa.sherpa.onnx.WaveReader
import java.io.Closeable
import java.io.File

/**
 * Processes one five-minute WAV part at a time while retaining a single identity
 * matcher for the complete game session. This avoids loading a multi-hour game
 * into one giant FloatArray and prevents per-part speaker numbering resets.
 */
class MagirSpeakerDiarizationPipeline @JvmOverloads constructor(
    private val segmentationModel: File,
    private val embeddingModel: File,
    numThreads: Int = 2,
    private val clusterThreshold: Float = 0.5f,
    identityThreshold: Float = 0.5f,
    identityAmbiguityMargin: Float = 0.06f,
    private val onCheckpoint: (() -> Unit)? = null
) : Closeable {
    private var diarizer: SherpaSpeakerDiarizer? = null
    private var embeddings: SherpaSpeakerEmbeddingEngine? = null
    private var currentThreads = 0
    init { setThreads(numThreads) }
    fun setThreads(threads: Int) {
        if(currentThreads==threads && diarizer!=null && embeddings!=null)return
        // Release old models before allocating new ones. Fixed reference vectors remain.
        close()
        try {
            diarizer=SherpaSpeakerDiarizer(segmentationModel,embeddingModel,threads,clusterThreshold)
            embeddings=SherpaSpeakerEmbeddingEngine(embeddingModel,threads,onCheckpoint=onCheckpoint)
            currentThreads=threads
        } catch(e: Throwable) { close(); throw e }
    }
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
            requireNotNull(embeddings).extractReference(wave.samples)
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
        val embeddings = requireNotNull(this.embeddings)
        embeddings.beginPart()
        onStage?.invoke("разделение речи Sherpa")
        val localTurns = requireNotNull(diarizer).process(samples)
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
        val matcher=fixed
        if(matcher!=null){
            onStage?.invoke("повторная проверка коротких реплик")
            for((id,turns) in localTurns.groupBy{it.speakerId}){
                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                if(resolved[id]!="unknown"&&resolved.containsKey(id))continue
                val short=embeddings.extractShortEvidence(samples,turns,localTurns)
                // Require independent agreement if the first pass had contradictory evidence.
                val first=vectorsByLocalSpeaker[id].orEmpty()
                val combined=matcher.assign(first+short)
                if(combined!=null){resolved[id]=combined;matched.add(combined)}
            }
        }
        val labels=localTurns.map{resolved[it.speakerId]?:"unknown"}.toMutableList()
        if(matcher!=null){
            // Bounded extra inference per five-minute part, longest clean unknown turns first.
            val retry=localTurns.indices.filter{labels[it]=="unknown"&&
                embeddings.eligibleTurn(samples,localTurns[it],localTurns)}
                .sortedByDescending{localTurns[it].endMs-localTurns[it].startMs}.take(24)
            for(i in retry){
                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                val evidence=embeddings.extractTurnEvidence(samples,localTurns[i],localTurns)
                val id=matcher.assign(evidence)
                if(id!=null){labels[i]=id;matched.add(id)}
            }
            // Context may fill a brief gap only between independently matched turns
            // of the SAME original acoustic cluster with no competing local speaker.
            val snapshot=labels.toList()
            for(i in localTurns.indices){
                val t=localTurns[i]
                if(snapshot[i]!="unknown"||i==0||i==localTurns.lastIndex||
                    t.endMs-t.startMs>1500L)continue
                val before=localTurns[i-1];val after=localTurns[i+1]
                val id=snapshot[i-1]
                if(id=="unknown"||id!=snapshot[i+1]||
                    before.speakerId!=t.speakerId||after.speakerId!=t.speakerId||
                    t.startMs-before.endMs !in 0L..1500L ||
                    after.startMs-t.endMs !in 0L..1500L)continue
                if(localTurns.any{it.speakerId!=t.speakerId&&
                    it.startMs<after.endMs&&it.endMs>before.startMs})continue
                labels[i]=id
            }
        }
        return localTurns.mapIndexed { i,turn -> turn.copy(speakerId=labels[i]) }
    }

    override fun close() {
        val e=embeddings; val d=diarizer
        embeddings=null;diarizer=null;currentThreads=0
        try { e?.close() } finally { d?.close() }
    }
}
