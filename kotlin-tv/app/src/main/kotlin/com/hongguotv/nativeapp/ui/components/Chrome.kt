// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.hongguotv.nativeapp.ui.data.ApiStatusState
import com.hongguotv.nativeapp.ui.nav.Tab
import com.hongguotv.nativeapp.ui.theme.Gold
import com.hongguotv.nativeapp.ui.theme.Ink
import com.hongguotv.nativeapp.ui.theme.Paper
import com.hongguotv.nativeapp.ui.theme.Rouge
import com.hongguotv.nativeapp.ui.theme.d
import com.hongguotv.nativeapp.ui.theme.ui
import kotlinx.coroutines.launch

/** 品牌标记：四叶接口状态灯。四片叶同时承载四项接口状态，不再使用文字 logo。 */
@Composable
fun BrandMark(
    modifier: Modifier = Modifier,
    status: ApiStatusState = ApiStatusState(),
    onClick: () -> Unit = {},
) {
    ApiStatusBrandMark(
        state = status,
        onClick = onClick,
        modifier = modifier,
    )
}

/**
 * 顶栏。焦点所在项：磨砂玻璃胶囊 + 白字；
 * 当前页：底部一条极短的胭脂红指示条，两者可以同时存在，遥控器操作时不会迷失。
 */
