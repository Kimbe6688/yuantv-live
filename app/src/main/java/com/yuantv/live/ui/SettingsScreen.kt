package com.yuantv.live.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material3.TextField
import androidx.compose.material3.Switch
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuantv.live.core.BootViewModel
import com.yuantv.live.core.Overlay

/** VsTV 同一套视觉语言：深灰圆角卡片，选中白底黑字，不用满屏亮蓝。 */
private val PageBg = Color(0xFF0A0E14)
private val CardBg = Color(0xFF22262E)
private val CardOn = Color(0xFFFFFFFF)
private val TextOn = Color(0xFF121212)
private val TextMain = Color(0xFFECEFF2)
private val TextSub = Color(0xFF8E97A3)

/** ★ VsTV 单栏两级设置：主菜单 6 项竖排；点一项进子页；局域网控制/关于是整页。 */
@Composable
fun SettingsScreen(vm: BootViewModel, compact: Boolean = false, modifier: Modifier = Modifier) {
    val s = vm.state
    when (s.overlay) {
        Overlay.SOURCE -> { SourceConfigPanel(vm, compact, modifier); return }
        Overlay.ABOUT -> { LanControlPanel(vm, compact, modifier); return }
        Overlay.ABOUT_INFO -> { AboutInfoPanel(vm, compact, modifier); return }
        Overlay.DINGTALK -> { DingTalkPanel(vm, compact, modifier); return }
        Overlay.GROUP_MANAGE -> { GroupManagePanel(vm, compact, modifier); return }
        Overlay.PAGE_SOURCE -> { SourceSettingsPage(vm, compact, modifier); return }
        Overlay.PAGE_PLAY -> { PlaySettingsPage(vm, compact, modifier); return }
        Overlay.PAGE_DISPLAY -> { DisplaySettingsPage(vm, compact, modifier); return }
        Overlay.PAGE_REMOTE -> { RemoteSettingsPage(vm, compact, modifier); return }
        else -> {}
    }

    val inSub = s.settingsSubmenu >= 0
    val title = if (inSub) vm.settingsRows.getOrNull(s.settingsFocus)?.first.orEmpty() else "设置"
    val rows: List<Pair<String, String>> = if (inSub) {
        vm.submenuRows.mapIndexed { i, (label, on) -> label to if (on) "✓" else "" }
    } else {
        vm.settingsRows
    }
    val focus = if (inSub) s.settingsSubmenu else s.settingsFocus

    Column(
        modifier.fillMaxSize().background(PageBg)
            .padding(horizontal = if (compact) 20.dp else 40.dp, vertical = if (compact) 14.dp else 22.dp),
    ) {
        Text(title, fontSize = if (compact) 20.sp else 23.sp, fontWeight = FontWeight.Bold,
            color = TextMain, modifier = Modifier.padding(bottom = 12.dp))
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            itemsIndexed(rows) { i, (label, value) ->
                val on = i == focus
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(if (on) CardOn else CardBg)
                        .clickable {
                            if (inSub) vm.onSubmenuRowTap(i) else vm.onSettingsRowTap(i)
                        }
                        .padding(horizontal = 20.dp, vertical = if (compact) 5.dp else 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, fontSize = if (compact) 14.sp else 15.sp,
                        color = if (on) TextOn else TextMain, modifier = Modifier.weight(1f))
                    if (value.isNotBlank()) Text(value, fontSize = 15.sp,
                        color = if (on) TextOn else TextSub)
                }
            }
        }
        Text(
            if (inSub) "返回键 / 左键 返回    OK 选择" else "OK 进入    ↑↓ 选择    菜单键返回",
            fontSize = 13.sp, color = TextSub,
            modifier = Modifier.clickable { if (inSub) vm.backToSettingsMain() }
                .padding(top = 8.dp),
        )
    }
}

