// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

/**
 * 账号能力的 JS 网关契约。
 *
 * 登录（扫码/验证码）和云端数据（资料/收藏/历史/进度/预约）的请求构造、签名、
 * 响应解析全部在热更新脚本 main.js 内完成；宿主实现只负责调脚本并把结果映射成
 * core 模型，以及持久化登录凭证。此接口让 app 层不依赖具体的 JS 实现。
 *
 * 全部方法为阻塞式（内部 runBlocking），与 [JsContentGateway] 一致，方便在
 * Dispatchers.IO 里直接调用。
 */
/** 账号门面注册表：App 启动时安装 JS 实现，业务层通过 required() 取用。 */
object JsAccount {
    @Volatile
    var gateway: JsAccountGateway? = null

    fun required(): JsAccountGateway =
        gateway ?: error("热更新账号门面未安装：App 启动时应安装 HongguoJsAccount")
}

interface JsAccountGateway {
    // ---- 登录会话 ----

    /** 获取扫码二维码；[qrUrl] 为待编码的扫码链接，[expiresIn] 为有效秒数。 */
    fun qr(): QrCode

    /** 轮询扫码状态；true = 用户已确认、登录态已建立。二维码过期时抛异常。 */
    fun poll(): Boolean

    /** 发送手机号验证码，返回脱敏号码与重试秒数。 */
    fun sendPhoneCode(number: String): SentCode

    /** 验证码登录，成功后返回可持久化的登录凭证。 */
    fun verifyPhoneCode(code: String): AccountCredentials

    /** 扫码/验证码确认后，取回登录凭证。 */
    fun credentials(): AccountCredentials

    // ---- 云端数据 ----

    fun profile(credentials: AccountCredentials): CloudProfile
    fun favorites(credentials: AccountCredentials): List<CloudFavorite>
    fun history(credentials: AccountCredentials): List<CloudProgress>
    fun historySeries(credentials: AccountCredentials): List<Series>

    fun setFavorite(credentials: AccountCredentials, seriesId: String, add: Boolean)
    fun uploadProgress(
        credentials: AccountCredentials,
        progress: CloudProgress,
        episodeCount: Int,
    )

    /** 从云端观看历史中软删除某条记录（删除同步：本机移除后推送云端，避免复活）。 */
    fun deleteHistory(credentials: AccountCredentials, seriesId: String, videoId: String, updatedAt: Long)

    fun reservations(credentials: AccountCredentials, online: Boolean): List<CloudReservation>

    /**
     * 预约列表一页（含官方 online_total_count / offline_total_count，用于我的预约页展示
     * 「已上线/未上线」总数；旧脚本没有总数字段时为 null）。
     */
    fun reservationsPage(credentials: AccountCredentials, online: Boolean): CloudReservationPage =
        CloudReservationPage(reservations(credentials, online))

    /**
     * 批量删除云端预约记录（官方 reading/user/subscribe/delete/v；脚本自动回退逐条取消）。
     * [itemIds] 为预约记录 id（row.item_id），不是剧集 id。
     */
    fun deleteReservations(credentials: AccountCredentials, itemIds: List<String>)

    fun reserve(credentials: AccountCredentials, work: RelatedWork)

    // ---- 官方收藏夹（distribution/bookshelf_folder） ----

    /** 收藏夹列表（分页拉全）。 */
    fun favoriteFolders(credentials: AccountCredentials): List<CloudFavoriteFolder>

    /** 某个收藏夹内的剧集一页（[offset]/[limit] 原样提交，游标原样回传）。 */
    fun favoriteFolderItems(
        credentials: AccountCredentials,
        folderId: String,
        offset: Int = 0,
        limit: Int = 20,
    ): CloudFavoriteFolderPage

    fun createFavoriteFolder(credentials: AccountCredentials, name: String)
    fun renameFavoriteFolder(credentials: AccountCredentials, folderId: String, name: String)
    fun deleteFavoriteFolders(credentials: AccountCredentials, folderIds: List<String>)

    /** 把收藏条目从 [sourceFolderId] 移到 [targetFolderId]（同一个收藏条目 itemId）。 */
    fun moveFavoriteToFolder(
        credentials: AccountCredentials,
        itemId: String,
        sourceFolderId: String,
        targetFolderId: String,
        contentType: Int = 1,
        bookType: Int = 2,
    )

    /** 把收藏条目从若干收藏夹移除（不取消追剧/书架收藏本身）。 */
    fun removeFavoriteFromFolder(
        credentials: AccountCredentials,
        itemId: String,
        folderIds: List<String>,
        contentType: Int = 1,
        bookType: Int = 2,
    )

