// SPDX-License-Identifier: GPL-3.0-only
// 账户凭据、云端数据模型与响应体安全读取。
package com.hongguotv.core

import java.io.IOException
import org.json.JSONObject

data class AccountCredentials(
    val cookie: String,
    val deviceId: String = "",
    val installId: String = "",
    val device: Map<String, String> = emptyMap(),
) {
    fun toJson() =
        JSONObject()
            .put("cookie", cookie)
            .put("deviceId", deviceId)
            .put("installId", installId)
            .put("device", JSONObject(device))
            .toString()

    override fun toString() = "AccountCredentials([redacted])"

    companion object {
        fun fromJson(value: String): AccountCredentials {
            val json = JSONObject(value)
            val device = json.optJSONObject("device") ?: JSONObject()
            return AccountCredentials(
                json.getString("cookie"),
                json.str("deviceId"),
                json.str("installId"),
                device.keys().asSequence().associateWith { device.getString(it) },
            )
        }
    }
}

internal object AccountCredentialsParser {
    fun parseHeader(value: String) = AccountCredentials(value)
}

data class CloudProfile(val id: String, val nickname: String, val avatarUrl: String = "")

data class CloudProgress(
    val series: Series,
    val episodeId: String,
    val episodeIndex: Int,
    val position: Long,
    val duration: Long,
    val updatedAt: Long,
    val episodeCount: Int = 0,
)

internal fun cloudResponse(response: okhttp3.Response): String {
    if (!response.isSuccessful) throw IOException("账号请求失败（HTTP ${response.code}）")
    val body = response.body ?: throw IOException("账号接口响应为空")
    val limit = 2 * 1024 * 1024L
    if (body.contentLength() > limit) throw IOException("账号接口响应过大")
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    val input = body.byteStream()
    while (out.size() <= limit) {
        val n = input.read(buffer)
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    val bytes = out.toByteArray()
    if (bytes.size > limit) throw IOException("账号接口响应过大")
    val text = String(bytes, Charsets.UTF_8)
    if (text.isBlank()) throw IOException("账号接口返回空响应，请稍后重试")
    return text
}

data class CloudFavorite(val series: Series, val collectedAt: Long)

data class CloudReservation(
    val series: Series,
    val online: Boolean,
    val publishAt: Long,
    val publishText: String = "",
    /** 预约记录 id（官方 row.item_id），取消预约时作为 item_id 提交；为空时回退 series.id。 */
    val reservationId: String = "",
)

/** 官方收藏夹（distribution/bookshelf_folder/list/v1）。 */
data class CloudFavoriteFolder(
    val id: String,
    val name: String,
    val itemCount: Int = 0,
    val cover: String = "",
)

/** 收藏夹里的一条剧集。 */
data class CloudFavoriteItem(val series: Series, val itemId: String)

/** 收藏夹详情一页（分页游标原样回传）。 */
data class CloudFavoriteFolderPage(
    val folderName: String = "",
    val items: List<CloudFavoriteItem> = emptyList(),
    val hasMore: Boolean = false,
    val nextOffset: Int = 0,
)

/** 云端预约一页：列表 + 官方两态总数（旧脚本无总数时字段为 null）。 */
data class CloudReservationPage(
    val items: List<CloudReservation>,
    val onlineTotalCount: Int? = null,
    val offlineTotalCount: Int? = null,
)

/** 消息中心未读数（按官方 msg_group_list 分组）。 */
data class CloudMessageCounts(
    val total: Int = 0,
    val mention: Int = 0,
    val comment: Int = 0,
    val like: Int = 0,
    val fan: Int = 0,
    val system: Int = 0,
)

/** 一条站内消息。 */
data class CloudMessage(
    val id: String,
    val type: Int = 0,
    val senderName: String = "",
    val senderId: String = "",
    val senderAvatar: String = "",
    val content: String = "",
    val quote: String = "",
    val seriesId: String = "",
    val createdAt: Long = 0L,
)

/** 消息列表一页。 */
data class CloudMessagePage(
    val items: List<CloudMessage> = emptyList(),
    val hasMore: Boolean = false,
    val nextCursor: String = "",
)

/** 上新日历里的一天（官方 calendar_schema 提供的可选日期）。 */
data class CalendarDay(val date: String, val label: String)

/** 上新日历里的一部剧（可能已上线也可能待上线预约）。 */
data class CalendarItem(
    val series: Series,
    val online: Boolean,
    val publishAt: Long,
    /** 预约凭证（官方 item_id）；为空表示不可预约。 */
    val reservationId: String = "",
    /** 是否已预约（用于按钮状态）。 */
    val subscribed: Boolean = false,
    val note: String = "",
    /** 官方日历类型编码（detail_schema.video_content_type）：实测 1002=真人剧，1007=漫剧；0=未标注。 */
    val contentType: Int = 0,
)

/** 上新日历一页：日期条 + 当日剧列表 + 分页游标。 */
data class CalendarPage(
    val days: List<CalendarDay> = emptyList(),
    val items: List<CalendarItem> = emptyList(),
    val nextOffset: Int = 0,
    val subscribeOffset: Int = 0,
    val sessionId: String = "",
    val hasMore: Boolean = false,
)

// ---- 新剧预约（发现）：与日历同端点但 tab_type=2，筛选选项由官方动态面板下发 ----

/** 面板里的一个筛选项；[id] 为空串表示官方「全部/总榜」，Kotlin 侧据此清除该维度。 */
data class UpcomingOption(val id: String, val label: String, val selected: Boolean = false)

/** 面板里的一组筛选（genre 体裁 / gender 受众 / sort 排序）。 */
data class UpcomingSelectorRow(val key: String, val label: String, val options: List<UpcomingOption>)

/** 新剧预约列表里的一部剧：日历剧卡 + 期待值/预计上线文案。 */
data class UpcomingItem(
    val show: CalendarItem,
    val anticipation: String = "",
    val expectedRelease: String = "",
    /** 题材（玄幻仙侠/都市/现代…），海报内嵌标签用。 */
    val category: String = "",
    /** 官方上线文案（「预计X月上线」），比时间戳文案更口语，海报内嵌标签备用。 */
    val subInfo: String = "",
)

/** 新剧预约一页。 */
data class UpcomingPage(
    val items: List<UpcomingItem> = emptyList(),
    val nextOffset: Int = 0,
    val sessionId: String = "",
    val hasMore: Boolean = false,
)

/**
 * 账号云端缓存的磁盘快照：收藏/历史/预约列表 + 三个计数。
 * 冷启动先读它上屏（账号页秒显），网络拉取回来后再覆盖刷新；与本机 library 完全隔离。
 */
data class CloudCacheSnapshot(
    val favorites: List<Series>,
    val history: List<BackupProgress>,
    val reservations: List<CloudReservation>,
    val cloudFavorites: Int,
    val cloudHistory: Int,
    val cloudReservationCount: Int,
)
