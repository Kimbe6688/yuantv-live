package com.yuantv.live.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuantv.live.core.BootViewModel

// ═══════════════ v3 配色（主题变量统一） ═══════════════
private val V3Blue = Color(0xFF4C8DFF)
private val V3Bg = Color(0xFF14171C)
private val V3Card = Color(0xFF1E232C)
private val V3Border = Color(0x1AFFFFFF)
private val V3Focus = Color(0xFF262C36)
private val V3White = Color(0xFFFFFFFF)
private val V3Light = Color(0xFFB6BEC9)
private val V3Muted = Color(0xFF8A93A0)

private data class NavItem(val name: String, val full: String, val sub: String, val icon: ImageVector)

/**
 * 焦点项 v3Item → LazyColumn 物理 item 索引（标题=0）。用于瞬时滚动定位，零运行时开销。
 * 与 v3XxxCards 里的 item 顺序一一对应；增删卡片/分组标题时须同步更新这里。
 * 返回 -1 表示该项不需要滚动。
 */
private fun focusPhysicalIndex(page: Int, item: Int): Int = when (page) {
    0 -> intArrayOf(2, 4, 7, 9).getOrNull(item) ?: -1  // 直播源：源添加/源切换/缓存/快捷入口
    1 -> intArrayOf(2, 4, 6).getOrNull(item) ?: -1       // 播放设置
    2 -> intArrayOf(2, 4, 5, 7, 8).getOrNull(item) ?: -1 // 界面显示（光标样式=5）
    3 -> intArrayOf(2, 3).getOrNull(item) ?: -1          // 钉钉上报
    4 -> if (item == 0) 2 else -1                         // 局域网配置
    5 -> if (item == 0) 7 else -1                         // 关于本机（检查更新）
    else -> -1
}

/**
 * ★ 元TV 设计对标文档 v3：设置主页面。
 * 左侧窄导航（约25%）：图标+短名6入口、胶囊选中、顶部"设置"+版本、底部"返回直播"；
 * 右侧分组卡片：分类大标题+副标题、分组浅灰小标题、每项独立圆角卡片、无说明小字。
 */
