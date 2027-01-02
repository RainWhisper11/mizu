package com.rainw.saltui.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.MediaRouter2
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.moriafly.salt.ui.ItemSwitcher
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.UnstableSaltUiApi
import com.rainw.saltui.data.LyricLine
import com.rainw.saltui.data.PlayMode
import com.rainw.saltui.data.PlayerController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.rainw.saltui.data.Song
import com.rainw.saltui.data.formatDuration
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class LyricStyle(
    // 按 SaltPlayer 实测比例：原文:译文 ≈ 90:74，原文-译文间距 ≈ 0.59×原文高度，句子间距 ≈ 1.1×原文高度
    val highlightSize: Float = 24f,
    val normalSize: Float = 22f,
    val translationSize: Float = 17f,
    // 假名标注字号：0 表示不显示
    val rubySize: Float = 11.5f,
    // 假名与原文的间距（可为负，往下压）
    val rubyGap: Float = -5f,
    // 折行后（第二行起）单独使用的假名与原文间距
    val rubyGapWrap: Float = -4f,
    // 有假名时额外的换行间距
    val rubyLineSpacing: Float = 0f,
    val lineSpacing: Float = 8.5f,
    // 横屏歌词单独的行间距（手机横屏右侧歌词区较矮，可按需收紧）
    val landscapeLineSpacing: Float = 8.5f,
    val translationGap: Float = 6.5f,
    // 关闭译文时，日文歌词的行间距：日文行盒（含假名预留）本身更高，需要单独收一点
    val japaneseGap: Float = 6f,
    val sidePadding: Float = 24f,
    val leadMs: Long = 550L,
    // 隐藏开关：关闭后歌词行按下不再有任何点击动画（既不显示波浪，也不恢复旧的矩形）
    val pressWave: Boolean = true
)

object LyricStyleHolder {
    var style by mutableStateOf(LyricStyle())
        private set

    private var prefs: android.content.SharedPreferences? = null

    /** 启动时调用一次：读取上次保存的样式 */
    fun attach(context: android.content.Context) {
        if (prefs != null) return
        val p = context.getSharedPreferences("lyric_style", android.content.Context.MODE_PRIVATE)
        prefs = p
        style = LyricStyle(
            highlightSize = p.getFloat("highlight", 24f),
            normalSize = p.getFloat("normal", 22f),
            translationSize = p.getFloat("translation", 17f),
            rubySize = p.getFloat("ruby_size", 11.5f),
            rubyGap = p.getFloat("ruby_gap", -5f),
            rubyGapWrap = p.getFloat("ruby_gap_wrap", -4f),
            rubyLineSpacing = p.getFloat("ruby_line_spacing", 0f),
            lineSpacing = p.getFloat("line_spacing", 8.5f),
            landscapeLineSpacing = p.getFloat("landscape_line_spacing", 8.5f),
            translationGap = p.getFloat("translation_gap", 6.5f),
            japaneseGap = p.getFloat("japanese_gap", 6f),
            sidePadding = p.getFloat("side_padding", 24f),
            // 660 是旧的默认值，读到它时视为没改过，一并迁移到新的默认 550
            leadMs = p.getLong("lead_ms", 550L).let { if (it == 660L) 550L else it },
            pressWave = p.getBoolean("press_wave", true)
        )
    }

    /** 修改样式并立即落盘，长期生效 */
    fun update(next: LyricStyle) {
        style = next
        prefs?.edit()
            ?.putFloat("highlight", next.highlightSize)
            ?.putFloat("normal", next.normalSize)
            ?.putFloat("translation", next.translationSize)
            ?.putFloat("ruby_size", next.rubySize)
            ?.putFloat("ruby_gap", next.rubyGap)
            ?.putFloat("ruby_gap_wrap", next.rubyGapWrap)
            ?.putFloat("ruby_line_spacing", next.rubyLineSpacing)
            ?.putFloat("line_spacing", next.lineSpacing)
            ?.putFloat("landscape_line_spacing", next.landscapeLineSpacing)
            ?.putFloat("translation_gap", next.translationGap)
            ?.putFloat("japanese_gap", next.japaneseGap)
            ?.putFloat("side_padding", next.sidePadding)
            ?.putLong("lead_ms", next.leadMs)
            ?.putBoolean("press_wave", next.pressWave)
            ?.apply()
    }
}

/** 播放页底部控件间距（dp），由设置 → 歌词样式页的滑块调节 */
object PlayerLayoutHolder {
    // 三大键与底部功能栏的距离
    var controlGapDp by mutableStateOf(6f)

    // 三大键与进度条（时间行）的距离
    var progressGapDp by mutableStateOf(-6f)
}

/**
 * 纵向间距，可为负：正值为额外留白；负值压缩布局高度让相邻控件靠近，
 * 超出部分靠控件自身的按压留白吸收，不会出现负 padding 崩溃。
 */
private fun Modifier.spacingHeight(gapDp: Float): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val extra = gapDp.dp.roundToPx()
    val height = (placeable.height + extra).coerceAtLeast(0)
    layout(placeable.width, height) {
        placeable.place(0, 0)
    }
}

/**
 * 按进度收缩高度：先用不限高的约束量出自然高度，再按 progress 占位，
 * 内容本身完整绘制（配合 clipToBounds 做平滑收起），不会因为父约束变小而反复重排。
 * progress 只在布局阶段读取，动画时不会触发歌词行重组；
 * 量出的自然高度通过 onNaturalHeight 回调给歌词页，用来估算高亮行的居中补偿。
 */
private fun Modifier.collapsibleHeight(
    progress: () -> Float,
    onNaturalHeight: (Int) -> Unit = {}
): Modifier = layout { measurable, constraints ->
    val natural = measurable.measure(
        constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
    )
    onNaturalHeight(natural.height)
    val height = (natural.height * progress().coerceIn(0f, 1f)).roundToInt()
    layout(natural.width, height) {
        natural.place(0, 0)
    }
}

/** 无译文时的行间距：日文行盒（含假名预留）本身更高，用单独设置的「行间距（日文）」 */
private fun lyricHiddenGap(text: String, style: LyricStyle): Float =
    if (text.any { it in '\u3040'..'\u30FF' || it in '\uFF66'..'\uFF9F' }) {
        style.japaneseGap
    } else {
        11f
    }

/** 当前译文进度对应的行间距；无译文的行恒定为 11dp */
private fun lyricRowSpacingDp(
    progress: Float,
    hasTranslation: Boolean,
    hiddenGap: Float,
    lineSpacing: Float
): Float = if (hasTranslation) {
    hiddenGap + (lineSpacing - hiddenGap) * progress.coerceIn(0f, 1f)
} else {
    11f
}

/**
 * 歌词行的上下间距：只在布局阶段读取译文进度，避免动画期间每个可见行重组。
 * 量内容时故意不限制最大高度，保证动画每一帧给文字内容的约束一致，能够命中测量缓存。
 */
private fun Modifier.lyricRowSpacing(
    progress: () -> Float,
    hasTranslation: Boolean,
    hiddenGap: Float,
    lineSpacing: Float,
    hasRuby: Boolean
): Modifier = layout { measurable, constraints ->
    val p = progress().coerceIn(0f, 1f)
    val spacing = lyricRowSpacingDp(p, hasTranslation, hiddenGap, lineSpacing)
    val growTop = if (hasRuby) 0f else minOf(6f, spacing).coerceAtLeast(0f)
    val growBottom = minOf(6f, spacing).coerceAtLeast(0f)
    val top = (spacing - growTop).dp.roundToPx()
    val bottom = (spacing - growBottom).dp.roundToPx()
    val placeable = measurable.measure(
        constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
    )
    val height = (placeable.height + top + bottom).coerceAtLeast(0)
    layout(placeable.width, height) {
        placeable.place(0, top)
    }
}

