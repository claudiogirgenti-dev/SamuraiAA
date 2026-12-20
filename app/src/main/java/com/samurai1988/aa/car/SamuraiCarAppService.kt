package com.samurai1988.aa.car

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SessionInfo
import androidx.car.app.validation.HostValidator
import com.samurai1988.aa.sensors.SamuraiSensorEngine

class SamuraiCarAppService : CarAppService() {

    override fun onCreate() {
        super.onCreate()
        SamuraiSensorEngine.acquire(this, "android-auto")
    }

    override fun onDestroy() {
        SamuraiSensorEngine.release("android-auto")
        super.onDestroy()
    }

    override fun createHostValidator(): HostValidator {
        return if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build()
        }
    }

    override fun onCreateSession(sessionInfo: SessionInfo): Session {
        return object : Session() {
            override fun onCreateScreen(intent: Intent): Screen {
                return SamuraiDashboardScreen(carContext)
            }
        }
    }
}
