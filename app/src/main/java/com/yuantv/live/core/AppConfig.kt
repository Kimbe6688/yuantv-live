package com.yuantv.live.core

/**
 * ★ APP 内置默认订阅源（可多地址，用 || 分隔，依次串行降级）。
 * 本地持久化只存 subUrl 一个字段；把存入值与本常量做「修剪后比对」判断内置/自定义。
 */
object AppConfig {
    // ★ 内置源必须是 M3U（带 tvg-logo 才能显示台标）；TXT 裸源没有台标字段。
    //   gh-proxy 代理 GitHub raw，保证国内可拉取。
    //   2026-11-28 更换为 shanxiunicomlive 源。
    const val DEFAULT_SUB_URL =
        "https://gh-proxy.com/https://raw.githubusercontent.com/Kimbe6688/shanxiunicomlive/main/shanxiunicomlive.m3u"

    /** 上一代内置源（shanxi-iptv-diyp M3U），老用户升级时迁移到新内置源。 */
    const val PREVIOUS_DEFAULT_SUB_URL =
        "https://gh-proxy.com/https://raw.githubusercontent.com/Kimbe6688/shanxi-iptv-diyp/main/%E5%B1%B1%E8%A5%BF%E8%81%94%E9%80%9ADIYP.m3u"

    /** 更老的内置源（TXT 裸源，无 tvg-logo），用于老用户迁移识别。 */
    const val LEGACY_DEFAULT_SUB_URL =
        "https://cdn.jsdelivr.net/gh/Kimbe6688/shanxi-iptv-diyp@main/%E5%B1%B1%E8%A5%BF%E8%81%94%E9%80%9ADIYP.txt"

    /** 修剪首尾空白/换行后比对，当前/上一代/更老内置源都视为「APP内置默认源」。 */
    fun isDefault(raw: String): Boolean {
        val t = raw.trim()
        return t == DEFAULT_SUB_URL || t == PREVIOUS_DEFAULT_SUB_URL || t == LEGACY_DEFAULT_SUB_URL
    }

    /** 把 subUrl 按 || 切成地址数组，去空去重。 */
    fun splitUrls(raw: String): List<String> = raw.split("||")
        .map { it.trim() }.filter { it.isNotBlank() }.distinct()
}
