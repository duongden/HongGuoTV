// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.player

import java.util.concurrent.CopyOnWriteArrayList

/**
 * 进程内播放互斥：同一时刻只允许一个音频源出声。
 *
 * 背景：暗场首页的共享会话、全屏播放页自建会话、以及尚未切共享模式的轻量试看预览
 * 都可能各自持有 ExoPlayer。只要有一条路径漏停旧实例（如首页停稳切剧被跳过、
 * 从详情覆盖层另起播放、返回时机竞态），就会出现两路声音叠在一起。
 *
 * 这里不做业务判断，只保证「新的开始播 → 其它立即暂停」：
 *  - 各播放持有方在真正起播时调用 [claim]；
 *  - 被抢占方通过 [Owner.pauseBecauseOtherStarted] 静音暂停，不落盘、不改用户设置；
 *  - 会话/预览释放时 [unregister]，不会持有已销毁实例。
 *
 * 同一会话同时被首页与全屏页交接使用时仍是同一个 owner，不会自我暂停。
 */
object PlaybackCoordinator {
    interface Owner {
        /** 被另一个播放源抢占：立刻停止出声，并压制在途异步起播。 */
        fun pauseBecauseOtherStarted()
    }

    private val owners = CopyOnWriteArrayList<Owner>()

    fun register(owner: Owner) {
        if (owners.none { it === owner }) owners.add(owner)
    }

    fun unregister(owner: Owner) {
        owners.removeAll { it === owner }
    }

    fun claim(owner: Owner) {
        // 拷贝快照遍历：回调里可能触发注册/注销，CopyOnWriteArrayList 本身安全。
        owners.forEach { other ->
            if (other !== owner) {
                runCatching { other.pauseBecauseOtherStarted() }
            }
        }
    }

    /** 仅供单测观察当前存活持有方数量。 */
    internal fun liveOwnerCount(): Int = owners.size
}
