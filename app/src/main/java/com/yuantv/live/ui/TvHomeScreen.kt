package com.yuantv.live.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.basicMarquee
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuantv.live.core.BootViewModel
import com.yuantv.live.core.Channel
import com.yuantv.live.core.NetworkReport
import com.yuantv.live.core.Overlay
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

/**
 * ★ 焦点行智能滚动：焦点"完整可见"时不动；露出不全（半截/飞出屏幕）才滚动并停靠。
 *   2026-12-15：停靠行位按"当前字体下视口能完整显示几行"动态计算，不硬编码——
 *   大字体(每行更高)自动少停一行，小字体多停一行，任何字体下焦点都完整可见。
 *   下移→停在"完整可见的最后一行"，上移→停第 2 行（顶部留 1 行）。
 */
private suspend fun LazyListState.scrollToFocusIfNeeded(index: Int) {
    if (index < 0) return
    val info = layoutInfo
    val visible = info.visibleItemsInfo
    if (visible.isEmpty()) return
    val viewStart = info.viewportStartOffset
    val viewEnd = info.viewportEndOffset
    // 焦点项完整可见 = 顶部>=视口顶 且 底部<=视口底（留 2px 容差）
    val focusItem = visible.firstOrNull { it.index == index }
    if (focusItem != null && focusItem.offset >= viewStart - 2 && focusItem.offset + focusItem.size <= viewEnd + 2) return
    // 用一个完整可见项的高度推算行高（px），再算视口能完整显示几行
    val rowPx = visible.firstOrNull { it.size > 0 }?.size?.toFloat() ?: return
    val viewH = (viewEnd - viewStart).toFloat()
    val fullRows = (viewH / rowPx).toInt().coerceIn(2, 12)   // 完整显示行数
    // 下移停靠行 = 完整行数-1（最底一行可能显示不全，焦点停它上面一行）；上移停第2行
    val stopRowFromTop = fullRows - 1
    val anchorRows = if (focusItem == null || focusItem.offset < viewStart) 1 else stopRowFromTop
    scrollToItem((index - anchorRows).coerceAtLeast(0))
}

