package com.yuantv.live.core

import android.media.MediaCodecList
import android.os.Build

/**
 * 播放诊断页的真值快照。
 *
 * 原则（照 FireflyTV 踩坑记录里那句）：**每行都来自播放器真值，不做推算；
 * 取不到的显示 0 或「—」，绝不瞎猜**。电视上不方便接 adb，所以把证据直接放到屏幕上。
 */
data class DiagSnapshot(
    val videoMime: String = "—",
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val frameRate: Float = 0f,
    val audioMime: String = "—",
    val decoderCandidates: List<String> = emptyList(),
    val softwareCount: Int = 0,
    val playbackState: String = "空闲",
    val bufferedMs: Long = 0L,
    /** ★ 直播延迟：当前播放位置落后直播边缘的毫秒数（点播为 -1）。 */
    val liveOffsetMs: Long = -1L,
    val lastError: String = "",
    val decoderMode: String = "智能解码",
    val sourceSummary: String = "",
    /** 后台刷新的静默记录：只在这里和设置页可查，日常屏幕上不显示。 */
    val lastRefreshNote: String = "",
    /** 真实下行码率 kbps（来自 AnalyticsListener 的 bytesLoaded，不是带宽估计）。 */
    val bitrateKbps: Long = 0L,
    /** 本次运行累计读取字节。 */
    val trafficBytes: Long = 0L,
    val channel: String = "",
    val line: String = "",
    val device: String = "${Build.MANUFACTURER} ${Build.MODEL}",
    val android: String = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
    val abi: String = Build.SUPPORTED_ABIS.joinToString(" / "),
) {
    val videoSize: String
        get() = if (videoWidth > 0 && videoHeight > 0) "${videoWidth}×${videoHeight}" else "—"

    /** 判据按优先级排，和 4K 归因那套思路一致：先排除硬失败，再看缓冲，再看编码缺口。 */
    val verdict: String
        get() = when {
            lastError.isNotBlank() ->
                "播放失败：$lastError。可试下一条线路，或把解码切到「软解优先」。"
            playbackState == "缓冲中" && bufferedMs < 1_500L ->
                "缓冲见底：网络或源服务器跟不上，换线路 / 换源，别等它自己恢复。"
            riskyAudio && softwareCount == 0 ->
                "有画面没声音风险：本机没有 ${audioMime} 的软解兜底。盒子上 MP2 / AC-3 常见于直播流，建议切「软解优先」或启用 FFmpeg 扩展。"
            videoWidth >= 3840 && decoderMode == "硬解优先" ->
                "4K 硬解完全取决于设备芯片。花屏 / 掉帧时切「智能解码」，或选 1080p / H.264 线路。"
            videoMime != "—" && decoderCandidates.isEmpty() ->
                "本机找不到 ${videoMime} 的解码器，需要软解扩展兜底。"
            playbackState == "播放中" ->
                "播放链路正常。硬解选码器见下方候选列表。"
            else ->
                "等待首帧；取不到的真值显示 0 / —，不推算。"
        }

    private val riskyAudio: Boolean
        get() {
            val m = audioMime.lowercase()
            return listOf("mp2", "ac-3", "ec-3", "dts", "mp1").any { m.contains(it) }
        }
}

/** 码率：>=1000 kbps 显示 Mbps，否则 kbps。 */
fun formatBitrate(kbps: Long): String =
    if (kbps >= 1000) "%.2f Mbps".format(kbps / 1000.0) else "$kbps kbps"

/** 累计流量：对应退出页右下角那个 0.00MB。 */
fun formatTrafficMB(bytes: Long): String = "%.2f MB".format(bytes / 1024.0 / 1024.0)

/** ★ 实时下载速度（用户规格：右下角显示实时速度，非累计流量）。
 *   换算：kbps ÷ 8 = KB/s（8 bit = 1 byte），KB/s ÷ 1024 = MB/s。
 *   之前误用 kbps÷1024 当 MB/s，少了 ÷8，速度被放大 8 倍（已修正）。
 */
fun formatSpeed(kbps: Long): String {
    val kbPerSec = kbps / 8f                 // KB/s
    return if (kbPerSec >= 1024f) "%.2f MB/s".format(kbPerSec / 1024f)
    else "%.0f KB/s".format(kbPerSec)
}

/** 列出本机对某个 mimeType 可用的解码器名（平台 API，零风险）。 */
fun codecCandidates(mime: String): List<String> = runCatching {
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .filter { !it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, true) } }
        .map { it.name }
}.getOrDefault(emptyList())

/** 软件解码器识别：只用来做「软解优先 / 硬解优先」的过滤，不参与能力判定。 */
fun isSoftwareCodec(name: String): Boolean {
    val n = name.lowercase()
    return n.startsWith("omx.google.") || n.startsWith("c2.android.") ||
        n.contains("ffmpeg") || n.contains(".sw.") || n.contains("software") ||
        n.contains("avcodec")
}
