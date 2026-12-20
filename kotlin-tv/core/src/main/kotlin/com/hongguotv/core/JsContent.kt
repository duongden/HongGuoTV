// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.io.IOException

/**
 * 内容接口的 JS 门面（热更新脚本 main.js）。
 *
 * core 是纯 JVM 模块，不能依赖 Android 侧的 playback-js，因此这里只定义接口；
 * 由 App 启动时（AppViewModel.init）把 JS 实现装进 [JsContent.gateway]，
 * 仓库类只面向接口编程。迁移完成后原生实现已删除，门面缺失等同于接线故障，
 * 直接抛错而不是静默退回不存在的旧数据源。
 *
 * 接口是阻塞式的：JS 调用在实现内部 runBlocking 落定（与 HongguoJsStreamSource
 * 同一模式），仓库方法保持迁移前的同步签名，调用方无需感知协程。
 */
interface JsContentGateway {
    /** 首页/分类目录。[type] 决定走官方发现接口的哪个分类。 */
    fun home(page: Int, type: ContentType): CatalogPage

    /**
     * 剧场「综合」流：官方 bookmall 找剧首页（catalogPage 的空分类），不按剧种过滤。
     * 与 [home] 的剧种分类流、[theater] 的 landpage 筛选流是三套不同接口。
     * 默认实现回退到真人剧，保证旧实现/测试 mock 不破坏。
     */
    fun homeComprehensive(page: Int): CatalogPage = home(page, ContentType.SHORT)

    /** 清除宿主侧「综合」流缓存（下拉刷新穿透用）；默认空实现。 */
    fun clearComprehensiveCache() {}

    /**
     * 搜索。[type] 为 null 时是官方统一搜索（综合结果）；
     * 短剧/漫剧由官方响应里的 content_type 过滤（1004=短剧，1=漫剧）。
     */
    fun search(keyword: String, page: Int, type: ContentType?): CatalogPage

    /** 搜索联想词。 */
    fun suggest(query: String): List<String>

    /** 剧集详情：系列信息 + 分集 videoId 列表。 */
    fun detail(id: String): Detail

    /** 同名义的其他季（官方多季数据），含当前季，按季序号升序。 */
    fun seasons(sourceId: String): List<SeasonEntry>

    /**
     * 相关推荐：官方推荐位上与当前剧同类型的剧集，已剔除当前剧。
     * [genre] 取脚本的推荐分类（short_play / comic_series / ai_series）。
     */
    fun related(seriesId: String, genre: String, limit: Int): List<Series>

    /**
     * 官方榜单分页。[board] 是内容类型（综合/真人剧/漫剧/AI剧），
     * [kind] 是榜单口径（热播/推荐/新剧/臻果），两者组合成官方榜单 id。
     */
    fun rankingPage(board: RankBoard, kind: RankKind, page: Int): CatalogPage

    /**
     * 「新剧推荐」分页（官方上新 cell/change/v1/，firstonlinetime_new）。
     * [gender] 是受众（男频/女频/全部），直接映射官方 cell_gender。
     */
    fun newSeriesPage(gender: NewSeriesGender, page: Int): CatalogPage

    /** 弹幕一个 30 秒窗口；由 DanmakuLoader 在播放推进时调用。 */
    fun danmakuWindow(seriesId: String, vid: String, durationMs: Long, startMs: Long): DanmakuWindow

    /**
     * 剧院筛选 + 剧集分页（官方 landpage 发现接口，V5 签名）。
     * [type] 为 null 表示综合，否则取 ContentType.name；[selected] 为筛选条件。
     * 会话游标由脚本内部维护，调用方只传页码。
     */
    fun theater(page: Int, type: ContentType?, selected: Map<String, String>): TheaterCatalogPage

    /** 剧院筛选面板（第 1 页），供题材选择器。 */
    fun theaterFilters(type: ContentType): List<TheaterFilterGroup>

    /**
     * 演员参演作品分页（官方 celebrity/works）。
     * [offset] 用上一页返回的 [ActorWorksPage.nextOffset] 原样回传；[count] 建议 24（8 列 × 3 行）。
     */
    fun actorWorks(actorId: String, offset: Int, count: Int): ActorWorksPage

    /**
     * 演员榜分页（官方榜单 cell 的剧星榜 / 星光榜）。
     *
     * [offset] 同样是「已消耗行数」，[sessionId] 首屏传空、之后原样回传上一页的值。
     */
    fun actorRank(board: ActorRankBoard, offset: Int, sessionId: String): ActorRankPage

    /**
     * 首页信息流（无限刷 feed）。脚本内按 [scope] 维护分页会话与去重。
     * 当前用于「启动自动播放」选取推荐内容：[page] 传 1、[scope] 传固定键即可取第一页。
     */
    fun feed(page: Int, scope: String): CatalogPage

    /**
     * 「猜你喜欢」分页（main.js API-COMPAT-V2 新增导出 guessFeed）。
     *
     * 与 [feed] 同源于脚本的 discovery 流，但用独立的 `guess` scope + 调用方持有的
     * [seen] 去重窗口，跨调用不会与首页/启动放映串会话。返回 [GuessFeedPage] 带
     * nextPage / seen，供调用方原样回传续页。
     *
     * 旧脚本没有 guessFeed 导出时，实现层会按 MISSING_EXPORT 优雅回退到
     * `feed(page, "guess")`，行为与接入前一致，不会中断推荐放映。
     */
    fun guessFeed(page: Int, seen: List<String>): GuessFeedPage

    /**
     * 账号个性化「猜你喜欢」（main.js API-COMPAT-V2 新增导出 guessFeedPersonalized）。
     *
     * 契约见脚本注释：入参/出参 state 同构，调用方把返回的 state 原样回传即可跨 runtime 续接。
     * [stateJson] 为 state 的 JSON 文本（owner/page/seen/reset/restore/recent/checkpoint），
     * 返回同构的 JSON 文本 + 解析好的 items。旧脚本缺导出时回退到 [guessFeed]。
     */
    fun guessFeedPersonalized(stateJson: String): GuessFeedPage
}

/**
 * 「猜你喜欢」一页结果，对应 main.js guessFeed / guessFeedPersonalized 的返回契约。
 *
 * [nextPage] = 0 表示没有下一页；[cursorJson] / [stateJson] 为调用方下次续页要原样回传的
 * 透传字段（guessFeed 用 cursor，guessFeedPersonalized 用 state），二者至少有一个非空。
 */
data class GuessFeedPage(
    val items: List<Series>,
    val hasMore: Boolean,
    val page: Int,
    val nextPage: Int,
    val cursorJson: String = "",
    val stateJson: String = "",
)

/** 进程内门面注册表。 */
object JsContent {
    @Volatile
    var gateway: JsContentGateway? = null

    fun required(): JsContentGateway =
        gateway ?: error("热更新内容门面未安装：App 启动时应安装 HongguoJsContent")
}

/** 弹幕一个时间窗的评论与下一窗起点（原 DanmakuRepository.Window，随仓库接口化移出）。 */
data class DanmakuWindow(val comments: List<Danmaku>, val nextStartMs: Long)

/** 弹幕窗口数据源：原生 HTTP 实现已删，现由 playback-js 的 JS 门面提供。 */
interface DanmakuWindowSource {
    @Throws(IOException::class)
    fun window(seriesId: String, vid: String, durationMs: Long, startMs: Long): DanmakuWindow
}
