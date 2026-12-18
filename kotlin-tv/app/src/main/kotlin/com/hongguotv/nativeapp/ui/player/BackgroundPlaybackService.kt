// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.hongguotv.nativeapp.ui.ComposeActivity

/** 通知栏/锁屏播控与播放页之间的轻量桥接。 */
internal object BackgroundPlaybackBridge {
    interface Listener {
        fun onTogglePlay()
        fun onNextEpisode()
        fun onPreviousEpisode()
        fun onStopBackground()
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var listener: Listener? = null

    fun attach(next: Listener?) {
        listener = next
    }

    fun dispatchTogglePlay() { mainHandler.post { listener?.onTogglePlay() } }
    fun dispatchNext() { mainHandler.post { listener?.onNextEpisode() } }
    fun dispatchPrevious() { mainHandler.post { listener?.onPreviousEpisode() } }
    fun dispatchStop() { mainHandler.post { listener?.onStopBackground() } }
}

/**
 * 后台播放（息屏听剧）前台服务：保持进程与音频播放存活，并提供通知栏 / 锁屏播控。
 * 使用平台 MediaSession，不额外引入依赖。
 */
class BackgroundPlaybackService : Service() {
    private var mediaSession: MediaSession? = null
    private var published: PlaybackNotification? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        mediaSession = MediaSession(this, "HongguoBackgroundPlayback").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = BackgroundPlaybackBridge.dispatchTogglePlay()
                override fun onPause() = BackgroundPlaybackBridge.dispatchTogglePlay()
                override fun onSkipToNext() = BackgroundPlaybackBridge.dispatchNext()
                override fun onSkipToPrevious() = BackgroundPlaybackBridge.dispatchPrevious()
                override fun onStop() = BackgroundPlaybackBridge.dispatchStop()
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> {
                BackgroundPlaybackBridge.dispatchTogglePlay()
                return START_NOT_STICKY
            }
            ACTION_NEXT -> {
                BackgroundPlaybackBridge.dispatchNext()
                return START_NOT_STICKY
            }
            ACTION_PREV -> {
                BackgroundPlaybackBridge.dispatchPrevious()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                BackgroundPlaybackBridge.dispatchStop()
                stop()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SYNC -> {
                val initial = pendingStart
                pendingStart = null
                val desired = requestedNotification
                // 取消请求时也要先 startForeground 才能安全停止。
                val notification = desired ?: initial ?: PlaybackNotification("鸿果短剧", "", false, false, false)
                if (publish(notification, starting = true) && desired != null) {
                    running = this
                } else {
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun publish(status: PlaybackNotification, starting: Boolean = false): Boolean {
        if (!starting && published == status) return true
        val (title, subtitle, playing, hasPrev, hasNext) = status
        val notification = buildNotification(title, subtitle, playing, hasPrev, hasNext)
        return try {
            updateMediaSession(title, subtitle, playing, hasPrev, hasNext)
            if (starting) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            } else {
                getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification)
            }
            published = status
            true
        } catch (_: RuntimeException) {
            if (running === this) running = null
            stopSelf()
            false
        }
    }

    override fun onDestroy() {
        if (running === this) running = null
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun updateMediaSession(title: String, subtitle: String, playing: Boolean, hasPrev: Boolean, hasNext: Boolean) {
        val session = mediaSession ?: return
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
                .build()
        )
        var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP
        if (hasPrev) actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if (hasNext) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
        val state = PlaybackState.Builder()
            .setActions(actions)
            .setState(
                if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                if (playing) 1f else 0f,
            )
            .build()
        session.setPlaybackState(state)
    }

    private fun buildNotification(title: String, subtitle: String, playing: Boolean, hasPrev: Boolean, hasNext: Boolean): Notification {
        val launchIntent = Intent(this, ComposeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this, 0, launchIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(contentPending)
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)

        val compactIndices = mutableListOf<Int>()
        var actionIndex = 0
        if (hasPrev) {
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_media_previous),
                    "上一集",
                    serviceAction(ACTION_PREV, 1),
                ).build()
            )
            compactIndices += actionIndex++
        }
        builder.addAction(
            Notification.Action.Builder(
                Icon.createWithResource(this, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play),
                if (playing) "暂停" else "播放",
                serviceAction(ACTION_TOGGLE, 2),
            ).build()
        )
        compactIndices += actionIndex++
        if (hasNext) {
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_media_next),
                    "下一集",
                    serviceAction(ACTION_NEXT, 3),
                ).build()
            )
            compactIndices += actionIndex++
        }
        builder.addAction(
            Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                "停止",
                serviceAction(ACTION_STOP, 4),
            ).build()
        )

        val style = Notification.MediaStyle()
            .setShowActionsInCompactView(*compactIndices.take(3).toIntArray())
        mediaSession?.sessionToken?.let { style.setMediaSession(it) }
        builder.style = style
        return builder.build()
    }

    private fun serviceAction(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, BackgroundPlaybackService::class.java).setAction(action)
        return PendingIntent.getService(
            this, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "后台听剧播放",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "开启后台播放后，在锁屏与通知栏控制短剧播放"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private data class PlaybackNotification(
        val title: String,
        val subtitle: String,
        val playing: Boolean,
        val hasPrev: Boolean,
        val hasNext: Boolean,
    )

    companion object {
        private const val CHANNEL_ID = "hongguotv_background_playback"
        private const val NOTIFICATION_ID = 4801
        private const val ACTION_SYNC = "com.hongguotv.nativeapp.action.BG_SYNC"
        private const val ACTION_TOGGLE = "com.hongguotv.nativeapp.action.BG_TOGGLE"
        private const val ACTION_NEXT = "com.hongguotv.nativeapp.action.BG_NEXT"
        private const val ACTION_PREV = "com.hongguotv.nativeapp.action.BG_PREV"
        private const val ACTION_STOP = "com.hongguotv.nativeapp.action.BG_STOP"
        // 播放页与服务同进程、同主线程，直接共享状态。
        private var requestedNotification: PlaybackNotification? = null
        private var pendingStart: PlaybackNotification? = null
        private var running: BackgroundPlaybackService? = null
        /** 用户点了通知栏「停止」：暂停期间不再自动拉起通知，恢复播放后再出现。 */
        private var stoppedByUser = false

        fun sync(
            context: Context,
            title: String,
            subtitle: String,
            playing: Boolean,
            hasPrev: Boolean,
            hasNext: Boolean,
            canStart: Boolean,
        ) {
            if (stoppedByUser) {
                if (!playing) return
                stoppedByUser = false
            }
            val status = PlaybackNotification(title, subtitle, playing, hasPrev, hasNext)
            requestedNotification = status
            running?.let { service ->
                service.publish(status)
                return
            }
            if (!canStart || pendingStart != null) return
            pendingStart = status
            val app = context.applicationContext
            val intent = Intent(app, BackgroundPlaybackService::class.java).setAction(ACTION_SYNC)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    app.startForegroundService(intent)
                } else {
                    app.startService(intent)
                }
            }.onFailure { pendingStart = null }
        }

        fun stop() {
            stoppedByUser = false
            requestedNotification = null
            val service = running ?: return
            running = null
            service.stopSelf()
        }

        /** 用户在通知栏点了「停止」：立即收起通知，并且暂停期间不再拉起。 */
        fun userStop() {
            stoppedByUser = true
            requestedNotification = null
            val service = running ?: return
            running = null
            service.stopSelf()
        }
    }
}
