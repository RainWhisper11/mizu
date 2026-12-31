package com.rainw.mizu.desktop.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** 流光背景的深色底色：与安卓端保持一致 */
internal val FluidBaseColor = Color(0xFF2A2A34)

/**
 * 流光背景（移植自安卓端 FluidBackdrop）：
 * 从封面取 3 个主色（色调统一压暗），用缓慢漂移的径向渐变叠加成流动的色块。
 * 低分辨率绘制后放大，配合轻模糊，成本远低于全屏实时模糊。
 */
@Composable
fun FluidBackdrop(
    image: ImageBitmap?,
    modifier: Modifier = Modifier
) {
    val palette = remember(image) {
        if (image == null) fallbackPalette() else extractPalette(image)
    }
    val transition = rememberInfiniteTransition(label = "fluid")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 90000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "fluid-phase"
    )

    Box(modifier = modifier.background(FluidBaseColor)) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val scale = 3f
            val smallWidth = maxWidth / scale
            val smallHeight = maxHeight / scale
            Box(
                modifier = Modifier
                    .size(smallWidth, smallHeight)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin(0f, 0f)
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawRect(FluidBaseColor)
                    val w = size.width
                    val h = size.height
                    val minSide = min(w, h)
                    palette.forEachIndexed { index, color ->
                        // 所有谐波都用整数倍，保证 phase 1→0 循环时画面完全衔接、不跳变
                        val legacyAngle = phase * 2f * PI.toFloat() + index * 1.9f
                        val cx = w * (0.5f + 0.34f * cos(legacyAngle * 1f + index * 0.9f))
                        val cy = h * (0.5f + 0.34f * sin(legacyAngle * 2f + index * 1.3f))
                        val radius = minSide * (1.22f + 0.18f * sin(legacyAngle * 1f + index))
                        val center = Offset(cx, cy)
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    color.copy(alpha = 0.92f),
                                    color.copy(alpha = 0.45f),
                                    Color.Transparent
                                ),
                                center = center,
                                radius = radius
                            ),
                            radius = radius,
                            center = center
                        )
                    }
                    // 光波：一层缓慢扫过的高光，模拟 BetterLyrics 的 Light Wave
                    val waveAngle = phase * 2f * PI.toFloat()
                    val waveCenter = Offset(
                        w * (0.5f + 0.45f * cos(waveAngle * 1f)),
                        h * (0.5f + 0.35f * sin(waveAngle * 2f))
                    )
                    val waveRadius = minSide * (1.15f + 0.15f * sin(waveAngle * 1f))
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.10f),
                                Color.White.copy(alpha = 0.03f),
                                Color.Transparent
                            ),
                            center = waveCenter,
                            radius = waveRadius
                        ),
                        radius = waveRadius,
                        center = waveCenter
                    )
                }
            }
        }
    }
}

internal fun fallbackPalette(): List<Color> = listOf(
    Color(0xFF3A1D2B),
    Color(0xFF1A2340),
    Color(0xFF2A1B14)
)

private data class HueCandidate(
    val hue: Float,
    val score: Float
)

/**
 * 与安卓端 extractPalette 同一套取色逻辑：
 * 1. 4bit 量化统计，按「占比 × 饱和度 × 明度」打分，压低接近纯黑、纯灰的色块
 * 2. 主色之外要求色相间隔 ≥ 26°，避免三个颜色几乎同色
 * 3. 数量不够时按色相旋转派生补位（36° 邻近色 / 210° 对比色）
 * 4. 最后统一到固定的饱和度与明度区间，并让三色明度错开，形成层次
 */