@Composable
fun V3SettingsScreen(vm: BootViewModel, compact: Boolean = false) {
    val s = vm.state
    val nav = listOf(
        NavItem("直播源", "直播源管理", "订阅地址、源切换与缓存", Icons.Default.Settings),
        NavItem("播放设置", "播放参数设置", "解码、画面与画质音轨", Icons.Default.PlayArrow),
        NavItem("界面显示", "界面与操作设置", "字体、网速与按键行为", Icons.Default.Home),
        NavItem("钉钉上报", "钉钉日志上报", "上报配置与状态", Icons.Default.Email),
        NavItem("局域网配置", "局域网网页配置", "手机扫码配置本机", Icons.Default.Share),
        NavItem("关于本机", "关于本机", "应用信息与更新", Icons.Default.Info),
    )
    val focus = s.settingFocus.coerceIn(0, nav.lastIndex)

    // ★ 横屏全兼容：栏宽/内边距按屏宽比例（v3约25%），不写死 dp；任何横屏都不裁切不空旷
    BoxWithConstraints(Modifier.fillMaxSize().background(V3Bg).navigationBarsPadding()) {
        val W = maxWidth
        val H = maxHeight
        val railW = W * 0.18f   // ★ 左导航收窄（菜单仅3~5字条目），右侧内容区相应拓宽
        val pad = W * 0.022f
        val navItemH = (H / 15f).coerceIn(24.dp, 60.dp)
        val scale = (W / 1920.dp).coerceIn(0.7f, 1.4f)
        val titleSp = (28 * scale).toInt()
        val navSp = (16 * scale).toInt()

    Row(Modifier.fillMaxSize()) {
        // ── 左侧导航 ──
        Column(Modifier.width(railW).fillMaxHeight().padding(top = pad * 0.6f, bottom = pad * 0.6f)) {
            Text("设置", fontSize = (H.value * 0.045f).toInt().sp,
                fontWeight = FontWeight.Bold, color = V3White,
                modifier = Modifier.padding(horizontal = pad))
            Text("V${vm.appVersion}", fontSize = 12.sp, color = V3Muted,
                modifier = Modifier.padding(start = pad, top = 2.dp))
            Spacer(Modifier.height(4.dp))

            // ★ 2026-12-15：左侧只有6项，改用普通 Column 固定全显示，
            //   去掉 LazyColumn + animateScrollToItem 滚动动画——原来切页时左侧高亮瞬间变、
            //   但列表还在滚动动画中，导致左侧高亮与右侧内容错位一格（右侧钉钉/左侧局域网配置）。
            //   现在左右同帧用 focus 更新，彻底同步。
            Column(Modifier.weight(1f).fillMaxWidth()) {
                nav.forEachIndexed { i, item ->
                    val on = i == focus
                    Row(
                        Modifier.fillMaxWidth().height(navItemH)
                            .padding(horizontal = pad * 0.5f)
                            .background(if (on) V3Blue else Color.Transparent, RoundedCornerShape(999.dp))
                            .clickable { vm.v3SetPage(i) }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(item.icon, contentDescription = item.name,
                            tint = if (on) V3White else V3Light,
                            modifier = Modifier.size(if (compact) 18.dp else 20.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(item.name, fontSize = navSp.sp,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                            color = if (on) V3White else V3Light, maxLines = 1)
                    }
                }
            }
            // ★ 用户要求：删除"返回直播"按钮，返回用遥控器返回键即可（少一个多余控件）
        }

        // ── 右侧内容区 ──
        // ★ 2026-12-15 性能修复：去掉每张卡片的 bringIntoView 挂起动画（TV 卡顿主因），
        //   改由 LazyListState.scrollToItem 瞬时滚动——只在焦点切到右侧某项时滚一次，无动画不拖帧。
        val contentListState = rememberLazyListState()
        LaunchedEffect(s.v3Panel, s.v3Item, s.settingFocus) {
            if (s.v3Panel != 1) return@LaunchedEffect
            val idx = focusPhysicalIndex(s.settingFocus, s.v3Item)
            if (idx < 0) return@LaunchedEffect
            // ★ 只在焦点项不在可视区时才滚动，已可见就不动，避免每次切焦点都强制滚动造成画面跳动/延迟感
            val info = contentListState.layoutInfo
            val visible = info.visibleItemsInfo.any { it.index == idx }
            if (!visible) contentListState.scrollToItem(idx)
        }
        LazyColumn(
            state = contentListState,
            modifier = Modifier.weight(1f).fillMaxHeight().background(V3Bg)
                .padding(horizontal = pad, vertical = pad),
        ) {
            item {
                Text(nav[focus].full, fontSize = (titleSp * 1.05f).toInt().sp,
                    fontWeight = FontWeight.Bold, color = V3White)
                Text(nav[focus].sub, fontSize = 14.sp, color = V3Muted,
                    modifier = Modifier.padding(top = 2.dp))
            }
            when (focus) {
                0 -> v3SourceCards(vm, compact)
                1 -> v3PlayCards(vm, compact)
                2 -> v3DisplayCards(vm, compact)
                3 -> v3DingCards(vm, compact)
                4 -> v3LanCards(vm, compact)
                5 -> v3AboutCards(vm, compact)
            }
        }
    }
    }
}

@Composable
private fun GroupTitle(text: String) = Text(text, fontSize = 13.sp, color = V3Muted,
    // ★ 模块间距统一适中、标题贴近下方卡片（缩小标题与输入容器空隙）
    modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp))

/** ★ muted=true = 占位项（待开发）：整卡标题/内容置灰，不接收焦点、不可点击。
 *  focused=true = 遥控器/触摸当前聚焦项：画 2dp 浅蓝描边（DIYP/VsTV 焦点态）。 */
@Composable
private fun SettingCard(title: String, compact: Boolean, muted: Boolean = false,
                        focused: Boolean = false,
                        content: @Composable RowScope.() -> Unit) {
    // ★ 2026-12-15：去掉 bringIntoView 动画（TV 上每次焦点变化都跑挂起动画严重卡顿）。
    //   滚动改由 LazyColumn 的 LazyListState.scrollToItem 统一瞬时处理（见 V3SettingsScreen 顶层 LaunchedEffect）。
    Row(
        Modifier.fillMaxWidth()
            .background(if (muted) V3Card.copy(alpha = 0.6f) else V3Card, RoundedCornerShape(16.dp))
            .then(
                if (focused) Modifier.border(2.dp, V3Blue, RoundedCornerShape(16.dp))
                else Modifier.border(1.dp, V3Border, RoundedCornerShape(16.dp))
            )
            .padding(horizontal = if (compact) 16.dp else 22.dp,
                vertical = if (compact) 14.dp else 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, fontSize = 16.sp,
            color = if (muted) V3Muted.copy(alpha = 0.55f) else V3White,
            modifier = Modifier.weight(1f, fill = false),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(12.dp))
        content()
    }
}

/**
 * 标签组。enabled=false（占位项）：文字置灰、不挂 clickable → 不接收焦点、不可选中。
 * 占位备注仅代码注释，用户端不显示。
 */
@Composable
private fun TagGroup(tags: List<String>, selected: Int, onSelect: (Int) -> Unit,
                     defaultIdx: Int = -1, enabled: Boolean = true, focusIdx: Int = -1,
                     disabledIdx: Int = -1) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        tags.forEachIndexed { i, tag ->
            val itemEnabled = enabled && i != disabledIdx
            val on = itemEnabled && i == selected       // 已保存的值（蓝底）
            val dim = itemEnabled.not()                  // 置灰：无自定义源时禁用该项
            val focus = itemEnabled && focusIdx == i     // 键盘焦点（白描边，可叠加在蓝底上）
            Text(
                if (i == defaultIdx) "$tag（默认）" else tag,
                fontSize = 12.sp,
                color = if (dim) V3Muted.copy(alpha = 0.45f) else if (on || focus) V3White else V3Light,
                fontWeight = if (on || focus) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier
                    .background(
                        if (dim) Color.Transparent else if (on) V3Blue else V3Focus,
                        RoundedCornerShape(6.dp))
                    .then(if (focus) Modifier.border(2.dp, Color.White, RoundedCornerShape(6.dp)) else Modifier)
                    // ★ 触摸即切换：clickable 直接 onSelect → setSubSourceMode 立即写SP+刷新，无需OK
                    .then(if (itemEnabled) Modifier.clickable { onSelect(i) } else Modifier)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun SwitchCard(title: String, checked: Boolean, compact: Boolean, focused: Boolean = false,
                       onChange: (Boolean) -> Unit) {
    SettingCard(title, compact, focused = focused) { Switch(checked = checked, onCheckedChange = onChange) }
}

/**
 * ★ 光标样式设置（2026-11-28 规格）：两级折叠。
 * 主项行=开关，右侧常驻当前生效款小预览+名称（关闭显示"已关闭"）；
 * 开启后下方展开 5 款缩略预览：已生效款=浅蓝底+右上角对勾（不随焦点移动），
 * 悬停款=蓝色焦点框（遥控器 OK 前不生效），两者可叠加。触摸点击某款直接生效。
 */
@Composable
private fun CursorStyleCard(vm: BootViewModel, compact: Boolean, focused: Boolean) {
    val s = vm.state
    val on = s.showFocusArrow
    val styleName = CURSOR_STYLE_NAMES.getOrNull(s.focusArrowStyle).orEmpty()
    // ★ 去掉 bringIntoView 动画（TV 卡顿主因）；滚动统一由 LazyColumn state 处理。
    Column(
        Modifier.fillMaxWidth()
            .background(V3Card, RoundedCornerShape(16.dp))
            .border(1.dp, V3Border, RoundedCornerShape(16.dp))
            .padding(horizontal = if (compact) 16.dp else 22.dp, vertical = if (compact) 14.dp else 18.dp)
    ) {
        // ── 主项行：OK 开关。焦点框只框这一行（与其他 SettingCard 一致），不套住整个卡片 ──
        Row(
            Modifier.fillMaxWidth()
                .then(if (focused && s.cursorHover < 0) Modifier.border(2.dp, V3Blue, RoundedCornerShape(10.dp))
                      else Modifier)
                .padding(horizontal = if (focused && s.cursorHover < 0) 8.dp else 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("光标样式", fontSize = 16.sp, color = V3White,
                modifier = Modifier.weight(1f, fill = false), maxLines = 1)
            Spacer(Modifier.width(10.dp))
            if (on) {
                CursorGlyph(style = s.focusArrowStyle, width = 32.dp, height = 32.dp)
                Spacer(Modifier.width(8.dp))
                Text(styleName, fontSize = 13.sp, color = V3Light, maxLines = 1)
            } else {
                Text("已关闭", fontSize = 13.sp, color = V3Muted)
            }
            Spacer(Modifier.width(10.dp))
            Switch(checked = on, onCheckedChange = { vm.setShowFocusArrow(it) })
        }
        // ── 样式区：仅开启时展开 ──
        if (on) {
            Spacer(Modifier.height(10.dp))
            // ★ 醒目提示遥控器两级操作（用户此前不知道按↓能进样式区，误以为只能开关）
            Text("遥控器：按 ↓ 进入样式选择 → ← → 切换 → OK 生效 → ↑ 返回",
                fontSize = 13.sp, color = V3Blue)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CURSOR_STYLE_NAMES.forEachIndexed { i, name ->
                    val applied = i == s.focusArrowStyle
                    val hover = i == s.cursorHover
                    Box(
                        Modifier.weight(1f)
                            .background(if (applied) V3Blue.copy(alpha = 0.22f) else V3Focus, RoundedCornerShape(10.dp))
                            .then(if (hover) Modifier.border(2.dp, V3Blue, RoundedCornerShape(10.dp))
                                  else Modifier.border(1.dp, V3Border, RoundedCornerShape(10.dp)))
                            .clickable { vm.setFocusArrowStyle(i) }
                            .padding(6.dp),
                    ) {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            // ★ 生效标记与图标明显错开：图形缩到24dp居中，角标放右上角并往外偏移，
                            //   落在图形右上方的空白处、和图形分离（不再紧贴重叠），且仍在卡片范围内。
                            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                                CursorGlyph(style = i, width = 24.dp, height = 24.dp)
                                if (applied) {
                                    // ★ 用矢量 Check 图标替代字符✓（字符在圆里基线偏移会被裁切显示不全）
                                    Box(
                                        Modifier.size(18.dp).align(Alignment.TopEnd)
                                            .offset(x = 8.dp, y = 2.dp)
                                            .background(V3Blue, RoundedCornerShape(999.dp)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Filled.Check, contentDescription = "已生效",
                                            modifier = Modifier.size(12.dp), tint = Color.White)
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(name, fontSize = 10.sp, color = if (applied || hover) V3White else V3Light, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JumpCard(title: String, value: String, compact: Boolean, focused: Boolean = false,
                     onClick: () -> Unit) {
    SettingCard(title, compact, focused = focused) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable(onClick = onClick)) {
            Text(value, fontSize = 14.sp, color = V3Light)
            Spacer(Modifier.width(8.dp))
            Text("›", fontSize = 22.sp, color = V3Muted)
        }
    }
}

/** ⏳ 占位项（待开发）：文字置灰、不可点击；但可显示焦点框（↑↓能移到它，为将来功能预留）。 */
@Composable
private fun PlaceholderCard(title: String, hint: String, compact: Boolean, focused: Boolean = false) {
    SettingCard(title, compact, muted = true, focused = focused) {
        Text(hint, fontSize = 14.sp, color = V3Muted.copy(alpha = 0.45f))
    }
}

@Composable
private fun InfoCard(title: String, value: String, compact: Boolean) {
    SettingCard(title, compact) { Text(value, fontSize = 14.sp, color = V3Light) }
}

private fun LazyListScope.v3SourceCards(vm: BootViewModel, compact: Boolean) {
    val s = vm.state
    fun f(i: Int) = s.v3Panel == 1 && s.v3Item == i   // 焦点是否落在该项（序号与 vm.v3Items(0) 一致）
    val tagF = if (f(1)) s.settingTag else -1
    item { GroupTitle("源添加") }
    item {
        SettingCard("添加直播源", compact, focused = f(0)) {
            // ★ 输入框本身可点：直达"输入地址"页粘贴 M3U/URL（老人不必先找扫码按钮）
            Text("粘贴 / 输入 M3U 订阅地址", fontSize = 13.sp, color = V3Light,
                modifier = Modifier.weight(1f).background(V3Focus, RoundedCornerShape(10.dp))
                    .clickable { vm.openSourceFromDialog() }
                    .padding(horizontal = 12.dp, vertical = 8.dp), maxLines = 1)
            Spacer(Modifier.width(8.dp))
            Text("扫码添加", fontSize = 13.sp, color = V3White,
                modifier = Modifier.background(V3Blue, RoundedCornerShape(10.dp))
                    .clickable { vm.showAddSourceDialog() }
                    .padding(horizontal = 14.dp, vertical = 8.dp))
        }
    }
    item { GroupTitle("源切换") }
    item {
        // ★ 2026-12-15：没有自定义源时，"使用自定义订阅源"必须置灰不可选，
        //   否则 SP 残留旧值会让 UI 错误高亮自定义（用户误解"没源却选中自定义"）。
        //   触摸点击 tag 立即保存（TagGroup 的 clickable 直接调 setSubSourceMode，无需 OK）。
        val hasCustom = vm.hasCustomSource()
        val srcSelected = if (s.subSourceMode == vm.subSourceTags[0] && hasCustom) 0 else 1
        SettingCard("订阅源类型", compact, focused = f(1)) {
            TagGroup(vm.subSourceTags, srcSelected,
                { vm.setSubSourceMode(vm.subSourceTags[it]) },
                defaultIdx = 1, enabled = true, focusIdx = tagF,
                disabledIdx = if (hasCustom) -1 else 0)
        }
    }
    // ★ 固定占一个 item（有无提示都占），保证焦点物理索引稳定，滚动映射不会错位
    item {
        if (!vm.hasCustomSource())
            Text("提示：尚未添加自定义订阅源，请先通过上方【扫码/输入地址】添加后再选择",
                fontSize = 12.sp, color = V3Muted,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
    }
    // ★ 已删除"分组管理/恢复隐藏分类"（与播放设置里的分类管理重复）
    item { GroupTitle("缓存") }
    item { JumpCard("清除订阅缓存", "点击清理", compact, focused = f(2)) { vm.confirmClearPlaylistCache() } }
    item { GroupTitle("快捷入口") }
    item { JumpCard("局域网配置", "进入页面", compact, focused = f(3)) { vm.v3SetPage(4) } }
}

private fun LazyListScope.v3PlayCards(vm: BootViewModel, compact: Boolean) {
    val s = vm.state
    fun f(i: Int) = s.v3Panel == 1 && s.v3Item == i   // 序号与 vm.v3Items(1) 一致
    item { GroupTitle("解码选项") }
    item {
        SettingCard("解码模式", compact, focused = f(0)) {
            TagGroup(vm.decoderTags, vm.decoderTags.indexOf(s.decoder).coerceAtLeast(0),
                { vm.setDecoderMode(vm.decoderTags[it]) }, defaultIdx = 1,
                focusIdx = if (f(0)) s.settingTag else -1)
        }
    }
    item { GroupTitle("画面设置") }
    item {
        SettingCard("全局画面比例", compact, focused = f(1)) {
            TagGroup(vm.fitTags, vm.fitTags.indexOf(s.screenScale).coerceAtLeast(0),
                { vm.setScreenScale(vm.fitTags[it]) }, defaultIdx = 0,
                focusIdx = if (f(1)) s.settingTag else -1)
        }
    }
    // ★ 已删除"清晰度切换/音轨选择"两个未实现占位项（用户规格：清除冗余、界面干净）
    item { GroupTitle("分类管理") }
    item { JumpCard("频道分类隐藏", "进入管理", compact, focused = f(2)) { vm.openGroupHide() } }
}

private fun LazyListScope.v3DisplayCards(vm: BootViewModel, compact: Boolean) {
    val s = vm.state
    fun f(i: Int) = s.v3Panel == 1 && s.v3Item == i   // 序号与 vm.v3Items(2) 一致
    item { GroupTitle("界面文字") }
    item {
        SettingCard("频道字体大小", compact, focused = f(0)) {
            TagGroup(vm.fontScaleTags, vm.fontScaleTags.indexOf(s.fontScale).coerceAtLeast(0),
                { vm.setFontScale(vm.fontScaleTags[it]) }, defaultIdx = 1,
                focusIdx = if (f(0)) s.settingTag else -1)
        }
    }
    item { GroupTitle("播放界面") }
    item { SwitchCard("网速显示", s.showBitrate, compact, focused = f(1)) { vm.setShowBitrate(it) } }
    item { CursorStyleCard(vm, compact, focused = f(2)) }
    item { GroupTitle("按键行为") }
    item { SwitchCard("数字换台", vm.settings.digitSwitchEnabled, compact, focused = f(3)) { vm.setDigitSwitch(it) } }
    item { SwitchCard("双击返回快速退出", vm.settings.doubleBackExit, compact, focused = f(4)) { vm.setDoubleBackExit(it) } }
}

private fun LazyListScope.v3DingCards(vm: BootViewModel, compact: Boolean) {
    val s = vm.state
    fun f(i: Int) = s.v3Panel == 1 && s.v3Item == i   // 序号与 vm.v3Items(3) 一致
    item { GroupTitle("上报配置") }
    item { SwitchCard("上报总开关", s.dingNotifyEnable, compact, focused = f(0)) { vm.setDingNotify(it) } }
    item {
        JumpCard("机器人地址", if (s.dingToken.isNotBlank()) "已配置" else "未配置", compact, focused = f(1)) {
            vm.openDingTokenPage()
        }
    }
    item { GroupTitle("上报状态") }
    item {
        val rawFlags = s.dingStatusFlags
        val flags = if (rawFlags.contains(",")) rawFlags.split(",")
                    else rawFlags.map { it.toString() }   // 兼容老数据「○○○○○」
        val labels = listOf("软件启动", "设备型号", "网络地址", "订阅源结果", "运行异常")
        Column(
            Modifier.fillMaxWidth().background(V3Card, RoundedCornerShape(16.dp))
                .border(1.dp, V3Border, RoundedCornerShape(16.dp)).padding(18.dp),
        ) {
            labels.forEachIndexed { i, label ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, fontSize = 14.sp, color = V3Light, modifier = Modifier.weight(1f))
                    Text(flags.getOrNull(i) ?: "○", fontSize = 16.sp,
                        color = when (flags.getOrNull(i)) { "✓" -> V3Blue; "✗" -> Color(0xFFFF7043); else -> V3Muted })
                }
            }
        }
    }
}

private fun LazyListScope.v3LanCards(vm: BootViewModel, compact: Boolean) {
    val s = vm.state
    fun f(i: Int) = s.v3Panel == 1 && s.v3Item == i   // 序号与 vm.v3Items(4) 一致
    item { GroupTitle("局域网服务") }
    // ★ 2026-12-15：合并"配置页面/扫码访问"两个重复入口为一个；
    //   验证码不再在此写死显示（原来写死8426是bug），进入配置页后页面内显示真实 qrPin。
    item { JumpCard("配置页面", "扫码/输入地址配置", compact, focused = f(0)) { vm.v3OpenLanConsole() } }
    item {
        Text("进入后可扫码或输入地址访问本机配置，验证码在配置页内显示",
            fontSize = 12.sp, color = V3Muted,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
    }
}

private fun LazyListScope.v3AboutCards(vm: BootViewModel, compact: Boolean) {
    val s = vm.state
    fun f(i: Int) = s.v3Panel == 1 && s.v3Item == i   // 序号与 vm.v3Items(5) 一致
    item { GroupTitle("应用信息") }
    item { InfoCard("应用名称", "元TV", compact) }
    item { InfoCard("应用版本", "V${vm.appVersion}", compact) }
    item { InfoCard("设备型号", android.os.Build.MODEL, compact) }
    item { InfoCard("当前源模式", s.subSourceMode, compact) }
    item { GroupTitle("更新") }
    // ★ 检查更新：暂未开放不可激活，但纳入焦点（↑↓可移到、能看见焦点框），为将来更新功能预留
    item { PlaceholderCard("检查更新", "暂未开放", compact, focused = f(0)) }
}
