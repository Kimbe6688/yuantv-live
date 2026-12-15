package com.yuantv.live.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Palette = darkColorScheme(
    primary = Color(0xFF5BB4E8),
    onPrimary = Color.White,
    background = Color(0xFF0B0E14),
    surface = Color(0xFF18202C),
    onSurface = Color(0xFFE8EEF6),
)

@Composable
fun YuanTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Palette, content = content)
}

val PanelBg = Color(0xE610131A)
val SelectedBg = Color(0xFF1B6FA8)
val RowBg = Color(0xFF243447)
val Muted = Color(0xFF9FB3C8)

/* ═══════════════════════════════════════════════════════════════
 * ★ 频道页 + 退出弹窗 统一配色（用户整改方案 2026-11-27）
 *   仅这两个页面使用；其它页面保持原样。全程只用这一套蓝，禁止杂色。
 * ═══════════════════════════════════════════════════════════════ */
/** 页面底层背景：炭灰暗蓝，低饱和，暗光不刺眼 */
val ChannelBg = Color(0xFF171C28)
/** 列表条目常规底色：比底层略亮，微弱区分 */
val ChannelRowBg = Color(0xFF1C2331)
/** 次要文字：频道编号/星标/标签小字，浅灰蓝低对比 */
val ChannelMuted = Color(0xFFA0B4D0)
/** 主文字：分类名/频道名，纯白 */
val ChannelText = Color(0xFFFFFFFF)
/** 主主题蓝：选中/光标箭头唯一蓝 */
val ChannelBlue = Color(0xFF0096FF)
/** 发光光晕：柔和外发光，统一透明度 */
val ChannelGlow = Color(0x590096FF)   // rgba(0,150,255,0.35) = 0x59
/** 次级弱化：分类胶囊底（非当前面板） */
val ChannelRailWeakBg = Color(0xFF243247)
/** 次级弱化：分类文字（非当前面板） */
val ChannelRailWeakText = Color(0xFFB0BCD0)
/** 次级弱化：频道边框（非当前面板） */
val ChannelRowWeakBorder = Color(0xFF2B3950)
/** 台标小标签底色 */
val ChannelLogoTint = Color(0xFF22334C)
/** 退出弹窗半透明蒙版 rgba(13,17,24,0.85) */
val ExitVeil = Color(0xD90D1118)
