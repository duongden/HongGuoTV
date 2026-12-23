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
        // 否则系统抛出 ForegroundServiceDidNotStartInTimeException 杀掉主进程。
        // 因此无论本次是否需要保活，都必须先无条件置为前台，再按需撤掉通知。
        val promoted = promoteToForeground()
        val need = intent?.getBooleanExtra(EXTRA_NEED, false) == true
        if (!promoted || !need) {
            if (!promoted) onStartFailed()
            if (promoted) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
            }
            // 不调用 stopSelf()：后台断连/重连抖动时 stopSelf ↔ startForegroundService 会与
            // ServiceRecord 的 stopping 状态竞态，下一次 startForegroundService 复用旧记录却
            // 不派发 onStartCommand，最终仍触发 DidNotStartInTime。保留轻量空壳服务，
            // 下次拉起必然走 onStartCommand 并立刻 startForeground。
        }
        return START_NOT_STICKY
    }

    /** 尽最大努力完成 startForeground；通知构建或前台类型异常时逐级降级，绝不跳过这一步。 */
    private fun promoteToForeground(): Boolean {
        ensureChannel(this)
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

    companion object {
        private const val CHANNEL_ID = "hongguotv_lan_keepalive"
        private const val NOTIFICATION_ID = 4802
        private const val EXTRA_NEED = "need_foreground"

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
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

        @Volatile private var active = false
        /** 系统回收服务后短暂避开 stopping 窗口，防止立刻重拉复用旧 ServiceRecord。 */
        @Volatile private var lastStopAt = 0L

        /** 服务内部启动失败或被系统回收时复位静态状态，允许后续连接/传输变化时重新拉起。 */
        fun onStartFailed() {
            active = false
            lastStopAt = System.currentTimeMillis()
        }

        /** 由 LanHub 统一驱动：只切换前台/非前台，不再 stopService，消除服务 stopping 竞态。 */
        fun sync(context: Context, need: Boolean) {
            if (need == active) return
            if (need && System.currentTimeMillis() - lastStopAt < 1_000L) return
            val app = context.applicationContext
            // 拉起前复核活跃链路，避免「刚决定启动、业务已断开」的无谓拉起。
            if (need && !runCatching { LanHub.get(app).hasActiveLanLink() }.getOrDefault(false)) return
            active = need
            // 提前创建通知渠道，缩短 onStartCommand 在主线程上到 startForeground 的关键路径。
            runCatching { ensureChannel(app) }
            val intent = Intent(app, LanKeepAliveService::class.java).putExtra(EXTRA_NEED, need)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    app.startForegroundService(intent)
                } else {
                    app.startService(intent)
                }
            }.onFailure { e ->
                active = !need
                android.util.Log.w("LanKeepAliveService", "sync need=$need failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }
}
