package com.rainw.saltui.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.PlayerController

/** 底栏歌词切换动画时长与曲线（与播放页歌词滚动保持一致） */
private data class MiniLyricState(val text: String, val japanese: Boolean)

private const val LyricSwitchMs = 450
private val LyricSwitchEasing = CubicBezierEasing(0.42f, 0f, 0.2f, 1f)

data class MiniMetrics(
    val barTop: Float = 0f,
    val cover: Rect = Rect.Zero,
    val title: Rect = Rect.Zero,
    val subtitle: Rect = Rect.Zero
)

@Composable
fun MiniPlayerBar(
    controller: PlayerController,
    onOpen: () -> Unit,
    onDragUp: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    onMetrics: (MiniMetrics) -> Unit,
    alpha: Float = 1f,
    // 右侧横三点：打开当前播放歌曲的操作菜单
    onMore: () -> Unit = {}
) {
    val song = controller.current
    val art = song?.let { rememberAlbumArt(it) }
    val duration = controller.durationMs.takeIf { it > 0 } ?: (song?.durationMs ?: 0L)
    val fraction = if (duration > 0) {
        (controller.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    } else {
        0f
    }
    // 与播放页共用同一个"提前过渡"时长，切行时机保持一致
    val lyricLine = controller.currentLyric(LyricStyleHolder.style.leadMs)
    val subtitle = lyricLine?.text
        ?: song?.artist ?: "点击列表中选择歌曲"
    val subtitleJapanese = lyricLine != null &&
        isJapaneseLyric(lyricLine.text, !lyricLine.translation.isNullOrBlank())
    val subtitleState = MiniLyricState(subtitle, subtitleJapanese)

    // 浅色主题下底栏用更亮的 #F9F9F9，与 #F3F3F3 页面背景形成层次
    val lightTheme = SaltTheme.colors.background.luminance() > 0.5f
    val barColor = if (lightTheme) Color(0xFFF9F9F9) else SaltTheme.colors.subBackground

    var barTop by remember { mutableFloatStateOf(0f) }
    var coverRect by remember { mutableStateOf(Rect.Zero) }
    var titleRect by remember { mutableStateOf(Rect.Zero) }
    var subtitleRect by remember { mutableStateOf(Rect.Zero) }

    LaunchedEffect(barTop, coverRect, titleRect, subtitleRect) {
        if (barTop > 0f && coverRect.width > 0f && titleRect.width > 0f) {
            onMetrics(
                MiniMetrics(
                    barTop = barTop,
                    cover = coverRect,
                    title = titleRect,
                    subtitle = subtitleRect
                )
            )
        }
    }

    // 没有在播歌曲时底栏只做展示：上滑、展开、按键全部无响应，避免拖一下底栏就消失
    val hasSong = song != null
    val baseModifier = Modifier
        .fillMaxWidth()
        .graphicsLayer { this.alpha = alpha }
        .background(barColor)
        .navigationBarsPadding()
        .onGloballyPositioned { barTop = it.positionInRoot().y }
    Column(
        modifier = if (hasSong) {
            baseModifier
                .draggable(
                    state = rememberDraggableState { delta -> onDragUp(delta) },
                    orientation = Orientation.Vertical,
                    onDragStopped = { velocity -> onDragEnd(velocity) }
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpen
                )
        } else {
            baseModifier
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(SaltTheme.colors.stroke)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(SaltTheme.colors.highlight)
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.onGloballyPositioned { coverRect = it.boundsInRoot() }) {
                AlbumCover(art = art, size = 42.dp)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        controller.loading -> "正在加载..."
                        song != null -> song.title
                        else -> "未在播放"
                    },
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.onGloballyPositioned { titleRect = it.boundsInRoot() }
                )
                // 歌词切行：新行自下上滑淡入、旧行继续上滑淡出，曲线与播放页歌词一致
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(16.dp)
                        .onGloballyPositioned { subtitleRect = it.boundsInRoot() },
                    contentAlignment = Alignment.CenterStart
                ) {
                    AnimatedContent(
                        targetState = subtitleState,
                        transitionSpec = {
                            (
                                slideInVertically(
                                    animationSpec = tween(LyricSwitchMs, easing = LyricSwitchEasing)
                                ) { height -> height } +
                                    fadeIn(tween(LyricSwitchMs / 2))
                                ) togetherWith (
                                slideOutVertically(
                                    animationSpec = tween(LyricSwitchMs, easing = LyricSwitchEasing)
                                ) { height -> -height } +
                                    fadeOut(tween(LyricSwitchMs / 2))
                                )
                        },
                        label = "miniLyric"
                    ) { entry ->
                        Text(
                            text = entry.text,
                            color = SaltTheme.colors.subText,
                            fontSize = 12.sp,
                            style = SaltTheme.textStyles.main.asJapaneseLyric(entry.japanese),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            GlyphButton(
                glyph = if (controller.isPlaying) Glyph.Pause else Glyph.Play,
                onClick = { if (hasSong) controller.toggle() },
                indication = null
            )
            GlyphButton(
                glyph = Glyph.More,
                onClick = { if (hasSong) onMore() },
                indication = null
            )
        }
    }
}
