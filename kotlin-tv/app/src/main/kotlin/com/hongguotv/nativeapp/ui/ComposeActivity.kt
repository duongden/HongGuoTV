// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.widget.ScrollView
import android.widget.TextView
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.view.WindowCompat
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.hongguotv.nativeapp.ui.data.AppViewModel
import com.hongguotv.nativeapp.CrashReporter
import com.hongguotv.nativeapp.DeviceForm
import com.hongguotv.nativeapp.DeviceFormDetector
import com.hongguotv.nativeapp.DeviceFormPrefs
import com.hongguotv.nativeapp.ui.data.IdleStage
import com.hongguotv.nativeapp.ui.mobile.MobileApp
import com.hongguotv.nativeapp.ui.player.PlaybackDiagnostics
import com.hongguotv.nativeapp.ui.theme.HongguoTheme

/**
 * 全应用唯一的 Activity。所有页面由 Compose 承载，
 * 播放器、详情、搜索之间共享同一个 ViewModel，切换页面不再重建整棵视图树。
 */
class ComposeActivity : ComponentActivity() {

    private val viewModel: AppViewModel by viewModels()

    /** 单包自适应：TV 走原大屏界面并锁横屏，手机走移动端界面（竖屏为主，播放页可旋转）。 */
    private val isTvDevice: Boolean by lazy { DeviceFormDetector.detect(this) == DeviceForm.TV }

    /**
     * 无人观看两阶段：正常 → 变暗 → 交给系统。
     *
     * 无操作 10 分钟画面压暗（内容还在，只是变暗）；再暗 10 分钟仍无操作，只撤掉常亮锁，
     * 之后是否息屏、待机、关机全部交给盒子系统的休眠策略和电视自身的无操作策略判定。
     *
     * 刻意不做「全黑」：整屏纯黑会被当成应用崩了、电视坏了，用户第一反应是拔电源。
     * 应用不调用任何电源接口、不修改系统设置、也不自己退出。
     *
     * 播放中（含缓冲）绝不介入：只要还在播，就持续刷新计时并保持常亮与正常亮度。
     */
    private val idleHandler = Handler(Looper.getMainLooper())
    private var lastInteractionAt = SystemClock.elapsedRealtime()
    private var idleStage = IdleStage.NONE
    private var screenOnLockReleased = false
    private var idleTicking = false
    /**
     * 变暗唤醒时已吞掉这次按键的时间窗（elapsedRealtime 毫秒）与「还没等到 UP」标记。
     *
     * 不用「等 UP 到达再复位」的布尔标记：个别遥控器/系统会把 UP 吞掉，一旦等不到 UP，
     * 标记会永久为真，应用从此再也收不到任何按键。用短时间窗，超时自动失效。
     */
    private var swallowKeyUpUntil = 0L
    private var swallowKeyPending = false

    /** 触摸（鼠标/触屏遥控器）唤醒时的手势吞掉窗口，同一次手势的 MOVE/UP 一并丢弃。 */
    private var swallowTouchUntil = 0L

    private val idleTick = object : Runnable {
        override fun run() {
            if (!idleTicking) return
            evaluateIdle()
            idleHandler.postDelayed(this, IDLE_TICK_MS)
        }
    }

