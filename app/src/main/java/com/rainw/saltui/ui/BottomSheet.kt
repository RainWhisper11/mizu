package com.rainw.saltui.ui

import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 松手后到浮层开始淡出的等待时长 */
private const val RELEASE_FADE_DELAY_MS = 50L

/** 浮层与选项淡出时长（两者同步完成） */
private const val SHEET_FADE_MS = 180

/** 面板从屏幕底部外滑入 / 滑出的时长与曲线 */
private const val SHEET_SLIDE_MS = 320
private val SheetSlideEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/** 宽屏（横屏 / 平板）下底部菜单的最大宽度，避免整条菜单横向铺满屏幕 */
private val BottomSheetMaxWidth = 480.dp

/** 宽屏下内容自适应的底部菜单最多占屏幕高度的比例，避免长列表把整屏高度占满 */
private const val BottomSheetWrapMaxHeightFraction = 0.72f

/** 让选项行能触发整块浮层淡出的回调，由 AppBottomSheetList 提供 */
private val LocalSheetFadeOut = compositionLocalOf<() -> Unit> { {} }

/**
 * 底部弹出的浮层容器。
 * 不依赖窗口 inset：对话框窗口本身铺满全屏（含底部导航栏区域），
 * 内容贴底显示，安全区留白由内容自己通过 navigationBarsPadding 处理。
 * 这样不会再出现部分 ROM 上窗口被系统顶到导航栏上方、底部露出一条空隙的问题。
 */
@Composable
fun AppBottomSheet(
    onDismissRequest: () -> Unit,
    // 收起动画进行中置 true：窗口不再拦截触摸，底下的列表可以继续滑动
    closing: Boolean = false,
    content: @Composable () -> Unit
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val view = LocalView.current
        // 遮罩自己画：窗口自带的遮罩没法单独淡出，收起时会一直黑到对话框消失
        var entered by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { entered = true }
        val dim by animateFloatAsState(
            targetValue = if (entered && !closing) 1f else 0f,
            animationSpec = tween(SHEET_FADE_MS),
            label = "sheetScrim"
        )
        LaunchedEffect(view, closing) {
            // 把对话框窗口强制铺满整块屏幕，并贴底对齐
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
            window.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            window.setGravity(Gravity.BOTTOM)
            // 遮罩改用内容层绘制，窗口自带遮罩关闭
            window.setDimAmount(0f)
            if (closing) {
                // 滑出动画期间放行触摸，用户可以直接滑动后面的媒体列表
                window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.32f * dim))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismissRequest
                ),
            contentAlignment = Alignment.BottomCenter
        ) {
            Box(
                modifier = Modifier
                    // 手机竖屏时仍贴满宽度；横屏 / 平板等宽屏下限制最大宽度并居中
                    .widthIn(max = BottomSheetMaxWidth)
                    .fillMaxWidth()
                    // 吞掉内容区域的点击，避免点菜单时把浮层关掉
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
            ) {
                content()
            }
        }
    }
}

/**
 * 带标题栏的底部菜单：标题下方一条分割线、整块高度锁定为屏幕 55%、底部留白，
 * 内容区自己滚动。排序方式、下载目录这类「标题 + 选项列表」的浮层都用它，样式保持一致。
 */
