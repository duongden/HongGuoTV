// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.mobile

import com.hongguotv.core.Series

enum class MobileTab(val label: String) {
    HOME("首页"),
    DISCOVER("剧场"),
    MINE("我的"),
}

enum class LibrarySection(val label: String) {
    HISTORY("历史"),
    FAVORITES("收藏"),
    LATER("稍后看"),
    RESERVATIONS("预约"),
    CACHE("缓存"),
}

/** 手机端路由。与 TV 的 Route 分离：TV 强调遥控器焦点与横屏大屏，手机强调触控与竖屏信息流。 */
sealed interface MobileRoute {
    data object Main : MobileRoute
    data class Detail(
        val seriesId: String,
        val seed: Series,
    ) : MobileRoute
    data object Search : MobileRoute
    data class Player(
        val series: Series,
        val episodes: List<String>,
        val episodeIndex: Int,
        val positionMs: Long = 0L,
        /** 局域网流转打开的序号：同剧再次流转时改变它，迫使播放页重建会话。 */
        val handoffNonce: Long = 0L,
    ) : MobileRoute
    data object Settings : MobileRoute
    /** 「我的」页顶栏「观看统计」入口：仿 iOS 屏幕使用时间，按天+剧展示真实观看时长。 */
    data object WatchStats : MobileRoute
    data object Theme : MobileRoute
    data object Calendar : MobileRoute
    data object Rank : MobileRoute
    /** 剧场「筛选」入口：独立全屏筛选页。 */
    data object TheaterFilter : MobileRoute
    /** 剧场「新剧」入口：新剧推荐 + 上新日历 + 受众筛选。 */
    data object NewDrama : MobileRoute
    /** 剧场「预约」入口：新剧预约 + 我的预约。 */
    data object Reserve : MobileRoute
    /** 「我的」页左上角「识别」：粘贴分享文案，复用 TV 投播的识别与匹配。 */
    data object Identify : MobileRoute
    /** 手机端「连接电视」：局域网发现、配对、视频流转、副屏播控与同步。 */
    data object Lan : MobileRoute
}

/** 手机端首页内容分区。 */
enum class HomeFeed(val label: String) {
    RECOMMEND("推荐"),
    HEAT("热度精选"),
    LATEST("最新短剧"),
    COMIC("漫剧榜单"),
}