    /**
     * 遥控器按键统一走这里打点；onUserInteraction 只覆盖触摸，收不到遥控器。
     *
     * 变暗时，第一下按键只用来点亮，不再传给界面：画面暗着的时候用户根本看不清
     * 焦点在哪，按一下返回可能直接退回桌面。音量/静音键例外——它们不改界面状态，
     * 点亮的同时照常生效，否则调音量得按两次。
     */
    @SuppressLint("RestrictedApi") // 重写系统分发方法并调 super，ComponentActivity 的 RestrictTo 不影响子类覆盖
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val now = SystemClock.elapsedRealtime()
        when (event.action) {
            KeyEvent.ACTION_UP -> {
                if (swallowKeyPending) {
                    swallowKeyPending = false
                    if (now <= swallowKeyUpUntil) return true
                }
                return super.dispatchKeyEvent(event)
            }

            KeyEvent.ACTION_DOWN -> {
                val wasIdle = idleStage != IdleStage.NONE || screenOnLockReleased
                noteUserInteraction()
                if (wasIdle) {
                    if (event.keyCode in AudioKeyCodes) return super.dispatchKeyEvent(event)
                    swallowKeyUpUntil = now + WAKE_SWALLOW_MS
                    swallowKeyPending = true
                    return true
                }
                // 长按产生的重复 DOWN 属于刚才那次被吞的按键，一并吞掉；
                // 但用户松开后立刻又按的一下（repeatCount == 0）必须放行，否则连按会丢键。
                if (swallowKeyPending) {
                    if (event.repeatCount > 0) {
                        swallowKeyUpUntil = now + WAKE_SWALLOW_MS
                        return true
                    }
                    // 新的一次按键：上次那个 UP 大概被系统吞了，先清标记再放行。
                    swallowKeyPending = false
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * 触摸同理：变暗时的第一下手势只唤醒，不落到界面。
     * 否则画面暗着看不出焦点，鼠标点一下就可能点在「退出」或直接提交预约。
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            if (idleStage != IdleStage.NONE || screenOnLockReleased) {
                noteUserInteraction()
                swallowTouchUntil = now + WAKE_SWALLOW_MS
                return true
            }
            // 新手势开始：上一次唤醒留下的窗口立刻失效，否则会连带吞掉这一次的 MOVE/UP。
            swallowTouchUntil = 0L
        } else if (now <= swallowTouchUntil) {
            // 同一次手势里 DOWN 已被吞，后续 MOVE/UP 也一并丢弃，避免残缺事件进入界面。
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        noteUserInteraction()
    }

    private fun noteUserInteraction() {
        lastInteractionAt = SystemClock.elapsedRealtime()
        if (idleStage != IdleStage.NONE || screenOnLockReleased) restoreFromIdle()
    }

    private fun evaluateIdle() {
        // 播放中（含缓冲）：持续视为有活动，看一整天也不会进入下一阶段。
        if (viewModel.playbackActive.value) {
            lastInteractionAt = SystemClock.elapsedRealtime()
            if (idleStage != IdleStage.NONE || screenOnLockReleased) restoreFromIdle()
            return
        }
        val idleMs = SystemClock.elapsedRealtime() - lastInteractionAt
        when (idleStage) {
            IdleStage.NONE -> if (idleMs >= IDLE_DIM_AFTER_MS) enterDim()
            // 变暗后维持画面不变，只把常亮锁还回去。releaseScreenOnLock 自带幂等，
            // 这里每 5 秒调一次也只会真正执行一次。
            IdleStage.DIM -> if (idleMs >= IDLE_HANDOFF_AFTER_MS) releaseScreenOnLock()
        }
    }

    /** 第一阶段：变暗。画面还在，只是压暗，半睡的人仍能看清在放什么。 */
    private fun enterDim() {
        idleStage = IdleStage.DIM
        viewModel.setIdleStage(IdleStage.DIM)
        runCatching {
            window.attributes = window.attributes.apply { screenBrightness = DIM_BRIGHTNESS }
        }
    }

    /**
     * 放手给系统：去掉常亮锁后，盒子会按自己的息屏时间进入待机；HDMI 断流后由电视
     * 自己决定是否无信号关机。画面停在变暗状态不再变化，这一步之后应用不做任何干预。
     */
    private fun releaseScreenOnLock() {
        if (screenOnLockReleased) return
        screenOnLockReleased = true
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun restoreFromIdle() {
        if (idleStage != IdleStage.NONE) {
            idleStage = IdleStage.NONE
            viewModel.setIdleStage(IdleStage.NONE)
            runCatching {
                window.attributes = window.attributes.apply { screenBrightness = -1f }
            }
        }
        if (screenOnLockReleased) {
            screenOnLockReleased = false
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun onStart() {
        super.onStart()
        LanRemoteActivityHolder.current = this
        // 手机和 TV 都要弹：放在 isTvDevice 早退之前。
        showCrashReportIfAny()
        if (!isTvDevice) return
        // 回到前台：无条件复位。不能只看本实例字段——Activity 重建后字段是默认值，
        // 而 ViewModel 里可能还停在变暗阶段，两边不同步会让按键唤不醒。
        lastInteractionAt = SystemClock.elapsedRealtime()
        idleStage = IdleStage.NONE
        viewModel.setIdleStage(IdleStage.NONE)
        // 上一次在前台留下的「已吞一次按键」状态一并清掉，否则回来后第一下按键的 UP 会被误吞。
        swallowKeyPending = false
        swallowKeyUpUntil = 0L
        swallowTouchUntil = 0L
        runCatching {
            window.attributes = window.attributes.apply { screenBrightness = -1f }
        }
        if (screenOnLockReleased) {
            screenOnLockReleased = false
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        idleTicking = true
        idleHandler.removeCallbacks(idleTick)
        idleHandler.postDelayed(idleTick, IDLE_TICK_MS)
    }

    /** 闪退后重开直接弹崩溃栈，省去连 adb 抓 logcat。报告读一次即删。 */
    private fun showCrashReportIfAny() {
        if (isFinishing || isDestroyed) return
        val report = CrashReporter.consumeReport(this) ?: return
        val body = TextView(this).apply {
            text = report
            textSize = 11f
            setTextIsSelectable(true)
            setPadding(28, 18, 28, 18)
        }
        val scroll = ScrollView(this).apply { addView(body) }
        AlertDialog.Builder(this)
            .setTitle("上次闪退日志（可复制）")
            .setView(scroll)
            .setPositiveButton("复制全部") { _, _ ->
                runCatching {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("闪退日志", report))
                    viewModel.toast("已复制，可粘贴发给开发")
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    override fun onStop() {
        if (LanRemoteActivityHolder.current === this) LanRemoteActivityHolder.current = null
        super.onStop()
        if (!isTvDevice) return
        idleTicking = false
        idleHandler.removeCallbacks(idleTick)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 崩溃捕获：必须在 ViewModel / JS runtime 创建之前装好。只落盘 + 弹窗，
        // 崩溃行为交回系统默认 handler，不改变应用正常运行逻辑。
        CrashReporter.install(applicationContext)
        // 覆盖安装后的内存态残留修复：新 APK 复用旧进程时，进程内单例（HongguoJsStore 脚本门面、
        // JsRuntimeThreads 常驻 runtime 池、取流缓存）仍是旧版本遗留，与新代码不匹配，
        // 表现为剧场/播放/feed 一直缓冲，用户关机重启后才恢复。这里在 ViewModel 与 JS runtime
        // 创建之前检测 APK 版本变化，主动重启一次进程，等价于用户关机重启，无需手动操作。
        // 运行期 close/recreate QuickJS runtime 会触发 native 层 static 引用竞态（SIGABRT），
        // 因此只能靠进程重启来彻底清空内存态——这是唯一安全的"重建"方式。
        if (restartForNewApkVersion()) return
        // 电视设备「仅试用一次手机界面」：真冷启动时消费标记，自动回归电视界面。
        // 用 savedInstanceState == null 区分：recreate（切到手机界面那次）时非 null，不消费，
        // 保证用户这一次确实停在手机界面；下次用户关机/杀进程后重开才是真正的回归。
        if (savedInstanceState == null) {
            DeviceFormPrefs.consumePhoneTrial(this)
        }
        PlaybackDiagnostics.initialize(applicationContext)
        if (!isTvDevice) {
            setupPhoneWindow()
            setContent {
                Box(Modifier.fillMaxSize()) {
                    MobileApp(viewModel)
                }
            }
            return
        }
        // TV：沿用原有全屏、常亮与空闲变暗逻辑。
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        applyFullscreen()
        // 在组合外读取初值：Compose 中不应直接读 StateFlow.value（会读不到最新值且触发 lint）。
        val initialUiScale = viewModel.state.value.uiScale
        setContent {
            // 界面缩放：主题只订阅 uiScale 这一个字段，避免整棵 AppState 的高频变化
            // （toast/首页列表等）也都触发这一层重组。改动缩放后 distinctUntilChanged
            // 只在数值真正变化时发射，立即按新系数重组整棵视图树。
            val uiScale by remember(viewModel) {
                viewModel.state.map { it.uiScale }.distinctUntilChanged()
            }.collectAsStateWithLifecycle(initialValue = initialUiScale)
            // 无人观看三阶段：遮罩放在 Activity 这一层，不受各页面布局（padding/AnimatedContent）
            // 影响；同时把阶段与唤醒回调提供给公共弹窗（Dialog 是独立 Window，盖不到）。
            val idleStage by viewModel.idleStage.collectAsStateWithLifecycle()
            // 固定实例，避免每次重组给 CompositionLocal 塞新 lambda、连带所有弹窗重组。
            val idleWakeup: () -> Unit = remember { { noteUserInteraction() } }
            CompositionLocalProvider(
                LocalIdleStage provides idleStage,
                LocalIdleWakeup provides idleWakeup,
            ) {
                Box(Modifier.fillMaxSize()) {
                    HongguoTheme(userScale = uiScale / 100f) {
                        HongguoApp(viewModel)
                    }
                    IdleStageOverlay(idleStage)
                }
            }
        }
    }

    /**
     * 手机端窗口初始化：全面屏绘制（内容延伸到状态栏/导航栏后方，由各页面按 insets 留白），
     * 默认锁竖屏；进入播放页后由 MobilePlayerScreen 按需切换横屏/传感器方向，退出播放页恢复竖屏。
     * 不使用 TV 的「常亮 + 空闲变暗」策略——手机休眠完全交给系统电源管理。
     */
    @Suppress("DEPRECATION")
    private fun setupPhoneWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // statusBarColor/navigationBarColor 在新 API 弃用，但全面屏透明配色在各系统版本仍需它们，
        // 无等价替代；保留原行为，仅抑制编译警告。
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        // 窗口底色与手机端当前主题一致，避免冷启动瞬间闪出 TV 主题的底色。
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(phoneCanvasColor()))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    /** 按手机端已保存的主题偏好取启动窗口底色（默认沉浸暗场 · 深色）。 */
    private fun phoneCanvasColor(): Int {
        val prefs = getSharedPreferences("mobile_ui_prefs", MODE_PRIVATE)
        val style = prefs.getString("theme_style", null)
        val mode = prefs.getString("theme_mode", null)
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val dark = when (mode) {
            "light" -> false
            "dark" -> true
            else -> systemDark
        }
        return when (style) {
            "warm" -> if (dark) 0xFF1A1512.toInt() else 0xFFFCF8F4.toInt()
            "cards" -> if (dark) 0xFF0F1012.toInt() else 0xFFF3F4F6.toInt()
            else -> if (dark) 0xFF0E0E11.toInt() else 0xFFF6F6F8.toInt()
        }
    }

    /**
     * APK 覆盖安装/更新后主动重启进程一次，清空残留的旧内存态。
     *
     * 判定用系统的 lastUpdateTime（每次安装/覆盖都会更新），而不是 versionCode：
     * 这样本次「首次引入」时，用户即使是从没有本机制的旧版覆盖升级上来，
     * 也能被正确识别为一次覆盖安装并重启。SharedPreferences 只记「已为哪次安装时间
     * 处理过」，重启后的新进程读到相同值便不再重启，杜绝死循环。
     *
     * - 全新安装（lastUpdateTime == firstInstallTime，且首次运行本机制）：无旧 runtime
     *   可残留，只记录、不重启。
     * - 覆盖安装 / 应用内更新：先同步 commit 记录，再重启进程。
     * - 普通冷启动：安装时间未变且已处理过，不做任何事。
     *
     * @return  true 表示已发起重启，调用方应立即停止本次 onCreate 的后续初始化。
     */
    private fun restartForNewApkVersion(): Boolean {
        val ctx = applicationContext
        val info = try {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        } catch (e: Exception) {
            return false
        }
        val updateTime = info.lastUpdateTime
        val prefs = ctx.getSharedPreferences("app-runtime-version", android.content.Context.MODE_PRIVATE)
        val handled = prefs.getLong("handled_update_time", -1L)
        // 这次安装/更新已经处理过（含重启后的新进程）→ 直接进入正常初始化。
        if (handled == updateTime) return false

        // 全新安装且首次运行本机制：没有旧 runtime 残留，只记录不重启。
        if (handled < 0L && info.lastUpdateTime == info.firstInstallTime) {
            prefs.edit().putLong("handled_update_time", updateTime).commit()
            return false
        }

        // 覆盖安装 / 更新：先同步落盘，避免新进程重复重启。
        prefs.edit().putLong("handled_update_time", updateTime).commit()
        val launch = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
        } ?: return false
        startActivity(launch)
        finish()
        android.os.Process.killProcess(android.os.Process.myPid())
        return true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && isTvDevice) applyFullscreen()
    }

    private fun applyFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        // 刘海屏适配：允许画面延伸到屏幕短边（横屏时即左右两侧）的挖孔/刘海区域，
        // 消除黑边。SHORT_EDGES 只铺满短边、不碰长边状态栏，最适合横屏全屏播放。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private companion object {
        /** T1：无操作 10 分钟，进入变暗（画面还在，只是压暗）。 */
        const val IDLE_DIM_AFTER_MS = 10 * 60_000L

        /** T2：再暗 10 分钟仍无操作（累计 20 分钟），撤掉常亮锁，把息屏/待机/关机交给系统。 */
        const val IDLE_HANDOFF_AFTER_MS = IDLE_DIM_AFTER_MS + 10 * 60_000L

        /** 检测粒度：5 秒一次，两个阈值都是分钟级，没必要更密。 */
        const val IDLE_TICK_MS = 5_000L

        /** 变暗阶段的窗口亮度。交给系统后不再改动，也不压到 0——不做全黑。 */
        const val DIM_BRIGHTNESS = 0.16f

        /** 变暗唤醒时吞掉按键的时间窗：覆盖一次按下+抬起，超时自动失效，避免永久吞键。 */
        const val WAKE_SWALLOW_MS = 800L
    }
}

/** 局域网遥控注入 KeyEvent 时取当前前台 Activity；不依赖 activePlayer，首页/菜单/播放页都能导航。 */
internal object LanRemoteActivityHolder {
    @Volatile
    var current: ComposeActivity? = null
}