/**
 * DIYP / VsTV 风格常驻分栏主界面：
 *  - 左侧分组栏 + 中间频道列表常驻显示；右侧大面积留给直播画面；底部节目信息条。
 *  - 全屏播放仍是底层；分栏是半透明面板，右侧透明区能透出画面并接收触摸手势。
 *
 * ★ 只改「怎么显示」：BootViewModel 的状态机、按键语义、overlay 含义、
 *   秒开 / 分组默认关 / 扫码推源 / 静默失败 / 返回确认页 / 两个显示开关
 *   全部一行未动。OK 仍切 Overlay.CHANNELS，上下键在 NONE 换台、在 CHANNELS 移焦点，
 *   只是两种状态下都画同一套常驻分栏，靠高亮来源区分（NONE 用 index，CHANNELS 用 listFocus）。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvHomeScreen(vm: BootViewModel, modifier: Modifier = Modifier) {
    val s = vm.state
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    // ★ 开机闪屏：已配源时由 VM 的 bootStage 驱动（检查网络→更新→完成/失败→上报），
    //   未配源时保持电视家式 2 秒静态闪屏。两条路都不阻塞秒开（读缓存/起播照常在背后）。
    var idleTimerDone by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(2_000L)
        idleTimerDone = true
    }
    val stage = s.bootStage
    val hasBootFlow = stage != com.yuantv.live.core.BootStage.IDLE
    val bootFlowDone = stage == com.yuantv.live.core.BootStage.FINISH
    // 已配源：流程没走完就一直显示；无源：只显示 2 秒
    val showSplash = if (hasBootFlow) !bootFlowDone else !idleTimerDone

    val ch = s.channels.getOrNull(s.index)
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val clock by produceState(initialValue = fmt.format(Date())) {
        while (true) { value = fmt.format(Date()); delay(20_000L) }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panelW = minOf(600.dp, maxWidth * 0.92f)
        // ★ 三档设备适配（借鉴VsTV按设备形态分发）：手机 / 平板 / 电视。
        //   按屏宽自动分档，字号与列宽一起放大——DIYP实测25~35sp是电视远端观看标准。
        val deviceTier = when {
            maxWidth < 620.dp -> DeviceTier.PHONE
            maxWidth < 1000.dp -> DeviceTier.PAD
            else -> DeviceTier.TV
        }
        val compact = deviceTier == DeviceTier.PHONE   // 兼容现有其它组件的二档判断
        val metrics = ChannelMetrics.forTier(deviceTier)
        val railW = metrics.railW
        val listW = metrics.listW

        // ★ DIYP 真实交互：只有按 OK / 单击画面（overlay==CHANNELS）才弹选台面板，
        // 选完 / 返回自动收起。进软件默认全屏，绝不主动显示列表。
        val noChannels = s.channels.isEmpty() && s.playUrl == null
        val panelOpen = s.overlay == Overlay.CHANNELS

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .focusRequester(focus)
                .focusable()
                .then(modifier),
        ) {
            // 直播画面始终在底层全屏播放
            PlayerHost(vm, Modifier.fillMaxSize())

            // 触摸层：盖在播放器之上、面板/浮层之下；空白处点按/滑动落到这里
            Box(Modifier.fillMaxSize().tvTouchControls(vm))

            // ★ DIYP 真结构（据真机截图）：左侧竖排分组栏 + 频道列表(带EPG) + 竖排「回看»预约」，
            // 右侧大片透出直播画面。无圆角卡片、无实底面板；点条目由面板处理，点右侧画面由触摸层收起。
            // ★ 2026-12-15：按 DIYP 逆向结论——选台面板是常驻 View(GONE/VISIBLE)，不是每次OK重建。
            //   原来用 AnimatedVisibility 卸载面板，首次OK要重建整个 LazyColumn+每行台标→非常慢。
            //   现在面板常驻组合树，用滑入/移出屏幕控制显隐：OK呼出瞬时（面板早已构建好）。
            //   隐藏时平移到屏幕外，不拦截播放器触摸。
            val panelShift by animateFloatAsState(
                targetValue = if (panelOpen) 0f else -2200f,   // 移出屏幕左侧（px），足够覆盖所有横屏宽度
                animationSpec = tween(if (panelOpen) 120 else 80),
                label = "panelShift",
            )
            Box(Modifier.graphicsLayer {
                translationX = panelShift
                alpha = if (panelOpen) 1f else 0f   // 双保险：移出屏幕+透明，确保完全隐藏且不拦截触摸
            }) {
                DiypChannelPanel(
                    vm = vm, clock = clock,
                    railW = railW, listW = listW, compact = compact, metrics = metrics,
                )
            }

            // 轻提示：只给人主动操作（设置切换 / 按键学习 / 撤销）的确认回响。
            s.notice?.let {
                Text(
                    it, fontSize = 15.sp, color = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 22.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xCC18202C))
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                )
            }

            // ★ 数字换台输入提示（独立组件，与频道页箭头无关）：右上角渐变数字+描边+
            //   半透明暗衬底 + 蓝色焦点框；输入新数字重置2秒倒计时，超时自动换台消失。
            if (s.digitBuffer.isNotEmpty() || s.digitError) {
                DigitEntryHint(
                    text = if (s.digitError) "无此频道" else s.digitBuffer,
                    compact = compact,
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 20.dp, end = 28.dp),
                )
            }

            // 换台即显回响：左下角「031 CCTV1HD」，2 秒收。不显示台标。
            s.transientLabel?.let {
                Text(
                    it, fontSize = if (compact) 15.sp else 18.sp,
                    color = Color.White, maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = if (compact) 14.dp else 28.dp, bottom = 28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xCC18202C))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            // 空状态：无源时用虚化的 IPTV 电视画面做背景（比干巴巴的文字更像一台电视），
            // 中间保留一行极淡的提示，双击/长按呼出工具栏添加直播源。
            if (noChannels && !panelOpen && !showSplash) {
                BlurredIptvBackdrop()
            }

            // ★ VsTV 工具栏：菜单键/双击屏幕呼出（overlay==VSTV_BAR）才画，不再常驻。
            // 频道名/状态行在同一浮层里随 showInfoBar 一起出现。

            when (s.overlay) {
                // CHANNELS 已由上面的 DIYP 三列面板画出
                Overlay.CHANNELS -> Unit
                Overlay.MENU -> MenuPanel(vm = vm, compact = compact)   // ★ 右侧菜单面板B
                Overlay.QR_PUSH ->
                    Box(Modifier.align(Alignment.CenterEnd)) { QrPushPanel(vm, panelW) }
                // ★ DIYP 设置菜单自己贴屏幕最右（窄条），这里给满屏让它自己布局
                // ★ 全局设置主页面（规格4页，独立页面）
                Overlay.SETTINGS -> V3SettingsScreen(vm, compact = compact)
                Overlay.SOURCE, Overlay.ABOUT, Overlay.ABOUT_INFO, Overlay.DINGTALK, Overlay.GROUP_MANAGE,
                Overlay.PAGE_SOURCE, Overlay.PAGE_PLAY, Overlay.PAGE_DISPLAY, Overlay.PAGE_REMOTE ->
                    SettingsScreen(vm, compact = compact, modifier = Modifier.fillMaxSize())
                Overlay.LINES ->
                    Box(Modifier.align(Alignment.CenterEnd)) { LinesPanel(vm, panelW) }
                Overlay.DIAG ->
                    Box(Modifier.align(Alignment.CenterEnd)) { DiagPanel(vm, panelW) }
                Overlay.KEY_LEARN ->
                    Box(Modifier.align(Alignment.CenterEnd)) { KeyLearnPanel(vm, panelW) }
                // 退出确认页是全屏黑底，自己 fillMaxSize
                Overlay.EXIT -> ExitPanel(vm = vm, compact = compact)
                // ★ 用户要求全部HUD砍掉：VSTV_BAR 工具栏浮层不再使用（菜单键直接进设置）
                Overlay.VSTV_BAR -> Unit
                Overlay.EPG -> Unit   // 节目单入口已移除，保留枚举分支仅为编译穷尽
                Overlay.NONE -> Unit
            }

            // ★ VsTV 首次无源弹框：手机扫码 / 输入地址（最后画，盖住一切）
            if (s.showAddSource && !showSplash) {
                AddSourceDialog(vm = vm, compact = compact)
            }

            // ★ 全局 HUD：修复"网速显示开关无效"——此前只在退出页画，播放态根本没画。
            //   现在纯播放态(overlay=NONE)与退出页都显示；时间/网速由 s.showClock/s.showBitrate 各自控制。
            if (s.overlay == Overlay.NONE || s.overlay == Overlay.EXIT) {
                ClockBitrateHud(
                    showClock = s.showClock,
                    showBitrate = s.showBitrate,
                    bitrateKbps = s.bitrateKbps,
                    trafficBytes = s.trafficBytes,
                    compact = compact,
                )
            }

            // ★ 开机闪屏：淡入300ms → 检测 → 淡出400ms 露出播放画面（不硬切）
            AnimatedVisibility(
                visible = showSplash,
                enter = fadeIn(tween(300)),
                exit = fadeOut(tween(400)),
            ) {
                Splash(
                    detail = s.bootStageDetail.ifBlank { "准备就绪" },
                    stage = stage,
                    progress = s.bootProgress,
                    hasFlow = hasBootFlow,
                    version = vm.appVersion,
                )
            }
        }
    }
}

/**
 * 开机闪屏：大字「元TV」+ 当前检测阶段 + 四步进度勾选。
 * 已配源时阶段文字随 VM 的 bootStage 变化；无源时只显示「正在加载」。
 */
