package com.samurai1988.aa.data

data class TrailPoint(
    val lat: Double,
    val lng: Double,
    val altM: Float,
    val speedKmh: Float,
    val timestampMs: Long,
    val newSegment: Boolean = false
)

data class RouteStats(
    val distanceKm: Float = 0f,
    val durationSec: Long = 0L,
    val avgSpeedKmh: Float = 0f,
    val maxSpeedKmh: Float = 0f,
    val minAltM: Float = 0f,
    val maxAltM: Float = 0f,
    val gainM: Float = 0f,
    val lossM: Float = 0f,
    val maxGradePct: Float = 0f
)

data class ExternalNavInfo(
    val active: Boolean = false,
    val title: String = "",
    val text: String = ""
)

data class TelemetrySnapshot(
    val rollDeg: Float = 0f,
    val pitchDeg: Float = 0f,
    val speedKmh: Float = 0f,
    val altitudeM: Float = 0f,
    val headingDeg: Float = 0f,
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    val accuracyM: Float = -1f,
    val odometerKm: Double = 0.0,
    val tripAKm: Double = 0.0,
    val maxLeftRoll: Float = 0f,
    val maxRightRoll: Float = 0f,
    val maxClimbPitch: Float = 0f,
    val maxDescentPitch: Float = 0f,
    val recording: Boolean = false,
    val hasGpsFix: Boolean = false,
    val hasHeading: Boolean = false,
    val sensorAvailable: Boolean = false,
    val gpsStatus: String = "GPS in attesa",
    val recordingStatus: String = "",
    val trailCount: Long = 0,
    val rollOffset: Float = 0f,
    val pitchOffset: Float = 0f,
    val trail: List<TrailPoint> = emptyList(),
    val stats: RouteStats = RouteStats(),
    val externalNav: ExternalNavInfo = ExternalNavInfo()
) {
    fun cardinal(): String {
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")
        val norm = ((headingDeg % 360f) + 360f) % 360f
        return dirs[(((norm + 22.5f) / 45f).toInt()) % 8]
    }
}
