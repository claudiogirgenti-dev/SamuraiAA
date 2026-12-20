package com.samurai1988.aa

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.samurai1988.aa.sensors.SamuraiSensorEngine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Companion sullo smartphone: concede permessi GPS, attiva l'accesso opzionale
 * alle notifiche di Google Maps, mostra la telemetria live ed esporta i GPX.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var liveText: TextView
    private val sensorOwner = Any()

    private val notificationPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri ->
        if (uri != null) SamuraiSensorEngine.exportGpx(uri) { result ->
            Toast.makeText(this, result.fold({ "Esportati $it punti" }, { "Esportazione fallita: ${it.message}" }), Toast.LENGTH_LONG).show()
        }
    }

    private val locationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            SamuraiSensorEngine.registerLocation()
            Toast.makeText(this, "GPS attivato", Toast.LENGTH_SHORT).show()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            Toast.makeText(this, "È necessaria la posizione precisa", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bg = ContextCompat.getColor(this, R.color.aa_bg)
        val amber = ContextCompat.getColor(this, R.color.aa_amber)
        val textCol = ContextCompat.getColor(this, R.color.aa_text)
        val mutedCol = ContextCompat.getColor(this, R.color.aa_muted)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(bg)
            setPadding(48, 72, 48, 48)
        }

        val title = TextView(this).apply {
            text = "SUZUKI SAMURAI AA"
            textSize = 26f
            setTextColor(amber)
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = "Telefono piano, schermo in alto e lato superiore verso la marcia. Esegui la tara da fermo. Indicazioni non adatte alla sicurezza."
            textSize = 14f
            setTextColor(mutedCol)
            setPadding(0, 8, 0, 36)
        }

        liveText = TextView(this).apply {
            textSize = 18f
            setTextColor(textCol)
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 48)
        }

        val btnGps = Button(this).apply {
            text = "1. Attiva permessi GPS"
            setOnClickListener {
                locationPermLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            }
        }

        val btnMaps = Button(this).apply {
            text = "2. Notifiche Google Maps (opzionale)"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }

        val btnTara = Button(this).apply {
            text = "Tara zero inclinometro"
            setOnClickListener {
                SamuraiSensorEngine.calibrateZero()
                Toast.makeText(this@MainActivity, "Inclinometro azzerato", Toast.LENGTH_SHORT).show()
            }
        }

        val btnRec = Button(this).apply {
            text = "Avvia / Ferma registrazione percorso"
            setOnClickListener {
                SamuraiSensorEngine.toggleRecording()
            }
        }

        val btnGpx = Button(this).apply {
            text = "Esporta traccia GPX"
            setOnClickListener {
                if (SamuraiSensorEngine.state.value.trailCount == 0L) {
                    Toast.makeText(this@MainActivity, "Nessun punto registrato", Toast.LENGTH_SHORT).show()
                } else exportLauncher.launch("samurai-percorso.gpx")
            }
        }

        val btnClear = Button(this).apply {
            text = "Cancella traccia salvata"
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity).setTitle("Cancellare la traccia?")
                    .setMessage("Tutti i punti e le statistiche salvati saranno eliminati. Esporta prima il GPX se desideri conservarli.")
                    .setNegativeButton("Annulla", null)
                    .setPositiveButton("Cancella") { _, _ -> SamuraiSensorEngine.clearTrail() }.show()
            }
        }

        listOf(title, subtitle, liveText, btnGps, btnMaps, btnTara, btnRec, btnGpx, btnClear).forEach {
            root.addView(it)
        }
        setContentView(ScrollView(this).apply { addView(root) })

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { SamuraiSensorEngine.state.map { s ->
                val rec = if (s.recording) "REC" else "PAUSA"
                val maps = if (s.externalNav.active) "Attivo" else "Inattivo"
                String.format(
                    Locale.ITALY,
                    "%s\nRollio: %.1f°   ·   Beccheggio: %.1f°\n%s\nVelocità: %s   ·   Quota: %s\nTraccia: %s (%d pt)   ·   Maps: %s\n%s",
                    if (s.sensorAvailable) "Sensore telefono attivo" else "Sensore non disponibile",
                    s.rollDeg, s.pitchDeg, s.gpsStatus,
                    if (s.hasGpsFix) String.format(Locale.ITALY, "%.0f km/h", s.speedKmh) else "--",
                    if (s.hasGpsFix) String.format(Locale.ITALY, "%.0f m", s.altitudeM) else "--",
                    rec, s.trailCount, maps, s.recordingStatus
                )
            }.distinctUntilChanged().collect { liveText.text = it } }
        }
    }

    override fun onStart() {
        super.onStart()
        SamuraiSensorEngine.acquire(this, sensorOwner)
        SamuraiSensorEngine.registerLocation()
    }

    override fun onStop() {
        SamuraiSensorEngine.release(sensorOwner)
        super.onStop()
    }
}
