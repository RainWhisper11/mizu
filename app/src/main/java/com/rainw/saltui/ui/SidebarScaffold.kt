@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.saltui.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

data class NavEntry(
    val label: String,
    val glyph: Glyph,
    // 侧栏按键对应的页面 id（SaltPage 枚举名或“更多”键 id）
    val id: String = ""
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

/** 侧栏设备行临时动画状态：手动切歌时按互联模式显示，5 秒后恢复 */
enum class SidebarDeviceFx { None, FlowToPeer, FlowLocal, Together }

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
    // 绑定的“我的设备”名称：非空时在侧栏底部显示入口，点击立即尝试连接
    myDeviceName: String? = null,
    myDeviceConnected: Boolean = false,
    myDeviceConnecting: Boolean = false,
    deviceFx: SidebarDeviceFx = SidebarDeviceFx.None,
    onConnectMyDevice: () -> Unit = {},
    // 竖屏播放列表顶栏：搜索键左侧的互联提示；点击跳转互联页
    connectHint: String? = null,
    // 顶栏提示放不下完整设备名时的简略文案（设备名替换为“其他设备”，不留空格）
    connectHintCompact: String? = null,
    // 手动切歌计数：变化时重新显示顶栏互联提示 5 秒（与侧栏设备行动画同一触发时机）
    connectHintTick: Int = 0,
    onConnectHintClick: () -> Unit = {},
    // 被收起到“更多”菜单里的按键：moreEntry 为空时不显示“更多”键
    moreEntry: NavEntry? = null,
    moreEntries: List<NavEntry> = emptyList(),
    onSelectMore: (Int) -> Unit = {},
    // 设置键被隐藏后：点击“Mizu”标题或底部版本信息可进入设置
    onOpenSettings: (() -> Unit)? = null,
    // 手机模式下是否允许左右拖动拉出侧栏：内置网页等需要横向手势的页面要关掉
    drawerGesturesEnabled: Boolean = true,
    // 临时挂起侧栏拖动（如播放页展开期间）：不改动 draggable 修饰符结构，
    // 只在手势回调里实时忽略，避免手势进行中修饰符变化把手势打断
    drawerGestureSuspended: Boolean = false,
    content: @Composable () -> Unit
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(SaltTheme.colors.background)
    ) {
        if (maxWidth >= 600.dp) {
            // 底栏单独放在最外层，宽度贯穿整个屏幕（包括侧栏下方），
            // 与播放页收起动画里全屏宽度的底栏副本保持一致
            Column(modifier = Modifier.fillMaxSize()) {
                Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    Box(modifier = Modifier.width(PanelWidth).fillMaxHeight()) {
                        SidebarPanel(
                            entries = entries,
                            selectedIndex = selectedIndex,
                            onSelect = onSelect,
                            signature = signature,
                            myDeviceName = myDeviceName,
                            myDeviceConnected = myDeviceConnected,
                            myDeviceConnecting = myDeviceConnecting,
                            deviceFx = deviceFx,
                            onConnectMyDevice = onConnectMyDevice,
                            moreEntry = moreEntry,
                            moreEntries = moreEntries,
                            onSelectMore = onSelectMore,
                            onOpenSettings = onOpenSettings,
                            applyNavigationBarPadding = false,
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
                    }
                }
                miniPlayer()
            }
        } else {
            val scope = rememberCoroutineScope()
            val progress = remember { Animatable(0f) }
            // 播放页展开等场景实时挂起侧栏拖动：只读状态，不改修饰符结构
            val suspended by rememberUpdatedState(drawerGestureSuspended)
            // 在组合中读取进度，保证拖动/动画的每一帧都会重组，外层浮层才能逐帧跟随
            val drawerProgressValue = progress.value
            SideEffect { onDrawerProgress(drawerProgressValue) }
            val panelPx = with(LocalDensity.current) { PanelWidth.toPx() }
            val shadowWidthPx = with(LocalDensity.current) { 16.dp.toPx() }
            val dragState = rememberDraggableState { delta ->
                if (!suspended) {
                    scope.launch {
                        progress.snapTo((progress.value + delta / panelPx).coerceIn(0f, 1f))
                    }
                }
            }
            val dragStartedOpen = remember { mutableStateOf(false) }
            val settle: () -> Unit = {
                if (!suspended) {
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
                        onDragStarted = {
                            if (!suspended) dragStartedOpen.value = progress.value > 0.5f
                        },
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
                    myDeviceName = myDeviceName,
                    myDeviceConnected = myDeviceConnected,
                    myDeviceConnecting = myDeviceConnecting,
                    deviceFx = deviceFx,
                    onConnectMyDevice = onConnectMyDevice,
                    moreEntry = moreEntry,
                    moreEntries = moreEntries,
                    onSelectMore = { index ->
                        onSelectMore(index)
                        close()
                    },
                    onOpenSettings = onOpenSettings?.let { open ->
                        {
                            open()
                            close()
                        }
                    },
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
                                onDragStarted = {
                                    if (!suspended) dragStartedOpen.value = progress.value > 0.5f
                                },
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
                        moreGlyph = moreGlyph,
                        connectHint = connectHint,
                        connectHintCompact = connectHintCompact,
                        hintTick = connectHintTick,
                        onConnectHintClick = onConnectHintClick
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
                                onDragStarted = {
                                    if (!suspended) dragStartedOpen.value = progress.value > 0.5f
                                },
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
    moreGlyph: Glyph = Glyph.MoreVert,
    connectHint: String? = null,
    connectHintCompact: String? = null,
    hintTick: Int = 0,
    onConnectHintClick: () -> Unit = {}
) {
    // 竖屏播放列表页：进入页面或手动切歌时在搜索键左侧显示互联提示 5 秒，随后淡出
    var hintVisible by remember { mutableStateOf(false) }
    LaunchedEffect(title, showSearch, connectHint, hintTick) {
        if (connectHint != null && showSearch) {
            hintVisible = true
            delay(5000)
            hintVisible = false
        } else {
            hintVisible = false
        }
    }
    // 提示区最大 160dp、左右内边距各 6dp：完整文案放不下时改用“其他设备”简略文案，不显示省略号
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val hintStyle = SaltTheme.textStyles.sub.copy(fontSize = 12.sp)
    val fullHintWidthDp = remember(connectHint, hintStyle, density, measurer) {
        if (connectHint.isNullOrEmpty()) {
            0f
        } else {
            with(density) {
                measurer.measure(
                    text = AnnotatedString(connectHint),
                    style = hintStyle,
                    softWrap = false,
                    maxLines = 1
                ).size.width.toDp().value
            }
        }
    }
    val shownHint = if (fullHintWidthDp > 148f && !connectHintCompact.isNullOrBlank()) {
        connectHintCompact
    } else {
        connectHint
    }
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
        // 标题与右侧按键只做淡入淡出、不做位移：切页时页面内容照旧滑动，标题栏独立交叉淡入淡出
        val contentState = TopBarContentState(
            title = title,
            showSearch = showSearch,
            showRefresh = onRefresh != null,
            showExport = onExport != null,
            showMore = onMore != null,
            moreGlyph = moreGlyph
        )
        AnimatedContent(
            targetState = contentState,
            modifier = Modifier.weight(1f),
            // 标题与右侧按键原地淡入淡出，不做上下/左右位移
            transitionSpec = {
                fadeIn(tween(160)) togetherWith fadeOut(tween(100))
            },
            label = "topBarContent"
        ) { state ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = state.title,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp),
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (state.showSearch) {
                    AnimatedVisibility(
                        visible = hintVisible && !shownHint.isNullOrBlank(),
                        enter = fadeIn(tween(200)),
                        exit = fadeOut(tween(300))
                    ) {
                        Text(
                            text = shownHint.orEmpty(),
                            color = SaltTheme.colors.subText,
                            style = SaltTheme.textStyles.sub,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .widthIn(max = 160.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onConnectHintClick
                                )
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }
                    GlyphButton(glyph = Glyph.Search, onClick = onSearch, indication = null)
                }
                if (state.showRefresh) {
                    GlyphButton(glyph = Glyph.Refresh, onClick = { onRefresh?.invoke() }, indication = null)
                }
                if (state.showExport) {
                    GlyphButton(glyph = Glyph.Download, onClick = { onExport?.invoke() }, indication = null)
                }
                if (state.showMore) {
                    GlyphButton(glyph = state.moreGlyph, onClick = { onMore?.invoke() }, indication = null)
                }
            }
        }
    }
}

private data class TopBarContentState(
    val title: String,
    val showSearch: Boolean,
    val showRefresh: Boolean,
    val showExport: Boolean,
    val showMore: Boolean,
    val moreGlyph: Glyph
)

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
    modifier: Modifier = Modifier,
    myDeviceName: String? = null,
    myDeviceConnected: Boolean = false,
    myDeviceConnecting: Boolean = false,
    deviceFx: SidebarDeviceFx = SidebarDeviceFx.None,
    onConnectMyDevice: () -> Unit = {},
    moreEntry: NavEntry? = null,
    moreEntries: List<NavEntry> = emptyList(),
    onSelectMore: (Int) -> Unit = {},
    onOpenSettings: (() -> Unit)? = null,
    // 平板 / 横屏下底栏已经贯穿整屏并处理了导航栏安全区，侧栏底部不再重复避让
    applyNavigationBarPadding: Boolean = true
) {
    // 入口文字单独用一个交互源，避免开关“隐藏设置”时条件插入 remember 导致槽位变化
    val headerInteraction = remember { MutableInteractionSource() }
    val buildInteraction = remember { MutableInteractionSource() }
    var moreOpen by remember { mutableStateOf(false) }
    // 菜单关闭时要等淡出动画播完再移除 Popup
    var moreMounted by remember { mutableStateOf(false) }
    var moreRowWidth by remember { mutableIntStateOf(0) }
    var moreRowHeight by remember { mutableIntStateOf(0) }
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
            Text(
                text = "Mizu",
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                modifier = if (onOpenSettings != null) {
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(
                            interactionSource = headerInteraction,
                            indication = null,
                            onClick = onOpenSettings
                        )
                        .padding(vertical = 2.dp)
                } else {
                    Modifier
                }
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "本地媒体库",
                color = SaltTheme.colors.subText,
                style = SaltTheme.textStyles.sub
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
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
            if (moreEntry != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned {
                            moreRowWidth = it.size.width
                            moreRowHeight = it.size.height
                        }
                ) {
                    SidebarRow(
                        entry = moreEntry,
                        selected = false,
                        onClick = {
                            moreMounted = true
                            moreOpen = true
                        }
                    )
                    if (moreMounted && moreEntries.isNotEmpty()) {
                        SidebarMoreMenu(
                            entries = moreEntries,
                            rowWidthPx = moreRowWidth,
                            rowHeightPx = moreRowHeight,
                            visible = moreOpen,
                            onDismiss = { moreOpen = false },
                            onHidden = { moreMounted = false },
                            onSelect = { index ->
                                moreOpen = false
                                onSelectMore(index)
                            }
                        )
                    }
                }
            }
        }
        Column(
            modifier = Modifier
                .then(
                    if (applyNavigationBarPadding) Modifier.navigationBarsPadding() else Modifier
                )
                // 右侧不设固定内边距：设备行可在侧栏范围内临时收缩右边距让绿灯右移，其余文字各自保留 22dp
                .padding(start = 22.dp, end = 0.dp, top = 22.dp, bottom = 18.dp)
        ) {
            if (myDeviceName != null) {
                val localOnly = deviceFx == SidebarDeviceFx.FlowLocal
                val flowToPeer = deviceFx == SidebarDeviceFx.FlowToPeer
                val togetherFx = deviceFx == SidebarDeviceFx.Together
                // 可用宽度 = 侧栏宽 - 左侧 22dp；右边距可在 8dp..22dp 之间收缩，给绿灯让位
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val density = LocalDensity.current
                    val measurer = rememberTextMeasurer()
                    val subStyle = SaltTheme.textStyles.sub
                    val availDp = maxWidth.value
                    fun textWidthDp(text: String): Float = with(density) {
                        measurer.measure(
                            text = AnnotatedString(text),
                            style = subStyle,
                            softWrap = false,
                            maxLines = 1
                        ).size.width.toDp().value
                    }
                    val nameDp = remember(measurer, myDeviceName, subStyle, density) {
                        textWidthDp(myDeviceName)
                    }
                    val flowLabelDp = remember(measurer, subStyle, density) {
                        textWidthDp("流转至")
                    }
                    val localTextDp = remember(measurer, subStyle, density) {
                        textWidthDp("正在本机上流转")
                    }
                    // 图标 16 + 间距 8；圆点 8；常规文字间距：流转至后 4dp、圆点前 8dp；紧凑 2dp / 4dp
                    val baseDp = 16f + 8f
                    val dotDp = 8f
                    val minEndPadDp = 8f
                    val maxEndPadDp = 22f
                    val flowNeedNormal = baseDp + flowLabelDp + 4f + nameDp + 8f + dotDp
                    val flowNeedCompact = baseDp + flowLabelDp + 2f + nameDp + 4f + dotDp
                    val localNeedNormal = baseDp + localTextDp + 8f + dotDp
                    val localNeedCompact = baseDp + localTextDp + 4f + dotDp
                    var endPadDp = maxEndPadDp
                    var flowGapDp = 4f
                    var dotGapDp = 8f
                    var showDot = true
                    when {
                        togetherFx -> {
                            showDot = false
                        }
                        flowToPeer -> {
                            when {
                                flowNeedNormal <= availDp - minEndPadDp -> {
                                    // 常规间距放得下：右边距按需收缩，绿灯随之右移
                                    endPadDp = (availDp - flowNeedNormal)
                                        .coerceIn(minEndPadDp, maxEndPadDp)
                                }
                                flowNeedCompact <= availDp - minEndPadDp -> {
                                    flowGapDp = 2f
                                    dotGapDp = 4f
                                    endPadDp = (availDp - flowNeedCompact)
                                        .coerceIn(minEndPadDp, maxEndPadDp)
                                }
                                else -> {
                                    // 边距压到最小仍放不下：绿灯淡出（不占位）
                                    showDot = false
                                    endPadDp = maxEndPadDp
                                }
                            }
                        }
                        localOnly -> {
                            when {
                                localNeedNormal <= availDp - minEndPadDp -> {
                                    endPadDp = (availDp - localNeedNormal)
                                        .coerceIn(minEndPadDp, maxEndPadDp)
                                }
                                localNeedCompact <= availDp - minEndPadDp -> {
                                    dotGapDp = 4f
                                    endPadDp = (availDp - localNeedCompact)
                                        .coerceIn(minEndPadDp, maxEndPadDp)
                                }
                                else -> {
                                    showDot = false
                                    endPadDp = maxEndPadDp
                                }
                            }
                        }
                    }
                    // 右边距与文字间距用动画过渡，绿灯右移是滑过去而不是瞬间跳位
                    val animatedEndPad by animateDpAsState(
                        targetValue = endPadDp.dp,
                        animationSpec = tween(260),
                        label = "sidebarDeviceEndPad"
                    )
                    val animatedFlowGap by animateDpAsState(
                        targetValue = flowGapDp.dp,
                        animationSpec = tween(220),
                        label = "sidebarDeviceFlowGap"
                    )
                    val animatedDotGap by animateDpAsState(
                        targetValue = dotGapDp.dp,
                        animationSpec = tween(260),
                        label = "sidebarDeviceDotGap"
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = animatedEndPad)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onConnectMyDevice() }
                            .padding(vertical = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            GlyphIcon(
                                glyph = Glyph.Devices,
                                color = SaltTheme.colors.subText,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            // 中间文字区：本机流转时整段换成“正在本机上流转”，其余状态是“流转至 + 设备名”
                            Crossfade(
                                targetState = localOnly,
                                modifier = Modifier.weight(1f),
                                animationSpec = tween(220),
                                label = "sidebarDeviceLocal"
                            ) { local ->
                                if (local) {
                                    Text(
                                        text = "正在本机上流转",
                                        color = SaltTheme.colors.subText,
                                        style = SaltTheme.textStyles.sub,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        // 流转到对端：设备名左侧展开“流转至”，设备名随之右移
                                        AnimatedVisibility(
                                            visible = flowToPeer,
                                            enter = fadeIn(tween(220)) +
                                                expandHorizontally(tween(260), expandFrom = Alignment.Start),
                                            exit = fadeOut(tween(160)) +
                                                shrinkHorizontally(tween(220), shrinkTowards = Alignment.Start)
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = "流转至",
                                                    color = SaltTheme.colors.subText,
                                                    style = SaltTheme.textStyles.sub,
                                                    maxLines = 1
                                                )
                                                Spacer(modifier = Modifier.width(animatedFlowGap))
                                            }
                                        }
                                        Text(
                                            text = myDeviceName,
                                            modifier = Modifier.weight(1f),
                                            color = SaltTheme.colors.subText,
                                            style = SaltTheme.textStyles.sub,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            // 右侧状态槽：连接圆点 / “一起听中”；隐藏的状态不占布局宽度
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AnimatedVisibility(
                                    visible = showDot,
                                    enter = fadeIn(tween(220)) +
                                        expandHorizontally(tween(220), expandFrom = Alignment.End),
                                    exit = fadeOut(tween(220)) +
                                        shrinkHorizontally(tween(220), shrinkTowards = Alignment.End)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Spacer(modifier = Modifier.width(animatedDotGap))
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .background(
                                                    color = when {
                                                        myDeviceConnecting -> Color(0xFFF2B84B)
                                                        myDeviceConnected -> Color(0xFF4CD964)
                                                        else -> SaltTheme.colors.subText.copy(alpha = 0.4f)
                                                    },
                                                    shape = CircleShape
                                                )
                                        )
                                    }
                                }
                                AnimatedVisibility(
                                    visible = togetherFx,
                                    enter = fadeIn(tween(220)) +
                                        expandHorizontally(tween(220), expandFrom = Alignment.End),
                                    exit = fadeOut(tween(160)) +
                                        shrinkHorizontally(tween(160), shrinkTowards = Alignment.End)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "一起听中",
                                            color = SaltTheme.colors.subText,
                                            style = SaltTheme.textStyles.sub,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }
            if (signature.isNotBlank()) {
                Text(
                    text = signature,
                    modifier = Modifier.padding(end = 22.dp),
                    color = SaltTheme.colors.subText,
                    style = SaltTheme.textStyles.sub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            Text(
                text = "phase 3 · build 0.5",
                color = SaltTheme.colors.subText,
                style = SaltTheme.textStyles.sub,
                modifier = (if (onOpenSettings != null) {
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(
                            interactionSource = buildInteraction,
                            indication = null,
                            onClick = onOpenSettings
                        )
                        .padding(vertical = 2.dp)
                } else {
                    Modifier
                }).padding(end = 22.dp)
            )
        }
    }
}

/** 在“更多”键正下方弹出的小菜单：展示被收起的侧栏按键，带淡入淡出动画 */
@Composable
private fun SidebarMoreMenu(
    entries: List<NavEntry>,
    rowWidthPx: Int,
    rowHeightPx: Int,
    visible: Boolean,
    onDismiss: () -> Unit,
    onHidden: () -> Unit,
    onSelect: (Int) -> Unit
) {
    val density = LocalDensity.current
    val gapPx = with(density) { 6.dp.toPx() }.roundToInt()
    val light = SaltTheme.colors.background.luminance() > 0.5f
    val fill = if (light) RippleColorLight else Color(0xFF3A3A3C)
    // 菜单浮在侧栏上方：底色要比侧栏明显亮一档，并加上描边和投影，
    // 否则会和侧栏底色（暗色 #151515 / 浅色近白）糊成一片，看不出浮层边界
    val menuShape = RoundedCornerShape(14.dp)
    val menuBg = if (light) Color.White else Color(0xFF2B2B2E)
    val menuBorder = if (light) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.10f)
    val slidePx = with(density) { 4.dp.toPx() }
    // Popup 窗口按内容尺寸裁剪，四周留出投影所需的空白，避免阴影被窗口边缘切掉
    val shadowPadPx = with(density) { 12.dp.toPx() }.roundToInt()
    val progress = remember { Animatable(0f) }
    LaunchedEffect(visible) {
        if (visible) {
            // 干脆利落的入场：短促缩放加少量下移
            progress.animateTo(1f, tween(160, easing = FastOutSlowInEasing))
        } else {
            progress.animateTo(0f, tween(100, easing = FastOutLinearInEasing))
            onHidden()
        }
    }
    Popup(
        alignment = Alignment.TopStart,
        // 菜单挂在“更多”键正下方，左右对齐；扣掉投影占用的四周空白
        offset = IntOffset(-shadowPadPx, rowHeightPx + gapPx - shadowPadPx),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true)
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    val p = progress.value
                    alpha = p
                    // 从“更多”键底部附近展开：缩放锚点偏向顶部，并带一点向下滑入的位移
                    transformOrigin = TransformOrigin(0.5f, 0f)
                    scaleX = 0.90f + 0.10f * p
                    scaleY = 0.90f + 0.10f * p
                    translationY = -(1f - p) * slidePx
                }
                .padding(with(density) { 12.dp })
        ) {
            Column(
                modifier = Modifier
                    .width(with(density) { rowWidthPx.toDp() })
                    .shadow(12.dp, menuShape, clip = false)
                    .clip(menuShape)
                    .background(menuBg)
                    .border(1.dp, menuBorder, menuShape)
                    .padding(vertical = 6.dp)
            ) {
                entries.forEachIndexed { index, entry ->
                    val interaction = remember(entry.id, index) { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    val pressAlpha by animateFloatAsState(
                        targetValue = if (pressed) 1f else 0f,
                        // 按下淡入稍慢，松手淡出保持轻快
                        animationSpec = tween(if (pressed) 240 else 180),
                        label = "moreMenuPress"
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(fill.copy(alpha = pressAlpha))
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                onClick = { onSelect(index) }
                            )
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GlyphIcon(glyph = entry.glyph, color = SaltTheme.colors.text)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = entry.label,
                            color = SaltTheme.colors.text,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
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
        // 已选中的页面保持蓝色高亮，按压不再叠加灰色反馈
        targetValue = if (!selected && pressed) 1f else 0f,
        // 按下淡入稍慢，松手淡出保持轻快
        animationSpec = tween(if (pressed) 240 else 180),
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
