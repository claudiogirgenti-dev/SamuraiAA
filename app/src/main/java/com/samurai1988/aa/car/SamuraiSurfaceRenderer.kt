package com.samurai1988.aa.car

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import com.samurai1988.aa.data.TelemetrySnapshot
import com.samurai1988.aa.sensors.SamuraiSensorEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Renderer Canvas ad alto contrasto, **responsive** per qualunque monitor Android Auto
 * (dal cluster compatto 800x480 al panoramico 1600x600 o oltre). Tutte le dimensioni
 * assolute (font, spessori, raggi, padding) sono moltiplicate per [scale], ricalcolato
 * ad ogni frame in base all'altezza reale della superficie disegnabile rispetto a un
 * riferimento di progetto di 600px. I rapporti di layout (split percentuali di
 * larghezza/altezza) restano invariati perché già calcolati sulle dimensioni reali.
 *
 * Palette ricavata dal boot logo reale: #121212 antracite opaco + #F5A623 ambra dorato.
 *
 * Nessun pulsante in topbar: interazione diretta sul canvas (vedi onScroll/onClick).
 * Tutta la logica GPS/sensori resta in [SamuraiSensorEngine]; questa classe si limita a leggerla e disegnarla.
 */
class SamuraiSurfaceRenderer(private val carContext: CarContext) : SurfaceCallback {

    var showFullStats: Boolean = false

    private var surfaceContainer: SurfaceContainer? = null
    private var visibleArea: Rect? = null
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var animScroll = 0f
    private var wheelSpin = 0f
    private val clockFmt = SimpleDateFormat("HH:mm", Locale.ITALY)

    /** Fattore di scala ricalcolato ad ogni frame: 1.0 = schermo di riferimento 1600x600. */
    private var scale = 1f
    private fun s(v: Float) = v * scale

    // Zone interattive aggiornate ad ogni frame (nessun pulsante in topbar: si tocca il canvas)
    private var inclineRollRect: RectF? = null
    private var inclinePitchRect: RectF? = null
    private var routePanelRect: RectF? = null
    private var scrollAccum = 0f
    private val scrollThreshold = 70f

    // ---- Palette esatta (boot logo Suzuki Samurai) ----
    private val colBg = Color.parseColor("#121212")
    private val colPanel = Color.parseColor("#191919")
    private val colPanelAlt = Color.parseColor("#212121")
    private val colBorder = Color.parseColor("#2E2E2E")
    private val colRadarBg = Color.parseColor("#141414")
    private val colRadarGrid = Color.parseColor("#262626")
    private val colAmber = Color.parseColor("#F5A623")
    private val colText = Color.parseColor("#F3F1EB")
    private val colMuted = Color.parseColor("#9E9B93")
    private val colOk = Color.parseColor("#22C55E")
    private val colDanger = Color.parseColor("#EF4444")

    private val sansBold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    private val monoBold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private val monoReg = Typeface.MONOSPACE

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        pathEffect = DashPathEffect(floatArrayOf(5f, 5f), 0f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        fontFeatureSettings = "tnum" // cifre tabulari: niente "ballo" dei numeri che cambiano
    }

    private val frameLoop = object : Runnable {
        override fun run() {
            if (!running) return
            drawFrame()
            handler.postDelayed(this, 33L) // ~30 fps fluidi e leggeri in auto
        }
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        this.surfaceContainer = surfaceContainer
        if (!running) {
            running = true
            handler.post(frameLoop)
        }
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = visibleArea
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        running = false
        handler.removeCallbacks(frameLoop)
        this.surfaceContainer = null
    }

    /** Scroll verticale sul canvas: alterna Plancia ↔ Percorso&Quota. Niente pulsanti in topbar. */
    override fun onScroll(distanceX: Float, distanceY: Float) {
        scrollAccum += distanceY
        if (abs(scrollAccum) >= scrollThreshold) {
            showFullStats = !showFullStats
            scrollAccum = 0f
        }
    }

    /** Tocco diretto sul canvas: tara zero sui pannelli inclinometro, rec sul pannello percorso. */
    override fun onClick(x: Float, y: Float) {
        val px = x
        val py = y
        when {
            inclineRollRect?.contains(px, py) == true || inclinePitchRect?.contains(px, py) == true -> {
                SamuraiSensorEngine.calibrateZero()
                CarToast.makeText(carContext, "Tara zero eseguita", CarToast.LENGTH_SHORT).show()
            }
            routePanelRect?.contains(px, py) == true -> {
                SamuraiSensorEngine.toggleRecording()
            }
        }
    }

    private fun severityColor(angle: Float, warn: Float, crit: Float): Int {
        val a = abs(angle)
        return when {
            a >= crit -> colDanger
            a >= warn -> colAmber
            else -> colOk
        }
    }

    private fun severitySoftBg(col: Int): Int = when (col) {
        colOk -> Color.argb(36, 34, 197, 94)
        colAmber -> Color.argb(41, 245, 166, 35)
        colDanger -> Color.argb(46, 239, 68, 68)
        else -> Color.argb(24, 255, 255, 255)
    }

