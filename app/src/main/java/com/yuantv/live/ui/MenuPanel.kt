package com.yuantv.live.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuantv.live.core.BootViewModel

/**
 * ★ 菜单面板：主菜单贴右侧竖列（DIYP 风格）；二级子面板贴着主菜单的【左侧】展开，
 *   两者用 Row 并排、物理不重叠（之前用 padding 偏移导致子面板被主菜单盖住，已修复）。
 */
@Composable
fun MenuPanel(vm: BootViewModel, compact: Boolean) {
    val s = vm.state
    val panelW = if (compact) 230.dp else 320.dp
    val subW = if (compact) 170.dp else 220.dp
    val gold = Color(0xFFFFB865)
    val panelBg = Color(0xE6121824)
    val selectedBg = Color(0xFF00A8E8)

    Box(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .wrapContentWidth()
                .padding(end = if (compact) 12.dp else 32.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 二级子面板（主菜单左侧展开）
            if (s.menuSub >= 0) {
                // ★ 和画面比例完全一样的左侧子面板；分类管理时内容是源分类名（动态，不写死）
                val isDecoder = vm.menuRows[s.menuFocus] == "解码模式"
                val count = (0..vm.submenuMaxCount()).toList()
                Column(
                    modifier = Modifier.width(subW).wrapContentHeight()
                        .clip(RoundedCornerShape(14.dp)).background(panelBg).padding(14.dp),
                ) {
                    if (isDecoder) {
                        Text("硬解流畅省电；卡顿/花屏/无声时切软解", fontSize = 12.sp, color = gold, lineHeight = 16.sp)
                        Spacer(Modifier.height(8.dp))
                    }
                    count.forEach { i ->
                        val on = i == s.menuSub
                        val label = vm.submenuLabel(i)
                        // ★ 分类管理：已隐藏的分类灰色+删除线（DIYP 风格，可连续隐藏/恢复多个）
                        val hidden = vm.menuRows[s.menuFocus] == "分类管理" && vm.isGroupHidden(label)
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                .background(if (on) selectedBg else Color.Transparent)
                                .clickable { vm.onMenuSubClick(i) }
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(label, fontSize = if (compact) 16.sp else 18.sp,
                                fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                                color = if (hidden) Color(0xFF808C99) else Color.White,
                                textDecoration = if (hidden) TextDecoration.LineThrough else null,
                                maxLines = 1)
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
            // 主菜单（右侧竖列）—— DIYP layout0020 实证：左侧一条竖线
            Row(modifier = Modifier.width(panelW).wrapContentHeight()
                .clip(RoundedCornerShape(16.dp)).background(panelBg)) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(Color(0xFF00A6FF)))  // DIYP 左侧竖线
            Column(modifier = Modifier.weight(1f).padding(18.dp)) {
                Text("设置", fontSize = 23.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(Modifier.height(10.dp))
                vm.menuRows.forEachIndexed { i, label ->
                    val on = i == s.menuFocus
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(if (on) selectedBg else Color.Transparent)
                            .clickable { vm.onMenuRowClick(i) }
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, fontSize = if (compact) 18.sp else 21.sp,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                            color = Color.White, maxLines = 1)
                    }
                    Spacer(Modifier.height(5.dp))
                }
                Spacer(Modifier.height(6.dp))
                Text("返回键回到上一级 · 菜单键关闭", fontSize = 11.sp, color = Color(0xFF9FB3C8))
            }
            }
        }
    }
}
