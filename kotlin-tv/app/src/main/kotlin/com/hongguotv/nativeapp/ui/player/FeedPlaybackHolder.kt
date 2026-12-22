// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.player

import androidx.compose.runtime.mutableStateOf

/**
 * 暗场首页（视频流）共享播放会话的进程级持有者。
 *
 * 之前会话挂在 MobileAppContent 的 remember + DisposableEffect(Unit) 上：任何导致该
 * 组合子树重建/切换页面的时序（返回首页、路由切换、主题包装重组等）都会把刚建好的
 * 会话 release 掉。日志实证：返回首页后 PlayerSession 创建 120ms 内即被释放，
 * mediaItemCount=0，随后首页没有可用共享会话，试看退化成自建 ExoPlayer，
 * 进全屏又另建一个 PlayerSession —— 卡片定格封面、声音在播，进全屏出现两路声音。
 *
 * 这里把会话提升为进程级单例（与 LanHub / VM 同生命周期），路由切换、组合重建
 * 都不释放，只在 Activity 真正结束或用户离开沉浸主题时显式 [release]。
 */
object FeedPlaybackHolder {
    private val _session = mutableStateOf<PlayerSession?>(null)

    /** Compose State 读取入口：会话创建/释放会触发首页重组。 */
    val session: PlayerSession?
        get() = _session.value

    /** 取仍在运行的共享会话；已释放或不存在时用 [factory] 创建一个。 */
    @Synchronized
    fun getOrCreate(factory: () -> PlayerSession?): PlayerSession? {
        val current = _session.value
        if (current != null && !current.isReleased) return current
        val created = factory() ?: return null
        if (created.isReleased) return null
        _session.value = created
        return created
    }

    @Synchronized
    fun release() {
        val current = _session.value
        _session.value = null
        if (current != null && !current.isReleased) {
            runCatching { current.release() }
        }
    }
}