/**
 * 按压背景向内让出的上下留白：只在布局阶段读取译文进度，
 * 同样用不限高约束测量内容，避免动画期间文字重新换行排版。
 */
private fun Modifier.lyricPressPadding(
    progress: () -> Float,
    hasTranslation: Boolean,
    hiddenGap: Float,
    lineSpacing: Float,
    hasRuby: Boolean
): Modifier = layout { measurable, constraints ->
    val p = progress().coerceIn(0f, 1f)
    val spacing = lyricRowSpacingDp(p, hasTranslation, hiddenGap, lineSpacing)
    val growTop = if (hasRuby) 0f else minOf(6f, spacing).coerceAtLeast(0f)
    val growBottom = minOf(6f, spacing).coerceAtLeast(0f)
    val top = growTop.dp.roundToPx()
    val bottom = growBottom.dp.roundToPx()
    val placeable = measurable.measure(
        constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
    )
    layout(placeable.width, placeable.height + top + bottom) {
        placeable.place(0, top)
    }
}

internal fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge0 == edge1) return if (x < edge0) 0f else 1f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * smoothstep 的反函数（0..1 → 0..1）。
 * 拖动时用它把"面板顶边应该移动多少像素"换算回进度，保证手指位移与界面位移完全一致。
 */
internal fun inverseSmoothstep(value: Float): Float {
    val x = value.coerceIn(0f, 1f)
    return 0.5f - kotlin.math.sin(kotlin.math.asin(1f - 2f * x) / 3f)
}

internal fun lerpF(from: Float, to: Float, t: Float): Float = from + (to - from) * t

internal fun easeOutCubic(t: Float): Float {
    val u = 1f - t.coerceIn(0f, 1f)
    return 1f - u * u * u
}

internal fun easeInOutCubic(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return if (x < 0.5f) {
        4f * x * x * x
    } else {
        val u = -2f * x + 2f
        1f - u * u * u / 2f
    }
}

internal fun lerpRect(from: Rect, to: Rect, t: Float): Rect = Rect(
    left = lerpF(from.left, to.left, t),
    top = lerpF(from.top, to.top, t),
    right = lerpF(from.right, to.right, t),
    bottom = lerpF(from.bottom, to.bottom, t)
)

/** 播放页布局形态：手机竖屏 / 手机横屏 / 平板 */
enum class PlayerLayoutMode {
    PhonePortrait,
    PhoneLandscape,
    Tablet
}

// 手机横屏：左侧封面与右侧控件区（含队列页）的宽度比例，外层播放浮层与播放页共用
internal const val PlayerLandscapeCoverWeight = 0.44f
internal const val PlayerLandscapePaneWeight = 0.56f

// 平板：左侧封面 + 控件，右侧固定歌词的宽度比例
internal const val PlayerTabletLeftWeight = 0.46f
internal const val PlayerTabletRightWeight = 0.54f

