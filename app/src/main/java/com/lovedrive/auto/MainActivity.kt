package com.lovedrive.auto

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.lovedrive.auto.databinding.ActivityMainBinding
import com.lovedrive.auto.databinding.ItemPhotoBinding
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: PhotoAdapter
    private lateinit var voiceHelper: VoiceGreetingHelper
    private var isCarPlaying = true

    private val thumbExecutor = Executors.newFixedThreadPool(2)
    private val updateExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val thumbCache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private var latestAvailableRelease: ReleaseInfo? = null
    private var pendingInstallApk: File? = null
    private var isCheckingUpdate = false

    private val unknownSourcesLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val apk = pendingInstallApk
        if (apk != null && apk.exists() && GitHubUpdater.canInstallPackages(this)) {
            pendingInstallApk = null
            GitHubUpdater.launchApkInstaller(this, apk)
        } else if (apk != null) {
            Toast.makeText(this, "Allow 'Install unknown apps' to finish updating", Toast.LENGTH_LONG).show()
        }
    }

    private val locationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val msg = if (granted) "GPS speed enabled on car HUD" else "Showing live clock only (no GPS)"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        notifyServiceReload()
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

    private val mirrorCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val intent = Intent(this, CarMirrorService::class.java).apply {
                action = CarMirrorService.ACTION_START
                putExtra(CarMirrorService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(CarMirrorService.EXTRA_DATA, result.data)
            }
            ContextCompat.startForegroundService(this, intent)
            Toast.makeText(this, "Mirroring active on Android Auto surface", Toast.LENGTH_SHORT).show()
            updateWorkaroundButtons()
        }
    }

    private val mirrorStateListener: (String) -> Unit = { action ->
        if (action == PhotoRepository.SYNC_MIRROR_CHANGED) {
            mainHandler.post { updateWorkaroundButtons() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.mainRoot) { v, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            windowInsets
        }

        binding.tvVersionBadge.text = "v${BuildConfig.VERSION_NAME}"
        binding.tvVersionBadge.setOnClickListener {
            val cached = latestAvailableRelease
            if (cached != null) {
                showUpdateDialog(cached)
            } else {
                checkForGitHubUpdate(userInitiated = true)
            }
        }
        PhotoRepository.registerCarSyncListener(mirrorStateListener)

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

        binding.switchNightDim.isChecked = PhotoRepository.getNightDimEnabled(this)
        binding.switchNightDim.setOnCheckedChangeListener { _, isChecked ->
            PhotoRepository.setNightDimEnabled(this, isChecked)
            notifyServiceReload()
        }

        binding.switchClockSpeedHud.isChecked = PhotoRepository.getClockSpeedHudEnabled(this)
        binding.switchClockSpeedHud.setOnCheckedChangeListener { _, isChecked ->
            PhotoRepository.setClockSpeedHudEnabled(this, isChecked)
            if (isChecked && !SpeedHudHelper.hasLocationPermission(this)) {
                locationPermLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            } else {
                notifyServiceReload()
            }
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

        // Workaround #4: MediaProjection Phone-to-Car Mirroring
        binding.btnMirrorCar.setOnClickListener {
            if (CarMirrorService.isMirroringActive) {
                CarMirrorService.stopMirroring(this)
                updateWorkaroundButtons()
            } else {
                val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                mirrorCaptureLauncher.launch(mgr.createScreenCaptureIntent())
            }
        }

        // Workaround #3: Notification Access for Live Now Playing Pill
        binding.btnNowPlayingAccess.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        // Workaround #5: Live Sideload Installer Attribution & Wireless ADB Helper
        binding.btnCarSetup.setOnClickListener {
            showCarSetupDialog()
        }

        updateWorkaroundButtons()
        refreshList()

        // Automatic GitHub Releases check (respects 3-hour cooldown unless tapped manually)
        if (GitHubUpdater.shouldRunAutoCheck(this)) {
            checkForGitHubUpdate(userInitiated = false)
        }
    }

    override fun onResume() {
        super.onResume()
        updateWorkaroundButtons()
    }

    private fun checkForGitHubUpdate(userInitiated: Boolean) {
        if (isCheckingUpdate) return
        isCheckingUpdate = true
        if (userInitiated) {
            Toast.makeText(this, "Checking GitHub Releases...", Toast.LENGTH_SHORT).show()
        }

        updateExecutor.execute {
            val release = GitHubUpdater.fetchLatestRelease()
            mainHandler.post {
                isCheckingUpdate = false
                if (isFinishing || isDestroyed) return@post

                if (release == null) {
                    if (userInitiated) {
                        Toast.makeText(this, "Could not reach GitHub Releases", Toast.LENGTH_SHORT).show()
                    }
                    return@post
                }

                GitHubUpdater.markCheckedNow(this)
                if (GitHubUpdater.isNewerVersion(release.versionName, BuildConfig.VERSION_NAME)) {
                    latestAvailableRelease = release
                    binding.tvVersionBadge.text = "⬆ v${release.versionName}"
                    binding.tvVersionBadge.setTextColor(Color.parseColor("#86EFAC"))
                    showUpdateDialog(release)
                } else if (userInitiated) {
                    Toast.makeText(
                        this,
                        "Love Drive v${BuildConfig.VERSION_NAME} is up to date",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun showUpdateDialog(release: ReleaseInfo) {
        val notesPreview = if (release.releaseNotes.length > 900) {
            release.releaseNotes.take(900).trimEnd() + "…"
        } else {
            release.releaseNotes
        }

        val message = buildString {
            appendLine("Installed: v${BuildConfig.VERSION_NAME}  →  Latest: v${release.versionName}")
            appendLine()
            appendLine(notesPreview)
            appendLine()
            append("Note: If Android Auto hides Love Drive after an in-app update, re-run the Play-attributed ADB install in ⚙️ ADB.")
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("🚀 Update Available (${release.tagName})")
            .setMessage(message)
            .setPositiveButton("Download & Install") { _, _ ->
                startApkDownload(release)
            }
            .setNeutralButton("GitHub Release") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl)))
            }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun startApkDownload(release: ReleaseInfo) {
        val cancelled = AtomicBoolean(false)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad / 2)
        }
        val statusText = TextView(this).apply {
            text = "Connecting to GitHub..."
            textSize = 14f
        }
        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 100
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = pad / 2 }
        }
        container.addView(statusText)
        container.addView(progressBar)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Downloading ${release.tagName}")
            .setView(container)
            .setCancelable(false)
            .setNegativeButton("Cancel") { _, _ ->
                cancelled.set(true)
            }
            .create()
        dialog.show()

        updateExecutor.execute {
            val result = GitHubUpdater.downloadApk(
                context = this,
                downloadUrl = release.apkDownloadUrl,
                cancelled = cancelled
            ) { percent, downloadedKb, totalKb ->
                mainHandler.post {
                    if (isFinishing || isDestroyed || !dialog.isShowing) return@post
                    if (percent in 0..100 && totalKb > 0) {
                        progressBar.isIndeterminate = false
                        progressBar.progress = percent
                        statusText.text = "Downloading... $percent% ($downloadedKb / $totalKb KB)"
                    } else {
                        progressBar.isIndeterminate = true
                        statusText.text = "Downloading... $downloadedKb KB"
                    }
                }
            }

            mainHandler.post {
                if (dialog.isShowing) dialog.dismiss()
                if (isFinishing || isDestroyed) return@post

                result.onSuccess { apkFile ->
                    if (GitHubUpdater.canInstallPackages(this)) {
                        GitHubUpdater.launchApkInstaller(this, apkFile)
                    } else {
                        pendingInstallApk = apkFile
                        Toast.makeText(
                            this,
                            "Enable 'Allow from this source' to install the update",
                            Toast.LENGTH_LONG
                        ).show()
                        unknownSourcesLauncher.launch(GitHubUpdater.createUnknownSourcesIntent(this))
                    }
                }.onFailure { err ->
                    if (!cancelled.get()) {
                        Toast.makeText(
                            this,
                            "Update failed: ${err.message ?: "network error"}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    private fun updatePlayButtonLabel() {
        binding.btnTogglePlay.text = if (isCarPlaying) "⏸ Pause" else "▶ Resume"
    }

    private fun updateWorkaroundButtons() {
        binding.btnMirrorCar.text = if (CarMirrorService.isMirroringActive) "⏹ Stop Mirror" else "📺 Mirror"
        val hasNotif = NowPlayingListenerService.isPermissionGranted(this)
        binding.btnNowPlayingAccess.text = if (hasNotif) "🎵 Music ON" else "🎵 Music Pill"
    }

    private fun getInstallerPackageName(): String? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                packageManager.getInstallSourceInfo(packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                packageManager.getInstallerPackageName(packageName)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun showCarSetupDialog() {
        val installer = getInstallerPackageName() ?: "unknown (direct sideload)"
        val isPlayAttributed = installer == "com.android.vending"
        val hasMusic = NowPlayingListenerService.isPermissionGranted(this)
        val adbInstallCmd = "adb install -r -i com.android.vending LoveDrive-debug.apk"
        val adbMirrorCmd = "adb shell appops set com.lovedrive.auto PROJECT_MEDIA allow"

        val msg = buildString {
            appendLine("Installer attribution: $installer")
            appendLine(if (isPlayAttributed) "✅ Android Auto sideload trust OK" else "⚠️ Direct sideload may hide CarAppService on Android Auto.")
            appendLine()
            appendLine("Now Playing pill: ${if (hasMusic) "✅ Granted" else "❌ Tap Music Pill to grant"}")
            appendLine("Updates: Tap the v${BuildConfig.VERSION_NAME} pill at the top-right anytime to check GitHub Releases.")
            appendLine()
            appendLine("1) Play-attributed install (PC / Wireless ADB / Shizuku):")
            appendLine(adbInstallCmd)
            appendLine()
            appendLine("2) Optional silent mirror permission:")
            appendLine(adbMirrorCmd)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("⚙️ Android Auto & ADB Setup")
            .setMessage(msg)
            .setPositiveButton("Copy Install CMD") { _, _ ->
                copyToClipboard("ADB Install", adbInstallCmd)
            }
            .setNeutralButton("Copy Mirror CMD") { _, _ ->
                copyToClipboard("ADB Mirror", adbMirrorCmd)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "Copied $label command", Toast.LENGTH_SHORT).show()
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
        PhotoRepository.unregisterCarSyncListener(mirrorStateListener)
        thumbExecutor.shutdownNow()
        updateExecutor.shutdownNow()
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
