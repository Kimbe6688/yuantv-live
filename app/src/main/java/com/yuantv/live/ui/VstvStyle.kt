package com.yuantv.live.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuantv.live.core.BootViewModel

/**
 * ★ VsTV 首次无源弹框（严格照截图 e53bfd / d4c689 复刻）：
 *  深色大圆角卡片，标题「添加直播源」+ 副标题 + 关闭 X，
 *  2 个方式卡片（按用户要求只要手机扫码、输入地址）：
 *   手机扫码：用手机填地址推送到电视；输入地址：直接输入或粘贴直播源网址。
 */
@Composable
fun AddSourceDialog(vm: BootViewModel, compact: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Color(0xCC000000))
        .pointerInput(Unit) { detectTapGestures(onTap = {}) },   // 吞掉点击，防止穿透换台
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxWidth(if (compact) 0.94f else 0.72f)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF2A2E36))
                .padding(if (compact) 20.dp else 30.dp),
        ) {
            Column {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text("添加直播源", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Spacer(Modifier.height(6.dp))
                        Text("还没有直播源，选一种方式添加", fontSize = 15.sp, color = Color(0xFF9AA4B2))
                    }
                    Box(Modifier.size(38.dp).clip(RoundedCornerShape(19.dp))
                        .background(Color(0x33FFFFFF)).clickable { vm.dismissAddSourceDialog() },
                        contentAlignment = Alignment.Center,
                    ) { Text("×", fontSize = 22.sp, color = Color.White) }
                }
                Spacer(Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    // ★ 遥控器焦点：左右切 addSourceFocus、OK确认（onKey 里处理），与触摸等效
                    AddCard(Icons.Filled.Place, "手机扫码", "用手机填写地址，推送到电视", true,
                        focused = vm.state.addSourceFocus == 0) {
                        vm.confirmAddSourceFocus(0)
                    }
                    AddCard(Icons.Filled.Edit, "输入地址", "直接输入或粘贴直播源网址", false,
                        focused = vm.state.addSourceFocus == 1) {
                        vm.confirmAddSourceFocus(1)
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.AddCard(
    icon: ImageVector, title: String, sub: String, primary: Boolean,
    focused: Boolean = false, onClick: () -> Unit,
) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
            // ★ 未选中卡片用蓝灰而非纯深灰，避免看起来像"灰色不可用"
            .background(if (primary) Color(0xFF1554A8) else Color(0xFF2E4A6B))
            .then(if (focused) Modifier.border(3.dp, Color(0xFFFFFFFF), RoundedCornerShape(18.dp)) else Modifier)
            .clickable(onClick = onClick)
            .padding(vertical = 30.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = if (primary) Color(0xFF9ECBFF) else Color(0xFFB8C6E0),
            modifier = Modifier.size(42.dp))
        Spacer(Modifier.height(16.dp))
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold,
            color = if (primary) Color.White else Color(0xFFE6E6E6))
        Spacer(Modifier.height(8.dp))
        Text(sub, fontSize = 13.sp, color = if (primary) Color(0xFFBBD6FF) else Color(0xFF9AA4B2))
    }
}
