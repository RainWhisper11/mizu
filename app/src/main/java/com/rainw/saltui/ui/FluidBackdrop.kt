package com.rainw.saltui.ui

import android.graphics.Bitmap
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
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.materialkolor.hct.Hct
import com.materialkolor.palettes.TonalPalette
import com.materialkolor.quantize.QuantizerCelebi
import com.materialkolor.score.Score
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** 流光背景的深色底色：切歌交叉淡入淡出时垫在最底下，避免透出浅色主题的页面底色发白 */
internal val FluidBaseColor = Color(0xFF2A2A34)

/** 取色结果：solid=true 表示封面接近纯色，直接用单一颜色铺底 */
internal data class FluidPalette(
    val colors: List<Color>,
    val solid: Boolean = false
)

/**
 * 流光背景：从封面取 3 个主色（色调统一压暗），用缓慢漂移的径向渐变叠加成流动的色块。
 * 低分辨率绘制后放大，配合轻模糊，成本远低于全屏实时模糊。
 */
@Composable
fun FluidBackdrop(
    image: ImageBitmap?,
    modifier: Modifier = Modifier
) {
    val experimental = DebugFlags.experimentalPlayerBackground
    val palette = remember(image, experimental) {
        when {
            image == null -> FluidPalette(fallbackPalette())
            experimental -> extractMonetPalette(image)
            else -> FluidPalette(extractPalette(image))
        }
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

    val solidColor = if (experimental && palette.solid) palette.colors.firstOrNull() else null
    val base = solidColor ?: FluidBaseColor

    Box(modifier = modifier.background(base)) {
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
                    drawRect(base)
                    // 纯色封面直接铺一个颜色，不再叠渐变产生“幻觉色”
                    if (solidColor != null) return@Canvas
                    val w = size.width
                    val h = size.height
                    val minSide = min(w, h)
                    val colorCount = palette.colors.size.coerceAtLeast(1)
                    palette.colors.forEachIndexed { index, color ->
                        // 所有谐波都用整数倍，保证 phase 1→0 循环时画面完全衔接、不跳变
                        val cx: Float
                        val cy: Float
                        val radius: Float
                        if (experimental) {
                            // 实验性背景：各色块均匀分布在圆周上、尺寸一致，避免占比大的主色淹没其他颜色
                            val base = 2f * PI.toFloat() * index / colorCount
                            val orbit = phase * 2f * PI.toFloat() + base
                            cx = w * (0.5f + 0.30f * cos(orbit))
                            cy = h * (0.5f + 0.30f * sin(orbit))
                            radius = minSide * (1.12f + 0.06f * sin(orbit * 2f + base * 2f))
                        } else {
                            val legacyAngle = phase * 2f * PI.toFloat() + index * 1.9f
                            cx = w * (0.5f + 0.34f * cos(legacyAngle * 1f + index * 0.9f))
                            cy = h * (0.5f + 0.34f * sin(legacyAngle * 2f + index * 1.3f))
                            radius = minSide * (1.22f + 0.18f * sin(legacyAngle * 1f + index))
                        }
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
 * 参考 Material Palette / 苹果系播放器的取色思路：
 * 1. 4bit 量化统计，按“占比 × 饱和度 × 明度”打分，压低接近纯黑、纯灰的色块（避免选中脏色）
 * 2. 主色之外要求色相间隔 ≥ 26°，避免三个颜色几乎同色（之前偶尔不好看的主因）
 * 3. 数量不够时按色相旋转派生补位（36° 邻近色 / 210° 对比色）
 * 4. 最后统一到固定的饱和度与明度区间，并让三色明度错开，形成层次
 */
internal fun extractPalette(image: ImageBitmap): List<Color> {
    val size = 32
    val scaled = runCatching {
        Bitmap.createScaledBitmap(image.asAndroidBitmap(), size, size, true)
    }.getOrNull() ?: return fallbackPalette()
    val pixels = IntArray(size * size)
    scaled.getPixels(pixels, 0, size, 0, 0, size, size)

    val buckets = HashMap<Int, IntArray>()
    var sumR = 0
    var sumG = 0
    var sumB = 0
    var sumCount = 0
    for (pixel in pixels) {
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
    if (sumCount == 0) return fallbackPalette()

    val hsv = FloatArray(3)
    val candidates = ArrayList<HueCandidate>()
    for (entry in buckets.values) {
        val count = entry[0]
        val r = entry[1] / count
        val g = entry[2] / count
        val b = entry[3] / count
        if (max(r, max(g, b)) < 40) continue
        android.graphics.Color.RGBToHSV(r, g, b, hsv)
        if (hsv[1] < 0.18f || hsv[2] < 0.16f) continue
        val score = count * (0.35f + hsv[1]) * (0.55f + 0.45f * hsv[2])
        candidates += HueCandidate(hsv[0], score)
    }

    if (candidates.isEmpty()) {
        // 灰阶封面：用平均亮度做单色渐变，比硬塞一组彩色自然
        android.graphics.Color.RGBToHSV(sumR / sumCount, sumG / sumCount, sumB / sumCount, hsv)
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

/**
 * 实验性取色：使用 Google Material Color Utilities（Monet）官方流程
 * 1. QuantizerCelebi（Wu 量化 + WSMeans）把封面量化成若干主色及像素占比
 * 2. 单一色块占比 >= 90% 或像素离散度极低时判定为纯色封面，直接铺压暗单色，避免压缩噪点“脑补”出多余颜色
 * 3. Score 按色相 30° 邻域占比 + 目标彩度评分，过滤低彩度（白 / 灰 / 黑）和稀有颜色，并尽量挑选色相差异大的种子色
 * 4. 无彩色封面返回中性灰阶；有彩色时用 HCT / TonalPalette 按真实色相取不同明度，
 *    颜色不足 4 个时用已有种子的明度变体补足，并保留封面里明显存在的浅色中性色作为高光，避免只取到单一颜色
 */
internal fun extractMonetPalette(image: ImageBitmap): FluidPalette {
    val size = 48
    val scaled = runCatching {
        Bitmap.createScaledBitmap(image.asAndroidBitmap(), size, size, true)
    }.getOrNull() ?: return FluidPalette(fallbackPalette())
    val raw = IntArray(size * size)
    scaled.getPixels(raw, 0, size, 0, 0, size, size)
    val argbPixels = raw.filter { ((it ushr 24) and 0xFF) >= 200 }.toIntArray()
    if (argbPixels.isEmpty()) return FluidPalette(fallbackPalette())

    // 平均色与颜色离散度：用于纯色封面识别和无彩色兜底
    var sumR = 0L
    var sumG = 0L
    var sumB = 0L
    var sumR2 = 0.0
    var sumG2 = 0.0
    var sumB2 = 0.0
    for (pixel in argbPixels) {
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        sumR += r
        sumG += g
        sumB += b
        sumR2 += r.toDouble() * r
        sumG2 += g.toDouble() * g
        sumB2 += b.toDouble() * b
    }
    val totalPixels = argbPixels.size.toDouble()
    val meanR = sumR / totalPixels
    val meanG = sumG / totalPixels
    val meanB = sumB / totalPixels
    val meanArgb = android.graphics.Color.rgb(
        meanR.toInt().coerceIn(0, 255),
        meanG.toInt().coerceIn(0, 255),
        meanB.toInt().coerceIn(0, 255)
    )
    val spread = kotlin.math.sqrt(
        (
            ((sumR2 / totalPixels) - meanR * meanR).coerceAtLeast(0.0) +
                ((sumG2 / totalPixels) - meanG * meanG).coerceAtLeast(0.0) +
                ((sumB2 / totalPixels) - meanB * meanB).coerceAtLeast(0.0)
            ) / 3.0
    ).toFloat()

    val quantized = runCatching {
        QuantizerCelebi.quantize(argbPixels, 64)
    }.getOrNull() ?: return FluidPalette(fallbackPalette())
    if (quantized.isEmpty()) return FluidPalette(fallbackPalette())

    val total = quantized.values.sum().toFloat()
    val topRatio = (quantized.values.maxOrNull() ?: 0) / total

    // 纯色封面：几乎只有一个颜色，直接给一个压暗后的单色，不再派生其他色相
    if (topRatio >= 0.90f || spread < 8f) {
        val hct = Hct.fromInt(meanArgb)
        val solidArgb = TonalPalette.fromHueAndChroma(
            hct.hue,
            hct.chroma.coerceIn(0.0, 30.0)
        ).tone((hct.tone * 0.36).coerceIn(18.0, 30.0).toInt())
        return FluidPalette(listOf(Color(solidArgb)), solid = true)
    }

    val seeds = Score.score(
        colorsToPopulation = quantized,
        desired = 4,
        fallbackColorArgb = null,
        filter = true
    )

    // 统计低彩度（白 / 灰 / 黑）色块占比与平均明度，用于给彩色封面补一个真实存在的中性高光
    var neutralCount = 0
    var neutralToneSum = 0.0
    for ((argb, count) in quantized) {
        val hct = Hct.fromInt(argb)
        if (hct.chroma < 8.0) {
            neutralCount += count
            neutralToneSum += hct.tone * count
        }
    }
    val neutralRatio = neutralCount / total
    val neutralTone = if (neutralCount > 0) neutralToneSum / neutralCount else 0.0

    // 无彩色封面（白 / 灰 / 黑）：用平均明度生成中性灰阶，不再硬凑色相
    if (seeds.isEmpty()) {
        val meanHct = Hct.fromInt(meanArgb)
        val baseTone = (meanHct.tone * 0.34).coerceIn(20.0, 38.0)
        val neutral = TonalPalette.fromHueAndChroma(0.0, 0.0)
        return FluidPalette(
            listOf(
                Color(neutral.tone((baseTone + 5).toInt())),
                Color(neutral.tone(baseTone.toInt())),
                Color(neutral.tone((baseTone - 5).toInt()))
            )
        )
    }

    // 封面里有明显浅色中性底（如蓝 + 白）时，补一个带主色色调的低彩度高光，避免只取到单一颜色
    val hasNeutralHighlight = seeds.size <= 2 && neutralRatio >= 0.08f && neutralTone >= 55.0
    val seedSlots = if (hasNeutralHighlight) 3 else 4
    val tones = intArrayOf(48, 40, 54, 44)
    val result = ArrayList<Color>(4)
    for (i in 0 until seedSlots) {
        val seed = seeds[i % seeds.size]
        val hct = Hct.fromInt(seed)
        val chroma = hct.chroma.coerceIn(24.0, 44.0)
        result += Color(TonalPalette.fromHueAndChroma(hct.hue, chroma).tone(tones[i]))
    }
    if (hasNeutralHighlight) {
        val hue = Hct.fromInt(seeds.first()).hue
        val tone = (neutralTone * 0.56).coerceIn(38.0, 58.0).toInt()
        result += Color(TonalPalette.fromHueAndChroma(hue, 6.0).tone(tone))
    }
    return FluidPalette(result.take(4))
}

private fun hueDistance(a: Float, b: Float): Float {
    val diff = abs(a - b) % 360f
    return min(diff, 360f - diff)
}

/** 明亮粉彩色调：盐选播放器那种清透底色，靠低饱和 + 中高明度 */
private fun tune(hue: Float, index: Int, value: Float): Color {
    val saturation = when (index) {
        0 -> 0.50f
        1 -> 0.42f
        else -> 0.34f
    }
    return colorOf(hue, saturation, value.coerceIn(0.30f, 0.88f))
}

private fun colorOf(hue: Float, saturation: Float, value: Float): Color {
    val argb = android.graphics.Color.HSVToColor(
        floatArrayOf(
            ((hue % 360f) + 360f) % 360f,
            saturation.coerceIn(0f, 1f),
            value.coerceIn(0f, 1f)
        )
    )
    return Color((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)
}
