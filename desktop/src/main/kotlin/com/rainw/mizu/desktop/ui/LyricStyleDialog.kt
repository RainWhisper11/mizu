@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.mizu.desktop.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.moriafly.salt.ui.ItemSwitcher
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import java.util.Locale
import kotlin.math.roundToLong

/**
 * 歌词样式设置弹窗：从播放页歌词来源「词 …」进入，
 * 内容与安卓端歌词样式页一致，改动立即生效并长期保存。
 */
@Composable
fun LyricStyleDialog(onDismiss: () -> Unit) {
    val style = LyricStyleHolder.style
    var confirmReset by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(520.dp)
                .heightIn(max = 700.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "歌词样式",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                GlyphButton(
                    glyph = Glyph.Close,
                    onClick = onDismiss,
                    size = 36.dp,
                    iconSize = 18.dp,
                    tint = SaltTheme.colors.subText
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(SaltTheme.colors.stroke)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 16.dp)
            ) {
                StyleSectionTitle("歌词")
                StyleSlider("高亮字号", style.highlightSize, 12f, 40f, 0.5f, "sp") {
                    LyricStyleHolder.update(style.copy(highlightSize = it))
                }
                StyleSlider("普通字号", style.normalSize, 10f, 34f, 0.5f, "sp") {
                    LyricStyleHolder.update(style.copy(normalSize = it))
                }
                StyleSlider("译文字号", style.translationSize, 8f, 24f, 0.5f, "sp") {
                    LyricStyleHolder.update(style.copy(translationSize = it))
                }

                StyleSectionTitle("间距")
                StyleSlider("左右边距", style.sidePadding, 0f, 64f, 1f, "dp") {
                    LyricStyleHolder.update(style.copy(sidePadding = it))
                }
                StyleSlider("行间距", style.lineSpacing, 0f, 30f, 0.5f, "dp") {
                    LyricStyleHolder.update(style.copy(lineSpacing = it))
                }
                StyleSlider("行间距（横屏）", style.landscapeLineSpacing, 0f, 30f, 0.5f, "dp") {
                    LyricStyleHolder.update(style.copy(landscapeLineSpacing = it))
                }
                StyleSlider("行间距（日文）", style.japaneseGap, 0f, 30f, 0.5f, "dp") {
                    LyricStyleHolder.update(LyricStyleHolder.style.copy(japaneseGap = it))
                }
                StyleSlider("译文间距", style.translationGap, 0f, 24f, 0.5f, "dp") {
                    LyricStyleHolder.update(style.copy(translationGap = it))
                }

                StyleSectionTitle("振假名")
                StyleSlider("假名大小", style.rubySize, 0f, 26f, 0.5f, "sp") {
                    LyricStyleHolder.update(LyricStyleHolder.style.copy(rubySize = it))
                }
                StyleSlider("假名与原文间距", style.rubyGap, -20f, 12f, 0.5f, "dp") {
                    LyricStyleHolder.update(LyricStyleHolder.style.copy(rubyGap = it))
                }
                StyleSlider("假名间距（换行后）", style.rubyGapWrap, -20f, 12f, 0.5f, "dp") {
                    LyricStyleHolder.update(LyricStyleHolder.style.copy(rubyGapWrap = it))
                }
                StyleSlider("假名换行间距", style.rubyLineSpacing, 0f, 30f, 0.5f, "dp") {
                    LyricStyleHolder.update(LyricStyleHolder.style.copy(rubyLineSpacing = it))
                }

                StyleSectionTitle("动画")
                StyleSlider("提前过渡", style.leadMs.toFloat(), 0f, 800f, 10f, "ms", decimals = 0) {
                    LyricStyleHolder.update(style.copy(leadMs = it.roundToLong()))
                }

                StyleSectionTitle("控件")
                StyleSlider("播放控制键与功能栏", PlayerLayoutHolder.controlGapDp, -40f, 40f, 0.5f, "dp") {
                    PlayerLayoutHolder.controlGapDp = it
                }
                StyleSlider("播放控制键与进度条", PlayerLayoutHolder.progressGapDp, -40f, 40f, 0.5f, "dp") {
                    PlayerLayoutHolder.progressGapDp = it
                }
                Spacer(modifier = Modifier.height(12.dp))
                ItemSwitcher(
                    state = style.pressWave,
                    onChange = { on ->
                        LyricStyleHolder.update(LyricStyleHolder.style.copy(pressWave = on))
                    },
                    text = "按压动画"
                )
                Spacer(modifier = Modifier.height(12.dp))
                ResetDefaultsButton(onClick = { confirmReset = true })
            }
        }
    }

    if (confirmReset) {
        ConfirmDialog(
            title = "恢复默认设置",
            message = "确定要把歌词样式恢复为默认值吗？",
            onConfirm = {
                LyricStyleHolder.update(LyricStyle())
                PlayerLayoutHolder.controlGapDp = 6f
                PlayerLayoutHolder.progressGapDp = -6f
                confirmReset = false
            },
            onDismiss = { confirmReset = false }
        )
    }
}

/** 分类标题：与设置页保持同一内边距 */
@Composable
private fun StyleSectionTitle(text: String) {
    Text(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(top = 16.dp, bottom = 2.dp),
        color = SaltTheme.colors.subText,
        fontSize = 13.sp
    )
}

@Composable
private fun StyleSlider(
    label: String,
    value: Float,
    min: Float,
    max: Float,
    step: Float,
    unit: String,
    decimals: Int = 1,
    onChange: (Float) -> Unit
) {
    fun quantize(raw: Float): Float {
        val clamped = raw.coerceIn(min, max)
        if (step <= 0f) return clamped
        return ((clamped / step).roundToLong() * step).coerceIn(min, max)
    }

    val fraction = ((value - min) / (max - min)).coerceIn(0f, 1f)
    Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = label, fontSize = 14.sp)
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "${String.format(Locale.US, "%.${decimals}f", value)}$unit",
                color = SaltTheme.colors.subText,
                fontSize = 12.sp
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        DragSlider(
            value = fraction,
            onValueChange = { ratio ->
                onChange(quantize(min + (max - min) * ratio))
            },
            modifier = Modifier.fillMaxWidth(),
            thumbRadius = 5.dp,
            trackHeight = 2.dp
        )
    }
}

/** 恢复默认按钮：全宽圆角，悬停 / 按下时底色渐深 */
@Composable
private fun ResetDefaultsButton(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val background by animateColorAsState(
        targetValue = when {
            pressed -> SaltTheme.colors.stroke
            hovered -> SaltTheme.colors.stroke.copy(alpha = 0.65f)
            else -> SaltTheme.colors.subBackground
        },
        animationSpec = tween(HoverFadeMs),
        label = "resetBackground"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .height(48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(background)
            .hoverable(interactionSource = interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "恢复默认设置",
            color = SaltTheme.colors.highlight,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
    }
}
