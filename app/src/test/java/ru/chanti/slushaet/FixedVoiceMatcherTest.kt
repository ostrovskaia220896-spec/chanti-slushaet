package ru.chanti.slushaet

import org.junit.Assert.*
import org.junit.Test

class FixedVoiceMatcherTest {
    private val a=floatArrayOf(1f,0f,0f)
    private val b=floatArrayOf(0f,1f,0f)
    private val c=floatArrayOf(0f,0f,1f)
    private val m=FixedVoiceMatcher(listOf(listOf(a,a),listOf(b,b),listOf(c,c)))
    @Test fun fixedNames(){assertEquals("profile_1",m.assign(listOf(a,a)));assertEquals("profile_3",m.assign(listOf(c)))}
    @Test fun ambiguous(){assertNull(m.assign(listOf(floatArrayOf(1f,1f,0f))))}
    @Test fun conflicting(){assertNull(m.assign(listOf(a,b)))}
    @Test fun noInventedIdentity(){assertNull(m.assign(listOf(floatArrayOf(-1f,-1f,-1f))))}
    @Test fun missing(){assertNull(m.assign(emptyList()))}
}
