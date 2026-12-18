// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

/**
 * 榜单的内容类型（官方榜单分组）。
 *
 * 声明顺序即页面上的剧种签顺序，对齐参考图：综合 → 系列剧 → 漫剧 → 真人剧 → AI剧。
 * 顺序只影响 UI 展示，没有任何 ordinal 依赖（首页/推荐用具名常量，TV 焦点按 board 匹配）。
 */
enum class RankBoard(
    val label: String,
    val jsGroup: String,
) {
    TOTAL("综合", "all"),
    SERIES("系列剧", "series_album"),
    COMIC("漫剧", "comic_series_rank"),
    REAL("真人剧", "human"),
    AI("AI剧", "ai_playlet"),
    ;

    val buttonLabel: String get() = "${label}榜"
}

/**
 * 榜单口径。id 表来自 main.js 的 rankingBoards() 实拉（2026-12-17，放宽 JS 分组白名单后）：
 * 官方共 5 个剧种分组、30 个榜单——
 *   综合(all)           9 种：推荐/热播/新剧/预约/热搜/臻果/追更/必看/收藏
 *   系列剧(series_album) 2 种：推荐/新季
 *   漫剧(comic)         5 种：推荐/热播/新剧/预约/热搜
 *   真人剧(human)       7 种：推荐/热播/新剧/预约/热搜/必看/收藏
 *   AI剧(ai_playlet)    7 种：推荐/热播/新剧/预约/热搜/必看/收藏
 *
 * 系列剧是参考图第一行明确要有的剧种，官方也确实返回了 series_album 分组，
 * 但旧 JS 的 rankingBoards()/rankings() 白名单只认 4 个分组，把它过滤掉了；现已放行。
 * 系列剧只有「推荐榜 + 新季榜」，新季榜是它独有（对应官方 series_album_new_rank）。
 *
 * 页面改成「上面选剧种、下面选榜类型」后，availableBoards 由 boardIds 的 key
 * 反推：某个剧种下没有这个榜，第二行就不显示它。比如点系列剧时第二行只剩推荐/新季两个，
 * 点漫剧时没有臻果/追更/必看/收藏；数据驱动，官方加榜减榜无需改 UI。
 *
 * boardIds 是固定 id 表，不能按命名规则猜：官方命名不统一
 * （综合推荐是 ranklist_hot_sc，漫剧推荐却是 comic_series_hot_rank，
 * 系列剧新季是 series_album_new_rank），旧版本用 endsWith("hot_play") 匹配，
 * 综合组因此错拿了推荐榜。
 */
