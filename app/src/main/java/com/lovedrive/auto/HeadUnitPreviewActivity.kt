package com.lovedrive.auto

import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.lovedrive.auto.databinding.ActivityHeadUnitPreviewBinding

class HeadUnitPreviewActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_START_LETTER = "start_letter"
    }

    private lateinit var binding: ActivityHeadUnitPreviewBinding
    private val handler = Handler(Looper.getMainLooper())
    private var photos: List<LovePhoto> = emptyList()
    private var currentIndex = 0
    private var elapsedTick = 0
    private var isSplitMode = true
    private var isLetterPlaying = false
    private var isPlaying = true
    private var isCarDisplay = false

    private val carSyncListener: (String) -> Unit = { action ->
        handler.post {
            when (action) {
                PhotoRepository.SYNC_TOGGLE_PLAY -> {
                    isPlaying = !isPlaying
                    elapsedTick = 0
                }
                PhotoRepository.SYNC_RELOAD -> {
                    photos = PhotoRepository.getPhotos(this)
                    if (photos.isNotEmpty() && currentIndex >= photos.size) {
                        currentIndex = 0
                    }
                    isLetterPlaying = PhotoRepository.getCarTickerEnabled(this)
                    updateLetterTicker()
                    renderPhoto()
                }
            }
        }
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (isPlaying && photos.isNotEmpty()) {
                val intervalSec = PhotoRepository.getIntervalSeconds(this@HeadUnitPreviewActivity)
                elapsedTick++
                if (elapsedTick >= intervalSec) {
                    elapsedTick = 0
                    currentIndex = (currentIndex + 1) % photos.size
                    renderPhoto()
                }
            }
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // DO-1: Only request landscape on phone display when hardware supports it; never lock on car display
        val displayId = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            display?.displayId ?: Display.DEFAULT_DISPLAY
        } else {
            Display.DEFAULT_DISPLAY
        }
        isCarDisplay = displayId != Display.DEFAULT_DISPLAY
        if (!isCarDisplay && packageManager.hasSystemFeature(PackageManager.FEATURE_SCREEN_LANDSCAPE)) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }

        binding = ActivityHeadUnitPreviewBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // AR-1 / AR-2: Protect interactive UI from system bars and display cutouts
        ViewCompat.setOnApplyWindowInsetsListener(binding.previewRoot) { v, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val basePad = if (isCarDisplay) 0 else (10 * resources.displayMetrics.density).toInt()
            v.setPadding(
                insets.left + basePad,
                insets.top + basePad,
                insets.right + basePad,
                insets.bottom + basePad
            )
            windowInsets
        }

        // Auto-hide simulator chrome when running on the real Android Auto Parked Mode display
        if (isCarDisplay) {
            binding.simulatorTopBar.visibility = View.GONE
            binding.simulatorBottomDock.visibility = View.GONE
            (binding.headUnitHost.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = 0
            binding.headUnitInner.setPadding(0, 0, 0, 0)
            binding.headUnitFrame.radius = 0f
            binding.headUnitFrame.strokeWidth = 0
            binding.panelLoveDrive.radius = 0f
            binding.panelLoveDrive.strokeWidth = 0
        }

        photos = PhotoRepository.getPhotos(this)
        PhotoRepository.registerCarSyncListener(carSyncListener)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnModeSplit.setOnClickListener { setSplitMode(true) }
        binding.btnModeFull.setOnClickListener { setSplitMode(false) }
        binding.btnToggleLetter.setOnClickListener {
            isLetterPlaying = !isLetterPlaying
            if (isLetterPlaying) setSplitMode(false)
            updateLetterTicker()
        }

        // Tap photo to advance to next photo cleanly without on-screen buttons
        binding.ivCarPhoto.setOnClickListener {
            if (photos.isEmpty()) return@setOnClickListener
            elapsedTick = 0
            currentIndex = (currentIndex + 1) % photos.size
            renderPhoto()
        }

        if (!isCarDisplay) {
            binding.headUnitFrame.post {
                val parent = binding.headUnitFrame.parent as View
                val availW = parent.width
                val availH = parent.height
                if (availW > 0 && availH > 0) {
                    val targetW = minOf(availW, (availH * 16f / 9f).toInt())
                    val targetH = (targetW * 9f / 16f).toInt()
                    binding.headUnitFrame.layoutParams = binding.headUnitFrame.layoutParams.apply {
                        width = targetW
                        height = targetH
                    }
                }
            }
        }

        val startWithLetter = intent.getBooleanExtra(EXTRA_START_LETTER, false)
        val startFull = isCarDisplay || startWithLetter
        isLetterPlaying = if (isCarDisplay) PhotoRepository.getCarTickerEnabled(this) else startWithLetter
        setSplitMode(!startFull)
        updateLetterTicker()
        renderPhoto()
    }

    override fun onResume() {
        super.onResume()
        photos = PhotoRepository.getPhotos(this)
        renderPhoto()
        handler.removeCallbacks(tickRunnable)
        handler.postDelayed(tickRunnable, 1000L)
    }

    override fun onPause() {
        // DD-2 / DD-3: Pause playback when Android Auto overlays parked activity on drive start
        handler.removeCallbacks(tickRunnable)
        super.onPause()
    }

    private fun setSplitMode(isSplit: Boolean) {
        isSplitMode = if (isCarDisplay) false else isSplit
        binding.panelMaps.visibility = if (isSplitMode) View.VISIBLE else View.GONE
        binding.btnModeSplit.alpha = if (isSplitMode) 1.0f else 0.6f
        binding.btnModeFull.alpha = if (isSplitMode) 0.6f else 1.0f
        updateLetterTicker()
        renderPhoto()
    }

    private fun updateLetterTicker() {
        val letter = PhotoRepository.getLoveLetter(this)
        val show = isLetterPlaying && !isSplitMode && letter.isNotBlank()
        if (show) {
            binding.tvLetterTicker.visibility = View.VISIBLE
            binding.tvLetterTicker.text = "   💌   $letter   •   $letter   "
            binding.tvLetterTicker.isSelected = true
            binding.btnToggleLetter.alpha = 1.0f
        } else {
            binding.tvLetterTicker.visibility = View.GONE
            binding.tvLetterTicker.isSelected = false
            binding.btnToggleLetter.alpha = 0.6f
        }
    }

    private fun renderPhoto() {
        val stats = PhotoRepository.getAnniversaryStats(this)
        val greeting = PhotoRepository.getTimeGreeting("Kayalvizhi")
        val reservedNote = PhotoRepository.getSubtitle(this)
        val ord = PhotoRepository.formatOrdinal(stats.nextAnniversaryNumber)
        val annivText = if (stats.isAnniversaryToday) {
            "${stats.daysTogether}d • Happy $ord Anniv!"
        } else {
            "${stats.daysTogether}d • ${stats.daysToNextAnniversary}d to $ord Anniv"
        }

        if (photos.isEmpty()) {
            binding.ivCarPhoto.setImageResource(R.drawable.ic_love_drive)
            binding.tvCarTitle.text = greeting
            binding.tvCarSubtitle.text = if (reservedNote.isNotEmpty()) "$reservedNote • Add photos to preview" else "Add photos in Love Drive phone app"
            return
        }

        if (currentIndex >= photos.size) currentIndex = 0
        val photo = photos[currentIndex]
        val targetW = if (isSplitMode) 560 else 1280
        val targetH = if (isSplitMode) 620 else 640
        val bmp = PhotoRepository.loadCarBitmap(photo.file, targetW, null, targetH)
        binding.ivCarPhoto.setImageBitmap(bmp)
        binding.tvCarTitle.text = "$greeting • ${photo.index}/${photo.total}"
        binding.tvCarSubtitle.text = if (reservedNote.isNotEmpty()) "$reservedNote • $annivText" else annivText
    }

    override fun onDestroy() {
        PhotoRepository.unregisterCarSyncListener(carSyncListener)
        handler.removeCallbacks(tickRunnable)
        super.onDestroy()
    }
}
