// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import com.hongguotv.core.CommentFocusItem
import com.hongguotv.core.Danmaku
import com.hongguotv.core.DanmakuEmoji
import com.hongguotv.core.DanmakuLoader
import com.hongguotv.core.DanmakuPrefs
import com.hongguotv.core.LanModels
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * 滚动弹幕覆盖层：普通 View + onDraw，与视频同一个容器、不参与画面旋转。
 * Handler 定时续帧，onDraw 每帧读播放器实时进度并自持续刷新；不缓存快照、不依赖状态机，
 * 旋转/切集/暂停的时序错位在下一帧自动纠正。文字预烤成 Bitmap，每帧只做 1:1 blit。
 */
class DanmakuView(
    context: Context,
    textSizeSp: Float = 20f,
    crossMs: Long = 9_000L,
) : View(context), DanmakuRenderer {

    private data class Scheduled(
        val text: String,          // 纯正文，不含 ×N；位图 key 也用正文，跨重排复用率更高
        val color: Int,
        val at: Long,              // 弹幕原始媒体时间，跨重排的稳定身份（用于在屏弹幕锁定匹配）
        val startMs: Long,
        val endMs: Long,
        val lane: Int,
        val widthPx: Float,        // 正文 + 数字后缀的最大宽度，用于轨道间距与入场位置
        val bodyWidthPx: Float,    // 正文宽度，数字后缀贴在其右侧
        val repeat: Int,           // 合并条数 N；<=1 表示无后缀
        // 每帧查缓存用的 key 在排程时算一次，避免 onDraw 逐条 new TextKey 制造 GC 抖动。
        val cacheKey: TextKey,
    ) {
        /** 从左边缘进入、完全出屏的线性位置；分母恒为 travelMs。 */
        fun xAt(timeMs: Long, viewportWidth: Int): Float =
            viewportWidth - (viewportWidth + widthPx) * (timeMs - startMs).toFloat() / (endMs - startMs).toFloat()

        /**
         * ×N 递增动效，按弹幕行程进度驱动（与速度自适应）：
         * 入场后先保持 ×1 不动，等滚到行程 REPEAT_START_PCT%（快到屏幕中间、进入中央凹视觉区）
         * 才开始递增，每个数字停留 REPEAT_STEP_MS；最晚 REPEAT_END_PCT% 处跳到 ×N，
         * 留一段行程稳定展示最终值。纯整数运算。
         */
        fun repeatAt(timeMs: Long): Int {
            if (repeat <= 1) return repeat
            val steps = repeat - 1
            val travel = endMs - startMs
            if (travel <= 0L) return repeat
            // 起点/终点都按行程百分比，倍速越快绝对时间越短，动效自然跟上。
            val delay = travel * REPEAT_START_PCT / 100
            // 动效窗口 = 起点到终点的行程时间；N 太大时压缩步长以在终点前跳完。
            val window = travel * (REPEAT_END_PCT - REPEAT_START_PCT) / 100
            val growMs = (steps * REPEAT_STEP_MS).coerceAtMost(window)
            val elapsed = timeMs - startMs - delay
            if (elapsed <= 0L) return 1
            if (elapsed >= growMs) return repeat
            // 按步递增：每步至少停留 growMs/steps，不会一帧跳过多个。
            return 1 + (elapsed * steps / growMs).toInt().coerceIn(0, steps)
        }
    }

    /** 排程中间数据：正文 + 合并条数。repeat=1 表示未合并。 */
    private data class Prepared(val text: String, val color: Int, val at: Long, val repeat: Int)

    /** 滑动窗 rep 峰值：某文案在 10 秒窗内的最大重复数，及峰值窗口起点（刷屏发生时刻）。 */
    private data class RepPeak(val text: String, val color: Int, val peak: Int, val at: Long)

    /**
     * 焦点判定专用：按文案分组，用 [windowMs]【滑动】窗算重复峰值，对齐服务端/扫描侧 rep 口径。
     *
     * 与滚动合并（锚点窗）解耦的原因：锚点窗从组内第一条算起，窗口后半段的重复会被漏掉——
     * 实测同一文案服务端峰值 10、锚点窗只算 6，正好卡在焦点阈值上被漏判焦点。
     * 双指针滑动窗取真正峰值；每个文案只产出一个峰值（天然去重），at 取峰值窗起点，
     * 让焦点在刷屏最密集的时刻弹出。
     *
     * prepared 已按 at 升序，分组后组内仍保持升序，可直接双指针。
     */
    private fun repPeaks(prepared: List<Prepared>): List<RepPeak> {
        val byText = HashMap<String, MutableList<Prepared>>()
        for (item in prepared) byText.getOrPut(item.text) { ArrayList() }.add(item)
        val out = ArrayList<RepPeak>(byText.size)
        for ((text, group) in byText) {
            var peak = 0
            var peakAt = group[0].at
            var left = 0
            for (right in group.indices) {
                while (group[right].at - group[left].at >= windowMs) left++
                val count = right - left + 1
                if (count > peak) {
                    peak = count
                    peakAt = group[left].at
                }
            }
            out.add(RepPeak(text, group[0].color, peak, peakAt))
        }
        return out
    }

    /**
     * 焦点弹幕：滑动窗峰值达到用户设定阈值的组，从滚动轨道里摘出来单独居中定格。
     * [repeat] 即升格时的峰值条数（焦点永远显示 ×N），[holdMs] 是用户设定的定格总时长，
     * [color]/[text] 沿用合并组的正文与颜色。
     */
    private data class Hot(
        val text: String,
        val color: Int,
        val repeat: Int,
        val at: Long,
        val holdMs: Long,
        val cacheKey: TextKey,
    )

    /**
     * 一个正在定格显示的焦点槽位。[hot] 内容、[startMs] 开始媒体时间、[slot] 配色槽位号，
     * [anchorX]/[anchorY] 是画面宽高比例锚点：1~4 条用固定四面环绕，全屏的第 5 条起用随机锚点。
     * [palette] 是该条最终采用的配色下标（0..31），在激活时按配色模式确定，绘制期保持稳定。
     */
    private data class HotSlot(
        val hot: Hot,
        val startMs: Long,
        val slot: Int,
        val anchorX: Float,
        val anchorY: Float,
        val palette: Int,
    )

    // 描边衬底 + 纯色填充，只在烤位图时用；每帧绘制走 bitmapPaint。
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        color = Color.WHITE
    }
    private val outline = Paint(fill).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        color = Color.BLACK
    }

    private var scheduled: List<Scheduled> = emptyList()
    private var loader: DanmakuLoader? = null
    private var positionProvider: () -> Long = { 0L }
    // 每帧实时读播放器播放态，不缓存快照、不依赖外部事件同步。
    private var playingProvider: () -> Boolean = { false }
    private var needMore: (Long) -> Unit = {}
    private var lastPumpAt = 0L
    private var lastGeneration = -1L
    private var scheduleAnchorMs = 0L
    private var running = false
    // 诊断计数：确认 tick 是否仍在跑（不涨=被掐断）。
    private var diagnosticTickCount = 0L

    private val baseTextSize = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, textSizeSp, resources.displayMetrics
    )
    private val baseCrossMs = crossMs
    private var travelMs = crossMs
    private var maxRows = Int.MAX_VALUE
    private var colorMode = COLOR_MODE_DEFAULT
    private var mergeRepeat = true   // 合并总开关；播放器绑定时用 library.danmakuMergeRepeat 覆盖
    // ---- 合并规则（播放器绑定时从 library 覆盖；全部为设备本地偏好）----
    /** 滚动弹幕是否显示 ×N。焦点弹幕永远带 N，不受此项影响。 */
    private var showScrollN = true
    /** 是否把刷屏文案升格为焦点弹幕。 */
    private var focusEnabled = true
    /** 统计时间窗：合并去重与焦点峰值共用；两开关全关也仍生效。 */
    private var windowMs = DanmakuPrefs.MERGE_REPEAT_WINDOW_MS
    /** 焦点升格条数（滑动窗峰值）。 */
    private var focusThreshold = DanmakuPrefs.FOCUS_THRESHOLD_DEFAULT
    /** 焦点定格总时长（毫秒），用户设定值，即"从出现到消失"的时长。 */
    private var holdMsPref = DanmakuPrefs.holdMs(DanmakuPrefs.HOLD_STEPS_DEFAULT)
    /** 定格时长步进档，用于推导评论焦点的 ×N 上限（见 [DanmakuPrefs.commentRepeatCap]）。 */
    private var holdStepsCur = DanmakuPrefs.HOLD_STEPS_DEFAULT
    /** 剧集评论是否参与互动补位；彩蛋档恒不参与。 */
    private var commentFocusEnabled = DanmakuPrefs.COMMENT_FOCUS_DEFAULT
    // ---- 焦点外观（本地偏好，存档位下标/模式值；渲染时经 DanmakuPrefs 解析）----
    /** 焦点字号倍数档位，联动普通弹幕字号。 */
    private var focusScale = DanmakuPrefs.FOCUS_SCALE_DEFAULT
    /** 同屏数量档位（1/2/3/4/全屏）。 */
    private var focusSlots = DanmakuPrefs.FOCUS_SLOTS_DEFAULT
    /** 位置样式档位（四面环绕/上方横排/左右两侧/随机铺满）。 */
    private var focusPosition = DanmakuPrefs.FOCUS_POSITION_DEFAULT
    /** 字体色模式（跟随原色/纯白/鎏金/暖白）。 */
    private var focusFontColor = DanmakuPrefs.FOCUS_FONT_COLOR_DEFAULT
    /** 背景配色（0 推荐 / 1..32 指定 / 33 随机）。 */
    private var focusBg = DanmakuPrefs.FOCUS_BG_DEFAULT
    /** 背景透明度档位（作用于胶囊底色，不影响文字）。 */
    private var focusBgAlpha = DanmakuPrefs.FOCUS_BG_ALPHA_DEFAULT
    /** 随机底色与全屏随机槽位共用的确定性随机源。 */
    private val hotRandom = java.util.Random()
    private var opacityAlpha = 255
    private var fontValue = DanmakuPrefs.FONT_DEFAULT
    private var speedValue = DanmakuPrefs.SPEED_DEFAULT
    private var blocked: (String) -> Boolean = { false }
    private val gapPx = 8f * resources.displayMetrics.density
    /** 焦点胶囊圆角：全圆角药丸形，半径取半高，随胶囊高度自适应。 */

    private var lineHeightPx = 1f
    private var lanes = 0

    // 烤字缓存：key 是文字 + 颜色；字号/描边宽度变了整体失效（updateMetrics 负责清）。
    private data class TextKey(val text: String, val color: Int)

    /**
     * 淘汰只从 map 移除，绝不 recycle()：位图可能仍被上一帧的 HWUI display list 引用，
     * 提前 recycle 会让 GPU 拿到已释放的 bitmap → 掉帧甚至 "using a recycled bitmap" 崩溃。
     * 交给 GC/LRU 自然回收，代价仅是内存略增。
     */
    private val textCache = object : LinkedHashMap<TextKey, Bitmap>(TEXT_CACHE_MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TextKey, Bitmap>): Boolean =
            size > TEXT_CACHE_MAX
    }
    /**
     * ×N 后缀位图缓存。key 同为文字+颜色，但与正文分开且容量小：后缀就那么几种（×2..×N），
     * 递增动效每帧换的是已烤好的位图，绝不挤占正文缓存、绝不 recycle。
     */
    private val suffixCache = object : LinkedHashMap<TextKey, Bitmap>(SUFFIX_CACHE_MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TextKey, Bitmap>): Boolean =
            size > SUFFIX_CACHE_MAX
    }
    /** 后缀文案，如 " ×3"；前置空格与正文留缝。 */
    private fun suffixLabel(n: Int) = " ×$n"
    /** 文本宽度只与文字本身有关（与颜色无关），跨重排复用，避免逐条 measureText。 */
    private val textWidthCache = HashMap<String, Float>()
    /** 位图与屏幕 1:1 绘制，不做缩放，所以不加 FILTER——插值只会拖慢且没有收益。 */
    private val bitmapPaint = Paint()
    private var cachedTextSize = 0f
    private var cachedStrokeWidth = 0f
    /** 焦点字号随普通字号与倍数档联动，单独记一份用于失效焦点位图缓存。 */
    private var cachedHotSize = 0f
    /** 焦点字体色模式变化也要清焦点位图缓存（烤字颜色变了）。 */
    private var cachedHotFontColor = -1

    // ---- 焦点弹幕绘制资源：金边红底胶囊 + 放大文字，独立字号与缓存 ----
    private val hotFill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
    }
    private val hotOutline = Paint(hotFill).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        color = Color.BLACK
    }
    /**
     * 胶囊底：多套渐变配色，横向。同屏每条焦点按槽位取不同配色，避免千篇一律；
     * shader 在 updateMetrics 里按实测宽度逐套建。用数组而非单 Paint，保证同帧
     * 多条各自持有独立 Paint，淡出 alpha 不会互相串台。
     */
    private val hotCapsules = Array(HOT_PALETTE_COUNT) { Paint(Paint.ANTI_ALIAS_FLAG) }
    /** 胶囊描边：每套配色对应一个亮色边框。 */
    private val hotCapsuleBorders = Array(HOT_PALETTE_COUNT) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    }
    /** 焦点弹幕正文位图缓存（放大字号）；key=正文+颜色，与普通正文缓存分开。 */
    private val hotTextCache = object : LinkedHashMap<TextKey, Bitmap>(HOT_CACHE_MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TextKey, Bitmap>): Boolean =
            size > HOT_CACHE_MAX
    }
    /**
     * 焦点弹幕 ×N 后缀位图缓存（放大字号）。递增动效每帧换的是已烤好的后缀位图，
     * 数字种类极少（×1..×N × 颜色），绝不挤占正文缓存、绝不逐帧烤字。
     */
    private val hotSuffixCache = object : LinkedHashMap<TextKey, Bitmap>(HOT_CACHE_MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TextKey, Bitmap>): Boolean =
            size > HOT_CACHE_MAX
    }

    /** 当前这一集实际用到几条轨道；清屏只清到这里，比整块 lanes 省很多。 */
    private var contentRows = 0

    // ---- 焦点弹幕（达阈值定格，同屏数量由用户档位决定，最多 HOT_SLOTS_HARD_CAP 条）----
    /** 待播队列：本排程窗口内所有热点组，按 at 升序；不占滚动轨道。 */
    private var hotQueue: List<Hot> = emptyList()
    /**
     * 已播水位线：记录已激活过的最后一条的媒体时间。用时间而非下标，重排/分批加载
     * 换了队列对象也不会把播过的焦点重新播一遍；seek 后退时由 seekTo 清零。
     */
    private var hotPlayedThroughMs = Long.MIN_VALUE
    /** 彩蛋档循环铺满游标：从已到点候选里循环取，保证同屏始终铺满（不受一次性水位线限制）。 */
    private var hotCursor = 0
    /** 正在定格的槽位列表；空列表表示当前没有焦点弹幕。容量按硬上限预留。 */
    private val hotSlots = ArrayList<HotSlot>(HOT_SLOTS_HARD_CAP)

    // ---- 评论焦点（当前集普通评论，按点赞降序；与刷屏焦点共用同屏槽位）----
    /** 已预处理（emoji/截断）的评论文本，按点赞从高到低。 */
    /** 评论焦点：[text] 正文、[repeat] 进池时算好的 ×N（热度封顶后向下浮动，会话内固定）。 */
    private data class CommentHot(val text: String, val repeat: Int)
    private var commentFocusPool: List<CommentHot> = emptyList()
    /** ×N 随机波动源：每条评论进池时取一次，同一条不每帧变。 */
    private val commentRandom = Random(SystemClock.elapsedRealtime())
    /** 本次会话游标：指向下一条要弹的评论；弹过的不重复，弹到底就停。 */
    private var commentCursor = 0

    // ---- 驱动：Handler 无条件自维持 ----
    private val main = Handler(Looper.getMainLooper())
    private var tickerRunning = false
    private val tick = object : Runnable {
        override fun run() {
            if (!tickerRunning) return
            diagnosticTickCount++
            // 每帧/每 tick 实时刷新播放态：读的是当前 player，旋转重建后自动跟上。
            running = playingProvider()
            // 数据分批异步加载：代数增长（真的有新弹幕入库）就重排一次。
            // 不能用 buffered 净条数——缓冲触顶后加一条删一条，净数不变会漏掉新弹幕。
            val source = loader
            if (source != null) {
                val generation = source.loadGeneration
                if (generation != lastGeneration) {
                    lastGeneration = generation
                    reschedule()
                }
                val now = positionProvider().coerceAtLeast(0L)
                // 滚动窗口排程：候选窗口 [anchor-travel-MAX_DELAY, anchor+AHEAD) 随播放位置推进。
                // 原阈值 SCHEDULE_AHEAD_MS(120s)-travel 对短视频等于整集——从头播放时位置永远
                // 达不到阈值，anchor 停在 0，整集历史弹幕参与轨道贪心并累积顺延，后段弹幕被
                // MAX_DELAY 挤掉（表现为「从头播弹幕稀少，跳到落点反而多」）。阈值改成「一屏+
                // 缓冲」后从头播放会边播边重排，与跳转口径一致；左边界仍回退 travel+delay，
                // 在屏弹幕不会被踢出候选。
                val rescheduleStep = travelMs + MAX_DELAY_MS
                if (now < scheduleAnchorMs - travelMs || now > scheduleAnchorMs + rescheduleStep) {
                    scheduleAnchorMs = now
                    reschedule()
                }
                val wall = SystemClock.elapsedRealtime()
                if (now > 0L && wall - lastPumpAt > 1_000L) {
                    lastPumpAt = wall
                    needMore(now)
                }
                // 低频预热即将入场的弹幕位图，摊平 onDraw 首现时的烤字尖峰。
                prewarm(now)
            }
            // 即使暂停也定时画一帧静止弹幕。
            invalidate()
            // 续帧不看任何标志，不会因某帧 detach / loader 空 / bind 未重入而永久停摆。
            main.postDelayed(this, TICK_MS)
        }
    }

    init {
        isFocusable = false
        setWillNotDraw(false)
        // 覆盖层始终 VISIBLE，只靠 running 决定画不画。绝不用 GONE——GONE 的 view
        // 不执行 onDraw，漏一次 bind 就永久不画。
        visibility = VISIBLE
    }

    /**
     * 页面级激活，只在进出播放页时由 attachDanmaku/detachDanmaku 调用；
     * 旋转/切集/暂停都不碰它，驱动永不被时序掐断。
     */
    override fun activate(active: Boolean) {
        if (active) {
            if (tickerRunning) return
            tickerRunning = true
            main.removeCallbacks(tick)
            main.post(tick)
        } else {
            tickerRunning = false
            running = false
            main.removeCallbacks(tick)
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateMetrics()
        reschedule()
        invalidate()
    }

    private fun updateMetrics() {
        val textSize = baseTextSize * DanmakuPrefs.fontScale(fontValue)
        val strokeWidth = ceil(textSize / 12f).coerceAtLeast(1f)
        // 焦点字号 = 普通字号 × 倍数档，天然联动；模式值也纳入检测（字体色变化）。
        val hotSize = textSize * DanmakuPrefs.focusScaleValue(focusScale)
        // 字号/描边/焦点字号/字体色任一变化，已烤好的位图就失真，整体重烤。
        if (textSize != cachedTextSize || strokeWidth != cachedStrokeWidth ||
            hotSize != cachedHotSize || focusFontColor != cachedHotFontColor) {
            clearTextCache()
            cachedTextSize = textSize
            cachedStrokeWidth = strokeWidth
            cachedHotSize = hotSize
            cachedHotFontColor = focusFontColor
        }
        fill.textSize = textSize
        outline.textSize = textSize
        outline.strokeWidth = strokeWidth
        fill.alpha = opacityAlpha
        outline.alpha = opacityAlpha
        travelMs = (baseCrossMs * DanmakuPrefs.speedScale(speedValue)).toLong().coerceAtLeast(1L)
        val metrics = fill.fontMetrics
        val textHeightPx = ceil(metrics.descent - metrics.ascent + outline.strokeWidth).coerceAtLeast(1f)
        lineHeightPx = maxOf(textHeightPx, textSize * 1.55f)
        val availableLanes = if (height <= 0) 0 else (height / lineHeightPx).toInt()
        lanes = availableLanes.coerceAtMost(maxRows).coerceAtLeast(0)

        // 焦点弹幕：字号在正文基础上按用户倍数放大（联动），描边按比例；32 套胶囊渐变按实测宽度逐套铺满。
        val hotStroke = ceil(hotSize / 12f).coerceAtLeast(1f)
        hotFill.textSize = hotSize
        hotOutline.textSize = hotSize
        hotOutline.strokeWidth = hotStroke
        hotFill.alpha = opacityAlpha
        hotOutline.alpha = opacityAlpha
        val gradientW = width.coerceAtLeast(1).toFloat()
        hotCapsuleBorders[0].strokeWidth = ceil(hotSize / 18f).coerceAtLeast(1f)
        // 逐套建渐变 shader 与描边色：三档色带 + 一个边框亮色，风格统一但色相各异。
        for (i in 0 until HOT_PALETTE_COUNT) {
            val c = HOT_PALETTES[i]
            hotCapsules[i].shader = LinearGradient(
                0f, 0f, gradientW, 0f,
                intArrayOf(c[0], c[1], c[2]),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
            )
            hotCapsules[i].alpha = opacityAlpha
            hotCapsuleBorders[i].color = c[3]
            hotCapsuleBorders[i].strokeWidth = ceil(hotSize / 18f).coerceAtLeast(1f)
            hotCapsuleBorders[i].alpha = opacityAlpha
        }
    }

    /**
     * 把已缓冲弹幕预排到轨道。每批新数据到来、偏好变化或尺寸变化时重排一次；
     * 算法从前往后确定性分配，前面弹幕的轨道不受后续追加影响，不会闪跳。
     */
    private fun reschedule() {
        val source = loader ?: return
        if (width <= 0 || travelMs <= 0 || lanes <= 0) return
        val anchor = positionProvider().coerceAtLeast(0L)
        scheduleAnchorMs = anchor
        // 左边界回退一个最大顺延量：轨道拥挤时弹幕会被推迟最多 MAX_DELAY_MS 才入场，
        // 若只取 anchor - travelMs，这些仍在本屏滚动的弹幕会被踢出候选 → 重排时突然消失/跳行。
        val from = (anchor - travelMs - MAX_DELAY_MS).coerceAtLeast(0L)
        val comments = source.between(from, anchor + SCHEDULE_AHEAD_MS)
        if (comments.isEmpty()) {
            scheduled = emptyList()
            return
        }
        val prepared = ArrayList<Prepared>(comments.size)
        for (comment in comments) {
            val label = DanmakuEmoji.display(comment.text).take(MAX_TEXT_CHARS)
            if (label.isBlank() || blocked(label)) continue
            prepared.add(Prepared(label, colorOf(comment), comment.offsetMs, 1))
        }
        prepared.sortBy { it.at }

        // 合并弹幕：同一文本在 10 秒窗口内的重复合并为一条，repeat 累加为条数 N。
        // 超过窗口的重复各显示各的；不开启时保持原样。
        // ×N 不进正文文本——正文位图 key 只含正文，跨重排复用；数字在绘制时按动效直接画。
        val effective: List<Prepared> = if (mergeRepeat) {
            val acc = ArrayList<Prepared>(prepared.size)
            val lastIdxByText = HashMap<String, Int>()
            for (item in prepared) {
                val idx = lastIdxByText[item.text]
                if (idx != null && item.at - acc[idx].at < windowMs) {
                    acc[idx] = acc[idx].copy(repeat = acc[idx].repeat + 1)
                } else {
                    lastIdxByText[item.text] = acc.size
                    acc.add(item)
                }
            }
            acc
        } else {
            prepared
        }

        // 焦点弹幕：用 10 秒滑动窗峰值（对齐服务端 rep）判定，与滚动合并解耦。
        // 原实现用锚点合并的 repeat 判焦点，会漏掉窗口后半段重复（峰值 10 只算 6），
        // 正好卡在阈值上漏判。现改为 repPeaks 的真实峰值，且每个文案只升一个焦点。
        // 这一步仍是「全量统计」的关键——峰值基于窗口内全部弹幕，不经过下面
        // 「轨道挤不下就 continue 丢弃」那道门，哪怕同屏只显示 2 行也照样统计。
        val peaks = repPeaks(prepared)
        val hotTexts = HashSet<String>()
        val hot = ArrayList<Hot>()
        // 焦点开关关闭时完全不升格；开启时用动态阈值。焦点弹幕永远带 ×N（rp.peak），
        // 与滚动弹幕的「显示 ×N」开关（showScrollN）解耦——那是两套独立呈现。
        if (focusEnabled) {
            if (focusThreshold == DanmakuPrefs.FOCUS_THRESHOLD_EGG) {
                // 彩蛋档：每条弹幕都升格为独立焦点，不按文案去重。
                // 原实现走 repPeaks（每文案仅一条），导致刷屏同文案只产 1 个焦点，
                // 同屏数永远被"文案种类数"卡住、铺不满 32。这里直接按 prepared 逐条升格，
                // at 取每条弹幕自身时刻，repeat 恒 1（单次文案不显示 ×N）。
                for (p in prepared) {
                    hotTexts.add(p.text)
                    hot += Hot(p.text, p.color, 1, p.at, holdMsPref, TextKey(p.text, p.color))
                }
            } else {
                // 普通档：按文案滑动窗峰值判定，达阈值才升格；每个文案只升一个焦点。
                for (rp in peaks) {
                    if (rp.peak >= focusThreshold) {
                        hotTexts.add(rp.text)
                        // 定格时长用用户设定值，不再随倍数增长。
                        hot += Hot(rp.text, rp.color, rp.peak, rp.at, holdMsPref, TextKey(rp.text, rp.color))
                    }
                }
            }
        }
        // 升格为焦点的文案不再进滚动轨道，避免同一文案既定格又滚动重复。
        val scrolling = ArrayList<Prepared>(effective.size)
        for (p in effective) {
            if (p.text in hotTexts) continue
            scrolling += p
        }
        hot.sortBy { it.at }
        hotQueue = hot
        // 水位线未初始化时（首次 bind/切集），把当前时间之前已过期的焦点跳过，
        // 不补播历史热点。之后靠 advanceHot 推进水位线，重排不再改它。
        if (hotPlayedThroughMs == Long.MIN_VALUE) {
            for (h in hot) if (h.at + h.holdMs <= anchor) hotPlayedThroughMs = h.at
        }

        val lastOnLane = arrayOfNulls<Scheduled>(lanes)
        val clearanceMs = LongArray(lanes)
        val output = ArrayList<Scheduled>(scrolling.size)
        var maxLane = -1

        // === 锁屏：正在屏幕上滚动的弹幕保持原位，不参与本轮重新贪心 ===
        // 位置 xAt 完全由 startMs 决定；窗口每 12s 推进会重排一次，若把在屏弹幕也
        // 重新分配轨道，startMs 会跳变（实测最大近 3s），表现为弹幕突然往前窜/回退。
        // 这里把上一版 scheduled 中此刻仍在屏（startMs<=now<endMs）的弹幕原样保留，
        // 并让其占用各自轨道，新弹幕只能排在它们之后，从而彻底消除位置跳变。
        val nowMs = anchor
        val onScreenKeys = HashSet<Pair<String, Long>>()
        for (s in scheduled) {
            if (s.startMs <= nowMs && nowMs < s.endMs && s.lane in 0 until lanes) {
                onScreenKeys.add(s.text to s.at)
                val clearance = ceil(travelMs * (s.widthPx + gapPx) / (width + s.widthPx)).toLong()
                    .coerceAtLeast(MIN_GAP_MS)
                val prev = lastOnLane[s.lane]
                // 同一轨道多条在屏弹幕：保留 startMs 最大的那条作为占用锚点。
                if (prev == null || s.startMs > prev.startMs) {
                    lastOnLane[s.lane] = s
                    clearanceMs[s.lane] = clearance
                }
                output.add(s)
                if (s.lane > maxLane) maxLane = s.lane
            }
        }

        // 后缀最大宽度（" ×99"）只测一次缓存，用于轨道间距预留；数字位数再多也盖不住它。
        val suffixReserve = textWidthCache.getOrPut(SUFFIX_MEASURE_KEY) { fill.measureText(SUFFIX_MEASURE_TEXT) }
        for ((text, color, at, repeat) in scrolling) {
            // 在屏弹幕位置已锁定，跳过，避免同一条被重新排一次导致跳变。
            if (text to at in onScreenKeys) continue
            // measureText 是 native 调用，同一文本（宽度与颜色无关）跨重排复用。
            val bodyWidthPx = textWidthCache.getOrPut(text) { fill.measureText(text) }
            if (bodyWidthPx <= 0f) continue
            // 滚动弹幕显示 ×N 时才给总宽加后缀预留（焦点弹幕不在滚动轨道、不受此开关影响）。
            val widthPx = if (showScrollN && repeat > 1) bodyWidthPx + suffixReserve else bodyWidthPx
            val clearance = ceil(travelMs * (widthPx + gapPx) / (width + widthPx)).toLong()
                .coerceAtLeast(MIN_GAP_MS)
            var bestLane = 0
            var bestStart = Long.MAX_VALUE
            for (lane in 0 until lanes) {
                val prev = lastOnLane[lane]
                val earliest = if (prev == null) at
                else maxOf(at, prev.startMs + maxOf(clearanceMs[lane], clearance))
                if (earliest < bestStart) {
                    bestStart = earliest
                    bestLane = lane
                }
            }
            if (bestStart > at + MAX_DELAY_MS) continue
            val item = Scheduled(
                text, color, at, bestStart, bestStart + travelMs, bestLane,
                widthPx, bodyWidthPx, repeat, TextKey(text, color),
            )
            lastOnLane[bestLane] = item
            clearanceMs[bestLane] = clearance
            output.add(item)
            if (bestLane > maxLane) maxLane = bestLane
        }
        output.sortBy { it.startMs }
        scheduled = output
        if (maxLane >= 0) contentRows = maxOf(contentRows, maxLane + 1)
    }

    /**
     * 焦点槽位剩余定格时间比例（1→0），末尾按总时长的 [HOT_FADE_RATIO] 淡出。
     * 时长越短淡出越短，避免 1 秒档里 0.5 秒淡出占掉大半。
     */
    private fun hotFade(slot: HotSlot, now: Long): Float {
        val remain = slot.startMs + slot.hot.holdMs - now
        val fadeMs = slot.hot.holdMs * HOT_FADE_RATIO
        return if (remain >= fadeMs) 1f else (remain.toFloat() / fadeMs).coerceIn(0f, 1f)
    }

    /**
     * 推进焦点弹幕队列：最多同屏 focusSlots 档位条数（≤[HOT_SLOTS_HARD_CAP]），前 4 条固定槽位、余者随机。
     * - 先把定格时间到（含淡出）的槽位释放；
     * - 只要还有空槽，就按 at 顺序把"已到播放时间"的焦点激活到空槽，天然并行；
     * - 同一时刻到来的多条焦点会一次占满多个槽位，形成"同时炸出"的效果；
     * - 用 at 水位线判断"播过没有"，重排/分批加载换队列对象也不会重播。
     */
    private fun advanceHot(now: Long) {
        val maxSlots = DanmakuPrefs.focusSlotsCount(focusSlots).coerceAtMost(HOT_SLOTS_HARD_CAP)
        // 1. 释放过期槽位（含淡出尾段）
        hotSlots.removeAll { slot -> now >= slot.startMs + slot.hot.holdMs }
        // 本轮开始时的槽位数：本轮新激活的刷屏焦点数 = 结束时槽位 − 这个值，
        // 评论焦点按「本次刷屏焦点出现几条」等量补入，共用同一批槽位、焦点优先。
        val slotsBefore = hotSlots.size
        if (hotQueue.isEmpty()) return

        val egg = focusThreshold == DanmakuPrefs.FOCUS_THRESHOLD_EGG
        // 彩蛋档：候选很多且条条升格，按游标循环取，不受"一次性水位线"限制，
        // 槽位一空就补，直到铺满 maxSlots，实现真正的满屏炸场。评论档永不参与。
        if (egg) {
            // 只取"已到播放时刻"的候选；按 at 升序，游标在其上循环，跳过已在屏的 at，避免同条重复占多槽。
            val onScreenAt = HashSet<Long>(hotSlots.size)
            for (s in hotSlots) onScreenAt.add(s.hot.at)
            var guard = 0
            while (hotSlots.size < maxSlots && guard < hotQueue.size) {
                val next = hotQueue[hotCursor % hotQueue.size]
                hotCursor++
                guard++
                if (next.at > now) continue          // 还没到点，跳过
                if (next.at in onScreenAt) continue   // 已在屏，不重复占位
                onScreenAt.add(next.at)
                val free = firstFreeSlot(maxSlots)
                if (free < 0) break
                val anchor = anchorForSlot(free, hotSlots)
                val palette = paletteForSlot(free, next.text)
                hotSlots.add(HotSlot(next, now + free * HOT_STAGGER_MS, free, anchor.first, anchor.second, palette))
            }
            return
        }

        // 普通档：按 at 水位线一次性消费，重排/分批加载不重播。
        while (hotSlots.size < maxSlots) {
            var next: Hot? = null
            for (h in hotQueue) {
                if (h.at <= hotPlayedThroughMs) continue
                if (h.at > now) break
                next = h
                break
            }
            if (next == null) break
            hotPlayedThroughMs = next.at
            val free = firstFreeSlot(maxSlots)
            if (free < 0) break
            // 锚点：前 4 条固定四面环绕；第 5 条起随机取点（避开已占用锚点）
            val anchor = anchorForSlot(free, hotSlots)
            val palette = paletteForSlot(free, next.text)
            // 轻微错峰：同一批激活时按槽位号延迟一点点，避免多条完全同步弹出显得呆板
            hotSlots.add(HotSlot(next, now + free * HOT_STAGGER_MS, free, anchor.first, anchor.second, palette))
        }
        // 评论跟随刷屏：本轮新激活几条刷屏，就补几条评论；与刷屏共用槽位、焦点优先。
        fillCommentFocus(maxSlots, hotSlots.size - slotsBefore, now)
    }

    /**
     * 评论焦点联动：本轮新激活了 [activated] 条刷屏焦点，就从评论池补等量（按点赞降序）评论焦点，
     * 与刷屏焦点共用同屏槽位上限 [maxSlots]，焦点优先（刷屏先占槽）。弹过的评论用 [commentCursor] 跳过，
     * 本次会话不重复。评论没有播放时间轴，startMs 取当前时刻，随本批焦点一起出现、一起定格消失。
     */
    private fun fillCommentFocus(maxSlots: Int, activated: Int, now: Long) {
        // 剧集评论默认不参与；彩蛋档哪怕开关开着也永不补位。
        if (!commentFocusEnabled || focusThreshold == DanmakuPrefs.FOCUS_THRESHOLD_EGG) return
        if (activated <= 0 || commentFocusPool.isEmpty() || commentCursor >= commentFocusPool.size) return
        var toAdd = minOf(activated, commentFocusPool.size - commentCursor)
        while (toAdd > 0) {
            val free = firstFreeSlot(maxSlots)
            if (free < 0) break
            val entry = commentFocusPool[commentCursor]
            commentCursor++
            toAdd--
            val color = Color.WHITE
            // 评论焦点从 ×1 递增到进池时算好的 ×N，节奏与刷屏焦点一致。
            val hot = Hot(entry.text, color, entry.repeat, now, holdMsPref, TextKey(entry.text, color))
            val anchor = anchorForSlot(free, hotSlots)
            val palette = paletteForSlot(free, entry.text)
            hotSlots.add(HotSlot(hot, now + free * HOT_STAGGER_MS, free, anchor.first, anchor.second, palette))
        }
    }

    /** 剧集评论参与互动开关。即时生效，不必等到下一批刷屏焦点出现。 */
    override fun setCommentFocus(enabled: Boolean) {
        if (enabled == commentFocusEnabled) return
        commentFocusEnabled = enabled
        invalidate()
    }

    /**
     * 评论文本只在「作为焦点弹幕上屏」这一步清洗：把控制字符（换行/制表/DEL/C1/U+2028/U+2029）
     * 换成空格再 trim，等价于弹幕在服务端脚本侧做的 replace(/[\x00-\x1f\x7f-\x9f\u2028\u2029]/g," ").trim()。
     * 清洗只发生在这条上屏路径；CommentFocusItem 里的数据保持原文，
     * 将来若做独立评论入口可直接用原文，不受这里影响。
     */
    private fun sanitizeCommentForHot(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val code = ch.code
            sb.append(if (code in 0x00..0x1f || code in 0x7f..0x9f || code == 0x2028 || code == 0x2029) ' ' else ch)
        }
        return sb.toString().trim()
    }

    /**
     * 注入当前集普通评论作为焦点来源：[items] 需已按点赞从高到低排好。
     * 每条的 ×N 在此算一次并固定：热度=min(点赞数, 该档上限)，实际值=热度×随机(0.9~1.0) 向下取整，
     * 只向下浮动、不超过上限；同一条会话内不再变化。覆盖旧池并重置会话游标，空列表表示本集不弹。
     */
    override fun submitCommentFocus(items: List<CommentFocusItem>) {
        val cap = DanmakuPrefs.commentRepeatCap(holdStepsCur)
        commentFocusPool = items.mapNotNull { item ->
            val text = DanmakuEmoji.display(sanitizeCommentForHot(item.text)).take(MAX_TEXT_CHARS).takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val heat = minOf(item.likes.coerceAtLeast(0), cap)
            val repeat = (heat * (0.9f + commentRandom.nextFloat() * 0.1f)).toInt().coerceIn(1, cap)
            CommentHot(text, repeat)
        }
        commentCursor = 0
        invalidate()
    }

    /** 找第一个未被占用的槽位号（0..maxSlots-1），找不到返回 -1。 */
    private fun firstFreeSlot(maxSlots: Int): Int {
        val taken = HashSet<Int>(hotSlots.size)
        for (s in hotSlots) taken.add(s.slot)
        for (i in 0 until maxSlots) if (i !in taken) return i
        return -1
    }

    /**
     * 槽位锚点：按当前位置样式档取固定锚点数组，前 N 条落固定位；
     * 超出锚点数（"全屏"档第 5 条起，或"随机铺满"档全部）在安全范围内随机取点，
     * 最多重试 12 次避开已有锚点，避免焦点糊在一起。返回 (宽比例, 高比例)。
     */
    private fun anchorForSlot(slot: Int, occupied: List<HotSlot>): Pair<Float, Float> {
        // 按位置样式档位取固定锚点；超出锚点数（含"随机铺满"的空锚点）则走随机取点避开已占用。
        val anchors = anchorsForPosition(focusPosition)
        if (slot < anchors.size) return anchors[slot]
        var best: Pair<Float, Float> = if (anchors.isEmpty()) 0.5f to 0.5f else anchors[slot % anchors.size]
        var bestDist = -1f
        repeat(12) {
            val x = HOT_RANDOM_X_MIN + hotRandom.nextFloat() * (HOT_RANDOM_X_MAX - HOT_RANDOM_X_MIN)
            val y = HOT_RANDOM_Y_MIN + hotRandom.nextFloat() * (HOT_RANDOM_Y_MAX - HOT_RANDOM_Y_MIN)
            var nearest = Float.MAX_VALUE
            for (o in occupied) {
                val dx = x - o.anchorX
                val dy = y - o.anchorY
                nearest = minOf(nearest, dx * dx + dy * dy)
            }
            if (nearest > bestDist) { bestDist = nearest; best = x to y }
            if (nearest > 0.10f) return best // 距离足够，提前结束
        }
        return best
    }

    /**
     * 配色下标（0..31）：
     * - focusBg=0 推荐：同屏多条自动用不同代表色（红金0 / 蓝6 / 紫13 / 青绿10）；
     * - focusBg=1..32 指定同一组；
     * - focusBg=33 随机：用文本哈希确定，同一文案每次显示颜色稳定。
     */
    private fun paletteForSlot(slot: Int, text: String): Int = when {
        focusBg == DanmakuPrefs.FOCUS_BG_RECOMMEND -> intArrayOf(0, 6, 13, 10)[slot % 4]
        focusBg == DanmakuPrefs.FOCUS_BG_RANDOM -> Math.floorMod(text.hashCode(), HOT_PALETTE_COUNT)
        else -> (focusBg - 1).coerceIn(0, HOT_PALETTE_COUNT - 1)
    }

    /**
     * 焦点正文/后缀的烤字颜色：按字体色模式决定是否覆盖弹幕原色。
     * 模式 4「随机」：按 [seed] 文案哈希从候选板稳定取色——同一刷屏文案每次都同色，
     * 且正文与 ×N 后缀传同一个 seed 保证同色。二次调用若传入的已是候选色则原样返回（幂等），
     * 避免 drawHot 里 focusTextColor 的结果再被 hotSuffixBitmap 二次转换而变色。
     */
    private fun focusTextColor(original: Int, seed: String = ""): Int {
        // 弹幕颜色为「多彩」时，焦点强制跟随每条弹幕自己的颜色：
        // 忽略字体色模式（含默认鎏金），让焦点与各条弹幕本色一致、不串色。
        if (colorMode == COLOR_MODE_COLORFUL) return original
        return when (DanmakuPrefs.focusFontColor(focusFontColor)) {
            1 -> HOT_FONT_PURE_WHITE
            2 -> HOT_FONT_GOLD
            3 -> HOT_FONT_WARM_WHITE
            4 -> {
                if (original in HOT_FONT_RANDOM_COLORS) original
                else HOT_FONT_RANDOM_COLORS[Math.floorMod(seed.hashCode(), HOT_FONT_RANDOM_COLORS.size)]
            }
            else -> original
        }
    }

    private fun colorOf(comment: Danmaku): Int = when {
        colorMode == COLOR_MODE_COLORFUL -> {
            val seed = if (comment.id.isNotEmpty()) comment.id.hashCode()
            else 31 * comment.offsetMs.hashCode() + comment.text.hashCode()
            COLORFUL_COLORS[Math.floorMod(seed, COLORFUL_COLORS.size)]
        }
        colorMode >= COLOR_MODE_FIRST -> COLOR_VALUES[colorMode - COLOR_MODE_FIRST]
        else -> comment.color ?: Color.WHITE
    }

    /** 二分：第一个 startMs > timeMs 的下标。scheduled 按 startMs 升序。 */
    private fun firstStartingAfter(timeMs: Long): Int {
        var low = 0
        var high = scheduled.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (scheduled[mid].startMs <= timeMs) low = mid + 1 else high = mid
        }
        return low
    }

    /**
     * 在普通 View 的 onDraw Canvas 上画一帧（HWUI 正常分发，不碰 EGL）。
     * [now] 每帧从播放器实时读取，保证一帧内所有弹幕位置用同一时间点。
     */
    private fun drawFrame(canvas: Canvas, now: Long) {
        if (width <= 0 || height <= 0) return
        advanceHot(now)

        val from = now - travelMs
        val first = firstStartingAfter(from)
        val end = firstStartingAfter(now)

        // 只裁不画底：普通 View 每帧由系统重建 display list，上一帧内容不会残留；
        // 绝不能 drawColor(CLEAR)——会打穿下层视频合成露出黑底。
        val rows = contentRows.coerceAtLeast(1)
        val clipBottom = (rows * lineHeightPx).coerceAtMost(height.toFloat())
        canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), clipBottom)

        bitmapPaint.alpha = opacityAlpha
        val paint = if (opacityAlpha == 255) null else bitmapPaint
        for (i in first until end) {
            val item = scheduled[i]
            val x = item.xAt(now, width)
            val top = (item.lane * lineHeightPx).roundToInt().toFloat()
            canvas.drawBitmap(bitmapFor(item), x, top, paint)
            // 滚动弹幕 ×N 递增动效：受「显示 ×N」开关控制；焦点弹幕始终带 N，走 drawHot 独立绘制。
            // 普通弹幕 repeat=1 或关闭显示时完全跳过，零额外开销。
            if (showScrollN && item.repeat > 1) {
                val n = item.repeatAt(now)
                canvas.drawBitmap(suffixBitmap(suffixLabel(n), item.color), x + item.bodyWidthPx, top, paint)
            }
        }
        canvas.restore()

        // 焦点弹幕画在滚动区之上、不受轨道 clip 限制：最多 4 条按固定槽位环绕定格。
        for (i in hotSlots.indices) {
            drawHot(canvas, hotSlots[i], now)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        // 每帧实时读播放器进度（读的是当前 player 字段，旋转重建后自动指向新 player）。
        val now = positionProvider().coerceAtLeast(0L)
        // 绘制只看有无数据源，不检查 running：暂停时用不变的 currentPosition 画静止帧，
        // 弹幕停在暂停那一刻。
        if (loader != null) drawFrame(canvas, now)
        // 局域网实时弹幕独立走墙钟叠加，不占官方轨道、不进缓冲，暂停/无官方弹幕时照常滚动。
        drawRemote(canvas)
        // 自持续：播放中且 attached 时按 vsync 连续绘制；暂停时靠 tick 的 500ms 兜底画静止帧。
        if (running && isAttachedToWindow) postInvalidateOnAnimation()
    }

    // ---------------------------------------------------------------- 局域网实时弹幕
    // 与官方弹幕完全隔离：墙钟驱动、固定 6 秒横穿、区域内随机选行，不占用官方滚动轨道。
    // 升格为焦点的跨端弹幕则并入焦点层（独立墙钟槽位），复用官方焦点胶囊、字号、配色与槽位调度，
    // 并与官方焦点共享锚点避让，避免两套焦点互相叠在一起。
    private data class RemoteBullet(
        val bitmap: Bitmap,
        val startWall: Long,
        val row: Int,
        val y: Float,
        /** 自定义 ×N：正文位图只含正文，×1→×N 在绘制时按行程爬坡。 */
        val repeat: Int,
        val color: Int,
    )

    /** 跨端弹幕 ×N 爬坡：与官方滚动弹幕同一节奏（38%~90% 行程、每步 200ms）。 */
    private fun remoteRepeatAt(b: RemoteBullet, wall: Long): Int {
        if (b.repeat <= 1) return b.repeat
        val delay = remoteTravelMs * REPEAT_START_PCT / 100
        val window = remoteTravelMs * (REPEAT_END_PCT - REPEAT_START_PCT) / 100
        val steps = b.repeat - 1
        val growMs = (steps * REPEAT_STEP_MS).coerceAtMost(window)
        val elapsed = (wall - b.startWall) - delay
        if (elapsed <= 0L) return 1
        if (elapsed >= growMs) return b.repeat
        return 1 + (elapsed * steps / growMs).toInt().coerceIn(0, steps)
    }

    private val remoteBullets = ArrayList<RemoteBullet>(8)
    /** 跨端焦点：墙钟驱动，与官方 [hotSlots] 共用锚点避让与外观档，但时间轴独立，不受媒体进度影响。 */
    private val remoteHotSlots = ArrayList<HotSlot>(4)
    /** 每条弹幕行的上次落点墙钟，用于区域内随机时避开刚用过的行，防止连发叠字。 */
    private val remoteRowLastUsed = LongArray(16)
    private val remoteRandom = Random(SystemClock.elapsedRealtime())
    private val remoteTravelMs = 6_000L

    /**
     * 跨端弹幕颜色跟随本端播放页当前颜色设置：
     * 0=默认（保留对端颜色或白）、1=多彩、2..9=八种单色。
     * 字号/描边/不透明度由 [fill]/[outline]/[opacityAlpha] 自带，同样跟随播放页设置。
     */
    private fun remoteColor(senderColor: Int?, text: String): Int = when {
        colorMode == COLOR_MODE_COLORFUL ->
            senderColor ?: COLORFUL_COLORS[Math.floorMod(text.hashCode(), COLORFUL_COLORS.size)]
        colorMode >= COLOR_MODE_FIRST -> COLOR_VALUES[colorMode - COLOR_MODE_FIRST]
        else -> senderColor ?: Color.WHITE
    }

    /** 跨端弹幕可用行区域：避开顶部状态栏与底部控制条，行高跟随当前字号档。 */
    private fun remoteRowGeometry(): Triple<Float, Float, Int> {
        val rowH = lineHeightPx.coerceAtLeast(baseTextSize * 1.4f)
        val topPad = (height * 0.06f).coerceAtLeast(0f)
        val bottomPad = (height * 0.10f).coerceAtLeast(0f)
        val rows = ((height - topPad - bottomPad) / rowH).toInt().coerceIn(3, remoteRowLastUsed.size)
        return Triple(topPad, rowH, rows)
    }

    /** 在所选区域内随机挑一行，并优先避开 [REMOTE_ROW_COOLDOWN_MS] 内刚用过的行。 */
    private fun pickRemoteRow(position: Int, rows: Int, wall: Long): Int {
        val pos = LanModels.danmakuPosition(position)
        val first = when (pos) {
            1 -> 0
            2 -> rows / 3
            3 -> (rows * 2) / 3
            else -> 0
        }
        val lastExclusive = when (pos) {
            1 -> (rows / 3).coerceAtLeast(first + 1)
            2 -> ((rows * 2) / 3).coerceAtLeast(first + 1)
            3 -> rows
            else -> rows
        }
        val candidates = (first until lastExclusive.coerceAtMost(rows)).toList().ifEmpty { listOf(0) }
        val cool = candidates.filter { wall - remoteRowLastUsed[it] >= REMOTE_ROW_COOLDOWN_MS }
        val pool = cool.ifEmpty { candidates }
        val picked = pool[remoteRandom.nextInt(pool.size)]
        remoteRowLastUsed[picked] = wall
        return picked
    }

    /** 升格焦点：直接占一个焦点槽位，共用槽位上限、锚点避让与配色规则，×N 由 [repeat] 指定。 */
    private fun pushRemoteHot(text: String, tint: Int, repeat: Int, wall: Long) {
        val maxSlots = DanmakuPrefs.focusSlotsCount(focusSlots).coerceAtMost(HOT_SLOTS_HARD_CAP).coerceAtLeast(1)
        remoteHotSlots.removeAll { wall >= it.startMs + it.hot.holdMs }
        val occupied = remoteHotSlots.map { it.slot }.toSet()
        val free = (0 until maxSlots).firstOrNull { it !in occupied }
        if (free == null) {
            // 焦点槽已满：顶掉最旧的一条，保证用户刚发的焦点弹幕立即上屏。
            val oldest = remoteHotSlots.minByOrNull { it.startMs } ?: return
            remoteHotSlots.remove(oldest)
            val all = ArrayList<HotSlot>(hotSlots.size + remoteHotSlots.size).apply {
                addAll(hotSlots); addAll(remoteHotSlots)
            }
            val anchor = anchorForSlot(oldest.slot, all)
            val palette = paletteForSlot(oldest.slot, text)
            val hot = Hot(text, tint, repeat, wall, holdMsPref, TextKey(text, tint))
            remoteHotSlots.add(HotSlot(hot, wall, oldest.slot, anchor.first, anchor.second, palette))
        } else {
            val all = ArrayList<HotSlot>(hotSlots.size + remoteHotSlots.size).apply {
                addAll(hotSlots); addAll(remoteHotSlots)
            }
            val anchor = anchorForSlot(free, all)
            val palette = paletteForSlot(free, text)
            val hot = Hot(text, tint, repeat, wall, holdMsPref, TextKey(text, tint))
            remoteHotSlots.add(HotSlot(hot, wall + free * HOT_STAGGER_MS, free, anchor.first, anchor.second, palette))
        }
    }

    override fun showRemote(
        text: String,
        color: Int?,
        position: Int,
        repeat: Int,
    ) {
        if (width <= 0 || text.isBlank()) return
        val clean = text.take(80)
        val n = LanModels.danmakuRepeat(repeat)
        val tint = remoteColor(color, clean)
        val wall = SystemClock.uptimeMillis()
        // 焦点升格由电视端全局焦点弹幕设置决定：总开关关闭→不升格；彩蛋档→任意弹幕升格；
        // 其余档位→×N 达到「N 条」门槛即升格为焦点弹幕，未达门槛只做普通爬坡。
        val threshold = DanmakuPrefs.focusThreshold(focusThreshold)
        val promoted = focusEnabled && (threshold == DanmakuPrefs.FOCUS_THRESHOLD_EGG || n >= threshold)
        if (promoted) {
            pushRemoteHot(clean, tint, n, wall)
            invalidate()
            return
        }
        // 普通跨端弹幕：正文位图只烤正文，×N 后缀随行程从 ×1 爬到 ×N（与官方滚动弹幕同款）。
        val bodyWidth = fill.measureText(clean)
        val bitmap = bakeText(clean, tint, bodyWidth)
        val (topPad, rowH, rows) = remoteRowGeometry()
        val row = pickRemoteRow(position, rows, wall)
        val y = (topPad + row.toFloat() * rowH).coerceIn(0f, (height - bitmap.height).coerceAtLeast(0).toFloat())
        synchronized(remoteBullets) {
            remoteBullets += RemoteBullet(bitmap, wall, row, y, n, tint)
            while (remoteBullets.size > 16) remoteBullets.removeAt(0)
        }
        invalidate()
    }

    private fun drawRemote(canvas: Canvas) {
        val wall = SystemClock.uptimeMillis()
        synchronized(remoteBullets) {
            remoteBullets.removeAll { wall - it.startWall > remoteTravelMs + 200L }
        }
        if (remoteHotSlots.isNotEmpty()) {
            remoteHotSlots.removeAll { wall >= it.startMs + it.hot.holdMs }
            for (slot in remoteHotSlots) drawHot(canvas, slot, wall)
        }
        bitmapPaint.alpha = opacityAlpha
        synchronized(remoteBullets) {
            for (b in remoteBullets) {
                val progress = (wall - b.startWall).toFloat() / remoteTravelMs.toFloat()
                if (progress < 0f || progress > 1f) continue
                val x = width.toFloat() - (width.toFloat() + b.bitmap.width) * progress
                canvas.drawBitmap(b.bitmap, x, b.y, bitmapPaint)
                if (b.repeat > 1) {
                    val n = remoteRepeatAt(b, wall)
                    canvas.drawBitmap(suffixBitmap(suffixLabel(n), b.color), x + b.bitmap.width, b.y, bitmapPaint)
                }
            }
        }
    }

    /**
     * 把一段文字烤成位图（描边 + 填充）。正文与 ×N 后缀共用，用局部 Paint 不碰共享的
     * fill/outline——预热与 onDraw 的烤字都不改共享状态，避免颜色/alpha 串台。
     * [widthHint] 传正文实测宽度；后缀传 0 让它按文字自身宽度测量。
     */
    private fun bakeText(text: String, color: Int, widthHint: Float = 0f): Bitmap {
        val stroke = cachedStrokeWidth
        val textPaint = Paint(fill)
        textPaint.color = color
        textPaint.alpha = 255
        val outlinePaint = Paint(outline)
        outlinePaint.alpha = 255
        val metrics = textPaint.fontMetrics
        val measured = if (widthHint > 0f) widthHint else textPaint.measureText(text)
        val width = ceil(measured + stroke).toInt().coerceAtLeast(1)
        val height = ceil(metrics.descent - metrics.ascent + stroke).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val baseline = -metrics.ascent + stroke / 2f
        canvas.drawText(text, stroke / 2f, baseline, outlinePaint)
        canvas.drawText(text, stroke / 2f, baseline, textPaint)
        return bitmap
    }

    /** 取（或烤）一句正文的位图；预热命中时这里是纯查表，不产生绘制开销。 */
    private fun bitmapFor(item: Scheduled): Bitmap =
        textCache[item.cacheKey] ?: bakeText(item.text, item.color, item.bodyWidthPx)
            .also { textCache[item.cacheKey] = it }

    /**
     * 画一条焦点弹幕：按 [HotSlot.slot] 落在固定环绕槽位（上/左上/右上/左下/右下），
     * 金边红底胶囊 + 放大文字。为减少遮挡：胶囊降低不透明度、字号比原来收一档。
     * 出场用 [HOT_POP_MS] 毫秒做缩放弹出，定格期间 ×1→×N 加速递增，末尾淡出。
     * 胶囊按最终 ×N 宽度定宽，递增时只换右下角后缀位图，整条不抖、不位移。
     */
    private fun drawHot(canvas: Canvas, slot: HotSlot, now: Long) {
        val hot = slot.hot
        val fade = hotFade(slot, now)
        if (fade <= 0f) return
        val elapsed = now - slot.startMs
        if (elapsed < 0L) return // 错峰延迟未到，先不画

        // 字体色按模式覆盖（烤字函数内部处理），返回用于后缀的同一颜色（带文案种子，随机模式稳定）。
        val textColor = focusTextColor(hot.color, hot.text)
        val body = hotBodyBitmap(hot)
        // 彩蛋档里只出现一次的文案 repeat=1：不显示 ×N（×1 无意义），胶囊只包正文。
        // repeat≥2 照常按最终值定宽：递增时短数字右边留白、不把框顶来顶去，视觉重心稳定。
        val showSuffix = hot.repeat > 1
        val finalSuffix = if (showSuffix) hotSuffixBitmap(hot.repeat, textColor, hot.text) else null
        // Bitmap.width/height 是 Int，必须显式转 Float，否则与 padding 的 Float 相加会被推断成 Any 而编译失败。
        val suffixW = (finalSuffix?.width ?: 0).toFloat()
        val suffixH = (finalSuffix?.height ?: 0).toFloat()
        // 精致紧凑：左右留白 0.32×（原 0.5×），上下收窄到 0.12×（原 0.18×），
        // 焦点感交给配色与 ×N 动效，减少色块对画面的遮挡。
        val padX = (hotFill.textSize * 0.32f).roundToInt()
        val padY = (hotFill.textSize * 0.12f).roundToInt()
        val capW = body.width.toFloat() + suffixW + padX * 2f
        val capH = maxOf(body.height.toFloat(), suffixH) + padY * 2f

        // 出场缩放 0.78→1.0（ease-out）；fitScale 保证任何字号/锚点整条都装得进安全区。
        val pop = if (elapsed < HOT_POP_MS) {
            0.78f + 0.22f * (1f - (1f - elapsed.toFloat() / HOT_POP_MS) * (1f - elapsed.toFloat() / HOT_POP_MS))
        } else 1f
        val marginX = width * HOT_SAFE_MARGIN_RATIO
        val marginY = height * HOT_SAFE_MARGIN_RATIO
        val availW = (width - marginX * 2f).coerceAtLeast(1f)
        val availH = (height - marginY * 2f).coerceAtLeast(1f)
        val fitScale = minOf(1f, availW / capW, availH / capH).coerceAtLeast(0.05f)
        val scale = pop * fitScale

        // 按槽位锚点定中心；把缩放后的半宽/半高钳制进安全区，保证不贴边、不溢出。
        val halfW = capW * scale / 2f
        val halfH = capH * scale / 2f
        val centerX = (width * slot.anchorX).coerceIn(marginX + halfW, (width - marginX - halfW).coerceAtLeast(marginX + halfW))
        val centerY = (height * slot.anchorY).coerceIn(marginY + halfH, (height - marginY - halfH).coerceAtLeast(marginY + halfH))
        val left = centerX - capW / 2f
        val top = centerY - capH / 2f
        // 圆角按"以前的弧率"重算：压扁只收字的上下留白（padY=0.12×），
        // 但圆角不跟着缩水——横向沿用未压扁（0.18× 留白）时的药丸半径，纵向贴合压扁后的半高。
        // ry 保证不溢出、rx 更大让两端依旧饱满不发尖，等效"压扁后重新算过的椭圆药丸"。
        val textH = maxOf(body.height.toFloat(), suffixH)
        val ry = capH / 2f
        val rx = ((textH + 2f * hotFill.textSize * 0.18f) / 2f)
            .coerceAtMost(capW / 2f).coerceAtLeast(ry)
        val rect = RectF(left, top, left + capW, top + capH)

        canvas.save()
        canvas.translate(centerX, centerY)
        canvas.scale(scale, scale)
        canvas.translate(-centerX, -centerY)

        // 按该条确定的配色取胶囊（激活时定下，绘制期稳定），底色透明度用户可调、不影响文字。
        val pi = slot.palette.coerceIn(0, HOT_PALETTE_COUNT - 1)
        val capsule = hotCapsules[pi]
        val border = hotCapsuleBorders[pi]
        val alpha = (opacityAlpha * fade * DanmakuPrefs.focusBgAlphaValue(focusBgAlpha)).toInt().coerceIn(0, 255)
        capsule.alpha = alpha
        border.alpha = alpha
        canvas.drawRoundRect(rect, rx, ry, capsule)
        canvas.drawRoundRect(rect, rx, ry, border)
        bitmapPaint.alpha = (opacityAlpha * fade).toInt().coerceIn(0, 255)
        canvas.drawBitmap(body, left + padX, top + padY, bitmapPaint)
        // ×N 加速递增：起步 ×1，当前数字后缀位图从缓存取，每帧只多一次 blit。
        // repeat=1（彩蛋单次文案）不画后缀。
        if (showSuffix) {
            val n = hotRepeatAt(now, slot)
            canvas.drawBitmap(
                hotSuffixBitmap(n, textColor, hot.text),
                left + padX + body.width,
                top + padY,
                bitmapPaint,
            )
        }
        canvas.restore()
    }

    /**
     * 焦点弹幕 ×N 递增：在定格时长前 [HOT_GROW_RATIO] 段内从 ×1 走到 ×N，
     * 走 ease-out（1-(1-t)³）——开头数字停得久、越往后跳得越快，形成"由慢到快"的爆发感；
     * 递增段结束后稳定显示 ×N 直到淡出。无论 N 多大都在固定时长内跳完（曲线天然归一化）。
     */
    private fun hotRepeatAt(now: Long, slot: HotSlot): Int {
        val hot = slot.hot
        if (hot.repeat <= 1) return hot.repeat
        val steps = hot.repeat - 1
        val elapsed = now - slot.startMs
        if (elapsed <= 0L) return 1
        val growMs = (hot.holdMs * HOT_GROW_RATIO).toLong().coerceAtLeast(1L)
        if (elapsed >= growMs) return hot.repeat
        val t = elapsed.toFloat() / growMs
        val eased = 1f - (1f - t) * (1f - t) * (1f - t) // ease-out cubic：先慢后快
        return 1 + (eased * steps).toInt().coerceIn(0, steps)
    }

    /**
     * 焦点弹幕正文位图（放大字号，含描边）；独立缓存，跨重排复用。
     * 长评论/长弹幕按可用宽度截断并加省略号，避免 fitScale 把整条连同字号缩成蚂蚁字。
     * 缓存 key 用「截断后的文本」：宽度变化会让 key 变化而自然重烤，短文本未截断则照常复用。
     */
    private fun hotBodyBitmap(hot: Hot): Bitmap {
        // 缓存 key 与烤字色都用「字体色模式覆盖后」的颜色，切换字体色不会串缓存。
        val c = focusTextColor(hot.color, hot.text)
        // width<=0（预热早于 layout）：跳过截断，用原文，避免把省略号结果缓存进绘制路径。
        val maxTextW = if (width <= 0) Float.MAX_VALUE else {
            val safeW = (width - width * HOT_SAFE_MARGIN_RATIO * 2f).coerceAtLeast(1f)
            val padX = hotFill.textSize * 0.32f * 2f            // drawHot 左右留白
            val suffixReserve = hotFill.measureText(" ×999")   // 最大 ×N 后缀预留，避免顶到边
            (safeW - padX - suffixReserve).coerceAtLeast(hotFill.textSize)
        }
        val shown = fitHotText(hot.text, maxTextW)
        val key = TextKey(shown, c)
        return hotTextCache[key] ?: bakeHot(shown, c).also { hotTextCache[key] = it }
    }

    /** 焦点弹幕 ×N 后缀位图（放大字号）；递增每帧换的是这张已烤好的位图。 */
    private fun hotSuffixBitmap(n: Int, color: Int, seed: String): Bitmap {
        val label = suffixLabel(n)
        // color 已是 focusTextColor 覆盖后的颜色（幂等）；seed 用于在随机模式下保持一致。
        val c = focusTextColor(color, seed)
        val key = TextKey(label, c)
        return hotSuffixCache[key] ?: bakeHot(label, c).also { hotSuffixCache[key] = it }
    }

    /**
     * 长评论按可用宽度截断并加省略号，保住焦点字号不被 fitScale 缩成蚂蚁字。
     * 逐 Unicode code point 累加宽度，避免切断 emoji 代理对；最多取 MAX_TEXT_CHARS 个字符兜底。
     * [maxTextWidth] 已扣除安全边距、胶囊 padding 与 ×N 后缀预留宽度。
     */
    private fun fitHotText(text: String, maxTextWidth: Float): String {
        if (text.isEmpty()) return text
        if (maxTextWidth <= 0f) return text.take(MAX_TEXT_CHARS)
        val measure = Paint(hotFill) // 局部 Paint，测量不改共享状态
        if (measure.measureText(text) <= maxTextWidth) return text.take(MAX_TEXT_CHARS)
        val ellipsis = "…"
        val sb = StringBuilder()
        var i = 0
        while (i < text.length && sb.length < MAX_TEXT_CHARS) {
            val cp = text.codePointAt(i)
            sb.appendCodePoint(cp)
            if (measure.measureText(sb.toString() + ellipsis) > maxTextWidth) {
                sb.delete(sb.length - Character.charCount(cp), sb.length)
                break
            }
            i += Character.charCount(cp)
        }
        return if (sb.isEmpty()) ellipsis else sb.toString() + ellipsis
    }

    /** 用放大的 hotFill/hotOutline 烤字；局部 Paint 不碰共享状态。 */
    @SuppressLint("Range") // android.graphics.Paint.alpha 合法范围是 0..255，lint 此处误判为 0..1
    private fun bakeHot(text: String, color: Int): Bitmap {
        val stroke = hotOutline.strokeWidth
        val fill = Paint(hotFill).apply { this.color = color; alpha = 255 }
        val outline = Paint(hotOutline).apply { alpha = 255 }
        val metrics = fill.fontMetrics
        val w = ceil(fill.measureText(text) + stroke).toInt().coerceAtLeast(1)
        val h = ceil(metrics.descent - metrics.ascent + stroke).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val baseline = -metrics.ascent + stroke / 2f
        canvas.drawText(text, stroke / 2f, baseline, outline)
        canvas.drawText(text, stroke / 2f, baseline, fill)
        return bitmap
    }

    /**
     * 取（或烤）×N 后缀位图。独立小缓存，key=文本+颜色；数字种类极少（×2..×N），
     * 递增动效每帧只是换一个已烤好的位图，避免在 60fps 路径里 drawText。
     */
    private fun suffixBitmap(label: String, color: Int): Bitmap {
        val key = TextKey(label, color)
        return suffixCache[key] ?: bakeText(label, color).also { suffixCache[key] = it }
    }

    /**
     * 在低频 tick 里预烤即将入场的弹幕，把 createBitmap + drawText 从 60fps 的
     * onDraw 关键路径挪走。只烤"当前在屏 + 未来 1 秒入场"的，避免首帧集中烤整集。
     */
    private fun prewarm(now: Long) {
        val horizon = now + PREWARM_AHEAD_MS
        for (item in scheduled) {
            if (item.endMs < now) continue
            if (item.startMs > horizon) break // scheduled 按 startMs 升序
            if (!textCache.containsKey(item.cacheKey)) {
                textCache[item.cacheKey] = bakeText(item.text, item.color, item.bodyWidthPx)
            }
            // 合并弹幕：把动效会用到的全部后缀提前烤好（×2..×N，数量极少），
            // 递增时纯查表，onDraw 全程零烤字。
            if (showScrollN && item.repeat > 1) {
                for (n in 2..item.repeat) suffixBitmap(suffixLabel(n), item.color)
            }
        }
        // 焦点弹幕：预热即将定格的热点的正文 + 递增会用到的后缀位图。
        // 焦点永远带 N；对超大 N 只烤采样帧（末尾密集段 + 终值），避免 LRU 抖动重烤掉帧。
        for (hot in hotQueue) {
            if (hot.at > horizon) break
            hotBodyBitmap(hot)
            val n = hot.repeat
            if (n <= 1) continue // 彩蛋单次文案不显示 ×N，无需预热后缀
            val suffixColor = focusTextColor(hot.color, hot.text)
            if (n <= HOT_SUFFIX_BAKE_CAP) {
                for (i in 1..n) hotSuffixBitmap(i, suffixColor, hot.text)
            } else {
                // 大 N：ease-out 下后段数字停留极短，烤关键采样帧 + 终值即可覆盖观感。
                val sample = LinkedHashSet<Int>()
                for (i in 1..HOT_SUFFIX_SAMPLE_HEAD) sample.add(i)
                val tailStart = n - HOT_SUFFIX_SAMPLE_TAIL
                for (i in tailStart..n) sample.add(i.coerceAtLeast(1))
                val span = n - HOT_SUFFIX_SAMPLE_HEAD - HOT_SUFFIX_SAMPLE_TAIL
                if (span > 0) {
                    var i = HOT_SUFFIX_SAMPLE_HEAD + span / HOT_SUFFIX_SAMPLE_MID
                    while (i < tailStart) { sample.add(i); i += span / HOT_SUFFIX_SAMPLE_MID }
                }
                for (v in sample) hotSuffixBitmap(v.coerceAtLeast(1), suffixColor, hot.text)
            }
        }
    }

    /** 清掉正在定格的焦点弹幕（切集/关开关时调用）。 */
    private fun resetHot() {
        hotQueue = emptyList()
        hotPlayedThroughMs = Long.MIN_VALUE
        hotCursor = 0
        hotSlots.clear()
        remoteHotSlots.clear()
        // 注意：评论池不在这里清。resetHot 同时被「设置变更」与「切集重绑」调用，
        // 若在此清池，播放中改定格时长/外观会误清本集评论、导致剩余部分不再补评论焦点。
        // 评论池只在真正切集（bind）时清，由 clearCommentFocusPool() 负责。
    }

    /** 真正切集/重绑时清空旧集评论池；播放中改设置不走这里，本集评论得以保留。 */
    private fun clearCommentFocusPool() {
        commentFocusPool = emptyList()
        commentCursor = 0
    }

    /** 字号/描边变化会让位图与测得宽度都失真，整体重建；换集时也调用，尽早释放。 */
    private fun clearTextCache() {
        textCache.clear()
        suffixCache.clear()
        textWidthCache.clear()
        hotTextCache.clear()
        hotSuffixCache.clear()
    }

    // ---------------------------------------------------------------- 对外接口（保持兼容）

    override fun applyPrefs(opacityPct: Int, font: Int, speed: Int, rows: Int) {
        opacityAlpha = DanmakuPrefs.opacity(opacityPct) * 255 / 100
        fontValue = font
        speedValue = speed
        maxRows = DanmakuPrefs.rows(rows)
        updateMetrics()
        reschedule()
        invalidate()
    }

    override fun setColorMode(mode: Int) {
        val normalized = mode.coerceIn(COLOR_MODE_DEFAULT, COLOR_MODE_LAST)
        if (colorMode == normalized) return
        colorMode = normalized
        reschedule()
        invalidate()
    }

    override fun setMergeRepeat(enabled: Boolean) {
        if (mergeRepeat == enabled) return
        mergeRepeat = enabled
        resetHot()
        reschedule()
        invalidate()
    }

    /**
     * 一次性下发合并规则偏好。任一值变化都会重排并重画；定格时长/阈值变化还会清掉
     * 正在定格的焦点，避免用旧参数继续显示。
     */
    override fun setMergeRules(showN: Boolean, focus: Boolean, windowSec: Int, threshold: Int, holdSteps: Int) {
        val nextWindowMs = DanmakuPrefs.windowMs(windowSec)
        val nextHoldMs = DanmakuPrefs.holdMs(holdSteps)
        val nextThreshold = DanmakuPrefs.focusThreshold(threshold)
        val changed = showN != this.showScrollN || focus != this.focusEnabled ||
            nextWindowMs != this.windowMs || nextHoldMs != this.holdMsPref ||
            nextThreshold != this.focusThreshold
        if (!changed) return
        val hotParamChanged = focus != this.focusEnabled || nextWindowMs != this.windowMs ||
            nextHoldMs != this.holdMsPref || nextThreshold != this.focusThreshold
        this.showScrollN = showN
        this.focusEnabled = focus
        this.windowMs = nextWindowMs
        this.holdMsPref = nextHoldMs
        this.holdStepsCur = DanmakuPrefs.holdSteps(holdSteps)
        this.focusThreshold = nextThreshold
        if (hotParamChanged) resetHot()
        reschedule()
        invalidate()
    }

    /**
     * 下发焦点外观。字号/字体色变化会令已烤位图失真（updateMetrics 里的缓存检测会清）；
     * 数量/配色变化清掉正在定格的槽位，让新参数立即生效；最后统一重排重画。
     */
    override fun setFocusAppearance(scaleIdx: Int, slotsIdx: Int, fontColorMode: Int, bgMode: Int, bgAlphaIdx: Int, posIdx: Int) {
        val nextScale = DanmakuPrefs.focusScaleIdx(scaleIdx)
        val nextSlots = DanmakuPrefs.focusSlotsIdx(slotsIdx)
        val nextPos = DanmakuPrefs.focusPosition(posIdx)
        val nextFontColor = DanmakuPrefs.focusFontColor(fontColorMode)
        val nextBg = DanmakuPrefs.focusBg(bgMode)
        val nextBgAlpha = DanmakuPrefs.focusBgAlphaIdx(bgAlphaIdx)
        val changed = nextScale != this.focusScale || nextSlots != this.focusSlots || nextPos != this.focusPosition ||
            nextFontColor != this.focusFontColor || nextBg != this.focusBg || nextBgAlpha != this.focusBgAlpha
        if (!changed) return
        val layoutChanged = nextSlots != this.focusSlots || nextPos != this.focusPosition || nextBg != this.focusBg
        this.focusScale = nextScale
        this.focusSlots = nextSlots
        this.focusPosition = nextPos
        this.focusFontColor = nextFontColor
        this.focusBg = nextBg
        this.focusBgAlpha = nextBgAlpha
        updateMetrics() // 字号/字体色变了 → 重算 hotSize + 清缓存 + 重建渐变
        if (layoutChanged) resetHot() // 数量/配色变了 → 正在定格的用新参数重来
        reschedule()
        invalidate()
    }

    override fun setBlockedFilter(filter: (String) -> Boolean) {
        blocked = filter
        reschedule()
        invalidate()
    }

    /**
     * 只装载数据源与时钟，不触碰 tick——tick 由 view 生命周期独立驱动，
     * 与 bind/unbind 解耦，不受旋转重组时序影响。
     */
    override fun bind(
        loader: DanmakuLoader,
        position: () -> Long,
        needMore: (Long) -> Unit,
        playing: Boolean,
        playingProvider: () -> Boolean,
    ) {
        this.loader = loader
        positionProvider = position
        this.playingProvider = playingProvider
        this.needMore = needMore
        lastPumpAt = 0L
        lastGeneration = -1L
        scheduleAnchorMs = position().coerceAtLeast(0L)
        running = playingProvider()
        visibility = VISIBLE
        contentRows = 0
        resetHot()
        clearCommentFocusPool() // 切集/重绑：清掉上一集评论，等待 session 注入本集
        updateMetrics()
        reschedule()
        needMore(position().coerceAtLeast(0L))
        invalidate()
        // 不碰 tick：驱动由页面级 activate 控制，与 bind/unbind 完全解耦。
    }

    /** 兼容保留：真正播放态每 tick 实时读 playingProvider；这里只做即时刷新，不控制节拍器。 */
    override fun setPlaybackActive(active: Boolean) {
        running = active
        invalidate()
    }

    /** 位置按绝对媒体时间计算，seek 后自然落到正确位置。 */
    override fun seekTo(positionMs: Long) {
        lastPumpAt = 0L
        // 焦点弹幕按媒体时间播：水位线移到落点，落点之前的历史焦点不补播，
        // 落点之后的新焦点照常播（seek 前进后退都对，不会连播一串历史热点）。
        hotPlayedThroughMs = positionMs
        hotSlots.clear()
        invalidate()
    }

    /**
     * 只清数据源，不停止 tick——tick 由页面级 activate 控制，旋转/切集都不碰。
     * 这样即便旋转/切集窗口里 unbind 与 bind 时序错位，驱动也不会被掐断。
     */
    override fun unbind() {
        running = false
        loader = null
        needMore = {}
        scheduled = emptyList()
        lastGeneration = -1L
        scheduleAnchorMs = 0L
        positionProvider = { 0L }
        contentRows = 0
        resetHot()
        synchronized(remoteBullets) { remoteBullets.clear() }
        clearCommentFocusPool()
        clearTextCache()
        // 不设 GONE：仅清空数据、running=false，tick 照常跑，重新 bind 后下一帧即恢复。
        invalidate()
    }

    override fun diagnostics(): String =
        "running=$running attached=$isAttachedToWindow " +
            "loader=${loader != null} buffered=${loader?.buffered ?: -1} " +
            "scheduled=${scheduled.size} ticks=$diagnosticTickCount vis=$visibility ticker=$tickerRunning"

    companion object {
        const val COLOR_MODE_DEFAULT = 0
        const val COLOR_MODE_COLORFUL = 1
        const val COLOR_MODE_FIRST = 2
        const val COLOR_MODE_LAST = COLOR_MODE_FIRST + 7
        val COLOR_NAMES = listOf("白色", "红色", "橙色", "黄色", "绿色", "青色", "蓝色", "紫色")
        private val COLOR_VALUES = intArrayOf(
            Color.WHITE,
            Color.rgb(255, 91, 98),
            Color.rgb(255, 157, 66),
            Color.rgb(255, 213, 74),
            Color.rgb(89, 217, 142),
            Color.rgb(77, 208, 225),
            Color.rgb(100, 169, 255),
            Color.rgb(199, 146, 234),
        )
        private val COLORFUL_COLORS = COLOR_VALUES.drop(1).toIntArray()
        /** ×N 递增：每个数字的停留时长。200ms 落在人眼识别数字变化的舒适区间，看得清又不拖沓。 */
        private const val REPEAT_STEP_MS = 200L
        /** 递增起点（行程百分比）。弹幕中心到屏幕正中是 50%，取 38% 即「快到中间」才开始跳，
         *  避免刚从右边缘出现的周边视觉区就跳——那时用户还没注意到，动效等于白做。 */
        private const val REPEAT_START_PCT = 38L
        /** 递增终点（行程百分比）。最晚此处跳到 ×N，留 10% 行程稳定展示最终值。 */
        private const val REPEAT_END_PCT = 90L

        // ---- 焦点弹幕（刷屏文案居中定格，阈值/时长由用户设定）----
        /** 定格时长中递增段占比：前 80% 从 ×1 走到 ×N，之后稳定展示。 */
        private const val HOT_GROW_RATIO = 0.8f
        /** 定格时长末尾淡出占比（用户选"秒数=总时长"，淡出随总时长缩放）。 */
        private const val HOT_FADE_RATIO = 0.2f
        /** 后缀预烤上限：N 超过此值改烤采样帧，避免 LRU 抖动。 */
        private const val HOT_SUFFIX_BAKE_CAP = 40
        private const val HOT_SUFFIX_SAMPLE_HEAD = 10
        private const val HOT_SUFFIX_SAMPLE_TAIL = 10
        private const val HOT_SUFFIX_SAMPLE_MID = 20
        /** 同批激活的错峰间隔：按槽位号递增，避免多条完全同步弹出显呆板。 */
        /** 跨端弹幕同一行最短复用间隔：区域内随机但不是纯赌运气，连发自动错行。 */
        private const val REMOTE_ROW_COOLDOWN_MS = 900L
        private const val HOT_STAGGER_MS = 90L
        /** 出场缩放动画时长与起始缩放比。 */
        private const val HOT_POP_MS = 260L
        /** 同屏数量硬上限（"全屏"档）。位图缓存/数组按此容量预留。 */
        private const val HOT_SLOTS_HARD_CAP = 32
        /** fitScale 四周安全边距占屏幕的比例，胶囊再大也不贴边、不溢出。 */
        private const val HOT_SAFE_MARGIN_RATIO = 0.03f
        /** 全屏随机锚点的取点范围（宽高比例），留出边距避免贴边。 */
        private const val HOT_RANDOM_X_MIN = 0.12f
        private const val HOT_RANDOM_X_MAX = 0.88f
        private const val HOT_RANDOM_Y_MIN = 0.14f
        private const val HOT_RANDOM_Y_MAX = 0.86f
        /**
         * 位置样式「四面环绕」档（默认）的前 4 条固定锚点（画面宽高比例）：
         * 正上、左中、右中、下中，中央主体区空出。
         * 数量 ≤4 时按顺序取；超出锚点数的焦点在 [HOT_RANDOM_*] 范围内随机取点。
         */
        private val HOT_SLOT_ANCHORS = arrayOf(
            0.5f to 0.20f,   // 槽0：正上偏上
            0.16f to 0.44f,  // 槽1：左中
            0.84f to 0.44f,  // 槽2：右中
            0.5f to 0.70f,   // 槽3：下方偏下（不压最底部字幕）
        )
        /** 位置样式「上方横排」档：4 条沿画面上方一字排开，下半部完全留给画面。 */
        private val HOT_ANCHORS_TOP = arrayOf(
            0.26f to 0.22f,
            0.42f to 0.22f,
            0.58f to 0.22f,
            0.74f to 0.22f,
        )
        /** 位置样式「左右两侧」档：左右各两条，中间横向通道留空。 */
        private val HOT_ANCHORS_SIDES = arrayOf(
            0.15f to 0.32f,
            0.15f to 0.68f,
            0.85f to 0.32f,
            0.85f to 0.68f,
        )
        /** 按位置样式档位取固定锚点数组；「随机铺满」档返回空数组，使每条都走随机分支。 */
        private fun anchorsForPosition(pos: Int): Array<Pair<Float, Float>> = when (DanmakuPrefs.focusPosition(pos)) {
            1 -> HOT_ANCHORS_TOP
            2 -> HOT_ANCHORS_SIDES
            3 -> emptyArray()
            else -> HOT_SLOT_ANCHORS
        }
        /**
         * 焦点胶囊配色，每套 4 色：渐变深/中/亮 + 描边亮色。共 32 组，对应 [DanmakuPrefs.FOCUS_BG_NAMES]。
         * 下标 0..31 与偏好值 1..32 一一对应（偏好 0=按槽位、33=随机，不直接索引本数组）。
         */
        private val HOT_PALETTES = arrayOf(
            intArrayOf(0xFF96181F.toInt(), 0xFFD64A30.toInt(), 0xFFE8A860.toInt(), 0xFFFFD782.toInt()),  // 1 红金
            intArrayOf(0xFF785014.toInt(), 0xFFBE8C28.toInt(), 0xFFF0C86E.toInt(), 0xFFFFE6A0.toInt()),  // 2 鎏金
            intArrayOf(0xFF821432.toInt(), 0xFFC8325A.toInt(), 0xFFF08296.toInt(), 0xFFFFBEC8.toInt()),  // 3 赤霞
            intArrayOf(0xFF78323C.toInt(), 0xFFBE646E.toInt(), 0xFFEBAAAA.toInt(), 0xFFFFD7D7.toInt()),  // 4 玫瑰金
            intArrayOf(0xFF783C0F.toInt(), 0xFFBE6E1E.toInt(), 0xFFF0B450.toInt(), 0xFFFFDC96.toInt()),  // 5 琥珀
            intArrayOf(0xFF8C3214.toInt(), 0xFFDC6423.toInt(), 0xFFFAAA50.toInt(), 0xFFFFD296.toInt()),  // 6 橙焰
            intArrayOf(0xFF143C8C.toInt(), 0xFF246EBE.toInt(), 0xFF60B4DC.toInt(), 0xFFAAE1FF.toInt()),  // 7 深海蓝
            intArrayOf(0xFF0F466E.toInt(), 0xFF2882B4.toInt(), 0xFF6EC8E6.toInt(), 0xFFBEEBFF.toInt()),  // 8 冰蓝
            intArrayOf(0xFF1E2878.toInt(), 0xFF3C50BE.toInt(), 0xFF7896E6.toInt(), 0xFFBED2FF.toInt()),  // 9 靛青
            intArrayOf(0xFF0A5A64.toInt(), 0xFF1E96A0.toInt(), 0xFF64D2D2.toInt(), 0xFFB4F5F0.toInt()),  // 10 湖蓝
            intArrayOf(0xFF0C6854.toInt(), 0xFF189E74.toInt(), 0xFF68D6A8.toInt(), 0xFFB2FFD8.toInt()),  // 11 青绿
            intArrayOf(0xFF0A5A3C.toInt(), 0xFF1E965A.toInt(), 0xFF6ED796.toInt(), 0xFFBEFFD2.toInt()),  // 12 翡翠
            intArrayOf(0xFF465519.toInt(), 0xFF78912D.toInt(), 0xFFB4CD64.toInt(), 0xFFE1F5A0.toInt()),  // 13 橄榄
            intArrayOf(0xFF601C82.toInt(), 0xFF963CB4.toInt(), 0xFFCE84E0.toInt(), 0xFFF0BEFF.toInt()),  // 14 紫罗兰
            intArrayOf(0xFF781464.toInt(), 0xFFBE3296.toInt(), 0xFFEB82C8.toInt(), 0xFFFFBEEB.toInt()),  // 15 品红
            intArrayOf(0xFF463278.toInt(), 0xFF785FB4.toInt(), 0xFFB4A0E6.toInt(), 0xFFDCD2FF.toInt()),  // 16 薰衣草
            intArrayOf(0xFF191C24.toInt(), 0xFF2D3240.toInt(), 0xFF4B5264.toInt(), 0xFF8C96AF.toInt()),  // 17 深墨
            intArrayOf(0xFF323740.toInt(), 0xFF5A6270.toInt(), 0xFF969EAC.toInt(), 0xFFD2DAE6.toInt()),  // 18 银灰
            intArrayOf(0xFF786446.toInt(), 0xFFAF9B73.toInt(), 0xFFDCCDAA.toInt(), 0xFFFFF5DC.toInt()),  // 19 香槟
            intArrayOf(0xFF3C2350.toInt(), 0xFF6E3C82.toInt(), 0xFFB478BE.toInt(), 0xFFE6BEF0.toInt()),  // 20 暮色
            intArrayOf(0xFFA03010.toInt(), 0xFFE05A20.toInt(), 0xFFFFAB5E.toInt(), 0xFFFFCF9A.toInt()),  // 21 朱砂
            intArrayOf(0xFF8C1E3C.toInt(), 0xFFD64568.toInt(), 0xFFF592A8.toInt(), 0xFFFFC4D2.toInt()),  // 22 绯红
            intArrayOf(0xFF0A3A5E.toInt(), 0xFF14567E.toInt(), 0xFF3C9AB8.toInt(), 0xFF9AD6EC.toInt()),  // 23 深青
            intArrayOf(0xFF123A3A.toInt(), 0xFF1E6E6E.toInt(), 0xFF4AC0B0.toInt(), 0xFFA0F0E0.toInt()),  // 24 孔雀
            intArrayOf(0xFF5A2A70.toInt(), 0xFF9C48A8.toInt(), 0xFFDC8EE0.toInt(), 0xFFF0C2FF.toInt()),  // 25 风信子
            intArrayOf(0xFF8C3A5E.toInt(), 0xFFD06A8E.toInt(), 0xFFF5A8BC.toInt(), 0xFFFFCEDE.toInt()),  // 26 豆蔻
            intArrayOf(0xFF4A2E8C.toInt(), 0xFF7654D0.toInt(), 0xFFA88CF0.toInt(), 0xFFD4C4FF.toInt()),  // 27 电光紫
            intArrayOf(0xFF1A1A1A.toInt(), 0xFF333333.toInt(), 0xFF555555.toInt(), 0xFFD4AF6E.toInt()),  // 28 玄金
            intArrayOf(0xFF2A2F38.toInt(), 0xFF4A5568.toInt(), 0xFF7A889C.toInt(), 0xFFC0CCD8.toInt()),  // 29 石墨
            intArrayOf(0xFF6B5A3A.toInt(), 0xFFA68A5A.toInt(), 0xFFD8BF8A.toInt(), 0xFFF5E6C0.toInt()),  // 30 古铜
            intArrayOf(0xFF3A4A4A.toInt(), 0xFF5A7A72.toInt(), 0xFF9AC0A8.toInt(), 0xFFD0F0DD.toInt()),  // 31 竹青
            intArrayOf(0xFF5A3A2A.toInt(), 0xFF8A5A3E.toInt(), 0xFFC08A5E.toInt(), 0xFFE8C4A0.toInt()),  // 32 檀木
        )
        private const val HOT_PALETTE_COUNT = 32
        /** 焦点文字位图缓存上限。 */
        private const val HOT_CACHE_MAX = 48
        /** 焦点字体色的固定色值（鎏金/暖白/纯白）。 */
        private val HOT_FONT_GOLD = 0xFFF5D08C.toInt()
        private val HOT_FONT_WARM_WHITE = 0xFFFFF5E6.toInt()
        private val HOT_FONT_PURE_WHITE = 0xFFFFFFFF.toInt()
        /**
         * 「随机」字体色候选板：亮度足够高、在深色胶囊上都清晰。
         * 按文案哈希稳定取一个；纯白/鎏金/暖白也放进候选，保证二次调用幂等。
         */
        private val HOT_FONT_RANDOM_COLORS = intArrayOf(
            0xFFFFFFFF.toInt(), // 纯白
            0xFFF5D08C.toInt(), // 鎏金
            0xFFFFF5E6.toInt(), // 暖白
            0xFFB8E4FF.toInt(), // 冰蓝
            0xFFB6F2D2.toInt(), // 薄荷绿
            0xFFFFC7D6.toInt(), // 樱粉
            0xFFFFE3A3.toInt(), // 浅金
            0xFFD6C4FF.toInt(), // 淡紫
        )

        /** 后缀位图缓存上限。种类极少（×2..×N × 颜色），给 64 足够且不挤占内存。 */
        private const val SUFFIX_CACHE_MAX = 64
        /** 后缀宽度预留的测量文本/缓存 key。key 带 NUL 前缀，绝不与真实弹幕文本撞。 */
        private const val SUFFIX_MEASURE_KEY = "\u0000suffix"
        private const val SUFFIX_MEASURE_TEXT = " ×99"
        /** 同轨道两条弹幕的最小入场间隔。 */
        private const val MIN_GAP_MS = 400L
        /** 轨道挤满时最多顺延多久，太久就丢弃，避免弹幕远离剧情。 */
        private const val MAX_DELAY_MS = 3_000L
        private const val MAX_TEXT_CHARS = 80
        /** tick 周期。 */
        private const val TICK_MS = 500L
        /** 预热窗口：预烤未来这段时间内将入场的弹幕位图。 */
        private const val PREWARM_AHEAD_MS = 1_000L
        /** Bound track scheduling to a rolling two-minute window plus currently visible tails. */
        private const val SCHEDULE_AHEAD_MS = 120_000L
        /**
         * 文字位图缓存条数。热门剧滚动窗口内的文本种类远超同屏可见数，缓存太小会在
         * onDraw 主线程频繁重烤、撞帧。放宽到 256 覆盖一个窗口的常见文本量；
         * 配合"只淘汰不 recycle"避免 recycled bitmap 与 display list 冲突。
         */
        private const val TEXT_CACHE_MAX = 256
    }
}
