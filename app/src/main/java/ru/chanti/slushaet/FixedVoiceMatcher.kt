package ru.chanti.slushaet

import kotlin.math.sqrt

/** Closed set of three explicitly supplied references; never invents a fourth identity.
 * Scores are provisional similarity thresholds, not calibrated probabilities. */
class FixedVoiceMatcher(references: List<List<FloatArray>>,
                        private val threshold: Float = 0.45f,
                        private val margin: Float = 0.07f) {
    private fun unit(v:FloatArray):FloatArray? {
        if(v.isEmpty()||v.any{!it.isFinite()})return null
        val n=sqrt(v.sumOf{it.toDouble()*it})
        return if(n>1e-9) FloatArray(v.size){(v[it]/n).toFloat()} else null
    }
    private val refs=references.map{list->list.mapNotNull{unit(it)}}
    init {
        require(refs.size==3&&refs.all{it.size>=2}){"Для каждого голоса нужны минимум два пригодных отрывка"}
        require(refs.flatten().map{it.size}.distinct().size==1){"Несовместимые голосовые признаки"}
    }
    private fun score(v:FloatArray,r:List<FloatArray>):Float {
        return r.map { x ->
            if(x.size!=v.size) -1f else v.indices.sumOf{v[it].toDouble()*x[it]}.toFloat()
        }.sortedDescending().take(3).average().toFloat()
    }
    fun assign(vectors:List<FloatArray>):String? {
        val usable=vectors.mapNotNull{unit(it)}.filter{it.size==refs[0][0].size}
        if(usable.isEmpty())return null
        val votes=IntArray(3)
        for(v in usable){
            val ranked=(0..2).map{it to score(v,refs[it])}.sortedByDescending{it.second}
            if(ranked[0].second>=threshold&&ranked[0].second-ranked[1].second>=margin)
                votes[ranked[0].first]++
        }
        val best=votes.indices.maxByOrNull{votes[it]}?:return null
        if(votes[best]*2<=usable.size)return null
        return "profile_"+(best+1)
    }
}
