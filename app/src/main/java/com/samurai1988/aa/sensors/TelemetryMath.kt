package com.samurai1988.aa.sensors

import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt

internal object TelemetryMath {
    enum class Movement { STATIONARY, MOVED, JUMP }

    /** Telefono piano, schermo in alto, lato superiore rivolto verso il muso del veicolo. */
    fun angles(x: Float, y: Float, z: Float): Pair<Float, Float> {
        val dx = x.toDouble()
        val dy = y.toDouble()
        val dz = z.toDouble()
        return Math.toDegrees(atan2(-dx, dz)).toFloat() to
            Math.toDegrees(atan2(dy, sqrt(dx * dx + dz * dz))).toFloat()
    }

    fun movement(distanceM: Float, seconds: Double, accuracyM: Float): Movement {
        if (seconds <= 0.0 || distanceM / seconds > 65.0) return Movement.JUMP
        return if (distanceM >= max(3f, accuracyM * 0.5f)) Movement.MOVED else Movement.STATIONARY
    }
}