enum class RankKind(
    val label: String,
    val tagline: String,
    val boardIds: Map<String, String>,
) {
    RECOMMEND(
        label = "推荐榜",
        tagline = "按兴趣挑的，和首页不重样",
        boardIds = mapOf(
            "all" to "ranklist_hot_sc",
            "series_album" to "series_album_hot_sc",
            "human" to "human_hot_sc",
            "comic_series_rank" to "comic_series_hot_rank",
            "ai_playlet" to "ai_playlet_hot_sc",
        ),
    ),
    NEW_SEASON(
        label = "新季榜",
        tagline = "系列剧新一季的热度排名",
        boardIds = mapOf("series_album" to "series_album_new_rank"),
    ),
    HEAT(
        label = "热播榜",
        tagline = "现在大家都在看",
        boardIds = mapOf(
            "all" to "ranklist_hot_play_sc",
            "human" to "human_hot_play",
            "comic_series_rank" to "comic_series_hot_play",
            "ai_playlet" to "ai_playlet_hot_play",
        ),
    ),
    FRESH(
        label = "新剧榜",
        tagline = "5 天内上架的新剧",
        boardIds = mapOf(
            "all" to "ranklist_new_rank_sc",
            "human" to "human_new_rank",
            "comic_series_rank" to "comic_series_new_rank",
            "ai_playlet" to "ai_playlet_new_rank",
        ),
    ),
    RESERVE(
        label = "预约榜",
        tagline = "期待上线的作品",
        boardIds = mapOf(
            "all" to "ranklist_subscribe",
            "human" to "human_subscribe",
            "comic_series_rank" to "comic_series_subscribe",
            "ai_playlet" to "ai_playlet_subscribe",
        ),
    ),
    SEARCH(
        label = "热搜榜",
        tagline = "大家都在搜",
        boardIds = mapOf(
            "all" to "ranklist_hot_search_sc",
            "human" to "human_hot_search",
            "comic_series_rank" to "comic_series_hot_search",
            "ai_playlet" to "ai_playlet_hot_search",
        ),
    ),
    RATED(
        label = "臻果榜",
        tagline = "已开分剧集的口碑排名",
        boardIds = mapOf("all" to "ranklist_prestige"),
    ),
    CHASE(
        label = "追更榜",
        tagline = "近七天追更人数排名",
        boardIds = mapOf("all" to "ranklist_chase_update"),
    ),
    MUST_WATCH(
        label = "必看榜",
        tagline = "2025 年后回溯最高热度",
        boardIds = mapOf(
            "all" to "ranklist_must_watch",
            "human" to "human_must_watch",
            "ai_playlet" to "ai_playlet_must_watch",
        ),
    ),
    FOLLOWED(
        label = "收藏榜",
        tagline = "累计收藏人数排名",
        boardIds = mapOf(
            "all" to "ranklist_followed",
            "human" to "human_followed",
            "ai_playlet" to "ai_playlet_followed",
        ),
    ),
    ;

    /** 该榜在某个分组下的官方 id；没有配置表示这组不提供这个榜。 */
    fun boardId(group: String): String? = boardIds[group]

    /** 某个剧种下是否提供这个榜——第二行榜签据此动态显隐。 */
    fun supports(board: RankBoard): Boolean = boardId(board.jsGroup) != null

    /**
     * 该榜覆盖的剧种，由 boardIds 反推（官方加榜减榜自动跟随）。
     * 不能写成枚举常量初始值：那时 RankBoard.entries 还没赋值，故延迟到运行时算。
     */
    val availableBoards: Set<RankBoard> by lazy {
        RankBoard.entries.filter { it.jsGroup in boardIds }.toSet()
    }

    /** 切到这个榜时若当前剧种不适用，落到哪一类（臻果/追更只给综合）。 */
    val defaultBoard: RankBoard get() = availableBoards.first()

    /** 页面副标题兜底：脚本没给描述时用文案。 */
    val sourceText: String get() = "红果官方$label · $tagline"
}

/**
 * 「新剧」页的受众筛选。对应官方新剧 cell 的 cell_gender 参数：
 * 0=全部、1=男频、2=女频（2 是官方默认值）。
 */
enum class NewSeriesGender(val label: String, val jsValue: String) {
    // 官方 cell_gender 口径：2=全部（无性别过滤，官方默认）/ 1=男频 / 0=女频。
    // 依据 aston 协议文档 protocol-evidence.md「受众 gender = 1(男频)/0(女频)」、
    // calendar-library-followup.md「gender_type=2 无受众过滤，新剧 2/1/0 内容指纹不同」。
    ALL("全部类型", "2"),
    MALE("男生", "1"),
    FEMALE("女生", "0"),
    ;

    companion object {
        fun of(label: String?): NewSeriesGender = entries.firstOrNull { it.label == label } ?: ALL
    }
}

/**
 * 「上新日历」的内容类型筛选，按官方日历行 detail_schema 的 video_content_type 本地分类。
 * 实测官方日历 subscribe_items 不下发 content_type，类型编码藏在 detail_schema：
 * 1007=真人短剧（item_type=14），1002=漫剧/漫剧合集（item_type=1，schema 带大量 book_id）。
 * 同时兼容剧集接口那套 content_type 编码（1004/1），防止官方将来换字段仍能正确归类。
 */
enum class CalendarContentType(val label: String) {
    ALL("全部类型"),
    REAL("真人剧"),
    COMIC("漫剧"),
    ;

    /** 一条日历剧是否属于该筛选。0（未标注）只归入「全部」。 */
    fun matches(contentType: Int): Boolean = when (this) {
        ALL -> true
        REAL -> contentType == 1007 || contentType == 1004
        COMIC -> contentType == 1002 || contentType == 1
    }

    companion object {
        fun of(label: String?): CalendarContentType = entries.firstOrNull { it.label == label } ?: ALL
    }
}
