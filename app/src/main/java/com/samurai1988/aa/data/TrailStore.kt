package com.samurai1988.aa.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.location.Location
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.time.Instant
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Database locale: tutte le operazioni, inclusa l'esportazione, sono serializzate fuori dal main thread. */
class TrailStore(private val context: Context, databaseName: String = "trails.db") : SQLiteOpenHelper(context, databaseName, null, 1) {
    data class Snapshot(val preview: List<TrailPoint>, val count: Long, val stats: RouteStats)

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var previous: TrailPoint? = null
    private var stats = RouteStats()
    private var count = 0L
    private var preview = emptyList<TrailPoint>()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE points (id INTEGER PRIMARY KEY AUTOINCREMENT, lat REAL NOT NULL, lon REAL NOT NULL, alt REAL NOT NULL, speed REAL NOT NULL, time INTEGER NOT NULL, segment INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE totals (id INTEGER PRIMARY KEY CHECK(id=1), distance REAL, duration INTEGER, maxspeed REAL, minalt REAL, maxalt REAL, gain REAL, loss REAL, grade REAL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun load(callback: (Result<Snapshot>) -> Unit) = execute(callback) {
        val db = readableDatabase
        db.rawQuery("SELECT distance,duration,maxspeed,minalt,maxalt,gain,loss,grade FROM totals WHERE id=1", null).use { c ->
            if (c.moveToFirst()) {
                val distance = c.getFloat(0)
                val duration = c.getLong(1)
                stats = RouteStats(distance, duration, if (duration > 0) distance * 3600f / duration else 0f,
                    c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5), c.getFloat(6), c.getFloat(7))
            }
        }
        db.rawQuery("SELECT COUNT(*) FROM points", null).use { c -> if (c.moveToFirst()) count = c.getLong(0) }
        val points = mutableListOf<TrailPoint>()
        db.rawQuery("SELECT lat,lon,alt,speed,time,segment FROM points ORDER BY id DESC LIMIT 300", null).use { c ->
            while (c.moveToNext()) points.add(readPoint(c))
        }
        preview = points.asReversed()
        previous = preview.lastOrNull()
        snapshot()
    }

    fun append(point: TrailPoint, callback: (Result<Snapshot>) -> Unit) = execute(callback) {
        val prev = previous
        val first = count == 0L
        var distance = stats.distanceKm
        var duration = stats.durationSec
        var gain = stats.gainM
        var loss = stats.lossM
        var grade = stats.maxGradePct
        if (prev != null && !point.newSegment) {
            val result = FloatArray(1)
            Location.distanceBetween(prev.lat, prev.lng, point.lat, point.lng, result)
            val segment = result[0]
            val delta = point.altM - prev.altM
            distance += segment / 1000f
            duration += max(0L, (point.timestampMs - prev.timestampMs) / 1000L)
            if (delta > 0) gain += delta else loss += abs(delta)
            if (segment >= 10f) {
                val candidate = abs(delta) / segment * 100f
                if (candidate < 80f) grade = max(grade, candidate)
            }
        }
        val next = RouteStats(distance, duration, if (duration > 0) distance * 3600f / duration else 0f,
            max(stats.maxSpeedKmh, point.speedKmh), if (first) point.altM else min(stats.minAltM, point.altM),
            if (first) point.altM else max(stats.maxAltM, point.altM), gain, loss, grade)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("lat", point.lat); put("lon", point.lng); put("alt", point.altM)
                put("speed", point.speedKmh); put("time", point.timestampMs); put("segment", if (point.newSegment || first) 1 else 0)
            }
            db.insertOrThrow("points", null, values)
            val totals = ContentValues().apply {
                put("id", 1); put("distance", next.distanceKm); put("duration", next.durationSec)
                put("maxspeed", next.maxSpeedKmh); put("minalt", next.minAltM); put("maxalt", next.maxAltM)
                put("gain", next.gainM); put("loss", next.lossM); put("grade", next.maxGradePct)
            }
            check(db.insertWithOnConflict("totals", null, totals, SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
                "Impossibile salvare le statistiche"
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        previous = point
        stats = next
        count++
        preview = (preview + point).takeLast(300)
        snapshot()
    }

    fun clear(callback: (Result<Snapshot>) -> Unit) = execute(callback) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("points", null, null)
            db.delete("totals", null, null)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        previous = null; stats = RouteStats(); count = 0; preview = emptyList()
        snapshot()
    }

    fun export(uri: Uri, callback: (Result<Long>) -> Unit) = execute(callback) {
        require(count > 0) { "Nessun punto registrato" }
        val stream = context.contentResolver.openOutputStream(uri, "wt") ?: error("Impossibile aprire il file")
        stream.bufferedWriter(Charsets.UTF_8).use { out ->
            out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Samurai AA\" xmlns=\"http://www.topografix.com/GPX/1/1\"><trk><name>Percorso Suzuki Samurai</name>\n")
            var segmentOpen = false
            readableDatabase.rawQuery("SELECT lat,lon,alt,speed,time,segment FROM points ORDER BY id", null).use { c ->
                while (c.moveToNext()) {
                    val p = readPoint(c)
                    if (!segmentOpen || p.newSegment) {
                        if (segmentOpen) out.write("</trkseg>\n")
                        out.write("<trkseg>\n"); segmentOpen = true
                    }
                    out.write(String.format(Locale.US, "<trkpt lat=\"%.7f\" lon=\"%.7f\"><ele>%.1f</ele><time>%s</time></trkpt>\n", p.lat, p.lng, p.altM, Instant.ofEpochMilli(p.timestampMs)))
                }
            }
            if (segmentOpen) out.write("</trkseg>\n")
            out.write("</trk></gpx>\n")
        }
        count
    }

    private fun readPoint(c: android.database.Cursor) = TrailPoint(c.getDouble(0), c.getDouble(1), c.getFloat(2), c.getFloat(3), c.getLong(4), c.getInt(5) != 0)
    private fun snapshot() = Snapshot(preview, count, stats)
    private fun <T> execute(callback: (Result<T>) -> Unit, block: () -> T) {
        worker.execute {
            val result = runCatching(block)
            main.post { callback(result) }
        }
    }
}


