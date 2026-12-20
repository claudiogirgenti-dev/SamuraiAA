package com.samurai1988.aa.sensors

import com.samurai1988.aa.data.TelemetrySnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class TelemetryMathTest {
    @Test fun flatPhoneIsZero() {
        val (roll, pitch) = TelemetryMath.angles(0f, 0f, 9.81f)
        assertEquals(0f, roll, 0.01f)
        assertEquals(0f, pitch, 0.01f)
    }

    @Test fun tiltUsesRightAndForwardAxes() {
        val (roll, pitch) = TelemetryMath.angles(-4.905f, 0f, 8.496f)
        assertEquals(30f, roll, 0.1f)
        assertEquals(0f, pitch, 0.1f)
        val (roll2, pitch2) = TelemetryMath.angles(0f, 4.905f, 8.496f)
        assertEquals(0f, roll2, 0.1f)
        assertEquals(30f, pitch2, 0.1f)
    }

    @Test fun gpsFiltersNoiseAndJumps() {
        assertEquals(TelemetryMath.Movement.STATIONARY, TelemetryMath.movement(4f, 2.0, 10f))
        assertEquals(TelemetryMath.Movement.MOVED, TelemetryMath.movement(10f, 2.0, 10f))
        assertEquals(TelemetryMath.Movement.JUMP, TelemetryMath.movement(500f, 1.0, 10f))
        assertEquals(TelemetryMath.Movement.JUMP, TelemetryMath.movement(10f, 0.0, 10f))
    }

    @Test fun compassSectorsAreCentered() {
        assertEquals("N", TelemetrySnapshot(headingDeg = 22f).cardinal())
        assertEquals("NE", TelemetrySnapshot(headingDeg = 23f).cardinal())
        assertEquals("N", TelemetrySnapshot(headingDeg = 359f).cardinal())
    }
}