/** 局域网控制页：左侧二维码，右侧 4 位验证码 + 地址。 */
@Composable
fun LanControlPanel(vm: BootViewModel, compact: Boolean = false, modifier: Modifier = Modifier) {
    val s = vm.state
    val qr = remember(s.qrContent) {
        if (s.qrContent.isEmpty()) null else runCatching { qrImageBitmap(s.qrContent) }.getOrNull()
    }
    Box(modifier.fillMaxSize().background(PageBg), contentAlignment = Alignment.Center) {
        Row(
            Modifier.fillMaxWidth(0.94f).clip(RoundedCornerShape(28.dp))
                .background(CardBg).padding(32.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(32.dp),
        ) {
            Column(Modifier.width(340.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("局域网控制", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = TextMain)
                Spacer(Modifier.height(6.dp))
                Text("手机扫码打开控制台", fontSize = 15.sp, color = TextSub)
                Spacer(Modifier.height(20.dp))
                if (qr != null) {
                    Box(Modifier.clip(RoundedCornerShape(20.dp)).background(Color.White).padding(14.dp)) {
                        Image(bitmap = qr, contentDescription = "扫码", modifier = Modifier.size(240.dp))
                    }
                } else {
                    Text("二维码不可用", color = TextSub)
                }
            }
            Column(Modifier.weight(1f)) {
                // ★ 2026-12-15：验证码已取消（服务随页面开关，无需验证码），改显示配置说明
                Text("控制台地址", fontSize = 16.sp, color = TextSub)
                Spacer(Modifier.height(6.dp))
                Text(s.configAddress, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextMain, maxLines = 1)
                Spacer(Modifier.height(20.dp))
                Text("① 手机连同一 WiFi，扫左侧二维码打开配置页",
                    fontSize = 14.sp, color = TextSub, lineHeight = 22.sp)
                Text("② 可填订阅地址（多个用 || 分隔）、钉钉 Token",
                    fontSize = 14.sp, color = TextSub, lineHeight = 22.sp)
                Text("③ 点「保存配置」或「刷新订阅」即生效",
                    fontSize = 14.sp, color = TextSub, lineHeight = 22.sp)
                Spacer(Modifier.height(8.dp))
                Text("仅在本页面打开时可用，关闭后手机无法访问。", fontSize = 13.sp, color = TextSub)
            }
        }
    }
}

/**
 * ★ 分类管理页（用户规格）：列出所有源分类，OK 切换隐藏/显示。
 *   已隐藏的置灰+删除线；上下键移动焦点、蓝色描边；BACK 返回设置页。
 *   不再跳到频道列表页，交互在设置页内完成。
 */
@Composable
fun GroupManagePanel(vm: BootViewModel, compact: Boolean = false, modifier: Modifier = Modifier) {
    val s = vm.state
    val names = vm.allGroupNames()
    Column(modifier.fillMaxSize().background(PageBg).padding(horizontal = 40.dp, vertical = 20.dp)) {
        Text("分类管理", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = TextMain)
        Spacer(Modifier.height(6.dp))
        Text("上下键选择分类 · OK 隐藏/显示 · 返回键完成", fontSize = 14.sp, color = TextSub)
        Spacer(Modifier.height(14.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(names) { i, name ->
                val hidden = vm.isGroupHidden(name)
                val focused = i == s.groupFocus
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(CardBg)
                        .then(if (focused) Modifier.border(3.dp, Color(0xFF0096FF), RoundedCornerShape(12.dp)) else Modifier)
                        .clickable { vm.setGroupFocus(i); vm.toggleGroupHiddenAt(i) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(name, fontSize = if (compact) 16.sp else 19.sp,
                        fontWeight = if (focused) FontWeight.Bold else FontWeight.Normal,
                        color = if (hidden) Color(0xFF6B7684) else TextMain,
                        textDecoration = if (hidden) TextDecoration.LineThrough else null,
                        maxLines = 1, modifier = Modifier.weight(1f))
                    Text(if (hidden) "已隐藏" else "显示中", fontSize = 13.sp,
                        color = if (hidden) Color(0xFF6B7684) else Color(0xFF0096FF))
                }
            }
        }
    }
}

/**
 * ★ 钉钉上报设置页：说明上报内容 / IPv6 开关（甲壳虫 ADB 用途）/ Token 输入 / 总开关 / 测试。
 * 只有 settingsRows 里出现「钉钉上报」项（配了 token）才能进这一页。
 */
@Composable
fun DingTalkPanel(vm: BootViewModel, compact: Boolean = false, modifier: Modifier = Modifier) {
    val s = vm.state
    val tokenInput = remember { mutableStateOf(maskToken(s.dingToken)) }
    val keywordInput = remember { mutableStateOf(vm.settings.dingKeyword) }
    val testResult = remember { mutableStateOf("") }
    // ★ 遥控器焦点：只用 ViewModel 的 subPageFocus 画白框做视觉焦点，不让 TextField 抢真焦点
    //   （TextField 抢真焦点后会吃掉方向键，导致无法在页面内移动焦点）
    // 焦点描边（控件被遥控器选中时画白框）
    fun focusMod(i: Int) = Modifier.then(
        if (s.subPageFocus == i) Modifier.border(3.dp, Color(0xFF4C8DFF), RoundedCornerShape(10.dp)) else Modifier
    )
    Column(
        modifier.fillMaxSize().background(PageBg).padding(horizontal = 40.dp, vertical = 16.dp),
    ) {
        Text("钉钉上报", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = TextMain)
        Spacer(Modifier.height(12.dp))
        val leftBlock: @Composable () -> Unit = {
            // 左栏：上报内容清单
            Column {
                Text("上报内容", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextMain)
                Spacer(Modifier.height(8.dp))
                val items = listOf(
                    "📱 设备型号与上报时间",
                    "📡 IP 归属地（省份 + 运营商）",
                    "🏠 局域网 IPv4 地址",
                    "🌐 公网 IPv6 地址（可单独关闭）",
                    "📺 订阅源更新结果与频道增减",
                )
                Column(Modifier.clip(RoundedCornerShape(12.dp)).background(CardBg).padding(12.dp)) {
                    items.forEach {
                        Text(it, fontSize = 14.sp, color = TextMain, modifier = Modifier.padding(vertical = 4.dp))
                    }
                }
            }
        }
        val rightBlock: @Composable () -> Unit = {
            // 右栏：Token + 按钮 + 两个开关 + ADB 说明
            Column {
                Text("机器人 access_token", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextMain)
                Spacer(Modifier.height(8.dp))
                TextField(
                    value = tokenInput.value, onValueChange = {
                        tokenInput.value = it
                        vm.updateDingDraft(it, keywordInput.value)
                    },
                    placeholder = { Text("填钉钉群机器人的 access_token", color = TextSub) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .then(focusMod(0)),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = CardBg, unfocusedContainerColor = CardBg,
                        focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                        focusedIndicatorColor = Color.White, unfocusedIndicatorColor = Color.Transparent,
                        cursorColor = Color.White,
                    ),
                )
                Spacer(Modifier.height(10.dp))
                // ★ 电视用户无法用遥控器输入64位Token → 提供"手机扫码配置"入口跳局域网配置页
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(CardBg)
                    .then(focusMod(1))
                    .clickable { vm.dingToLanConfig() }
                    .padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text("📱 手机扫码配置 Token（推荐）", fontSize = 15.sp, color = TextMain)
                }
                Spacer(Modifier.height(10.dp))
                // ★ 安全关键词：群机器人若设了"自定义关键词"，必须填，否则 errcode=310000 上报失败
                Text("安全关键词（群机器人若设了自定义关键词必填）", fontSize = 14.sp, color = TextSub)
                Spacer(Modifier.height(6.dp))
                TextField(
                    value = keywordInput.value, onValueChange = {
                        keywordInput.value = it
                        vm.updateDingDraft(tokenInput.value, it)
                    },
                    placeholder = { Text("填群机器人要求的关键词，如：元TV", color = TextSub) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .then(focusMod(2)),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = CardBg, unfocusedContainerColor = CardBg,
                        focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                        focusedIndicatorColor = Color.White, unfocusedIndicatorColor = Color.Transparent,
                        cursorColor = Color.White,
                    ),
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val doSave = {
                        vm.setDingToken(resolveToken(tokenInput.value, s.dingToken))
                        vm.setDingKeyword(keywordInput.value)
                    }
                    val doTest = {
                        val t = resolveToken(tokenInput.value, s.dingToken)
                        vm.setDingToken(t)
                        vm.setDingKeyword(keywordInput.value)
                        vm.testDingReport { ok, msg -> testResult.value = msg }
                    }
                    // ★ 焦点2/3 高亮；遥控器 OK 由 ViewModel(焦点2保存/3测试)统一处理，触摸走 clickable
                    Box(Modifier.clip(RoundedCornerShape(10.dp)).background(CardOn)
                        .then(focusMod(3))
                        .clickable { doSave() }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                        Text("保存", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = TextOn)
                    }
                    Box(Modifier.clip(RoundedCornerShape(10.dp)).background(CardBg)
                        .then(focusMod(4))
                        .clickable { doTest() }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                        Text("测试上报", fontSize = 15.sp, color = TextMain)
                    }
                }
                Spacer(Modifier.height(14.dp))
                SmallToggle("启用钉钉上报", s.dingNotifyEnable, { vm.setDingNotify(it) }, focused = s.subPageFocus == 5)
                Spacer(Modifier.height(8.dp))
                SmallToggle("上报公网 IPv6", s.dingReportIpv6, { vm.setDingReportIpv6(it) }, focused = s.subPageFocus == 6)
                Spacer(Modifier.height(6.dp))
                Text("IPv6 用于甲壳虫 ADB 远程协助（[IPv6]:5555）；关闭后显示「已隐藏」。留空保存会移除机器人。",
                    fontSize = 12.sp, color = TextSub, lineHeight = 17.sp)
                if (testResult.value.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(testResult.value, fontSize = 13.sp, color = TextSub)
                }
            }
        }
        if (compact) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                leftBlock(); rightBlock()
            }
        } else {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Box(Modifier.weight(1f)) { leftBlock() }
                Box(Modifier.weight(1f)) { rightBlock() }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("按返回键回到设置", fontSize = 12.sp, color = TextSub,
            modifier = Modifier.clickable { vm.backToSettingsMain() })
    }
}

/** 若用户没改脱敏串（仍含 ****），保存时用真实 token，避免把星号写进去。 */
private fun resolveToken(input: String, real: String): String =
    if (input.contains("****") || input == maskToken(real)) real else input

/** Token 脱敏显示：前 6 后 6，中间星号；不足 12 位则全部打码。 */
private fun maskToken(token: String): String = when {
    token.isEmpty() -> ""
    token.length <= 12 -> "*".repeat(token.length)
    else -> token.take(6) + "****" + token.takeLast(6)
}

@Composable
private fun SmallToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit, focused: Boolean = false) {
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(CardBg)
            .then(if (focused) Modifier.border(2.dp, Color.White, RoundedCornerShape(10.dp)) else Modifier)
            .clickable { onChange(!checked) }.padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 15.sp, color = TextMain, modifier = Modifier.width(160.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(CardBg)
            .clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 17.sp, color = TextMain, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** 关于页：纯文字大「元TV」作 LOGO + 版本，背景不透明（修掉底层文字透出）。 */
@Composable
fun AboutInfoPanel(vm: BootViewModel, compact: Boolean = false, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(PageBg), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // ★ 和开机页同一「电视+元」白色图形Logo，透明底叠加蓝色背景
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(com.yuantv.live.R.drawable.logo_yuan_white),
                contentDescription = "元TV",
                modifier = Modifier.size(140.dp),
            )
            Spacer(Modifier.height(14.dp))
            Text("版本 ${vm.appVersion}", fontSize = 18.sp, color = TextSub)
            Spacer(Modifier.height(48.dp))
            Text("打开就能看", fontSize = 15.sp, color = TextSub)
        }
    }
}

