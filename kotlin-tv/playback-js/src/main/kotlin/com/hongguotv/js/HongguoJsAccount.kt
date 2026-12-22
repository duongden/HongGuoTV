// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.js

import com.hongguotv.core.AccountCredentials
import com.hongguotv.core.CloudFavorite
import com.hongguotv.core.CloudFavoriteFolder
import com.hongguotv.core.CloudFavoriteFolderPage
import com.hongguotv.core.CloudFavoriteItem
import com.hongguotv.core.CloudMessage
import com.hongguotv.core.CloudMessageCounts
import com.hongguotv.core.CloudMessagePage
import com.hongguotv.core.CloudProfile
import com.hongguotv.core.CloudProgress
import com.hongguotv.core.CloudReservation
import com.hongguotv.core.CloudReservationPage
import com.hongguotv.core.CalendarDay
import com.hongguotv.core.CalendarItem
import com.hongguotv.core.CalendarPage
import com.hongguotv.core.ContentType
import com.hongguotv.core.UpcomingItem
import com.hongguotv.core.UpcomingOption
import com.hongguotv.core.UpcomingPage
import com.hongguotv.core.UpcomingSelectorRow
import com.hongguotv.core.Creator
import com.hongguotv.core.CreatorProfile
import com.hongguotv.core.CreatorWorksPage
import com.hongguotv.core.ImageUrls
import com.hongguotv.core.Review
import com.hongguotv.core.ReviewPage
import com.hongguotv.core.OfficialComment
import com.hongguotv.core.OfficialCommentPage
import com.hongguotv.core.JsAccountGateway
import com.hongguotv.core.RelatedWork
import com.hongguotv.core.Series
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * 账号写入接口（收藏/进度/历史）只认裸数字 id：脚本侧 identity() 用 /^[1-9]\d{9,29}$/ 校验，
 * 带 "hongguo:" 前缀会被洗成空串，官方直接判「账号剧集编号无效」，上行静默失败。
 * 本机 Series.id 形如 "hongguo:7690..."，而云端拉回的 id 是纯数字——两端格式不一致。
 * 所有写操作入参统一过一遍这里：去掉前缀；复合 id（"hongguo:series:video"）取最后一段。
 */
internal fun bareAccountId(raw: String): String {
    var s = raw.trim()
    if (s.startsWith("hongguo:")) s = s.removePrefix("hongguo:")
    // 兼容 "seriesId:videoId" 复合形式，账号接口需要的是单段数字。
    if (s.contains(':')) s = s.substringAfterLast(':')
    return s
}

/**
 * 账号能力的 JS 门面实现。
 *
 * 所有账号接口（扫码/验证码登录、资料/收藏/历史/进度/预约）的请求构造、签名、
 * HTTP 传输和响应解析都在热更新脚本 main.js 的 accountCall 内完成；本类仅：
 *  1. 调脚本的 accountCall(action, payload, options)；
 *  2. 把脚本返回的归一化 JSON 映射成 core 模型；
 *  3. 把脚本下发的 _cookies/_device 转成可持久化的 [AccountCredentials]。
 *
 * 全部方法阻塞式（内部 runBlocking），供 Dispatchers.IO 直接调用。
 */
