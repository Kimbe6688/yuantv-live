package com.yuantv.live.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 五款光标样式：0 纯三角箭头 / 1 燕尾指针 / 2 实心圆点 / 3 菱形 / 4 竖向指示条。 */
internal val CURSOR_STYLE_NAMES = listOf("纯三角箭头", "燕尾指针", "实心圆点", "菱形", "竖向指示条")
internal const val CURSOR_STYLE_DEFAULT = 0

/**
 * ★ 五款光标的统一矢量绘制核心 —— 严格复刻用户规格文档的 SVG 路径（2026-11-28）。
 * 源 SVG viewBox="0 0 48 44"，fill #2B9BFF、stroke #fff 2.5、柔和蓝色外发光。
 * 全部用 Path 矢量路径绘制（不用文字符号，避免 TV 盒子字体缺字变方框），按比例缩放到 [boxW]×[boxH]。
 */
private fun DrawScope.drawCursorGlyph(style: Int, boxW: Float, boxH: Float) {
    val fill = Color(0xFF2B9BFF)
    val sx = boxW / 48f
    val sy = boxH / 44f
    fun X(v: Float) = v * sx
    fun Y(v: Float) = v * sy
    val body = Path().apply {
        when (style) {
            1 -> { // ② 燕尾指针: M8 8 L28 8 L28 3 L45 21 L28 39 L28 34 L8 34 L16 21 Z
                moveTo(X(8f), Y(8f)); lineTo(X(28f), Y(8f)); lineTo(X(28f), Y(3f))
                lineTo(X(45f), Y(21f)); lineTo(X(28f), Y(39f)); lineTo(X(28f), Y(34f))
                lineTo(X(8f), Y(34f)); lineTo(X(16f), Y(21f)); close()
            }
            2 -> { // ③ 实心圆点: circle cx=24 cy=22 r=15
                addOval(Rect(X(24f - 15f), Y(22f - 15f), X(24f + 15f), Y(22f + 15f)))
            }
            3 -> { // ④ 菱形: M24 4 L42 22 L24 40 L6 22 Z
                moveTo(X(24f), Y(4f)); lineTo(X(42f), Y(22f)); lineTo(X(24f), Y(40f))
                lineTo(X(6f), Y(22f)); close()
            }
            4 -> { // ⑤ 竖向指示条: rect x=18 y=4 w=12 h=36 rx=6
                addRoundRect(RoundRect(X(18f), Y(4f), X(30f), Y(40f), 6f * sx, 6f * sy))
            }
            else -> { // ① 纯三角箭头(带柄): M3 16 L27 16 L27 5 L46 21 L27 37 L27 26 L3 26 Z
                moveTo(X(3f), Y(16f)); lineTo(X(27f), Y(16f)); lineTo(X(27f), Y(5f))
                lineTo(X(46f), Y(21f)); lineTo(X(27f), Y(37f)); lineTo(X(27f), Y(26f))
                lineTo(X(3f), Y(26f)); close()
            }
        }
    }
    val join = StrokeJoin.Round
    // 柔和外发光：replicate drop-shadow(0 0 7px rgba(76,163,255,0.7))，同色半透明粗描边两层
    val glow = Color(0xFF4CA3FF)
    drawPath(body, glow.copy(alpha = 0.14f), style = Stroke(width = 9.dp.toPx(), join = join))
    drawPath(body, glow.copy(alpha = 0.24f), style = Stroke(width = 5.dp.toPx(), join = join))
    // 主体填充 + 白色细描边（2.5px 按高度比例缩放）
    drawPath(body, fill)
    drawPath(body, Color.White, style = Stroke(width = (2.5f * sy).dp.toPx(), join = join))
}

/** 共用画布：外框 [width]×[height]，内部预留 4dp 给发光，永不裁剪图形。 */
@Composable
fun CursorGlyph(style: Int, width: Dp, height: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(width, height)) {
        val pad = 4.dp.toPx()
        translate(pad, pad) {
            drawCursorGlyph(style, (size.width - pad * 2).coerceAtLeast(1f), (size.height - pad * 2).coerceAtLeast(1f))
        }
    }
}

/**
 * ★ 行内焦点光标（频道分类栏 / 频道列表）：画在焦点行固定占位区里，永远跟着行走，
 *   不依赖 onGloballyPositioned 坐标上报（滚动时上报中间态会导致错位）。show=false 时占位不变。
 */
@Composable
fun FocusArrowInline(show: Boolean, height: Dp, style: Int = CURSOR_STYLE_DEFAULT) {
    if (!show) return
    CursorGlyph(style = style, width = height * 0.74f + 8.dp, height = height)
}

/**
 * ★ 浮层焦点光标（退出确认弹窗）：坐标由调用方给出，0.22s 平滑位移 + 淡入淡出。
 *   样式与频道页共用同一绘制核心，只传不同 style。
 */
@Composable
fun FocusCursor(
    show: Boolean,
    x: Dp,
    centerY: Float,        // 目标中心 y（px，相对本浮层父容器左上角）
    height: Dp,
    style: Int = CURSOR_STYLE_DEFAULT,
    modifier: Modifier = Modifier,
) {
    val animY by animateFloatAsState(targetValue = centerY,
        animationSpec = tween(220), label = "cursorY")
    val alpha by animateFloatAsState(targetValue = if (show) 1f else 0f,
        animationSpec = tween(220), label = "cursorAlpha")
    val yOffsetDp = with(androidx.compose.ui.platform.LocalDensity.current) {
        (animY - height.toPx() / 2).toDp()
    }
    Canvas(
        modifier.offset(x = x, y = yOffsetDp).alpha(alpha).size(height * 0.74f + 8.dp, height),
        onDraw = {
            val pad = 4.dp.toPx()
            translate(pad, pad) {
                drawCursorGlyph(style, (size.width - pad * 2).coerceAtLeast(1f), (size.height - pad * 2).coerceAtLeast(1f))
            }
        },
    )
}
