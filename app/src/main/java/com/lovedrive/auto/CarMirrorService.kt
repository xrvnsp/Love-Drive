package com.lovedrive.auto

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Surface
import androidx.core.app.NotificationCompat

class CarMirrorService : Service() {

    companion object {
        const val ACTION_START = "com.lovedrive.auto.MIRROR_START"
        const val ACTION_STOP = "com.lovedrive.auto.MIRROR_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "result_data"
        private const val CHANNEL_ID = "love_drive_mirror"
        private const val NOTIF_ID = 6501

        @Volatile
        private var instance: CarMirrorService? = null

        @Volatile
        var isMirroringActive: Boolean = false
            private set

        fun attachCarSurface(surface: Surface, width: Int, height: Int, dpi: Int): Boolean {
            return instance?.bindVirtualDisplay(surface, width, height, dpi) == true
        }

        fun detachCarSurface() {
            instance?.releaseVirtualDisplay()
        }

        fun stopMirroring(context: Context) {
            val intent = Intent(context, CarMirrorService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
                instance?.stopSelfSafely()
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            mainHandler.post {
                stopSelfSafely()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelfSafely()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_DATA)
                }
                if (resultCode != Activity.RESULT_OK || data == null) {
                    stopSelfSafely()
                    return START_NOT_STICKY
                }
                // Android 14/15 requires startForeground with MEDIA_PROJECTION type BEFORE getMediaProjection
                startMirrorForeground()
                val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                try {
                    releaseProjection()
                    val proj = mgr.getMediaProjection(resultCode, data)
                    if (proj == null) {
                        stopSelfSafely()
                        return START_NOT_STICKY
                    }
                    // Android 14/15 requires registering a callback BEFORE createVirtualDisplay
                    proj.registerCallback(projectionCallback, mainHandler)
                    mediaProjection = proj
                    isMirroringActive = true
                    PhotoRepository.notifyCarSync(PhotoRepository.SYNC_MIRROR_CHANGED)
                } catch (_: Exception) {
                    stopSelfSafely()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startMirrorForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Love Drive Car Mirror",
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)

        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_love_drive)
            .setContentTitle("Love Drive Mirroring Active")
            .setContentText("Projecting phone screen to Android Auto surface")
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    @Synchronized
    private fun bindVirtualDisplay(surface: Surface, width: Int, height: Int, dpi: Int): Boolean {
        val proj = mediaProjection ?: return false
        if (!surface.isValid) return false
        releaseVirtualDisplay()
        return try {
            val safeDpi = dpi.coerceIn(120, 480)
            virtualDisplay = proj.createVirtualDisplay(
                "LoveDriveCarMirror",
                width.coerceAtLeast(320),
                height.coerceAtLeast(240),
                safeDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surface,
                null,
                mainHandler
            )
            virtualDisplay != null
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    private fun releaseVirtualDisplay() {
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null
    }

    @Synchronized
    private fun releaseProjection() {
        releaseVirtualDisplay()
        try {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null
    }

    private fun stopSelfSafely() {
        isMirroringActive = false
        releaseProjection()
        PhotoRepository.notifyCarSync(PhotoRepository.SYNC_MIRROR_CHANGED)
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        stopSelf()
    }

    override fun onDestroy() {
        isMirroringActive = false
        releaseProjection()
        if (instance === this) instance = null
        super.onDestroy()
    }
}
