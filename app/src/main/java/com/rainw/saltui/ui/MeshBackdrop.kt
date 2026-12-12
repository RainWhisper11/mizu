package com.rainw.saltui.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** 播放页背景样式开关 */
object BackdropStyle {
    private const val PREFS = "saltui_ui"
    private const val KEY_MESH = "mesh_backdrop"

    /** 网格流光背景（参考 AMLL / Apple Music 的流动渐变） */
    var meshEnabled by mutableStateOf(false)
        private set

    fun init(context: Context) {
        meshEnabled = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_MESH, false)
    }

    fun setMeshEnabled(context: Context, enabled: Boolean) {
        meshEnabled = enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_MESH, enabled)
            .apply()
    }
}

private class MeshPoint(
    val color: Color,
    val x0: Float,
    val y0: Float,
    val ampX: Float,
    val ampY: Float,
    val speedX: Float,
    val speedY: Float,
    val phase: Float,
    val spread: Float
)

/**
 * 网格流光背景：
 * 参考 AMLL 的 MeshGradientRenderer 思路——在一张很小的网格上算颜色，
 * 由若干个随时间缓慢绕行的控制点按距离加权混合封面色，再放大到全屏，
 * 放大时的双线性过滤把网格磨成平滑流动的色块。
 * 每帧只计算几百个像素，比全屏模糊便宜得多。
 */
@Composable
fun MeshBackdrop(
    image: ImageBitmap?,
    modifier: Modifier = Modifier
) {
    val palette = remember(image) {
        if (image == null) fallbackPalette() else extractPalette(image)
    }

    val transition = rememberInfiniteTransition(label = "mesh")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 60000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "mesh-phase"
    )

    // 控制点：三主色 + 一个偏亮的高光 + 一个偏暗的底色，各自以不同频率绕行
    val points = remember(palette) {
        val c0 = palette[0]
        val c1 = palette[1]
        val c2 = palette[2]
        listOf(
            MeshPoint(c0, 0.24f, 0.26f, 0.20f, 0.16f, 1f, 2f, 0.0f, 1.0f),
            MeshPoint(c1, 0.76f, 0.22f, 0.18f, 0.20f, 2f, 1f, 1.7f, 1.1f),
            MeshPoint(c2, 0.30f, 0.78f, 0.22f, 0.15f, 1f, 2f, 3.1f, 1.2f),
            MeshPoint(lighten(c1), 0.70f, 0.72f, 0.20f, 0.18f, 2f, 1f, 4.4f, 0.8f),
            MeshPoint(darken(c0), 0.50f, 0.50f, 0.28f, 0.24f, 1f, 1f, 5.6f, 1.4f)
        )
    }

    val gridW = 20
    val gridH = 36
    val pixels = remember { IntArray(gridW * gridH) }
    val bitmap = remember { Bitmap.createBitmap(gridW, gridH, Bitmap.Config.ARGB_8888) }
    val imageBitmap = remember { bitmap.asImageBitmap() }

    Canvas(modifier = modifier) {
        if (size.width < 1f || size.height < 1f) return@Canvas
        val t = phase * 2f * PI.toFloat()
        // 竖向长的屏幕：横向坐标按比例缩放，色块接近圆形而不是被拉扁
        val aspect = size.height / size.width

        val cx = FloatArray(points.size)
        val cy = FloatArray(points.size)
        points.forEachIndexed { i, p ->
            cx[i] = p.x0 + p.ampX * cos(t * p.speedX + p.phase)
            cy[i] = p.y0 + p.ampY * sin(t * p.speedY + p.phase * 1.3f)
        }

        for (y in 0 until gridH) {
            val ny = (y + 0.5f) / gridH
            for (x in 0 until gridW) {
                val nx = (x + 0.5f) / gridW
                var sumR = 0f
                var sumG = 0f
                var sumB = 0f
                var sumW = 0f
                points.forEachIndexed { i, p ->
                    val dx = nx - cx[i]
                    val dy = (ny - cy[i]) / aspect.coerceAtLeast(1f)
                    val d2 = dx * dx + dy * dy
                    val w = p.spread / (d2 * 14f + 0.012f)
                    sumR += p.color.red * w
                    sumG += p.color.green * w
                    sumB += p.color.blue * w
                    sumW += w
                }
                val r = (sumR / sumW).coerceIn(0f, 1f)
                val g = (sumG / sumW).coerceIn(0f, 1f)
                val b = (sumB / sumW).coerceIn(0f, 1f)
                pixels[y * gridW + x] = argb(r, g, b)
            }
        }
        bitmap.setPixels(pixels, 0, gridW, 0, 0, gridW, gridH)
        drawImage(
            image = imageBitmap,
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            filterQuality = FilterQuality.Low
        )
    }
}

private fun argb(r: Float, g: Float, b: Float): Int {
    val ri = (r * 255f).roundToInt().coerceIn(0, 255)
    val gi = (g * 255f).roundToInt().coerceIn(0, 255)
    val bi = (b * 255f).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
}

private fun lighten(color: Color): Color = Color(
    red = (color.red + (1f - color.red) * 0.22f),
    green = (color.green + (1f - color.green) * 0.22f),
    blue = (color.blue + (1f - color.blue) * 0.22f)
)

private fun darken(color: Color): Color = Color(
    red = color.red * 0.72f,
    green = color.green * 0.72f,
    blue = color.blue * 0.72f
)