class HongguoJsAccount(
    private val js: HongguoJs,
) : JsAccountGateway {

    private var lastCredentials = AccountCredentials("")

    override fun qr(): JsAccountGateway.QrCode {
        val data = call("qr", JSONObject())
        captureCredentials(data)
        val qrUrl = data.optString("qrUrl")
        if (qrUrl.isBlank()) throw IOException("扫码链接为空")
        val expiresAt = data.optLong("expiresAt")
        val expiresIn = if (expiresAt > 1_000_000_000L) {
            ((expiresAt - System.currentTimeMillis() / 1000) / 1000).toInt()
        } else {
            expiresAt.toInt()
        }.coerceIn(60, 600)
        return JsAccountGateway.QrCode(qrUrl, expiresIn)
    }

    override fun poll(): Boolean {
        val data = call("poll", JSONObject().put("token", currentToken))
        captureCredentials(data)
        val status = data.optString("status")
        if (status in setOf("5", "expired")) throw IOException("二维码已过期，请重新获取")
        return status in setOf("3", "confirmed", "return_success") ||
            data.optString("_cookies").contains("sessionid")
    }

    override fun sendPhoneCode(number: String): JsAccountGateway.SentCode {
        // 号码要留在会话里：verifyPhoneCode 只拿验证码，手机号由这里记住。
        currentPhone = number
        val data = call("phoneCode", JSONObject().put("number", number))
        captureCredentials(data)
        if (data.optBoolean("rejected")) throw IOException("该号码需要完成安全验证，请改用扫码登录")
        return JsAccountGateway.SentCode(
            maskedMobile = data.optString("mobile").ifBlank { maskMobile(number) },
            retrySeconds = data.optInt("retryAfter", 60).coerceIn(30, 600),
        )
    }

    override fun verifyPhoneCode(code: String): AccountCredentials {
        if (currentPhone.isBlank()) throw IOException("请先获取验证码")
        val data = call("phoneSms", JSONObject().put("code", code).put("number", currentPhone))
        captureCredentials(data)
        if (data.optBoolean("rejected")) throw IOException("需要完成安全验证，请改用扫码登录")
        if (!lastCredentials.cookie.contains("sessionid")) throw IOException("验证码不正确或已过期，请重试")
        return lastCredentials
    }

    override fun credentials(): AccountCredentials {
        val data = call("webInfo", JSONObject())
        captureCredentials(data)
        if (lastCredentials.cookie.isBlank()) throw IOException("尚未获取登录态，请先在手机确认登录")
        return lastCredentials
    }

    override fun profile(credentials: AccountCredentials): CloudProfile {
        // 对齐权威 CloudAccount.profile：账号身份与展示资料都来自 /reading/user/info/v1/，
        // 脚本已按 ProfileRules 归一出 nickname/avatar。profile 失败绝不能静默换成 webInfo——
        // webInfo 的 id 不是账号身份，换源会造成「登录瞬间对、几秒后错」和错账号缓存。
        val data = call("profile", JSONObject(), credentials)
        val id = data.optString("id")
        if (id.isBlank()) throw IOException("账号资料未返回有效身份，请重新登录")
        var nickname = data.optString("nickname").trim()
        var avatarUrl = ImageUrls.normalize(data.optString("avatar"))
        // 权威语义：仅当 App 资料 nickName/头像为空时，才用官网资料补齐展示（不影响身份）。
        // 官网接口对手机号登录可能不可用，补齐失败一律保留 App 资料原值，绝不清空。
        if (nickname.isBlank() || avatarUrl.isBlank()) {
            val website = runCatching { call("webInfo", JSONObject(), credentials) }.getOrNull()
            if (website != null) {
                if (nickname.isBlank()) nickname = website.optString("nickname").trim()
                if (avatarUrl.isBlank()) avatarUrl = ImageUrls.normalize(website.optString("avatar"))
            }
        }
        return CloudProfile(
            id = id,
            nickname = nickname.ifBlank { "红果用户" },
            avatarUrl = avatarUrl,
        )
    }

    override fun favorites(credentials: AccountCredentials): List<CloudFavorite> {
        val data = call("favorites", JSONObject(), credentials)
        return data.optJSONArray("items").mapFavorites()
    }

    override fun history(credentials: AccountCredentials): List<CloudProgress> {
        // 优先脚本的 historyMerged：read_history/list/v1（full_field=true）+ read_progress/list
        // 双源合并（同剧取 updatedAt 更新的一条，缺字段互相补齐）；/v1 不可用时脚本内部自动
        // 回退 /v。旧脚本没有该 action 时，依次回退 historyList 分页与更旧的 progress/list。
        val merged = runCatching { call("historyMerged", JSONObject(), credentials) }.getOrNull()
        if (merged != null) return merged.optJSONArray("items").mapProgress()
        val paged = runCatching { historyAll(credentials) }.getOrNull()
        if (paged != null) return paged
        val data = call("history", JSONObject(), credentials)
        return data.optJSONArray("items").mapProgress()
    }

    private fun historyAll(credentials: AccountCredentials): List<CloudProgress> {
        val out = ArrayList<CloudProgress>()
        var offset = 0
        for (page in 0 until 20) { // 安全上限 20 页，防止脚本异常导致无限翻页
            val data = call("historyList", JSONObject().put("offset", offset), credentials)
            val rows = data.optJSONArray("items") ?: break
            out += rows.mapProgress()
            if (!data.optBoolean("hasMore") || rows.length() == 0) break
            val next = data.optInt("nextOffset")
            offset = if (next > offset) next else offset + rows.length().coerceAtLeast(1)
        }
        return out.distinctBy { it.series.id }.sortedByDescending { it.updatedAt }
    }

    override fun historySeries(credentials: AccountCredentials): List<Series> =
        history(credentials).map { it.series }

    override fun setFavorite(credentials: AccountCredentials, seriesId: String, add: Boolean) {
        call("favoriteUpdate", JSONObject().put("id", bareAccountId(seriesId)).put("follow", if (add) "1" else "0"), credentials)
    }

    override fun uploadProgress(
        credentials: AccountCredentials,
        progress: CloudProgress,
        episodeCount: Int,
    ) {
        val payload = JSONObject()
            .put("id", bareAccountId(progress.series.id))
            // 没有分集信息的剧（episodes 为空 / 索引越界）episodeId 是空串，
            // 直接传空 itemId 会被官方当成无效记录丢掉 —— 与 deleteHistory 一样退回剧 id。
            .put("itemId", bareAccountId(progress.episodeId.ifBlank { progress.series.id }))
            .put("positionMs", progress.position)
            .put("durationMs", progress.duration)
            .put("episode", progress.episodeIndex + 1)
            .put("episodes", episodeCount)
            .put("updatedAt", progress.updatedAt)
        call("progressUpdate", payload, credentials)
    }

    override fun deleteHistory(credentials: AccountCredentials, seriesId: String, videoId: String, updatedAt: Long) {
        val payload = JSONObject()
            .put("id", bareAccountId(seriesId))
            .put("itemId", bareAccountId(videoId.ifBlank { seriesId }))
            .put("updatedAt", updatedAt.takeIf { it > 0 } ?: System.currentTimeMillis())
        call("historyDelete", payload, credentials)
    }

    override fun reservations(credentials: AccountCredentials, online: Boolean): List<CloudReservation> =
        reservationsPage(credentials, online).items

    override fun reservationsPage(credentials: AccountCredentials, online: Boolean): CloudReservationPage {
        // 脚本 reservations 现在输出官方分页游标 hasMore / nextOffset / sessionId（每页 20 条）：
        // 旧实现只传 offset 并按「返回不足 20 条」停页，但脚本会过滤未预约行，实际条数可能 < 20
        // 而下一页仍在；且不带 session_id 时服务端快照游标翻页可能错位。这里按游标翻到 hasMore=false。
        val out = ArrayList<CloudReservation>()
        val pageSize = 20
        val maxPages = 25 // 安全上限 500 条，防止脚本异常导致无限翻页
        var offset = 0
        var sessionId = ""
        var onlineTotal: Int? = null
        var offlineTotal: Int? = null
        for (page in 0 until maxPages) {
            val payload = JSONObject()
                .put("online", online)
                .put("offset", offset)
            if (sessionId.isNotBlank()) payload.put("sessionId", sessionId)
            val data = call("reservations", payload, credentials)
            // 官方两态总数（旧脚本可能不下发）：首页拿到即可，后续页保持一致。
            if (page == 0) {
                if (data.has("onlineTotalCount") && !data.isNull("onlineTotalCount")) {
                    onlineTotal = data.optInt("onlineTotalCount")
                }
                if (data.has("offlineTotalCount") && !data.isNull("offlineTotalCount")) {
                    offlineTotal = data.optInt("offlineTotalCount")
                }
            }
            val rows = data.optJSONArray("items") ?: break
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val series = row.toSeries() ?: continue
                out += CloudReservation(
                    series = series,
                    // 脚本已按行宽松解析 is_online；字段缺失时以请求态兜底。
                    online = row.boolLoose("online", online),
                    publishAt = row.optLong("publishAt"),
                    publishText = row.optString("note"),
                    reservationId = row.optString("reservationId"),
                )
            }
            // 旧脚本没有 hasMore 字段时退回「整页 20 条」判断，保持向后兼容。
            val hasMore = if (data.has("hasMore")) data.optBoolean("hasMore") else rows.length() >= pageSize
            if (!hasMore || rows.length() == 0) break
            val next = data.optInt("nextOffset")
            offset = if (next > offset) next else offset + pageSize
            val nextSession = data.optString("sessionId")
            if (nextSession.isNotBlank()) sessionId = nextSession
        }
        return CloudReservationPage(
            items = out.distinctBy { it.series.id },
            onlineTotalCount = onlineTotal,
            offlineTotalCount = offlineTotal,
        )
    }

    override fun deleteReservations(credentials: AccountCredentials, itemIds: List<String>) {
        val ids = itemIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (ids.isEmpty()) return
        val payload = JSONObject().put("itemIds", JSONArray(ids))
        call("reservationsDelete", payload, credentials)
    }

    override fun reserve(credentials: AccountCredentials, work: RelatedWork) {
        // op_type: 1 = 预约/待上线加入片单，2 = 取消预约。
        // item_id 必须是「预约记录 id」（row.item_id），不是剧集 id；否则服务端按记录 id
        // 匹配不上，返回 code=0 却没真删，重拉时预约又出现。缺预约凭证直接拒绝，绝不回退剧集 id。
        val itemId = work.reservationId.trim()
        if (itemId.isEmpty()) throw IOException("缺少预约凭证，请刷新后重试")
        val payload = JSONObject()
            .put("id", itemId)
            .put("opType", if (work.upcoming) 1 else 2)
        call("reserveUpdate", payload, credentials)
    }

    // ---- 官方收藏夹（distribution/bookshelf_folder） ----

    override fun favoriteFolders(credentials: AccountCredentials): List<CloudFavoriteFolder> {
        val out = ArrayList<CloudFavoriteFolder>()
        var offset = 0
        for (page in 0 until 50) {
            val data = call(
                "folderList",
                JSONObject().put("offset", offset).put("count", 20),
                credentials,
            )
            val rows = data.optJSONArray("folders") ?: break
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val id = row.optString("id").trim()
                if (!id.matches(Regex("[1-9][0-9]{0,29}"))) continue
                out += CloudFavoriteFolder(
                    id = id,
                    name = row.optString("name").trim(),
                    itemCount = row.optInt("itemCount").coerceAtLeast(0),
                    cover = ImageUrls.normalize(row.optString("cover")),
                )
            }
            if (!data.optBoolean("hasMore") || rows.length() == 0) break
            val next = data.optInt("nextOffset")
            val nextOffset = if (next > offset) next else offset + rows.length().coerceAtLeast(1)
            if (nextOffset == offset) break
            offset = nextOffset
        }
        return out.distinctBy { it.id }
    }

    override fun favoriteFolderItems(
        credentials: AccountCredentials,
        folderId: String,
        offset: Int,
        limit: Int,
    ): CloudFavoriteFolderPage {
        val data = call(
            "folderDetail",
            JSONObject()
                .put("folderId", folderId)
                .put("offset", offset.coerceAtLeast(0))
                .put("limit", limit.coerceIn(1, 50)),
            credentials,
        )
        val rows = data.optJSONArray("items") ?: return CloudFavoriteFolderPage(
            folderName = data.optString("folderName"),
        )
        val items = ArrayList<CloudFavoriteItem>(rows.length())
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val series = row.toSeries() ?: continue
            items += CloudFavoriteItem(
                series = series,
                itemId = row.optString("itemId").ifBlank { row.optString("id") },
            )
        }
        return CloudFavoriteFolderPage(
            folderName = data.optString("folderName"),
            items = items.distinctBy { it.series.id },
            hasMore = data.optBoolean("hasMore"),
            nextOffset = data.optInt("nextOffset"),
        )
    }

    override fun createFavoriteFolder(credentials: AccountCredentials, name: String) {
        call("folderCreate", JSONObject().put("name", name), credentials)
    }

    override fun renameFavoriteFolder(credentials: AccountCredentials, folderId: String, name: String) {
        call("folderRename", JSONObject().put("folderId", folderId).put("name", name), credentials)
    }

    override fun deleteFavoriteFolders(credentials: AccountCredentials, folderIds: List<String>) {
        if (folderIds.isEmpty()) return
        call("folderDelete", JSONObject().put("folderIds", JSONArray(folderIds)), credentials)
    }

    override fun moveFavoriteToFolder(
        credentials: AccountCredentials,
        itemId: String,
        sourceFolderId: String,
        targetFolderId: String,
        contentType: Int,
        bookType: Int,
    ) {
        call(
            "folderMove",
            JSONObject()
                .put("itemId", itemId)
                .put("sourceFolderId", sourceFolderId)
                .put("targetFolderId", targetFolderId)
                .put("contentType", contentType)
                .put("bookType", bookType),
            credentials,
        )
    }

    override fun removeFavoriteFromFolder(
        credentials: AccountCredentials,
        itemId: String,
        folderIds: List<String>,
        contentType: Int,
        bookType: Int,
    ) {
        if (folderIds.isEmpty()) return
        call(
            "folderItemRemove",
            JSONObject()
                .put("itemId", itemId)
                .put("folderIds", JSONArray(folderIds))
                .put("contentType", contentType)
                .put("bookType", bookType),
            credentials,
        )
    }

    // ---- 消息中心（reading/msgapi） ----

    override fun messageUnread(credentials: AccountCredentials): CloudMessageCounts {
        val data = call("messageUnread", JSONObject(), credentials)
        val counts = data.optJSONObject("counts") ?: JSONObject()
        return CloudMessageCounts(
            total = counts.optInt("total").coerceAtLeast(0),
            mention = counts.optInt("mention").coerceAtLeast(0),
            comment = counts.optInt("comment").coerceAtLeast(0),
            like = counts.optInt("like").coerceAtLeast(0),
            fan = counts.optInt("fan").coerceAtLeast(0),
            system = counts.optInt("system").coerceAtLeast(0),
        )
    }

    override fun messages(credentials: AccountCredentials, groupType: Int, cursor: String): CloudMessagePage {
        val data = call(
            "messages",
            JSONObject()
                .put("groupType", groupType)
                .put("cursor", cursor.ifBlank { "0" })
                .put("count", 20),
            credentials,
        )
        val rows = data.optJSONArray("items") ?: return CloudMessagePage()
        val items = ArrayList<CloudMessage>(rows.length())
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val id = row.optString("id").trim()
            if (id.isEmpty()) continue
            items += CloudMessage(
                id = id,
                type = row.optInt("type"),
                senderName = row.optString("senderName"),
                senderId = row.optString("senderId"),
                senderAvatar = ImageUrls.normalize(row.optString("senderAvatar")),
                content = row.optString("content"),
                quote = row.optString("quote"),
                seriesId = row.optString("seriesId"),
                createdAt = row.optLong("createdAt"),
            )
        }
        return CloudMessagePage(
            items = items,
            hasMore = data.optBoolean("hasMore"),
            nextCursor = data.optString("nextCursor"),
        )
    }

    override fun calendar(
        credentials: AccountCredentials,
        date: String,
        offset: Int,
        subscribeOffset: Int,
        sessionId: String,
        gender: Int,
    ): CalendarPage {
        val data = call(
            "calendar",
            JSONObject()
                .put("date", date)
                .put("offset", offset)
                .put("subscribeOffset", subscribeOffset)
                .put("sessionId", sessionId)
                .put("gender", gender),
            credentials,
        )
        val days = ArrayList<CalendarDay>()
        data.optJSONArray("dates")?.let { rows ->
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val d = row.optString("date")
                if (d.isBlank()) continue
                days += CalendarDay(d, row.optString("label").ifBlank { d })
            }
        }
        val items = ArrayList<CalendarItem>()
        data.optJSONArray("items")?.let { rows ->
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val series = row.toSeries() ?: continue
                items += CalendarItem(
                    series = series,
                    online = row.boolLoose("online"),
                    publishAt = row.optLong("publishAt"),
                    reservationId = row.optString("reservationId"),
                    subscribed = row.optBoolean("subscribed"),
                    note = row.optString("note"),
                    contentType = row.optInt("contentType"),
                )
            }
        }
        return CalendarPage(
            days = days,
            items = items.distinctBy { it.series.id },
            nextOffset = data.optInt("nextOffset"),
            subscribeOffset = data.optInt("subscribeOffset"),
            sessionId = data.optString("sessionId"),
            hasMore = data.optBoolean("hasMore"),
        )
    }

    override fun upcomingPanel(credentials: AccountCredentials): List<UpcomingSelectorRow> {
        val data = call("upcomingPanel", JSONObject(), credentials)
        val rows = ArrayList<UpcomingSelectorRow>()
        data.optJSONArray("rows")?.let { arr ->
            for (i in 0 until arr.length()) {
                val row = arr.optJSONObject(i) ?: continue
                val key = row.optString("key").ifBlank { continue }
                val options = ArrayList<UpcomingOption>()
                row.optJSONArray("options")?.let { opts ->
                    for (j in 0 until opts.length()) {
                        val opt = opts.optJSONObject(j) ?: continue
                        val id = opt.optString("id")
                        // 空 id 的「全部」选项要保留；但整行没选项则跳过。
                        options += UpcomingOption(
                            id = id,
                            label = opt.optString("label").ifBlank { id.ifBlank { "全部" } },
                            selected = opt.optBoolean("selected"),
                        )
                    }
                }
                if (options.isNotEmpty()) {
                    rows += UpcomingSelectorRow(key, row.optString("label").ifBlank { key }, options)
                }
            }
        }
        return rows
    }

    override fun upcoming(
        credentials: AccountCredentials,
        selected: Map<String, String>,
        offset: Int,
        sessionId: String,
    ): UpcomingPage {
        // 只传非空选择；空 id 表示「全部」（不进 select_items，等价于官方空数组）。
        val selectItems = JSONObject()
        selected.forEach { (key, id) -> if (id.isNotBlank()) selectItems.put(key, org.json.JSONArray().put(id)) }
        val payload = JSONObject()
            .put("offset", offset)
            .put("sessionId", sessionId)
        if (selectItems.length() > 0) payload.put("selectItems", selectItems)
        val data = call("upcoming", payload, credentials)
        val items = ArrayList<UpcomingItem>()
        data.optJSONArray("items")?.let { rows ->
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val series = row.toSeries() ?: continue
                items += UpcomingItem(
                    show = CalendarItem(
                        series = series,
                        online = row.boolLoose("online"),
                        publishAt = row.optLong("publishAt"),
                        reservationId = row.optString("reservationId"),
                        subscribed = row.optBoolean("subscribed"),
                        note = row.optString("anticipation"),
                        contentType = row.optInt("contentType"),
                    ),
                    anticipation = row.optString("anticipation"),
                    expectedRelease = row.optString("expectedRelease"),
                    category = row.optString("category"),
                    subInfo = row.optString("subInfo"),
                )
            }
        }
        return UpcomingPage(
            items = items.distinctBy { it.show.series.id },
            nextOffset = data.optInt("nextOffset"),
            sessionId = data.optString("sessionId"),
            hasMore = data.optBoolean("hasMore"),
        )
    }

    // ---- 详情页社交数据（匿名设备签名，未登录可读） ----

    override fun creatorList(seriesId: String): List<Creator> {
        val data = call("creatorList", JSONObject().put("id", seriesId))
        val rows = data.optJSONArray("creators") ?: return emptyList()
        val out = ArrayList<Creator>(rows.length())
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val id = row.optString("id")
            if (!id.matches(Regex("[0-9]{1,30}"))) continue
            out += Creator(
                id = id,
                name = row.optString("name"),
                // 脚本已在 creatorList 里下发 avatar（见 buildAccountRequest 的注释），
                // 这里必须读出来：否则列表头像恒空，只能等 creatorProfile 二次请求补，
                // 一旦那次失败/超时出品方就没头像，表现为「有的有有的没有」。
                // 同 toCreator 走一遍归一化，兼容 avatar/avatarUrl 两种字段名。
                avatar = ImageUrls.normalize(
                    row.optString("avatar").ifBlank { row.optString("avatarUrl") },
                ),
                relativeType = row.optInt("relativeType"),
                following = if (row.has("following") && !row.isNull("following")) row.optBoolean("following") else null,
                canFollow = row.optBoolean("canFollow"),
            )
        }
        return out
    }

    override fun creatorProfile(userId: String, credentials: AccountCredentials?): CreatorProfile {
        val data = call("creatorProfile", JSONObject().put("userId", userId), credentials)
        return CreatorProfile(data.optJSONObject("creator")?.toCreator() ?: Creator(id = userId))
    }

    override fun creatorWorks(userId: String, cursor: String, count: Int): CreatorWorksPage {
        val payload = JSONObject()
            .put("userId", userId)
            .put("count", count.coerceIn(1, 50))
        if (cursor.isNotBlank()) payload.put("cursor", cursor)
        val data = call("creatorWorks", payload)
        val rows = data.optJSONArray("items") ?: return CreatorWorksPage(emptyList(), false, "", 0)
        val items = ArrayList<Series>(rows.length())
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val series = row.toSeries() ?: continue
            items += series
        }
        return CreatorWorksPage(
            items = items,
            hasMore = data.optBoolean("hasMore"),
            nextCursor = data.optString("nextCursor"),
            nextOffset = data.optInt("nextOffset"),
        )
    }

    override fun commentList(seriesId: String, cursor: String, count: Int): ReviewPage {
        val payload = JSONObject()
            .put("bookId", seriesId)
            .put("id", seriesId)
            .put("count", count.coerceIn(1, 50))
            .put("sort", 1)
        if (cursor.isNotBlank()) payload.put("cursor", cursor)
        val data = call("commentList", payload)
        val rows = data.optJSONArray("list") ?: return ReviewPage(emptyList(), 0, false, "")
        val items = ArrayList<Review>(rows.length())
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val id = row.optString("id")
            if (id.isBlank()) continue
            items += Review(
                id = id,
                text = row.optString("text"),
                userName = row.optString("userName").ifBlank { "红果用户" },
                userAvatar = ImageUrls.normalize(row.optString("userAvatar")),
                userId = row.optString("userId"),
                createTime = row.optLong("createTime"),
                diggCount = row.optInt("diggCount"),
                replyCount = row.optInt("replyCount"),
            )
        }
        return ReviewPage(
            items = items,
            total = data.optInt("total"),
            hasMore = data.optBoolean("hasMore"),
            cursor = data.optString("cursor"),
        )
    }

    // ---- 普通评论（按集 vid 维度；请求/签名/解析在 JS 脚本内完成，这里只映射） ----

    /** 把脚本归一化后的评论行映射成 [OfficialComment]。 */
    private fun JSONObject.toOfficialComment(): OfficialComment? {
        val id = optString("id")
        if (id.isBlank()) return null
        return OfficialComment(
            id = id,
            text = optString("text"),
            author = optString("author").ifBlank { "红果用户" },
            avatar = optString("avatar"),
            createdAt = optLong("createdAt"),
            likes = optInt("likes").coerceAtLeast(0),
            replies = optInt("replies").coerceAtLeast(0),
            liked = optBoolean("liked"),
            own = optBoolean("own"),
            userId = optString("userId"),
            replyToReplyId = optString("replyToReplyId"),
        )
    }

    override fun officialComments(seriesId: String, vid: String, cursor: String): OfficialCommentPage {
        val payload = JSONObject()
            .put("bookId", seriesId)
            .put("vid", vid)
            .put("cursor", cursor.ifBlank { "0" })
        val data = call("officialComments", payload)
        return data.toOfficialCommentPage()
    }

    override fun officialReplies(seriesId: String, vid: String, commentId: String, cursor: String): OfficialCommentPage {
        val payload = JSONObject()
            .put("bookId", seriesId)
            .put("vid", vid)
            .put("commentId", commentId)
            .put("cursor", cursor.ifBlank { "0" })
        val data = call("officialReplies", payload)
        return data.toOfficialCommentPage()
    }

    private fun JSONObject.toOfficialCommentPage(): OfficialCommentPage {
        val rows = optJSONArray("list") ?: return OfficialCommentPage(emptyList())
        val items = ArrayList<OfficialComment>(rows.length())
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            row.toOfficialComment()?.let { items += it }
        }
        val parsedTotal = optInt("total", items.size)
        val parsedHasMore = optBoolean("hasMore")
        // 官方评论接口对游客/未登录把 common_list_info.total 固定返回 1000（占位假值），
        // 于是每部剧、每集都显示「共 1000 条」，明显失真。这里做保守兜底：只有 total 恰为
        // 这个可疑值、实际返回条数又远小于它、且已明确没有下一页时，才改用实际条数。
        // 真实上千条评论的剧第一页只回十几条且 hasMore=true，不会被误改。
        val total = if (parsedTotal == 1000 && !parsedHasMore && items.size < 1000) {
            items.size
        } else {
            parsedTotal
        }
        return OfficialCommentPage(
            items = items,
            total = total,
            hasMore = parsedHasMore,
            nextCursor = optString("nextCursor"),
        )
    }

    override fun officialCommentPublish(seriesId: String, vid: String, text: String): String {
        val payload = JSONObject()
            .put("bookId", seriesId)
            .put("vid", vid)
            .put("text", text)
        val data = call("officialCommentPublish", payload)
        return data.optString("id")
    }

    override fun officialCommentReply(
        seriesId: String,
        vid: String,
        commentId: String,
        text: String,
        replyId: String,
    ): String {
        val payload = JSONObject()
            .put("bookId", seriesId)
            .put("vid", vid)
            .put("commentId", commentId)
            .put("text", text)
            .put("replyId", replyId)
        val data = call("officialCommentReply", payload)
        return data.optString("id")
    }

    override fun officialCommentSetLiked(seriesId: String, commentId: String, liked: Boolean) {
        val payload = JSONObject()
            .put("commentId", commentId)
            .put("liked", liked)
        call("officialCommentSetLiked", payload)
    }

    override fun officialCommentDelete(commentId: String, kind: String, credentials: AccountCredentials) {
        val payload = JSONObject()
            .put("commentId", commentId)
            .put("kind", kind)
        call("commentDelete", payload, credentials)
    }

    override fun creatorFollow(userId: String, relativeType: Int, follow: Boolean, credentials: AccountCredentials) {
        val payload = JSONObject()
            .put("userId", userId)
            .put("relativeType", relativeType)
            .put("follow", if (follow) "1" else "0")
        call("creatorFollow", payload, credentials)
    }

    private fun JSONObject.toCreator(): Creator {
        val id = optString("id")
        return Creator(
            id = id,
            name = optString("name"),
            avatar = ImageUrls.normalize(optString("avatar")),
            description = optString("description"),
            worksCount = optInt("worksCount"),
            following = if (has("following") && !isNull("following")) optBoolean("following") else null,
            canFollow = optBoolean("canFollow"),
            relativeType = optInt("relativeType"),
        )
    }

    override fun restore(credentials: AccountCredentials) {
        lastCredentials = credentials
    }

    override fun signOut() {
        lastCredentials = AccountCredentials("")
        currentToken = ""
        currentPhone = ""
        runCatching { runBlockingNoResult("resetAccount") }
    }

    // ---- 会话内状态（扫码 token / 手机号），供多步登录复用 ----

    private var currentToken = ""
    private var currentPhone = ""

    private fun captureCredentials(data: JSONObject) {
        val cookie = data.optString("_cookies")
        if (cookie.isNotBlank()) {
            lastCredentials = lastCredentials.copy(cookie = cookie)
        }
        data.optString("token").takeIf { it.isNotBlank() }?.let { currentToken = it }
        // 对齐权威：后续 /reading/* 请求必须复用登录时那一台设备，不能每次临时注册新设备
        // （否则账号资料/收藏/历史可能被判为异常设备而下发默认昵称或空数据）。
        // 脚本在 verify/webInfo 成功后回传 _device = {"device":..,"installId":..}。
        val deviceRaw = data.optString("_device")
        if (deviceRaw.isNotBlank()) {
            runCatching { JSONObject(deviceRaw) }.getOrNull()?.let { d ->
                val deviceId = d.optString("device").ifBlank { d.optString("deviceId") }
                val installId = d.optString("installId").ifBlank { d.optString("iid") }
                lastCredentials = lastCredentials.copy(
                    deviceId = deviceId.ifBlank { lastCredentials.deviceId },
                    installId = installId.ifBlank { lastCredentials.installId },
                )
            }
        }
    }

    private fun maskMobile(number: String): String {
        val digits = number.filter { it.isDigit() }
        return if (digits.length >= 7) digits.take(3) + "****" + digits.takeLast(4) else "你的手机"
    }

    // ---- 脚本调用与映射 ----

    private fun call(action: String, payload: JSONObject, credentials: AccountCredentials? = null): JSONObject {
        val options = JSONObject()
        val cookie = credentials?.cookie?.ifBlank { lastCredentials.cookie } ?: lastCredentials.cookie
        if (cookie.isNotBlank()) options.put("cookie", cookie)
        val device = credentials?.device
        if (!device.isNullOrEmpty()) options.put("device", JSONObject(device).toString())
        val result = runBlockingCall("accountCall", action, payload, options)
        if (!result.ok) throw IOException(friendlyAccountError(result.error ?: "账号接口调用失败（${result.code}）"))
        return JSONObject(result.data ?: "{}")
    }

    /** 脚本抛的是官方错误码，直接展示给电视用户太生硬；这里换成能照着做的文案。 */
    private fun friendlyAccountError(message: String): String = when {
        message.startsWith("ACCOUNT_BUSINESS_") ->
            "官方拒绝了这次请求（${message.removePrefix("ACCOUNT_BUSINESS_")}），请稍后再试或改用扫码登录"
        message.contains("SECONDARY_VERIFICATION") || message.contains("ACCOUNT_CHALLENGE") ->
            "该号码需要完成安全验证，请改用扫码登录"
        else -> message
    }

    private fun runBlockingCall(function: String, vararg args: Any?): JsCallResult =
        kotlinx.coroutines.runBlocking { js.call(function, *args) }

    private fun runBlockingNoResult(function: String) {
        kotlinx.coroutines.runBlocking { js.call(function) }
    }

    private fun JSONArray?.mapFavorites(): List<CloudFavorite> {
        if (this == null) return emptyList()
        val out = ArrayList<CloudFavorite>(length())
        for (index in 0 until length()) {
            val row = optJSONObject(index) ?: continue
            val series = row.toSeries() ?: continue
            out += CloudFavorite(series, row.optLong("updatedAt"))
        }
        return out.distinctBy { it.series.id }
    }

    private fun JSONArray?.mapProgress(): List<CloudProgress> {
        if (this == null) return emptyList()
        val out = ArrayList<CloudProgress>(length())
        for (index in 0 until length()) {
            val row = optJSONObject(index) ?: continue
            val series = row.toSeries() ?: continue
            val episodeId = row.optString("episodeId")
            if (episodeId.isBlank()) continue
            out += CloudProgress(
                series = series,
                episodeId = episodeId,
                episodeIndex = (row.optInt("episodeIndex", 1) - 1).coerceAtLeast(0),
                position = row.optLong("positionMs"),
                duration = row.optLong("durationMs"),
                updatedAt = row.optLong("updatedAt"),
                episodeCount = row.optInt("episodes"),
            )
        }
        return out.distinctBy { it.series.id }.sortedByDescending { it.updatedAt }
    }

    private fun JSONObject.toSeries(): Series? {
        val id = optString("id")
        if (!id.matches(Regex("[0-9]{1,30}"))) return null
        // 日历/预约/收藏这些行同样带 tags 与 contentType，旧实现只取了标题和封面，
        // 于是左上角两枚标签全空。这一页没有真人剧/漫剧 tab 兜底，空着就等于什么都没标。
        val tagsRaw = opt("tags")
        val tags = when (tagsRaw) {
            is JSONArray -> (0 until tagsRaw.length())
                .map { tagsRaw.optString(it).trim() }
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            is String -> tagsRaw
            null -> ""
            else -> ""
        }
        return Series(
            id = id,
            title = optString("title"),
            // 云端封面与其它图片字段一样走归一化：脚本可能下发 novel-pic/{hash}、.heic
            // 或 //协议相对地址，TV 盒子解不出来就是「历史/收藏没有海报」。normalize 幂等，
            // 已是合法 URL 的原样返回，不会破坏脚本已补好的封面。
            cover = ImageUrls.normalize(optString("cover")),
            description = optString("description"),
            badge = if (optInt("episodes") > 0) "全 ${optInt("episodes")} 集" else "",
            tags = tags,
            // 两套编码别混用（真机 100+ 部以详情页演员表为判据实跑验证，零反例）：
            //   未上线 detail_schema：1002=真人剧、1007=漫剧（见 b9e11fa 提交说明）
            //   详情/发现/日历已上线 content_type：1=真人剧、1004=漫剧（AI 归漫剧）
            // 编码缺失（0）时退回 tags 里的剧种词，认不出就留给 UI 不画。
            contentType = contentTypeOf(optLong("contentType"), tags),
            heat = optString("heat").take(24),
        )
    }
}

