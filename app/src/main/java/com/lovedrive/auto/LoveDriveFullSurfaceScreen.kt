package com.lovedrive.auto

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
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
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

class LoveDriveFullSurfaceScreen(carContext: CarContext) :
    Screen(carContext),
    SurfaceCallback,
    DefaultLifecycleObserver {

    private val handler = Handler(Looper.getMainLooper())
    private var surfaceContainer: SurfaceContainer? = null
    private var visibleRect: Rect = Rect()
    private var stableRect: Rect = Rect()
    private var photos: List<LovePhoto> = emptyList()
    private var currentIndex = 0
    private var isPlaying = true
    private var isTickerActive = true
    private var tickerPixelX = 0f
    private var cachedKey: String? = null
    private var cachedFrame: Bitmap? = null
    private var lastAdvanceMs = System.currentTimeMillis()
    private lateinit var voiceHelper: VoiceGreetingHelper
    private var hasGreeted = false

    private val carSyncListener: (String) -> Unit = { action ->
        handler.post {
            when (action) {
                PhotoRepository.SYNC_TOGGLE_PLAY -> {
                    isPlaying = !isPlaying
                    lastAdvanceMs = System.currentTimeMillis()
                    invalidate()
                    drawFrameToSurface()
                }
                PhotoRepository.SYNC_RELOAD -> {
                    photos = PhotoRepository.getPhotos(carContext)
                    isTickerActive = PhotoRepository.getCarTickerEnabled(carContext)
                    if (photos.isNotEmpty() && currentIndex >= photos.size) {
                        currentIndex = 0
                    }
                    cachedKey = null
                    cachedFrame = null
                    invalidate()
                    drawFrameToSurface()
                }
            }
        }
    }

    private val renderRunnable = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val intervalMs = PhotoRepository.getIntervalSeconds(carContext) * 1000L
            if (isPlaying && photos.isNotEmpty() && now - lastAdvanceMs >= intervalMs) {
                lastAdvanceMs = now
                currentIndex = (currentIndex + 1) % photos.size
                cachedKey = null
                cachedFrame = null
            }
            drawFrameToSurface()
            handler.postDelayed(this, 50L)
        }
    }

    init {
        lifecycle.addObserver(this)
    }

    override fun onCreate(owner: LifecycleOwner) {
        voiceHelper = VoiceGreetingHelper(carContext)
        isTickerActive = PhotoRepository.getCarTickerEnabled(carContext)
        photos = PhotoRepository.getPhotos(carContext)
        PhotoRepository.registerCarSyncListener(carSyncListener)
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
    }

    override fun onStart(owner: LifecycleOwner) {
        photos = PhotoRepository.getPhotos(carContext)
        isTickerActive = PhotoRepository.getCarTickerEnabled(carContext)
        lastAdvanceMs = System.currentTimeMillis()
        if (!hasGreeted) {
            hasGreeted = true
            voiceHelper.speakStartupGreeting()
        }
        handler.removeCallbacks(renderRunnable)
        handler.post(renderRunnable)
    }

    override fun onStop(owner: LifecycleOwner) {
        handler.removeCallbacks(renderRunnable)
    }

    override fun onDestroy(owner: LifecycleOwner) {
        PhotoRepository.unregisterCarSyncListener(carSyncListener)
        handler.removeCallbacks(renderRunnable)
        voiceHelper.shutdown()
    }

    override fun onSurfaceAvailable(container: SurfaceContainer) {
        surfaceContainer = container
        cachedKey = null
        cachedFrame = null
        drawFrameToSurface()
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        visibleRect = Rect(visibleArea)
        drawFrameToSurface()
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        stableRect = Rect(stableArea)
        drawFrameToSurface()
    }

    override fun onSurfaceDestroyed(container: SurfaceContainer) {
        if (surfaceContainer === container) {
            surfaceContainer = null
        }
    }

    private fun nextPhoto() {
        photos = PhotoRepository.getPhotos(carContext)
        if (photos.isEmpty()) return
        currentIndex = (currentIndex + 1) % photos.size
        lastAdvanceMs = System.currentTimeMillis()
        cachedKey = null
        cachedFrame = null
        drawFrameToSurface()
    }

    private fun prevPhoto() {
        photos = PhotoRepository.getPhotos(carContext)
        if (photos.isEmpty()) return
        currentIndex = (currentIndex - 1 + photos.size) % photos.size
        lastAdvanceMs = System.currentTimeMillis()
        cachedKey = null
        cachedFrame = null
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
        val container = surfaceContainer ?: return
        val surface = container.surface ?: return
        if (!surface.isValid) return
        val w = container.width.coerceAtLeast(1)
        val h = container.height.coerceAtLeast(1)
        val safe = resolveSafeArea(w, h)
        val safeW = safe.width().toFloat().coerceAtLeast(1f)
        val safeH = safe.height().toFloat().coerceAtLeast(1f)

        val canvas = try {
            surface.lockCanvas(null)
        } catch (_: Exception) {
            null
        } ?: return

        try {
            canvas.drawColor(Color.rgb(12, 10, 16))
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
                    canvas.drawBitmap(bmp, 0f, 0f, null)
                }
            }

            // Top translucent greeting header anchored inside Android Auto's visibleArea safe insets
            val greeting = PhotoRepository.getTimeGreeting("Kayalvizhi")
            val topTitle = if (photos.isNotEmpty()) {
                "$greeting  •  ${currentIndex + 1}/${photos.size}"
            } else {
                "$greeting  •  Add photos in Love Drive phone app"
            }

            val topBarH = (safeH * 0.11f).coerceIn(44f, 84f)
            val topBarTop = safe.top.toFloat()
            val topPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(165, 16, 12, 22)
            }
            canvas.drawRect(
                safe.left.toFloat(),
                topBarTop,
                safe.right.toFloat(),
                topBarTop + topBarH,
                topPaint
            )

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = (topBarH * 0.48f).coerceIn(20f, 38f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.LEFT
            }
            val fmTop = titlePaint.fontMetrics
            val topTextY = (topBarTop + topBarH / 2f) - (fmTop.ascent + fmTop.descent) / 2f
            canvas.drawText(topTitle, safe.left + safeW * 0.03f, topTextY, titlePaint)

            // Bottom continuous 20 FPS news-scroll ticker anchored inside visibleArea safe insets
            if (isTickerActive) {
                val barH = (safeH * 0.12f).coerceIn(48f, 92f)
                val barBottom = safe.bottom.toFloat()
                val barTop = (barBottom - barH).coerceAtLeast(topBarTop + topBarH)
                val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(220, 38, 12, 28)
                }
                canvas.drawRect(
                    safe.left.toFloat(),
                    barTop,
                    safe.right.toFloat(),
                    barBottom,
                    barPaint
                )

                val tickerStr = buildTickerText()
                val tickerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(253, 230, 138)
                    textSize = (barH * 0.46f).coerceIn(20f, 38f)
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.LEFT
                }
                val textWidth = tickerPaint.measureText(tickerStr).coerceAtLeast(1f)
                tickerPixelX -= (safeW * 0.0045f)
                if (tickerPixelX <= -textWidth) {
                    tickerPixelX += textWidth
                }

                val saveCount = canvas.save()
                canvas.clipRect(safe.left.toFloat(), barTop, safe.right.toFloat(), barBottom)
                val fm = tickerPaint.fontMetrics
                val textY = (barTop + (barBottom - barTop) / 2f) - (fm.ascent + fm.descent) / 2f
                var drawX = safe.left + tickerPixelX
                while (drawX < safe.right) {
                    canvas.drawText(tickerStr, drawX, textY, tickerPaint)
                    drawX += textWidth
                }
                canvas.restoreToCount(saveCount)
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
                    .setTitle(if (isTickerActive) "Letter ON" else "Letter OFF")
                    .setOnClickListener {
                        isTickerActive = !isTickerActive
                        PhotoRepository.setCarTickerEnabled(carContext, isTickerActive)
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
