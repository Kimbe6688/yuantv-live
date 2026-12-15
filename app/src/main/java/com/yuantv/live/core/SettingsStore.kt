package com.yuantv.live.core

import android.content.Context
import org.json.JSONObject

/**
 * 同步可读的轻量设置。启动第一帧就要拿到 lastChannelIndex / autoGroupEnabled，
 * 所以不上 DataStore 的异步 Flow，直接用 SharedPreferences 的同步 get。
 *
 * DIYP 让用户难受的另一点：之前填的源不好改/不好清。这里源地址是一等公民，
 * 设置页可随时编辑、清空、多源排序；清空后启动不会发起任何网络请求。
 */
class SettingsStore(context: Context) {
    private val sp = context.getSharedPreferences("yuantv_live", Context.MODE_PRIVATE)

    /**
     * ★ 订阅地址（单一持久化字段，多地址用 || 分隔，支持内置默认源）。
     * 首次读取时把旧的 source_url + backup_urls 迁移到 subUrl 一次，兼容老用户。
     */
    var subUrl: String
        get() {
            if (!sp.getBoolean("sub_migrated", false)) migrateLegacySource()
            // ★ 老用户迁移：当前源 == 旧内置TXT裸源 → 换成新内置M3U（带 tvg-logo 才能显示台标）。
            //   只迁移"仍是旧内置源"的用户，自定义地址不动。
            val cur = sp.getString("sub_url", "").orEmpty()
            // ★ 全新安装：无本地源配置 → 自动启用 APP 内置源（山西联通），不弹"添加直播源"
            if (cur.isBlank()) {
                sp.edit().putString("sub_url", AppConfig.DEFAULT_SUB_URL).putBoolean("sub_migrated", true).apply()
                return AppConfig.DEFAULT_SUB_URL
            }
            if (cur.trim() == AppConfig.LEGACY_DEFAULT_SUB_URL || cur.trim() == AppConfig.PREVIOUS_DEFAULT_SUB_URL) {
                sp.edit().putString("sub_url", AppConfig.DEFAULT_SUB_URL).apply()
                return AppConfig.DEFAULT_SUB_URL
            }
            return cur
        }
        set(v) = sp.edit().putString("sub_url", v.trim()).putBoolean("sub_migrated", true).apply()

