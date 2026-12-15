package com.yuantv.live.core

/**
 * 一个频道 = 名称 + 播放地址。
 * ★ 设计原则（用户明确要求）：源里每一行就是一个独立频道，不做同名合并——
 *   老人直接选台，不用进「线路设置」切换。同名不同地址用 -1/-2 后缀区分。
 */
data class Channel(
    val name: String,
    val urls: List<String>,
    val clean: String = name,
    val hint: String = "",
    val logo: String? = null,
    val no: String = "",   // 源里的频道号（如 "001"），UI 优先显示它
    val extraHints: List<String> = emptyList(),  // ★ 同频道在源里出现在多个分组时，记录额外分组
    // ★ v3 同频道高清/标清降级：tvg-name 配对键 + 画质标记
    val tvgName: String = "",
    val quality: String = "",   // "hd" / "sd" / ""
    val tvgId: String = "",     // 稳定键：台标按此命名/生成，多源和重命名都不失效
)

/** 上次成功拉取的列表快照。App 启动先读它，网络刷新永远不阻塞它。 */
data class Snapshot(
    val channels: List<Channel>,
    val fetchedAt: Long,
    val sourceUrl: String,
)

/** 启动阶段，用于 UI 与日志。PLAYING_CACHED 表示「画面已经出来，后台还在刷」。 */
enum class BootPhase { EMPTY, PLAYING_CACHED, REFRESH_OK, REFRESH_FAILED }

/**
 * ★ 开机检测闪屏阶段（仅已配源时显示，全程 ≤10 秒）：
 *  CHECK_NET 正在检查网络连接 → REFRESH 正在更新订阅源 → DONE/FAILED 更新结果
 *  → REPORT 状态上报成功 → FINISH 收起闪屏。IDLE=无源（2 秒简单闪屏）。
 */
enum class BootStage {
    IDLE, CHECK_NET, REFRESH, DONE, FAILED, REPORT, FINISH
}

data class EpgLine(val title: String, val start: String, val end: String)