internal fun extractPalette(image: ImageBitmap): List<Color> {
    val size = 32
    val map = runCatching { image.toPixelMap() }.getOrNull() ?: return fallbackPalette()
    if (map.width <= 0 || map.height <= 0) return fallbackPalette()

    val buckets = HashMap<Int, IntArray>()
    var sumR = 0
    var sumG = 0
    var sumB = 0
    var sumCount = 0
    for (y in 0 until size) {
        val sy = (y * map.height / size).coerceIn(0, map.height - 1)
        for (x in 0 until size) {
            val sx = (x * map.width / size).coerceIn(0, map.width - 1)
            val pixel = map.buffer[map.bufferOffset + sy * map.stride + sx]
            val alpha = (pixel ushr 24) and 0xFF
            if (alpha < 160) continue
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            sumR += r
            sumG += g
            sumB += b
            sumCount++
            val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
            val entry = buckets.getOrPut(key) { IntArray(4) }
            entry[0]++
            entry[1] += r
            entry[2] += g
            entry[3] += b
        }
    }
    if (sumCount == 0) return fallbackPalette()

    val candidates = ArrayList<HueCandidate>()
    for (entry in buckets.values) {
        val count = entry[0]
        val r = entry[1] / count
        val g = entry[2] / count
        val b = entry[3] / count
        if (max(r, max(g, b)) < 40) continue
        val hsv = rgbToHsv(r, g, b)
        if (hsv[1] < 0.18f || hsv[2] < 0.16f) continue
        val score = count * (0.35f + hsv[1]) * (0.55f + 0.45f * hsv[2])
        candidates += HueCandidate(hsv[0], score)
    }

    if (candidates.isEmpty()) {
        // 灰阶封面：用平均亮度做单色渐变，比硬塞一组彩色自然
        val hsv = rgbToHsv(sumR / sumCount, sumG / sumCount, sumB / sumCount)
        val value = hsv[2].coerceIn(0.22f, 0.45f)
        return listOf(
            colorOf(hsv[0], 0.14f, value * 1.25f),
            colorOf(hsv[0], 0.10f, value * 1.05f),
            colorOf(hsv[0], 0.08f, value * 0.9f)
        )
    }

    candidates.sortByDescending { it.score }
    val primary = candidates.first().hue
    val secondary = candidates.firstOrNull { hueDistance(it.hue, primary) > 26f }?.hue
        ?: (primary + 36f)
    val tertiary = candidates.firstOrNull {
        hueDistance(it.hue, primary) > 26f && hueDistance(it.hue, secondary) > 26f
    }?.hue ?: (primary + 210f)

    return listOf(
        tune(primary, 0, 0.72f),
        tune(secondary, 1, 0.62f),
        tune(tertiary, 2, 0.80f)
    )
}

private fun hueDistance(a: Float, b: Float): Float {
    val diff = abs(a - b) % 360f
    return min(diff, 360f - diff)
}

/** 明亮粉彩色调：清透底色，靠低饱和 + 中高明度 */
private fun tune(hue: Float, index: Int, value: Float): Color {
    val saturation = when (index) {
        0 -> 0.50f
        1 -> 0.42f
        else -> 0.34f
    }
    return colorOf(hue, saturation, value.coerceIn(0.30f, 0.88f))
}

private fun colorOf(hue: Float, saturation: Float, value: Float): Color {
    val h = ((hue % 360f) + 360f) % 360f
    return Color.hsv(h, saturation.coerceIn(0f, 1f), value.coerceIn(0f, 1f))
}

private fun rgbToHsv(r: Int, g: Int, b: Int): FloatArray {
    val rf = r / 255f
    val gf = g / 255f
    val bf = b / 255f
    val max = max(rf, max(gf, bf))
    val min = min(rf, min(gf, bf))
    val d = max - min
    val h = when {
        d == 0f -> 0f
        max == rf -> 60f * (((gf - bf) / d) % 6f)
        max == gf -> 60f * ((bf - rf) / d + 2f)
        else -> 60f * ((rf - gf) / d + 4f)
    }
    val s = if (max == 0f) 0f else d / max
    return floatArrayOf((h + 360f) % 360f, s, max)
}