@Composable
private fun Splash(
    detail: String, stage: com.yuantv.live.core.BootStage,
    progress: Int, hasFlow: Boolean, version: String,
) {
    // ═══════════ 开机检测页（对标规格）：进度/节点/文案严格绑定 ═══════════
    val blueTop = Color(0xFF0A3A78)
    val blueBottom = Color(0xFF07295A)
    val white = Color(0xFFFFFFFF)
    val lightBlue = Color(0xFFBFD8FF)
    val dimBlue = Color(0x88BFD8FF)
    val accent = Color(0xFF1677FF)
    val warn = Color(0xFFFFB865)
    // ★ 规格4阶段：VM的BootStage → 阶段下标(0~3)。进度按阶段固定取值，不再用VM的progress，
    //   彻底消除"进度70%但节点走到第3步"的错位。
    val phase = when (stage) {
        com.yuantv.live.core.BootStage.CHECK_NET -> 0
        com.yuantv.live.core.BootStage.REFRESH -> 1
        com.yuantv.live.core.BootStage.DONE, com.yuantv.live.core.BootStage.FAILED -> 2
        com.yuantv.live.core.BootStage.REPORT, com.yuantv.live.core.BootStage.FINISH -> 3
        else -> 0
    }
    val failed = stage == com.yuantv.live.core.BootStage.FAILED
    // 阶段区间代表进度：阶段1→15% 阶段2→45% 阶段3→75% 阶段4→100%
    val displayProgress = listOf(15, 45, 75, 100)[phase]
    val titles = listOf("正在检测网络", "正在拉取订阅源", "正在解析频道", "加载完成，即将进入频道")
    val stepLabels = listOf("检测网络", "更新订阅", "解析频道", "加载完成")

    // ★ 订阅结果文案从VM的detail解析，只在阶段3(解析)显示；其余阶段显示阶段标题。
    val resultText = remember(detail) {
        when {
            detail.contains("更新完成") -> {
                val ch = Regex("共\\s*(\\d+)\\s*个").find(detail)?.groupValues?.get(1)
                val diff = when {
                    detail.contains("无变化") -> "订阅无更新"
                    detail.contains("新增") -> "订阅已更新"
                    detail.contains("减少") -> "订阅已更新"
                    else -> "订阅已就绪"
                }
                if (ch != null) "$diff，本地共${ch}个频道" else detail
            }
            detail.contains("更新失败") -> "订阅更新失败，使用本地缓存频道"
            else -> detail
        }
    }
    val statusText = if (phase == 2) resultText else titles[phase]

    // ★ 告警：失败时独立橙色区域（进度条上方），不藏在底部小字
    val alertText = if (failed) {
        when (phase) {
            0 -> "⚠️ 网络未连接，将使用本地缓存频道"
            1 -> "⚠️ 订阅更新失败，使用本地缓存频道"
            2 -> "⚠️ 频道解析失败"
            else -> "⚠️ 加载异常，将使用本地缓存"
        }
    } else null

    // 细白描边文字样式（背景明暗变化都清晰）
    // 描边文字：size 参数已乘 scale（见下方调用），这里直接用 sp
    fun outlined(size: androidx.compose.ui.unit.TextUnit, color: Color, bold: Boolean = false) = androidx.compose.ui.text.TextStyle(
        fontSize = size, color = color,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        shadow = androidx.compose.ui.graphics.Shadow(
            color = Color.White.copy(alpha = 0.25f),
            offset = androidx.compose.ui.geometry.Offset(0f, 0f), blurRadius = 2f,
        ),
    )

    // 可选轻量氛围：极低强度缓慢呼吸（幅度极小，不闪烁；仅背景，不影响文字）
    val infinite = rememberInfiniteTransition(label = "breathe")
    val glow by infinite.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable<Float>(
            animation = tween<Float>(4000, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
        ), label = "glow",
    )
    val bgTop = blueTop.copy(alpha = 0.97f + glow * 0.03f)

    // ★★ 横屏全兼容：所有尺寸按屏高/宽比例算，任何横屏尺寸都不重叠（不写死 dp、不分形态）
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(bgTop, blueBottom)))) {
        val H = maxHeight
        val W = maxWidth
        // ★ 全部按屏高比例，不设下限（小屏也清晰饱满，不会缩成蚂蚁）
        // 字号 = 屏高 × 比例：1080dp高时 16sp≈1.5%、24sp≈2.2%
        fun ts(pct: Float) = (H * pct).value.toInt().sp
        fun ds(pct: Float) = H * pct
        // Logo：屏高32%（比之前24%更饱满），中心在屏高30%
        val logoSize = if (H * 0.32f < W * 0.22f) H * 0.32f else W * 0.22f
        val logoTop = H * 0.30f - logoSize / 2

        // ── LOGO ──
        Image(
            painter = painterResource(com.yuantv.live.R.drawable.logo_yuan_white),
            contentDescription = "元TV",
            modifier = Modifier.align(Alignment.TopCenter).offset(y = logoTop).size(logoSize),
        )

        // ── 流程区：紧接 Logo 下方（屏高 56% 起），不再留半屏空白 ──
        Column(
            Modifier.align(Alignment.TopCenter).offset(y = H * 0.56f)
                .fillMaxWidth(0.62f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(statusText, style = outlined(ts(0.021f), lightBlue), maxLines = 1)
            Spacer(Modifier.height(ds(0.018f)))

            Box(Modifier.fillMaxWidth().height(ds(0.040f)), contentAlignment = Alignment.Center) {
                if (alertText != null) {
                    Text(alertText, style = outlined(ts(0.021f), warn, bold = true), maxLines = 1)
                }
            }

            Box(
                Modifier.fillMaxWidth().height(ds(0.016f))
                    .clip(RoundedCornerShape(ds(0.008f)))
                    .background(Color(0x33BFD8FF)),
            ) {
                Box(
                    Modifier.fillMaxWidth(displayProgress / 100f).fillMaxHeight()
                        .clip(RoundedCornerShape(ds(0.008f)))
                        .background(accent),
                )
            }
            Spacer(Modifier.height(ds(0.012f)))
            Text("$displayProgress%", style = outlined(ts(0.015f), dimBlue))
            Spacer(Modifier.height(ds(0.030f)))

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                stepLabels.forEachIndexed { i, label ->
                    val done = i < phase || stage == com.yuantv.live.core.BootStage.FINISH
                    val current = i == phase && stage != com.yuantv.live.core.BootStage.FINISH
                    val on = done || current
                    val nodeSize = ds(0.045f)
                    Box(
                        Modifier.size(nodeSize)
                            .drawBehind {
                                if (done) {
                                    drawCircle(
                                        color = accent.copy(alpha = 0.22f),
                                        radius = size.minDimension / 2 + ds(0.006f).toPx(),
                                    )
                                }
                            }
                            .clip(RoundedCornerShape(nodeSize / 2))
                            .background(if (on) accent else Color.Transparent)
                            .then(
                                if (!on) Modifier.border(ds(0.003f), dimBlue, RoundedCornerShape(nodeSize / 2))
                                else Modifier
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (done) "✓" else "${i + 1}",
                            style = outlined(ts(0.020f), if (on) white else dimBlue, bold = true),
                        )
                    }
                    Spacer(Modifier.width(ds(0.010f)))
                    Text(label, style = outlined(ts(0.018f), if (on) white else dimBlue), maxLines = 1)
                    if (i < stepLabels.lastIndex) {
                        Spacer(Modifier.width(ds(0.010f)))
                        Box(Modifier.height(ds(0.003f)).weight(1f)) {
                            Canvas(Modifier.fillMaxSize()) {
                                if (i < phase) {
                                    drawLine(accent, androidx.compose.ui.geometry.Offset(0f, 1f),
                                        androidx.compose.ui.geometry.Offset(size.width, 1f), 2f)
                                } else {
                                    drawLine(
                                        dimBlue, androidx.compose.ui.geometry.Offset(0f, 1f),
                                        androidx.compose.ui.geometry.Offset(size.width, 1f), 2f,
                                        pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(
                                            floatArrayOf(6f, 6f), 0f,
                                        ),
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(ds(0.010f)))
                    }
                }
            }
        }
    }

}

/**
 * ★ 严格照 DIYP 真机截图复刻的选台界面：
 *  最左一列竖排分组（我的收藏/央视/卫视/香港…，选中组蓝色字）；
 *  第二列频道号 + 频道名 + 右侧 EPG 节目时间段（当前台蓝色字高亮）；
 *  紧贴频道右侧一条竖排「回看 » 预约」；
 *  右侧大块完全透出直播画面；无任何圆角卡片 / 实底面板；右上角白色时间。
 * 只重写显示；分组点击 → selectGroupByTouch，频道点击 → 已有切台动作，状态机一行不动。
 */
/** 设备分档（借鉴VsTV的多形态入口，元TV用屏宽自动判）：手机 / 平板 / 电视。 */
private enum class DeviceTier { PHONE, PAD, TV }

/**
 * ★ 数字换台输入提示（独立整改规格 2026-11-27）：
 *   右上角半透明暗衬底 rgba(12,18,28,0.32) + 蓝框#0096ff柔和发光（本组件专属焦点标识，
 *   不用频道页三角箭头）；数字粗体大字、上下渐变白→浅灰蓝#c6d8f0、2px深色描边#08101c；
 *   数字前方是输入光标（竖线，同渐变描边），按1就显示1、不补零；整套同步显隐、静态不闪烁。
 */
@Composable
private fun DigitEntryHint(text: String, compact: Boolean, modifier: Modifier = Modifier) {
    val grad = Brush.verticalGradient(
        colors = listOf(Color(0xFFFFFFFF), Color(0xFFC6D8F0)),
    )
    val fontSize = if (compact) 54.sp else 76.sp
    val isError = text == "无此频道"
    val shown = text   // 按1显示1，不补零（用户规格）
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x520C121C))                    // rgba(12,18,28,0.32)
            .border(2.dp, ChannelBlue, RoundedCornerShape(12.dp))
            .shadow(16.dp, RoundedCornerShape(12.dp), ambientColor = ChannelGlow, spotColor = ChannelGlow)
            .padding(horizontal = 10.dp, vertical = 10.dp),   // 衬底四周10dp留白
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // ★ 输入光标（竖线）：替代原装饰横线，同款渐变+深色描边，高度接近数字
            Box(
                Modifier.height(if (compact) 40.dp else 58.dp)
                    .width(if (compact) 3.dp else 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .border(1.dp, Color(0xFF08101C), RoundedCornerShape(2.dp))
                    .background(Brush.verticalGradient(listOf(Color.White, Color(0xFFC6D8F0))))
            )
            Spacer(Modifier.width(if (compact) 6.dp else 10.dp))
            // 双层叠加：底层深色 shadow 模拟 2px 描边（亮度画面兜底），上层渐变填充
            Box(contentAlignment = Alignment.Center) {
                if (isError) {
                    Text(shown, fontSize = fontSize, fontWeight = FontWeight.Bold, color = Color(0xFFFFB865),
                        style = androidx.compose.ui.text.TextStyle(shadow = androidx.compose.ui.graphics.Shadow(
                            color = Color(0xFF08101C), offset = androidx.compose.ui.geometry.Offset(0f, 0f), blurRadius = 3f)))
                } else {
                    Text(shown, fontSize = fontSize, fontWeight = FontWeight.Bold, color = Color.White,
                        style = androidx.compose.ui.text.TextStyle(shadow = androidx.compose.ui.graphics.Shadow(
                            color = Color(0xFF08101C), offset = androidx.compose.ui.geometry.Offset(0f, 0f), blurRadius = 3f)))
                    Text(shown, fontSize = fontSize, fontWeight = FontWeight.Bold,
                        style = androidx.compose.ui.text.TextStyle(brush = grad))
                }
            }
        }
    }
}

