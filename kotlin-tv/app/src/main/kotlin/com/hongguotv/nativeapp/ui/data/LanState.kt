// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.data

import com.hongguotv.core.LanModels
import com.hongguotv.core.LanProtocol

/** 手机端已配对并信任的一台电视：删除后需重新输配对码才能连回。 */
data class TrustedTv(
    val id: String,
    val name: String,
    val address: String,
    val port: Int,
    val token: String,
    val clientToken: String,
    val lastConnectedAt: Long = 0L,
)

/** 局域网互动页面的一屏状态。由 LanHub 维护，UI 只订阅不可变快照。 */
data class LanState(
    val role: LanProtocol.Role = LanProtocol.Role.TV,
    val deviceId: String = "",
    val deviceName: String = "",
    val selfAddress: String = "",
    val available: Boolean = false,
    val message: String = "正在准备局域网…",
    /** 发现的其它设备（已过滤同角色）。 */
    val devices: List<LanProtocol.Device> = emptyList(),
    /** 当前已配对并连接的对端。 */
    val connected: LanProtocol.Device? = null,
    /** 电视端当前 6 位配对码；有效期内显示。 */
    val pin: String = "",
    /** 手机端配对状态文案。 */
    val pairMessage: String = "",
    /** 对端最近一次上报的播放状态（手机副屏 / 回家续播 / 同看）。 */
    val remotePlayback: LanModels.Playback? = null,
    /** 双屏同看是否开启（电视为唯一 host，手机跟随）。 */
    val watchParty: Boolean = false,
    val watchPartyHost: Boolean = false,
    /** 手机端：已发出一起看邀请、正在等电视同意；此期间手机暂停且禁止播放。 */
    val partyPendingApproval: Boolean = false,
    /** 电视端：收到的待处理一起看邀请（弹同意/拒绝弹窗）。 */
    val partyInvite: LanModels.Playback? = null,
    /** 最近一次资料同步结果文案。 */
    val syncStatus: String = "",
    /** 文件传输进度文案。 */
    val transferStatus: String = "",
    /** 最近收到的跨端弹幕（供手机端回显提示）。 */
    val lastRemoteDanmaku: LanModels.Danmaku? = null,
    val danmakuSeq: Int = 0,
    /** 手机端「回家续播」提示：电视正在播放一部剧，可一键接过来。 */
    val homeResume: LanModels.Playback? = null,
    /** 手机端是否需要输入配对码。 */
    val pairingWith: LanProtocol.Device? = null,
    /** 手机端已配对并信任的电视列表（设置页「设备信任列表」展示，可删除）。 */
    val trustedDevices: List<TrustedTv> = emptyList(),
    /** 手机端已记住（曾配对成功）的电视身份，用于提示「可免码直连」。 */
    val pairedTvId: String = "",
    val pairedTvAddress: String = "",
    val pairedTvPort: Int = 0,
)