@Composable
fun AppBottomSheetList(
    title: String,
    onDismiss: () -> Unit,
    // true 时高度随选项数量变化（歌曲操作菜单用）；false 时锁定为屏幕 55%（排序、目录等菜单用）
    wrapContent: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    // 进场标记：首帧先放在屏幕底部外，再整块滑上来
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    // 0 = 完全在屏幕底部外，1 = 完全展开；收起时反向滑出屏幕
    val slide by animateFloatAsState(
        targetValue = if (entered && !closing) 1f else 0f,
        animationSpec = tween(SHEET_SLIDE_MS, easing = SheetSlideEasing),
        label = "sheetSlide"
    )
    // 进场淡入；收起时不淡出，靠整块滑出屏幕消失
    val alpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(SHEET_FADE_MS),
        label = "sheetAlpha"
    )
    // 面板实际高度：滑出时位移一整块面板的高度
    var panelHeight by remember { mutableIntStateOf(0) }
    // 与媒体列表一致的原生惯性滚动：滚动状态固定在菜单外层，不随项数/按压重组重建
    val scrollState = rememberScrollState()
    val configuration = LocalConfiguration.current
    // 自适应高度的菜单在横屏等较矮屏幕上同样不能占满整屏
    val wrapMaxHeight = minOf(
        520.dp,
        configuration.screenHeightDp.dp * BottomSheetWrapMaxHeightFraction
    )

    // 选项行选中时也调用它，好让菜单和按压高亮同步淡完
    fun startFadeOut() {
        closing = true
    }

    AppBottomSheet(
        onDismissRequest = {
            if (closing) return@AppBottomSheet
            closing = true
            scope.launch {
                delay(SHEET_SLIDE_MS.toLong())
                onDismiss()
            }
        },
        closing = closing
    ) {
        CompositionLocalProvider(LocalSheetFadeOut provides ::startFadeOut) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (wrapContent) {
                            Modifier.heightIn(max = wrapMaxHeight)
                        } else {
                            Modifier.fillMaxHeight(0.55f)
                        }
                    )
                    .onSizeChanged { panelHeight = it.height }
                    .graphicsLayer {
                        this.alpha = alpha
                        translationY = (1f - slide) * panelHeight
                    }
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .background(SaltTheme.colors.popup)
                    .navigationBarsPadding()
                    .padding(bottom = 10.dp)
            ) {
                Text(
                    text = title,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .height(1.dp)
                        .background(SaltTheme.colors.stroke)
                )
                Column(
                    modifier = Modifier
                        .then(if (wrapContent) Modifier else Modifier.weight(1f))
                        .verticalScroll(
                            state = scrollState,
                            flingBehavior = ScrollableDefaults.flingBehavior()
                        )
                        .padding(top = 12.dp),
                    content = content
                )
            }
        }
    }
}

/**
 * 底部菜单里的选项行：按压手感沿用媒体库列表（按下淡入），波浪换成整块背景色。
 * 选中后：松手等 50ms → 整块浮层和本行高亮同时淡出 → 两者淡完才执行 onClick。
 */
