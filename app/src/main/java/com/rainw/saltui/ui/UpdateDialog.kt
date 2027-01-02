package com.rainw.saltui.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.UpdateInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * 更新提示弹窗：底部菜单式。
 * 标题带版本与提交号，正文是 Gitee 上填写的发行版说明。
 * 下载中更新键变灰并显示百分比，弹窗随时可以关掉，下载继续。
 */
@Composable
fun UpdateDialog(
    info: UpdateInfo,
    progress: Int,
    downloading: Boolean,
    onDismiss: () -> Unit,
    onUpdate: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    // 与底部菜单一致：从底部滑入、关闭时整块滑出屏幕后再真正移除
    val slide by animateFloatAsState(
        targetValue = if (entered && !closing) 1f else 0f,
        animationSpec = tween(320, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)),
        label = "updateDialogSlide"
    )
    val alpha by animateFloatAsState(
        targetValue = if (entered && !closing) 1f else 0f,
        animationSpec = tween(180),
        label = "updateDialogAlpha"
    )
    var panelHeight by remember { mutableIntStateOf(0) }
    val dismissWithAnimation: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                delay(320)
                onDismiss()
            }
        }
    }
    AppBottomSheet(onDismissRequest = dismissWithAnimation, closing = closing) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { panelHeight = it.height }
                .graphicsLayer {
                    this.alpha = alpha
                    translationY = (1f - slide) * panelHeight
                }
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(SaltTheme.colors.popup)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp)
        ) {
            Text(
                text = "发现新版本（${info.tagName}·${info.commitShort}）",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
            val publishText = remember(info.publishedAt) { formatPublishTime(info.publishedAt) }
            if (publishText.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "发布于 $publishText",
                    color = SaltTheme.colors.subText,
                    fontSize = 12.sp
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            // 更新日志视口：16.5 行高，内容超出需要滚动时底部刚好露出半行作为提示
            val logLineHeight = 21.sp
            val logMaxHeight = with(LocalDensity.current) { (logLineHeight * 16.5f).toDp() }
            Text(
                text = info.body.ifBlank { "本次更新没有填写说明" },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = logMaxHeight)
                    .verticalScroll(rememberScrollState()),
                color = SaltTheme.colors.subText,
                fontSize = 14.sp,
                lineHeight = logLineHeight
            )
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val cancelInteraction = remember { MutableInteractionSource() }
                val cancelPressed by cancelInteraction.collectIsPressedAsState()
                val cancelPressAlpha by animateFloatAsState(
                    targetValue = if (cancelPressed) 1f else 0f,
                    animationSpec = tween(110),
                    label = "updateCancelPress"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        // 亮色下 subBackground 和弹窗底色几乎一样，用文字色蒙一层保证分得清
                        .background(SaltTheme.colors.text.copy(alpha = 0.08f))
                        .background(
                            SaltTheme.colors.text.copy(alpha = 0.08f * cancelPressAlpha)
                        )
                        .clickable(
                            interactionSource = cancelInteraction,
                            indication = null,
                            onClick = dismissWithAnimation
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "取消",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                val updateInteraction = remember { MutableInteractionSource() }
                val updatePressed by updateInteraction.collectIsPressedAsState()
                val updatePressAlpha by animateFloatAsState(
                    targetValue = if (updatePressed) 1f else 0f,
                    animationSpec = tween(110),
                    label = "updateConfirmPress"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        // 下载中蒙一层灰，且不再响应点击，避免重复下载
                        .background(
                            if (downloading) {
                                SaltTheme.colors.highlight.copy(alpha = 0.35f)
                            } else {
                                SaltTheme.colors.highlight
                            }
                        )
                        .background(Color.White.copy(alpha = 0.18f * updatePressAlpha))
                        .clickable(
                            interactionSource = updateInteraction,
                            indication = null,
                            enabled = !downloading,
                            onClick = onUpdate
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (downloading) "${progress.coerceIn(0, 100)}%" else "更新",
                        color = if (downloading) SaltTheme.colors.subText else Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

/** 发布时间：两天内显示 今天 / 昨天 / 前天 + 时分秒，超过两天显示完整日期 + 时分 */
private fun formatPublishTime(raw: String): String {
    if (raw.isBlank()) return ""
    val time = runCatching {
        OffsetDateTime.parse(raw).atZoneSameInstant(ZoneId.systemDefault())
    }.getOrNull() ?: return ""
    val now = ZonedDateTime.now()
    val days = ChronoUnit.DAYS.between(time.toLocalDate(), now.toLocalDate())
    val timePart = time.format(DateTimeFormatter.ofPattern("HH:mm:ss"))
    return when {
        days <= 0L -> "今天 $timePart"
        days == 1L -> "昨天 $timePart"
        days == 2L -> "前天 $timePart"
        else -> time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    }
}
