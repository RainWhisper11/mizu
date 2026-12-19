@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.saltui.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

data class NavEntry(
    val label: String,
    val glyph: Glyph
)

private val PanelWidth = 220.dp

/** 侧栏宽度，供外层浮层做同步平移 */
val SidebarPanelWidth = PanelWidth

private const val SnapThreshold = 0.10f

/** 供外层（例如系统返回键）请求收起侧栏 */
class DrawerController {
    private var closeAction: (() -> Unit)? = null

    fun attach(close: () -> Unit) {
        closeAction = close
    }

    fun close() {
        closeAction?.invoke()
    }
}

@Composable
fun SidebarScaffold(
    title: String,
    entries: List<NavEntry>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onSearch: () -> Unit = {},
    // 仅在歌曲列表页显示搜索键（媒体库 / 歌单详情）
    showSearch: Boolean = true,
    // 顶栏右上角的刷新键（歌单列表的网易云页用）
    onRefresh: (() -> Unit)? = null,
    // 顶栏右上角的导出键（匹配失败页保存歌单用）
    onExport: (() -> Unit)? = null,
    // 顶栏右上角的三点菜单（评论区 / 互联页用）
    onMore: (() -> Unit)? = null,
    // 右上角菜单按钮的图标：默认三点，互联页用设备图标
    moreGlyph: Glyph = Glyph.MoreVert,
    // 子页面：顶栏左侧显示返回键而不是菜单键
    onBack: (() -> Unit)? = null,
    miniPlayer: @Composable () -> Unit,
    // 侧栏拉开进度（0..1），供页面外层的浮层跟随平移
    onDrawerProgress: (Float) -> Unit = {},
    // 外层可用它主动收起侧栏（系统返回键）
    drawerController: DrawerController? = null,
    // 遮罩透明度系数：浮层自己压了一层遮罩时传 0，避免两层遮罩叠成双倍暗度
    scrimScale: Float = 1f,
    // 侧栏构建号上方的一行自定义文字
    signature: String = "",
    // 手机模式下是否允许左右拖动拉出侧栏：内置网页等需要横向手势的页面要关掉
    drawerGesturesEnabled: Boolean = true,
    content: @Composable () -> Unit
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(SaltTheme.colors.background)
    ) {
        if (maxWidth >= 600.dp) {
            Row(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.width(PanelWidth).fillMaxHeight()) {
                    SidebarPanel(
                        entries = entries,
                        selectedIndex = selectedIndex,
                        onSelect = onSelect,
                        signature = signature,
                        modifier = Modifier.fillMaxHeight()
                    )
                }
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    TopBar(
                        title = title,
                        onMenu = null,
                        onBack = onBack,
                        onSearch = onSearch,
                        showSearch = showSearch,
                        onRefresh = onRefresh,
                        onExport = onExport,
                        onMore = onMore,
                        moreGlyph = moreGlyph
                    )
                    Box(modifier = Modifier.weight(1f).clipToBounds()) { content() }
                    miniPlayer()
                }
            }
        } else {
            val scope = rememberCoroutineScope()
            val progress = remember { Animatable(0f) }
            // 在组合中读取进度，保证拖动/动画的每一帧都会重组，外层浮层才能逐帧跟随
            val drawerProgressValue = progress.value
            SideEffect { onDrawerProgress(drawerProgressValue) }
            val panelPx = with(LocalDensity.current) { PanelWidth.toPx() }
            val shadowWidthPx = with(LocalDensity.current) { 16.dp.toPx() }
            val dragState = rememberDraggableState { delta ->
                scope.launch {
                    progress.snapTo((progress.value + delta / panelPx).coerceIn(0f, 1f))
                }
            }
            val dragStartedOpen = remember { mutableStateOf(false) }
            val settle: () -> Unit = {
                val target = if (dragStartedOpen.value) {
                    if (progress.value < 1f - SnapThreshold) 0f else 1f
                } else {
                    if (progress.value > SnapThreshold) 1f else 0f
                }
                scope.launch {
                    progress.animateTo(
                        targetValue = target,
                        animationSpec = spring(
                            dampingRatio = 0.9f,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
                Unit
            }
            val open: () -> Unit = {
                scope.launch { progress.animateTo(1f, tween(260)) }
                Unit
            }
            val close: () -> Unit = {
                scope.launch { progress.animateTo(0f, tween(220)) }
                Unit
            }
            SideEffect { drawerController?.attach(close) }

            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(PanelWidth)
                    .fillMaxHeight()
                    .draggable(
                        state = dragState,
                        orientation = Orientation.Horizontal,
                        onDragStarted = { dragStartedOpen.value = progress.value > 0.5f },
                        onDragStopped = { settle() }
                    )
            ) {
                SidebarPanel(
                    entries = entries,
                    selectedIndex = selectedIndex,
                    onSelect = {
                        onSelect(it)
                        close()
                    },
                    signature = signature,
                    modifier = Modifier.fillMaxHeight()
                )
            }

            // 侧栏与内容之间的阴影：自绘一条全高渐变带。
            // 用 graphicsLayer 的 shadowElevation 会跟着圆角轮廓走，四角处漏掉阴影，
            // 这里改成贴着面板左缘铺满整屏高度，形状不再受圆角影响。
            if (progress.value > 0.001f) {
                val lightMode = SaltTheme.colors.background.luminance() > 0.5f
                val shadowAlpha = if (lightMode) 0.06f else 0.3f
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset {
                            IntOffset(
                                (panelPx * progress.value).roundToInt() - shadowWidthPx.roundToInt(),
                                0
                            )
                        }
                        .width(16.dp)
                        .fillMaxHeight()
                        .background(
                            // 紧贴内容面板一侧最暗，向侧栏方向渐隐（之前方向画反了，会在内容旁留出空白带）
                            Brush.horizontalGradient(
                                0f to Color.Transparent,
                                1f to Color.Black.copy(alpha = shadowAlpha)
                            )
                        )
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .offset { IntOffset((panelPx * progress.value).roundToInt(), 0) }
                    .graphicsLayer {
                        val p = progress.value
                        shape = RoundedCornerShape(28.dp * p)
                        clip = true
                    }
                    .background(SaltTheme.colors.background)
                    .then(
                        if (drawerGesturesEnabled) {
                            Modifier.draggable(
                                state = dragState,
                                orientation = Orientation.Horizontal,
                                onDragStarted = { dragStartedOpen.value = progress.value > 0.5f },
                                onDragStopped = { settle() }
                            )
                        } else {
                            Modifier
                        }
                    )
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    TopBar(
                        title = title,
                        onMenu = open,
                        onBack = onBack,
                        onSearch = onSearch,
                        showSearch = showSearch,
                        onRefresh = onRefresh,
                        onExport = onExport,
                        onMore = onMore,
                        moreGlyph = moreGlyph
                    )
                    Box(modifier = Modifier.weight(1f).clipToBounds()) { content() }
                    miniPlayer()
                }

                if (progress.value > 0.001f) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(Color.Black.copy(alpha = 0.35f * progress.value * scrimScale))
                            .draggable(
                                state = dragState,
                                orientation = Orientation.Horizontal,
                                onDragStarted = { dragStartedOpen.value = progress.value > 0.5f },
                                onDragStopped = { settle() }
                            )
                            .pointerInput(Unit) {
                                detectTapGestures { close() }
                            }
                    )
                }
            }
        }
    }
}

