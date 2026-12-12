package io.github.mangi.eta.mean.editor

import org.junit.Assert.*
import org.junit.Test

class BreathTest {
    @Test fun stableDuringTypingAndWhenMotionDisabled() {
        assertEquals(1f, breathAt(-310L, 1900, true), 0f)
        assertEquals(1f, breathAt(950L, 1900, false), 0f)
    }
    @Test fun continuousAcrossRefreshRatesAndCycleBoundaries() {
        assertEquals(1f, breathAt(0, 1900, true), 0f)
        assertEquals(0f, breathAt(950, 1900, true), .0001f)
        for (hz in listOf(60, 90, 120)) {
            var last = 1f
            for (frame in 1..hz * 8) {
                val time = frame * 1000L / hz
                val pulse = breathAt(time, 1900, true)
                assertTrue(pulse in 0f..1f)
                assertTrue(kotlin.math.abs(last - pulse) < .03f)
                assertEquals(pulse, breathAt(time + 1900, 1900, true), .0001f)
                last = pulse
            }
        }
    }
}