@Composable
fun TopBar(
    current: Tab,
    onSelect: (Tab) -> Unit,
    onSearch: () -> Unit,
    onCast: () -> Unit = {},
    /** 顶栏「互联」胶囊：进入电视端互联页（投播 / 手机互动 两页可切换）。 */
    /** 顶栏可见项（内置页 + 直达），按用户自定义次序排列；空时回退到内置项。 */
    navEntries: List<com.hongguotv.nativeapp.ui.nav.NavEntry> = emptyList(),
    onSelectEntry: (com.hongguotv.nativeapp.ui.nav.NavEntry.Shortcut) -> Unit = {},
    shortcutFocus: Map<String, FocusRequester> = emptyMap(),
    modifier: Modifier = Modifier,
    elevated: Boolean = false,
    clock: String = "",
    accountName: String? = null,
    /** 已登录账号的真实头像 URL；为空时 AccountChip 退回昵称首字。 */
    accountAvatar: String = "",
    onAccount: () -> Unit = {},
    apiStatus: ApiStatusState = ApiStatusState(),
    onApiStatus: () -> Unit = {},
    /** 当前页面的第一个可聚焦元素：选中项按「下」时直接落到这里，不依赖几何搜索。 */
    contentEntry: FocusRequester? = null,
    /** 每个导航项自己的 requester：切页/返回时把光标钉在下划线所在项上。 */
    tabFocus: Map<Tab, FocusRequester> = emptyMap(),
    /** 当前页面的内容入口暂不可聚焦时，请求上层记住进入意图并在 attach 后重试。 */
    onEnterContent: (Tab) -> Unit = {},
    /** 焦点是否落在顶栏（含 logo/导航/工具位）：首页返回键据此决定「先回导航栏」还是「退出」。 */
    onNavFocusChanged: (Boolean) -> Unit = {},
) {
    // logo 默认不参与焦点搜索：canFocus=false 时几何搜索命中不了它，
    // 只有用户在最左侧的「首页」上再按一次左键，才临时打开入口并请求焦点。
    // 这样做既满足「不自动跳 logo」，又保留了主动可达。
    var logoReachable by remember { mutableStateOf(false) }
    val logoFocus = remember { FocusRequester() }
    var logoWasFocused by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // 顶栏「上」键防抖：遥控器长按会以高频重复发 KeyDown，每次都 launch 一个
    // repeat(8)+withFrameNanos 协程会瞬间堆积成百上千个并发请求，与焦点搜索竞态。
    // 用时间戳节流，250ms 内的重复按键只处理第一次。
    var lastUpAt by remember { mutableStateOf(0L) }
    fun reachLogo() {
        if (logoReachable) return
        logoReachable = true
        scope.launch {
            // canFocus 变更要经过组合 + 布局才生效；失败时恢复状态，允许用户再次尝试。
            repeat(8) {
                withFrameNanos { }
                if (logoFocus.tryRequestFocus()) return@launch
            }
            logoReachable = false
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            // 上报焦点是否在顶栏：首页内容区按返回先把光标钉回导航栏，再按一次才退出。
            // hasFocus 在顶栏任意子项（logo/导航/搜索/账号）聚焦时为 true。
            .onFocusChanged { onNavFocusChanged(it.hasFocus) }
            // 顶栏处在屏幕最上方：焦点落到任意导航项/工具位（含登录后的账号 chip）后，
            // 若再按「上」，系统几何搜索找不到更上方的落点，焦点会整块丢失（屏幕无高亮）。
            // 这里在顶栏容器层统一兜住「上」键，钉回当前选中项，保证焦点始终留在导航栏。
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                    // 节流：长按/快速连按的高频 KeyDown 只放行第一次，杜绝协程堆积。
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastUpAt < 250L) return@onPreviewKeyEvent true
                    lastUpAt = now
                    val target = tabFocus[current]
                    if (target != null) {
                        // 同步请求一次；顶栏导航项常驻已 attach，绝大多数当场命中，
                        // 不再为每次按键 launch 一个 repeat+withFrameNanos 协程。
                        target.tryRequestFocus()
                        true
                    } else false
                } else false
            }
            .background(
                if (elevated) Brush.verticalGradient(listOf(Ink.Deep.copy(alpha = 0.96f), Ink.Deep.copy(alpha = 0.78f), Color.Transparent))
                else Brush.verticalGradient(listOf(Ink.Deep.copy(alpha = 0.72f), Color.Transparent)),
            )
            .padding(horizontal = ui.gutter, vertical = d(18)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // logo 外层单独兜一个「按下回导航栏」：万一焦点落在 logo 上，
        // 下方是整幅主视觉图，默认几何搜索很可能找不到落点，看起来就是「卡住不动」。
        Box(
            Modifier.onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                    val target = tabFocus[current]
                    if (target != null) {
                        scope.launch {
                            repeat(8) {
                                if (target.tryRequestFocus()) return@launch
                                withFrameNanos { }
                            }
                        }
                        true
                    } else {
                        false
                    }
                } else {
                    false
                }
            },
        ) {
            BrandMark(
                modifier = Modifier
                    .focusRequester(logoFocus)
                    .focusProperties { canFocus = logoReachable }
                    .onFocusChanged { state ->
                        if (state.isFocused) {
                            logoWasFocused = true
                        } else if (logoWasFocused) {
                            // 只有确实获得过焦点后再离开，才关闭临时入口；忽略初始 false 回调。
                            logoWasFocused = false
                            logoReachable = false
                        }
                    },
                status = apiStatus,
                onClick = onApiStatus,
            )
        }
        Spacer(Modifier.width(d(30)))
        Row(horizontalArrangement = Arrangement.spacedBy(d(6)), verticalAlignment = Alignment.CenterVertically) {
            val entries = navEntries.ifEmpty {
                Tab.entries.filter { it.inTopBar }.map { com.hongguotv.nativeapp.ui.nav.NavEntry.Builtin(it) }
            }
            entries.forEachIndexed { index, entry ->
                when (entry) {
                    is com.hongguotv.nativeapp.ui.nav.NavEntry.Builtin -> NavItem(
                        label = entry.tab.label,
                        selected = entry.tab == current,
                        onClick = { onSelect(entry.tab) },
                        // 无论焦点停在哪个导航项，「下」都进入当前已选页面，
                        // 不把焦点所在项误当成页面切换指令。
                        downEntry = contentEntry,
                        requester = tabFocus[entry.tab],
                        onLeftEdge = if (index == 0) ({ reachLogo() }) else null,
                        onEnter = { onEnterContent(current) },
                    )
                    is com.hongguotv.nativeapp.ui.nav.NavEntry.Shortcut -> NavItem(
                        label = entry.label,
                        selected = false,
                        onClick = { onSelectEntry(entry) },
                        downEntry = contentEntry,
                        requester = shortcutFocus[entry.id],
                        onLeftEdge = if (index == 0) ({ reachLogo() }) else null,
                        onEnter = { onEnterContent(current) },
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        // 右侧工具位（时钟/投播/搜索/账号）按「下」统一交给当前页内容区。
        // 不接管的话几何搜索会落到内容区某个不确定的位置，甚至跨到别页的落点上。
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                    val moved = contentEntry?.tryRequestFocus() == true
                    if (!moved) onEnterContent(current)
                    true
                } else {
                    false
                }
            },
        ) {
            if (clock.isNotBlank()) {
                Text(
                    clock,
                    style = MaterialTheme.typography.labelMedium.let { base ->
                        base.copy(fontSize = base.fontSize * 1.25f, lineHeight = base.lineHeight * 1.25f)
                    },
                    color = Paper.Tertiary,
                )
                Spacer(Modifier.width(d(16)))
            }
            CastEntryButton("互联", Icons.Rounded.Cast, onCast)
            Spacer(Modifier.width(d(10)))
            RoundIconButton(Icons.Rounded.Search, onSearch, size = d(44), iconSize = d(21), contentDescription = "搜索")
            Spacer(Modifier.width(d(14)))
            AccountChip(
                accountName,
                onAccount,
                avatar = accountAvatar,
                focusRequester = tabFocus[Tab.ACCOUNT],
            )
        }
    }
}