    private fun drawFrame() {
        val sc = surfaceContainer ?: return
        val surface = sc.surface ?: return
        val canvas = try {
            surface.lockCanvas(null)
        } catch (_: Throwable) {
            return
        } ?: return

        try {
            val snap = SamuraiSensorEngine.state.value
            val speedFactor = max(24f, min(95f, 28f + snap.speedKmh * 0.9f))
            animScroll += speedFactor * 0.033f
            wheelSpin += speedFactor * 0.09f

            val w = canvas.width.toFloat()
            val h = canvas.height.toFloat()

            // Rispetta sempre visibleArea per evitare tagli da barre/overlay di Android Auto.
            val va = visibleArea
            val vLeft = va?.left?.toFloat() ?: 0f
            val vTop = va?.top?.toFloat() ?: 0f
            val vRight = if (va != null && !va.isEmpty) va.right.toFloat() else w
            val vBottom = if (va != null && !va.isEmpty) va.bottom.toFloat() else h

            // Fattore di scala responsive: 600px di riferimento = scale 1.0. Clamp per evitare
            // estremi su cluster molto piccoli o monitor molto grandi.
            scale = ((vBottom - vTop) / 600f).coerceIn(0.45f, 2.6f)

            val pad = s(16f)
            val left = vLeft + pad
            val right = vRight - pad
            val topPad = vTop + s(10f)

            canvas.drawColor(colBg)

            // Banner svolta Google Maps: SOLO se la navigazione esterna è attiva, altrimenti nulla.
            var contentTop = topPad
            if (snap.externalNav.active) {
                val bannerRect = RectF(left, contentTop, right, contentTop + s(44f))
                paint.style = Paint.Style.FILL
                paint.color = colAmber
                canvas.drawRoundRect(bannerRect, s(8f), s(8f), paint)
                textPaint.color = colBg
                textPaint.typeface = sansBold
                textPaint.textSize = s(22f)
                textPaint.textAlign = Paint.Align.LEFT
                canvas.drawText(
                    "${snap.externalNav.title}   ·   ${snap.externalNav.text}",
                    left + s(18f),
                    contentTop + s(30f),
                    textPaint
                )
                contentTop += s(56f)
            }

            val footerH = s(60f)
            val mainBottom = vBottom - footerH - pad
            if (showFullStats) {
                drawFullRouteStats(canvas, snap, left, contentTop, right, mainBottom)
            } else {
                drawCockpit(canvas, snap, left, contentTop, right, mainBottom)
            }

            drawFooter(canvas, snap, left, vBottom - footerH - s(6f), right, vBottom - s(8f))
        } finally {
            try {
                surface.unlockCanvasAndPost(canvas)
            } catch (_: Throwable) {
            }
        }
    }

