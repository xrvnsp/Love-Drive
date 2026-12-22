package com.lovedrive.auto

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.lovedrive.auto.databinding.ActivityMainBinding
import com.lovedrive.auto.databinding.ItemPhotoBinding
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: PhotoAdapter
    private lateinit var voiceHelper: VoiceGreetingHelper
    private var isCarPlaying = true

    private val thumbExecutor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val thumbCache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private val pickMedia = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(50)
    ) { uris ->
        if (uris.isNotEmpty()) {
            PhotoRepository.importUris(this, uris)
            refreshList()
            notifyServiceReload()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Android 15 (API 35) edge-to-edge safe insets for status bar, cutouts, and nav bar
        ViewCompat.setOnApplyWindowInsetsListener(binding.mainRoot) { v, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            windowInsets
        }

        binding.tvVersionBadge.text = "v${BuildConfig.VERSION_NAME}"

        adapter = PhotoAdapter(
            thumbCache = thumbCache,
            thumbExecutor = thumbExecutor,
            mainHandler = mainHandler
        ) { photo ->
            thumbCache.remove(photo.id)
            PhotoRepository.deletePhoto(photo)
            refreshList()
            notifyServiceReload()
        }

        binding.rvPhotos.layoutManager = GridLayoutManager(this, 3)
        binding.rvPhotos.adapter = adapter

        voiceHelper = VoiceGreetingHelper(this)
        voiceHelper.speakStartupGreeting()

        refreshAnniversaryCard()

        binding.etSubtitle.setText(PhotoRepository.getSubtitle(this))
        binding.etSubtitle.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                PhotoRepository.setSubtitle(this@MainActivity, s?.toString().orEmpty())
                notifyServiceReload()
            }
        })

        binding.switchVoiceGreeting.isChecked = PhotoRepository.getVoiceGreetingEnabled(this)
        binding.switchVoiceGreeting.setOnCheckedChangeListener { _, isChecked ->
            PhotoRepository.setVoiceGreetingEnabled(this, isChecked)
            if (isChecked) voiceHelper.speakStartupGreeting()
        }

        val savedInterval = PhotoRepository.getIntervalSeconds(this)
        binding.sliderInterval.value = savedInterval.toFloat()
        binding.tvIntervalLabel.text = "Slide Interval: ${savedInterval}s"
        binding.sliderInterval.addOnChangeListener { _, value, _ ->
            val sec = value.toInt()
            PhotoRepository.setIntervalSeconds(this, sec)
            binding.tvIntervalLabel.text = "Slide Interval: ${sec}s"
            notifyServiceReload()
        }

        binding.btnAddPhotos.setOnClickListener {
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }

        binding.btnLoveLetter.setOnClickListener {
            showLetterDialog()
        }

        binding.btnPreviewHeadUnit.setOnClickListener {
            startActivity(Intent(this, HeadUnitPreviewActivity::class.java))
        }

        updatePlayButtonLabel()
        binding.btnTogglePlay.setOnClickListener {
            isCarPlaying = !isCarPlaying
            updatePlayButtonLabel()
            PhotoRepository.notifyCarSync(PhotoRepository.SYNC_TOGGLE_PLAY)
        }

        refreshList()
    }

    private fun updatePlayButtonLabel() {
        binding.btnTogglePlay.text = if (isCarPlaying) "⏸ Pause Car" else "▶ Resume Car"
    }

    private fun showLetterDialog() {
        val input = EditText(this).apply {
            setText(PhotoRepository.getLoveLetter(this@MainActivity))
            hint = "Write your love letter for Kayalvizhi..."
            minLines = 3
            setPadding(48, 32, 48, 32)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("💌 Love Letter Ticker")
            .setMessage("Plays as a news-style scroll along the bottom in fullscreen:")
            .setView(input)
            .setPositiveButton("Play on Car & Fullscreen") { _, _ ->
                PhotoRepository.setLoveLetter(this, input.text.toString())
                PhotoRepository.setCarTickerEnabled(this, true)
                notifyServiceReload()
                startActivity(
                    Intent(this, HeadUnitPreviewActivity::class.java).apply {
                        putExtra(HeadUnitPreviewActivity.EXTRA_START_LETTER, true)
                    }
                )
            }
            .setNeutralButton("Send to Car Only") { _, _ ->
                PhotoRepository.setLoveLetter(this, input.text.toString())
                PhotoRepository.setCarTickerEnabled(this, true)
                notifyServiceReload()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshAnniversaryCard() {
        val stats = PhotoRepository.getAnniversaryStats(this)
        val ord = PhotoRepository.formatOrdinal(stats.nextAnniversaryNumber)
        binding.tvGreeting.text = PhotoRepository.getTimeGreeting("Kayalvizhi")
        binding.tvDaysTogether.text = "${stats.daysTogether} Days Together (Since Jan 21, 2024)"
        val bday = PhotoRepository.getNextBirthdayReminder()
        binding.tvNextBirthday.text = if (bday.isToday) {
            "🎉 Today: ${bday.name}'s Birthday!"
        } else {
            "🎂 Next Bday: ${bday.name} (${bday.dateFormatted} • ${bday.daysUntil}d)"
        }
        binding.tvNextAnniversary.text = if (stats.isAnniversaryToday) {
            "Happy $ord Anniversary Today!"
        } else {
            "${stats.daysToNextAnniversary} days until $ord Anniversary (${stats.nextDateFormatted})"
        }
    }

    private fun refreshList() {
        val photos = PhotoRepository.getPhotos(this)
        adapter.submit(photos)
        binding.tvCount.text = "${photos.size} photo(s) ready for Android Auto"
        val isEmpty = photos.isEmpty()
        binding.emptyPhotosCard.visibility = if (isEmpty) View.VISIBLE else View.GONE
        binding.rvPhotos.visibility = if (isEmpty) View.GONE else View.VISIBLE
    }

    private fun notifyServiceReload() {
        PhotoRepository.notifyCarSync(PhotoRepository.SYNC_RELOAD)
    }

    override fun onDestroy() {
        thumbExecutor.shutdownNow()
        thumbCache.evictAll()
        voiceHelper.shutdown()
        super.onDestroy()
    }

    private class PhotoAdapter(
        private val thumbCache: LruCache<String, Bitmap>,
        private val thumbExecutor: java.util.concurrent.ExecutorService,
        private val mainHandler: Handler,
        private val onRemove: (LovePhoto) -> Unit
    ) : RecyclerView.Adapter<PhotoAdapter.VH>() {

        private val items = mutableListOf<LovePhoto>()

        fun submit(newItems: List<LovePhoto>) {
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }

        class VH(val binding: ItemPhotoBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemPhotoBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.binding.ivThumb.tag = item.id
            val cached = thumbCache.get(item.id)
            if (cached != null && !cached.isRecycled) {
                holder.binding.ivThumb.setImageBitmap(cached)
            } else {
                holder.binding.ivThumb.setImageDrawable(null)
                thumbExecutor.execute {
                    val bmp = PhotoRepository.loadCarBitmap(item.file, 300)
                    if (bmp != null) {
                        thumbCache.put(item.id, bmp)
                        mainHandler.post {
                            if (holder.binding.ivThumb.tag == item.id) {
                                holder.binding.ivThumb.setImageBitmap(bmp)
                            }
                        }
                    }
                }
            }
            holder.binding.btnRemove.setOnClickListener { onRemove(item) }
        }

        override fun getItemCount(): Int = items.size
    }
}
