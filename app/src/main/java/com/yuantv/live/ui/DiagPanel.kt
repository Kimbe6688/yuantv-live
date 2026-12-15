package com.yuantv.live.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuantv.live.core.BootViewModel
import com.yuantv.live.core.DiagSnapshot
import com.yuantv.live.core.formatBitrate
import com.yuantv.live.core.formatTrafficMB
import kotlinx.coroutines.delay

/**
 * 播放诊断页：双击遥控器的「菜单 / 设置 / 信息」键打开，OK 或返回键关闭，30 秒自动关。
 * 每行都来自播放器真值或平台能力查询，取不到就显示 0 / —，不推算。
 */
@Composable
fun DiagPanel(vm: BootViewModel, width: Dp) {
    val d: DiagSnapshot = vm.state.diag

    // 参照 FireflyTV：诊断页不常驻，30 秒后自己收起，免得老人不知道怎么退
    LaunchedEffect(Unit) {
        delay(30_000L)
        vm.closeDiag()
    }

    Column(
        Modifier
            .width(width)
            .fillMaxHeight()
            .background(PanelBg)
            .padding(horizontal = 22.dp, vertical = 22.dp),
    ) {
        Text("播放诊断", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Spacer(Modifier.height(4.dp))
        Text("双击菜单 / 设置 / 信息键打开 · OK 或返回键关闭 · 30 秒自动收起",
            fontSize = 12.sp, color = Muted)
        Spacer(Modifier.height(14.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            item { DiagRow("设备", "${d.device} · ${d.android}") }
            item { DiagRow("架构", d.abi) }
            item { DiagRow("解码方式", d.decoderMode) }
            item { DiagRow("画面", "${d.videoSize} · ${d.videoMime}") }
            item { DiagRow("片源帧率", if (d.frameRate > 0f) "%.1f 帧/秒".format(d.frameRate) else "0（源未提供）") }
            item { DiagRow("音频", d.audioMime) }
            item { DiagRow("码率", "${formatBitrate(d.bitrateKbps)} · 累计 ${formatTrafficMB(d.trafficBytes)}") }
            item { DiagRow("播放状态", "${d.playbackState} · 缓冲 ${d.bufferedMs} ms") }
            item { DiagRow("解码候选", if (d.decoderCandidates.isEmpty()) "—" else
                "${d.decoderCandidates.size} 个（软解 ${d.softwareCount}）") }
            d.decoderCandidates.forEach { c ->
                item { DiagRow("", c, small = true) }
            }
            item { DiagRow("当前内容", "${d.channel} · ${d.line}") }
            item { DiagRow("订阅状态", d.sourceSummary.ifEmpty { "本地推送 / 未设置" }) }
            item { DiagRow("上次刷新", d.lastRefreshNote.ifEmpty { "—（失败也是静默的）" }) }
            if (d.lastError.isNotBlank()) item { DiagRow("最近错误", d.lastError) }
        }

        Spacer(Modifier.height(10.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .background(Color(0xFF123A2A))
                .padding(14.dp),
        ) {
            Text("结论", fontSize = 13.sp, color = Color(0xFF8EF0BB))
            Spacer(Modifier.height(4.dp))
            Text(d.verdict, fontSize = 15.sp, color = Color.White)
        }
        Spacer(Modifier.height(8.dp))
        Text("取自 Media3 videoFormat / audioFormat / playbackState 与本机 MediaCodecList；没有测速、没有推算。",
            fontSize = 11.sp, color = Muted)
    }
}

@Composable
private fun DiagRow(label: String, value: String, small: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        if (label.isNotEmpty()) {
            Text(label, fontSize = if (small) 12.sp else 13.sp, color = Muted,
                modifier = Modifier.width(84.dp))
        } else {
            Spacer(Modifier.width(84.dp))
        }
        Text(value, fontSize = if (small) 12.sp else 14.sp, color = Color.White)
    }
}

/**
 * ★ 按键学习：有些厂商遥控器的「菜单」键报的不是 KEYCODE_MENU。
 * 设置里点这一行 → 按一下那个键 → App 记住 keyCode，之后一律当菜单键用。
 * 导航键 / 数字键 / 返回键会被拒绝，避免把换台键学成设置键把整机弄瘫。
 */
@Composable
fun KeyLearnPanel(vm: BootViewModel, width: Dp) {
    val learned = vm.settings.menuKeyCode
    val label = if (learned > 0) KeyEvent.keyCodeToString(learned) else "未学习（用系统默认）"

    Column(
        Modifier
            .width(width)
            .fillMaxHeight()
            .background(PanelBg)
            .padding(horizontal = 22.dp, vertical = 26.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("学习菜单键", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Spacer(Modifier.height(14.dp))
        Text("如果按遥控器上的「菜单 / 设置」键没反应，多半是它报的键码不标准。",
            fontSize = 15.sp, color = Color.White)
        Spacer(Modifier.height(20.dp))
        Text("现在请按一下那个键。", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color(0xFF5BB4E8))
        Spacer(Modifier.height(16.dp))
        DiagRow("当前已学", label)
        Spacer(Modifier.height(12.dp))
        Text("不会记录：方向键、OK、数字键、频道键、返回键。\n按返回键取消，或到设置里选「恢复默认菜单键」。",
            fontSize = 13.sp, color = Muted)
        Spacer(Modifier.height(24.dp))
        Text("这个键只在本机生效，不会上传，也不会改系统按键。",
            fontSize = 12.sp, color = Muted)
    }
}