    private fun drawCard(canvas: Canvas, r: RectF) {
        paint.style = Paint.Style.FILL
        paint.color = colPanel
        canvas.drawRoundRect(r, s(12f), s(12f), paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = s(1.5f)
        paint.color = colBorder
        canvas.drawRoundRect(r, s(12f), s(12f), paint)
    }

    /**
     * Piccolo indicatore/pulsante REC integrato nell'angolo del pannello percorso&quota.
     * L'intero pannello (non solo il chip) è tappabile per avviare/fermare la registrazione.
     */
    private fun drawRecChip(canvas: Canvas, panelRect: RectF, recording: Boolean) {
        val chipW = s(108f)
        val chipH = s(30f)
        val chip = RectF(panelRect.right - chipW - s(14f), panelRect.top + s(10f), panelRect.right - s(14f), panelRect.top + s(10f) + chipH)
        paint.style = Paint.Style.FILL
        paint.color = if (recording) colDanger else colPanelAlt
        canvas.drawRoundRect(chip, chipH / 2f, chipH / 2f, paint)

        val dotCx = chip.left + s(18f)
        val dotCy = chip.centerY()
        paint.color = if (recording) colText else colDanger
        if (recording) {
            canvas.drawRect(dotCx - s(5f), dotCy - s(5f), dotCx + s(5f), dotCy + s(5f), paint) // quadrato = stop
        } else {
            canvas.drawCircle(dotCx, dotCy, s(6f), paint) // pallino = avvia registrazione
        }

        textPaint.color = colText
        textPaint.textSize = s(15f)
        textPaint.typeface = sansBold
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(if (recording) "STOP" else "REC", dotCx + s(14f), dotCy + s(5f), textPaint)
    }

    // ======================================================================
    // PLANCIA PRINCIPALE
    // ======================================================================

    private fun drawCockpit(
        canvas: Canvas,
        snap: TelemetrySnapshot,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ) {
        val totalW = right - left
        val gap = s(14f)
        val z1W = totalW * 0.44f
        val z2W = totalW * 0.22f
        val z3W = totalW - z1W - z2W - gap * 2

        // Zona 1 — Inclinometro (Rollio + Beccheggio)
        val halfZ1 = (z1W - gap) / 2f
        val rollRect = RectF(left, top, left + halfZ1, bottom)
        val pitchRect = RectF(left + halfZ1 + gap, top, left + z1W, bottom)
        drawInclineCard(canvas, rollRect, "ROLLIO", snap.rollDeg, snap.maxLeftRoll, snap.maxRightRoll, 25f, 30f, true, snap.sensorAvailable)
        drawInclineCard(canvas, pitchRect, "BECCHEGGIO", snap.pitchDeg, snap.maxDescentPitch, snap.maxClimbPitch, 25f, 35f, false, snap.sensorAvailable)
        inclineRollRect = rollRect
        inclinePitchRect = pitchRect

        // Zona 2 — Velocità GPS
        val z2L = left + z1W + gap
        val z2R = RectF(z2L, top, z2L + z2W, bottom)
        drawCard(canvas, z2R)
        textPaint.color = colMuted
        textPaint.textSize = s(18f)
        textPaint.typeface = sansBold
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("VELOCITÀ GPS", z2R.left + s(18f), z2R.top + s(30f), textPaint)

        textPaint.color = colText
        textPaint.textSize = s(92f)
        textPaint.typeface = monoBold
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(if (snap.hasGpsFix) "${snap.speedKmh.toInt()}" else "--", z2R.centerX(), z2R.centerY() + s(18f), textPaint)

        textPaint.color = colAmber
        textPaint.textSize = s(18f)
        textPaint.typeface = sansBold
        canvas.drawText("KM/H", z2R.centerX(), z2R.centerY() + s(48f), textPaint)

        textPaint.color = colMuted
        textPaint.textSize = s(15f)
        textPaint.typeface = monoReg
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("TRIP ${String.format(Locale.ITALY, "%.1f", snap.tripAKm)} km", z2R.left + s(18f), z2R.bottom - s(20f), textPaint)
        textPaint.color = colAmber
        textPaint.typeface = monoBold
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("ODO ${snap.odometerKm.toInt()}", z2R.right - s(18f), z2R.bottom - s(20f), textPaint)

        // Zona 3 — Percorso & Altimetria (radar + profilo)
        val z3L = z2L + z2W + gap
        val z3R = RectF(z3L, top, z3L + z3W, bottom)
        drawRoutePanel(canvas, z3R, snap, isFullStats = false)
    }

    /**
     * Pannello "PERCORSO & QUOTA": intestazione, radar traccia (breadcrumb), profilo altimetrico.
     * Usato sia in plancia (compatto) sia nella vista estesa (più ampio), tramite [isFullStats].
     */
    private fun drawRoutePanel(canvas: Canvas, z3R: RectF, snap: TelemetrySnapshot, isFullStats: Boolean) {
        drawCard(canvas, z3R)

        textPaint.color = colMuted
        textPaint.textSize = s(18f)
        textPaint.typeface = sansBold
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("PERCORSO", z3R.left + s(18f), z3R.top + s(30f), textPaint)

        textPaint.color = colAmber
        textPaint.textSize = s(22f)
        textPaint.typeface = monoBold
        textPaint.textAlign = Paint.Align.RIGHT
        val altTxt = if (snap.hasGpsFix) "${snap.altitudeM.toInt()}m" else "--m"
        val dirTxt = if (snap.hasGpsFix && snap.hasHeading) " · ${snap.headingDeg.toInt()}° ${snap.cardinal()}" else ""
        canvas.drawText(altTxt + dirTxt, z3R.right - s(100f), z3R.top + s(30f), textPaint)

        val headerH = s(42f)
        val bottomTextH = s(24f)
        val innerTop = z3R.top + headerH
        val innerBottom = z3R.bottom - bottomTextH
        val innerLeft = z3R.left + s(16f)
        val innerRight = z3R.right - s(16f)
        val availH = innerBottom - innerTop
        val gapV = s(10f)
        val radarH = (availH - gapV) * if (isFullStats) 0.56f else 0.5f
        val chartH = availH - gapV - radarH

        drawRadar(canvas, RectF(innerLeft, innerTop, innerRight, innerTop + radarH), snap)
        drawElevationChart(canvas, RectF(innerLeft, innerTop + radarH + gapV, innerRight, innerTop + radarH + gapV + chartH), snap)

        textPaint.color = colMuted
        textPaint.textSize = s(14f)
        textPaint.typeface = monoReg
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(
            if (snap.hasGpsFix) String.format(Locale.US, "%.4f, %.4f", snap.lat, snap.lng) else snap.gpsStatus,
            z3R.left + s(18f),
            z3R.bottom - s(16f),
            textPaint
        )

        // Pulsante REC integrato nel pannello (niente pulsanti in topbar): tocca il pannello per avviare/fermare
        drawRecChip(canvas, z3R, snap.recording)
        routePanelRect = z3R
    }

    /** Radar traccia a breadcrumb: anelli concentrici, cono direzione, traccia ambra, freccia centrale. */
    private fun drawRadar(canvas: Canvas, r: RectF, snap: TelemetrySnapshot) {
        paint.style = Paint.Style.FILL
        paint.color = colRadarBg
        canvas.drawRoundRect(r, s(8f), s(8f), paint)

        val cx = r.centerX()
        val cy = r.centerY()
        val radius = (min(r.width(), r.height()) / 2f) - s(12f)
        if (radius <= 4f) return

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = s(1f)
        paint.color = colRadarGrid
        canvas.drawCircle(cx, cy, radius, paint)
        canvas.drawCircle(cx, cy, radius * 0.66f, paint)
        canvas.drawCircle(cx, cy, radius * 0.33f, paint)
        canvas.drawLine(cx - radius, cy, cx + radius, cy, paint)
        canvas.drawLine(cx, cy - radius, cx, cy + radius, paint)

        // Cono direzionale traslucido (solo con heading valido)
        if (snap.hasGpsFix && snap.hasHeading) {
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(46, 245, 166, 35)
            val a1 = Math.toRadians((snap.headingDeg - 24).toDouble())
            val cone = Path()
            cone.moveTo(cx, cy)
            cone.lineTo(cx + (radius * 0.92f * sin(a1)).toFloat(), cy - (radius * 0.92f * cos(a1)).toFloat())
            cone.arcTo(
                RectF(cx - radius * 0.92f, cy - radius * 0.92f, cx + radius * 0.92f, cy + radius * 0.92f),
                (Math.toDegrees(a1) - 90).toFloat(), 48f, false
            )
            cone.close()
            canvas.drawPath(cone, paint)
        }

        // Traccia breadcrumb relativa all'ultimo punto noto (nord in alto)
        val trail = snap.trail
        var scaleKm = 0.3f
        if (trail.size >= 2) {
            val lastPt = trail.last()
            val cosLat = cos(Math.toRadians(lastPt.lat)).toFloat()
            val pts = trail.map { p ->
                val dx = (p.lng - lastPt.lng).toFloat() * cosLat * 111.32f
                val dy = (p.lat - lastPt.lat).toFloat() * 110.57f
                dx to dy
            }
            val maxDist = pts.maxOf { (dx, dy) -> sqrt(dx * dx + dy * dy) }.coerceAtLeast(0.05f)
            scaleKm = maxDist
            val path = Path()
            var started = false
            pts.forEachIndexed { idx, (dx, dy) ->
                val px = cx + (dx / maxDist) * radius
                val py = cy - (dy / maxDist) * radius
                if (!started || trail[idx].newSegment) {
                    path.moveTo(px, py)
                    started = true
                } else {
                    path.lineTo(px, py)
                }
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = s(2.5f)
            paint.color = colAmber
            canvas.drawPath(path, paint)
        }

        // Freccia centrale (posizione/direzione attuale)
        paint.style = Paint.Style.FILL
        paint.color = colAmber
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(if (snap.hasHeading) snap.headingDeg else 0f)
        canvas.scale(scale, scale)
        val arrow = Path()
        arrow.moveTo(0f, -9f)
        arrow.lineTo(6f, 7f)
        arrow.lineTo(0f, 3f)
        arrow.lineTo(-6f, 7f)
        arrow.close()
        canvas.drawPath(arrow, paint)
        canvas.restore()

        textPaint.color = colMuted
        textPaint.textSize = s(13f)
        textPaint.typeface = sansBold
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("N ↑", r.left + s(10f), r.top + s(20f), textPaint)

        textPaint.typeface = monoReg
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(String.format(Locale.ITALY, "%.1f km", scaleKm), r.right - s(10f), r.bottom - s(10f), textPaint)
    }

    private fun drawFullRouteStats(
        canvas: Canvas,
        snap: TelemetrySnapshot,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ) {
        val gap = s(14f)
        val leftW = (right - left) * 0.58f
        val chartCard = RectF(left, top, left + leftW, bottom)
        drawRoutePanel(canvas, chartCard, snap, isFullStats = true)
        // Nessun inclinometro in questa schermata: disabilita la tara zero finché si torna alla plancia
        inclineRollRect = null
        inclinePitchRect = null

        val statsCard = RectF(left + leftW + gap, top, right, bottom)
        drawCard(canvas, statsCard)
        textPaint.color = colMuted
        textPaint.textSize = s(18f)
        textPaint.typeface = sansBold
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("STATISTICHE SESSIONE", statsCard.left + s(18f), statsCard.top + s(32f), textPaint)

        val st = snap.stats
        val cells = listOf(
            "KM PERCORSI" to String.format(Locale.ITALY, "%.2f km", st.distanceKm),
            "TEMPO" to formatDuration(st.durationSec),
            "VEL. MEDIA" to String.format(Locale.ITALY, "%.1f km/h", st.avgSpeedKmh),
            "VEL. MAX" to "${st.maxSpeedKmh.toInt()} km/h",
            "QUOTA MIN" to "${st.minAltM.toInt()} m",
            "QUOTA MAX" to "${st.maxAltM.toInt()} m",
            "DISLIVELLO +" to "+${st.gainM.toInt()} m",
            "PEND. MAX" to "${st.maxGradePct.toInt()} %"
        )

        val cols = 2
        val gridTop = statsCard.top + s(46f)
        val compassH = s(58f)
        val gridBottom = statsCard.bottom - compassH
        val cellW = (statsCard.width() - s(48f)) / cols
        val cellH = (gridBottom - gridTop - s(24f)) / 4f
        cells.forEachIndexed { idx, (lbl, valStr) ->
            val col = idx % cols
            val row = idx / cols
            val cx = statsCard.left + s(18f) + col * (cellW + s(12f))
            val cy = gridTop + row * cellH
            paint.style = Paint.Style.FILL
            paint.color = colPanelAlt
            canvas.drawRoundRect(RectF(cx, cy, cx + cellW, cy + cellH - s(8f)), s(8f), s(8f), paint)
            textPaint.color = colMuted
            textPaint.textSize = s(13f)
            textPaint.typeface = sansBold
            textPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(lbl, cx + s(14f), cy + s(22f), textPaint)
            textPaint.color = if (idx == 0 || idx == 4) colAmber else colText
            textPaint.textSize = s(25f)
            textPaint.typeface = monoBold
            canvas.drawText(valStr, cx + s(14f), cy + s(52f), textPaint)
        }

        // Bussola/coordinate in fondo al pannello statistiche
        val compassY = statsCard.bottom - compassH + s(14f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = s(1.5f)
        paint.color = colBorder
        val compassR = s(16f)
        val compassCx = statsCard.left + s(18f) + compassR
        val compassCy = compassY + compassR
        canvas.drawCircle(compassCx, compassCy, compassR, paint)
        if (snap.hasHeading) {
            paint.style = Paint.Style.FILL
            paint.color = colAmber
            canvas.save()
            canvas.translate(compassCx, compassCy)
            canvas.rotate(snap.headingDeg)
            val needle = Path()
            needle.moveTo(0f, -compassR + 2f)
            needle.lineTo(4f, 6f)
            needle.lineTo(-4f, 6f)
            needle.close()
            canvas.drawPath(needle, paint)
            canvas.restore()
        }
        textPaint.color = colText
        textPaint.textSize = s(16f)
        textPaint.typeface = monoBold
        textPaint.textAlign = Paint.Align.LEFT
        val headingTxt = if (snap.hasGpsFix && snap.hasHeading) "${snap.headingDeg.toInt()}° ${snap.cardinal()}" else "DIR --"
        canvas.drawText(headingTxt, compassCx + compassR + s(12f), compassCy - 2f, textPaint)
        textPaint.color = colMuted
        textPaint.textSize = s(13f)
        textPaint.typeface = monoReg
        canvas.drawText(
            if (snap.hasGpsFix) String.format(Locale.US, "%.4f, %.4f", snap.lat, snap.lng) else snap.gpsStatus,
            compassCx + compassR + s(12f),
            compassCy + s(16f),
            textPaint
        )
    }

    private fun formatDuration(totalSec: Long): String {
        val hrs = totalSec / 3600
        val mins = (totalSec % 3600) / 60
        val secs = totalSec % 60
        return if (hrs > 0) String.format(Locale.ITALY, "%d:%02d:%02d", hrs, mins, secs)
        else String.format(Locale.ITALY, "%d:%02d", mins, secs)
    }

    private fun rollDirectionWord(angle: Float) = when {
        angle > 0.5f -> "Destra"
        angle < -0.5f -> "Sinistra"
        else -> "In piano"
    }

    private fun pitchDirectionWord(angle: Float) = when {
        angle > 0.5f -> "Salita"
        angle < -0.5f -> "Discesa"
        else -> "In piano"
    }

    private fun drawInclineCard(
        canvas: Canvas,
        r: RectF,
        title: String,
        angle: Float,
        maxNeg: Float,
        maxPos: Float,
        warn: Float,
        crit: Float,
        isRoll: Boolean,
        available: Boolean
    ) {
        drawCard(canvas, r)
        val col = severityColor(angle, warn, crit)
        val status = when {
            !available -> "No sensore"
            abs(angle) >= crit -> "Critico"
            abs(angle) >= warn -> "Attenzione"
            else -> "Piano"
        }

        // Riga 1: titolo a sinistra, stato a destra (testo + colore, mai solo colore)
        textPaint.color = colMuted
        textPaint.textSize = s(17f)
        textPaint.typeface = sansBold
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(title, r.left + s(16f), r.top + s(26f), textPaint)

        textPaint.color = col
        textPaint.textSize = s(15f)
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(status, r.right - s(16f), r.top + s(26f), textPaint)

        // Riga 2: massimi registrati, monospace grigio
        textPaint.color = colMuted
        textPaint.textSize = s(13f)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.typeface = monoReg
        canvas.drawText("Max ${maxNeg.toInt()}° / ${maxPos.toInt()}°", r.left + s(16f), r.top + s(46f), textPaint)

        // Quadrante: anello tratteggiato pulito + poche tacche, come nel mockup di riferimento
        val cx = r.centerX()
        val cy = r.centerY() - s(6f)
        val dialR = s(78f)

        dashPaint.strokeWidth = s(1.5f)
        dashPaint.color = colBorder
        canvas.drawCircle(cx, cy, dialR, dashPaint)

        // Tacche principali ogni 15°: bianco/grigio tenue, rosse solo oltre la soglia critica
        for (tick in -60..60 step 15) {
            val tCrit = abs(tick) >= crit
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = s(if (tCrit) 3f else 2f)
            paint.color = when {
                tCrit -> colDanger
                abs(tick) >= warn -> colAmber
                else -> colMuted
            }
            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(tick.toFloat())
            canvas.drawLine(0f, -dialR, 0f, -dialR + s(10f), paint)
            canvas.restore()
        }

        // Linea orizzonte fissa (riferimento tenue, non ruota con il veicolo)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = s(1.5f)
        paint.color = colBorder
        canvas.drawLine(cx - dialR + s(16f), cy, cx + dialR - s(16f), cy, paint)

        // Sagoma veicolo: SEMPRE verde flat come nel riferimento, ruota con l'angolo misurato
        canvas.save()
        canvas.translate(cx, cy)
        val rot = (if (isRoll) angle else -angle).coerceIn(-45f, 45f)
        canvas.rotate(rot)
        canvas.scale(scale, scale)
        if (isRoll) drawSamuraiFront(canvas, colOk) else drawSamuraiSide(canvas, colOk)
        canvas.restore()

        // Pillola di lettura larga quanto il pannello: numero grande colorato + etichetta stato
        val pillH = s(42f)
        val pillRect = RectF(r.left + s(10f), r.bottom - pillH - s(10f), r.right - s(10f), r.bottom - s(10f))
        paint.style = Paint.Style.FILL
        paint.color = severitySoftBg(col)
        canvas.drawRoundRect(pillRect, s(8f), s(8f), paint)

        textPaint.color = col
        textPaint.textSize = s(26f)
        textPaint.typeface = monoBold
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(if (available) String.format(Locale.ITALY, "%.1f°", abs(angle)) else "--", pillRect.left + s(14f), pillRect.centerY() + s(9f), textPaint)

        textPaint.color = col
        textPaint.textSize = s(14f)
        textPaint.typeface = sansBold
        textPaint.textAlign = Paint.Align.RIGHT
        val dirWord = if (!available) "--" else (if (isRoll) rollDirectionWord(angle) else pitchDirectionWord(angle)).uppercase(Locale.ITALY)
        canvas.drawText(dirWord, pillRect.right - s(14f), pillRect.centerY() + s(5f), textPaint)
    }

    /**
     * Icona frontale FLAT del Suzuki Samurai (vista Rollio): forme morbide e pulite,
     * ispirate al riferimento grafico del mockup — niente dettagli tecnici minuti che a
     * piccola scala risultano confusi, solo silhouette pieno + poche feritoie in negativo.
     */
    private fun drawSamuraiFront(canvas: Canvas, col: Int) {
        paint.style = Paint.Style.FILL
        paint.color = col

        // Gomme morbide
        drawFrontTire(canvas, -42f, 30f, col)
        drawFrontTire(canvas, 42f, 30f, col)

        // Carrozzeria larga e arrotondata (parafanghi + paraurti come un unico blocco fluido)
        canvas.drawRoundRect(RectF(-52f, 10f, 52f, 26f), 10f, 10f, paint)

        // Cabina/cofano
        canvas.drawRoundRect(RectF(-38f, -20f, 38f, 13f), 8f, 8f, paint)

        // Tetto/parabrezza ben arrotondato
        canvas.drawRoundRect(RectF(-29f, -44f, 29f, -18f), 10f, 10f, paint)
        // Parabrezza in negativo
        paint.color = colPanel
        canvas.drawRoundRect(RectF(-22f, -39f, 22f, -24f), 5f, 5f, paint)
        paint.color = col

        // Mascherina scura incassata con 2 fari tondi
        paint.color = colPanel
        canvas.drawRoundRect(RectF(-22f, 0f, 22f, 11f), 4f, 4f, paint)
        paint.color = col
        canvas.drawCircle(-28f, 5.5f, 7.5f, paint)
        canvas.drawCircle(28f, 5.5f, 7.5f, paint)
        paint.color = colPanel
        canvas.drawCircle(-28f, 5.5f, 3.4f, paint)
        canvas.drawCircle(28f, 5.5f, 3.4f, paint)
        paint.color = col

        // Specchietti
        canvas.drawRoundRect(RectF(-42f, -22f, -35f, -15f), 2f, 2f, paint)
        canvas.drawRoundRect(RectF(35f, -22f, 42f, -15f), 2f, 2f, paint)
    }

    private fun drawFrontTire(canvas: Canvas, x: Float, y: Float, col: Int) {
        paint.style = Paint.Style.FILL
        paint.color = col
        canvas.drawCircle(x, y, 13f, paint)
        paint.color = colPanel
        canvas.drawCircle(x, y, 6f, paint)
    }

    /**
     * Icona laterale FLAT del Suzuki Samurai Cabrio (vista Beccheggio): silhouette morbida,
     * passaruota arrotondati, roll bar essenziale, ruota di scorta sul portellone — stile
     * pulito coerente con il riferimento grafico, senza dettagli minuti ridondanti.
     */
    private fun drawSamuraiSide(canvas: Canvas, col: Int) {
        paint.style = Paint.Style.FILL
        paint.color = col

        drawSideWheel(canvas, -30f, 20f, 14f, col)
        drawSideWheel(canvas, 30f, 20f, 14f, col)

        // Scocca inferiore fluida tra i due passaruota
        canvas.drawRoundRect(RectF(-46f, 6f, 46f, 20f), 10f, 10f, paint)
        // Carrozzeria aperta (cabrio) sopra la scocca
        canvas.drawRoundRect(RectF(-48f, -10f, 48f, 9f), 8f, 8f, paint)

        // Parabrezza inclinato arrotondato
        val wsPath = Path()
        wsPath.moveTo(14f, -8f)
        wsPath.lineTo(25f, -30f)
        wsPath.lineTo(31f, -30f)
        wsPath.lineTo(22f, -8f)
        wsPath.close()
        canvas.drawPath(wsPath, paint)

        // Roll bar essenziale
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = col
        canvas.drawLine(-6f, -8f, -6f, -32f, paint)
        canvas.drawLine(-6f, -32f, 9f, -32f, paint)
        paint.style = Paint.Style.FILL

        // Sedile
        canvas.drawRoundRect(RectF(2f, -20f, 16f, 0f), 5f, 5f, paint)

        // Ruota di scorta sul portellone
        canvas.drawCircle(-52f, -2f, 11f, paint)
        paint.color = colPanel
        canvas.drawCircle(-52f, -2f, 5.5f, paint)
    }

    private fun drawSideWheel(canvas: Canvas, x: Float, y: Float, radius: Float, col: Int) {
        paint.style = Paint.Style.FILL
        paint.color = col
        canvas.drawCircle(x, y, radius, paint)
        paint.color = colPanel
        canvas.drawCircle(x, y, radius * 0.45f, paint)
        // Tasselli battistrada esterni (ruota mentre il veicolo avanza)
        paint.color = col
        for (i in 0 until 10) {
            val ang = Math.toRadians((i * 36 + wheelSpin).toDouble())
            val tx = x + (cos(ang) * radius).toFloat()
            val ty = y + (sin(ang) * radius).toFloat()
            canvas.drawCircle(tx, ty, 1.6f, paint)
        }
    }

    private fun drawElevationChart(canvas: Canvas, r: RectF, snap: TelemetrySnapshot) {
        paint.style = Paint.Style.FILL
        paint.color = colPanelAlt
        canvas.drawRoundRect(r, s(8f), s(8f), paint)

        val trail = snap.trail
        if (trail.size < 2) {
            textPaint.color = colMuted
            textPaint.textSize = s(16f)
            textPaint.typeface = sansBold
            textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("Avvia traccia per registrare il profilo", r.centerX(), r.centerY() + s(6f), textPaint)
            return
        }

        val minA = trail.minOf { it.altM } - 15f
        val maxA = trail.maxOf { it.altM } + 15f
        val span = max(20f, maxA - minA)
        val innerL = r.left + s(14f)
        val innerR = r.right - s(14f)
        val innerT = r.top + s(16f)
        val innerB = r.bottom - s(16f)

        val linePath = Path()
        val areaPath = Path()
        var lastX = innerL
        var lastY = innerB
        trail.forEachIndexed { idx, pt ->
            val x = innerL + (idx.toFloat() / (trail.size - 1)) * (innerR - innerL)
            val y = innerB - ((pt.altM - minA) / span) * (innerB - innerT)
            if (idx == 0 || pt.newSegment) {
                if (idx > 0) {
                    areaPath.lineTo(lastX, innerB)
                    areaPath.close()
                }
                linePath.moveTo(x, y)
                areaPath.moveTo(x, innerB)
                areaPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                areaPath.lineTo(x, y)
            }
            if (idx == trail.size - 1) {
                areaPath.lineTo(x, innerB)
                areaPath.close()
            }
            lastX = x
            lastY = y
        }

        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            0f, innerT, 0f, innerB,
            Color.argb(89, 245, 166, 35), // 35%
            Color.argb(5, 245, 166, 35),  // 2%
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(areaPath, paint)
        paint.shader = null

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = s(3f)
        paint.color = colAmber
        canvas.drawPath(linePath, paint)

        // Pallino posizione attuale (ultimo punto registrato)
        paint.style = Paint.Style.FILL
        paint.color = colText
        canvas.drawCircle(lastX, lastY, s(4f), paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = s(1.5f)
        paint.color = colAmber
        canvas.drawCircle(lastX, lastY, s(6.5f), paint)
        paint.style = Paint.Style.FILL

        // Label Min–Max m
        textPaint.color = colMuted
        textPaint.textSize = s(12f)
        textPaint.typeface = monoReg
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("Min ${(minA + 15f).toInt()}", innerL, innerT - s(4f), textPaint)
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("Max ${(maxA - 15f).toInt()} m", innerR, innerT - s(4f), textPaint)
    }

    /** Barra inferiore con orologio e piccolo logo animato monocromatico Samurai Cabrio stile MudRunner */
    private fun drawFooter(
        canvas: Canvas,
        snap: TelemetrySnapshot,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ) {
        val r = RectF(left, top, right, bottom)
        drawCard(canvas, r)

        val logoW = s(200f)
        val baseY = bottom - s(10f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = s(2f)
        paint.color = colAmber

        val terrainPath = Path()
        for (i in 0..40) {
            val x = left + s(16f) + i * s(5f)
            val y = terrainY(x + animScroll, baseY)
            if (i == 0) terrainPath.moveTo(x, y) else terrainPath.lineTo(x, y)
        }
        canvas.drawPath(terrainPath, paint)

        val cx = left + s(16f) + logoW * 0.5f
        val axleHalf = s(22f)
        val rearY = terrainY(cx - axleHalf + animScroll, baseY) - s(7f)
        val frontY = terrainY(cx + axleHalf + animScroll, baseY) - s(7f)
        val pitchRad = atan2(frontY - rearY, axleHalf * 2f)
        val bodyY = (rearY + frontY) / 2f + s(2f)

        // Granelli di polvere dietro la ruota posteriore (sobri, legati alla velocità)
        paint.style = Paint.Style.FILL
        for (i in 0 until 4) {
            val dustX = cx - axleHalf - s(8f) - i * s(6f) - (animScroll % 6f)
            val dustY = rearY + s(2f) + sin((animScroll + i * 10f) * 0.3f) * s(1.5f)
            val alpha = (90 - i * 20).coerceAtLeast(0)
            paint.color = Color.argb(alpha, 245, 166, 35)
            canvas.drawCircle(dustX, dustY, s(1.6f - i * 0.2f), paint)
        }

        canvas.save()
        canvas.translate(cx, bodyY)
        canvas.rotate((pitchRad * 180f / PI).toFloat())
        canvas.scale(scale, scale)
        paint.style = Paint.Style.FILL
        paint.color = colAmber
        canvas.drawRoundRect(RectF(-28f, -15f, 26f, -5f), 2f, 2f, paint)
        canvas.drawRect(-32f, -19f, -28f, -7f, paint) // ruota scorta
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.6f
        canvas.drawLine(5f, -14f, 1f, -26f, paint)   // parabrezza cabrio
        canvas.drawLine(-11f, -14f, -11f, -26f, paint) // roll bar
        canvas.drawLine(-11f, -25f, -25f, -14f, paint) // puntone roll bar
        canvas.restore()

        // Ruote indipendenti sul terreno, tasselli rotanti in base alla velocità
        drawFooterWheel(canvas, cx - axleHalf, rearY)
        drawFooterWheel(canvas, cx + axleHalf, frontY)

        // Info destra: modello e orologio
        textPaint.color = colText
        textPaint.textSize = s(19f)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.typeface = sansBold
        canvas.drawText("SUZUKI SAMURAI 1.3 · 1988", left + s(230f), r.centerY() + s(7f), textPaint)

        textPaint.color = colAmber
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.typeface = monoBold
        textPaint.textSize = s(19f)
        val recLabel = if (snap.recording) "REC ATTIVO · " else ""
        canvas.drawText("$recLabel${clockFmt.format(Date())}", right - s(18f), r.centerY() + s(7f), textPaint)
    }

    private fun drawFooterWheel(canvas: Canvas, cx: Float, cy: Float) {
        paint.style = Paint.Style.FILL
        paint.color = colAmber
        canvas.drawCircle(cx, cy, s(6.5f), paint)
        paint.color = colPanel
        canvas.drawCircle(cx, cy, s(2.8f), paint)
        // Raggi rotanti (5 fori) per dare senso di rotazione proporzionale alla velocità
        paint.color = colAmber
        for (i in 0 until 5) {
            val ang = Math.toRadians((i * 72 + wheelSpin * 2f).toDouble())
            val tx = cx + (cos(ang) * s(4.2f)).toFloat()
            val ty = cy + (sin(ang) * s(4.2f)).toFloat()
            canvas.drawCircle(tx, ty, s(0.9f), paint)
        }
    }

    private fun terrainY(worldX: Float, baseY: Float): Float {
        return baseY - sin(worldX * 0.048f) * 3.5f - sin(worldX * 0.13f + 1.4f) * 2f
    }
}