/** 输入直播源页。 */
@Composable
private fun SourceConfigPanel(vm: BootViewModel, compact: Boolean = false, modifier: Modifier = Modifier) {
    val s = vm.state
    // ★ 2026-12-15：当前是内置源时输入框留空——内置源地址不该预填进来误导用户
    //   （用户看到框里有地址、设置页却说"没有自定义源"而置灰，逻辑矛盾）。
    //   只有真正的自定义源才预填。与设置页 hasCustomSource() 用同一判断 isDefault，保持一致。
    val input = remember { mutableStateOf(if (com.yuantv.live.core.AppConfig.isDefault(s.sourceUrl)) "" else s.sourceUrl) }
    Column(modifier.fillMaxSize().background(PageBg).padding(36.dp),
        verticalArrangement = Arrangement.Center) {
        Text("输入直播源", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = TextMain)
        Spacer(Modifier.height(8.dp))
        Text("填订阅网址，或直接粘贴整份 TXT / M3U 直播源", fontSize = 15.sp, color = TextSub)
        Spacer(Modifier.height(18.dp))
        TextField(
            value = input.value, onValueChange = { input.value = it },
            placeholder = { Text("https://.../直播源.txt  或  CCTV-1,http://...", color = TextSub) },
            modifier = Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(16.dp)),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = CardBg, unfocusedContainerColor = CardBg,
                focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                focusedIndicatorColor = Color.White, unfocusedIndicatorColor = Color.Transparent,
                cursorColor = Color.White,
            ),
        )
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.clip(RoundedCornerShape(14.dp)).background(CardOn)
                .clickable { vm.submitSourceInput(input.value) }.padding(horizontal = 26.dp, vertical = 14.dp),
            ) { Text("保存到电视", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextOn) }
            Box(Modifier.clip(RoundedCornerShape(14.dp)).background(CardBg)
                .clickable { input.value = "" }.padding(horizontal = 22.dp, vertical = 14.dp),
            ) { Text("清空", fontSize = 17.sp, color = TextMain) }
        }
        Spacer(Modifier.height(18.dp))
        Text("当前主源：${
            if (s.sourceUrl.isEmpty()) "未设置 / 本地推送"
            else if (com.yuantv.live.core.AppConfig.isDefault(s.sourceUrl)) "【APP内置默认源】"
            else s.sourceUrl
        }", fontSize = 14.sp, color = TextSub)
        Text("遥控器输入较慢，建议用【局域网控制】页手机扫码推送。", fontSize = 14.sp, color = TextSub,
            modifier = Modifier.padding(top = 8.dp))
        Text("按返回键收起", fontSize = 14.sp, color = TextSub,
            modifier = Modifier.clickable { vm.backToSettingsMain() }.padding(top = 10.dp))
    }
}


