package com.samurai1988.aa.data

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class TrailStoreTest {
    @Test fun savesAllPointsAcrossSegmentsAndExportsGpx() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val testDb = "trail_store_instrumented_test.db"
        target.deleteDatabase(testDb)
        val store = TrailStore(target, testDb)
        val exportFile = target.getFileStreamPath("trail_store_test.gpx")
        try {
            await<TrailStore.Snapshot> { store.load(it) }
            var beforePause: TrailStore.Snapshot? = null
            val latch = CountDownLatch(405)
            val failure = AtomicReference<Throwable?>()
            repeat(405) { index ->
                val point = TrailPoint(45.0, 7.0 + index * 0.0001, 100f, 20f,
                    1_700_000_000_000L + index * 10_000L, index == 0)
                store.append(point) { result ->
                    result.onSuccess { beforePause = it }.onFailure { failure.compareAndSet(null, it) }
                    latch.countDown()
                }
            }
            assertTrue("Timeout scrittura", latch.await(90, TimeUnit.SECONDS))
            failure.get()?.let { throw it }
            assertEquals(405L, beforePause!!.count)
            assertEquals(300, beforePause!!.preview.size)
            val distanceBefore = beforePause!!.stats.distanceKm
            val afterPause = await<TrailStore.Snapshot> { callback ->
                store.append(TrailPoint(46.0, 8.0, 110f, 0f, 1_700_010_000_000L, true), callback)
            }
            assertEquals(406L, afterPause.count)
            assertEquals(distanceBefore, afterPause.stats.distanceKm, 0.0001f)
            store.close()
            val reopened = TrailStore(target, testDb)
            val restored = await<TrailStore.Snapshot> { reopened.load(it) }
            assertEquals(406L, restored.count)
            assertEquals(distanceBefore, restored.stats.distanceKm, 0.0001f)
            assertEquals(406L, await<Long> { reopened.export(Uri.fromFile(exportFile), it) })
            val gpx = exportFile.readText()
            assertEquals(406, Regex("<trkpt ").findAll(gpx).count())
            assertEquals(2, Regex("<trkseg>").findAll(gpx).count())
            assertTrue(gpx.contains("xmlns=\"http://www.topografix.com/GPX/1/1\""))
            assertTrue(gpx.contains("2023-11-14T22:13:20Z"))
            reopened.close()
        } finally {
            store.close()
            target.deleteDatabase(testDb)
            exportFile.delete()
        }
    }

    private fun <T> await(action: ((Result<T>) -> Unit) -> Unit): T {
        val latch = CountDownLatch(1)
        val result = AtomicReference<Result<T>>()
        action { result.set(it); latch.countDown() }
        check(latch.await(30, TimeUnit.SECONDS)) { "Timeout archivio" }
        return result.get().getOrThrow()
    }
}

