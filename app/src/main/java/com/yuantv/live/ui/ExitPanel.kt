package com.yuantv.live.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuantv.live.core.BootViewModel

/**
 * ★ 返回确认页：顶部随机吉祥字画（4张卷轴，彩蛋），底部两个固定按钮。
 *
 * 硬性要求（用户规格）：
 *  - 4张图容器尺寸统一、图片区上下留白对齐 → 用固定高度 Box + ContentScale.Fit
 *  - 底部按钮位置/大小/样式/焦点样式完全固定，不随图片变化移动 → 按钮 Row 独立于图片区
 *  - 蒙版：炭灰暗蓝（低饱和暗蓝），固定色不跟随主题；设置页/侧边菜单仍用原蓝色透明
 *  - 焦点默认第一个按钮，上下切换，OK确认，返回关闭
 */
@Composable
fun ExitPanel(vm: BootViewModel, compact: Boolean) {
    val s = vm.state
    // ★ 整改方案统一配色：弹窗蒙版 rgba(13,17,24,0.85)，选项复用一级高亮/次级弱化
    val veil = ExitVeil
    val cardOn = ChannelText        // 一级高亮按钮：白底黑字
    val textOn = Color(0xFF121212)
    val textMain = ChannelText
    val textSub = ChannelMuted
    val weakBg = ChannelRailWeakBg  // 次级弱化按钮底
    val weakText = ChannelRailWeakText.copy(alpha = 0.72f)
    val arrowH = if (compact) 40.dp else 50.dp

    val scrolls = listOf(
        com.yuantv.live.R.drawable.scroll_heshun,        // 和顺
        com.yuantv.live.R.drawable.scroll_tianguan,      // 天官赐福
        com.yuantv.live.R.drawable.scroll_pingan,        // 平安
        com.yuantv.live.R.drawable.scroll_pingan_xile,   // 平安喜樂（概率高）
    )
    val idx = s.exitScrollIndex.coerceIn(0, scrolls.lastIndex)

    var rootX by remember { mutableFloatStateOf(0f) }
    var rootY by remember { mutableFloatStateOf(0f) }
    BoxWithConstraints(Modifier.fillMaxSize().background(veil)
        .onGloballyPositioned { c: androidx.compose.ui.layout.LayoutCoordinates ->
            val p = c.positionInRoot(); rootX = p.x; rootY = p.y
        }) {
        // ★ 布局（用户最新规格，按屏高比例，任何横屏都协调）：
        //   - 卷轴：距顶 11%，不要贴顶（上方留白明显）；
        //   - 按钮+提示文字成一组下移、彼此靠近，整组距底 15%，不压底边；
        //   - 卷轴与按钮之间拉大间距，按钮不再孤零零悬在正中。
        //   按钮尺寸/样式/配色与焦点逻辑（默认继续观看、左右切、OK确认、返回关闭）全部不变。
        val H = maxHeight

        // 上部：卷轴（距顶 11%，高度屏高 22%）
        Box(
            Modifier.align(Alignment.TopCenter).offset(y = H * 0.11f)
                .fillMaxWidth(0.80f).height(H * 0.22f),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(scrolls[idx]),
                contentDescription = "吉祥字画",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        }

        // 下部：两个按钮与提示小字成组，整体下移靠近，距底 15%
        var btnCenterY by remember { mutableFloatStateOf(0f) }
        var rowLeftX by remember { mutableFloatStateOf(0f) }
        var rowRightX by remember { mutableFloatStateOf(0f) }
        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = H * 0.15f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (compact) 16.dp else 24.dp),
                modifier = Modifier.onGloballyPositioned { coords: androidx.compose.ui.layout.LayoutCoordinates ->
                    val p = coords.positionInRoot()
                    btnCenterY = p.y - rootY + coords.size.height / 2f
                },
            ) {
                Box(Modifier.onGloballyPositioned { coords: androidx.compose.ui.layout.LayoutCoordinates ->
                    rowLeftX = coords.positionInRoot().x - rootX
                }) {
                    ExitButton("继续观看", selected = s.exitFocus == 0, compact = compact,
                        onColor = cardOn, onText = textOn, offText = weakText, weakBg = weakBg) { vm.onExitTap(0) }
                }
                Box(Modifier.onGloballyPositioned { coords: androidx.compose.ui.layout.LayoutCoordinates ->
                    rowRightX = coords.positionInRoot().x - rootX
                }) {
                    ExitButton("退出软件", selected = s.exitFocus == 1, compact = compact,
                        onColor = cardOn, onText = textOn, offText = weakText, weakBg = weakBg) { vm.onExitTap(1) }
                }
            }
            Spacer(Modifier.height(if (compact) 10.dp else 14.dp))   // 按钮与提示靠近
            Text("左右键切换 · OK确认 · 返回继续看", fontSize = 14.sp, color = textSub)
        }
        // ★ 退出弹窗焦点光标：紧贴选中按钮左侧外 8dp，样式与频道页完全一致；
        //   光标是浮层（从 x 向右画自身宽度），x 要 = 按钮左边缘 - 光标宽度 - 8dp，
        //   否则光标右半会压进按钮胶囊（原来 -14px 导致压住按钮）。
        val cursorXpx = if (s.exitFocus == 0) rowLeftX else rowRightX
        val cursorXdp = with(androidx.compose.ui.platform.LocalDensity.current) {
            val cursorW = (arrowH * 0.74f + 8.dp).toPx()
            (cursorXpx - cursorW - 8.dp.toPx()).toDp()
        }
        FocusCursor(
            show = s.showFocusArrow,
            x = cursorXdp,
            centerY = btnCenterY,
            height = arrowH,
            style = s.focusArrowStyle,
        )
    }
}

@Composable
private fun ExitButton(
    text: String, selected: Boolean, compact: Boolean,
    onColor: Color, onText: Color, offText: Color, weakBg: Color, onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .width(if (compact) 150.dp else 210.dp)
            .height(if (compact) 56.dp else 72.dp)
            .clip(RoundedCornerShape(16.dp))
            // 一级高亮：白底 + 3px主题蓝框 + 柔和外发光；次级弱化：#243247 + 2px#2b3950 无发光
            .background(if (selected) onColor else weakBg)
            .then(
                if (selected) Modifier
                    .border(3.dp, ChannelBlue, RoundedCornerShape(16.dp))
                    .shadow(16.dp, RoundedCornerShape(16.dp), ambientColor = ChannelGlow, spotColor = ChannelGlow)
                else Modifier.border(2.dp, ChannelRowWeakBorder, RoundedCornerShape(16.dp))
            )
            .clickable(onClick = onClick),
    ) {
        Text(text, fontSize = if (compact) 20.sp else 24.sp,
            fontWeight = FontWeight.Bold, color = if (selected) onText else offText)
    }
}