@Composable
fun PlayerScreen(
    p: Float,
    controller: PlayerController,
    page: Int,
    onPageChange: (Int) -> Unit,
    onOpenQueue: () -> Unit = {},
    // 右下角横三点：打开当前歌曲的操作菜单
    onMore: () -> Unit = {},
    // 歌词页 Aa：跳到设置的歌词样式页
    onOpenLyricStyle: () -> Unit = {},
    // 歌词列表滚到边界后接住剩余竖向手势（外层传入：上滑开队列 / 下滑收起）
    lyricDragModifier: Modifier = Modifier,
    // 点歌手名：进入艺术家页
    onArtistClick: () -> Unit = {},
    // 底部评论区键：收起播放页并进入评论区
    onOpenComments: () -> Unit = {},
    // 播放器打开时短暂替换歌手行的互联提示；期间点击跳转互联页
    interconnectHint: String? = null,
    showInterconnectHint: Boolean = false,
    onOpenInterconnect: () -> Unit = {},
    // 当前设备的播放页布局形态
    layoutMode: PlayerLayoutMode = PlayerLayoutMode.PhonePortrait,
    // 队列页进度（0..1），手机横屏下只移动右侧控件区、保持封面不动
    queueProgress: () -> Float = { 0f },
    // 手机横屏下挂在右侧控件区的竖向拖动（上滑开队列 / 下滑收起）
    paneDragModifier: Modifier = Modifier,
    modifier: Modifier = Modifier
) {
    val song = controller.current ?: return

    // 沉浸模式：长按播放键切换，隐藏除上下曲和播放键以外的所有控件，保留封面、歌词、队列和手势
    var immersive by remember { mutableStateOf(false) }
    LaunchedEffect(p) {
        if (p < 0.995f) immersive = false
    }
    val chromeAlpha by animateFloatAsState(
        targetValue = if (immersive) 0f else 1f,
        animationSpec = tween(220),
        label = "playerChrome"
    )
    val interactive = !immersive
    val toggleImmersive: () -> Unit = { immersive = !immersive }

    // 沉浸模式隐藏系统状态栏，退出或离开播放页时恢复
    val view = LocalView.current
    DisposableEffect(immersive) {
        val window = (view.context as? Activity)?.window
        val insetsController = window?.let { WindowCompat.getInsetsController(it, view) }
        if (immersive) {
            insetsController?.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            insetsController?.show(WindowInsetsCompat.Type.statusBars())
        }
        onDispose {
            insetsController?.show(WindowInsetsCompat.Type.statusBars())
        }
    }

    // 切歌时页面内容淡出→淡入
    val contentAlpha = remember { Animatable(0f) }
    LaunchedEffect(song.key) {
        contentAlpha.snapTo(0f)
        contentAlpha.animateTo(1f, tween(durationMillis = 420, delayMillis = 60))
    }

    when (layoutMode) {
        PlayerLayoutMode.PhonePortrait -> {
            val pagerState = rememberPagerState(initialPage = page) { 2 }
            LaunchedEffect(pagerState) {
                snapshotFlow { pagerState.currentPage }.collect { onPageChange(it) }
            }
            Column(modifier = modifier.fillMaxSize()) {
                PlayerHeader(
                    song = song,
                    onArtistClick = onArtistClick,
                    headerAlpha = chromeAlpha,
                    interactive = interactive,
                    interconnectHint = interconnectHint,
                    showInterconnectHint = showInterconnectHint,
                    onOpenInterconnect = onOpenInterconnect
                )
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    // 展开动画期间也允许左右滑动翻页
                    userScrollEnabled = p > 0.05f
                ) { index ->
                    if (index == 0) {
                        // 封面自己负责切歌交叉淡入淡出，不跟着页面内容淡出消失
                        CoverPage(song = song, loading = controller.loading)
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = contentAlpha.value }
                        ) {
                            LyricsPage(
                                controller = controller,
                                onOpenLyricStyle = onOpenLyricStyle,
                                dragModifier = lyricDragModifier,
                                chromeAlpha = chromeAlpha,
                                interactive = interactive
                            )
                        }
                    }
                }
                PlayerBottom(
                    controller = controller,
                    song = song,
                    onOpenQueue = onOpenQueue,
                    onMore = onMore,
                    onArtistClick = onArtistClick,
                    onOpenComments = onOpenComments,
                    chromeAlpha = chromeAlpha,
                    interactive = interactive,
                    onToggleImmersive = toggleImmersive
                )
            }
        }

        PlayerLayoutMode.PhoneLandscape -> {
            // 手机横屏：左侧固定专辑封面，右侧在控件区与歌词页之间切换
            // 忽略左右安全区，整页铺满全屏并稍微靠左，队列页也按全屏宽度对齐
            var showLyrics by remember { mutableStateOf(false) }
            Row(
                modifier = modifier.fillMaxSize()
            ) {
                // 封面忽略状态栏安全区（即使正在显示也不下移），只避让底部导航栏
                Box(
                    modifier = Modifier
                        .weight(PlayerLandscapeCoverWeight)
                        .fillMaxHeight()
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    CoverPage(
                        song = song,
                        loading = controller.loading,
                        widthFraction = 0.76f,
                        showMeta = false
                    )
                }
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(PlayerLandscapePaneWeight)
                        .fillMaxHeight()
                        .clipToBounds()
                ) {
                    val paneHeightPx = constraints.maxHeight.toFloat()
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            // 队列打开时仅右侧控件区整体上移，左侧封面保持不动
                            .offset { IntOffset(0, -(queueProgress() * paneHeightPx).roundToInt()) }
                            .then(if (!showLyrics) paneDragModifier else Modifier)
                    ) {
                        Crossfade(
                            targetState = showLyrics,
                            modifier = Modifier.fillMaxSize(),
                            animationSpec = tween(200),
                            label = "landscapePane"
                        ) { lyrics ->
                            if (lyrics) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    PlayerHeader(
                                        song = song,
                                        onArtistClick = onArtistClick,
                                        headerAlpha = chromeAlpha,
                                        interactive = interactive,
                                        compact = true,
                                        landscape = true,
                                        showLyricsToggle = true,
                                        lyricsShown = true,
                                        onToggleLyrics = { showLyrics = false },
                                        interconnectHint = interconnectHint,
                                        showInterconnectHint = showInterconnectHint,
                                        onOpenInterconnect = onOpenInterconnect
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .weight(1f)
                                            .graphicsLayer { alpha = contentAlpha.value }
                                    ) {
                                        LyricsPage(
                                            controller = controller,
                                            onOpenLyricStyle = onOpenLyricStyle,
                                            dragModifier = Modifier,
                                            chromeAlpha = chromeAlpha,
                                            interactive = interactive
                                        )
                                    }
                                }
                            } else if (immersive) {
                                // 横屏沉浸模式：只保留三个播放控件，并在右侧面板垂直居中
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    PlayerTransportControls(
                                        controller = controller,
                                        onToggleImmersive = toggleImmersive
                                    )
                                }
                            } else {
                                // 横屏控件区：标题栏和进度条 / 控件靠在一起，整体贴近底部排布
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.Bottom
                                ) {
                                    PlayerHeader(
                                        song = song,
                                        onArtistClick = onArtistClick,
                                        headerAlpha = chromeAlpha,
                                        interactive = interactive,
                                        compact = true,
                                        landscape = true,
                                        showLyricsToggle = true,
                                        lyricsShown = false,
                                        onToggleLyrics = { showLyrics = true },
                                        interconnectHint = interconnectHint,
                                        showInterconnectHint = showInterconnectHint,
                                        onOpenInterconnect = onOpenInterconnect
                                    )
                                    // 歌手标题栏离进度条远一些，避免横屏下挤在一起
                                    Spacer(modifier = Modifier.height(22.dp))
                                    PlayerBottom(
                                        controller = controller,
                                        song = song,
                                        onOpenQueue = onOpenQueue,
                                        onMore = onMore,
                                        onArtistClick = onArtistClick,
                                        onOpenComments = onOpenComments,
                                        chromeAlpha = chromeAlpha,
                                        interactive = interactive,
                                        onToggleImmersive = toggleImmersive,
                                        horizontalPadding = 32.dp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        PlayerLayoutMode.Tablet -> {
            // 平板：左侧封面下方是控件，右侧始终显示歌词
            Row(modifier = modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .weight(PlayerTabletLeftWeight)
                        .fillMaxHeight()
                ) {
                    PlayerHeader(
                        song = song,
                        onArtistClick = onArtistClick,
                        headerAlpha = chromeAlpha,
                        interactive = interactive,
                        compact = true,
                        interconnectHint = interconnectHint,
                        showInterconnectHint = showInterconnectHint,
                        onOpenInterconnect = onOpenInterconnect
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        CoverPage(
                            song = song,
                            loading = controller.loading,
                            widthFraction = 0.86f
                        )
                    }
                    PlayerBottom(
                        controller = controller,
                        song = song,
                        onOpenQueue = onOpenQueue,
                        onMore = onMore,
                        onArtistClick = onArtistClick,
                        onOpenComments = onOpenComments,
                        chromeAlpha = chromeAlpha,
                        interactive = interactive,
                        onToggleImmersive = toggleImmersive
                    )
                }
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(PlayerTabletRightWeight)
                        .fillMaxHeight()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .clipToBounds()
                ) {
                    val paneHeightPx = constraints.maxHeight.toFloat()
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            // 平板队列只从右侧歌词区滑入：歌词区上移，左侧封面保持不动
                            .offset { IntOffset(0, -(queueProgress() * paneHeightPx).roundToInt()) }
                    ) {
                        LyricsPage(
                            controller = controller,
                            onOpenLyricStyle = onOpenLyricStyle,
                            dragModifier = lyricDragModifier,
                            chromeAlpha = chromeAlpha,
                            interactive = interactive,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = contentAlpha.value }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerHeader(
    song: Song,
    onArtistClick: () -> Unit,
    headerAlpha: Float,
    interactive: Boolean,
    compact: Boolean = false,
    // 手机横屏样式：两侧留白更宽、歌手名更大
    landscape: Boolean = false,
    showLyricsToggle: Boolean = false,
    lyricsShown: Boolean = false,
    onToggleLyrics: () -> Unit = {},
    // 播放器打开时的互联提示，显示 5 秒后用淡入淡出过渡回正常歌手名
    interconnectHint: String? = null,
    showInterconnectHint: Boolean = false,
    onOpenInterconnect: () -> Unit = {}
) {
    val context = LocalContext.current
    // SaltPlayer 实测：标题距屏幕顶端约 230px；横屏 / 平板高度有限，贴近状态栏即可
    val density = LocalDensity.current
    val statusTop = WindowInsets.statusBars.getTop(density)
    val topPadding = if (compact) {
        with(density) { statusTop.toDp() } + 8.dp
    } else {
        maxOf(
            with(density) { 230f.toDp() },
            with(density) { statusTop.toDp() } + 12.dp
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = when {
                    landscape -> 20.dp
                    compact -> 18.dp
                    else -> 24.dp
                },
                end = when {
                    landscape -> 32.dp
                    compact -> 12.dp
                    else -> 24.dp
                },
                top = topPadding
            )
            .graphicsLayer { alpha = headerAlpha },
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 标题和歌手行固定高度：不同语言 / 字体（拉丁、汉字、日文回退字体）字高不同，
        // 不锁死时切歌会改变标题栏高度，进而挤动下面专辑封面的位置
        val titleLine = if (landscape) 30.sp else 28.sp
        val artistLine = if (landscape) 20.sp else 16.sp
        val lineGap = if (landscape) 3.dp else 2.dp
        val titleHeight = with(density) { titleLine.toDp() }
        val artistHeight = with(density) { artistLine.toDp() }
        Column(
            modifier = Modifier
                .weight(1f)
                .height(titleHeight + lineGap + artistHeight)
                .padding(
                    end = when {
                        landscape -> 16.dp
                        compact -> 12.dp
                        else -> 20.dp
                    }
                )
        ) {
            Crossfade(
                targetState = song.title,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(titleHeight),
                animationSpec = tween(180),
                label = "playerTitle"
            ) { title ->
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = if (landscape) 24.sp else 22.sp,
                    lineHeight = titleLine,
                    style = TextStyle(
                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                    ),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(lineGap))
            val hintAvailable = !interconnectHint.isNullOrBlank()
            val hintAlpha by animateFloatAsState(
                targetValue = if (showInterconnectHint && hintAvailable) 1f else 0f,
                animationSpec = tween(320),
                label = "playerHeaderHintAlpha"
            )
            val artistAlpha by animateFloatAsState(
                targetValue = if (showInterconnectHint && hintAvailable) 0f else 1f,
                animationSpec = tween(320),
                label = "playerHeaderArtistAlpha"
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(artistHeight)
                    // 提示期间点击跳转互联页，淡出后恢复进入艺术家页
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = interactive,
                        onClick = {
                            if (hintAvailable && showInterconnectHint) onOpenInterconnect() else onArtistClick()
                        }
                    )
            ) {
                Crossfade(
                    targetState = song.artist,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = artistAlpha },
                    animationSpec = tween(180),
                    label = "playerArtist"
                ) { artist ->
                    Text(
                        text = artist,
                        color = Color.White.copy(alpha = if (landscape) 0.62f else 0.55f),
                        fontSize = if (landscape) 15.sp else 12.sp,
                        lineHeight = artistLine,
                        style = TextStyle(
                            platformStyle = PlatformTextStyle(includeFontPadding = false)
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (hintAvailable) {
                    Text(
                        text = interconnectHint.orEmpty(),
                        color = Color.White.copy(alpha = if (landscape) 0.62f else 0.55f),
                        fontSize = if (landscape) 15.sp else 12.sp,
                        lineHeight = artistLine,
                        style = TextStyle(
                            platformStyle = PlatformTextStyle(includeFontPadding = false)
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = hintAlpha }
                    )
                }
            }
        }
        if (showLyricsToggle) {
            // 歌词页切换键：位于投屏键左侧，点击后右侧在控件区与歌词页之间切换
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = interactive,
                        onClick = onToggleLyrics
                    ),
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(
                    glyph = Glyph.Lyrics,
                    color = Color.White.copy(alpha = if (lyricsShown) 1f else 0.85f),
                    modifier = Modifier.size(24.dp)
                )
            }
        }
        // 投屏键：打开系统的共享音频 / 媒体输出页面
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = interactive
                ) { openSystemAudioShare(context) }
                .padding(8.dp)
        ) {
            GlyphIcon(
                glyph = Glyph.Broadcast,
                color = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

/** 打开系统的共享音频 / 媒体输出页；不同系统版本可用的入口不一样，按顺序尝试 */
private fun openSystemAudioShare(context: Context) {
    // Android 14+ 官方入口：系统媒体输出选择器（Android 15 起里面带「共享音频」入口）
    if (Build.VERSION.SDK_INT >= 34) {
        val shown = runCatching {
            MediaRouter2.getInstance(context).showSystemOutputSwitcher()
        }.isSuccess
        if (shown) return
    }
    val candidates = listOf(
        "android.settings.AUDIO_SHARING_SETTINGS",
        "android.settings.CAST_SETTINGS"
    )
    for (action in candidates) {
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
    Toast.makeText(context, "系统没有可用的共享音频页面", Toast.LENGTH_SHORT).show()
}

@Composable
private fun CoverPage(
    song: Song,
    loading: Boolean,
    widthFraction: Float = 0.75f,
    showMeta: Boolean = true
) {
    val art = rememberAlbumArt(song, 720)
    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                val cardSize = minOf(maxWidth * widthFraction, maxHeight * 0.94f)
                Box(
                    modifier = Modifier
                        .size(cardSize)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0B0B0B))
                ) {
                    // 切歌时旧封面保留到新封面加载完成，再交叉淡入淡出，避免硬切或闪空
                    Crossfade(
                        targetState = art,
                        animationSpec = tween(220),
                        label = "coverArt"
                    ) { image ->
                        AlbumArtImage(
                            art = image,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
        if (showMeta) {
            // 底部信息行同样固定高度，避免不同文案 / 字体让上方封面区域高度跟着变化
            val metaHeight = with(LocalDensity.current) { 16.sp.toDp() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(metaHeight),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        song.onlineId != null && loading -> "加载中..."
                        song.formatInfo.isNotEmpty() -> song.formatInfo
                        else -> "本地音频"
                    },
                    color = Color.White.copy(alpha = 0.42f),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    style = TextStyle(
                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                    ),
                    maxLines = 1
                )
            }
            Spacer(modifier = Modifier.height(22.dp))
        }
    }
}

/** 正常播放时跟随高亮行的滚动动画（保持原有曲线不变） */
private const val LyricFollowDurationMs = 700
private val LyricFollowEasing = CubicBezierEasing(0.42f, 0f, 0.2f, 1f)

/** 手动滑动后的回归动画：完全独立，整体更快，开头和收尾仍保持缓入缓出 */
private const val LyricReturnDurationMs = 900
private val LyricReturnEasing = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)

@Composable
private fun LyricsPage(
    controller: PlayerController,
    onOpenLyricStyle: () -> Unit,
    dragModifier: Modifier = Modifier,
    chromeAlpha: Float = 1f,
    interactive: Boolean = true,
    modifier: Modifier = Modifier
) {
    val style = LyricStyleHolder.style
    val lyrics = controller.lyrics
    val position = controller.lyricPositionMs + style.leadMs
    // 横屏使用单独的歌词行间距（「行间距（横屏）」）
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val activeLineSpacing = if (landscape) style.landscapeLineSpacing else style.lineSpacing
    // 译文开关：只影响显示，不改歌词数据；状态存在本地偏好里，退出播放器后仍然记住
    val context = LocalContext.current
    val displayPrefs = remember {
        context.getSharedPreferences("lyric_display", Context.MODE_PRIVATE)
    }
    var showTranslation by remember {
        mutableStateOf(displayPrefs.getBoolean("show_translation", true))
    }
    // 当前歌词没有任何译文行时，译文键固定显示为灰色关闭且不可点击；
    // 只影响显示与响应，不改写 showTranslation，切回有译文的歌仍保留原来的开关记忆
    val hasTranslationLines = lyrics?.lines?.any { !it.translation.isNullOrBlank() } == true
    val translationOn = hasTranslationLines && showTranslation
    // 译文展开进度：自定义驱动动画，便于每帧在布局前同步补偿滚动位置
    val translationAnim = remember { Animatable(if (showTranslation) 1f else 0f) }
    val translationProgress: () -> Float = remember(translationAnim) {
        { translationAnim.value }
    }
    val listState = rememberLazyListState()
    // 用户手动上下滑动歌词后，2 秒内不自动回到当前播放行；松手 2 秒后再恢复跟随
    val lyricDragging by listState.interactionSource.collectIsDraggedAsState()
    var autoFollowSuspended by remember { mutableStateOf(false) }
    // 本次自动跟随时是否处于手动滑动后的回归阶段
    var pendingReturn by remember { mutableStateOf(false) }
    // 点击歌词跳转进度时递增，立即结束手动滚动后的暂停并回归自动跟随
    var followRequest by remember { mutableStateOf(0) }
    LaunchedEffect(lyricDragging) {
        if (lyricDragging) {
            autoFollowSuspended = true
            pendingReturn = true
        } else if (autoFollowSuspended) {
            delay(2000)
            autoFollowSuspended = false
        }
    }
    var anchorPx by remember { mutableStateOf(0) }
    var viewportPx by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    // 粗略的一行高度的一半：让首行在滚动到最顶时正好落在锚点（居中）
    val halfRowPx = with(density) { (style.normalSize * 1.42f / 2f).dp.toPx() }
    // 缓存已测量过的歌词行高度：高亮行在屏幕外时用来估算滚动距离，保证也能用自定义曲线动画
    val lineHeights = remember(lyrics) { mutableMapOf<Int, Int>() }
    // 各行译文块的自然高度（px）：翻译开关动画时用来计算行高变化，保持高亮行居中
    val translationExtraPx = remember(lyrics) { mutableMapOf<Int, Int>() }
    // 各行是否带振假名：影响按压留白，计算精确行高变化时需要
    val rowHasRuby = remember(lyrics) { mutableMapOf<Int, Boolean>() }
    val currentIndex = if (lyrics != null && lyrics.synced) lyrics.indexAt(position) else -1
    val currentTargetItem = if (lyrics != null && lyrics.synced && currentIndex >= 0) {
        currentIndex + 1
    } else {
        -1
    }
    val latestTargetItem = rememberUpdatedState(currentTargetItem)

    // 单个列表项在 fromP → toP 之间的行高变化（px）。
    // 必须按布局里同样的 dp 取整、roundToInt 规则精确计算：如果只用连续的斜率估算，
    // 每行 ±0.5px 的取整误差会按高亮行上方行数累加，导致动画期间文字上下抖动。
    fun rowHeightDeltaPx(itemIndex: Int, fromP: Float, toP: Float): Float {
        if (itemIndex <= 0) return 0f
        val lineIndex = itemIndex - 1
        val line = lyrics?.lines?.getOrNull(lineIndex) ?: return 0f
        if (line.translation.isNullOrBlank()) return 0f
        val hiddenGap = lyricHiddenGap(line.text, style)
        val natural = translationExtraPx[lineIndex] ?: 0
        val hasRuby = rowHasRuby[lineIndex] == true
        fun heightAt(progress: Float): Int {
            val p = progress.coerceIn(0f, 1f)
            val spacing = lyricRowSpacingDp(p, true, hiddenGap, activeLineSpacing)
            val growTop = if (hasRuby) 0f else minOf(6f, spacing).coerceAtLeast(0f)
            val growBottom = minOf(6f, spacing).coerceAtLeast(0f)
            val translationHeight = (natural * p).roundToInt()
            return with(density) {
                translationHeight +
                    (spacing - growTop).dp.roundToPx() +
                    (spacing - growBottom).dp.roundToPx() +
                    growTop.dp.roundToPx() +
                    growBottom.dp.roundToPx()
            }
        }
        return (heightAt(toP) - heightAt(fromP)).toFloat()
    }

    // 译文展开 / 收起：每帧先按行高变化补偿滚动，再应用新进度，
    // 让高亮行在整个动画过程中始终停在锚点，不需要等下一次歌词刷新
    LaunchedEffect(showTranslation) {
        val target = if (showTranslation) 1f else 0f
        var previous = translationAnim.value
        if (previous == target) return@LaunchedEffect
        translationAnim.animateTo(
            targetValue = target,
            animationSpec = tween(
                durationMillis = 360,
                easing = CubicBezierEasing(0.33f, 0f, 0.15f, 1f)
            )
        ) {
            val next = value
            val deltaP = next - previous
            if (deltaP != 0f) {
                if (!autoFollowSuspended && !lyricDragging) {
                    val targetItem = latestTargetItem.value
                    if (targetItem > 0) {
                        val visible = listState.layoutInfo.visibleItemsInfo
                        val targetInfo = visible.firstOrNull { it.index == targetItem }
                        if (targetInfo != null) {
                            val firstIndex = visible.firstOrNull()?.index ?: targetItem
                            if (targetItem >= firstIndex) {
                                // 只补偿译文动画本身造成的行高变化，不把当前与锚点的偏差补进来。
                                // 否则在跟随高亮行的滚动动画进行中切换译文，会把高亮行瞬间拉到锚点，
                                // 打断原来的跟随动画；只补 shift 时高亮行会沿原动画路径继续移动。
                                var shift = 0f
                                for (i in firstIndex until targetItem) {
                                    shift += rowHeightDeltaPx(i, previous, next)
                                }
                                shift += rowHeightDeltaPx(targetItem, previous, next) / 2f
                                if (shift != 0f) {
                                    listState.dispatchRawDelta(shift)
                                }
                            }
                        }
                    }
                }
                previous = next
            }
        }
    }

    // 仅在高亮行切换时回归当前播放行；若用户刚滑动过歌词（2 秒内）则跳过本次回归
    LaunchedEffect(currentIndex, anchorPx, lyrics, followRequest) {
        if (lyrics == null || !lyrics.synced || anchorPx <= 0 || autoFollowSuspended) {
            return@LaunchedEffect
        }
        val returning = pendingReturn
        val followTween = tween<Float>(
            durationMillis = LyricFollowDurationMs,
            easing = LyricFollowEasing
        )
        val returnTween = tween<Float>(
            durationMillis = LyricReturnDurationMs,
            easing = LyricReturnEasing
        )
        // 还没有高亮行（刚开播 / 第一行还没到）：直接回到最顶，让第一行歌词居中
        if (currentIndex < 0) {
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                listState.scrollToItem(0)
            }
            if (returning) pendingReturn = false
            return@LaunchedEffect
        }
        // 列表首尾各有一个占位 item（索引整体 +1），所以歌词行的 item 索引是 currentIndex + 1。
        // 不用 contentPadding，避免偏移语义歧义；改为按当前行实际位置平滑滚动到锚点。
        // 对齐的是行中心而不是行顶边：首行滚到最顶时也能居中。
        val targetItem = currentIndex + 1
        val visible = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.index == targetItem }
        if (visible != null) {
            val delta = visible.offset + visible.size / 2f - anchorPx
            if (abs(delta) > 2) {
                // 正常跟随沿用原曲线；手动滑动后的回归使用独立曲线
                listState.animateScrollBy(delta, if (returning) returnTween else followTween)
            }
            if (returning) pendingReturn = false
        } else if (returning) {
            // 回归目标不在屏幕内：按已测量的行高估算到目标的距离，用回归专用曲线平滑滚过去
            val info = listState.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull()
            if (first != null) {
                val fallbackHeight = lineHeights.values
                    .takeIf { it.isNotEmpty() }
                    ?.average()
                    ?.toFloat()
                    ?: with(density) { 96.dp.toPx() }
                fun itemHeight(index: Int): Float = when {
                    index == 0 -> (anchorPx - halfRowPx).coerceAtLeast(0f)
                    else -> (lineHeights[index - 1] ?: fallbackHeight.toInt()).toFloat()
                }
                fun itemStart(index: Int): Float {
                    var sum = 0f
                    for (i in 0 until index) sum += itemHeight(i)
                    return sum
                }
                val currentScroll = itemStart(first.index) +
                    listState.firstVisibleItemScrollOffset
                val desiredScroll = itemStart(targetItem) +
                    itemHeight(targetItem) / 2f - anchorPx
                val delta = desiredScroll - currentScroll
                if (abs(delta) > 2f) {
                    listState.animateScrollBy(delta, returnTween)
                }
            } else {
                listState.scrollToItem(targetItem, -(anchorPx - halfRowPx).roundToInt())
            }
            // 布局信息要等下一帧才更新；滚到后再按实际行高校正到居中
            withFrameNanos { }
            val item = listState.layoutInfo.visibleItemsInfo
                .firstOrNull { it.index == targetItem }
            if (item != null) {
                val delta = item.offset + item.size / 2f - anchorPx
                if (abs(delta) > 2f) {
                    listState.animateScrollBy(delta, returnTween)
                }
            }
            pendingReturn = false
        } else {
            // 正常播放时目标行不在屏幕内：保持原有处理方式不变
            listState.scrollToItem(targetItem)
            // 布局信息要等下一帧才更新，否则读到旧位置会导致停在行顶而不是居中
            withFrameNanos { }
            val info = listState.layoutInfo.visibleItemsInfo
                .firstOrNull { it.index == targetItem }
            if (info != null) {
                listState.scrollBy(info.offset + info.size / 2f - anchorPx)
            }
        }
    }

    Box(
        modifier = modifier.fillMaxSize()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 标题作者行到歌词淡出区上缘留一点距离
            Spacer(modifier = Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .onSizeChanged {
                        viewportPx = it.height
                        anchorPx = (it.height * 0.45f).toInt()
                    }
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        // 顶部较快地渐隐到背景
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.Transparent,
                                1f to Color.Black,
                                startY = 0f,
                                endY = 32.dp.toPx()
                            ),
                            blendMode = BlendMode.DstIn
                        )
                        // 底部较快地渐隐到背景
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.Black,
                                1f to Color.Transparent,
                                startY = size.height - 32.dp.toPx(),
                                endY = size.height
                            ),
                            blendMode = BlendMode.DstIn
                        )
                    }
            ) {
                if (lyrics == null) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (controller.loading) "获取中..." else "暂无歌词",
                            color = Color.White.copy(alpha = 0.4f),
                            fontSize = 14.sp
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().then(dragModifier),
                        // 左侧多留 8dp 给按压背景，歌词文字仍按原 sidePadding 对齐
                        contentPadding = PaddingValues(
                            start = (style.sidePadding - 8f).coerceAtLeast(0f).dp,
                            end = style.sidePadding.dp
                        )
                    ) {
                        // 首尾占位：让第一行/最后一行也能停在锚点上（用真实 item，偏移更可靠）。
                        // 顶部占位少半行，首行滚到最顶时正好居中。
                        item(key = "top-space") {
                            Spacer(
                                modifier = Modifier.height(
                                    with(density) {
                                        (anchorPx - halfRowPx).coerceAtLeast(0f).toDp()
                                    }
                                )
                            )
                        }
                        items(
                            count = lyrics.lines.size,
                            key = { index -> "${index}_${lyrics.lines[index].timeMs}" }
                        ) { index ->
                            val line = lyrics.lines[index]
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onSizeChanged { lineHeights[index] = it.height }
                            ) {
                                LyricRow(
                                    line = line,
                                    selected = index == currentIndex,
                                    style = style,
                                    lineSpacing = activeLineSpacing,
                                    translationProgress = translationProgress,
                                    onTranslationNaturalHeight = { height ->
                                        translationExtraPx[index] = height
                                    },
                                    onHasRubyChanged = { hasRuby ->
                                        rowHasRuby[index] = hasRuby
                                    },
                                    onClick = {
                                        if (lyrics.synced && line.timeMs >= 0) {
                                            // 点歌词跳转进度后立即回归自动跟随，不再等手动滚动后的 2 秒暂停
                                            autoFollowSuspended = false
                                            pendingReturn = true
                                            followRequest++
                                            controller.seekTo(line.timeMs)
                                        }
                                    }
                                )
                            }
                        }
                        item(key = "bottom-space") {
                            Spacer(
                                modifier = Modifier.height(
                                    with(LocalDensity.current) {
                                        (viewportPx - anchorPx).coerceAtLeast(0).toDp()
                                    }
                                )
                            )
                        }
                    }
                }
                // 左右留白区不属于歌词列表，单独接管竖向拖动：
                // 上滑进入播放队列、下滑收起播放器
                Row(modifier = Modifier.matchParentSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(style.sidePadding.dp)
                            .then(dragModifier)
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(style.sidePadding.dp)
                            .then(dragModifier)
                    )
                }
            }
            // 歌词淡出区下缘到“词 …”一行只留一点距离
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = style.sidePadding.dp,
                        // 横屏译文开关再往左收一点，避免贴右边缘太近
                        end = style.sidePadding.dp + if (landscape) 10.dp else 0.dp,
                        bottom = 7.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 歌词来源：点击进入歌词样式设置；沉浸模式下与其它控件一起隐藏
                Text(
                    text = "词  ${lyrics?.credit ?: "EMBEDDED"}",
                    color = Color.White.copy(alpha = 0.4f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    modifier = Modifier
                        .graphicsLayer { alpha = chromeAlpha }
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = interactive) { onOpenLyricStyle() }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
                Spacer(modifier = Modifier.weight(1f))
                // 译文开关：有译文行时才可切换；无译文行时灰显关闭且不响应点击。
                // 自定义 interactionSource + indication=null，去掉长按时的矩形水波纹
                val translateInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .graphicsLayer { alpha = chromeAlpha }
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(
                            interactionSource = translateInteraction,
                            indication = null,
                            enabled = interactive && hasTranslationLines
                        ) {
                            showTranslation = !showTranslation
                            displayPrefs.edit()
                                .putBoolean("show_translation", showTranslation)
                                .apply()
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    GlyphIcon(
                        glyph = Glyph.Translate,
                        color = Color.White.copy(alpha = if (translationOn) 0.55f else 0.28f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            // 横屏整体上移约半行歌词高度：歌词底部完全淡出的位置、歌词来源与译文开关一起上移；
            // 竖屏保持原来的位置
            if (landscape) {
                Spacer(modifier = Modifier.height((style.normalSize * 1.42f / 2f).dp))
            }
        }
    }
}

@Composable
private fun LyricRow(
    line: LyricLine,
    selected: Boolean,
    style: LyricStyle,
    // 当前布局实际使用的行间距（竖屏 / 横屏分开设置）
    lineSpacing: Float = style.lineSpacing,
    // 译文显示进度：0 收起、1 展开（只在布局 / 绘制阶段读取，避免动画时整行重组）
    translationProgress: () -> Float = { 1f },
    // 译文块量出自然高度后回调，供歌词页计算展开 / 收起时的高亮行居中补偿
    onTranslationNaturalHeight: (Int) -> Unit = {},
    // 是否带振假名会改变按压留白，回调给歌词页做精确行高计算
    onHasRubyChanged: (Boolean) -> Unit = {},
    onClick: () -> Unit
) {
    val emphasis by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(800),
        label = "lyric-emphasis"
    )
    // 译文块（间距 + 译文）的高度由 translationProgress 驱动收缩；
    // 行间距也跟着从设定值过渡到无译文行的固定值，收起后与无译文的歌曲完全一致
    val size = style.normalSize + (style.highlightSize - style.normalSize) * emphasis
    // 假名的左侧字面留白比汉字大，按字号做一点光学补偿，让原文和译文视觉左对齐
    val first = line.text.firstOrNull()
    val kanaLead = first != null &&
        (first in '\u3040'..'\u30FF' || first in '\uFF66'..'\uFF9F')
    val opticalShift = if (kanaLead) size * 0.1f else 0f
    // 排版始终按高亮字号计算（换行不跳、行高固定），再用 graphicsLayer 缩放做字号过渡，
    // 避免每帧重新排版造成的掉帧。
    val layoutSize = style.highlightSize
    val visualScale = size / layoutSize
    val hasTranslation = !line.translation.isNullOrBlank()
    // 关闭译文后的目标行间距：日文行盒（含假名预留）本身更高，用单独的「行间距（日文）」，
    // 其余语言沿用无译文行的固定值
    val hiddenGap = lyricHiddenGap(line.text, style)

    // 按下波浪：与媒体库列表一致，从触点扩散铺满整行，松手后继续扩散再淡出；不带外圈光晕
    val pressSource = remember { MutableInteractionSource() }
    // 有假名标注的行上方本身留有假名空间；无假名行向上额外留 6dp，避免白底紧贴字符
    val furiganaSpans = rememberFuriganaSpans(line.text)
    val hasRuby = hasTranslation && style.rubySize > 0f && !furiganaSpans.isNullOrEmpty()
    onHasRubyChanged(hasRuby)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            // 上下间距在布局阶段按译文进度计算，动画时不需要重组歌词行
            .lyricRowSpacing(
                progress = translationProgress,
                hasTranslation = hasTranslation,
                hiddenGap = hiddenGap,
                lineSpacing = lineSpacing,
                hasRuby = hasRuby
            )
            .clip(RoundedCornerShape(10.dp))
            .clickable(
                interactionSource = pressSource,
                indication = null,
                onClick = onClick
            )
    ) {
        if (style.pressWave) {
            PressRipple(
                interactionSource = pressSource,
                color = Color.White.copy(alpha = 0.14f),
                haloColor = Color.Transparent,
                modifier = Modifier.matchParentSize()
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // 按压背景左边额外留 8dp，上下额外留白同样只在布局阶段读取译文进度
                .lyricPressPadding(
                    progress = translationProgress,
                    hasTranslation = hasTranslation,
                    hiddenGap = hiddenGap,
                    lineSpacing = lineSpacing,
                    hasRuby = hasRuby
                )
                .padding(start = 8.dp)
        ) {
            RubyText(
                text = line.text,
                hasTranslation = hasTranslation,
                color = Color.White.copy(alpha = 0.3f + 0.7f * emphasis),
                fontSizeSp = layoutSize,
                lineHeightSp = style.normalSize * 1.42f,
                rubySizeSp = style.rubySize,
                rubyGapDp = style.rubyGap,
                rubyGapWrapDp = style.rubyGapWrap,
                rubyLineSpacingDp = style.rubyLineSpacing,
                modifier = Modifier
                    .fillMaxWidth()
                    .offset(x = (-opticalShift).dp)
                    .graphicsLayer {
                        scaleX = visualScale
                        scaleY = visualScale
                        transformOrigin = TransformOrigin(0f, 0f)
                    }
            )
            val translation = line.translation
            if (!translation.isNullOrBlank()) {
                // 未高亮时原文变小，同样的间距看起来偏宽；用绘制偏移收紧（不影响布局高度，滚动不跳）。
                // 英文原文下方无汉字那种留白，反而显得偏窄，单独下移一点。
                val head = line.text.trimStart().firstOrNull()
                val latinLead = head != null && head.isLetter() && head.code < 0x3000
                val translationShift = if (latinLead) {
                    // 英文原文：非高亮时间距收到 0，再补 1dp
                    (style.translationGap * (1f - emphasis) - 1f).coerceAtLeast(0f)
                } else {
                    style.translationGap * 0.33f * (1f - emphasis)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .collapsibleHeight(translationProgress) {
                            onTranslationNaturalHeight(it)
                        }
                        .clipToBounds()
                        .graphicsLayer { alpha = translationProgress() }
                ) {
                    Spacer(modifier = Modifier.height(style.translationGap.dp))
                    Text(
                        text = translation,
                        color = Color.White.copy(alpha = 0.22f + 0.4f * emphasis),
                        fontSize = style.translationSize.sp,
                        lineHeight = (style.translationSize * 1.4f).sp,
                        modifier = Modifier.offset(y = (-translationShift).dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerBottom(
    controller: PlayerController,
    song: Song,
    onOpenQueue: () -> Unit,
    onMore: () -> Unit,
    onArtistClick: () -> Unit,
    onOpenComments: () -> Unit,
    chromeAlpha: Float,
    interactive: Boolean,
    onToggleImmersive: () -> Unit,
    modifier: Modifier = Modifier,
    // 显式指定左右留白；不传时按可用宽度自动收窄
    horizontalPadding: Dp? = null
) {
    val duration = controller.durationMs.takeIf { it > 0L } ?: song.durationMs
    var timerOpen by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        // 平板窄列（分屏或竖屏）下收窄两侧留白，避免底部五个功能键溢出
        val resolvedHorizontalPadding = horizontalPadding
            ?: if (maxWidth < 320.dp) 12.dp else 24.dp
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = resolvedHorizontalPadding)
                .padding(bottom = 14.dp)
        ) {
        // 进度条与时间行：间距滑块为负时整体压缩，与三大键轻微重叠（控件自身留白吸收）
        Column(
            modifier = Modifier
                .spacingHeight(PlayerLayoutHolder.progressGapDp)
                .graphicsLayer { alpha = chromeAlpha }
        ) {
            SeekBar(
                position = controller.positionMs,
                duration = duration,
                onSeek = { controller.seekTo(it) },
                enabled = interactive
            )
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = formatDuration(controller.positionMs),
                    color = Color.White.copy(alpha = 0.45f),
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = formatDuration(duration),
                    color = Color.White.copy(alpha = 0.45f),
                    fontSize = 12.sp
                )
            }
        }
        PlayerTransportControls(
            controller = controller,
            onToggleImmersive = onToggleImmersive,
            modifier = Modifier
                .fillMaxWidth()
                .spacingHeight(PlayerLayoutHolder.controlGapDp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = chromeAlpha },
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 播放模式：列表循环 / 单曲循环 / 列表随机（与播放队列页底部按键联动）
            PlayerIconButton(
                glyph = when (controller.playMode) {
                    PlayMode.ListRepeat -> Glyph.Repeat
                    PlayMode.RepeatOne -> Glyph.RepeatOne
                    PlayMode.Shuffle -> Glyph.Shuffle
                },
                size = 22.dp,
                tint = if (controller.playMode == PlayMode.ListRepeat) {
                    Color.White.copy(alpha = 0.7f)
                } else {
                    Color.White
                },
                enabled = interactive,
                onClick = { controller.cyclePlayMode() }
            )
            PlayerIconButton(
                glyph = if (controller.sleepTimerEndsAt > 0L) Glyph.Timer else Glyph.TimerOutline,
                size = 22.dp,
                tint = if (controller.sleepTimerEndsAt > 0L) {
                    Color.White
                } else {
                    Color.White.copy(alpha = 0.7f)
                },
                enabled = interactive,
                onClick = { timerOpen = true }
            )
            PlayerIconButton(
                glyph = Glyph.Comment,
                size = 22.dp,
                tint = Color.White.copy(alpha = 0.7f),
                enabled = interactive,
                onClick = onOpenComments
            )
            PlayerIconButton(
                glyph = Glyph.ListBullet,
                size = 22.dp,
                tint = Color.White.copy(alpha = 0.7f),
                enabled = interactive,
                onClick = onOpenQueue
            )
            PlayerIconButton(
                glyph = Glyph.More,
                size = 22.dp,
                tint = Color.White.copy(alpha = 0.7f),
                enabled = interactive,
                onClick = onMore
            )
        }
        }
    }
    if (timerOpen) {
        SleepTimerSheet(controller = controller, onDismiss = { timerOpen = false })
    }
}

/** 上一曲 / 播放暂停 / 下一曲：底部控件区与横屏沉浸模式共用 */
@Composable
private fun PlayerTransportControls(
    controller: PlayerController,
    onToggleImmersive: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(26.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlayerIconButton(glyph = Glyph.SkipPrev, size = 36.dp, wave = true) { controller.previous() }
        // 长按播放键：进入/退出沉浸模式，长按时长与震动和媒体库列表长按一致
        PlayerIconButton(
            glyph = if (controller.isPlaying) Glyph.Pause else Glyph.Play,
            size = 58.dp,
            wave = true,
            onLongClick = onToggleImmersive
        ) { controller.toggle() }
        PlayerIconButton(glyph = Glyph.SkipNext, size = 36.dp, wave = true) { controller.next() }
    }
}

/** 定时停止：未计时时是可拖的分钟滑块，计时中锁定为剩余时间进度条 */
@OptIn(UnstableSaltUiApi::class)
@Composable
private fun SleepTimerSheet(controller: PlayerController, onDismiss: () -> Unit) {
    val timerActive = controller.sleepTimerEndsAt > 0L
    // 未计时时默认 30 分钟
    var minutes by remember { mutableFloatStateOf(30f) }
    var extend by remember { mutableStateOf(false) }
    // 计时中每秒刷新剩余时间
    var now by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(controller.sleepTimerEndsAt) {
        while (controller.sleepTimerEndsAt > 0L) {
            now = SystemClock.elapsedRealtime()
            delay(1000L)
        }
    }

    AppBottomSheetList(title = "定时停止", onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 4.dp, bottom = 8.dp)
        ) {
            if (timerActive) {
                // 计时中：滑块锁住，换成按设定总时长收束的剩余时间进度条
                val remaining = (controller.sleepTimerEndsAt - now).coerceAtLeast(0L)
                val total = controller.sleepTimerTotalMs.coerceAtLeast(1L)
                Text(
                    text = "剩余 ${formatRemaining(remaining)}",
                    fontSize = 14.sp,
                    color = SaltTheme.colors.subText
                )
                TimerProgressBar(fraction = remaining.toFloat() / total)
            } else {
                Text(
                    text = "${minutes.roundToInt()} 分钟后停止播放",
                    fontSize = 14.sp,
                    color = SaltTheme.colors.subText
                )
                TimerSlider(
                    value = minutes,
                    onValueChange = { minutes = it },
                    valueRange = 1f..120f
                )
            }
        }
        if (timerActive) {
            AppBottomSheetItem(onClick = {
                controller.cancelSleepTimer()
                onDismiss()
            }) {
                Text(
                    text = "取消计时",
                    fontSize = 15.sp,
                    color = Color(0xFFE57373)
                )
            }
        } else {
            ItemSwitcher(
                state = extend,
                onChange = { extend = it },
                text = "延长到整首歌播完",
                sub = "时间到时如果还在播，等当前这首放完再停止"
            )
            // 直接点击生效、不关闭面板，滑块立刻锁定为剩余时间进度条
            SheetActionRow(
                text = "开始计时",
                color = SaltTheme.colors.highlight
            ) {
                controller.setSleepTimer(minutes.roundToInt(), extend)
            }
        }
    }
}

