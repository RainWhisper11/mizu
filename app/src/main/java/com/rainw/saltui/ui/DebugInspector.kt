package com.rainw.saltui.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.Text
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** 调试开关：界面拾取浮窗（只在排查布局问题时打开） */
object DebugFlags {
    private const val PREFS = "saltui_debug"
    private const val KEY_BUBBLE = "pick_bubble"
    private const val KEY_BOUNDS = "show_bounds"
    private const val KEY_PLAYER_BG = "experimental_player_background"

    /** 全局状态：设置页切换后立刻生效 */
    var bubbleEnabled by mutableStateOf(false)
        private set

    /** 是否显示所有组件的边框 */
    var showBounds by mutableStateOf(false)
        private set

    /** 实验性播放器背景优化：默认关闭，关闭时保持原有背景效果不变 */
    var experimentalPlayerBackground by mutableStateOf(false)
        private set

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        bubbleEnabled = prefs.getBoolean(KEY_BUBBLE, false)
        showBounds = prefs.getBoolean(KEY_BOUNDS, false)
        experimentalPlayerBackground = prefs.getBoolean(KEY_PLAYER_BG, false)
    }

    fun setBubbleEnabled(context: Context, enabled: Boolean) {
        bubbleEnabled = enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BUBBLE, enabled)
            .apply()
    }

    fun setShowBounds(context: Context, enabled: Boolean) {
        showBounds = enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BOUNDS, enabled)
            .apply()
    }

    fun setExperimentalPlayerBackground(context: Context, enabled: Boolean) {
        experimentalPlayerBackground = enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PLAYER_BG, enabled)
            .apply()
    }
}

/**
 * 界面拾取浮窗：
 * 灰色方块常驻在屏幕上，点一下变成蓝色进入拾取模式；
 * 拾取模式下点屏幕任意位置，会用红框圈出该点最上层的 Composable 节点，
 * 并把该节点的范围 / 文本 / 是否可点击等信息写进剪贴板，同时不触发原本的点击。
 */
@Composable
fun DebugPickOverlay(
    info: () -> List<String>,
    onDisable: () -> Unit
) {
    if (!DebugFlags.bubbleEnabled) return
    val context = LocalContext.current
    val density = LocalDensity.current
    val view = LocalView.current
    var picking by remember { mutableStateOf(false) }
    var tapPoint by remember { mutableStateOf<Offset?>(null) }
    var pickedBounds by remember { mutableStateOf<Rect?>(null) }

    Box(modifier = Modifier.fillMaxSize()) {
        if (picking) {
            // 拾取层画在最上面：命中测试会优先落到这里，下面的控件收不到任何触摸
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: continue
                                if (event.type == PointerEventType.Press) {
                                    val point = change.position
                                    tapPoint = point
                                    val node = runCatching {
                                        semanticsRoot(view)?.let { root ->
                                            deepestNodeAt(root, point.x, point.y)
                                        }
                                    }.getOrNull()
                                    pickedBounds = node?.let {
                                        runCatching { it.boundsInRoot }.getOrNull()
                                    }
                                    val px = point
                                    val dp = with(density) {
                                        px.x.toDp().value to px.y.toDp().value
                                    }
                                    val lines = buildList {
                                        addAll(info())
                                        if (node != null) {
                                            addAll(describeNode(node))
                                        } else {
                                            add("组件信息：未取到（语义树不可用）")
                                        }
                                        add(
                                            "点击位置：x=${px.x.toInt()}px / y=${px.y.toInt()}px" +
                                                "（${"%.1f".format(dp.first)}dp, " +
                                                "${"%.1f".format(dp.second)}dp）"
                                        )
                                    }
                                    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                        as ClipboardManager
                                    manager.setPrimaryClip(
                                        ClipData.newPlainText("界面拾取", lines.joinToString("\n"))
                                    )
                                    Toast.makeText(context, "已复制界面信息", Toast.LENGTH_SHORT).show()
                                }
                                // 全部消费掉，避免滑动 / 点击落到后面的控件
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
            )
        }

        // 拾取标记：红框按命中的组件范围绘制；取不到组件时退化成点击点周围的 48dp 方块
        val bounds = pickedBounds
        val point = tapPoint
        if (bounds != null && bounds.width > 0f && bounds.height > 0f) {
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt())
                    }
                    .size(
                        width = with(density) { bounds.width.toDp() },
                        height = with(density) { bounds.height.toDp() }
                    )
                    .background(Color(0x22FF5252))
                    .border(2.dp, Color(0xFFFF5252))
            )
        } else if (point != null) {
            val half = with(density) { 24.dp.toPx() }
            Box(
                modifier = Modifier
                    .offset { IntOffset((point.x - half).roundToInt(), (point.y - half).roundToInt()) }
                    .size(48.dp)
                    .background(Color(0x33FF5252))
                    .border(2.dp, Color(0xFFFF5252))
            )
        }

        // 浮窗本体：点一下切换拾取模式，长按关闭。
        // 注意点击和长按必须放在同一个手势检测器里，否则上层的手势会吃掉下层的点击
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 140.dp, end = 12.dp)
                .size(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (picking) Color(0xFF2F6BFF) else Color(0xFF9E9E9E))
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { picking = !picking },
                        onLongPress = {
                            picking = false
                            tapPoint = null
                            pickedBounds = null
                            onDisable()
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (picking) "拾" else "调",
                color = Color.White,
                fontSize = 15.sp
            )
        }
    }
}