@Composable
private fun NavItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    downEntry: FocusRequester? = null,
    requester: FocusRequester? = null,
    onLeftEdge: (() -> Unit)? = null,
    onEnter: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, tween(150), label = "nav")
    val bg by animateColorAsState(if (focused) Color(0x1FFFFFFF) else Color.Transparent, tween(150), label = "nav-bg")
    val color by animateColorAsState(
        if (focused || selected) Paper.Pure else Paper.Secondary,
        tween(150),
        label = "nav-color",
    )
    // 主导航栏（首页/剧场/排行榜…）字号比常规 titleSmall 再放大一档，
    // 遥控器远距离更易读。用「相对系数」而非写死 sp，保证继续跟随「界面缩放」；
    // 行高同步放大，保持原有的 1.32 行高系数，字形在 d(50) 盒里仍垂直居中。
    val navTextStyle = MaterialTheme.typography.titleSmall.let { base ->
        base.copy(
            fontSize = base.fontSize * 1.28f,
            lineHeight = base.lineHeight * 1.28f,
        )
    }
    Box(
        Modifier
            // 焦点属性与按键拦截都放在 clickable 之前（官方推荐顺序）。
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    // 「下」始终进入当前已选页面，而不是焦点所在的导航项对应页面。
                    // 因此即使焦点误落到其他导航项，也不会悄悄切换顶部导航。
                    Key.DirectionDown -> {
                        val moved = downEntry?.tryRequestFocus() == true
                        if (!moved) {
                            // requester 暂时未 attach / 请求失败时交给上层重试，
                            // 不放行给 Compose 几何搜索，避免焦点跳到别页。
                            onEnter?.invoke()
                        }
                        true
                    }
                    // 最左侧再按一次左键才进 logo（见 TopBar 里的 logoReachable）。
                    Key.DirectionLeft -> if (onLeftEdge != null) { onLeftEdge(); true } else false
                    else -> false
                }
            }
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(d(999)))
            .background(bg)
            .border(d(1f), if (focused) Color(0x33FFFFFF) else Color.Transparent, RoundedCornerShape(d(999)))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
    ) {
        // 文字在固定高度里绝对居中；指示条不占布局高度、只贴在底部。
        // 原实现把线当成 Column 的一员，导致「没选中时文字偏上、下方空一截」。
        Box(
            modifier = Modifier
                .height(d(50))
                .padding(horizontal = d(16)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                style = navTextStyle,
                color = color,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            )
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = d(-9))
                    .width(d(16))
                    .height(d(2))
                    .clip(RoundedCornerShape(99.dp))
                    .background(if (selected) Rouge.Bright else Color.Transparent),
            )
        }
    }
}

@Composable
private fun CastEntryButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, tween(150), label = "cast-entry")
    val line by animateColorAsState(if (focused) Gold.Core else Ink.LineSoft, tween(150), label = "cast-line")
    Row(
        Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(d(999)))
            .background(if (focused) Color(0x1FE7BE7C) else Color(0x0DFFFFFF))
            .border(d(1.2f), line, RoundedCornerShape(d(999)))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(start = d(13), end = d(15), top = d(8), bottom = d(8)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 沿用原「投播」小胶囊样式：金色只给图标，不放大、不做实心底，遥控器聚焦才点亮描边。
        Icon(icon, null, tint = Gold.Core, modifier = Modifier.size(d(17)))
        Spacer(Modifier.width(d(7)))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall.let { base ->
                base.copy(fontSize = base.fontSize * 1.35f, lineHeight = base.lineHeight * 1.35f)
            },
            color = if (focused) Paper.Pure else Paper.Secondary,
            fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun AccountChip(
    name: String?,
    onClick: () -> Unit,
    avatar: String = "",
    focusRequester: FocusRequester? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val context = LocalContext.current
    Row(
        Modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clip(RoundedCornerShape(d(999)))
            .background(if (focused) Color(0x1FFFFFFF) else Color(0x0DFFFFFF))
            .border(d(1f), if (focused) Rouge.Bright else Ink.LineSoft, RoundedCornerShape(d(999)))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(start = d(6), end = d(13), top = d(7), bottom = d(7)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(d(24))
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Color(0xFF3A4152), Color(0xFF1D2230)))),
            contentAlignment = Alignment.Center,
        ) {
            // 首字兜底始终垫在底层：真实头像未登录/未加载/加载失败时自然露出。
            Text(
                name?.take(1) ?: "客",
                style = MaterialTheme.typography.labelSmall.let { base ->
                    base.copy(fontSize = base.fontSize * 1.15f, lineHeight = base.lineHeight * 1.15f)
                },
                color = Paper.Secondary,
            )
            if (avatar.isNotBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(context).data(avatar).crossfade(true).build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(Modifier.width(d(8)))
        Text(
            name ?: "登录",
            style = MaterialTheme.typography.labelSmall.let { base ->
                base.copy(fontSize = base.fontSize * 1.35f, lineHeight = base.lineHeight * 1.35f)
            },
            color = Paper.Secondary,
        )
    }
}

/** 二级页面顶部：返回 + 标题 + 右侧动作。 */
@Composable
fun ScreenTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: (@Composable () -> Unit)? = null,
    showBack: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = ui.gutter, vertical = d(16)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showBack) {
            RoundIconButton(Icons.Rounded.ArrowBackIosNew, onBack, size = d(42), iconSize = d(17), contentDescription = "返回")
            Spacer(Modifier.width(d(18)))
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = Paper.Pure, fontWeight = FontWeight.SemiBold)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.width(d(12)))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Paper.Tertiary, modifier = Modifier.padding(bottom = d(3)))
            }
        }
        Spacer(Modifier.weight(1f))
        actions?.invoke()
    }
}
