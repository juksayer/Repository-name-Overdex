package com.example.overdex.battle.replay

import com.example.overdex.battle.audio.DepartureMoveSoundMatcher
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class ReplayShieldCounterTest {
    @Test fun removesOnlyTheAlignedCryFromScratchAudio() {
        val random = Random(42)
        val cry = ShortArray(9600) { random.nextInt(-6000,6000).toShort() }
        val other = ShortArray(16000) { random.nextInt(-800,800).toShort() }
        val start = 1370
        val mix = other.copyOf().also { out ->
            for (i in cry.indices) out[start+i] = (cry[i] + other[start+i]).toShort()
        }
        val original = mix.copyOf()
        val residual = requireNotNull(DepartureMoveSoundMatcher.residual(mix,cry,start))
        assertArrayEquals(original, mix)
        assertArrayEquals(other.copyOfRange(0,start),residual.copyOfRange(0,start))
        val rms = kotlin.math.sqrt(cry.indices.map { i ->
            val err = (residual[start+i] - other[start+i]).toDouble()
            err*err
        }.average())
        assertTrue("residual RMS error $rms", rms < 40)
        assertNull(DepartureMoveSoundMatcher.residual(mix,cry,start+3))
        assertNull(DepartureMoveSoundMatcher.residual(other,cry,start))
        assertArrayEquals(ShortArray(cry.size), DepartureMoveSoundMatcher.residual(cry,cry,0))
    }
}