    private fun migrateLegacySource() {
        val oldMain = sp.getString("source_url", "").orEmpty().trim()
        val oldBackup = runCatching {
            val arr = org.json.JSONArray(sp.getString("backup_urls", "[]").orEmpty())
            (0 until arr.length()).map { arr.getString(it).trim() }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
        val joined = (listOf(oldMain) + oldBackup).filter { it.isNotBlank() }.distinct().joinToString("||")
        sp.edit().putString("sub_url", joined).putBoolean("sub_migrated", true).apply()
    }

    /** 兼容别名：sourceUrl 等价于 subUrl 的第一段（过渡用）。 */
    var sourceUrl: String
        get() = AppConfig.splitUrls(subUrl).firstOrNull().orEmpty()
        set(v) = run { subUrl = v }

    /** 兼容别名：backupUrls 等价于 subUrl 的第 2 段起。 */
    var backupUrls: List<String>
        get() = AppConfig.splitUrls(subUrl).drop(1)
        set(v) = run { subUrl = (listOf(sourceUrl) + v).distinct().joinToString("||") }

    var lastChannelIndex: Int
        get() = sp.getInt("last_channel", 0)
        set(v) = sp.edit().putInt("last_channel", v).apply()

    /** ★ 阶段 B 开关，默认 false：App 启动完全不跑分类规则。 */
    var autoGroupEnabled: Boolean
        get() = sp.getBoolean("auto_group", false)
        set(v) = sp.edit().putBoolean("auto_group", v).apply()

    /** 本省手动指定；空字符串 = 自动推断或关闭。 */
    var province: String
        get() = sp.getString("province", "").orEmpty()
        set(v) = sp.edit().putString("province", v.trim()).apply()

    var bootAutoPlay: Boolean
        get() = sp.getBoolean("boot_auto_play", true)
        set(v) = sp.edit().putBoolean("boot_auto_play", v).apply()

    /**
     * ★ 0.6.2 两个显示开关，默认都关 —— 严格按「设置里打开才有」：
     * 没开就一个字都不往画面上加，这是 0.6.0 界面冻结的延续。
     * 打开后由全局 HUD 叠在右上 / 右下，播放全屏和退出确认页都显示。
     */
    var showClock: Boolean
        get() = sp.getBoolean("show_clock", false)
        set(v) = sp.edit().putBoolean("show_clock", v).apply()

    var showBitrate: Boolean
        get() = sp.getBoolean("show_bitrate", false)
        set(v) = sp.edit().putBoolean("show_bitrate", v).apply()

    /** ★ 频道页/退出弹窗焦点指示箭头：默认开（老人辅助识别层，独立于胶囊选中态）。 */
    var showFocusArrow: Boolean
        get() = sp.getBoolean("show_focus_arrow", true)
        set(v) = sp.edit().putBoolean("show_focus_arrow", v).apply()

    /** ★ 光标样式：0 三角 / 1 燕尾 / 2 圆点 / 3 菱形 / 4 竖条，默认 0；关闭后记忆保留。 */
    var focusArrowStyle: Int
        get() = sp.getInt("focus_arrow_style", 0).coerceIn(0, 4)
        set(v) = sp.edit().putInt("focus_arrow_style", v.coerceIn(0, 4)).apply()

    var decoderMode: String
        get() = sp.getString("decoder", "硬解优先").orEmpty()
        set(v) = sp.edit().putString("decoder", v).apply()

    /** DIYP「画面比例」：适应 / 拉伸 / 4:3 / 16:9 循环。 */
    var screenScale: String
        get() = sp.getString("screen_scale", "原始").orEmpty()
        set(v) = sp.edit().putString("screen_scale", v).apply()

    /** DIYP「超时换源」：单源加载超时毫秒数，默认 5 秒。 */
    var timeOutMs: Int
        get() = sp.getInt("time_out_ms", 5000)
        set(v) = sp.edit().putInt("time_out_ms", v).apply()

    /** DIYP「EPG设置」：是否显示节目单信息。 */
    var showEpg: Boolean
        get() = sp.getBoolean("show_epg", true)
        set(v) = sp.edit().putBoolean("show_epg", v).apply()

    /** ★ 钉钉上报防抖：上次订阅拉取结果（"ok"/"fail"），用于判断是否状态翻转。 */
    var lastDingStatus: String
        get() = sp.getString("ding_last_status", "").orEmpty()
        set(v) = sp.edit().putString("ding_last_status", v).apply()

    /** ★ 钉钉上报防抖：上次成功发出的时间戳（毫秒），冷却 5 分钟内不重复发。 */
    var lastDingSentAt: Long
        get() = sp.getLong("ding_last_sent_at", 0L)
        set(v) = sp.edit().putLong("ding_last_sent_at", v).apply()

    /** ★ 钉钉上报防抖：上次上报时的订阅地址，地址变更立即触发。 */
    var lastDingSubUrl: String
        get() = sp.getString("ding_last_sub", "").orEmpty()
        set(v) = sp.edit().putString("ding_last_sub", v).apply()

    /** 豆包控制台：钉钉机器人 access_token。 */
    var dingToken: String
        get() = sp.getString("ding_token", "").orEmpty()
        set(v) = sp.edit().putString("ding_token", v.trim()).apply()

    /** 豆包控制台：是否开启钉钉状态上报。 */
    var dingNotifyEnable: Boolean
        get() = sp.getBoolean("ding_notify", false)
        set(v) = sp.edit().putBoolean("ding_notify", v).apply()

    /** ★ 钉钉上报：是否上报公网 IPv6（关掉后消息里那行显示「已隐藏」）。 */
    var dingReportIpv6: Boolean
        get() = sp.getBoolean("ding_report_ipv6", true)
        set(v) = sp.edit().putBoolean("ding_report_ipv6", v).apply()

    /** 豆包控制台：TXT / M3U 订阅地址（供控制台管理，和 sourceUrl 同步）。 */
    var txtUrl: String
        get() = sp.getString("txt_url", "").orEmpty()
        set(v) = sp.edit().putString("txt_url", v.trim()).apply()

    var m3uUrl: String
        get() = sp.getString("m3u_url", "").orEmpty()
        set(v) = sp.edit().putString("m3u_url", v.trim()).apply()

    /** ★ 分类隐藏：被隐藏的分组名集合（本地持久化，不碰远程源）。 */
    var hiddenGroups: Set<String>
        get() = sp.getStringSet("hidden_groups", emptySet()).orEmpty()
        set(v) = sp.edit().putStringSet("hidden_groups", v).apply()

    // ═══════════ 对标文档10项设置页：新增设置项 ═══════════
    /** 01 订阅源模式：内置默认订阅源 / 自定义订阅源（切换立即拉取对应源并覆盖缓存）。 */
    var subSourceMode: String
        get() = sp.getString("sub_source_mode", "内置默认订阅源").orEmpty()
        set(v) = sp.edit().putString("sub_source_mode", v).apply()

    /**
     * ★ 用户自定义订阅源地址暂存：切到「内置默认订阅源」时把当前 subUrl 存这里，
     *   切回「自定义订阅源」时从此处恢复，避免自定义地址被内置源覆盖后丢失。
     */
    var customSubUrl: String
        get() = sp.getString("custom_sub_url", "").orEmpty()
        set(v) = sp.edit().putString("custom_sub_url", v.trim()).apply()

    /** 02 频道切换模式：默认=上下键仅移焦点按OK才播；直接播放=上下键立即播。 */
    var switchMode: String
        get() = sp.getString("switch_mode", "默认").orEmpty()
        set(v) = sp.edit().putString("switch_mode", v).apply()

    /** 03 超时自动切源：空=关闭，或 "3"/"5"/"8" 秒。 */
    var timeoutSwitchSec: String
        get() = sp.getString("timeout_switch_sec", "").orEmpty()
        set(v) = sp.edit().putString("timeout_switch_sec", v).apply()

    /** 05 字体大小：小 / 默认 / 大（全UI联动缩放）。 */
    var fontScale: String
        get() = sp.getString("font_scale", "默认").orEmpty()
        set(v) = sp.edit().putString("font_scale", v).apply()

    /** 钉钉群机器人的安全关键词（创建机器人时若勾选了"自定义关键词"必须填，
     *  上报内容会自动附带该关键词，否则钉钉返回 errcode=310000 关键词不匹配）。 */
    var dingKeyword: String
        get() = sp.getString("ding_keyword", "上线").orEmpty()   // ★ 用户群机器人关键词="上线"，预置默认值
        set(v) = sp.edit().putString("ding_keyword", v.trim()).apply()

    /** 07 钉钉上报5项状态（✓已上报/✗失败/○未触发），逗号分隔，顺序：启动/设备/网络/订阅/异常。
     *  兼容老数据：历史值「○○○○○」无逗号，读取时按字符展开成 5 项。 */
    var dingStatusFlags: String
        get() {
            val raw = sp.getString("ding_status_flags", "○,○,○,○,○").orEmpty()
            return if (!raw.contains(",") && raw.length == 5)
                raw.map { it.toString() }.joinToString(",")
            else raw
        }
        set(v) = sp.edit().putString("ding_status_flags", v).apply()

    /** 更新钉钉上报状态某一项（0启动/1设备/2网络/3订阅/4异常）。 */
    fun setDingFlag(index: Int, flag: String) {
        val cur = dingStatusFlags.split(",").toMutableList()
        while (cur.size < 5) cur.add("○")
        if (index in 0..4) cur[index] = flag
        dingStatusFlags = cur.take(5).joinToString(",")
    }

    /** 一次成功上报：标记启动/设备/网络/订阅已报✓、异常○；失败：订阅✗、异常✗。 */
    fun markDingReport(success: Boolean) {
        val cur = if (success) listOf("✓", "✓", "✓", "✓", "○")
                  else listOf("✓", "✓", "✓", "✗", "✗")
        dingStatusFlags = cur.joinToString(",")
    }

    // ═══════════ v3 新增设置 ═══════════
    /** v3-03 数字换台开关：关闭后数字键无任何换台响应。默认开。 */
    var digitSwitchEnabled: Boolean
        get() = sp.getBoolean("digit_switch_enabled", true)
        set(v) = sp.edit().putBoolean("digit_switch_enabled", v).apply()

    /** v3-03 双击返回快速退出：开启后播放页一次返回提示、3秒内第二次退出。默认关。 */
    var doubleBackExit: Boolean
        get() = sp.getBoolean("double_back_exit", false)
        set(v) = sp.edit().putBoolean("double_back_exit", v).apply()

    /** v3-02 清晰度偏好：自动（默认）/高清优先/标清优先。 */
    var qualityPref: String
        get() = sp.getString("quality_pref", "自动").orEmpty()
        set(v) = sp.edit().putString("quality_pref", v).apply()

    /** v3-02 音轨选择：自动（默认）/声道一/声道二。 */
    var audioTrack: String
        get() = sp.getString("audio_track", "自动").orEmpty()
        set(v) = sp.edit().putString("audio_track", v).apply()

    /** ★ 菜单面板无操作自动关闭时长（秒），默认 8 秒。 */
    var menuTimeoutSec: Int
        get() = sp.getInt("menu_timeout_sec", 8)
        set(v) = sp.edit().putInt("menu_timeout_sec", v).apply()

    /** ★ 按键学习：厂商自定义「菜单」键的 keyCode；-1 = 用系统默认。 */
    var menuKeyCode: Int
        get() = sp.getInt("menu_key", -1)
        set(v) = sp.edit().putInt("menu_key", v).apply()

    var favorites: Set<String>
        get() = sp.getStringSet("favorites", emptySet()).orEmpty()
        set(v) = sp.edit().putStringSet("favorites", v).apply()

    /** 手动改组表：频道名 -> 分组名。B 阶段用户长按改组后写这里，优先级最高。 */
    var overrides: Map<String, String>
        get() = runCatching {
            val o = JSONObject(sp.getString("overrides", "{}").orEmpty())
            o.keys().asSequence().filter { !it.startsWith("_") }
                .associateWith { o.getString(it) }
        }.getOrDefault(emptyMap())
        set(v) = sp.edit().putString(
            "overrides",
            JSONObject().apply { v.forEach { (k, g) -> put(k, g) } }.toString()
        ).apply()

    fun toggleFavorite(name: String) {
        val s = favorites.toMutableSet()
        if (!s.add(name)) s.remove(name)
        favorites = s
    }

    fun setOverride(name: String, group: String) {
        val m = overrides.toMutableMap()
        m[name] = group
        overrides = m
    }

    /** ★「清空订阅」= 恢复为 APP 内置默认源（规格要求，不是清空成空串）。 */
    fun clearSource() {
        subUrl = AppConfig.DEFAULT_SUB_URL
    }
}