/** 只有点击、不带收起动画的面板行（用于「开始计时」这种不关闭面板的操作） */
@Composable
private fun SheetActionRow(text: String, color: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = text, fontSize = 15.sp, color = color)
    }
}

/** 剩余时间转成 mm:ss；超过一小时显示 hh:mm:ss */
private fun formatRemaining(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

/** 只读的剩余时间进度条 */
@Composable
private fun TimerProgressBar(fraction: Float) {
    val trackColor = SaltTheme.colors.stroke
    val activeColor = SaltTheme.colors.highlight
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp)
    ) {
        val centerY = size.height / 2f
        val trackHeight = 4.dp.toPx()
        val fill = fraction.coerceIn(0f, 1f)
        drawLine(
            color = trackColor,
            start = Offset(0f, centerY),
            end = Offset(size.width, centerY),
            strokeWidth = trackHeight,
            cap = StrokeCap.Round
        )
        if (fill > 0f) {
            drawLine(
                color = activeColor,
                start = Offset(0f, centerY),
                end = Offset(size.width * fill, centerY),
                strokeWidth = trackHeight,
                cap = StrokeCap.Round
            )
        }
    }
}

/** 定时停止用的分钟滑块：整分钟吸附，点按 / 拖动都能改 */
@Composable
private fun TimerSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>
) {
    val span = valueRange.endInclusive - valueRange.start
    fun quantize(positionX: Float, width: Float): Float {
        if (width <= 0f) return value
        val fraction = (positionX / width).coerceIn(0f, 1f)
        return (valueRange.start + fraction * span).roundToInt().toFloat()
    }
    val trackColor = SaltTheme.colors.stroke
    val activeColor = SaltTheme.colors.highlight
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp)
            .pointerInput(valueRange) {
                detectTapGestures { offset ->
                    onValueChange(quantize(offset.x, size.width.toFloat()))
                }
            }
            .pointerInput(valueRange) {
                detectDragGestures(
                    onDragStart = { offset ->
                        onValueChange(quantize(offset.x, size.width.toFloat()))
                    },
                    onDrag = { change, _ ->
                        onValueChange(quantize(change.position.x, size.width.toFloat()))
                    }
                )
            }
    ) {
        val centerY = size.height / 2f
        val trackHeight = 4.dp.toPx()
        val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
        val thumbX = size.width * fraction
        drawLine(
            color = trackColor,
            start = Offset(0f, centerY),
            end = Offset(size.width, centerY),
            strokeWidth = trackHeight,
            cap = StrokeCap.Round
        )
        drawLine(
            color = activeColor,
            start = Offset(0f, centerY),
            end = Offset(thumbX, centerY),
            strokeWidth = trackHeight,
            cap = StrokeCap.Round
        )
        drawCircle(color = activeColor, radius = 8.dp.toPx(), center = Offset(thumbX, centerY))
    }
}

