package com.samurai1988.aa.sensors

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.samurai1988.aa.MainActivity

class RecordingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            if (SamuraiSensorEngine.state.value.recording) SamuraiSensorEngine.toggleRecording()
            stopSelf()
            return START_NOT_STICKY
        }
        if (!SamuraiSensorEngine.state.value.recording) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Registrazione percorso", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val stop = PendingIntent.getService(this, 1, Intent(this, RecordingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val notification = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("Samurai AA: registrazione attiva")
                .setContentText("Il GPS del telefono registra il percorso")
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(0, "Ferma", stop)
                .build()
            ServiceCompat.startForeground(this, 1001, notification,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
            SamuraiSensorEngine.acquire(this, OWNER)
        } catch (e: Exception) {
            SamuraiSensorEngine.recordingServiceFailed("Registrazione in background non disponibile: ${e.message.orEmpty()}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        SamuraiSensorEngine.release(OWNER)
        if (SamuraiSensorEngine.state.value.recording) {
            SamuraiSensorEngine.recordingServiceFailed("Registrazione interrotta dal sistema")
        }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "samurai_recording"
        private const val ACTION_STOP = "com.samurai1988.aa.STOP_RECORDING"
        private const val OWNER = "recording"
    }
}