    // ---- 消息中心（reading/msgapi） ----

    fun messageUnread(credentials: AccountCredentials): CloudMessageCounts

    /** 消息列表；[groupType] 见官方 msg_group_type（10/2/3/1，默认 10）。 */
    fun messages(credentials: AccountCredentials, groupType: Int = 10, cursor: String = ""): CloudMessagePage

    /**
     * 上新日历：按日期取当天上新/待上线的剧。需要登录态。
     * [date] 为 yyyyMMdd；[offset]/[subscribeOffset] 首屏传 0，之后回传上一页游标；
     * [sessionId] 首屏空、之后原样回传；[gender] 为官方性别维度（默认 2）。
     */
    fun calendar(
        credentials: AccountCredentials,
        date: String,
        offset: Int = 0,
        subscribeOffset: Int = 0,
        sessionId: String = "",
        gender: Int = 2,
    ): CalendarPage

    /**
     * 新剧预约（发现）面板：与日历同端点但 tab_type=2 + req_type=panel_only，
     * 返回官方动态下发的三组筛选（genre 体裁 / gender 受众 / sort 排序），
     * 选项 id 以服务端为准，不硬编码。
     */
    fun upcomingPanel(credentials: AccountCredentials): List<UpcomingSelectorRow>

    /**
     * 新剧预约列表。[selected] 为各维度选中的选项 id（空串/缺省表示该维度「全部」），
     * [offset]/[sessionId] 首屏传 0/空、之后回传上一页游标。
     */
    fun upcoming(
        credentials: AccountCredentials,
        selected: Map<String, String>,
        offset: Int = 0,
        sessionId: String = "",
    ): UpcomingPage

    // ---- 详情页社交数据（匿名设备签名，未登录可读） ----

    /** 按剧集取发布作者 / 演职员列表（creatorList）。 */
    fun creatorList(seriesId: String): List<Creator>

    /** 作者档案（creatorProfile），含关注状态；带登录态时更准。 */
    fun creatorProfile(userId: String, credentials: AccountCredentials? = null): CreatorProfile

    /** 作者作品分页（creatorWorks）；[cursor] 首屏传空，之后原样回传上一页的 nextCursor。 */
    fun creatorWorks(userId: String, cursor: String, count: Int): CreatorWorksPage

    /** 剧评列表（commentList）；[cursor] 首屏传空，之后原样回传上一页的 cursor。 */
    fun commentList(seriesId: String, cursor: String, count: Int): ReviewPage

    // ---- 普通评论（按集 vid 维度，能力由热更新脚本提供） ----

    /** 某集的普通评论列表（sort=1 首条最热）；[vid] 为该集 id，[cursor] 首屏传 "0"。 */
    fun officialComments(seriesId: String, vid: String, cursor: String = "0"): OfficialCommentPage

    /** 某条评论的回复列表；[cursor] 首屏传 "0"。 */
    fun officialReplies(seriesId: String, vid: String, commentId: String, cursor: String = "0"): OfficialCommentPage

    /** 发表评论，返回新评论 id；需要登录态。 */
    fun officialCommentPublish(seriesId: String, vid: String, text: String): String

    /**
     * 回复某条评论 / 回复，返回新回复 id；需要登录态。
     * [replyId] 非空时表示回复的是某条回复（楼中楼中楼），会带 reply_to_reply_id。
     */
    fun officialCommentReply(
        seriesId: String,
        vid: String,
        commentId: String,
        text: String,
        replyId: String = "",
    ): String

    /** 点赞 / 取消点赞某条评论；需要登录态。 */
    fun officialCommentSetLiked(seriesId: String, commentId: String, liked: Boolean)

    /**
     * 删除本人的评论 / 回复 / 弹幕（官方 comment/del/v1，按 [kind] = "comment"|"reply"|"danmaku"
     * 选 service_id/data_type）；需要登录态。
     */
    fun officialCommentDelete(commentId: String, kind: String, credentials: AccountCredentials)

    /** 关注 / 取关作者（creatorFollow），需要登录态。 */
    fun creatorFollow(userId: String, relativeType: Int, follow: Boolean, credentials: AccountCredentials)

    /** 用持久化凭证恢复会话（把 cookie 注入脚本会话）。 */
    fun restore(credentials: AccountCredentials)

    /** 清除脚本会话内的登录态。 */
    fun signOut()

    data class QrCode(val qrUrl: String, val expiresIn: Int)
    data class SentCode(val maskedMobile: String, val retrySeconds: Int)
}
