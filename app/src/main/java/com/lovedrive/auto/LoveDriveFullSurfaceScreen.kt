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
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

class LoveDriveFullSurfaceScreen(carContext: CarContext) :
    Screen(carContext),
    SurfaceCallback,
    DefaultLifecycleObserver {

    companion object {
        private const val CROSSFADE_DURATION_MS = 450L
    }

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
    private var previousFrame: Bitmap? = null
    private var transitionStartMs = 0L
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
                    beginPhotoTransition()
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
                beginPhotoTransition()
            }
            drawFrameToSurface()
            handler.postDelayed(this, 50L)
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
        previousFrame = null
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
        val container = surfaceContainer ?: return
        val surface = container.surface ?: return
        if (!surface.isValid) return
        val w = container.width.coerceAtLeast(1)
        val h = container.height.coerceAtLeast(1)
        val safe = resolveSafeArea(w, h)
        val safeW = safe.width().toFloat().coerceAtLeast(1f)
        val safeH = safe.height().toFloat().coerceAtLeast(1f)
        val pad = (safeW * 0.022f).coerceIn(14f, 30f)

        val canvas = try {
            surface.lockCanvas(null)
        } catch (_: Exception) {
            null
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
                    val prev = previousFrame
                    val elapsed = System.currentTimeMillis() - transitionStartMs
                    if (prev != null && !prev.isRecycled && elapsed < CROSSFADE_DURATION_MS) {
                        val progress = (elapsed.toFloat() / CROSSFADE_DURATION_MS).coerceIn(0f, 1f)
                        canvas.drawBitmap(prev, 0f, 0f, null)
                        val fadePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                            alpha = (progress * 255f).toInt().coerceIn(0, 255)
                        }
                        canvas.drawBitmap(bmp, 0f, 0f, fadePaint)
                    } else {
                        previousFrame = null
                        canvas.drawBitmap(bmp, 0f, 0f, null)
                    }
                }
            }

            // Subtle ambient edge vignettes (Apple Music style — lets the photo breathe)
            val topFadeH = (safeH * 0.20f).coerceIn(70f, 150f)
            val topVignette = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, safe.top.toFloat(), 0f, safe.top + topFadeH,
                    Color.argb(135, 10, 8, 13), Color.argb(0, 10, 8, 13),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, safe.top.toFloat(), w.toFloat(), safe.top + topFadeH, topVignette)

            val bottomFadeH = (safeH * 0.24f).coerceIn(85f, 170f)
            val bottomVignette = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, safe.bottom - bottomFadeH, 0f, safe.bottom.toFloat(),
                    Color.argb(0, 10, 8, 13), Color.argb(165, 10, 8, 13),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, safe.bottom - bottomFadeH, w.toFloat(), safe.bottom.toFloat(), bottomVignette)

            // Shared frosted glass paints
            val glassFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(168, 22, 14, 26)
            }
            val glassStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.6f
                color = Color.argb(72, 255, 255, 255)
            }

            // Top-left floating frosted glass greeting pill
            val greeting = PhotoRepository.getTimeGreeting("Kayalvizhi")
            val pillH = (safeH * 0.105f).coerceIn(44f, 76f)
            val pillRadius = pillH / 2f
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = (pillH * 0.45f).coerceIn(19f, 34f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.LEFT
            }
            val greetingText = if (photos.isNotEmpty()) greeting else "$greeting • Add photos on phone"
            val hPad = pillH * 0.45f
            val maxGreetingW = (safeW * 0.72f).coerceAtLeast(180f)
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

            // Top-right frosted glass slide counter pill (e.g. "3 / 12")
            if (photos.isNotEmpty()) {
                val countText = "${currentIndex + 1} / ${photos.size}"
                val countPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(253, 230, 138)
                    textSize = (pillH * 0.42f).coerceIn(18f, 30f)
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                val countW = (countPaint.measureText(countText) + hPad * 1.6f).coerceAtLeast(pillH * 1.4f)
                val countRect = RectF(
                    safe.right - pad - countW,
                    greetingRect.top,
                    safe.right - pad,
                    greetingRect.bottom
                )
                if (countRect.left > greetingRect.right + 10f) {
                    canvas.drawRoundRect(countRect, pillRadius, pillRadius, glassFill)
                    canvas.drawRoundRect(countRect, pillRadius, pillRadius, glassStroke)
                    val fmC = countPaint.fontMetrics
                    val countY = countRect.centerY() - (fmC.ascent + fmC.descent) / 2f
                    canvas.drawText(countText, countRect.centerX(), countY, countPaint)
                }
            }

            // Bottom floating frosted glass Love Letter ticker capsule (20 FPS)
            if (isTickerActive) {
                val barH = (safeH * 0.115f).coerceIn(46f, 82f)
                val barRadius = barH / 2f
                val capsuleRect = RectF(
                    safe.left + pad,
                    (safe.bottom - pad * 0.75f - barH).coerceAtLeast(greetingRect.bottom + 12f),
                    safe.right - pad,
                    safe.bottom - pad * 0.75f
                )
                val tickerFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(192, 30, 14, 28)
                }
                canvas.drawRoundRect(capsuleRect, barRadius, barRadius, tickerFill)
                canvas.drawRoundRect(capsuleRect, barRadius, barRadius, glassStroke)

                val tickerStr = buildTickerText()
                val tickerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(253, 230, 138)
                    textSize = (barH * 0.45f).coerceIn(19f, 34f)
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.LEFT
                }
                val textWidth = tickerPaint.measureText(tickerStr).coerceAtLeast(1f)
                tickerPixelX -= (capsuleRect.width() * 0.0045f)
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
