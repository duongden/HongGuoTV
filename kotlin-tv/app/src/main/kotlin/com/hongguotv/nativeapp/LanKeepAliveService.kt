// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.hongguotv.nativeapp.ui.ComposeActivity

/**
 * 局域网后台保活前台服务（仅手机端、仅在后台且已连电视或有在途传输时存在）。
 *
 * 切后台后普通后台进程会被 Doze / 厂商省电冻结主线程 Handler 与 socket 读写，
 * 15 秒内收不到 PONG 就被判定掉线；前台服务把进程提到可见优先级，
 * 配合 LanHub 的 PARTIAL_WAKE_LOCK + WIFI_MODE_FULL_HIGH_PERF + MulticastLock，
 * 让心跳、副屏播控、视频流转与文件传输在后台持续可用。
 * 无连接且无传输时不启动；回前台或连接断开立即停止，不长期占通知栏。
 */
class LanKeepAliveService : Service() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android 8+ 硬性要求：startForegroundService() 后必须在数秒内调用 startForeground()，
        // 否则系统直接抛出 ForegroundServiceDidNotStartInTimeException 杀掉主进程。
        // 因此无论此刻业务上是否还需要保活，都必须先无条件把服务置为前台，再决定是否立刻自停。
        val promoted = promoteToForeground()
        // 系统重建服务或启动竞态期间已无连接/传输时，先置前台再自停，避免空挂通知。
        val stillNeeded = runCatching { LanHub.get(this).hasActiveLanLink() }.getOrDefault(false)
        if (!promoted || !stillNeeded) {
            onStartFailed()
            if (promoted) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
            }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** 尽最大努力完成 startForeground；通知构建或前台类型异常时逐级降级，绝不跳过这一步。 */
    private fun promoteToForeground(): Boolean {
        ensureChannel()
        val notification = runCatching { buildNotification() }.getOrNull() ?: minimalNotification() ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (runCatching {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            }.isSuccess) return true
        }
        return runCatching {
            @Suppress("DEPRECATION")
            startForeground(NOTIFICATION_ID, notification)
        }.isSuccess
    }

    private fun minimalNotification(): Notification? = runCatching {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        builder.setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("红果TV 局域网互联")
            .build()
    }.getOrNull()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        // 系统回收服务时 LanHub 未必会走 sync(false)，必须复位静态标志，
        // 否则后续后台重连成功时 sync(true) 会因 active 仍为 true 直接跳过、永不拉起。
        onStartFailed()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val launchIntent = Intent(this, ComposeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = runCatching {
            PendingIntent.getActivity(
                this, 0, launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }.getOrNull()
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("红果TV 局域网互联")
            .setContentText("与电视保持连接，切后台不掉线")
            .apply { if (contentPending != null) setContentIntent(contentPending) }
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "局域网互联保活",
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = "手机切后台时保持与电视的连接，用于视频流转、副屏播控与文件传送"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "hongguotv_lan_keepalive"
        private const val NOTIFICATION_ID = 4802

        @Volatile private var active = false

        /** 服务内部启动失败或自停时复位静态状态，允许后续连接/传输变化时重新拉起。 */
        fun onStartFailed() {
            active = false
        }

        /** 由 LanHub 统一驱动，只需要在后台保持连接/传输时存活。 */
        fun sync(context: Context, need: Boolean) {
            if (need == active) return
            val app = context.applicationContext
            // 拉起前复核活跃链路，避免「刚决定启动、业务已断开」造成服务起来即自停。
            if (need && !runCatching { LanHub.get(app).hasActiveLanLink() }.getOrDefault(false)) return
            active = need
            val intent = Intent(app, LanKeepAliveService::class.java)
            runCatching {
                if (need) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        app.startForegroundService(intent)
                    } else {
                        app.startService(intent)
                    }
                } else {
                    app.stopService(intent)
                }
            }.onFailure { active = !need }
        }
    }
}
