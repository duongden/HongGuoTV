// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.js

import com.hongguotv.core.EmptyPlaybackResponseException
import com.hongguotv.core.PlaybackQuality
import com.hongguotv.core.StreamInfo
import com.hongguotv.core.StreamSource
import com.hongguotv.core.StreamVariant
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException

/**
 * 热更新 JS 播放线路：StreamSource 的 JS 实现。
 *
 * 取流全在 main.js 内完成（vendor 的 spider.play -> video_model + V5 签名），
 * 本类只负责三件事：ID 解析、调脚本、把返回值映射成 StreamInfo。
 *
 * ID 约定（与 adapter 的 chapter.id 一致）：
 *   "hongguo:<seriesId>:<videoId>" 或 "<seriesId>:<videoId>"
 * 纯 videoId 无法取流（vendor 需要 seriesId 构造 player URL），调用方
 * （PlayerSession / 探测）必须传组合 ID。
 */
class HongguoJsStreamSource(
    private val js: HongguoJs,
) : StreamSource {
    override val name: String = "hongguo-js"

    /**
     * 用户按下播放/切集/切剧时的取流：标记为交互优先级，可占用闸门的预留位。
     * 推荐放映期间后台预热再多，这一路也不用排队等它们跑完。
     */
    override fun stream(id: String, maxQuality: Int, avoidUrl: String?): StreamInfo =
        resolve(id, maxQuality, avoidUrl, interactive = true)

    /** 详情页/邻剧预热：走后台队列，不能抢占交互预留位，否则「预热」就变成了「抢播」。 */
    fun prefetch(id: String, maxQuality: Int) {
        runCatching { resolve(id, maxQuality, null, interactive = false) }
    }

    private fun resolve(id: String, maxQuality: Int, avoidUrl: String?, interactive: Boolean): StreamInfo {
        // 带 avoidUrl 的重取必须绕过旧缓存：否则命中同一条过期签名，重试原地打转。
        // 也不把结果写回普通 key，避免把"换新签名"的结果污染下一次正常取流。
        val fresh = !avoidUrl.isNullOrBlank()
        val cacheKey = "$id|$maxQuality"
        val now = System.currentTimeMillis()
        if (!fresh) {
            cache[cacheKey]?.let { entry ->
                if (now - entry.at < CACHE_TTL_MS) return entry.info
            }
        }
        val (seriesId, videoId) = parseEpisodeId(id)
        val task = JSONObject()
            .put("dramaId", seriesId)
            .put("chapter", JSONObject().put("id", "hongguo:$seriesId:$videoId"))
            .put("maxQuality", PlaybackQuality.streamRequest(maxQuality))
        if (fresh) task.put("avoidUrl", avoidUrl)
        val result = if (interactive) {
            runBlocking(JsPriority.INTERACTIVE) { js.call("resolveMedia", task) }
        } else {
            runBlocking(JsPriority.BACKGROUND) { js.call("resolveMedia", task) }
        }
        if (!result.ok) throw mapScriptError(result)
        val data = JSONObject(result.data ?: "{}")
        val url = data.optString("url").trim()
        if (url.isEmpty()) throw IOException("脚本未返回播放地址")
        val key = data.optString("key").trim().takeIf { it.isNotEmpty() }?.let { decodeKey(it) }
        val quality = data.optInt("quality")
        val referer = data.optString("referer").trim().takeIf { it.isNotEmpty() }
        val headers = parseHeaders(data.optJSONObject("headers"))
        val userAgent = headers["User-Agent"] ?: headers["user-agent"]
        val variants = parseVariants(data.optJSONArray("variants"), userAgent)
        val info = StreamInfo(
            url = url,
            key = key,
            quality = if (quality > 0) "${quality}P" else "",
            mimeType = data.optString("mimeType").ifBlank { "video/mp4" },
            referer = referer,
            headers = headers,
            variants = variants,
        )
        if (!fresh) {
            if (cache.size > MAX_ENTRIES) cache.entries.removeIf { now - it.value.at >= CACHE_TTL_MS }
            cache[cacheKey] = Cached(info, now)
        }
        return info
    }

    private class Cached(val info: StreamInfo, val at: Long)

    private fun mapScriptError(result: JsCallResult): IOException = when (result.code) {
        "PLAYBACK_UNRESOLVED" -> EmptyPlaybackResponseException(result.error)
        "CANCELLED", "SCRIPT_TIMEOUT" -> InterruptedIOException(result.error)
        else -> IOException(result.error ?: "脚本取流失败（${result.code}）")
    }

    companion object {
        private val DIGITS = Regex("[0-9]{1,30}")

        /** 取流结果缓存 90 秒：足够覆盖详情页预取到用户按下播放的时间，又不会拿到过期的签名地址。 */
        private const val CACHE_TTL_MS = 90 * 1000L
        private const val MAX_ENTRIES = 24

        private val cache = java.util.concurrent.ConcurrentHashMap<String, Cached>()

        /** 脚本热更新后清空，避免旧线路地址残留。 */
        fun clearCache() = cache.clear()

        /**
         * 只读命中 90 秒地址缓存，未命中返回 null，**绝不触发脚本解析**。
         *
         * 供暗场首页首帧预热池使用：预热只允许消费 `warmImmersiveNeighbors` 已经解析好的
         * StreamInfo，不能自己开一路 JS runtime 去抢当前页交互取流的闸门。缓存未命中时
         * 静默跳过，等下一次停稳再试。
         */
        fun peek(id: String, maxQuality: Int): StreamInfo? {
            val entry = cache["$id|$maxQuality"] ?: return null
            return entry.info.takeIf { System.currentTimeMillis() - entry.at < CACHE_TTL_MS }
        }

        /**
         * 让某一集的地址缓存立即失效。
         *
         * 播放到一半出现「分段不可用 / HTTP 403 / 416」时，90 秒的缓存会让「重新取流」拿到
         * 同一条已经失效的签名地址，于是重试必然再失败一次。清掉这一条再取，才能换到新签名。
         * 只删当前这一集，不动别的集的预热结果。
         */
        fun invalidate(id: String, maxQuality: Int) {
            cache.remove("$id|$maxQuality")
        }

        fun parseEpisodeId(id: String): Pair<String, String> {
            val cleaned = id.trim().removePrefix("hongguo:")
            val colon = cleaned.lastIndexOf(':')
            if (colon > 0) {
                val series = cleaned.substring(0, colon)
                val video = cleaned.substring(colon + 1)
                if (series.matches(DIGITS) && video.matches(DIGITS)) return series to video
            }
            val under = cleaned.lastIndexOf('_')
            if (under > 0) {
                val series = cleaned.substring(0, under)
                val video = cleaned.substring(under + 1)
                if (series.matches(DIGITS) && video.matches(DIGITS)) return series to video
            }
            throw IOException("无效的分集 ID（需要 剧集ID:分集ID 组合）")
        }

        /** 脚本返回的 headers 是字符串映射；只收字符串值，忽略 null / 数字。 */
        private fun parseHeaders(obj: JSONObject?): Map<String, String> {
            if (obj == null) return emptyMap()
            val out = LinkedHashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next() ?: continue
                val v = obj.opt(k) ?: continue
                if (v is String && k.isNotBlank()) out[k] = v
            }
            return out
        }

        /** 脚本 variants 数组 → StreamVariant 列表；单条异常跳过，不影响主地址。 */
        private fun parseVariants(arr: org.json.JSONArray?, fallbackUserAgent: String?): List<StreamVariant> {
            if (arr == null) return emptyList()
            val out = ArrayList<StreamVariant>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val url = item.optString("url").trim()
                if (url.isEmpty()) continue
                val keyHex = item.optString("key").trim().takeIf { it.isNotEmpty() }?.let { decodeKey(it) }
                val ua = item.optString("userAgent").trim().takeIf { it.isNotEmpty() } ?: fallbackUserAgent
                val ref = item.optString("referer").trim().takeIf { it.isNotEmpty() }
                out += StreamVariant(
                    url = url,
                    key = keyHex,
                    referer = ref,
                    userAgent = ua,
                    quality = item.optInt("quality"),
                    mediaBytes = item.optLong("mediaBytes"),
                    expiresAt = item.optLong("expiresAt"),
                )
            }
            return out
        }

        /** vendor 的 decryptionKey 是 hex 串；容错解析 base64。 */
        fun decodeKey(raw: String): ByteArray? {
            val hex = Regex("^[0-9a-fA-F]{32,}$").matches(raw)
            if (hex) {
                val out = ByteArray(raw.length / 2)
                for (i in out.indices) {
                    out[i] = raw.substring(i * 2, i * 2 + 2).toInt(16).toByte()
                }
                return out
            }
            return runCatching { java.util.Base64.getDecoder().decode(raw) }.getOrNull()
        }
    }
}