/**
 * 频道列表字体/列宽档位。字号对齐 DIYP 电视标准（实测25~35sp）：
 *  - 分组 26sp、频道号 26sp、频道名 28sp（非compact），电话档缩小到 20/20/22sp。
 *  - 列宽随档位放大，电视档给足空间。
 */
private data class ChannelMetrics(
    val railW: Dp, val listW: Dp,
    val groupSp: Int, val numSp: Int, val nameSp: Int,
    val rowPadV: Dp, val groupPadV: Dp, val clockSp: Int,
) {
    companion object {
        fun forTier(t: DeviceTier) = when (t) {
            DeviceTier.PHONE -> ChannelMetrics(106.dp, 280.dp, 20, 19, 22, 10.dp, 12.dp, 22)
            DeviceTier.PAD -> ChannelMetrics(150.dp, 460.dp, 24, 22, 26, 13.dp, 16.dp, 26)
            DeviceTier.TV -> ChannelMetrics(184.dp, 560.dp, 26, 24, 28, 16.dp, 18.dp, 30)
        }
    }
}

/** 台标：tvg-logo 加载成功显示，失败隐藏（不留空白方块）。 */
@Composable
private fun ChannelLogo(logoUrl: String?, compact: Boolean, channelName: String = "", tvgId: String? = null) {
    val size = if (compact) 30.dp else 40.dp
    // ★ 始终预留固定台标位：加载中/失败都占位（透明），保证每行文字左右对齐
    var bmp by remember(logoUrl, tvgId) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(logoUrl, tvgId) {
        // ★ key 必须与 LogoCache.load/prefetch 的 cacheKey 一致：tvg-id 优先，否则 url
        val cacheKey = if (!tvgId.isNullOrBlank()) "tvg:$tvgId" else (logoUrl ?: "")
        // ★ 不做循环重试：大量行同时 delay 重组会导致整屏闪烁。单次读取，靠开机 prefetch 提前下载。
        bmp = if (logoUrl.isNullOrBlank() && tvgId.isNullOrBlank()) null
              else com.yuantv.live.core.LogoCache.get(cacheKey)?.asImageBitmap()
                   ?: com.yuantv.live.core.LogoCache.load(logoUrl ?: "", channelName, tvgId ?: "")?.asImageBitmap()
    }
    Box(Modifier.size(size).padding(end = 8.dp), contentAlignment = Alignment.Center) {
        if (bmp != null) {
            Image(painter = BitmapPainter(bmp!!), contentDescription = "台标", modifier = Modifier.size(size))
        } else {
            // ★ 无台标/加载失败/加载中：显示中性占位图标，不空着、不错位
            Image(
                painter = painterResource(com.yuantv.live.R.drawable.ic_logo_placeholder),
                contentDescription = "暂无台标", modifier = Modifier.size(size),
            )
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DiypChannelPanel(
    vm: BootViewModel, clock: String, railW: Dp, listW: Dp, compact: Boolean,
    metrics: ChannelMetrics,
) {
    val s = vm.state
    val current = s.channels.getOrNull(s.index)
    val grouped = vm.showGroups
    // ★ 整改方案统一配色（仅频道页，其它页面不动）
    val white = ChannelText            // 主文字 #ffffff
    val soft = ChannelMuted            // 次要文字 #a0b4d0
    val starOn = Color(0xFFFFC94A)     // 收藏星标保留暖黄（非选中/指示色）

    // 主次面板：panelFocus=0 左栏一级高亮、右栏弱化；=1 反之
    val leftPrimary = s.panelFocus == 0

    // ★ 箭头改为行内绘制，不再需要坐标上报（避免滚动时错位）
    val rowH = if (compact) 60.dp else 76.dp
    val arrowH = rowH * 0.7f

    // ★ 最外层保持透明：右侧 Spacer 让出直播画面（原来就是透明的，UI整改时误加底色已撤销）
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
            // ── 最左：分类栏 ──
            Box(Modifier.width(railW).fillMaxHeight().background(ChannelBg)) {
                Column(Modifier.fillMaxSize()) {
                    // ★ 删除顶部/底部 ∧∨ 静态文字导向标（文字符号与矢量光标风格不搭、且始终显示；
                    //   改为列表正常排列+焦点自动滚动，7个分类都能显示，界面更干净）
                    val allNames = buildList {
                        add("收藏")                          // ★ slot0 = 收藏(-2)；去掉"全部频道"
                        if (grouped) addAll(s.groups.map { it.first })   // slot1+ = 源分类(0+)
                    }
                    // ★ 焦点分类自动滚入可见区（与右栏频道列表一致，修复"4K后再↓跳到卫视但看不见"）
                    val railListState = rememberLazyListState()
                    LaunchedEffect(s.groupIndex) {
                        val targetSlot = s.groupIndex + 1   // -2收藏→0, 源分类(0+)→1+
                        runCatching { railListState.animateScrollToItem(targetSlot.coerceAtLeast(0)) }
                    }
                    LazyColumn(
                        state = railListState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(vertical = 8.dp),
                    ) {
                        itemsIndexed(allNames) { slot, name ->
                            val gi = if (slot == 0) -2 else slot - 1   // slot0收藏=-2; slot1+=源分类0+
                            val on = gi == s.groupIndex
                            // ★ 分类胶囊在栏内水平居中（永远居中，不受光标开关影响）：
                            //   胶囊 fillMaxWidth + 对称 padding；焦点箭头叠在胶囊左侧外，不占布局空间。
                            Box(Modifier.fillMaxWidth().height(rowH), contentAlignment = Alignment.Center) {
                                Box(
                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp)
                                        .height(if (compact) 40.dp else 52.dp)
                                        .clip(RoundedCornerShape(9999.dp))
                                        .drawBehind {
                                            if (on && leftPrimary) {   // 一级高亮：外发光
                                                drawRoundRect(
                                                    color = ChannelGlow,
                                                    topLeft = androidx.compose.ui.geometry.Offset(-6f, -6f),
                                                    size = androidx.compose.ui.geometry.Size(size.width + 12f, size.height + 12f),
                                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2 + 6f),
                                                )
                                            }
                                        }
                                        .background(
                                            when {
                                                on && leftPrimary -> ChannelBlue
                                                on && !leftPrimary -> ChannelRailWeakBg
                                                else -> Color.Transparent
                                            }
                                        )
                                        .clickable { vm.selectChannelGroup(gi) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(name, fontSize = metrics.groupSp.sp,
                                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                                        color = when {
                                            on && leftPrimary -> white
                                            on && !leftPrimary -> ChannelRailWeakText.copy(alpha = 0.72f)
                                            else -> soft
                                        }, maxLines = 1)
                                }
                                // 焦点箭头：叠在胶囊左侧（行内定位，跟着行走；不占布局→胶囊始终居中）
                                //   fillMaxHeight+Center 保证与胶囊文字垂直居中对齐；start 6dp 防止带柄箭头被屏幕左缘裁掉
                                Box(Modifier.align(Alignment.CenterStart).width(48.dp).fillMaxHeight().padding(start = 6.dp),
                                    contentAlignment = Alignment.Center) {
                                    FocusArrowInline(show = s.showFocusArrow && on && leftPrimary, height = arrowH, style = s.focusArrowStyle)
                                }
                            }
                        }
                    }
                }
                // ★ 箭头已改为行内绘制（见上方 FocusArrowInline），不再用易错位的浮层
            }

            Box(Modifier.width(1.dp).fillMaxHeight().background(Color(0x66CCCCCC)))

            // ── 第二列：台标 + 频道号 + 名称 + 星标 ──
            val listChannels: List<Channel> = vm.visibleChannels()
            // ★ 2026-12-15 性能：预计算 clean→全局下标映射，避免每行组合时 s.channels.indexOf(c) 的 O(n) 查找
            //   （首次呼出列表时可见行全量组合，20行×几百频道的线性查找叠加台标加载，就是"非常慢"的主因）
            val globalByClean = remember(s.channels) {
                s.channels.withIndex().associate { it.value.clean to it.index }
            }
            Box(Modifier.width(listW).fillMaxHeight().background(ChannelBg)) {
                Column(Modifier.fillMaxSize()) {
                    // ★ 切分类时重建列表 state（滚动位置瞬时归零到第一行），避免"先看到旧位置→再动画滚回顶部"的错位感
                    val chanListState = remember(s.groupIndex) { LazyListState() }
                    LaunchedEffect(s.listFocus, s.groupIndex) {
                        runCatching { chanListState.scrollToFocusIfNeeded(s.listFocus) }
                    }
                    LazyColumn(
                        state = chanListState,
                        modifier = Modifier.fillMaxSize(),
                        // ★ 箭头已在行内占位(40dp)，这里不再重复留白（否则频道名被挤没、出现大量空白）
                        contentPadding = PaddingValues(start = 0.dp, end = 4.dp),
                    ) {
                        itemsIndexed(listChannels) { i, c ->
                            val globalIdx = globalByClean[c.clean] ?: i   // O(1)，原来是 O(n) indexOf
                            val visibleIdx = i
                            val playing = c.name == current?.name
                            val on = i == s.listFocus && !leftPrimary   // 右栏焦点（panelFocus=1）
                            val faved = c.name in s.favorites
                            Row(
                                Modifier.fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .clip(RoundedCornerShape(if (compact) 20.dp else 28.dp))
                                    // 一级(右栏焦点)：淡蓝底 rgba(0,150,255,0.16) + 3px蓝框；
                                    // 次级弱化(playing)：#1c2331 + 2px#2b3950
                                    .background(
                                        if (on) ChannelGlow.copy(alpha = 0.16f)
                                        else if (playing) ChannelRowBg else Color.Transparent
                                    )
                                    .then(
                                        when {
                                            on -> Modifier.border(3.dp, ChannelBlue, RoundedCornerShape(if (compact) 20.dp else 28.dp))
                                            playing -> Modifier.border(2.dp, ChannelRowWeakBorder, RoundedCornerShape(if (compact) 20.dp else 28.dp))
                                            else -> Modifier
                                        }
                                    )
                                    .combinedClickable(
                                        onClick = {
                                            if (grouped && s.groupIndex >= 0) vm.selectGroupedChannelByTouch(c.clean)
                                            else vm.onChannelRowTap(globalIdx)
                                        },
                                        onLongClick = { vm.toggleFavoriteByName(c.name) },
                                    )
                                    .padding(horizontal = 12.dp, vertical = metrics.rowPadV + 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                // ★ 行内焦点箭头：直接画在焦点行内，永远跟着行走（不依赖坐标上报）
                                Box(Modifier.width(44.dp), contentAlignment = Alignment.Center) {
                                    FocusArrowInline(show = s.showFocusArrow && on, height = arrowH, style = s.focusArrowStyle)
                                }
                                // 台标小标签：底色 #22334c（方案四·1）
                                Box(
                                    Modifier.clip(RoundedCornerShape(6.dp)).background(ChannelLogoTint)
                                        .padding(horizontal = 2.dp),
                                    contentAlignment = Alignment.Center,
                                ) { ChannelLogo(c.logo, compact, c.name, c.tvgId) }
                                Text(
                                    c.no.ifEmpty { "%03d".format(visibleIdx + 1) },
                                    fontSize = (metrics.numSp - 4).sp,
                                    color = if (on) white.copy(alpha = 0.9f) else soft.copy(alpha = 0.72f),
                                    modifier = Modifier.width(if (compact) 40.dp else 52.dp),
                                )
                                Text(
                                    c.name,
                                    fontSize = (metrics.nameSp + 2).sp,
                                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                    color = white,
                                    maxLines = 1,   // 单行溢出省略，不换行撑高
                                    // ★ 非焦点项超长显示省略号，避免文字挤压重叠；焦点项轮播不省略
                                    overflow = if (on) TextOverflow.Clip else TextOverflow.Ellipsis,
                                    // ★ 只有焦点落到该频道才轮播（用户规格）：平时静态显示前缀不晃眼，
                                    //   光标移上去才滚动看全名。非焦点项不挂 marquee，显示干净。
                                    modifier = Modifier.weight(1f).then(
                                        if (on) Modifier.basicMarquee(
                                            iterations = Int.MAX_VALUE,
                                            initialDelayMillis = 600,
                                            repeatDelayMillis = 1200,
                                            velocity = 45.dp,
                                        ) else Modifier
                                    ),
                                )
                                Text(
                                    if (faved) "★" else "☆",
                                    fontSize = (metrics.nameSp - 12).sp,
                                    color = if (faved) starOn else soft.copy(alpha = 0.72f),
                                    modifier = Modifier.clickable { vm.toggleFavoriteByName(c.name) }
                                        .padding(start = 4.dp),
                                )
                            }
                        }
                    }
                }
                // ★ 箭头已改为行内绘制（见上方 FocusArrowInline），不再用易错位的浮层
            }
            // 右侧其余：透明让出直播画面
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun RailItem(
    label: String, count: Int, selected: Boolean, compact: Boolean, onClick: () -> Unit,
) {
    Text(
        "$label  $count",
        fontSize = if (compact) 13.sp else 15.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        color = if (selected) Color(0xFF0B0E14) else Color(0xFFD6DCE6),
        maxLines = 1,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) Color(0xFF5BB4E8) else Color(0xFF243447))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = if (compact) 10.dp else 12.dp),
    )
}

@Composable
private fun ChannelRow(
    number: Int, name: String, selected: Boolean, favorite: Boolean, compact: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) Color(0xFF1B6FA8) else Color(0x00243447))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = if (compact) 7.dp else 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "%03d".format(number), fontSize = if (compact) 12.sp else 14.sp,
            color = if (selected) Color.White else Muted,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            name, fontSize = if (compact) 14.sp else 16.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = Color.White, maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Text(
            if (favorite) "★" else "☆", fontSize = 13.sp,
            color = if (selected) Color.White else Muted,
        )
    }
}

