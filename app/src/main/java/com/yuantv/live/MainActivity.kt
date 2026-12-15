package com.yuantv.live

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yuantv.live.core.BootViewModel
import com.yuantv.live.ui.YuanTvTheme
import com.yuantv.live.ui.TvHomeScreen

class MainActivity : ComponentActivity() {
    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val vm: BootViewModel = viewModel(factory = BootViewModel.factory(application))

            // ★ 2026-12-15：拦截系统手势返回（平板边缘滑动）。系统手势不走 onKeyEvent，
            //   原来没注册 callback → 手势返回直接 finish Activity 回桌面，设置页切几次后误触就退出。
            //   现在把手势返回统一导向 vm.onKey(BACK)，与遥控器返回走同一套逻辑：收浮层/回上级/退出确认。
            val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            DisposableEffect(backDispatcher) {
                val cb = object : androidx.activity.OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() {
                        vm.onKey(KeyEvent.KEYCODE_BACK)
                    }
                }
                backDispatcher?.addCallback(cb)
                onDispose { cb.remove() }
            }

            // ViewModel 不持有 Activity；退出通过一次性信号回到这里 finish()
            LaunchedEffect(vm.state.exitRequested) {
                if (vm.state.exitRequested) finish()
            }

            // ★ 字体大小三档：整体 Density 等比联动缩放。
            //   注意：Compose 里 sp→px = sp × density × fontScale，dp→px = dp × density。
            //   只缩放 density.density、fontScale 保持系统原值 → sp 和 dp 都恰好缩放 scale 倍，
            //   界面等比放大不变形。若两个都乘 scale，sp 会被放大 scale² 倍导致文字撑破布局。
            val base = LocalDensity.current
            val scale = when (vm.state.fontScale) {
                "小" -> 0.88f
                "大" -> 1.15f
                else -> 1f
            }
            val scaled = Density(base.density * scale, base.fontScale)
            CompositionLocalProvider(LocalDensity provides scaled) {
            YuanTvTheme {
                TvHomeScreen(
                    vm = vm,
                    modifier = Modifier.onKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                        // 全部页面（含设置页）都由 App 自管五键，统一消费，
                        // 避免 BACK 被系统重复处理导致「收起浮层」直接变成退出。
                        vm.onKey(e.nativeKeyEvent.keyCode, e.nativeKeyEvent.repeatCount)
                        true
                    },
                )
            }
            }
        }
    }
}