/** 一个被描边的节点：矩形 + 节点本身（复制信息时要用）+ 绘制顺序（越大越靠上） */
private data class BoundsItem(val rect: Rect, val node: SemanticsNode, val order: Int)

/**
 * 组件边框调试层：把当前语义树里所有节点的矩形描成淡红色细边，
 * 右侧给出 ↑ / ↓ / 复制 三个键：按「上到下、左到右」的顺序逐个遍历，
 * 选中项填成半透明实心矩形；选中状态按节点 id 记忆，不会因为每帧刷新而跳走。
 */
@Composable
fun DebugLayoutBoundsOverlay() {
    if (!DebugFlags.showBounds) return
    val context = LocalContext.current
    val view = LocalView.current
    var items by remember { mutableStateOf<List<BoundsItem>>(emptyList()) }
    // 完整节点表（含被去重的同框节点）：点选时按绘制顺序取最上面那个
    var allItems by remember { mutableStateOf<List<BoundsItem>>(emptyList()) }
    // 用节点 id 记住选中，避免每帧重建列表后序号漂移
    var selectedId by remember { mutableStateOf<Int?>(null) }
    val index = items.indexOfFirst { it.node.id == selectedId }
    val latestAll = rememberUpdatedState(allItems)
    val scope = rememberCoroutineScope()
    // 点选开关：关掉后触摸回到界面本身，方便继续正常操作
    var tapSelect by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { }
            val root = runCatching { semanticsRoot(view) }.getOrNull() ?: continue
            val collected = ArrayList<BoundsItem>()
            runCatching { collectBounds(root, collected, 0) }
            allItems = collected
            // 去掉完全重合的节点（外层容器与内层同框），再按「上→下、左→右」排序
            val unique = LinkedHashMap<String, BoundsItem>()
            collected.forEach { item ->
                val key = "${item.rect.left.toInt()}," +
                    "${item.rect.top.toInt()}," +
                    "${item.rect.width.toInt()}," +
                    "${item.rect.height.toInt()}"
                unique.putIfAbsent(key, item)
            }
            items = unique.values.sortedWith(
                compareBy({ it.rect.top }, { it.rect.left }, { -it.rect.width * it.rect.height })
            )
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val textMeasurer = rememberTextMeasurer()
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 1.dp.toPx()
            items.forEachIndexed { i, item ->
                val rect = item.rect
                val selected = i == index
                val color = boundsColor(i)
                drawRect(
                    color = if (selected) color.copy(alpha = 0.35f) else color.copy(alpha = 0.55f),
                    topLeft = Offset(rect.left, rect.top),
                    size = rect.size,
                    style = if (selected) Fill else Stroke(width = stroke)
                )
                if (selected) {
                    drawRect(
                        color = color,
                        topLeft = Offset(rect.left, rect.top),
                        size = rect.size,
                        style = Stroke(width = stroke * 3f)
                    )
                }
                // 序号：左上角 + 正中各画一次（范围很大的节点也能在画面里看到编号），
                // 颜色与描边一致，并且把色号一起标出来，便于和导出日志对照
                val label = "${i + 1}  ${colorHex(color)}"
                val style = TextStyle(
                    color = color,
                    fontSize = if (selected) 14.sp else 11.sp,
                    fontWeight = FontWeight.Bold
                )
                val offset = 2.dp.toPx()
                val points = listOf(
                    Offset(rect.left + offset, rect.top + offset),
                    Offset(
                        rect.left + rect.width / 2f - 40.dp.toPx(),
                        rect.top + rect.height / 2f
                    )
                )
                points.forEach { at ->
                    if (at.x.isFinite() && at.y.isFinite()) {
                        drawText(
                            textMeasurer,
                            label,
                            at + Offset(1f, 1f),
                            style.copy(color = Color.Black)
                        )
                        drawText(textMeasurer, label, at, style)
                    }
                }
            }
        }

        // 直接点选：命中绘制顺序最靠上的那个节点。
        // 长按同一点：把该点下方所有节点（从最上层往下）整段写进剪贴板，用来排查说不清的遮挡层。
        if (tapSelect) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { point ->
                                val target = latestAll.value
                                    .filter { it.rect.contains(point) }
                                    .maxByOrNull { it.order }
                                if (target != null) selectedId = target.node.id
                            },
                            onLongPress = { point ->
                                val hits = latestAll.value
                                    .filter { it.rect.contains(point) }
                                    .sortedByDescending { it.order }
                                val lines = buildList {
                                    add("点击位置：${point.x.toInt()}, ${point.y.toInt()}")
                                    add("该点下方共 ${hits.size} 个节点（自上层往下）：")
                                    hits.forEachIndexed { i, item ->
                                        add("")
                                        add("【$i】绘制序 ${item.order}")
                                        addAll(describeNode(item.node))
                                    }
                                }
                                val manager = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                    as ClipboardManager
                                manager.setPrimaryClip(
                                    ClipData.newPlainText("该点节点", lines.joinToString("\n"))
                                )
                                Toast.makeText(context, "已复制该点全部节点", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
            )
        }

        // 右侧操作区：序号标签（同时是点选开关） + 遍历 / 复制
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val selected = items.getOrNull(index)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (tapSelect) Color(0xCC2F6BFF) else Color(0xCC222222))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { tapSelect = !tapSelect }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (tapSelect) "点选开" else "点选关",
                        color = Color.White,
                        fontSize = 10.sp
                    )
                    Text(
                        text = if (selected != null) {
                            "${index + 1}/${items.size}"
                        } else {
                            "-/${items.size}"
                        },
                        color = Color.White,
                        fontSize = 11.sp
                    )
                    if (selected != null) {
                        Text(
                            text = "${selected.rect.left.toInt()},${selected.rect.top.toInt()}\n" +
                                "${selected.rect.width.toInt()}×" +
                                "${selected.rect.height.toInt()}",
                            color = Color(0xFFBDBDBD),
                            fontSize = 9.sp
                        )
                    }
                }
            }
            BoundsButton(text = "↑") {
                if (items.isNotEmpty()) {
                    val next = if (index <= 0) items.lastIndex else index - 1
                    selectedId = items[next].node.id
                }
            }
            BoundsButton(text = "↓") {
                if (items.isNotEmpty()) {
                    val next = if (index < 0 || index >= items.lastIndex) 0 else index + 1
                    selectedId = items[next].node.id
                }
            }
            BoundsButton(text = "导出") {
                val snapshot = items
                scope.launch {
                    val path = withContext(Dispatchers.IO) {
                        exportBounds(context, snapshot)
                    }
                    Toast.makeText(context, path, Toast.LENGTH_LONG).show()
                }
            }
            BoundsButton(text = "复制") {
                val item = items.getOrNull(index)
                val lines = if (item == null) {
                    listOf("未选中任何组件（点 ↑ 或 ↓ 开始遍历）")
                } else {
                    listOf("序号：${index + 1}/${items.size}") + describeNode(item.node)
                }
                val manager = context.getSystemService(Context.CLIPBOARD_SERVICE)
                    as ClipboardManager
                manager.setPrimaryClip(
                    ClipData.newPlainText("组件边框", lines.joinToString("\n"))
                )
                Toast.makeText(context, "已复制选中组件信息", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@Composable
private fun BoundsButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(width = 44.dp, height = 36.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xCC222222))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, color = Color.White, fontSize = 13.sp)
    }
}