/**
 * 无源空状态的虚化 IPTV 背景：暗色底 + 几团模糊的蓝紫光晕（像没信号的电视画面），
 * 中间一行极淡提示。不含「元TV / 打开就能看」那种说教文字。
 */
@Composable
private fun BlurredIptvBackdrop() {
    Box(Modifier.fillMaxSize().background(Color(0xFF07090D))) {
        // 模糊光晕层：模拟电视雪花/待机画面的柔和光斑
        Box(
            Modifier.fillMaxSize()
                .blur(60.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded),
        ) {
            Box(Modifier.align(Alignment.CenterStart).size(360.dp)
                .clip(RoundedCornerShape(50)).background(Color(0x331B4A8C)))
            Box(Modifier.align(Alignment.CenterEnd).size(300.dp)
                .clip(RoundedCornerShape(50)).background(Color(0x336A2E7A)))
            Box(Modifier.align(Alignment.BottomCenter).size(420.dp)
                .clip(RoundedCornerShape(50)).background(Color(0x220E5A5A)))
        }
        Text(
            "双击或长按画面 · 添加直播源",
            fontSize = 15.sp, color = Color(0x66FFFFFF),
            modifier = Modifier.align(Alignment.Center),
        )
    }
}

@Composable
private fun InfoBar(
    number: Int, name: String, program: String, line: String, decoder: String, clock: String,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xB30B0E14))
            .padding(horizontal = if (compact) 14.dp else 28.dp, vertical = if (compact) 10.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("%03d".format(number), fontSize = if (compact) 22.sp else 30.sp,
            fontWeight = FontWeight.Bold, color = Color(0xFF5BB4E8))
        Spacer(Modifier.width(if (compact) 10.dp else 18.dp))
        Text(name, fontSize = if (compact) 18.sp else 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
        if (!compact) {
            Spacer(Modifier.width(20.dp))
            if (program.isNotEmpty()) {
                Text(program, fontSize = 17.sp, color = Muted, maxLines = 1, modifier = Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
            Text("线路 $line", fontSize = 14.sp, color = Muted)
            Spacer(Modifier.width(16.dp))
            Text(decoder, fontSize = 14.sp, color = Muted)
        } else {
            Spacer(Modifier.weight(1f))
        }
        Spacer(Modifier.width(if (compact) 8.dp else 16.dp))
        Text(clock, fontSize = if (compact) 16.sp else 20.sp, color = Color.White)
    }
}

/** 源原样顺序的单列大列表（原组件保留）。 */
@Composable
private fun SingleListPanel(vm: BootViewModel, width: Dp) {
    val s = vm.state
    val listState = rememberLazyListState()
    LaunchedEffect(s.listFocus) {
        if (s.listFocus >= 0) listState.animateScrollToItem(s.listFocus)
    }
    Column(
        Modifier
            .width(width)
            .fillMaxHeight()
            .background(PanelBg)
            .padding(horizontal = 14.dp, vertical = 18.dp),
    ) {
        Text("全部频道  ${s.channels.size}", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Spacer(Modifier.height(6.dp))
        Text("↑↓ / 滑动选择 · OK / 点击确认 · 数字键跳号", fontSize = 13.sp, color = Muted)
        Spacer(Modifier.height(12.dp))
        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(s.channels) { i, c ->
                val on = i == s.listFocus
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (on) SelectedBg else RowBg)
                        .clickable { vm.onChannelRowTap(i) }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("%03d".format(i + 1), fontSize = 16.sp, color = if (on) Color.White else Muted)
                    Spacer(Modifier.width(14.dp))
                    Text(c.name, fontSize = 18.sp, color = Color.White, maxLines = 1, modifier = Modifier.weight(1f))
                    Text(if (c.name in s.favorites) "★" else "☆", fontSize = 17.sp, color = if (on) Color.White else Muted)
                }
            }
        }
    }
}

