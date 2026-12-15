package com.yuantv.live.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import android.view.KeyEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.yuantv.live.core.BootViewModel
import kotlin.math.abs

/**
 * ★ 统一触摸输入层（借鉴 DIYP/VsTV：所有输入落到同一组动作）。
 *
 * 核心原则：触摸不另写一套逻辑，而是把每个手势翻译成**对应的遥控器按键**，
 * 统一调用 BootViewModel.onKey(keyCode) —— 和物理遥控器走完全相同的状态机。
 * 这样"手势 / 触控 / 按键"三者天然一致，不会再各管各的。
 *
 * 映射表：
 *   单击画面       → DPAD_CENTER（OK：展开列表 / 确认切台）
 *   双击画面       → MENU（进/出设置页，借鉴 VsTV 双击手感；只取消单击计时避免闪烁）
 *   长按画面       → 无功能（列表内长按收藏由 combinedClickable 自行处理）
 *   上滑 / 下滑    → DPAD_UP / DPAD_DOWN（换台）
 *   左滑 / 右滑    → DPAD_LEFT / DPAD_RIGHT（切分组 / 切设置页）
 *   从屏幕边缘往里滑 → KEYCODE_BACK（返回上一级）← 边缘手势=返回
 */
fun Modifier.tvTouchControls(vm: BootViewModel): Modifier = this
    .pointerInput(Unit) {
        var tapJob: Job? = null
        detectTapGestures(
            onTap = {
                tapJob?.cancel()
                tapJob = kotlinx.coroutines.GlobalScope.launch {
                    delay(250L)                       // 等双击判定
                    vm.onKey(KeyEvent.KEYCODE_DPAD_CENTER)
                }
            },
            // ★ 双击 = 进设置（用户规格，触屏无法进设置的替代路径）：取消单击 OK，转成菜单键
            onDoubleTap = {
                tapJob?.cancel()
                vm.onMenuKeyShortcut()
            },
            // ★ 长按不添加功能（列表内长按收藏由条目自己的 combinedClickable 处理）
            onLongPress = { tapJob?.cancel() },
        )
    }
    .pointerInput(Unit) {
        var accX = 0f
        var accY = 0f
        var startX = 0f
        var startY = 0f
        var viewW = 0
        var viewH = 0
        detectDragGestures(
            onDragStart = { pos ->
                accX = 0f; accY = 0f
                startX = pos.x; startY = pos.y
                viewW = size.width; viewH = size.height
            },
            onDrag = { _, drag ->
                // 不 consume：点击与拖动共用事件流，靠 touchSlop 自然区分
                accX += drag.x
                accY += drag.y
            },
            onDragEnd = {
                val dx = accX; val dy = accY
                val edgePx = minOf(viewW, viewH) * 0.08f   // 边缘判定宽度 8%
                val fromLeftEdge = startX < edgePx
                val fromRightEdge = startX > viewW - edgePx
                val fromTopEdge = startY < edgePx
                val fromBottomEdge = startY > viewH - edgePx
                val inward = (fromLeftEdge && dx > 60f) ||
                    (fromRightEdge && dx < -60f) ||
                    (fromTopEdge && dy > 60f) ||
                    (fromBottomEdge && dy < -60f)

                when {
                    // ★ 边缘往里划 = 返回（统一走 onKey BACK，和遥控器返回键同一逻辑）
                    inward -> vm.onKey(KeyEvent.KEYCODE_BACK)

                    abs(dy) > abs(dx) && abs(dy) > 60f ->
                        vm.onKey(if (dy < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN)

                    abs(dx) > 60f ->
                        vm.onKey(if (dx < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT)
                }
            },
        )
    }
