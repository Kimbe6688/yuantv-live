package com.yuantv.live.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuantv.live.core.formatSpeed
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ★ 0.6.2 全局显示叠层：右上角时间、右下角速度。
 *
 * 关键语义（上一版理解偏了，这版改正）：这两样**不是退出确认页自带的**，
 * 而是「设置菜单里打开『显示时间』『显示速度』才出现」的全局开关。
 * 所以它们由 SettingsStore 的两个布尔控制，默认都关 —— 没打开时屏幕上
 * 一个字都不多，延续 0.6.0 的界面冻结。
 *
 * 打开后：播放全屏和退出确认页都显示；设置 / 列表 / 诊断等浮层打开时隐藏，
 * 免得压在面板右侧挡操作。诊断页里本来就有「码率」那一行，不受开关影响。
 *
 * 右下角同时给「实时速度 + 累计流量」：参照图里写的是 0.00MB，用户说的是
 * 「速度显示」，两者都给，由同一个开关管。速度来自 AnalyticsListener 的
 * 实际字节数，不是带宽估计。
 */
@Composable
fun ClockBitrateHud(
    showClock: Boolean,
    showBitrate: Boolean,
    bitrateKbps: Long,
    trafficBytes: Long,
    compact: Boolean,
) {
    if (!showClock && !showBitrate) return

    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val clock by produceState(initialValue = fmt.format(Date())) {
        while (true) { value = fmt.format(Date()); delay(1_000L) }
    }
    val dim = Color(0xFF6B7684)
    val size = if (compact) 13.sp else 18.sp
    val edge = if (compact) 14.dp else 30.dp

    Box(Modifier.fillMaxSize()) {
        if (showClock) {
            Text(
                clock, fontSize = size, color = dim,
                modifier = Modifier.align(Alignment.TopEnd)
                    .padding(top = if (compact) 14.dp else 22.dp, end = edge),
            )
        }
        if (showBitrate) {
            // ★ 用户规格：显示实时下载速度（KB/s 或 MB/s），不是累计流量
            Text(
                formatSpeed(bitrateKbps),
                fontSize = size, color = dim, maxLines = 1,
                modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(bottom = if (compact) 14.dp else 22.dp, end = edge),
            )
        }
    }
}
