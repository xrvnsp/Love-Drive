package com.lovedrive.auto

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.atomic.AtomicReference

data class NowPlayingTrack(
    val title: String,
    val artist: String,
    val isPlaying: Boolean
)

class NowPlayingListenerService : NotificationListenerService() {

    companion object {
        private val currentRef = AtomicReference<NowPlayingTrack?>(null)

        fun getCurrentTrack(): NowPlayingTrack? = currentRef.get()

        fun isPermissionGranted(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            return enabled.contains(context.packageName)
        }
    }

    private var sessionManager: MediaSessionManager? = null
    private val activeControllers = mutableListOf<MediaController>()

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            refreshActiveTrack()
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            refreshActiveTrack()
        }
    }

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            rebindControllers(controllers ?: emptyList())
            refreshActiveTrack()
        }

    override fun onListenerConnected() {
        super.onListenerConnected()
        try {
            val mgr = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            sessionManager = mgr
            val cn = ComponentName(this, NowPlayingListenerService::class.java)
            mgr.addOnActiveSessionsChangedListener(sessionsChangedListener, cn)
            rebindControllers(mgr.getActiveSessions(cn))
            refreshActiveTrack()
        } catch (_: SecurityException) {
            currentRef.set(null)
        }
    }

    override fun onListenerDisconnected() {
        cleanupControllers()
        try {
            sessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        } catch (_: Exception) {
        }
        currentRef.set(null)
        PhotoRepository.notifyCarSync(PhotoRepository.SYNC_NOW_PLAYING)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        refreshActiveTrack()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        refreshActiveTrack()
    }

    private fun rebindControllers(controllers: List<MediaController>) {
        cleanupControllers()
        for (c in controllers) {
            if (c.packageName == packageName) continue
            try {
                c.registerCallback(controllerCallback)
                activeControllers.add(c)
            } catch (_: Exception) {
            }
        }
    }

    private fun cleanupControllers() {
        for (c in activeControllers) {
            try {
                c.unregisterCallback(controllerCallback)
            } catch (_: Exception) {
            }
        }
        activeControllers.clear()
    }

    private fun refreshActiveTrack() {
        var playingTrack: NowPlayingTrack? = null
        for (c in activeControllers) {
            val state = c.playbackState?.state
            val isPlaying = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING
            if (!isPlaying) continue
            val meta = c.metadata ?: continue
            val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
            val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim().orEmpty()
            if (title.isNotEmpty()) {
                playingTrack = NowPlayingTrack(title = title, artist = artist, isPlaying = true)
                break
            }
        }
        val prev = currentRef.getAndSet(playingTrack)
        if (prev != playingTrack) {
            PhotoRepository.notifyCarSync(PhotoRepository.SYNC_NOW_PLAYING)
        }
    }

    override fun onDestroy() {
        cleanupControllers()
        try {
            sessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }
}
