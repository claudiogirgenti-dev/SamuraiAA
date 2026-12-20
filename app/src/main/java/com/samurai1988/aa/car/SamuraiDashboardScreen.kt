package com.samurai1988.aa.car

import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.samurai1988.aa.sensors.SamuraiSensorEngine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Screen Android Auto basata su NavigationTemplate + SurfaceCallback personalizzato.
 * Occupa tutto il display panoramico 10.26" (1600x600 - 8:3) con i colori del boot logo.
 *
 * Nessun pulsante nella topbar: l'intera interazione avviene direttamente sul canvas
 * (gestita da [SamuraiSurfaceRenderer]):
 * - Scroll verticale → passa da Plancia a Percorso/Quota e viceversa
 * - Tocco sul pannello ROLLIO/BECCHEGGIO → tara zero inclinometri
 * - Tocco sul pannello PERCORSO & QUOTA → avvia/ferma la registrazione traccia
 */
class SamuraiDashboardScreen(carContext: CarContext) : Screen(carContext) {

    private val renderer = SamuraiSurfaceRenderer(carContext)

    init {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(renderer)
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                SamuraiSensorEngine.state.map { it.recording to it.recordingStatus }.distinctUntilChanged().collect { (recording, status) ->
                    if (!recording && (status.startsWith("Errore") || status.startsWith("Consenti") ||
                            status.startsWith("Registrazione in background non disponibile") || status.startsWith("Registrazione interrotta"))) {
                        CarToast.makeText(carContext, "Registrazione non disponibile: verifica il telefono", CarToast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    override fun onGetTemplate(): Template {
        // La libreria richiede almeno 1 azione nella ActionStrip: usiamo l'icona standard
        // dell'app (non interattiva, nessun testo/click) così la topbar resta praticamente vuota.
        val minimalStrip = ActionStrip.Builder().addAction(Action.APP_ICON).build()
        // Azione PAN "silenziosa" nella striscia mappa (non in topbar): necessaria per
        // ricevere onScroll/onClick dal SurfaceCallback sul canvas.
        val mapStrip = ActionStrip.Builder().addAction(Action.PAN).build()

        return NavigationTemplate.Builder()
            .setActionStrip(minimalStrip)
            .setMapActionStrip(mapStrip)
            .setPanModeListener { }
            .build()
    }
}
