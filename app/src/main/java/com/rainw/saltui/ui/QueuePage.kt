package com.rainw.saltui.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import android.widget.Toast
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.NeteaseAccountStore
import com.rainw.saltui.data.NeteaseHeartbeat
import com.rainw.saltui.data.OnlinePrefs
import com.rainw.saltui.data.PlayMode
import com.rainw.saltui.data.PlayerController
import com.rainw.saltui.data.Song
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 队列行高，长按拖拽时按它换算目标位置 */
private val QueueRowHeight = 56.dp

/**
 * 播放队列页：位于播放页下方的独立页面。
 * 背景与播放页完全相同（流体背景由外层保持不动），这里只画上层内容。
 * 下滑返回播放页：手势交给外层统一处理（1:1 跟手），这里只负责把位移/结束事件传出去。
 */
@Composable
fun QueuePage(
    controller: PlayerController,
    onDragStarted: () -> Unit,
    onVerticalDrag: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val queue = controller.queue
    val current = controller.current ?: return
    val currentIndex = queue.indexOfFirst { it.key == current.key }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = currentIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
    )
    val rowHeightPx = with(LocalDensity.current) { QueueRowHeight.toPx() }
    val art = rememberAlbumArt(current, 96)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 设置里关闭「心动模式」后隐藏队列下方的心动模式键
    val heartbeatEnabled = OnlinePrefs.heartbeatEnabled(context)
    LaunchedEffect(heartbeatEnabled) {
        if (!heartbeatEnabled && controller.heartbeatMode) controller.useHeartbeatMode(false)
    }
    // 心动模式：拉取中 / 未登录提示
    var heartbeatLoading by remember { mutableStateOf(false) }
    var loginHint by remember { mutableStateOf(false) }
    var showHeartbeatInfo by remember { mutableStateOf(false) }

    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var dragPointerY by remember { mutableFloatStateOf(0f) }
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val hotZonePx = with(density) { 72.dp.toPx() }
    val maxAutoScrollSpeed = with(density) { 680.dp.toPx() }

    // 拖到列表上下边缘时自动滚动；上下对称、限速，按实际滚动量补偿拖动位移
    LaunchedEffect(dragIndex) {
        if (dragIndex < 0) return@LaunchedEffect
        autoScrollForDrag(
            listState = listState,
            pointerYProvider = { dragPointerY },
            hotZonePx = hotZonePx,
            maxSpeedPxPerSec = maxAutoScrollSpeed
        ) { actual -> dragOffset += actual }
    }

    // 拖动位移钳在视口内：排序目标与浮动行显示都用它，手指拖出列表时目标停在边界
    val clampedDragOffset by remember {
        derivedStateOf {
            if (dragIndex < 0) {
                0f
            } else {
                clampDragTranslation(listState, dragIndex, rowHeightPx, dragOffset)
            }
        }
    }

    // 列表滚到最顶后继续下滑：把剩余位移交给页面手势，并自行统计速度用于松手判断
    var nestedActive by remember { mutableStateOf(false) }
    var nestedStartNs by remember { mutableLongStateOf(0L) }
    var nestedTotal by remember { mutableFloatStateOf(0f) }
    // 手指是否仍按在屏幕上：惯性滚动到顶时列表直接停住，只有手指拖动才允许带动页面
    var fingerDown by remember { mutableStateOf(false) }
    // 页面已经处于半切换状态：整个手势只控制页面，列表不再滚动，往回滑也能把页面推回去
    var pageDragging by remember { mutableStateOf(false) }

    val nestedConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                // 正在拖动队列行排序：绝不让列表到底后的剩余手势带动返回歌词页
                if (dragIndex >= 0) return if (available.y != 0f) Offset(0f, available.y) else Offset.Zero
                if (!fingerDown || !pageDragging) return Offset.Zero
                if (available.y != 0f) {
                    nestedTotal += available.y
                    onVerticalDrag(available.y)
                }
                // 全部消费，列表保持不动
                return available
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (dragIndex >= 0) return if (available.y > 0f) Offset(0f, available.y) else Offset.Zero
                if (available.y <= 0.5f || !fingerDown) return Offset.Zero
                if (!nestedActive) {
                    nestedActive = true
                    pageDragging = true
                    nestedStartNs = System.nanoTime()
                    nestedTotal = 0f
                    onDragStarted()
                }
                nestedTotal += available.y
                onVerticalDrag(available.y)
                return Offset(0f, available.y)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(nestedConnection)
            .draggable(
                enabled = dragIndex < 0,
                state = rememberDraggableState { delta ->
                    // 双向跟手：往回滑时把页面推回队列页（外层会按 0..1 截断）
                    if (delta != 0f) onVerticalDrag(delta)
                },
                orientation = Orientation.Vertical,
                onDragStarted = { onDragStarted() },
                onDragStopped = { velocity -> onDragEnd(velocity) }
            )
            // 列表滚动带过来的拖拽没有 draggable 的结束回调，这里补一个手势结束检测
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    fingerDown = true
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) {
                            fingerDown = false
                            pageDragging = false
                            if (nestedActive) {
                                val seconds = ((System.nanoTime() - nestedStartNs) / 1_000_000_000f)
                                    .coerceAtLeast(0.001f)
                                onDragEnd(nestedTotal / seconds)
                                nestedActive = false
                            }
                            break
                        }
                    }
                }
            }
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
    ) {
        Spacer(modifier = Modifier.height(16.dp))
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                text = "此处向下轻扫以返回播放界面",
                color = Color.White.copy(alpha = 0.42f),
                fontSize = 12.sp
            )
        }
        Spacer(modifier = Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            AlbumCover(art = art, size = 42.dp, corner = 6.dp)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = current.title,
                    color = Color.White,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = current.artist,
                    color = Color.White.copy(alpha = 0.5f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${(currentIndex + 1).coerceAtLeast(0)} / ${queue.size}",
                color = Color.White.copy(alpha = 0.45f),
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "播放队列",
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "清除",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 13.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { controller.clearQueue() }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        // 标题下方的淡分割线，宽度与歌曲项目一致
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Color.White.copy(alpha = 0.12f))
        )
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clipToBounds()
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            dragPointerY = down.position.y
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                dragPointerY = change.position.y
                                if (!change.pressed) break
                            }
                        }
                    }
            ) {
                items(
                    count = queue.size,
                    key = { index -> "${index}_${queue[index].key}" }
                ) { index ->
                    val song = queue[index]
                    // 拖动过程中：经过的其它行实时让位（带过渡动画），像桌面图标排序那样跟手
                    val targetIndex = if (dragIndex >= 0) {
                        (dragIndex + (clampedDragOffset / rowHeightPx).roundToInt())
                            .coerceIn(0, queue.lastIndex)
                    } else {
                        -1
                    }
                    val shiftTarget = when {
                        dragIndex < 0 || index == dragIndex -> 0f
                        dragIndex < targetIndex && index in (dragIndex + 1)..targetIndex -> -rowHeightPx
                        targetIndex < dragIndex && index in targetIndex until dragIndex -> rowHeightPx
                        else -> 0f
                    }
                    val shift by animateFloatAsState(
                        targetValue = shiftTarget,
                        animationSpec = tween(160),
                        label = "queueShift$index"
                    )
                    QueueRow(
                        song = song,
                        current = song.key == current.key,
                        modifier = Modifier
                            .zIndex(if (dragIndex == index) 1f else 0f)
                            .graphicsLayer {
                                // 被拖行原位隐藏，由列表上方浮动的视觉副本显示
                                if (dragIndex == index) alpha = 0f else translationY = shift
                            },
                        onDragStart = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            dragIndex = index
                            dragOffset = 0f
                        },
                        onDrag = { dragOffset += it },
                        onDragEnd = {
                            if (dragIndex >= 0) {
                                val target = (dragIndex + (clampedDragOffset / rowHeightPx).roundToInt())
                                    .coerceIn(0, queue.lastIndex)
                                controller.moveInQueue(dragIndex, target)
                            }
                            dragIndex = -1
                            dragOffset = 0f
                        },
                        onClick = { controller.playFromQueue(song) },
                        onRemove = { controller.removeFromQueue(song) }
                    )
                }
            }
            // 浮动拖动行：独立于 LazyColumn 渲染，列表滚多远都不会被回收而消失；
            // 显示位置 = 行布局位置 + 钳制后的拖动位移，拖出列表时停在列表边界
            val dragSong = queue.getOrNull(dragIndex)
            val dragItemOffset = if (dragIndex >= 0) {
                lazyItemViewportOffset(listState, dragIndex, rowHeightPx)
            } else {
                null
            }
            if (dragSong != null && dragItemOffset != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset { IntOffset(0, (dragItemOffset + clampedDragOffset).roundToInt()) }
                        .fillMaxWidth()
                ) {
                    QueueRow(
                        song = dragSong,
                        current = dragSong.key == current.key,
                        visualOnly = true
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (controller.heartbeatMode) {
                // 心动模式中：播放顺序键让位给说明入口
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White.copy(alpha = 0.10f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { showHeartbeatInfo = true }
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlyphIcon(
                        glyph = Glyph.InfoCircle,
                        color = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White.copy(alpha = 0.10f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { controller.cyclePlayMode() }
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlyphIcon(
                        glyph = when (controller.playMode) {
                            PlayMode.ListRepeat -> Glyph.Repeat
                            PlayMode.RepeatOne -> Glyph.RepeatOne
                            PlayMode.Shuffle -> Glyph.Shuffle
                        },
                        color = if (controller.playMode == PlayMode.ListRepeat) {
                            Color.White.copy(alpha = 0.7f)
                        } else {
                            Color.White
                        },
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = controller.playMode.label,
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 12.sp
                    )
                }
            }
            Spacer(modifier = Modifier.weight(1f))
            if (heartbeatEnabled) {
                // 心动模式：用网易云账号拿一组推荐歌曲，直接替换当前播放队列
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White.copy(alpha = 0.10f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (heartbeatLoading) return@clickable
                            if (!NeteaseAccountStore.isLoggedIn(context)) {
                                loginHint = true
                            } else {
                                scope.launch {
                                    heartbeatLoading = true
                                    runCatching {
                                        NeteaseHeartbeat.fetch(
                                            context = context,
                                            seed = controller.current,
                                            excludeKeys = controller.queue.map { it.key }.toSet()
                                        )
                                    }
                                        .onSuccess { songs ->
                                            // 当前这首留在队列最前，从下一首开始才是推荐
                                            controller.replaceQueueKeepingCurrent(songs)
                                            // 进入心动模式：队列快播完时自动续拉
                                            controller.useHeartbeatMode(true)
                                            Toast.makeText(context, "心动模式已开启", Toast.LENGTH_SHORT)
                                                .show()
                                        }
                                        .onFailure {
                                            Toast.makeText(
                                                context,
                                                it.message ?: "心动模式加载失败",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    heartbeatLoading = false
                                }
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlyphIcon(
                        // 心动模式关闭时空心，开启后实心
                        glyph = if (controller.heartbeatMode) Glyph.Heart else Glyph.HeartBorder,
                        color = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (heartbeatLoading) "心动模式…" else "心动模式",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 12.sp
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
    }

    if (loginHint) {
        Dialog(onDismissRequest = { loginHint = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(SaltTheme.colors.popup)
                    .padding(20.dp)
            ) {
                Text(
                    text = "心动模式",
                    color = SaltTheme.colors.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "要先在设置里登录网易云账号哦",
                    color = SaltTheme.colors.subText,
                    fontSize = 14.sp
                )
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    DialogActionButton(
                        text = "知道了",
                        color = SaltTheme.colors.highlight,
                        fontWeight = FontWeight.Medium,
                        onClick = { loginHint = false }
                    )
                }
            }
        }
    }

    if (showHeartbeatInfo) {
        Dialog(onDismissRequest = { showHeartbeatInfo = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(SaltTheme.colors.popup)
                    .padding(20.dp)
            ) {
                Text(
                    text = "心动模式",
                    color = SaltTheme.colors.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "数据来源于网易云和当前登录的账号。队列到达末尾后会自动获取后续队列。" +
                        "由于种子不同，和官方客户端内的推荐可能会有些差异。",
                    color = SaltTheme.colors.subText,
                    fontSize = 14.sp
                )
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    DialogActionButton(
                        text = "知道了",
                        color = SaltTheme.colors.highlight,
                        fontWeight = FontWeight.Medium,
                        onClick = { showHeartbeatInfo = false }
                    )
                }
            }
        }
    }
}

@Composable
private fun QueueRow(
    song: Song,
    current: Boolean,
    modifier: Modifier = Modifier,
    visualOnly: Boolean = false,
    onDragStart: () -> Unit = {},
    onDrag: (Float) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onClick: () -> Unit = {},
    onRemove: () -> Unit = {}
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(QueueRowHeight)
            .clip(RoundedCornerShape(10.dp))
            .then(
                if (visualOnly) {
                    Modifier
                } else {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = null,
                        onClick = onClick
                    )
                }
            )
            .then(
                if (visualOnly) {
                    Modifier
                } else {
                    Modifier.pointerInput(song.key) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { onDragStart() },
                            onDrag = { change, amount ->
                                change.consume()
                                onDrag(amount.y)
                            },
                            onDragEnd = { onDragEnd() },
                            onDragCancel = { onDragEnd() }
                        )
                    }
                }
            )
    ) {
        // 选中标识（透明白色）与按压波浪（透明黑色）：同尺寸同圆角、比行高略矮，二者可以叠加
        Box(
            modifier = Modifier
                .matchParentSize()
                .padding(vertical = 2.dp)
                .clip(RoundedCornerShape(10.dp))
        ) {
            if (current) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(Color.White.copy(alpha = 0.10f))
                )
            }
            if (!visualOnly) {
                PressRipple(
                    interactionSource = interaction,
                    color = Color.Black.copy(alpha = 0.16f),
                    haloColor = Color.Black.copy(alpha = 0.28f),
                    quickFadeMs = 320,
                    fullFadeMs = 480,
                    modifier = Modifier.matchParentSize()
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(QueueRowHeight)
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    color = Color.White,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = song.artist,
                    color = Color.White.copy(alpha = 0.45f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .then(
                        if (visualOnly) {
                            Modifier
                        } else {
                            Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onRemove
                            )
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(
                    glyph = Glyph.Remove,
                    color = Color.White.copy(alpha = if (visualOnly) 0.65f else 0.5f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