/** 打开系统音效 / 均衡器面板，没有面板时退回系统声音设置 */
private fun openSystemEqualizer(context: Context, controller: PlayerController) {
    val panel = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
        putExtra(AudioEffect.EXTRA_AUDIO_SESSION, controller.audioSessionId)
        putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
    }
    if (runCatching { context.startActivity(panel) }.isSuccess) return
    val fallback = runCatching {
        context.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS))
    }.isSuccess
    if (!fallback) {
        Toast.makeText(context, "系统没有提供均衡器界面", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun PlayerIconButton(
    glyph: Glyph,
    size: Dp,
    tint: Color = Color.White,
    // true 时使用与媒体库列表一致的按压波浪；其余按钮不显示任何按压反馈
    wave: Boolean = false,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(size + 24.dp)
            .clip(CircleShape)
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = interaction,
                        indication = null,
                        enabled = enabled,
                        onLongClick = onLongClick,
                        onClick = onClick
                    )
                } else {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = null,
                        enabled = enabled,
                        onClick = onClick
                    )
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        if (wave) {
            PressRipple(
                interactionSource = interaction,
                // 透明度 90%，即只保留 10% 的黑色
                color = Color.Black.copy(alpha = 0.10f),
                haloColor = Color.Black.copy(alpha = 0.5f),
                fromCenter = true,
                quickFadeMs = 300,
                fullFadeMs = 450,
                modifier = Modifier.matchParentSize()
            )
        }
        GlyphIcon(glyph = glyph, color = tint, modifier = Modifier.size(size))
    }
}

