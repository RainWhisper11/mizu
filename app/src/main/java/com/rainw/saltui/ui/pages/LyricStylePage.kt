package com.rainw.saltui.ui.pages

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.dialog.YesNoDialog
import com.rainw.saltui.ui.LyricStyle
import com.rainw.saltui.ui.LyricStyleHolder
import java.util.Locale
import kotlin.math.roundToLong

/**
 * 歌词样式设置页：改动立即生效并长期保存，底部提供恢复默认。
 * 标题与返回键由外层顶栏负责。
 */
@Composable
fun LyricStylePage() {
    val style = LyricStyleHolder.style
    var confirmReset by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        StyleSlider("高亮字号", style.highlightSize, 12f, 40f, 0.5f, "sp") {
            LyricStyleHolder.update(style.copy(highlightSize = it))
        }
        StyleSlider("普通字号", style.normalSize, 10f, 34f, 0.5f, "sp") {
            LyricStyleHolder.update(style.copy(normalSize = it))
        }
        StyleSlider("译文字号", style.translationSize, 8f, 24f, 0.5f, "sp") {
            LyricStyleHolder.update(style.copy(translationSize = it))
        }
        StyleSlider("左右边距", style.sidePadding, 0f, 64f, 1f, "dp") {
            LyricStyleHolder.update(style.copy(sidePadding = it))
        }
        StyleSlider("行间距", style.lineSpacing, 0f, 30f, 0.5f, "dp") {
            LyricStyleHolder.update(style.copy(lineSpacing = it))
        }
        StyleSlider("译文间距", style.translationGap, 0f, 24f, 0.5f, "dp") {
            LyricStyleHolder.update(style.copy(translationGap = it))
        }
        StyleSlider("提前过渡", style.leadMs.toFloat(), 0f, 800f, 10f, "ms", decimals = 0) {
            LyricStyleHolder.update(style.copy(leadMs = it.roundToLong()))
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "按压动画", fontSize = 14.sp)
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = if (style.pressWave) "开" else "关",
                color = if (style.pressWave) {
                    SaltTheme.colors.highlight
                } else {
                    SaltTheme.colors.subText
                },
                fontSize = 13.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        LyricStyleHolder.update(style.copy(pressWave = !style.pressWave))
                    }
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
        Text(
            text = "修改立即生效并长期保存。",
            color = SaltTheme.colors.subText,
            fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(24.dp))
        // 恢复默认（与悬浮窗歌词设置页共用同一个按钮样式）
        ResetDefaultsButton(onClick = { confirmReset = true })
        Spacer(modifier = Modifier.height(32.dp))
    }

    if (confirmReset) {
        YesNoDialog(
            {
                LyricStyleHolder.update(LyricStyle())
                confirmReset = false
            },
            { confirmReset = false },
            DialogProperties(),
            "恢复默认设置",
            "确定要把歌词样式恢复为默认值吗？",
            {},
            "恢复",
            "取消"
        )
    }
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

    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = label, fontSize = 14.sp)
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "${String.format(Locale.US, "%.${decimals}f", value)}$unit",
                color = SaltTheme.colors.subText,
                fontSize = 12.sp
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        // 颜色要在组合阶段取出，Canvas 的绘制作用域里不能调用 @Composable
        val trackColor = SaltTheme.colors.stroke
        val accent = SaltTheme.colors.highlight
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .pointerInput(min, max, step) {
                    detectTapGestures { offset ->
                        if (size.width > 0) {
                            val fraction = (offset.x / size.width).coerceIn(0f, 1f)
                            onChange(quantize(min + (max - min) * fraction))
                        }
                    }
                }
                .pointerInput(min, max, step) {
                    detectDragGestures { change, _ ->
                        if (size.width > 0) {
                            val fraction = (change.position.x / size.width).coerceIn(0f, 1f)
                            onChange(quantize(min + (max - min) * fraction))
                        }
                    }
                }
        ) {
            val centerY = size.height / 2f
            drawLine(
                color = trackColor,
                start = Offset(0f, centerY),
                end = Offset(size.width, centerY),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
            val fraction = ((value - min) / (max - min)).coerceIn(0f, 1f)
            val x = size.width * fraction
            drawLine(
                color = accent,
                start = Offset(0f, centerY),
                end = Offset(x, centerY),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawCircle(
                color = accent,
                radius = 6.dp.toPx(),
                center = Offset(x, centerY)
            )
        }
    }
}