/**
 * 日历 / 预约 / 收藏行的剧种判定。
 *
 * 编码口径两套，别混用：
 *  - 日历链路（subscribe/list）的 detail_schema 实测 **1002=真人剧、1007=漫剧**（见 b9e11fa）；
 *  - 详情 / 发现 / 日历已上线链路的 content_type：真机 100+ 部以演员表为判据实跑，
 *    **1=真人剧、1004=漫剧**（有演员全是 1，无演员全是 1004，零反例）。
 * 编码为 0（接口没给）时退回 tags 里的剧种词——脚本已把 sub_title_list 的
 * data_type=32 拼进 tags，那是接口明说的剧种，比按 0 默认真人剧可靠。
 */
private fun contentTypeOf(rawCode: Long, tags: String): ContentType = when (rawCode) {
    1001L, 1002L, 1L -> ContentType.SHORT
    1004L, 1007L -> ContentType.COMIC
    1003L -> ContentType.AI
    else -> {
        val words = tags.split(" ", "/", "·", "・", "‧", "•", ",", "，", "、", "|")
        when {
            words.any { it == "AI剧" || it == "AI短剧" || it == "AI生成" } -> ContentType.AI
            words.any { it == "漫剧" || it == "漫画剧" || it == "漫画" || it == "动漫" || it == "动画" } -> ContentType.COMIC
            else -> ContentType.SHORT
        }
    }
}

/**
 * 宽松解析布尔字段：脚本/接口可能给 true/false、"true"/"false"、"1"/"0"、1/0。
 * 直接用 optBoolean 会把字符串/数字一律当 false，导致预约「已上线/未上线」分类全落未上线。
 */
private fun JSONObject.boolLoose(name: String, fallback: Boolean = false): Boolean {
    if (!has(name) || isNull(name)) return fallback
    return when (val v = opt(name)) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        is String -> when (v.trim().lowercase()) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> fallback
        }
        null -> fallback
        else -> fallback
    }
}