@Composable
private fun SeekBar(
    position: Long,
    duration: Long,
    onSeek: (Long) -> Unit,
    enabled: Boolean = true
) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val baseFraction = if (duration > 0L) {
        (position.toFloat() / duration).coerceIn(0f, 1f)
    } else {
        0f
    }
    val fraction = dragFraction ?: baseFraction

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(26.dp)
            .then(
                if (enabled) {
                    Modifier
                        .pointerInput(duration) {
                            detectTapGestures { offset ->
                                if (duration > 0L && size.width > 0) {
                                    val value = (offset.x / size.width).coerceIn(0f, 1f)
                                    onSeek((value * duration).toLong())
                                }
                            }
                        }
                        .pointerInput(duration) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    if (duration > 0L && size.width > 0) {
                                        dragFraction = (offset.x / size.width).coerceIn(0f, 1f)
                                    }
                                },
                                onDragEnd = {
                                    val value = dragFraction
                                    dragFraction = null
                                    if (value != null && duration > 0L) {
                                        onSeek((value * duration).toLong())
                                    }
                                },
                                onDragCancel = { dragFraction = null }
                            ) { change, _ ->
                                if (duration > 0L && size.width > 0) {
                                    dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                                }
                            }
                        }
                } else {
                    Modifier
                }
            )
    ) {
        val dotRadius = 3.5.dp.toPx()
        val lineWidth = 2.dp.toPx()
        val startX = dotRadius
        val endX = size.width - dotRadius
        val centerY = size.height / 2f
        drawLine(
            color = Color.White.copy(alpha = 0.2f),
            start = Offset(startX, centerY),
            end = Offset(endX, centerY),
            strokeWidth = lineWidth,
            cap = StrokeCap.Round
        )
        val currentX = startX + (endX - startX) * fraction
        drawLine(
            color = Color.White.copy(alpha = 0.92f),
            start = Offset(startX, centerY),
            end = Offset(currentX, centerY),
            strokeWidth = lineWidth,
            cap = StrokeCap.Round
        )
        drawCircle(
            color = Color.White,
            radius = dotRadius,
            center = Offset(currentX, centerY)
        )
    }
}
