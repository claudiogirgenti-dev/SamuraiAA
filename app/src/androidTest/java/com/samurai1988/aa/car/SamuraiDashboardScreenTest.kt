package com.samurai1988.aa.car

import android.graphics.PixelFormat
import android.location.Location
import android.location.LocationManager
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.car.app.SurfaceContainer
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.testing.TestAppManager
import androidx.car.app.testing.TestCarContext
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.samurai1988.aa.sensors.SamuraiSensorEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32

@RunWith(AndroidJUnit4::class)
class SamuraiDashboardScreenTest {
    @Test fun surfaceUsesLiveGpsState() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val reader = ImageReader.newInstance(1600, 600, PixelFormat.RGBA_8888, 3)
        var renderer: SamuraiSurfaceRenderer? = null
        val container = SurfaceContainer(reader.surface, 1600, 600, 160)
        try {
            instrumentation.runOnMainSync {
                val context = TestCarContext.createCarContext(instrumentation.targetContext)
                val screen = SamuraiDashboardScreen(context)
                val template = screen.onGetTemplate() as NavigationTemplate
                assertEquals(3, template.actionStrip!!.actions.size)
                val callback = context.getCarService(TestAppManager::class.java).surfaceCallback
                assertNotNull(callback)
                renderer = callback as SamuraiSurfaceRenderer
                SamuraiSensorEngine.onLocationChanged(location(5f))
                renderer!!.onSurfaceAvailable(container)
            }
            val first = captureSpeedArea(reader)
            instrumentation.runOnMainSync {
                SamuraiSensorEngine.onLocationChanged(location(24f))
                assertEquals(86.4f, SamuraiSensorEngine.state.value.speedKmh, 0.1f)
            }
            // Svuota eventuali fotogrammi già in coda, quindi attendi un nuovo rendering.
            captureSpeedArea(reader)
            val second = captureSpeedArea(reader)
            assertNotEquals("Il tachimetro non riflette il cambio di velocità", first, second)
        } finally {
            instrumentation.runOnMainSync { renderer?.onSurfaceDestroyed(container) }
            reader.close()
        }
    }

    private fun location(speed: Float) = Location(LocationManager.GPS_PROVIDER).apply {
        latitude = 45.0; longitude = 7.0; accuracy = 5f; altitude = 100.0
        this.speed = speed; bearing = 90f; time = System.currentTimeMillis()
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
    }

    private fun captureSpeedArea(reader: ImageReader): Long {
        val latch = CountDownLatch(1)
        val value = AtomicLong()
        reader.setOnImageAvailableListener({ source ->
            source.acquireLatestImage()?.use { image ->
                val plane = image.planes[0]
                val buffer = plane.buffer
                val row = ByteArray(340 * plane.pixelStride)
                val crc = CRC32()
                for (y in 180 until 360) {
                    buffer.position(y * plane.rowStride + 730 * plane.pixelStride)
                    buffer.get(row)
                    crc.update(row)
                }
                value.set(crc.value)
                latch.countDown()
            }
        }, Handler(Looper.getMainLooper()))
        assertTrue("Nessun fotogramma dalla superficie auto", latch.await(10, TimeUnit.SECONDS))
        reader.setOnImageAvailableListener(null, null)
        return value.get()
    }
}

