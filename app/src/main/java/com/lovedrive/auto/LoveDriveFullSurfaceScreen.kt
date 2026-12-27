package com.lovedrive.auto

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.NavigationManager
import androidx.car.app.navigation.NavigationManagerCallback
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs

class LoveDriveFullSurfaceScreen(carContext: CarContext) :
    Screen(carContext),
    SurfaceCallback,
    DefaultLifecycleObserver {

    companion object {
        private const val CROSSFADE_DURATION_MS = 450L
        private const val FRAME_INTERVAL_MS = 16L // ~60 FPS on hardware canvas
        private val CLOCK_FMT = DateTimeFormatter.ofPattern("h:mm a")
    }

    private val handler = Handler(Looper.getMainLooper())
    private var surfaceContainer: SurfaceContainer? = null
    private var visibleRect: Rect = Rect()
    private var stableRect: Rect = Rect()
    private var lastTickerRect: RectF = RectF()
    private var photos: List<LovePhoto> = emptyList()
    private var currentIndex = 0
    private var isPlaying = true
    private var isTickerActive = true
    private var isNightDimEnabled = true
    private var isClockSpeedHudEnabled = true
    private var isMirrorBound = false
    private var tickerPixelX = 0f
    private var cachedKey: String? = null
    private var cachedFrame: Bitmap? = null
    private var previousFrame: Bitmap? = null
    private var transitionStartMs = 0L
    private var lastAdvanceMs = System.currentTimeMillis()
    private lateinit var voiceHelper: VoiceGreetingHelper
    private lateinit var speedHudHelper: SpeedHudHelper
    private var hasGreeted = false

    private val carSyncListener: (String) -> Unit = { action ->
        handler.post {
            when (action) {
                PhotoRepository.SYNC_TOGGLE_PLAY -> {
                    isPlaying = !isPlaying
                    lastAdvanceMs = System.currentTimeMillis()
                    invalidate()
                    if (!isMirrorBound) drawFrameToSurface()
                }
                PhotoRepository.SYNC_RELOAD -> {
                    photos = PhotoRepository.getPhotos(carContext)
                    isTickerActive = PhotoRepository.getCarTickerEnabled(carContext)
                    isNightDimEnabled = PhotoRepository.getNightDimEnabled(carContext)
                    isClockSpeedHudEnabled = PhotoRepository.getClockSpeedHudEnabled(carContext)
                    if (isClockSpeedHudEnabled) speedHudHelper.start() else speedHudHelper.stop()
                    if (photos.isNotEmpty() && currentIndex >= photos.size) {
                        currentIndex = 0
                    }
                    beginPhotoTransition()
                    invalidate()
                    if (!isMirrorBound) drawFrameToSurface()
                }
                PhotoRepository.SYNC_NOW_PLAYING -> {
                    if (!isMirrorBound) drawFrameToSurface()
                }
                PhotoRepository.SYNC_MIRROR_CHANGED -> {
                    syncMirrorBinding()
                    invalidate()
                }
            }
        }
    }

    private val renderRunnable = object : Runnable {
        override fun run() {
            if (CarMirrorService.isMirroringActive) {
                if (!isMirrorBound) syncMirrorBinding()
                return
            }
            val now = System.currentTimeMillis()
            val intervalMs = PhotoRepository.getIntervalSeconds(carContext) * 1000L
            if (isPlaying && photos.isNotEmpty() && now - lastAdvanceMs >= intervalMs) {
                lastAdvanceMs = now
                currentIndex = (currentIndex + 1) % photos.size
                beginPhotoTransition()
            }
            drawFrameToSurface()
            handler.postDelayed(this, FRAME_INTERVAL_MS)
        }
    }

    init {
        lifecycle.addObserver(this)
    }

    private fun beginPhotoTransition() {
        if (cachedFrame != null && !cachedFrame!!.isRecycled) {
            previousFrame = cachedFrame
            transitionStartMs = System.currentTimeMillis()
        }
        cachedKey = null
        cachedFrame = null
    }

    private fun isNightDriveActive(): Boolean {
        if (!isNightDimEnabled) return false
        val hour = LocalTime.now().hour
        val afterSunset = hour >= 18 || hour < 6
        val carDark = try {
            carContext.isDarkMode
        } catch (_: Exception) {
            false
        }
        return carDark || afterSunset
    }

    private fun syncMirrorBinding() {
        val container = surfaceContainer
        if (CarMirrorService.isMirroringActive && container != null) {
            val surface = container.surface
            if (surface != null && surface.isValid) {
                handler.removeCallbacks(renderRunnable)
                isMirrorBound = CarMirrorService.attachCarSurface(
                    surface,
                    container.width,
                    container.height,
                    container.dpi
                )
                return
            }
        }
        if (isMirrorBound) {
            CarMirrorService.detachCarSurface()
            isMirrorBound = false
        }
        handler.removeCallbacks(renderRunnable)
        handler.post(renderRunnable)
    }

    override fun onCreate(owner: LifecycleOwner) {
        voiceHelper = VoiceGreetingHelper(carContext)
        speedHudHelper = SpeedHudHelper(carContext)
        isTickerActive = PhotoRepository.getCarTickerEnabled(carContext)
        isNightDimEnabled = PhotoRepository.getNightDimEnabled(carContext)
        isClockSpeedHudEnabled = PhotoRepository.getClockSpeedHudEnabled(carContext)
        photos = PhotoRepository.getPhotos(carContext)
        PhotoRepository.registerCarSyncListener(carSyncListener)
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
        try {
            carContext.getCarService(NavigationManager::class.java)
                .setNavigationManagerCallback(object : NavigationManagerCallback {
                    override fun onStopNavigation() {}
                    override fun onAutoDriveEnabled() {}
                })
        } catch (_: Exception) {
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        photos = PhotoRepository.getPhotos(carContext)
        isTickerActive = PhotoRepository.getCarTickerEnabled(carContext)
        isNightDimEnabled = PhotoRepository.getNightDimEnabled(carContext)
        isClockSpeedHudEnabled = PhotoRepository.getClockSpeedHudEnabled(carContext)
        if (isClockSpeedHudEnabled) speedHudHelper.start() else speedHudHelper.stop()
        lastAdvanceMs = System.currentTimeMillis()
        if (!hasGreeted) {
            hasGreeted = true
            voiceHelper.speakStartupGreeting()
        }
        syncMirrorBinding()
    }

    override fun onStop(owner: LifecycleOwner) {
        handler.removeCallbacks(renderRunnable)
        speedHudHelper.stop()
        if (isMirrorBound) {
            CarMirrorService.detachCarSurface()
            isMirrorBound = false
        }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        PhotoRepository.unregisterCarSyncListener(carSyncListener)
        handler.removeCallbacks(renderRunnable)
        speedHudHelper.stop()
        if (isMirrorBound) {
            CarMirrorService.detachCarSurface()
            isMirrorBound = false
        }
        try {
            carContext.getCarService(NavigationManager::class.java).clearNavigationManagerCallback()
        } catch (_: Exception) {
        }
        voiceHelper.shutdown()
    }

    override fun onSurfaceAvailable(container: SurfaceContainer) {
        surfaceContainer = container
        previousFrame = null
        cachedKey = null
        cachedFrame = null
        syncMirrorBinding()
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        visibleRect = Rect(visibleArea)
        if (!isMirrorBound) drawFrameToSurface()
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        stableRect = Rect(stableArea)
        if (!isMirrorBound) drawFrameToSurface()
    }

    override fun onSurfaceDestroyed(container: SurfaceContainer) {
        if (surfaceContainer === container) {
            if (isMirrorBound) {
                CarMirrorService.detachCarSurface()
                isMirrorBound = false
            }
            surfaceContainer = null
        }
    }

    override fun onClick(x: Float, y: Float) {
        if (isMirrorBound) return
        val container = surfaceContainer ?: return
        val w = container.width.toFloat().coerceAtLeast(1f)
        if (isTickerActive && lastTickerRect.contains(x, y)) {
            isTickerActive = !isTickerActive
            PhotoRepository.setCarTickerEnabled(carContext, isTickerActive)
            invalidate()
            drawFrameToSurface()
            return
        }
        when {
            x < w * 0.25f -> prevPhoto()
            x > w * 0.75f -> nextPhoto()
            else -> {
                isPlaying = !isPlaying
                lastAdvanceMs = System.currentTimeMillis()
                invalidate()
                drawFrameToSurface()
            }
        }
    }

    override fun onFling(velocityX: Float, velocityY: Float) {
        if (isMirrorBound) return
        if (abs(velocityX) > 250f && abs(velocityX) > abs(velocityY)) {
            if (velocityX < 0f) nextPhoto() else prevPhoto()
        }
    }

    private fun nextPhoto() {
        photos = PhotoRepository.getPhotos(carContext)
        if (photos.isEmpty()) return
        currentIndex = (currentIndex + 1) % photos.size
        lastAdvanceMs = System.currentTimeMillis()
        beginPhotoTransition()
        drawFrameToSurface()
    }

    private fun prevPhoto() {
        photos = PhotoRepository.getPhotos(carContext)
        if (photos.isEmpty()) return
        currentIndex = (currentIndex - 1 + photos.size) % photos.size
        lastAdvanceMs = System.currentTimeMillis()
        beginPhotoTransition()
        drawFrameToSurface()
    }

    private fun buildTickerText(): String {
        val stats = PhotoRepository.getAnniversaryStats(carContext)
        val ord = PhotoRepository.formatOrdinal(stats.nextAnniversaryNumber)
        val anniv = if (stats.isAnniversaryToday) {
            "${stats.daysTogether} Days Together • Happy $ord Anniversary!"
        } else {
            "${stats.daysTogether} Days Together • ${stats.daysToNextAnniversary}d to $ord Anniv (Jan 21)"
        }
        val bday = PhotoRepository.getNextBirthdayReminder()
        val bdayPart = if (bday.isToday) {
            " • 🎂 Happy Birthday ${bday.name}!"
        } else {
            " • 🎂 Next Bday: ${bday.name} (${bday.dateFormatted} • ${bday.daysUntil}d)"
        }
        val letter = PhotoRepository.getLoveLetter(carContext).trim()
        return if (letter.isNotEmpty()) {
            "💌 $letter   •   $anniv$bdayPart   •   "
        } else {
            "$anniv$bdayPart   •   "
        }
    }

    private fun resolveSafeArea(w: Int, h: Int): Rect {
        val candidate = when {
            !visibleRect.isEmpty -> visibleRect
            !stableRect.isEmpty -> stableRect
            else -> Rect(0, 0, w, h)
        }
        val left = candidate.left.coerceIn(0, w - 1)
        val top = candidate.top.coerceIn(0, h - 1)
        val right = candidate.right.coerceIn(left + 1, w)
        val bottom = candidate.bottom.coerceIn(top + 1, h)
        return Rect(left, top, right, bottom)
    }

    private fun drawFrameToSurface() {
        if (isMirrorBound) return
        val container = surfaceContainer ?: return
        val surface = container.surface ?: return
        if (!surface.isValid) return
        val w = container.width.coerceAtLeast(1)
        val h = container.height.coerceAtLeast(1)
        val safe = resolveSafeArea(w, h)
        val safeW = safe.width().toFloat().coerceAtLeast(1f)
        val safeH = safe.height().toFloat().coerceAtLeast(1f)
        val pad = (safeW * 0.022f).coerceIn(14f, 30f)
        val nightActive = isNightDriveActive()

        val canvas = try {
            surface.lockHardwareCanvas()
        } catch (_: Exception) {
            try {
                surface.lockCanvas(null)
            } catch (_: Exception) {
                null
            }
        } ?: return

        try {
            canvas.drawColor(Color.rgb(10, 8, 13))
            if (photos.isEmpty()) {
                photos = PhotoRepository.getPhotos(carContext)
            }

            if (photos.isNotEmpty()) {
                if (currentIndex >= photos.size) currentIndex = 0
                val photo = photos[currentIndex]
                val key = "${photo.id}_${w}x${h}"
                val bmp = if (cachedKey == key && cachedFrame != null) {
                    cachedFrame
                } else {
                    PhotoRepository.loadCarBitmap(photo.file, w, null, h).also {
                        cachedKey = key
                        cachedFrame = it
                    }
                }
                if (bmp != null) {
                    val now = System.currentTimeMillis()
                    val intervalMs = (PhotoRepository.getIntervalSeconds(carContext) * 1000L).coerceAtLeast(3000L)
                    val slideFraction = ((now - lastAdvanceMs).toFloat() / intervalMs.toFloat()).coerceIn(0f, 1f)
                    val kbScale = if (isPlaying) 1.0f + (0.05f * slideFraction) else 1.02f
                    val panDir = if (currentIndex % 2 == 0) 1f else -1f
                    val kbPanX = if (isPlaying) panDir * (w * 0.012f * (slideFraction - 0.5f)) else 0f

                    val prev = previousFrame
                    val elapsed = now - transitionStartMs
                    if (prev != null && !prev.isRecycled && elapsed < CROSSFADE_DURATION_MS) {
                        val progress = (elapsed.toFloat() / CROSSFADE_DURATION_MS).coerceIn(0f, 1f)
                        canvas.drawBitmap(prev, 0f, 0f, null)
                        val saveKb = canvas.save()
                        canvas.scale(kbScale, kbScale, w / 2f, h / 2f)
                        canvas.translate(kbPanX, 0f)
                        val fadePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                            alpha = (progress * 255f).toInt().coerceIn(0, 255)
                        }
                        canvas.drawBitmap(bmp, 0f, 0f, fadePaint)
                        canvas.restoreToCount(saveKb)
                    } else {
                        previousFrame = null
                        val saveKb = canvas.save()
                        canvas.scale(kbScale, kbScale, w / 2f, h / 2f)
                        canvas.translate(kbPanX, 0f)
                        canvas.drawBitmap(bmp, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
                        canvas.restoreToCount(saveKb)
                    }
                }
            }

            // Night-drive auto-dimming scrim (prevents cabin glare after sunset or when headlights are on)
            if (nightActive) {
                val nightDimPaint = Paint().apply {
                    color = Color.argb(96, 6, 4, 12)
                }
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), nightDimPaint)
            }

            // Subtle ambient edge vignettes
            val topFadeH = (safeH * 0.20f).coerceIn(70f, 150f)
            val topVignette = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, safe.top.toFloat(), 0f, safe.top + topFadeH,
                    Color.argb(if (nightActive) 165 else 135, 10, 8, 13), Color.argb(0, 10, 8, 13),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, safe.top.toFloat(), w.toFloat(), safe.top + topFadeH, topVignette)

            val bottomFadeH = (safeH * 0.24f).coerceIn(85f, 170f)
            val bottomVignette = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, safe.bottom - bottomFadeH, 0f, safe.bottom.toFloat(),
                    Color.argb(0, 10, 8, 13), Color.argb(if (nightActive) 195 else 165, 10, 8, 13),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, safe.bottom - bottomFadeH, w.toFloat(), safe.bottom.toFloat(), bottomVignette)

            val primaryTextColor = if (nightActive) Color.rgb(232, 226, 236) else Color.WHITE
            val accentGoldColor = if (nightActive) Color.rgb(245, 208, 118) else Color.rgb(253, 230, 138)
            val glassFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (nightActive) Color.argb(190, 14, 10, 20) else Color.argb(168, 22, 14, 26)
            }
            val glassStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.6f
                color = if (nightActive) Color.argb(52, 255, 255, 255) else Color.argb(72, 255, 255, 255)
            }

            // Top-left floating frosted glass greeting pill
            val greeting = PhotoRepository.getTimeGreeting("Kayalvizhi")
            val pillH = (safeH * 0.105f).coerceIn(44f, 76f)
            val pillRadius = pillH / 2f
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = primaryTextColor
                textSize = (pillH * 0.45f).coerceIn(19f, 34f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.LEFT
            }
            val greetingText = if (photos.isNotEmpty()) greeting else "$greeting • Add photos on phone"
            val hPad = pillH * 0.45f
            val maxGreetingW = (safeW * 0.56f).coerceAtLeast(180f)
            val greetingPillW = (titlePaint.measureText(greetingText) + hPad * 2f).coerceAtMost(maxGreetingW)
            val greetingRect = RectF(
                safe.left + pad,
                safe.top + pad * 0.75f,
                safe.left + pad + greetingPillW,
                safe.top + pad * 0.75f + pillH
            )
            canvas.drawRoundRect(greetingRect, pillRadius, pillRadius, glassFill)
            canvas.drawRoundRect(greetingRect, pillRadius, pillRadius, glassStroke)

            val fmTop = titlePaint.fontMetrics
            val topTextY = greetingRect.centerY() - (fmTop.ascent + fmTop.descent) / 2f
            val saveGreeting = canvas.save()
            canvas.clipRect(greetingRect.left + hPad * 0.5f, greetingRect.top, greetingRect.right - hPad * 0.5f, greetingRect.bottom)
            canvas.drawText(greetingText, greetingRect.left + hPad, topTextY, titlePaint)
            canvas.restoreToCount(saveGreeting)

            // Live Now Playing frosted glass pill below greeting
            val nowPlaying = NowPlayingListenerService.getCurrentTrack()
            if (nowPlaying != null && nowPlaying.isPlaying) {
                val npText = if (nowPlaying.artist.isNotEmpty()) {
                    "🎵 ${nowPlaying.title} — ${nowPlaying.artist}"
                } else {
                    "🎵 ${nowPlaying.title}"
                }
                val npH = (pillH * 0.78f).coerceIn(34f, 58f)
                val npRadius = npH / 2f
                val npPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (nightActive) Color.rgb(235, 204, 210) else Color.rgb(255, 228, 230)
                    textSize = (npH * 0.46f).coerceIn(15f, 26f)
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.LEFT
                }
                val npPad = npH * 0.42f
                val npW = (npPaint.measureText(npText) + npPad * 2f).coerceAtMost(safeW * 0.58f)
                val npRect = RectF(
                    greetingRect.left,
                    greetingRect.bottom + 8f,
                    greetingRect.left + npW,
                    greetingRect.bottom + 8f + npH
                )
                canvas.drawRoundRect(npRect, npRadius, npRadius, glassFill)
                canvas.drawRoundRect(npRect, npRadius, npRadius, glassStroke)
                val fmNp = npPaint.fontMetrics
                val npY = npRect.centerY() - (fmNp.ascent + fmNp.descent) / 2f
                val saveNp = canvas.save()
                canvas.clipRect(npRect.left + npPad * 0.4f, npRect.top, npRect.right - npPad * 0.4f, npRect.bottom)
                canvas.drawText(npText, npRect.left + npPad, npY, npPaint)
                canvas.restoreToCount(saveNp)
            }

            // Top-right frosted glass slide counter pill
            var rightCursorX = safe.right - pad
            if (photos.isNotEmpty()) {
                val countText = "${currentIndex + 1} / ${photos.size}"
                val countPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = accentGoldColor
                    textSize = (pillH * 0.42f).coerceIn(18f, 30f)
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                val countW = (countPaint.measureText(countText) + hPad * 1.4f).coerceAtLeast(pillH * 1.35f)
                val countRect = RectF(
                    rightCursorX - countW,
                    greetingRect.top,
                    rightCursorX,
                    greetingRect.bottom
                )
                if (countRect.left > greetingRect.right + 10f) {
                    canvas.drawRoundRect(countRect, pillRadius, pillRadius, glassFill)
                    canvas.drawRoundRect(countRect, pillRadius, pillRadius, glassStroke)
                    val fmC = countPaint.fontMetrics
                    val countY = countRect.centerY() - (fmC.ascent + fmC.descent) / 2f
                    canvas.drawText(countText, countRect.centerX(), countY, countPaint)
                    rightCursorX = countRect.left - 10f
                }
            }

            // Minimal frosted glass Clock + GPS Speed HUD pill (top-right, beside counter or below if narrow)
            if (isClockSpeedHudEnabled) {
                val clockStr = LocalTime.now().format(CLOCK_FMT)
                val speedKmh = speedHudHelper.getCurrentSpeedKmh()
                val nightPrefix = if (nightActive) "🌙 " else ""
                val hudText = if (speedKmh != null) {
                    "$nightPrefix$clockStr  •  $speedKmh km/h"
                } else {
                    "$nightPrefix$clockStr"
                }
                val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = primaryTextColor
                    textSize = (pillH * 0.41f).coerceIn(17f, 29f)
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                val hudW = hudPaint.measureText(hudText) + hPad * 1.6f
                val hudRect = if (rightCursorX - hudW > greetingRect.right + 12f) {
                    RectF(rightCursorX - hudW, greetingRect.top, rightCursorX, greetingRect.bottom)
                } else {
                    val subH = (pillH * 0.80f).coerceIn(36f, 60f)
                    RectF(safe.right - pad - hudW, greetingRect.bottom + 8f, safe.right - pad, greetingRect.bottom + 8f + subH)
                }
                val hudRadius = hudRect.height() / 2f
                canvas.drawRoundRect(hudRect, hudRadius, hudRadius, glassFill)
                canvas.drawRoundRect(hudRect, hudRadius, hudRadius, glassStroke)
                val fmHud = hudPaint.fontMetrics
                val hudY = hudRect.centerY() - (fmHud.ascent + fmHud.descent) / 2f
                canvas.drawText(hudText, hudRect.centerX(), hudY, hudPaint)
            }

            // Bottom floating frosted glass Love Letter ticker capsule (~60 FPS smooth scroll)
            if (isTickerActive) {
                val barH = (safeH * 0.115f).coerceIn(46f, 82f)
                val barRadius = barH / 2f
                val capsuleRect = RectF(
                    safe.left + pad,
                    (safe.bottom - pad * 0.75f - barH).coerceAtLeast(greetingRect.bottom + 12f),
                    safe.right - pad,
                    safe.bottom - pad * 0.75f
                )
                lastTickerRect = RectF(capsuleRect)
                val tickerFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (nightActive) Color.argb(210, 18, 10, 20) else Color.argb(192, 30, 14, 28)
                }
                canvas.drawRoundRect(capsuleRect, barRadius, barRadius, tickerFill)
                canvas.drawRoundRect(capsuleRect, barRadius, barRadius, glassStroke)

                val tickerStr = buildTickerText()
                val tickerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = accentGoldColor
                    textSize = (barH * 0.45f).coerceIn(19f, 34f)
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.LEFT
                }
                val textWidth = tickerPaint.measureText(tickerStr).coerceAtLeast(1f)
                tickerPixelX -= (capsuleRect.width() * 0.0014f)
                if (tickerPixelX <= -textWidth) {
                    tickerPixelX += textWidth
                }

                val clipPath = Path().apply {
                    addRoundRect(capsuleRect, barRadius, barRadius, Path.Direction.CW)
                }
                val saveTicker = canvas.save()
                canvas.clipPath(clipPath)
                val fm = tickerPaint.fontMetrics
                val textY = capsuleRect.centerY() - (fm.ascent + fm.descent) / 2f
                var drawX = capsuleRect.left + tickerPixelX
                while (drawX < capsuleRect.right) {
                    canvas.drawText(tickerStr, drawX, textY, tickerPaint)
                    drawX += textWidth
                }
                canvas.restoreToCount(saveTicker)
            } else {
                lastTickerRect.setEmpty()
            }
        } finally {
            try {
                surface.unlockCanvasAndPost(canvas)
            } catch (_: Exception) {
            }
        }
    }

    override fun onGetTemplate(): Template {
        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle("Prev")
                    .setOnClickListener { prevPhoto() }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle(if (isPlaying) "Pause" else "Play")
                    .setOnClickListener {
                        isPlaying = !isPlaying
                        lastAdvanceMs = System.currentTimeMillis()
                        invalidate()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("Next")
                    .setOnClickListener { nextPhoto() }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle(
                        if (CarMirrorService.isMirroringActive) "Stop Mirror"
                        else if (isTickerActive) "Letter ON" else "Letter OFF"
                    )
                    .setOnClickListener {
                        if (CarMirrorService.isMirroringActive) {
                            CarMirrorService.stopMirroring(carContext)
                        } else {
                            isTickerActive = !isTickerActive
                            PhotoRepository.setCarTickerEnabled(carContext, isTickerActive)
                        }
                        invalidate()
                    }
                    .build()
            )
            .build()

        return NavigationTemplate.Builder()
            .setActionStrip(actionStrip)
            .build()
    }
}