@Composable
fun AppBottomSheetItem(
    onClick: () -> Unit,
    // 淡出开始后等多久再执行动作：底部菜单要等面板滑出屏幕，居中弹窗自己还有淡出，给 0
    actionDelayMs: Long = SHEET_SLIDE_MS.toLong(),
    content: @Composable RowScope.() -> Unit
) {
    val scope = rememberCoroutineScope()
    val interaction = remember { MutableInteractionSource() }
    val fadeOutSheet = LocalSheetFadeOut.current
    // 亮/暗主题各用一个在浮层底色上有对比的填充色，和媒体库列表的波浪色一致
    val light = SaltTheme.colors.background.luminance() > 0.5f
    val fill = if (light) RippleColorLight else RippleColorDark
    // chosen：已选中，保持高亮；fadeStarted：50ms 到了，开始和浮层同步淡出
    var chosen by remember { mutableStateOf(false) }
    var fadeStarted by remember { mutableStateOf(false) }

    val pressed by interaction.collectIsPressedAsState()
    // 用状态驱动而不是在事件收集里跑动画：快速点击时按压事件可能晚于点击回调，
    // 直接动画会被跳过，导致点一下完全看不到背景色
    val pressAlpha by animateFloatAsState(
        targetValue = if (pressed || chosen) 1f else 0f,
        animationSpec = tween(110),
        label = "sheetItemPress"
    )
    val fadeAlpha by animateFloatAsState(
        targetValue = if (fadeStarted) 0f else 1f,
        animationSpec = tween(SHEET_FADE_MS),
        label = "sheetItemFade"
    )
    val shown = pressAlpha * fadeAlpha

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(fill.copy(alpha = shown))
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    if (chosen) return@clickable
                    chosen = true
                    scope.launch {
                        delay(RELEASE_FADE_DELAY_MS)
                        fadeStarted = true
                        fadeOutSheet()
                        // 等面板滑出屏幕（居中弹窗是等弹窗淡完）后再执行动作
                        delay(actionDelayMs)
                        onClick()
                    }
                }
            )
            .padding(horizontal = 10.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/**
 * 居中的选项弹窗：标题 + 标题下方分割线 + 选项行，
 * 按压动画、50ms 淡出延迟、选项与弹窗同步淡出，全部沿用底栏菜单那一套。
 * 用于「联网歌词优先源」「新建歌单」这类单选/多选入口。
 */
@Composable
fun AppOptionDialog(
    title: String,
    message: String? = null,
    options: List<Pair<String, String>>,
    selected: String? = null,
    onDismissRequest: () -> Unit,
    onPick: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    val progress by animateFloatAsState(
        targetValue = if (closing) 0f else 1f,
        animationSpec = tween(SHEET_FADE_MS),
        label = "optionDialogProgress"
    )

    fun startFadeOut() {
        if (closing) return
        closing = true
        scope.launch {
            delay(SHEET_FADE_MS.toLong())
            onDismissRequest()
        }
    }

    Dialog(
        onDismissRequest = { startFadeOut() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val view = LocalView.current
        LaunchedEffect(view) {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
            window.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            window.setDimAmount(0f)
        }
        // 遮罩和弹窗共用同一个 progress，关闭时同步淡出，不会先等弹窗动画结束再收遮罩
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.32f * progress))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { startFadeOut() }
                ),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 24.dp)
                    .widthIn(max = 340.dp)
                    .fillMaxWidth()
                    .graphicsLayer { alpha = progress }
                    .clip(RoundedCornerShape(20.dp))
                    .background(SaltTheme.colors.popup)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
                    .padding(vertical = 12.dp)
            ) {
                Text(
                    text = title,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .height(1.dp)
                        .background(SaltTheme.colors.stroke)
                )
                if (!message.isNullOrBlank()) {
                    Text(
                        text = message,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp),
                        color = SaltTheme.colors.subText,
                        fontSize = 13.sp
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                // 居中弹窗没有滑出动画：选中后自己负责「弹窗淡完 → 执行选择 → 关闭」，
                // 不能再让浮层的淡出逻辑提前关闭弹窗（会把还没执行的选择一起取消掉）
                CompositionLocalProvider(LocalSheetFadeOut provides {}) {
                    options.forEach { (value, label) ->
                        val picked = value == selected
                        AppBottomSheetItem(
                            actionDelayMs = 0L,
                            onClick = {
                                if (!closing) {
                                    closing = true
                                    scope.launch {
                                        delay(SHEET_FADE_MS.toLong())
                                        onPick(value)
                                        onDismissRequest()
                                    }
                                }
                            }
                        ) {
                            Text(
                                text = label,
                                color = if (picked) SaltTheme.colors.highlight else SaltTheme.colors.text,
                                fontSize = 15.sp
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }
}

/**
 * 通用居中弹窗容器：遮罩、淡入淡出与轻微缩放统一在这里处理，
 * 自定义内容弹窗（按键设置、提示等）直接复用，保证与选项弹窗动效一致。
 * content 收到 close 回调：传入关闭后的动作，动画结束后执行再真正关闭。
 */
@Composable
fun AppCenterDialog(
    onDismissRequest: () -> Unit,
    content: @Composable (close: (() -> Unit) -> Unit) -> Unit
) {
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    val progress by animateFloatAsState(
        targetValue = if (closing) 0f else 1f,
        animationSpec = tween(SHEET_FADE_MS),
        label = "centerDialogProgress"
    )
    val scale by animateFloatAsState(
        targetValue = if (closing) 0.94f else 1f,
        animationSpec = tween(200, easing = SheetSlideEasing),
        label = "centerDialogScale"
    )
    fun close(after: () -> Unit) {
        if (closing) return
        closing = true
        scope.launch {
            delay(SHEET_FADE_MS.toLong())
            after()
            onDismissRequest()
        }
    }
    Dialog(
        onDismissRequest = { close {} },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val view = LocalView.current
        LaunchedEffect(view) {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
            window.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            window.setDimAmount(0f)
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.32f * progress))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { close {} }
                ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 24.dp)
                    .widthIn(max = 340.dp)
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = progress
                        scaleX = scale
                        scaleY = scale
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
            ) {
                content(::close)
            }
        }
    }
}