private fun collectBounds(node: SemanticsNode, out: MutableList<BoundsItem>, depth: Int) {
    if (depth > 40) return
    val bounds = runCatching { node.boundsInRoot }.getOrNull() ?: return
    if (bounds.width > 1f && bounds.height > 1f) {
        out += BoundsItem(bounds, node, out.size)
    }
    val children = runCatching { node.children }.getOrNull() ?: return
    children.forEach { collectBounds(it, out, depth + 1) }
}

/** 反射拿 Compose 的语义树根节点；不同版本 getter 名带模块后缀，用前缀匹配 */
private fun semanticsRoot(view: View): SemanticsNode? {
    var cls: Class<*>? = view.javaClass
    while (cls != null) {
        val getter = cls.declaredMethods.firstOrNull {
            it.name.startsWith("getSemanticsOwner") && it.parameterCount == 0
        }
        if (getter != null) {
            return runCatching {
                getter.isAccessible = true
                val owner = getter.invoke(view) as? SemanticsOwner
                owner?.rootSemanticsNode
            }.getOrNull()
        }
        cls = cls.superclass
    }
    return null
}

/**
 * 每个序号一种颜色：色相按黄金角 137.5° 递进，保证相邻编号差异最大；
 * 固定高饱和 / 高亮度，避开黑白灰，在深浅两个主题下都看得清。
 */