@Composable
private fun TopBar(
    title: String,
    onMenu: (() -> Unit)?,
    onBack: (() -> Unit)?,
    onSearch: () -> Unit,
    showSearch: Boolean,
    onRefresh: (() -> Unit)? = null,
    onExport: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    moreGlyph: Glyph = Glyph.MoreVert
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(56.dp)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        when {
            onBack != null -> GlyphButton(glyph = Glyph.Back, onClick = onBack)
            onMenu != null -> GlyphButton(glyph = Glyph.Menu, onClick = onMenu)
        }
        Text(
            text = title,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 6.dp),
            fontSize = 19.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (showSearch) {
            GlyphButton(glyph = Glyph.Search, onClick = onSearch, indication = null)
        }
        if (onRefresh != null) {
            GlyphButton(glyph = Glyph.Refresh, onClick = onRefresh, indication = null)
        }
        if (onExport != null) {
            GlyphButton(glyph = Glyph.Download, onClick = onExport, indication = null)
        }
        if (onMore != null) {
            GlyphButton(glyph = moreGlyph, onClick = onMore, indication = null)
        }
    }
}

@Composable
fun GlyphButton(
    glyph: Glyph,
    onClick: () -> Unit,
    // 传入 null 时按下不绘制任何圆形底色
    indication: Indication? = LocalIndication.current
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = indication,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        GlyphIcon(glyph = glyph, color = SaltTheme.colors.text)
    }
}

@Composable
private fun SidebarPanel(
    entries: List<NavEntry>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    signature: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(SaltTheme.colors.subBackground)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 22.dp, end = 22.dp, top = 26.dp, bottom = 20.dp)
        ) {
            Text(text = "Mizu", fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "本地媒体库",
                color = SaltTheme.colors.subText,
                style = SaltTheme.textStyles.sub
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            entries.forEachIndexed { index, entry ->
                SidebarRow(
                    entry = entry,
                    selected = index == selectedIndex,
                    onClick = { onSelect(index) }
                )
            }
        }
        Spacer(modifier = Modifier.weight(1f))
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 18.dp)
        ) {
            if (signature.isNotBlank()) {
                Text(
                    text = signature,
                    color = SaltTheme.colors.subText,
                    style = SaltTheme.textStyles.sub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            Text(
                text = "phase 2 · build 0.4",
                color = SaltTheme.colors.subText,
                style = SaltTheme.textStyles.sub
            )
        }
    }
}

@Composable
private fun SidebarRow(
    entry: NavEntry,
    selected: Boolean,
    onClick: () -> Unit
) {
    val accent = SaltTheme.colors.highlight
    val contentColor = if (selected) accent else SaltTheme.colors.text
    // 按压动画与居中弹窗选项一致：按下淡入整块底色，松手淡出；点击立即生效，不延迟
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressAlpha by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(110),
        label = "sidebarPress"
    )
    val light = SaltTheme.colors.background.luminance() > 0.5f
    // 暗色模式侧栏底色很深，按压色需要比列表波纹更浅才看得清；浅色模式保持原样
    val fill = if (light) RippleColorLight else Color(0xFF3A3A3C)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) accent.copy(alpha = 0.14f) else Color.Transparent)
            .background(fill.copy(alpha = pressAlpha))
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlyphIcon(glyph = entry.glyph, color = contentColor)
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = entry.label,
            color = contentColor,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
