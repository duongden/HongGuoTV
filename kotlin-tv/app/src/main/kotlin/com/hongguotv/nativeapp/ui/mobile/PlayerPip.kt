// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.content.ContextCompat
import androidx.core.util.Consumer

/** 平台拒绝 1:2.39 以外的画中画比例，超出范围时收敛到上下限。 */
private fun pictureInPictureRatio(width: Int, height: Int): Pair<Int, Int> {
    if (width <= 0 || height <= 0) return 9 to 16
    val ratio = width.toDouble() / height
    return when {
        ratio > 2.39 -> 239 to 100
        ratio < 1 / 2.39 -> 100 to 239
        else -> width to height
    }
}

@Stable
internal class PlayerPictureInPicture(val supported: Boolean) {
    var active by mutableStateOf(false)
        internal set
    internal var enterAction: () -> Boolean = { false }

    fun enter(): Boolean = enterAction()
}

/**
 * 画中画（小窗播放）：播放页退出到桌面时可自动进入小窗继续播放；
 * 同时注册小窗内的播放/暂停按钮，并在离开播放页时关闭自动进入。
 */
@Composable
internal fun rememberPlayerPictureInPicture(
    autoEnterEnabled: Boolean,
    playing: Boolean,
    videoWidth: Int,
    videoHeight: Int,
    onTogglePlay: () -> Unit,
): PlayerPictureInPicture {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() as? ComponentActivity }
    val supported = remember(activity) {
        activity != null && activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }
    val pip = remember(activity) { PlayerPictureInPicture(supported) }
    val toggle by rememberUpdatedState(onTogglePlay)
    val autoEnter = autoEnterEnabled && playing
    val currentAutoEnter by rememberUpdatedState(autoEnter)
    // 切集间隙尺寸会短暂为 0，沿用上一次尺寸避免小窗比例在 9:16 与横屏之间跳变。
    val lastSize = remember(activity) { IntArray(2) }
    if (videoWidth > 0 && videoHeight > 0) {
        lastSize[0] = videoWidth
        lastSize[1] = videoHeight
    }
    val shownWidth = lastSize[0]
    val shownHeight = lastSize[1]
    if (activity == null || !supported) return pip

    @RequiresApi(Build.VERSION_CODES.O)
    fun params(autoEnter: Boolean): PictureInPictureParams {
        val (width, height) = pictureInPictureRatio(shownWidth, shownHeight)
        val intent = Intent(PipToggleAction).setPackage(context.packageName)
        val pending = PendingIntent.getBroadcast(
            context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val label = if (playing) "暂停" else "播放"
        val icon = Icon.createWithResource(
            context,
            if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
        )
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(width, height))
            .setActions(listOf(RemoteAction(icon, label, label, pending)))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    pip.enterAction = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { activity.enterPictureInPictureMode(params(autoEnter)) }.getOrDefault(false)
        } else false
    }

    DisposableEffect(activity) {
        pip.active = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            activity.isInPictureInPictureMode
        } else false
        val listener = Consumer<PictureInPictureModeChangedInfo> { pip.active = it.isInPictureInPictureMode }
        activity.addOnPictureInPictureModeChangedListener(listener)
        // Android 11 及以下用 onUserLeaveHint 作为自动进入画中画的时机。
        val leaving = Runnable {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && currentAutoEnter && !pip.active) pip.enter()
        }
        activity.addOnUserLeaveHintListener(leaving)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == PipToggleAction) toggle()
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(PipToggleAction), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose {
            activity.removeOnPictureInPictureModeChangedListener(listener)
            activity.removeOnUserLeaveHintListener(leaving)
            runCatching { context.unregisterReceiver(receiver) }
            // 关闭播放页后不再自动缩成小窗。
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching { activity.setPictureInPictureParams(params(false)) }
            }
        }
    }
    LaunchedEffect(activity, autoEnter, playing, shownWidth, shownHeight) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { activity.setPictureInPictureParams(params(autoEnter)) }
        }
    }
    return pip
}

private const val PipToggleAction = "com.hongguotv.nativeapp.action.PIP_TOGGLE"
