package com.rainw.saltui.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/** 侧栏按键配置：顺序（包含“更多”且永远在最后）、自定义显示名称、隐藏与收起状态 */
data class SidebarKeyConfig(
    val order: List<String> = emptyList(),
    val labels: Map<String, String> = emptyMap(),
    val hidden: Set<String> = emptySet(),
    val collapsed: Set<String> = emptySet()
) {
    fun labelOf(id: String, defaultLabel: String): String =
        labels[id]?.takeIf { it.isNotBlank() } ?: defaultLabel

    fun isHidden(id: String): Boolean = id in hidden

    fun isCollapsed(id: String): Boolean = id in collapsed
}

/**
 * 自定义侧栏按键的本地存储。
 * 账号、歌单等页面按键用 SaltPage 的枚举名作为 id，“更多”键用固定 id。
 */
object SidebarKeyStore {

    const val MoreId = "More"
    private const val PREFS = "sidebar_keys"
    private const val KEY_ORDER = "order"
    private const val KEY_LABELS = "labels"
    private const val KEY_HIDDEN = "hidden"
    private const val KEY_COLLAPSED = "collapsed"

    var config by mutableStateOf(SidebarKeyConfig())
        private set

    private var prefs: SharedPreferences? = null
    private var defaultOrder: List<String> = emptyList()

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        val order = p.getString(KEY_ORDER, "")
            .orEmpty()
            .split(',')
            .filter { it.isNotBlank() }
        val labels = mutableMapOf<String, String>()
        val rawLabels = p.getString(KEY_LABELS, null)
        if (rawLabels != null) {
            runCatching {
                val obj = JSONObject(rawLabels)
                obj.keys().forEach { key ->
                    val value = obj.optString(key, "")
                    if (value.isNotBlank()) labels[key] = value
                }
            }
        }
        val hidden = p.getStringSet(KEY_HIDDEN, emptySet()).orEmpty().toSet()
        val collapsed = p.getStringSet(KEY_COLLAPSED, emptySet()).orEmpty().toSet()
        config = SidebarKeyConfig(order, labels, hidden, collapsed)
    }

    /** 把本地保存的顺序与当前版本实际存在的页面合并，“更多”键永远排在最后 */
    fun normalize(validPageIds: List<String>) {
        defaultOrder = validPageIds + MoreId
        val saved = config.order.filter { it in validPageIds || it == MoreId }.distinct()
        val order = saved.filter { it != MoreId } +
            validPageIds.filter { it !in saved } +
            MoreId
        val hidden = config.hidden.filter { it in validPageIds || it == MoreId }.toSet()
        val collapsed = config.collapsed
            .filter { it in validPageIds && it !in hidden }
            .toSet()
        val labels = config.labels.filterKeys { it in validPageIds || it == MoreId }
        config = config.copy(order = order, labels = labels, hidden = hidden, collapsed = collapsed)
    }

    /** 保存某个按键的改名、隐藏、收起设置；隐藏与收起互斥 */
    fun applyEdit(
        id: String,
        label: String,
        defaultLabel: String,
        hidden: Boolean,
        collapsed: Boolean
    ) {
        val trimmed = label.trim()
        val nextLabels = config.labels.toMutableMap()
        if (trimmed.isEmpty() || trimmed == defaultLabel) {
            nextLabels.remove(id)
        } else {
            nextLabels[id] = trimmed
        }
        val nextHidden = config.hidden.toMutableSet()
        val nextCollapsed = config.collapsed.toMutableSet()
        if (hidden) {
            nextHidden.add(id)
            nextCollapsed.remove(id)
        } else {
            nextHidden.remove(id)
            if (collapsed && id != MoreId) {
                nextCollapsed.add(id)
            } else {
                nextCollapsed.remove(id)
            }
        }
        update(
            config.copy(
                labels = nextLabels,
                hidden = nextHidden,
                collapsed = nextCollapsed
            )
        )
    }

    /** 恢复默认：原始顺序，清空自定义名称、隐藏与收起状态 */
    fun reset() {
        val order = defaultOrder.ifEmpty {
            config.order.filter { it != MoreId } + MoreId
        }
        update(SidebarKeyConfig(order = order))
    }

    /** 把普通按键拖到指定顺序（targetIndex 不包含“更多”键） */
    fun move(id: String, targetIndex: Int) {
        val normal = config.order.filter { it != MoreId }.toMutableList()
        val from = normal.indexOf(id)
        if (from < 0) return
        val to = targetIndex.coerceIn(0, normal.lastIndex)
        if (from == to) return
        val moved = normal.removeAt(from)
        normal.add(to, moved)
        update(config.copy(order = normal + MoreId))
    }

    private fun update(next: SidebarKeyConfig) {
        config = next
        save()
    }

    private fun save() {
        val labelsJson = JSONObject()
        config.labels.forEach { (key, value) -> labelsJson.put(key, value) }
        prefs?.edit()
            ?.putString(KEY_ORDER, config.order.joinToString(","))
            ?.putString(KEY_LABELS, labelsJson.toString())
            ?.putStringSet(KEY_HIDDEN, config.hidden.toSet())
            ?.putStringSet(KEY_COLLAPSED, config.collapsed.toSet())
            ?.apply()
    }
}
