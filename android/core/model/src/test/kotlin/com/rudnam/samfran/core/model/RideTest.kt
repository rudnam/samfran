package com.rudnam.samfran.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RideTest {
    @Test fun paceSlowsFarAway() {
        assertEquals(Pace.Far, Pace.of(20_000f, 800f))
        assertEquals(Pace.Near, Pace.of(5_000f, 800f))
        assertEquals(Pace.Close, Pace.of(3_000f, 800f))
        assertEquals(Pace.Close, Pace.of(-1f, 800f))
    }

    @Test fun roughFixesAreSkipped() {
        assertTrue(Pace.usable(30f, 800f))
        assertTrue(Pace.usable(null, 800f))
        assertFalse(Pace.usable(2_500f, 800f))
        assertTrue(Pace.usable(2_500f, 3_000f))
    }

    @Test fun onlyEarphonesPlay() {
        assertTrue(AudioDevice("a", "Buds", announced = true).playsSound)
        assertFalse(AudioDevice("b", "Car", announced = false).playsSound)
        assertFalse(AudioDevice("c", "QCY", announced = null).playsSound)
        assertTrue(AudioDevice("c", "QCY", announced = null).unsure)
        assertTrue(AudioDevice("c", "QCY", announced = null, earphones = true).playsSound)
        assertFalse(AudioDevice("a", "Buds", announced = true, earphones = false).playsSound)
    }
}