/** VsTV 风格设置整页骨架：标题 + 说明 + 卡片列表 + 返回提示。 */
@Composable
private fun SettingPageScaffold(
    title: String, subtitle: String, compact: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxSize().background(PageBg).padding(horizontal = if (compact) 20.dp else 40.dp,
            vertical = if (compact) 14.dp else 22.dp),
    ) {
        Text(title, fontSize = if (compact) 24.sp else 28.sp, fontWeight = FontWeight.Bold, color = TextMain)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, fontSize = 14.sp, color = TextSub)
        Spacer(Modifier.height(16.dp))
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        Spacer(Modifier.height(8.dp))
        Text("按返回键回到设置", fontSize = 13.sp, color = TextSub,
            modifier = Modifier.clickable { /* 返回由 onKey 处理 */ })
    }
}

/** 可点击设置行：标题 + 右侧当前值。 */
@Composable
private fun SettingRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(CardBg)
            .clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 16.sp, color = TextMain,
            modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(12.dp))
        if (value.isNotBlank()) Text(value, fontSize = 14.sp, color = TextSub,
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 260.dp))
    }
}

/** 开关设置行。 */
@Composable
private fun SettingSwitchRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(CardBg)
            .clickable { onChange(!value) }.padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 16.sp, color = TextMain, modifier = Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = onChange)
    }
}