private fun boundsColor(index: Int): Color {
    val hue = (index * 137.508f) % 360f
    return Color.hsv(hue, 0.85f, 0.95f)
}

private fun colorHex(color: Color): String =
    String.format("#%08X", color.toArgb())

/** 导出所有描边节点到 Download 下的 txt；失败则退回应用外部目录 */
private fun exportBounds(context: Context, items: List<BoundsItem>): String {
    val text = buildString {
        appendLine("SaltUI 组件边框导出")
        appendLine("共 ${items.size} 个节点，序号与界面上的彩色标号一致")
        items.forEachIndexed { i, item ->
            appendLine()
            appendLine("#${i + 1}  颜色 ${colorHex(boundsColor(i))}")
            describeNode(item.node).forEach { appendLine("  $it") }
        }
    }
    val name = "saltui_bounds_${System.currentTimeMillis()}.txt"
    val saved = runCatching {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("插入媒体库失败")
        resolver.openOutputStream(uri)?.use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
        } ?: error("打开输出流失败")
        "已导出到 Download/$name"
    }
    if (saved.isSuccess) return saved.getOrThrow()
    val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        ?: context.filesDir
    val file = File(dir, name)
    return runCatching {
        file.writeText(text)
        "已导出到 ${file.absolutePath}"
    }.getOrElse { "导出失败：${it.message}" }
}

/** 找出坐标点下最深（最上层）的节点 */
private fun deepestNodeAt(node: SemanticsNode, x: Float, y: Float): SemanticsNode? {
    var found: SemanticsNode? = null
    val children = runCatching { node.children }.getOrNull() ?: return null
    children.forEach { child ->
        val bounds = runCatching { child.boundsInRoot }.getOrNull() ?: return@forEach
        if (bounds.width > 1f && bounds.height > 1f && bounds.contains(Offset(x, y))) {
            found = deepestNodeAt(child, x, y) ?: child
        }
    }
    return found
}

/** 组件的可读信息 */
private fun describeNode(node: SemanticsNode): List<String> {
    val bounds = runCatching { node.boundsInRoot }.getOrDefault(Rect.Zero)
    val config = node.config
    val text = runCatching {
        config.getOrNull(SemanticsProperties.Text)?.joinToString(" / ") { it.text }
    }.getOrNull()
    val desc = runCatching {
        config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" / ")
    }.getOrNull()
    val role = runCatching { config.getOrNull(SemanticsProperties.Role)?.toString() }.getOrNull()
    val clickable = runCatching { config.getOrNull(SemanticsActions.OnClick) != null }
        .getOrDefault(false)
    val scrollable = runCatching {
        config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null ||
            config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null
    }.getOrDefault(false)
    val childCount = runCatching { node.children.size }.getOrDefault(0)
    return listOf(
        "组件范围：left=${bounds.left.toInt()} top=${bounds.top.toInt()} " +
            "right=${bounds.right.toInt()} bottom=${bounds.bottom.toInt()}" +
            "（${bounds.width.toInt()}×${bounds.height.toInt()}px）",
        "组件文本：${text ?: "无"}",
        "组件描述：${desc ?: "无"}",
        "角色：${role ?: "无"}　可点击：$clickable　可滚动：$scrollable",
        "节点 id：${node.id}　子节点：$childCount"
    )
}