/** 分组栏 + 频道栏两列（原组件保留）。 */
@Composable
private fun GroupedPanel(vm: BootViewModel, width: Dp) {
    val s = vm.state
    val group = s.groups.getOrNull(s.groupIndex)
    val listState = rememberLazyListState()
    LaunchedEffect(s.groupIndex, s.listFocus) {
        if (s.listFocus >= 0) listState.animateScrollToItem(s.listFocus)
    }
    Row(
        Modifier
            .width(width)
            .fillMaxHeight()
            .background(PanelBg)
            .padding(12.dp),
    ) {
        LazyColumn(
            Modifier.width(minOf(170.dp, width * 0.34f)).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(s.groups) { i, (name, list) ->
                Text(
                    "$name  ${list.size}",
                    fontSize = 18.sp,
                    fontWeight = if (i == s.groupIndex) FontWeight.Bold else FontWeight.Normal,
                    color = Color.White,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (i == s.groupIndex) SelectedBg else RowBg)
                        .clickable { vm.selectGroupByTouch(i) }
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Text("↑↓ / 滑动选台 · ←→ / 点击分组 · OK / 点击播放", fontSize = 12.sp, color = Muted)
            Spacer(Modifier.height(8.dp))
            LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(group?.second.orEmpty()) { i, c ->
                    val on = i == s.listFocus
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (on) SelectedBg else RowBg)
                            .clickable { vm.selectGroupedChannelByTouch(c.channel.clean) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("%03d".format(i + 1), fontSize = 15.sp, color = if (on) Color.White else Muted)
                        Spacer(Modifier.width(12.dp))
                        Text(c.channel.name, fontSize = 17.sp, color = Color.White, maxLines = 1, modifier = Modifier.weight(1f))
                        Text(if (c.channel.name in s.favorites) "★" else "☆", fontSize = 16.sp, color = Muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun LinesPanel(vm: BootViewModel, width: Dp) {
    val s = vm.state
    val ch = s.channels.getOrNull(s.index)
    Column(Modifier.width(width).fillMaxHeight().background(PanelBg).padding(24.dp)) {
        Text("多线路", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Spacer(Modifier.height(6.dp))
        Text(ch?.name.orEmpty(), fontSize = 16.sp, color = Muted)
        Spacer(Modifier.height(16.dp))
        ch?.urls?.forEachIndexed { i, _ ->
            Text(
                "线路 ${i + 1}${if (i == s.lineIndex) "  ✓ 当前" else ""}",
                fontSize = 18.sp, color = Color.White,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (i == s.listFocus) SelectedBg else RowBg)
                    .clickable { vm.onLineRowTap(i) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        Text("↑↓ 选择 · OK / 点击切换 · 返回收起", fontSize = 13.sp, color = Muted)
    }
}

/** 电视上的扫码入口：二维码 = 配置页地址 + 一次性 PIN，手机扫完即可粘贴整份源推送。 */
@Composable
private fun QrPushPanel(vm: BootViewModel, width: Dp) {
    val s = vm.state
    val accent = Color(0xFF5BB4E8)
    val qr = remember(s.qrContent) {
        if (s.qrContent.isEmpty()) null else runCatching { qrImageBitmap(s.qrContent) }.getOrNull()
    }
    val pushTime = remember(s.lastPushAt) {
        if (s.lastPushAt > 0L) SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(s.lastPushAt))
        else ""
    }
    val lastLine = if (s.lastPushCount > 0)
        "${s.lastPushCount} 个频道 · ${s.lastPushLabel} · $pushTime"
    else "暂无"

    Column(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .background(PanelBg)
            .padding(horizontal = if (width < 400.dp) 16.dp else 30.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("手机扫码配置", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Spacer(Modifier.height(6.dp))
        Text("不用遥控器敲地址，手机扫码即可配置订阅源", fontSize = 14.sp, color = Muted)
        Spacer(Modifier.height(18.dp))

        if (qr != null) {
            Box(Modifier.background(Color.White).padding(10.dp)) {
                Image(
                    bitmap = qr,
                    contentDescription = "扫码打开手机推送页",
                    modifier = Modifier.size(minOf(228.dp, width - 80.dp)),
                )
            }
        } else {
            Text("二维码生成失败，请手动输入下面地址", fontSize = 15.sp, color = Color(0xFFFFB4B4))
        }

        Spacer(Modifier.height(16.dp))
        Text(s.configAddress, fontSize = 20.sp, color = accent)
        Spacer(Modifier.height(18.dp))

        // ★ 2026-12-15：验证码已取消（服务随页面开关），不再显示 PIN，避免误以为要输码
        Text("① 手机连同一 WiFi，扫上面的码打开配置页", fontSize = 15.sp, color = Color.White)
        Text("② 可填订阅地址（多个用 || 分隔）、钉钉 Token", fontSize = 15.sp, color = Color.White)
        Text("③ 点「保存配置」或「刷新订阅」即生效", fontSize = 15.sp, color = Color.White)
        Spacer(Modifier.height(10.dp))
        Text("多个订阅地址按 || 分隔，自动按顺序降级使用。", fontSize = 13.sp, color = Muted)
        Text("仅在本页面打开时可用；关闭后手机将无法访问。", fontSize = 13.sp, color = Muted)

        Spacer(Modifier.height(16.dp))
        Text("最近推送：$lastLine", fontSize = 14.sp, color = Muted)
        Text("按任意键返回设置", fontSize = 13.sp, color = Muted)
    }
}
