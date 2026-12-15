package com.yuantv.live.core

import android.content.Context
import org.json.JSONObject

/**
 * ★ 阶段 B：自动分组引擎，默认关闭（SettingsStore.autoGroupEnabled = false）。
 * 阶段 A 的启动链路完全不碰这个类；只有用户在设置里打开「自动分组」才调用 groupAll()。
 *
 * 规则优先级：手动改组 > 源自带分组 > 本省 > 有序规则 > 其他(兜底)。
 * 本省必须排在卫视/影院之前，否则「山西卫视HD」「山西影视HD」会被抢走。
 */
data class Rule(
    val group: String,
    val pattern: String,
    val priority: Int,
    val enabled: Boolean = true,
    val special: String? = null,
)

data class CategoryConfig(val groups: List<String>, val rules: List<Rule>, val province: String)
data class Classified(val channel: Channel, val group: String, val matchedBy: String)

class ChannelClassifier(
    private val config: CategoryConfig,
    private val overrides: Map<String, String> = emptyMap(),
    private val provinceOverride: String? = null,
) {
    companion object {
        fun fromAssets(context: Context, provinceOverride: String? = null, overrides: Map<String, String> = emptyMap()): ChannelClassifier {
            val text = context.assets.open("rules.json").bufferedReader().use { it.readText() }
            val root = JSONObject(text)
            val groups = root.getJSONArray("groups").let { a -> (0 until a.length()).map { a.getString(it) } }
            val rules = root.getJSONArray("rules").let { a ->
                (0 until a.length()).map { i ->
                    val o = a.getJSONObject(i)
                    Rule(
                        group = o.getString("group"),
                        pattern = o.getString("pattern"),
                        priority = o.optInt("priority", 100),
                        enabled = o.optBoolean("enabled", true),
                        special = o.optString("special", "").takeIf { it.isNotEmpty() },
                    )
                }
            }
            return ChannelClassifier(
                CategoryConfig(groups, rules, root.optString("province", "auto")),
                overrides,
                provinceOverride?.takeIf { it.isNotEmpty() },
            )
        }
    }

    private val provinces = listOf(
        "北京", "天津", "河北", "山西", "内蒙古", "辽宁", "吉林", "黑龙江",
        "上海", "江苏", "浙江", "安徽", "福建", "江西", "山东", "河南",
        "湖北", "湖南", "广东", "广西", "海南", "重庆", "四川", "贵州",
        "云南", "西藏", "陕西", "甘肃", "青海", "宁夏", "新疆",
    )
    private val central = Regex("""(?i)(CCTV|央视|中央电视|总台)""")

    var province: String = provinceOverride ?: if (config.province == "auto") "" else config.province
        private set

    /** 要求命中 ≥2 次且明显多于第二名才自动认本省；样本少或平局就关掉，避免把外省卫视误判。 */
    fun guessProvince(channels: List<Channel>): String {
        if (provinceOverride != null) return provinceOverride
        val counter = provinces.associateWith { p -> channels.count { p in it.name } }.filterValues { it > 0 }
        val top = counter.entries.sortedByDescending { it.value }
        val best = top.firstOrNull() ?: return "".also { province = "" }
        val ambiguous = best.value < 2 || (top.size > 1 && top[1].value == best.value)
        province = if (ambiguous) "" else best.key
        return province
    }

    fun classify(ch: Channel): Classified {
        overrides[ch.name]?.let { return Classified(ch, norm(it), "override") }
        overrides[ch.clean]?.let { return Classified(ch, norm(it), "override") }
        if (ch.hint.isNotEmpty() && config.groups.contains(ch.hint)) return Classified(ch, ch.hint, "source-hint")
        if (province.isNotEmpty() && province in ch.name && !central.containsMatchIn(ch.name))
            return Classified(ch, "本省", "province")
        config.rules.filter { it.enabled && it.special != "province" }
            .sortedBy { it.priority }
            .forEach { r ->
                if (Regex(r.pattern, RegexOption.IGNORE_CASE).containsMatchIn(ch.name))
                    return Classified(ch, norm(r.group), "rule:${r.group}")
            }
        return Classified(ch, "其他", "fallback")
    }

    fun groupAll(channels: List<Channel>): List<Pair<String, List<Classified>>> {
        guessProvince(channels)
        val buckets = LinkedHashMap<String, MutableList<Classified>>()
        config.groups.forEach { buckets[it] = mutableListOf() }
        channels.forEach { c -> val x = classify(c); buckets.getOrPut(x.group) { mutableListOf() }.add(x) }
        return buckets.filterValues { it.isNotEmpty() }.toList()
    }

    private fun norm(g: String) = if (config.groups.contains(g)) g else "其他"
}