/** 直播源整页。 */
@Composable
private fun SourceSettingsPage(vm: BootViewModel, compact: Boolean, modifier: Modifier = Modifier) {
    val s = vm.state
    val urls = s.channels.getOrNull(s.index)?.urls.orEmpty()
    SettingPageScaffold("直播源", "管理订阅地址、线路和频道列表", compact) {
        SettingRow("当前订阅", s.sourceUrl.ifBlank { "本地推送" }) { vm.openSourceFromBar() }
        SettingRow("当前线路", "${s.lineIndex + 1}/${urls.size}") { vm.openLinesFromBar() }
        SettingRow("订阅地址设置", if (s.sourceUrl.isNotBlank()) "已设置" else "未设置") { vm.openSourceFromBar() }
        SettingRow("立即刷新订阅", "") { vm.refreshInBackgroundPublic() }
        SettingRow("撤销上次改动", "") { vm.restorePreviousSnapshot() }
        SettingRow("清空源与缓存", "") { vm.setSource("", emptyList()) }
        SettingRow("播放诊断", "") { vm.openDiagFromBar() }
    }
}

/** 播放设置整页。 */
@Composable
private fun PlaySettingsPage(vm: BootViewModel, compact: Boolean, modifier: Modifier = Modifier) {
    val s = vm.state
    SettingPageScaffold("播放设置", "解码、换源与开机播放，改完立即生效", compact) {
        SettingRow("解码方式", s.decoder) { vm.cycleDecoder() }
        SettingRow("超时换源", "${vm.timeOutSeconds} 秒") { vm.cycleTimeOut() }
        SettingSwitchRow("开机自动播放", vm.bootAutoPlayEnabled) { vm.setBootAutoPlay(it) }
        SettingRow("播放诊断", "") { vm.openDiagFromBar() }
    }
}

/** 显示与EPG整页。 */
@Composable
private fun DisplaySettingsPage(vm: BootViewModel, compact: Boolean, modifier: Modifier = Modifier) {
    val s = vm.state
    SettingPageScaffold("显示与EPG", "画面比例、节目单与屏幕信息开关", compact) {
        SettingRow("画面比例", s.screenScale) { vm.cycleScreenScale() }
        SettingSwitchRow("显示时间", s.showClock) { vm.setShowClock(it) }
        SettingSwitchRow("显示速度", s.showBitrate) { vm.setShowBitrate(it) }
    }
}

/** 遥控与按键整页。 */
@Composable
private fun RemoteSettingsPage(vm: BootViewModel, compact: Boolean, modifier: Modifier = Modifier) {
    val s = vm.state
    SettingPageScaffold("遥控与按键", "适配电视遥控器的菜单键与诊断", compact) {
        SettingRow("学习菜单键", if (vm.menuKeyLearned) "已学" else "系统默认") { vm.openKeyLearnFromBar() }
        SettingRow("恢复默认菜单键", "") { vm.resetMenuKey() }
        SettingRow("播放诊断", "") { vm.openDiagFromBar() }
    }
}
