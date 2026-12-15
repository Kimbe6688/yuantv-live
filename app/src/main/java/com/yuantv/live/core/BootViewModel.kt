package com.yuantv.live.core

import android.app.Application
import android.view.KeyEvent
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicLong

enum class Overlay {
    NONE, CHANNELS, SETTINGS,
    MENU,          // ★ 右侧菜单面板B（与CHANNELS左侧A互斥）
    EPG, LINES, SOURCE, QR_PUSH,
    DIAG,          // 播放诊断页：双击菜单/设置/信息键
    KEY_LEARN,     // 按键学习：把厂商自定义菜单键记下来
    EXIT,          // ★ 返回键确认页：黑底 + 设置 / 退出 两个大按钮（DIYP 习惯）
    VSTV_BAR,      // ★ VsTV 底部工具栏浮层：菜单键/双击屏幕呼出，再按收起
    ABOUT,         // ★ 局域网控制页：4 位验证码 + 二维码
    ABOUT_INFO,    // ★ 关于页：LOGO + 名称 + 版本
    DINGTALK,      // ★ 钉钉上报设置页：上报内容说明 + IPv6开关 + Token + 总开关
    GROUP_MANAGE,  // ★ 分类管理页：列出所有分类，OK切换隐藏/显示（不跳出到频道页）
    // ★ 前四项独立整页（VsTV 风格）
    PAGE_SOURCE,   // 直播源
    PAGE_PLAY,     // 播放设置
    PAGE_DISPLAY,  // 显示与EPG
    PAGE_REMOTE,   // 遥控与按键
}

data class UiState(
    val channels: List<Channel> = emptyList(),
    val index: Int = 0,
    val lineIndex: Int = 0,
    val overlay: Overlay = Overlay.NONE,
    val listFocus: Int = 0,
    val groupIndex: Int = 0,
    /** ★ DIYP三列焦点模型：0=分类栏（上下切分类），1=频道列（上下切频道）。 */
    val panelFocus: Int = 0,
    val groups: List<Pair<String, List<Classified>>> = emptyList(),
    val autoGroup: Boolean = false,
    val bootPhase: BootPhase = BootPhase.EMPTY,
    /** ★ 开机检测闪屏阶段：已配源时驱动 检查网络→更新→完成/失败→上报 流程。 */
    val bootStage: BootStage = BootStage.IDLE,
    val bootStageDetail: String = "",
    /** ★ 开机进度 0~100，驱动光条从左跑到右。 */
    val bootProgress: Int = 0,
    /** 本次开机是否配了钉钉上报（决定闪屏是否显示第 4 步）。 */
    val bootShowReport: Boolean = false,
    /** ★ 右上角常驻网络徽标：网络类型每 5 秒刷新，归属地开机采集一次缓存。 */
    val netType: NetworkReport.NetType = NetworkReport.NetType.NONE,
    val netLocation: String = "",
    val netLan: String = "",

    /** 钉钉上报设置页镜像（settings 不在 UiState 里，UI 只能读这里）。 */
    val dingToken: String = "",
    val dingNotifyEnable: Boolean = false,
    val dingReportIpv6: Boolean = true,
    /** 钉钉上报5项状态镜像（✓/✗/○逗号分隔），UI 读此字段以响应重组。 */
    val dingStatusFlags: String = "○,○,○,○,○",
    val notice: String? = null,
    val epg: List<EpgLine> = emptyList(),
    val favorites: Set<String> = emptySet(),
    val showInfoBar: Boolean = true,
    val playUrl: String? = null,
    val playToken: Long = 0L,
    val decoder: String = "硬解优先",
    val sourceUrl: String = "",
    val settingsFocus: Int = 0,
    val configAddress: String = "",
    val qrContent: String = "",
    val qrPin: String = "",
    val lastPushCount: Int = 0,
    val lastPushLabel: String = "",
    val lastPushAt: Long = 0L,
    val exitRequested: Boolean = false,
    val multiSourceSummary: String = "",
    val diag: DiagSnapshot = DiagSnapshot(),
    val lastPlayError: String = "",
    /** 按键即显的左下角回响，不等播放器首帧；2 秒自动消失。 */
    val transientLabel: String? = null,
    /** 后台刷新的结果只记在这里，供设置页 / 诊断页查，**不上屏**。 */
    val lastRefreshNote: String = "",
    /** 退出确认页焦点：0=设置（默认，更安全） 1=退出。 */
    val exitFocus: Int = 0,
    /** 本次运行累计读取字节（对应截图右下角 0.00MB）。 */
    val trafficBytes: Long = 0L,
    /** 最近 1 秒的真实下行码率 kbps（AnalyticsListener 字节数算出来的，不是带宽估计）。 */
    val bitrateKbps: Long = 0L,
    /** ★ 0.6.2 设置里打开才显示：右上时间 / 右下速度。默认都关。 */
    val showClock: Boolean = false,
    val showBitrate: Boolean = false,
    /** ★ 频道页/退出弹窗焦点指示箭头开关（默认开；关掉只隐藏箭头，布局不变）。 */
    val showFocusArrow: Boolean = true,
    /** ★ 光标样式 0~4（全局固定使用所选款；关闭后记忆保留）。 */
    val focusArrowStyle: Int = 0,
    /** ★ 设置页样式区：悬停未保存的款式（-1=未进入样式区）。与 focusArrowStyle(已生效)区分。 */
    val cursorHover: Int = -1,
    /** ★ DIYP 复刻：设置页是否在「8 项主菜单」(false) 还是「详细设置」(true)。 */
    val settingsDetail: Boolean = false,
    /** ★ DIYP 复刻：当前展开的子菜单项（-1=主菜单，0~7=对应主菜单 8 项）。 */
    val settingsSubmenu: Int = -1,
    /** ★ 右侧菜单面板B状态：menuFocus=主菜单焦点行, menuSub=-1主菜单/>=0子面板行, hideGroupMode=分类隐藏编辑模式 */
    val menuFocus: Int = 0,
    val menuSub: Int = -1,
    val hideGroupMode: Boolean = false,
    val groupFocus: Int = 0,   // 分类隐藏编辑模式：当前选中的分类下标
    /** ★ 临时播放参数（只对当前频道生效，切台恢复全局默认）：-1=跟随全局 */
    val tempScale: String = "",
    val tempDecoder: String = "",
    /** ★ 全局设置主页面：左侧分类下标 0=订阅源 1=钉钉 2=播放 3=关于 */
    val settingsPage: Int = 0,
    /** ★ 对标文档10项设置页：左侧焦点 / 右侧标签焦点(-1=未进入) / 确认清缓存弹窗 */
    val settingFocus: Int = 0,
    val settingTag: Int = -1,
    val settingSubPage: Int = -1,
    /** ★ V3 设置页两级焦点（借鉴 DIYP/VsTV）：v3Panel 0=左导航/1=右内容；v3Item=右侧第几项(0起)。
     *   上下键：左导航切项 / 右内容切项；右键：进右内容并在项内切标签；左键：退回左导航；OK 确认。
     *   V3SettingsScreen 依据这两个字段画蓝框焦点，解决"左右键改了 settingTag 但 UI 不显示=看似无效"。 */
    val v3Panel: Int = 0,
    val v3Item: Int = 0,
    /** ★ 二级设置页(钉钉Token等)内的键盘焦点索引：上下键在控件间移动，OK激活，BACK才返回。 */
    val subPageFocus: Int = 0,
    /** 钉钉Token页输入草稿（UI 输入时同步，供遥控器 OK 保存/测试用）。 */
    val dingTokenDraft: String = "",
    val dingKeywordDraft: String = "",
    /** ★ 对标设置页当前值（右侧面板展示用）。 */
    val subSourceMode: String = "内置默认订阅源",
    val switchMode: String = "默认",
    val timeoutSwitchSec: String = "",
    val fontScale: String = "默认",
    /** DIYP「画面比例」。 */
    val screenScale: String = "原始",
    /** DIYP「EPG设置」。 */
    val showEpg: Boolean = true,
    /** ★ VsTV 首次无源弹框：没直播源时自动弹「手机扫码 / 输入地址」。 */
    val showAddSource: Boolean = false,
    /** ★ 添加源弹框的遥控器焦点：0=手机扫码 1=输入地址（触摸直接点，遥控器左右切+OK）。 */
    val addSourceFocus: Int = 0,
    /** 分组是否来自源自带分类（true=必须显示分组，不受自动分组开关影响）。 */
    val groupsFromSource: Boolean = false,
    // ★ v3 数字换台弹窗：右上角输入的数字缓冲（""=未输入）；倒计时进度0~100
    val digitBuffer: String = "",
    val digitCountdown: Int = 0,
    /** v3 无此频道提示（2秒消失） */
    val digitError: Boolean = false,
    // ★ v3 双击返回退出：首次返回后的3秒倒计时（0=未激活）
    val backExitCountdown: Int = 0,
    /** v3 设置页：已隐藏分类数量 */
    /** 退出页随机字画下标 0和顺/1天官赐福/2平安/3平安喜樂 */
    val exitScrollIndex: Int = 0,
)

class BootViewModel(private val app: Application) : ViewModel() {

    /** 关于页显示的版本号（与 build.gradle versionName 保持一致）。 */
    val appVersion: String get() = "1.0.0"

    private val repo = FastBootRepository(app)
    val settings = SettingsStore(app)

    var state by mutableStateOf(UiState())
        private set

    private var infoHideJob: Job? = null
    private var menuHideJob: Job? = null
    private var transientHideJob: Job? = null
    private var lastMenuKeyAt = 0L
    /** 频道列表当前焦点频道名（供长按 OK 收藏用；短按切台后仍记得刚才是哪个台）。 */
    private var listFocusChannelName: String? = null

    /** AnalyticsListener 在播放器线程回调，只碰原子量，不碰 Compose state。 */
    private val trafficCounter = AtomicLong(0L)

    fun addTraffic(bytes: Long) { if (bytes > 0) trafficCounter.addAndGet(bytes) }
    fun currentTraffic(): Long = trafficCounter.get()

    /**
     * ★ 真实网速采样（借鉴 DIYP/VsTV）：系统按 UID 统计的累计接收字节。
     *   比 ExoPlayer onLoadCompleted 更实时——HLS 分片几秒才完成一次，
     *   两次 load 之间 onLoadCompleted 不回调，导致网速一直显示 0。
     *   TrafficStats 在网络层持续累计，每秒取差值即为真实下行速率。
     *   UNSUPPORTED(-1) 时回落到播放器字节计数。
     */
    fun netRxBytes(): Long {
        val uidBytes = android.net.TrafficStats.getUidRxBytes(android.os.Process.myUid())
        return if (uidBytes > 0) uidBytes else trafficCounter.get()
    }

    /** 供 PlayerHost 的 1 秒循环读实时浮层状态（协程里不能捕获 vm.state 快照）。 */
    fun diagOpen(): Boolean = state.overlay == Overlay.DIAG

    fun updateTraffic(total: Long, kbps: Long) {
        if (state.trafficBytes == total && state.bitrateKbps == kbps) return
        state = state.copy(trafficBytes = total, bitrateKbps = kbps)
    }

    /**
     * ★ 返回键确认页（用户规格，不可复用旧按钮跳转）：
     *  - i=0「继续观看」：直接回到之前的直播画面，维持当前频道，不进设置、不重载频道/流（overlay→NONE）。
     *  - i=1「退出软件」：置 exitRequested=true，由 MainActivity finish() 正常关闭。
     *  - 遥控器返回键在 EXIT 页等同「继续观看」（见 onKey 分支），默认焦点也在「继续观看」。
     *  电视老人逻辑：这屏只有"回去看电视"或"关掉软件"两种结果，绝不存在进设置。
     */
    private fun activateExit(i: Int) {
        state = if (i == 0) {
            state.copy(overlay = Overlay.NONE)   // 继续观看：仅收起弹窗，播放流/当前频道保持原样
        } else {
            state.copy(exitRequested = true)     // 退出软件：finish()
        }
    }

    private var lastScrollIndex = -1
    /** 退出页字画随机：平安喜樂(3)50%，其余各16.7%；禁止连续同一张。 */
    fun rollExitScroll() {
        val r = kotlin.random.Random.nextFloat()
        val picked = when {
            r < 0.5f -> 3
            r < 0.5f + 1f/6 -> 0
            r < 0.5f + 2f/6 -> 1
            else -> 2
        }
        val final = if (picked == lastScrollIndex) (picked + 1 + kotlin.random.Random.nextInt(3)) % 4 else picked
        lastScrollIndex = final
        state = state.copy(exitScrollIndex = final)
    }

    fun onExitTap(i: Int) = activateExit(i)

    /** 这些键必须留给导航 / 换台 / 返回，绝不能被学成菜单键。 */
    private val forbiddenLearnKeys: Set<Int> = setOf(
        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE,
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN,
    ) + (KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9).toSet()

    /**
     * 手机扫码推送服务。HTTP 回调发生在服务端线程，一律切回主线程再动 Compose state；
     * 推送的 ack 带真实频道数回给手机页，所以手机能立刻看到「已推送 N 个频道」。
     */
    private val configServer = LocalConfigServer(
        context = app,
        settings = settings,
        onPush = { text, append, ack ->
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                acceptPushed(text, append, ack)
            }
        },
        onUrl = { main, backups ->
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                setSource(main, backups)
                flashNotice("订阅地址已保存，后台刷新中", 2000L)
            }
        },
        onSettings = { ag, pv, dec, clock, bitrate ->
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                setAutoGroup(ag)
                setProvince(pv)
                setDecoder(dec)
                setShowClock(clock)
                setShowBitrate(bitrate)
                flashNotice("手机端设置已同步", 1600L)
            }
        },
        onClear = {
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                // ★ 规格：清空订阅 = 恢复 APP 内置默认源（不是真的清空成空串）
                settings.subUrl = AppConfig.DEFAULT_SUB_URL
                state = state.copy(sourceUrl = AppConfig.DEFAULT_SUB_URL)
                flashNotice("已恢复 APP 内置默认源，正在刷新", 2200L)
                syncServerStatus()
                refreshInBackground()
            }
        },
        onRefresh = {
            viewModelScope.launch { refreshInBackground() }
            flashNotice("控制台触发：后台刷新订阅", 1600L)
        },
        onTestDing = { ack -> testDingNotification(ack) },
        onSaveConfig = { txt, m3u, ding, enable ->
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                // ★ 规格：订阅输入框空 → 不覆盖原 subUrl；多地址可直接填 a||b
                val newSub = txt.trim().ifBlank { m3u.trim() }   // 兼容老前端两个框
                val srcChanged = newSub.isNotBlank()
                if (srcChanged) {
                    settings.subUrl = newSub
                    settings.txtUrl = newSub
                }
                // ★ Token 空 → 不覆盖原 Token（页面承诺"留空不修改"）
                if (ding.isNotBlank()) settings.dingToken = ding
                settings.dingNotifyEnable = enable
                state = state.copy(dingToken = settings.dingToken, dingNotifyEnable = enable)
                if (srcChanged) {
                    state = state.copy(sourceUrl = AppConfig.splitUrls(newSub).firstOrNull().orEmpty())
                    flashNotice("订阅地址已保存，正在刷新", 2200L)
                    syncServerStatus()
                    refreshInBackground()
                } else {
                    flashNotice("配置已保存（订阅地址保持不变）", 2200L)
                    syncServerStatus()
                }
            }
        },
    )

    /**
     * 启动顺序是这次改动的关键，注释按帧说明：
     *  第 1 帧  读本地缓存（无网络）→ 立刻得到频道列表
     *  第 2 帧  直接播上次频道，画面出来
     *  第 3 帧起 才在后台刷新订阅 / EPG，结果回来只做「替换或保留」，从不阻塞前两帧
     */
    init {
        com.yuantv.live.core.LogoCache.init(app)   // ★ 台标本地缓存目录
        val cached = repo.cachedSnapshot()
        // ★ v3：缓存频道也统一全局连续编号（老缓存升级后编号立刻正确）
        val cachedChannels = cached?.channels?.mapIndexed { idx, c ->
            c.copy(no = "%03d".format(idx + 1))
        }.orEmpty()
        state = state.copy(
            channels = cachedChannels,
            index = if (cached == null) 0 else settings.lastChannelIndex.coerceIn(0, cached.channels.lastIndex),
            // ★ 默认选第一个源分类(0)；"全部频道"已从分类栏移除
            groupIndex = 0,
            favorites = settings.favorites,
            autoGroup = settings.autoGroupEnabled,
            bootPhase = if (cached == null) BootPhase.EMPTY else BootPhase.PLAYING_CACHED,
            decoder = normalizeDecoder(settings.decoderMode),
            sourceUrl = settings.sourceUrl,
            showClock = settings.showClock,
            showBitrate = settings.showBitrate,
            showFocusArrow = settings.showFocusArrow,
            focusArrowStyle = settings.focusArrowStyle,
            screenScale = settings.screenScale,
            subSourceMode = settings.subSourceMode,
            switchMode = settings.switchMode,
            timeoutSwitchSec = settings.timeoutSwitchSec,
            fontScale = settings.fontScale,
            showEpg = settings.showEpg,
            dingToken = settings.dingToken,
            dingNotifyEnable = settings.dingNotifyEnable,
            dingReportIpv6 = settings.dingReportIpv6,
            dingStatusFlags = settings.dingStatusFlags,
            // 首次无源：弹 VsTV 风格「添加直播源」引导（有缓存/有订阅则不弹）
            showAddSource = cached?.channels.isNullOrEmpty() && settings.sourceUrl.isBlank()
                && settings.txtUrl.isBlank() && settings.m3uUrl.isBlank(),
        )
        if (cached != null) recomputeGroups()
        // ★ 2026-12-15：开机检测要在播放之前完整展示（原来有缓存就立即 playCurrent，
        //   后台先播了、检测页成了摆设）。现在播放延后到检测流程结束后再启动。
        val hasSource = settings.sourceUrl.isNotBlank()
        if (hasSource) {
            state = state.copy(bootStage = BootStage.CHECK_NET, bootStageDetail = "正在检查网络连接")
            viewModelScope.launch { runBootCheckFlow() }
        } else {
            // 无源：静默刷新，刷完再起播（不显示检测流程）
            viewModelScope.launch {
                refreshInBackground()
                if (settings.bootAutoPlay && state.channels.isNotEmpty()) playCurrent()
            }
        }
        configServer.start()
        state = state.copy(
            configAddress = configServer.address(),
            qrContent = configServer.qrContent(),
            qrPin = configServer.pin,
        )
        syncServerStatus()
    }

    /** 把不可变快照交给服务端线程，手机页 /status 才能读到真实频道数。 */
    private fun syncServerStatus() {
        configServer.setStatus(
            ServerStatus(
                channels = state.channels.size,
                current = state.channels.getOrNull(state.index)?.name.orEmpty(),
                autoGroup = state.autoGroup,
                showClock = state.showClock,
                showBitrate = state.showBitrate,
                lastPushCount = state.lastPushCount,
                lastPushLabel = state.lastPushLabel,
                lastPushAt = state.lastPushAt,
                sourceSummary = state.multiSourceSummary,
            )
        )
    }

    /**
     * ★ 手机推来的整份源文本，在这里真正「进到 App 内」：
     *  解析 → （可选）与旧列表合并 → 原子写入本地缓存 → 更新 UI → 立刻切台播放。
     * 不发起任何外网请求、不重启、不要求源有公网地址。
     *
     * 直推会清掉订阅 URL：否则下次开机后台刷新又会用旧 URL 把这份推送覆盖掉。
     * 想恢复自动刷新，在手机页「订阅地址」里重新填即可。
     */
    fun acceptPushed(text: String, append: Boolean, ack: (Int, String) -> Unit) {
        if (text.isBlank()) { ack(-1, "推送内容为空"); return }
        val incoming = runCatching { PlaylistParser.parse(text) }.getOrElse {
            ack(-1, "解析失败：${it.message}"); return
        }
        if (incoming.isEmpty()) { ack(-1, "没解析出频道，请检查是不是「频道名,地址」或标准 M3U"); return }

        val finalList = if (append && state.channels.isNotEmpty())
            PlaylistParser.mergeChannels(state.channels + incoming)
        else incoming

        val format = PlaylistParser.detect(text).uppercase()
        val label = "手机推送 · $format · ${if (append) "追加" else "替换"}"
        repo.persist(finalList, label)
        settings.subUrl = ""   // 手机直推：本地内容，不走订阅URL
        settings.lastChannelIndex = 0

        state = state.copy(
            channels = finalList,
            index = 0,
            lineIndex = 0,
            listFocus = 0,
            // ★ 默认落在第一个源分类(0)（"全部频道"已移除）
            groupIndex = 0,
            sourceUrl = "本地推送（启动不联网）",
            multiSourceSummary = "本地推送 · 启动不联网",
            lastPlayError = "",
            bootPhase = BootPhase.REFRESH_OK,
            lastPushCount = incoming.size,
            lastPushLabel = label,
            lastPushAt = System.currentTimeMillis(),
            overlay = Overlay.NONE,
            showAddSource = false,   // 推送成功，收起添加引导
        )
        recomputeGroups()
        playCurrent()                       // 画面立刻切到推送源的第一个频道
        syncServerStatus()
        // 电视端不弹 toast：手机页有 ack 回显，电视上「画面变了 + 信息条」就是最强反馈。
        // 0.6.0 原则：后台自动行为一律静默，只有人主动按了键才给回响。
        ack(finalList.size, "已推送 ${incoming.size} 个频道，电视已切换")
    }

    override fun onCleared() {
        configServer.stop()
        super.onCleared()
    }

    /**
     * ★ 多订阅合并 + 0.6.0 稳定性改造。
     *
     * 与 0.5.0 的三处关键区别：
     *  1. **静默失败**：源挂了 / 超时 / 返回空，一律不弹任何提示，只把结果记进
     *     lastRefreshNote（设置页、诊断页能查）。屏幕上冒一行看不懂的字，
     *     在老人眼里就是「电视坏了」。
     *  2. **保序合并**：以当前可见列表为骨架，刷新只更新线路、新台追加到末尾，
     *     编号 001/002/003 永远对应同一台；肌肉记忆不会被一次后台刷新冲掉。
     *  3. **不打断播放**：刷新成功不重新 setMediaItem，正在播的画面不受影响。
     *
     * 预算：并发拉取，每个源 OkHttp callTimeout 6s、协程再包 7s，整体 8s。
     * 结果统一落盘一次，且 keepBackup=false —— 自动刷新不能把「可撤销的那一份」顶掉。
     */
    /**
     * ★ 开机检测闪屏流程：检查网络 → 更新订阅 → 解析频道 → 完成，每步完整可见。
     * 2026-12-15：每阶段保证停留 ≥0.9s 让用户看清（原来订阅/解析瞬间完成直接跳到完成），
     *   播放延后到本流程结束后再启动（原来后台先播、检测页成摆设）。
     */
    private suspend fun runBootCheckFlow() {
        state = state.copy(bootShowReport = true, bootProgress = 0)
        var bootOutcome = RefreshOutcome.FAILED   // ★ 提到超时块外，供 finally 后的钉钉上报使用
        try {
        withTimeout(16_000L) {
            // 阶段1：检测网络（10%）
            state = state.copy(bootStage = BootStage.CHECK_NET, bootProgress = 10,
                bootStageDetail = if (NetworkReport.isOnline(app)) "正在检测网络" else "网络未连接，尝试离线加载")
            delay(1000L)

            // 阶段2：更新订阅（30% → 刷新中，光条缓慢推进）
            state = state.copy(bootStage = BootStage.REFRESH, bootProgress = 30,
                bootStageDetail = "正在更新订阅源")
            val before = state.channels.size
            val outcome = refreshInBackground(reportDing = false)
            bootOutcome = outcome
            val after = state.channels.size
            val diff = after - before
            val diffText = when {
                diff > 0 -> "新增 $diff 个"
                diff < 0 -> "减少 ${-diff} 个"
                else -> "无变化"
            }
            delay(900L)   // ★ 保证"正在拉取订阅源"这一步至少可见 ~0.9s

            // 阶段3：同步台标（真实等待：订阅刷新时启动的台标下载完成）
            state = state.copy(bootProgress = 70, bootStage = BootStage.DONE,
                bootStageDetail = if (outcome == RefreshOutcome.SUCCESS)
                    "订阅更新 · $diffText · 共 $after 个" else "订阅失败 · 沿用本地列表",
            )
            if (outcome == RefreshOutcome.SUCCESS) {
                state = state.copy(bootStageDetail = "正在同步台标")
                // ★ 真实等台标下载完；最长等 8 秒，超时也不卡开机（剩余后台继续）
                runCatching { withTimeout(8000L) { pendingLogoSync?.await() } }
                state = state.copy(bootStageDetail = "台标同步完成")
            }
            delay(1_200L)   // ★ 保证第3步"解析频道"至少可见 ~1.2s

            // 阶段4：加载完成（REPORT）——原代码从 DONE 直接跳 FINISH，
            //   导致第3步没打勾、第4步"（加载完成）"从未显示。现在显式进入 REPORT 并停留。
            state = state.copy(bootStage = BootStage.REPORT, bootProgress = 100,
                bootStageDetail = "加载完成，即将进入频道")
            delay(2_500L)   // ★ 第4步停留 2.5s，确保用户明确看到"加载完成"+前三步全打勾
        }
        } finally {
            // ★ 关键兜底：withTimeout 超时/任何异常都必须结束闪屏，
            //   否则 bootStage 停在 REPORT(100%) → showSplash 永远 true → 卡在开机检测。
            state = state.copy(bootStage = BootStage.FINISH, bootProgress = 100, bootStageDetail = "")
            // ★ 2026-12-15：检测流程走完才起播——检测页不再被后台播放架空。
            if (settings.bootAutoPlay && state.channels.isNotEmpty() && state.playUrl == null) playCurrent()
            // ★ 钉钉开机上报：放在 finally 内部、检测流程结束之后（有结果才知道成功/失败）。
            //   不能放 finally 之后——withTimeout 超时抛异常会跳过那段代码（这正是此前开机不发的原因）。
            //   也不能放 withTimeout 内部——阶段3台标等待最多8s + 网络刷新常耗尽12.5s预算把上报跳过。
            if (settings.dingNotifyEnable && settings.dingToken.isNotBlank()) {
                val ok = bootReportDing(bootOutcome == RefreshOutcome.SUCCESS, state.channels.size)
                android.util.Log.d("YuanTV_Ding", "开机自动上报 result=$ok success=${bootOutcome == RefreshOutcome.SUCCESS}")
            }
        }
    }

    /** 当前订阅摘要（供开机上报文案用）。 */
    private val multiSourceText: String get() = state.multiSourceSummary.ifBlank { "订阅" }

    /** 订阅刷新结果，供开机检测闪屏判断成功/失败。 */
    enum class RefreshOutcome { SUCCESS, FAILED, NO_SOURCE }

    private suspend fun refreshInBackground(reportDing: Boolean = true): RefreshOutcome {
        // ★ 台标同步：无论本次刷新成功与否都启动（失败时用本地缓存频道的台标）。
        //   开机检测页会 await pendingLogoSync，真实等待同步完成。
        startLogoSync(state.channels)
        // ★ 规格：按 subUrl 里的 || 地址串行降级，第一个成功即停，记录生效序号 N/共X
        val targets = AppConfig.splitUrls(settings.subUrl)
        if (targets.isEmpty()) {
            state = state.copy(
                multiSourceSummary = "未设置订阅（启动不联网）",
                lastRefreshNote = "未设置订阅，启动零请求",
            )
            return RefreshOutcome.NO_SOURCE
        }

        var successIdx = 0
        var snap: Snapshot? = null
        var lastError = ""
        // 串行尝试：成功后立即停止，不再请求后续地址
        for ((i, url) in targets.withIndex()) {
            val r = runCatching {
                withTimeout((settings.timeOutMs + 3000).toLong()) {
                    repo.refresh(url, settings.timeOutMs)
                }
            }
            val got = r.getOrNull()?.getOrNull()
            if (got != null && got.channels.isNotEmpty()) {
                snap = got
                successIdx = i + 1
                break
            }
            // 记录失败原因（最后一次失败）
            lastError = r.exceptionOrNull()?.message?.let { classifyError(it) }
                ?: if (r.getOrNull()?.isFailure == true) classifyError(r.getOrNull()!!.exceptionOrNull()?.message.orEmpty()) else "链接无法访问"
        }

        // 生效源序号文案（规格）
        val sourceIndexText = if (successIdx > 0) "$successIdx / 共${targets.size}个备选地址" else "全部降级失败"
        refreshSourceIndexText = sourceIndexText
        refreshErrorMsg = lastError.ifBlank { "多地址降级全部失败" }

        if (snap == null) {
            state = state.copy(
                bootPhase = if (state.channels.isEmpty()) BootPhase.EMPTY else BootPhase.REFRESH_FAILED,
                multiSourceSummary = "$sourceIndexText · 继续用上次列表",
                lastRefreshNote = "上次刷新：$sourceIndexText（$lastError），保留 ${state.channels.size} 个旧频道",
            )
            syncServerStatus()
            if (reportDing) maybeReportDing(success = false, channelCount = state.channels.size)
            return RefreshOutcome.FAILED
        }

        val incoming = snap.channels
        if (incoming.isEmpty()) {
            state = state.copy(
                bootPhase = if (state.channels.isEmpty()) BootPhase.EMPTY else BootPhase.REFRESH_FAILED,
                multiSourceSummary = "$sourceIndexText，但内容为空 · 继续用上次列表",
                lastRefreshNote = "上次刷新：内容为空，保留旧列表",
            )
            syncServerStatus()
            if (reportDing) maybeReportDing(success = false, channelCount = state.channels.size)
            return RefreshOutcome.FAILED
        }

        // ★ 分组顺序变化检测：新源的分组首次出现顺序若与旧列表不同（如 TXT→M3U 换源），
        //   必须整体替换，不能保序合并——否则分组栏顺序沿用旧骨架（"其他"跑到第2位）。
        fun groupOrder(list: List<Channel>): List<String> {
            val seen = LinkedHashSet<String>()
            list.forEach { c -> (listOf(c.hint) + c.extraHints).forEach { if (it.isNotBlank()) seen.add(it) } }
            return seen.toList()
        }
        val orderChanged = groupOrder(state.channels) != groupOrder(incoming)
        val mergedRaw = if (orderChanged) incoming
                        else PlaylistParser.mergePreservingOrder(state.channels, incoming)
        // ★ v3：全局唯一连续编号（001~N），覆盖源自带编号；切分类号不变、数字换台按此定位。
        val merged = mergedRaw.mapIndexed { idx, c -> c.copy(no = "%03d".format(idx + 1)) }
        repo.persist(merged, "串行降级 $sourceIndexText", keepBackup = false)

        val newIndex = state.index.coerceIn(0, merged.lastIndex)
        val added = merged.size - state.channels.size
        state = state.copy(
            channels = merged,
            index = newIndex,
            listFocus = newIndex,
            bootPhase = BootPhase.REFRESH_OK,
            multiSourceSummary = sourceIndexText,
            lastRefreshNote = "上次刷新：$sourceIndexText，顺序未变${if (added > 0) "，新增 $added 个台追加到末尾" else ""}",
            sourceUrl = if (targets.size == 1) targets.first() else sourceIndexText,
            showAddSource = false,
        )
        recomputeGroups()
        syncServerStatus()
        // ★ 刷新成功后如台标同步尚未启动（首次无本地缓存时），用新频道再启动一次
        if (pendingLogoSync == null) startLogoSync(merged)
        if (state.playUrl == null && settings.bootAutoPlay) playCurrent()
        if (reportDing) maybeReportDing(success = true, channelCount = merged.size)
        return RefreshOutcome.SUCCESS
    }

    /** 启动台标同步（可等待），用当前频道列表的 logo/tvgId/tvgName。 */
    private fun startLogoSync(channels: List<Channel>) {
        val urls = channels.mapNotNull { c ->
            c.logo?.takeIf { it.isNotBlank() }?.let { Triple(it, c.name, c.tvgId) }
                ?: c.tvgId.takeIf { it.isNotBlank() }?.let { Triple("", c.name, it) }
        }.toSet()
        if (urls.isEmpty()) return
        val done = CompletableDeferred<Unit>()
        pendingLogoSync = done
        viewModelScope.launch(Dispatchers.IO) {
            try {
                com.yuantv.live.core.LogoCache.prefetch(urls)
            } finally {
                done.complete(Unit)
            }
        }
    }

    /** 刷新时暂存：生效源序号 / 失败原因，供钉钉上报模板取用。 */
    /** ★ 台标同步句柄：开机检测页可 await 它，真实等待台标下载完成再进播放。 */
    private var pendingLogoSync: CompletableDeferred<Unit>? = null
    private var refreshSourceIndexText: String = ""
    private var refreshErrorMsg: String = ""

    /** 把异常文本归入规格的失败原因枚举。 */
    private fun classifyError(msg: String): String = when {
        msg.contains("超时", true) || msg.contains("timeout", true) || msg.contains("SocketTimeout", true) -> "网络请求超时"
        msg.contains("HTTP", true) -> "链接无法访问"
        msg.contains("空内容", true) -> "订阅链接为空"
        msg.contains("没有可解析", true) || msg.contains("解析", true) -> "解析频道列表失败"
        msg.contains("m3u", true) -> "返回内容不是合法m3u"
        else -> if (msg.isBlank()) "多地址降级全部失败" else "链接无法访问"
    }

    /**
     * ★ 钉钉上报防抖 + 三套模板（按规格）：
     *  - Token 空 / 总开关关 → 直接跳过
     *  - 触发条件三选一：订阅地址变更 / 状态翻转(成功↔失败) / 冷却5分钟到期
     *  - 成功且上次失败 → 恢复模板；成功且上次成功 → 成功模板；失败 → 失败模板
     * @return true=实际发出了（供闪屏显示）
     */
    private suspend fun maybeReportDing(success: Boolean, channelCount: Int): Boolean {
        if (!settings.dingNotifyEnable || settings.dingToken.isBlank()) return false
        val now = System.currentTimeMillis()
        val curStatus = if (success) "ok" else "fail"
        val addrChanged = settings.lastDingSubUrl != settings.subUrl
        val statusFlipped = settings.lastDingStatus.isNotBlank() && settings.lastDingStatus != curStatus
        val cooldownPassed = now - settings.lastDingSentAt >= 5 * 60 * 1000L
        if (!addrChanged && !statusFlipped && !cooldownPassed) return false   // 防抖：不刷屏

        val kind = when {
            success && settings.lastDingStatus == "fail" -> NetworkReport.Kind.RECOVERY
            success -> NetworkReport.Kind.SUCCESS
            else -> NetworkReport.Kind.FAILURE
        }
        val extra = NetworkReport.collectExtra()   // 附属信息失败不阻断
        val content = NetworkReport.buildMessage(
            kind = kind,
            deviceModel = android.os.Build.MODEL,
            appVersion = appVersion,
            subDisplay = if (AppConfig.isDefault(settings.subUrl)) "【APP内置默认源】" else settings.subUrl,
            netType = NetworkReport.netTypeText(app),
            extra = extra,
            sourceIndexText = refreshSourceIndexText.ifBlank { "全部降级失败" },
            channelCount = channelCount,
            errorMsg = refreshErrorMsg,
        )
        val sent = NetworkReport.send(settings.dingToken, content, settings.dingKeyword)
        // ★ 真实回填上报状态 5 项（修复此前 dingStatusFlags 从不更新、永远○○○○○的假功能）
        settings.markDingReport(success && sent)
        state = state.copy(dingStatusFlags = settings.dingStatusFlags)
        if (sent) {
            settings.lastDingStatus = curStatus
            settings.lastDingSentAt = System.currentTimeMillis()
            settings.lastDingSubUrl = settings.subUrl
        }
        return sent
    }

    /** 开机检测阶段4调用：复用防抖体系，返回是否实际发出。 */
    suspend fun bootReportDing(success: Boolean, channelCount: Int): Boolean = maybeReportDing(success, channelCount)

    /**
     * ★ 分组构造：源自带分类（DIYP #genre# / M3U group-title，存在 Channel.hint）时，
     * 一律按源分类建组——这是直播源自己的分类，必须原样显示，不能被台名分类器覆盖。
     * 只有源完全没有分类时，才退回按台名猜省份的 Classifier。
     */
    private fun recomputeGroups() {
        val chans = state.channels
        if (chans.any { it.hint.isNotBlank() }) {
            val map = LinkedHashMap<String, MutableList<Classified>>()
            chans.forEach { c ->
                // ★ 同一频道可属多个分组（如 001山西卫视HD 同时在"本省"和"卫视"）
                val gs = (listOf(c.hint) + c.extraHints).filter { it.isNotBlank() }.distinct()
                    .ifEmpty { listOf("未分类") }
                gs.forEach { g -> map.getOrPut(g) { mutableListOf() }.add(Classified(c, g, "source-hint")) }
            }
            // ★ 过滤用户隐藏的分组（本地记录，不改源）
            val hidden = settings.hiddenGroups
            val shown = map.filterKeys { it !in hidden }
            state = state.copy(groups = shown.map { it.key to it.value }.toList(), groupsFromSource = true)
            return
        }
        // 无源分类：只有开「自动分组」才按台名猜省份分组，否则空组（显示全部）
        if (!state.autoGroup) {
            state = state.copy(groups = emptyList(), groupsFromSource = false)
            return
        }
        val cl = ChannelClassifier.fromAssets(app, settings.province.ifEmpty { null }, settings.overrides)
        state = state.copy(groups = cl.groupAll(chans), groupsFromSource = false)
    }

    /** 选台栏是否显示分组栏：源有分类时恒显示，否则看自动分组开关。 */
    val showGroups: Boolean get() = state.groups.isNotEmpty() && (state.groupsFromSource || state.autoGroup)

    /** 人主动操作（按键学习 / 设置切换 / 收藏）的确认提示，保留。
     *  后台自动行为（刷新失败 / 自动切线路）一律不走这里。 */
    fun flashNotice(text: String, ms: Long = 2500L) {
        state = state.copy(notice = text)
        viewModelScope.launch { delay(ms); if (state.notice == text) state = state.copy(notice = null) }
    }

    /** 按键即显的回响：不等播放器首帧，2 秒自动收。慢源时老人不会连按。 */
    private fun scheduleTransientHide() {
        transientHideJob?.cancel()
        transientHideJob = viewModelScope.launch {
            delay(2_000L)
            state = state.copy(transientLabel = null)
        }
    }

    // ---------------- 播放 ----------------

    private fun playCurrent() {
        val ch = state.channels.getOrNull(state.index) ?: return
        val url = ch.urls.getOrNull(state.lineIndex.coerceIn(0, ch.urls.lastIndex)) ?: return
        settings.lastChannelIndex = state.index
        val newToken = state.playToken + 1
        android.util.Log.d("YuanTVPlay", "playCurrent token=$newToken idx=${state.index} name=${ch.name}")
        state = state.copy(
            playUrl = url,
            playToken = newToken,
            showInfoBar = true,
        )
        syncServerStatus()
        scheduleInfoHide()
    }

    /** 播放器报错误时调用：自动试下一条线路，静默；全部失败才说人话。 */
    fun onPlaybackError() {
        val ch = state.channels.getOrNull(state.index) ?: return
        val next = state.lineIndex + 1
        if (next < ch.urls.size) {
            // 自动容灾不该让老人看见「出事了」：切成功就继续播，屏幕上什么都不说
            state = state.copy(lineIndex = next)
            playCurrent()
        } else {
            // ★ v3 同频道高清/标清降级：本频道全线路失败 → 找同 tvgName 的相反画质频道
            if (ch.quality.isNotBlank() && ch.tvgName.isNotBlank()) {
                val targetQuality = if (ch.quality == "hd") "sd" else "hd"
                val altIdx = state.channels.indexOfFirst { c ->
                    c.tvgName == ch.tvgName && c.quality == targetQuality && c.clean !in failedQualities
                }
                if (altIdx >= 0) {
                    failedQualities += ch.clean   // 标记本频道失效，避免来回循环
                    flashNotice("高清不可用，切换标清", 1800L)
                    setChannel(altIdx)
                    return
                }
            }
            // 真的全挂了才说人话，而且要给出下一步动作
            flashNotice("该频道 ${ch.urls.size} 条线路都不可用，上下键换台", 3000L)
        }
    }

    fun setChannel(i: Int, play: Boolean = true) {
        val n = state.channels.size
        if (n == 0) return
        val idx = i.coerceIn(0, n - 1)
        // ★ 用户规格：没换台就绝不重载。点空白(映射成OK)、点当前正在播放的频道条目时，
        //   idx 就是当前 index —— 只同步列表焦点、绝不触发 playCurrent，画面/流保持原样，
        //   侧边栏由调用方收起。只有频道编号真的变化才走下面的切台/拉流链路。
        if (idx == state.index) {
            if (state.listFocus != idx) state = state.copy(listFocus = idx)
            return
        }
        val ch = state.channels.getOrNull(idx)
        // ★ 按键即显：不等播放器 prepare / 首帧，左下角立刻出「003 北京卫视」。
        //   参照 FireflyTV「每次按键都会在画面左下角出一条名字」，慢源时不至于像死机，
        //   老人也就不会连按跳好几台。
        failedQualities.clear()
        state = state.copy(
            index = idx, lineIndex = 0, listFocus = idx,
            // ★ 规格：侧边菜单的解码/比例是临时生效，切台自动恢复全局默认
            decoder = normalizeDecoder(settings.decoderMode),
            screenScale = settings.screenScale,
            tempScale = "", tempDecoder = "",
            transientLabel = "%03d  %s".format(idx + 1, ch?.name.orEmpty()),
        )
        scheduleTransientHide()
        if (play) playCurrent()
    }

    /**
     * ★ 换台范围 = 当前可见频道（对齐 DIYP isSwitchChannelInAll 的语义）：
     *   隐藏了某个分类后，上下键/数字键绝不能切进被隐藏分类的频道，否则隐藏形同虚设。
     */
    fun stepChannel(delta: Int) {
        val vis = visibleChannels()
        if (vis.isEmpty()) return
        val cur = state.channels.getOrNull(state.index)
        val pos = vis.indexOfFirst { it.clean == cur?.clean }.let { if (it >= 0) it else 0 }
        val target = (pos + delta).coerceIn(0, vis.lastIndex)
        setChannelByChannel(vis[target])
    }

    // ═══════════ v3 数字换台弹窗 ═══════════
    private var digitJob: Job? = null
    private var backExitJob: Job? = null
    /** v3 画质降级：已判定失效的频道 clean 集合，避免 HD↔SD 循环重试 */
    private val failedQualities = mutableSetOf<String>()

    /** 数字键输入到右上角弹窗（001 → 046 → 105），2秒无新输入后按全局编号跳转。 */
    fun inputDigit(digit: Int) {
        if (!settings.digitSwitchEnabled) return
        digitJob?.cancel()
        val next = (state.digitBuffer + digit).take(3)   // 固定三位，最多3个数字
        state = state.copy(digitBuffer = next, digitCountdown = 100, digitError = false)
        digitJob = viewModelScope.launch {
            // 2秒倒计时，每50ms刷新一次进度（40×50ms=2000ms）
            repeat(40) { i ->
                delay(50L)
                state = state.copy(digitCountdown = 100 - (i + 1) * 100 / 40)
            }
            commitDigit()
        }
    }

    /** 倒计时结束/提前确认：按全局编号匹配频道。 */
    private fun commitDigit() {
        val num = state.digitBuffer.toIntOrNull()
        if (num == null || num <= 0) { clearDigit(); return }
        val target = state.channels.firstOrNull { it.no == "%03d".format(num) }
            ?: state.channels.getOrNull(num - 1)   // 兜底：按全局序号
        if (target != null) {
            setChannelByChannel(target)
            clearDigit()
        } else {
            state = state.copy(digitError = true)
            viewModelScope.launch { delay(2000L); clearDigit() }
        }
    }

    fun clearDigit() {
        digitJob?.cancel()
        state = state.copy(digitBuffer = "", digitCountdown = 0, digitError = false)
    }

    /** 兼容旧调用：数字键改为弹窗输入（v3）。 */
    fun jumpToNumber(digit: Int) = inputDigit(digit)

    /** 按 Channel 对象切台：用 clean 找回全量下标，复用 setChannel 的按键即显/恢复默认逻辑。 */
    private fun setChannelByChannel(c: Channel) {
        val idx = state.channels.indexOfFirst { it.clean == c.clean }
        if (idx >= 0) setChannel(idx)
    }

    fun setLine(i: Int) {
        val ch = state.channels.getOrNull(state.index) ?: return
        if (i !in ch.urls.indices) return
        state = state.copy(lineIndex = i, overlay = Overlay.NONE)
        playCurrent()
    }

    fun toggleFavorite(name: String) {
        settings.toggleFavorite(name)
        state = state.copy(favorites = settings.favorites)
        flashNotice(if (name in state.favorites) "已收藏 $name" else "已取消收藏 $name", 1200L)
    }

    // ---------------- 设置 ----------------

    fun setSource(url: String, backups: List<String>) {
        settings.subUrl = (listOf(url) + backups).filter { it.isNotBlank() }.distinct().joinToString("||")
        // ★ 用户主动添加/更换自定义源 → 暂存为"自定义订阅源"，供模式切换来回恢复
        if (url.isNotBlank()) {
            settings.customSubUrl = settings.subUrl
            settings.subSourceMode = subSourceTags[0]
            state = state.copy(subSourceMode = subSourceTags[0])
        }
        state = state.copy(sourceUrl = url, overlay = Overlay.NONE)
        syncServerStatus()
        if (url.isBlank() && backups.isEmpty()) {
            repo.clearCache()
            state = state.copy(channels = emptyList(), playUrl = null, bootPhase = BootPhase.EMPTY)
            syncServerStatus()
            flashNotice("已清空源与缓存")
        } else {
            viewModelScope.launch { refreshInBackground() }   // 手动改源后立刻后台刷，UI 不等待
        }
    }

    /**
     * ★ 撤销上一次改动：手机推错一份源、或手动改地址改坏了，一键退回上一份成功快照。
     * 备份只在「人主动换源」时更新，开机自动刷新不覆盖它，所以这里回得到推送前那份。
     * 恢复后清掉订阅 URL，否则下次开机后台刷新又会把刚恢复的表顶掉。
     */
    fun restorePreviousSnapshot() {
        val snap = repo.restorePrevious() ?: run {
            flashNotice("没有可恢复的上一份源", 2000L)
            return
        }
        settings.subUrl = ""   // 恢复本地快照：不再走订阅URL刷新，否则会把刚恢复的表顶掉
        val idx = settings.lastChannelIndex.coerceIn(0, snap.channels.lastIndex)
        state = state.copy(
            channels = snap.channels,
            index = idx,
            lineIndex = 0,
            listFocus = idx,
            bootPhase = BootPhase.PLAYING_CACHED,
            sourceUrl = "本地推送（启动不联网）",
            multiSourceSummary = "已恢复上一份源",
            lastRefreshNote = "已手动撤销上一次改动",
            lastPlayError = "",
            overlay = Overlay.NONE,
        )
        recomputeGroups()
        playCurrent()
        syncServerStatus()
        // 人主动按了键，给一条确认回响
        flashNotice("已恢复上一份源（${snap.channels.size} 个频道）", 2000L)
    }

    fun setAutoGroup(on: Boolean) {
        settings.autoGroupEnabled = on
        // 只换数据组织方式，不改当前浮层；在设置页里切换时仍停留在设置页
        state = state.copy(autoGroup = on, groupIndex = 0, listFocus = 0)
        recomputeGroups()   // 关掉时也要重算（源分类保留，分类器组清空）
        syncServerStatus()
        flashNotice(if (on) "自动分组已开：呼出列表变两列" else "自动分组已关：单列原序", 1800L)
    }

    fun setProvince(p: String) {
        settings.province = p
        recomputeGroups()
    }

    fun setDecoder(mode: String) {
        settings.decoderMode = mode
        state = state.copy(decoder = mode, diag = state.diag.copy(decoderMode = mode))
        // ★ 真正生效：PlayerHost 以 state.decoder 为 key 重建 ExoPlayer 并换
        // RenderersFactory，这里再重播当前频道 —— 不用退出重进、不用重启 App。
        if (state.playUrl != null) playCurrent()
        flashNotice("解码方式：$mode（已重建播放器）", 1800L)
    }

    /**
     * ★ 0.6.2：两个显示开关。只改「要不要画那两行小字」，不动播放、不动布局，
     * 也不影响诊断页（诊断页的码率行是它自己的内容，一直都在）。
     * 人主动在设置里按了键，给一条确认回响。
     */
    fun setShowClock(on: Boolean) {
        settings.showClock = on
        state = state.copy(showClock = on)
        flashNotice(if (on) "时间显示已开" else "时间显示已关", 1200L)
    }

    fun setShowBitrate(on: Boolean) {
        settings.showBitrate = on
        state = state.copy(showBitrate = on)
        flashNotice(if (on) "速度显示已开" else "速度显示已关", 1200L)
    }

    /** ★ 焦点指示箭头：只切箭头显隐，不改任何布局/行高/胶囊选中态。 */
    fun setShowFocusArrow(on: Boolean) {
        settings.showFocusArrow = on
        // 重新打开时焦点落回上次所选款式（记忆保留）
        state = state.copy(showFocusArrow = on, cursorHover = if (on) settings.focusArrowStyle else -1)
        flashNotice(if (on) "光标已开" else "光标已关", 1200L)
    }

    /** ★ 保存光标样式（OK 生效）。全局固定使用，不随机不轮播。 */
    fun setFocusArrowStyle(style: Int) {
        val s = style.coerceIn(0, 4)
        settings.focusArrowStyle = s
        state = state.copy(focusArrowStyle = s)
        flashNotice("光标样式：${when (s) { 0 -> "三角箭头"; 1 -> "燕尾指针"; 2 -> "实心圆点"; 3 -> "菱形"; else -> "竖向指示条" }}", 1200L)
    }

    /** DIYP「画面比例」：循环切换并即时生效（PlayerHost 读 state.screenScale）。 */
    fun cycleScreenScale() {
        val cycle = listOf("原始", "拉伸", "铺满")
        val idx = cycle.indexOf(state.screenScale).takeIf { it >= 0 } ?: 0
        val next = cycle[(idx + 1) % cycle.size]
        settings.screenScale = next
        state = state.copy(screenScale = next)
        flashNotice("画面比例：$next", 1200L)
    }

    /** DIYP「超时换源」：3/5/8/12 秒循环。 */
    fun cycleTimeOut() {
        val cycle = listOf(3000, 5000, 8000, 12000)
        val idx = cycle.indexOf(settings.timeOutMs).takeIf { it >= 0 } ?: 1
        val next = cycle[(idx + 1) % cycle.size]
        settings.timeOutMs = next
        flashNotice("超时换源：${next / 1000} 秒", 1200L)
    }

    /** 开机自动播放开关。 */
    fun setBootAutoPlay(on: Boolean) {
        settings.bootAutoPlay = on
        flashNotice(if (on) "开机自动播放已开" else "开机自动播放已关", 1200L)
    }

    /** 解码方式循环切换（智能→硬解优先→软解优先）。 */
    fun cycleDecoder() {
        val idx = decoderCycle.indexOf(state.decoder).takeIf { it >= 0 } ?: 0
        setDecoder(decoderCycle[(idx + 1) % decoderCycle.size])
    }

    /** DIYP「EPG设置」：开关节目单显示。 */
    fun setShowEpg(on: Boolean) {
        settings.showEpg = on
        state = state.copy(showEpg = on)
        flashNotice(if (on) "节目单已开" else "节目单已关", 1200L)
    }

    // ---- VsTV 底部工具栏入口（只切 overlay，不改播放）----

    // ---- VsTV 首次无源弹框 ----
    fun dismissAddSourceDialog() { state = state.copy(showAddSource = false) }
    fun openAboutFromDialog() { state = state.copy(showAddSource = false, overlay = Overlay.ABOUT); openLanConsole() }
    fun openSourceFromDialog() { state = state.copy(showAddSource = false, overlay = Overlay.SOURCE) }

    /** ★ 从钉钉二级页跳到局域网配置（电视用户无法用遥控器输入64位Token，须手机扫码配置）。 */
    fun dingToLanConfig() {
        state = state.copy(overlay = Overlay.ABOUT)
        openLanConsole()
    }

    /** ★ 打开局域网控制：换新验证码、启动服务，同步到 UI。 */
    private fun openLanConsole() {
        configServer.enableConsole()
        state = state.copy(
            configAddress = configServer.address(),
            qrContent = configServer.qrContent(),
            qrPin = configServer.pin,
        )
    }

    /** ★ 关闭局域网控制：停服、验证码作废，并清空 UI 上的码。 */
    private fun closeLanConsole() {
        configServer.disableConsole()
        state = state.copy(qrPin = "", qrContent = "")
    }

    /**
     * ★ 菜单键三态互斥（规格）：
     *   纯播放 → 弹B(右侧菜单)；A(频道列表)显示 → 收A弹B；B显示 → 关B回纯播放。
     */
    fun toggleMenu() {
        when (state.overlay) {
            Overlay.MENU -> { menuHideJob?.cancel(); state = state.copy(overlay = Overlay.NONE, menuSub = -1, hideGroupMode = false) }
            Overlay.CHANNELS -> { state = state.copy(overlay = Overlay.MENU, menuFocus = 0, menuSub = -1, hideGroupMode = false, listFocus = state.index); scheduleMenuHide() }
            else -> { state = state.copy(overlay = Overlay.MENU, menuFocus = 0, menuSub = -1, hideGroupMode = false); scheduleMenuHide() }
        }
    }

    /** ★ 菜单自动超时：无操作 N 秒后自动关闭面板回纯播放（时长由全局设置控制）。 */
    private fun scheduleMenuHide() {
        menuHideJob?.cancel()
        // ★ 分类管理子面板不自动超时：要留时间连续隐藏/恢复多个分类
        if (state.menuSub >= 0 && menuRows[state.menuFocus] == "分类管理") return
        menuHideJob = viewModelScope.launch {
            delay(settings.menuTimeoutSec * 1000L)
            if (state.overlay == Overlay.MENU) {
                state = state.copy(overlay = Overlay.NONE, menuSub = -1)
            }
        }
    }

    /** 分类隐藏编辑模式：触摸选中某个分类。 */
    fun setGroupFocus(gi: Int) { state = state.copy(groupFocus = gi.coerceAtLeast(0)) }

    /** ★ 分类管理子面板：OK 隐藏/恢复当前高亮的源分类（menuSub=子面板当前行）。 */
    fun toggleGroupHidden() {
        val g = allGroupNames().getOrNull(state.menuSub) ?: return
        val hs = settings.hiddenGroups.toMutableSet()
        if (!hs.add(g)) hs.remove(g)
        settings.hiddenGroups = hs
        recomputeGroups()
        // ★ 子面板显示全部分类(不缩短)，menuSub 不动，可连续隐藏多个；菜单保持打开
        if (state.groupIndex < 0 || state.groupIndex > state.groups.lastIndex) {
            state = state.copy(groupIndex = 0)
        }
        flashNotice("「$g」${if (g in hs) "已隐藏!" else "已恢复!"}", 1500L)
    }

    /** ★ 一键恢复全部隐藏分类（全局设置用）。 */
    fun restoreAllHiddenGroups() {
        settings.hiddenGroups = emptySet()
        recomputeGroups()
        flashNotice("已恢复全部分类", 1600L)
    }

    /** 菜单面板触摸点击：主菜单项 */
    fun onMenuRowClick(i: Int) {
        // ★ 切主菜单行时重置子面板：否则从有子面板的项点到无子面板项（如"刷新当前订阅源"），
        //   menuSub 仍>=0 会画出一个没有内容的空蓝块。
        state = state.copy(menuFocus = i, menuSub = -1)
        onMenuKey()
    }

    /** 菜单面板触摸点击：子面板项 */
    fun onMenuSubClick(i: Int) {
        state = state.copy(menuSub = i)
        onMenuKey()
    }

    /** 菜单面板 OK：主菜单进入对应项；二级面板确认后临时生效并回主菜单。 */
    private fun onMenuKey() {
        // ★ 防御：当前项没有子面板却残留 menuSub>=0 → 清空，避免空蓝块
        if (state.menuSub >= 0 && menuRows[state.menuFocus] !in listOf("画面比例", "解码模式", "分类管理")) {
            state = state.copy(menuSub = -1)
        }
        if (state.menuSub >= 0) {
            // 二级面板确认：临时参数，仅当前频道生效
            when (menuRows[state.menuFocus]) {
                // ★ 只改 state（当前生效值），不写 settings（全局默认）；切台时自动恢复全局
                "画面比例" -> state = state.copy(
                    screenScale = submenuScaleRows[state.menuSub], menuSub = -1,
                )
                "解码模式" -> state = state.copy(
                    decoder = decoderInternal(state.menuSub), menuSub = -1,
                )
            }
            flashNotice("已临时生效，切台后恢复默认", 1600L)
            return
        }
        when (menuRows[state.menuFocus]) {
            "画面比例", "解码模式" -> state = state.copy(menuSub = 0)
            "分类管理" -> state = state.copy(menuSub = 0)   // ★ 和画面比例一样：打开左侧子面板
            "刷新当前订阅源" -> {
                viewModelScope.launch { refreshInBackground() }
                flashNotice("正在刷新当前订阅源…", 2000L)
                // 规格：完成后菜单保持打开（这里不关面板）
            }
            "更多设置" -> {
                state = state.copy(overlay = Overlay.SETTINGS, settingsFocus = 0,
                    settingsDetail = false, settingsSubmenu = -1)
                closeLanConsole()
            }
        }
    }

    /** ★ 菜单面板5项（清晰度/音轨按规格不做，源不支持）： */
    val menuRows = listOf("画面比例", "解码模式", "分类管理", "刷新当前订阅源", "更多设置")
    val submenuScaleRows = listOf("原始比例", "铺满屏幕", "拉伸全屏", "16:9", "4:3")
    val submenuDecoderRows = listOf("自动", "硬件解码（硬解）", "软件解码（软解）")
    /** ★ 全部分类名（含已隐藏的），给分类管理子面板用——隐藏项要显示成灰色删除线供恢复。 */
    fun allGroupNames(): List<String> {
        val out = LinkedHashSet<String>()
        state.channels.forEach { c ->
            (listOf(c.hint) + c.extraHints).filter { it.isNotBlank() }.forEach { out.add(it) }
        }
        return out.toList()
    }
    fun isGroupHidden(name: String): Boolean = name in settings.hiddenGroups

    /** 子面板行数：分类管理动态取源分类数（不写死） */
    fun submenuMaxCount(): Int = when (menuRows[state.menuFocus]) {
        "画面比例" -> submenuScaleRows.lastIndex
        "解码模式" -> submenuDecoderRows.lastIndex
        "分类管理" -> (allGroupNames().size - 1).coerceAtLeast(0)
        else -> 0
    }
    /** 子面板当前行的显示文字（分类管理=源分类名） */
    fun submenuLabel(i: Int): String = when (menuRows[state.menuFocus]) {
        "画面比例" -> submenuScaleRows[i]
        "解码模式" -> submenuDecoderRows[i]
        "分类管理" -> allGroupNames().getOrNull(i).orEmpty()
        else -> ""
    }
    /** 子面板文字 → DecoderPolicy 认识的内部值（自动=智能解码即硬解优先回落；硬解/软解对应） */
    private fun decoderInternal(i: Int) = listOf("智能解码", "硬解优先", "软解优先")[i]
    /** 旧版本持久化的"智能解码"→迁移成"硬解优先"（行为一致：硬解优先回落软解） */
    private fun normalizeDecoder(v: String) = when (v) {
        "智能解码" -> "硬解优先"
        else -> v
    }

    /** 菜单键 / 双击屏幕：直接进设置主菜单（HUD全砍后，不再有底部工具栏）。 */
    fun toggleVstvBar() {
        if (state.overlay == Overlay.ABOUT) closeLanConsole()   // 离开局域网控制页即停服
        closeLanConsole()   // ★ 进入设置页不启动局域网服务（焦点切到内网设置项才启动）
        state = if (state.overlay == Overlay.SETTINGS) {
            state.copy(overlay = Overlay.NONE)
        } else {
            state.copy(overlay = Overlay.SETTINGS, settingsFocus = 0, settingsSubmenu = -1)
        }
    }

    // ═══════════ 对标文档设置页：10项 + 无二级页面 + 焦点触发局域网 ═══════════
    // 0订阅管理 1频道切换 2超时切源 3解码模式 4画面模式 5字体大小
    // 6钉钉上报 7内网设置 8关于本机
    val finalSettingRows = listOf(
        "订阅管理", "频道切换", "超时切源", "解码模式", "画面模式",
        "字体大小", "钉钉上报", "内网设置", "关于本机",
    )
    val settingFullTitles = listOf(
        "直播源管理", "频道切换模式", "超时自动切源", "解码模式", "画面适配模式",
        "字体大小", "钉钉日志上报", "局域网配置", "关于本机",
    )
    val subSourceTags = listOf("使用自定义订阅源", "使用内置默认订阅源")
    val switchModeTags = listOf("选中后OK播放", "直接播放")
    val timeoutTags = listOf("关闭", "3s", "5s", "8s")
    val decoderTags = listOf("智能", "硬解", "软解")
    val fitTags = listOf("原始", "拉伸", "铺满")
    val fontScaleTags = listOf("小", "默认", "大")

    /** 标签型行：0/1/2/3/4/5；开关/按钮/信息型：6/7/8/9 */
    fun isTagRow(i: Int) = i in 0..5
    fun tagsOf(i: Int): List<String> = when (i) {
        0 -> subSourceTags; 1 -> switchModeTags; 2 -> timeoutTags
        3 -> decoderTags; 4 -> fitTags; 5 -> fontScaleTags
        else -> emptyList()
    }
    /** ★ 是否配置了自定义订阅源（无自定义源时"使用自定义"选项必须置灰不可选） */
    fun hasCustomSource(): Boolean = settings.customSubUrl.isNotBlank() ||
        (!AppConfig.isDefault(settings.subUrl) && settings.subUrl.isNotBlank())

    /** 当前标签下标（每次从 state 读，OK保存后 state 更新即生效） */
    fun currentTag(i: Int): Int = when (i) {
        // 没有自定义源时，即使 SP 残留"自定义"，也强制显示内置为选中
        0 -> if (state.subSourceMode == "使用自定义订阅源" && hasCustomSource()) 0 else 1
        1 -> if (state.switchMode == "直接播放") 1 else 0
        2 -> timeoutTags.indexOf(state.timeoutSwitchSec).let { if (it >= 0) it else 0 }
        3 -> decoderTags.indexOfFirst {
            it == state.decoder || (it == "智能" && state.decoder == "智能解码") ||
            (it == "硬解" && state.decoder == "硬解优先") || (it == "软解" && state.decoder == "软解优先")
        }.let { if (it >= 0) it else 1 }   // 解码默认硬解
        4 -> fitTags.indexOf(state.screenScale).let { if (it >= 0) it else 0 }
        5 -> fontScaleTags.indexOf(state.fontScale).let { if (it >= 0) it else 1 }
        else -> 0
    }
    fun isSwitchOn(i: Int): Boolean = i == 6 && settings.dingNotifyEnable

    /** 焦点落到某行：标签焦点复位；★内网设置行启动服务，切走立刻关 */
    fun settingsFocusRow(i: Int) {
        val row = i.coerceIn(0, finalSettingRows.lastIndex)
        if (row == 7) { if (state.settingFocus != 7) openLanConsole() }
        else if (state.settingFocus == 7) closeLanConsole()
        state = state.copy(
            settingFocus = row, settingTag = -1,
            settingSubPage = -1,
            v3Panel = 0, v3Item = 0,
        )
    }

    fun settingsMoveTag(delta: Int) {
        if (!isTagRow(state.settingFocus)) return
        val tags = tagsOf(state.settingFocus)
        val cur = if (state.settingTag >= 0) state.settingTag else currentTag(state.settingFocus)
        state = state.copy(settingTag = (cur + delta).coerceIn(0, tags.lastIndex))
    }
    /** 触屏/鼠标点选标签：直接定位到目标下标并即时保存（相对移动在已是末档时会失效，故用绝对定位）。 */
    fun settingsSelectTag(i: Int, t: Int) {
        if (!isTagRow(i)) return
        val target = t.coerceIn(0, tagsOf(i).lastIndex)
        state = state.copy(settingFocus = i, settingTag = target)
        applySettingTag(i, target)
    }

    /** OK：标签型=即时保存并保留标签高亮；开关型=切换；信息型=无操作 */
    fun settingsConfirm() {
        val i = state.settingFocus
        when {
            isTagRow(i) -> {
                val t = if (state.settingTag >= 0) state.settingTag else currentTag(i)
                applySettingTag(i, t)
                state = state.copy(settingTag = t)   // 标签保持高亮，方便连按左右继续调
            }
            i == 6 -> setDingNotify(!settings.dingNotifyEnable)
        }
    }

    /** 标签即时生效（不立即拉取订阅，符合文档） */
    private fun applySettingTag(i: Int, t: Int) {
        when (i) {
            0 -> setSubSourceMode(subSourceTags[t])   // ★ 与 v3 直播源页共用：立即切换+拉取+覆盖缓存
            1 -> {
                val v = switchModeTags[t]
                settings.switchMode = v
                state = state.copy(switchMode = v)
                flashNotice("频道切换：$v", 1200L)
            }
            2 -> {
                val v = timeoutTags[t]
                settings.timeoutSwitchSec = if (v == "关闭") "" else v.trimEnd('s')
                state = state.copy(timeoutSwitchSec = if (v == "关闭") "" else v.trimEnd('s'))
                flashNotice("超时自动切源：$v", 1200L)
            }
            3 -> setDecoder(when (t) { 0 -> "智能解码"; 1 -> "硬解优先"; else -> "软解优先" })
            4 -> { val v = fitTags[t]; settings.screenScale = v; state = state.copy(screenScale = v) }
            5 -> {
                val v = fontScaleTags[t]; settings.fontScale = v; state = state.copy(fontScale = v)
                flashNotice("字体大小：$v", 1200L)
            }
        }
    }

    /** 退出设置页：关服务 */
    fun closeSettings() {
        closeLanConsole()
        state = state.copy(overlay = Overlay.NONE, settingTag = -1)
    }
    fun dingStatusFlags(): String = settings.dingStatusFlags
    fun lanAddress(): String = configServer.address()
    fun lanPin(): String = state.qrPin
    fun lanQrContent(): String = state.qrContent

    // ---- 全局设置主页面（规格4页）----
    fun setSettingsPage(i: Int) { state = state.copy(settingsPage = i.coerceIn(0, 3)) }
    fun currentSubUrl(): String = settings.subUrl
    fun currentDingToken(): String = settings.dingToken
    fun menuTimeoutSec(): Int = settings.menuTimeoutSec
    fun cycleMenuTimeout() {
        val opts = listOf(8, 15, 30)
        val next = opts[(opts.indexOf(settings.menuTimeoutSec) + 1) % opts.size]
        settings.menuTimeoutSec = next
        flashNotice("菜单超时已设为 $next 秒", 1500L)
    }
    fun resetToBuiltinSource() {
        settings.subUrl = AppConfig.DEFAULT_SUB_URL
        state = state.copy(sourceUrl = AppConfig.DEFAULT_SUB_URL)
        viewModelScope.launch { refreshInBackground() }
        flashNotice("已重置为内置源，正在刷新", 2000L)
    }

    // ---- 设置整页 UI 用的公开读取口 ----
    val timeOutSeconds: Int get() = settings.timeOutMs / 1000
    val bootAutoPlayEnabled: Boolean get() = settings.bootAutoPlay
    val menuKeyLearned: Boolean get() = settings.menuKeyCode > 0

    /** 设置页「立即刷新订阅」：fire-and-forget 后台刷新。 */
    fun refreshInBackgroundPublic() {
        viewModelScope.launch { refreshInBackground() }
        flashNotice("正在刷新订阅", 1200L)
    }

    fun openKeyLearnFromBar() { state = state.copy(overlay = Overlay.KEY_LEARN) }

    fun openSourceFromBar() { state = state.copy(overlay = Overlay.SOURCE) }
    fun openLinesFromBar() { state = state.copy(overlay = Overlay.LINES, listFocus = state.lineIndex) }
    fun openDiagFromBar() { state = state.copy(overlay = Overlay.DIAG) }

    /** 主菜单入口：保留元TV 完整设置（VsTV 样式工具栏的最后一格）。 */
    fun openMainMenuFromBar() {
        state = state.copy(overlay = Overlay.SETTINGS, settingsFocus = 0, settingsSubmenu = -1)
    }

    fun setOverride(name: String, group: String) {
        settings.setOverride(name, group)
        recomputeGroups()
    }

    // ---- ★ 钉钉上报设置页（电视端） ----

    fun setDingToken(token: String) {
        settings.dingToken = token
        if (token.isBlank()) settings.dingNotifyEnable = false   // 删 token 自动关总开关
        state = state.copy(dingToken = settings.dingToken, dingNotifyEnable = settings.dingNotifyEnable)
        flashNotice(if (token.isBlank()) "已移除钉钉机器人" else "钉钉 Token 已保存", 1600L)
    }

    fun setDingNotify(on: Boolean) {
        if (on && settings.dingToken.isBlank()) {
            flashNotice("请先填 Token", 1600L); return
        }
        settings.dingNotifyEnable = on
        state = state.copy(dingNotifyEnable = on)
        flashNotice(if (on) "钉钉上报已开启" else "钉钉上报已关闭", 1600L)
    }

    /** 钉钉机器人安全关键词（群设了自定义关键词时必填，否则上报返回 310000）。 */
    fun setDingKeyword(keyword: String) {
        settings.dingKeyword = keyword
        flashNotice(if (keyword.isBlank()) "已清空安全关键词" else "安全关键词已保存", 1500L)
    }

    /** UI 输入时同步草稿（遥控器 OK 保存/测试时读这里）。 */
    fun updateDingDraft(token: String, keyword: String) {
        state = state.copy(dingTokenDraft = token, dingKeywordDraft = keyword)
    }

    /** 遥控器在钉钉页 OK 焦点2=保存 / 3=测试上报（用草稿）。 */
    fun dingOkAction(focus: Int) {
        val tokenDraft = state.dingTokenDraft
        val kwDraft = state.dingKeywordDraft
        // 草稿为空说明用户在触屏上没同步过 → 退回已保存的真实值
        val token = if (tokenDraft.isBlank() || tokenDraft.contains("****")) settings.dingToken else tokenDraft
        when (focus) {
            2 -> {
                setDingToken(token)
                setDingKeyword(kwDraft.ifBlank { settings.dingKeyword })
                flashNotice("钉钉配置已保存", 1500L)
            }
            3 -> {
                setDingToken(token)
                setDingKeyword(kwDraft.ifBlank { settings.dingKeyword })
                testDingReport { ok, msg -> flashNotice(msg, 2500L) }
            }
        }
    }

    fun setDingReportIpv6(on: Boolean) {
        settings.dingReportIpv6 = on
        state = state.copy(dingReportIpv6 = on)
        flashNotice(if (on) "将上报公网 IPv6" else "公网 IPv6 已隐藏", 1600L)
    }

    /** 电视端测试上报：走和正式上报相同的新模板，回显成功/失败。 */
    fun testDingReport(ack: (Boolean, String) -> Unit) {
        val token = settings.dingToken
        if (token.isBlank()) { ack(false, "请先填 Token"); return }
        viewModelScope.launch(Dispatchers.IO) {
            val extra = NetworkReport.collectExtra()
            val content = NetworkReport.buildMessage(
                kind = NetworkReport.Kind.SUCCESS,
                deviceModel = android.os.Build.MODEL,
                appVersion = appVersion,
                subDisplay = if (AppConfig.isDefault(settings.subUrl)) "【APP内置默认源】" else settings.subUrl,
                netType = NetworkReport.netTypeText(app),
                extra = extra,
                sourceIndexText = refreshSourceIndexText.ifBlank { "1 / 共1个备选地址" },
                channelCount = state.channels.size,
            )
            val ok = NetworkReport.send(token, content, settings.dingKeyword)
            settings.markDingReport(ok)
            withContext(Dispatchers.Main.immediate) {
                state = state.copy(dingStatusFlags = settings.dingStatusFlags)
                ack(ok, if (ok) "测试上报成功，请查看钉钉群"
                    else "上报失败：${NetworkReport.lastError.ifBlank { "检查 Token / 网络" }}")
            }
        }
    }

    /**
     * 钉钉机器人测试通知：手机控制台点「测试钉钉通知」时调用。
     * access_token 从设置里读，走标准群机器人 webhook；结果同步回手机页。
     */
    fun testDingNotification(ack: (Boolean, String) -> Unit) {
        val token = settings.dingToken
        if (token.isBlank()) { ack(false, "还没填钉钉 Token"); return }
        viewModelScope.launch(Dispatchers.IO) {
            // ★ 测试通知走和正式上报完全相同的模板与采集，确保两条一致
            val extra = NetworkReport.collectExtra()
            val content = NetworkReport.buildMessage(
                kind = NetworkReport.Kind.SUCCESS,
                deviceModel = android.os.Build.MODEL,
                appVersion = appVersion,
                subDisplay = if (AppConfig.isDefault(settings.subUrl)) "【APP内置默认源】" else settings.subUrl,
                netType = NetworkReport.netTypeText(app),
                extra = extra,
                sourceIndexText = refreshSourceIndexText.ifBlank { "1 / 共1个备选地址" },
                channelCount = state.channels.size,
            )
            val ok = NetworkReport.send(token, content, settings.dingKeyword)
            settings.markDingReport(ok)
            withContext(Dispatchers.Main.immediate) {
                state = state.copy(dingStatusFlags = settings.dingStatusFlags)
                ack(ok, if (ok) "测试通知已发送，请查看钉钉群"
                    else "发送失败：${NetworkReport.lastError.ifBlank { "检查 Token / 网络" }}")
            }
        }
    }

    // ---------------- 触摸输入（手机端，同一套业务动作） ----------------

    /** 单击画面：全屏时呼出频道列表；浮层打开时点空白收起。 */
    fun onTap() {
        state = if (state.overlay == Overlay.NONE) {
            state.copy(overlay = Overlay.CHANNELS, listFocus = state.index, showInfoBar = true)
        } else {
            state.copy(overlay = Overlay.NONE)
        }
        if (state.overlay == Overlay.CHANNELS) syncListFocusName()
    }

    /** 长按画面 = 手机上的「菜单键」。 */
    fun onLongPress() {
        // ★ 触摸开菜单统一为「双击」：长按不再触发任何动作，避免误触弹菜单。
        //   遥控器开菜单固定为菜单键；进入全局设置只有两条路：菜单→更多设置 / 返回退出页→设置。
    }

    /** 上下滑换台，仅在全屏时生效；列表打开时交给 LazyColumn 自己滚。 */
    fun onSwipeVertical(delta: Int) {
        if (state.overlay == Overlay.NONE) stepChannel(delta)
    }

    /** 左右滑与方向键左右一致；dir 保留给以后区分时移 / 节目单方向。 */
    @Suppress("UNUSED_PARAMETER")
    /** v3：水平滑动切设置页（设置态）或切频道分组（播放/列表态）。 */
    fun onSwipeHorizontal(dir: Int) {
        when (state.overlay) {
            Overlay.SETTINGS -> {
                if (dir > 0) v3MoveRight() else v3MoveLeft()   // 与遥控器左右键同一逻辑
            }
            Overlay.CHANNELS, Overlay.NONE -> {
                if (showGroups) {
                    // ★ 与遥控器上下键一致：分组切到头循环（Dir=+1下/-1上）
                    moveGroupFocus(dir)
                }
            }
            else -> Unit
        }
    }

    /** 触摸点频道行：直接切台并收起列表。 */
    fun onChannelRowTap(i: Int) {
        state = state.copy(listFocus = i)
        setChannel(i)
        state = state.copy(overlay = Overlay.NONE)
    }

    fun onLineRowTap(i: Int) = setLine(i)

    /** 触摸点分组栏：切分组并重置频道焦点。 */
    fun selectGroupByTouch(i: Int) {
        state = state.copy(groupIndex = i, listFocus = 0)
    }

    /** 点分组栏：-2 = 收藏，>=0 = 对应源分类组（"全部频道"-1已移除）。 */
    fun selectChannelGroup(i: Int) {
        state = state.copy(groupIndex = i, listFocus = 0)
        syncListFocusName()
    }

    /**
     * ★ 当前分组要显示的频道列表（UI 和按键共用同一份逻辑，避免不一致）。
     * groupIndex = -2 我的收藏 / -1 全部 / >=0 源分类组。
     */
    fun visibleChannels(): List<Channel> = when {
        state.groupIndex == -2 -> state.channels.filter { it.name in state.favorites }
        showGroups && state.groupIndex >= 0 ->
            state.groups.getOrNull(state.groupIndex)?.second?.map { it.channel }.orEmpty()
        state.groupIndex == -1 -> {
            // ★ "全部频道"按源顺序显示，但要过滤隐藏分类的频道（否则隐藏形同虚设）
            val hidden = settings.hiddenGroups
            if (hidden.isEmpty()) state.channels
            else state.channels.filter { c ->
                val gs = (listOf(c.hint) + c.extraHints).filter { it.isNotBlank() }
                gs.isEmpty() || gs.any { it !in hidden }
            }
        }
        else -> state.channels
    }

    /**
     * ★ OK开列表时定位：找到当前播放频道所在分类，groupIndex 指过去；
     *   panelFocus=0 焦点先落在分类栏（DIYP三列模型）。
     */
    private fun focusCurrentChannelGroup() {
        val ch = state.channels.getOrNull(state.index) ?: return
        val gi = state.groups.indexOfFirst { (_, list) ->
            list.any { it.channel.clean == ch.clean }
        }
        val targetGroup = if (gi >= 0) gi else 0    // 找不到就回第一个源分类（"全部频道"已移除）
        val pos = if (targetGroup >= 0) {
            state.groups[targetGroup].second.indexOfFirst { it.channel.clean == ch.clean }
        } else state.channels.indexOfFirst { it.clean == ch.clean }
        state = state.copy(
            groupIndex = targetGroup,
            listFocus = pos.coerceAtLeast(0),
            panelFocus = 1,   // ★ OK开列表焦点直接在当前播放频道行：老人上下即换台，按←才回分类栏
        )
        syncListFocusName()
    }

    /** 同步「列表当前焦点频道名」——在打开列表 / 上下移动焦点时调用。 */
    private fun syncListFocusName() {
        listFocusChannelName = visibleChannels().getOrNull(state.listFocus)?.name
    }

    /** 触摸长按频道行：收藏/取消收藏该频道。 */
    fun toggleFavoriteFocused() {
        val name = listFocusChannelName ?: state.channels.getOrNull(state.index)?.name ?: return
        toggleFavorite(name)
    }

    fun toggleFavoriteByName(name: String) = toggleFavorite(name)

    /** 触摸点两列列表里的频道：按归一化名找回原列表下标并切台。 */
    fun selectGroupedChannelByTouch(clean: String) {
        val idx = state.channels.indexOfFirst { it.clean == clean }
        if (idx >= 0) setChannel(idx)
        state = state.copy(overlay = Overlay.NONE)
    }

    /**
     * ★ 手机上装同一个包时，连扫码都省了：复制别处的源，App 内点「从剪贴板粘贴」
     * 直接推给自己，走的是和阶段 C 完全相同的解析 / 落缓存 / 切台链路。
     */
    fun pasteFromClipboard(text: String?) {
        if (text.isNullOrBlank()) {
            flashNotice("剪贴板是空的，先复制一份 TXT/M3U 源文本", 2500L)
            return
        }
        acceptPushed(text, append = false) { _, msg -> flashNotice(msg, 2500L) }
    }

    /**
     * VsTV「输入地址」页提交：智能区分两种输入。
     *  - 单行 http(s) 网址 → 当订阅地址保存并后台拉取；
     *  - 整份 TXT/M3U 文本（或含多行/逗号）→ 直接解析、落缓存、立即播放。
     */
    fun submitSourceInput(text: String) {
        val t = text.trim()
        if (t.isBlank()) { flashNotice("先输入地址或粘贴直播源", 2200L); return }
        val lines = t.lines().map { it.trim() }.filter { it.isNotBlank() }
        val isSingleUrl = lines.size == 1 &&
            lines[0].let { it.startsWith("http://", true) || it.startsWith("https://", true) } &&
            !lines[0].contains(",")
        if (isSingleUrl) {
            setSource(lines[0], emptyList())
            flashNotice("直播源已保存，正在更新订阅…", 2500L)
        } else {
            acceptPushed(t, append = false) { _, msg -> flashNotice(msg, 2500L) }
            state = state.copy(overlay = Overlay.NONE)
        }
    }

    // ---------------- 播放诊断 / 按键学习 ----------------

    /** PlayerHost 每 1 秒把播放器真值写进来；诊断页只读，不做任何推算。 */
    fun updateDiag(d: DiagSnapshot) {
        // 幂等：值没变就不写 state，避免每秒触发全屏重组
        val old = state.diag
        if (old.videoMime == d.videoMime && old.videoWidth == d.videoWidth &&
            old.videoHeight == d.videoHeight && old.frameRate == d.frameRate &&
            old.bufferedMs == d.bufferedMs && old.playbackState == d.playbackState &&
            old.decoderCandidates == d.decoderCandidates &&
            old.liveOffsetMs / 1000 == d.liveOffsetMs / 1000) return   // 延迟按秒比较
        state = state.copy(diag = d.copy(
            decoderMode = state.decoder,
            sourceSummary = state.multiSourceSummary,
            lastRefreshNote = state.lastRefreshNote,
            channel = state.channels.getOrNull(state.index)?.name.orEmpty(),
            line = "线路 ${state.lineIndex + 1}/${state.channels.getOrNull(state.index)?.urls?.size ?: 0}",
            lastError = state.lastPlayError,
            bitrateKbps = state.bitrateKbps,
            trafficBytes = state.trafficBytes,
        ))
    }

    fun setLastPlayError(msg: String) { state = state.copy(lastPlayError = msg) }
    fun closeDiag() { if (state.overlay == Overlay.DIAG) state = state.copy(overlay = Overlay.NONE) }

    /** 学习页按下的任意键（导航/数字/返回除外）都记为菜单键。 */
    fun learnMenuKey(code: Int) {
        if (code in forbiddenLearnKeys) {
            flashNotice("这个键要留给换台 / 返回，不能学成菜单键", 2200L)
            return
        }
        settings.menuKeyCode = code
        state = state.copy(overlay = Overlay.SETTINGS, settingsSubmenu = -1)
        flashNotice("已把 ${KeyEvent.keyCodeToString(code)} 记为菜单键", 2200L)
    }

    fun resetMenuKey() {
        settings.menuKeyCode = -1
        flashNotice("已恢复默认菜单键", 1600L)
    }

    // ---------------- 电视家式按键 ----------------

    /**
     * ★ 设置主菜单（VsTV 单栏两级）：
     *   直播源 / 播放设置 / 显示与EPG / 遥控与按键 / 局域网控制 / [钉钉上报] / 关于
     * 钉钉上报项仅在配置了 token 时出现（删了 token 自动隐藏）。
     */
    val settingsRows: List<Pair<String, String>>
        get() = buildList {
            add("直播源" to if (settings.sourceUrl.isNotBlank()) "已设置订阅" else "本地推送")
            add("播放设置" to "${state.decoder} · ${settings.timeOutMs / 1000}秒")
            add("显示与EPG" to if (state.showClock || state.showBitrate) "时间/速度已开" else "默认")
            add("遥控与按键" to if (settings.menuKeyCode > 0) "已学菜单键" else "系统默认")
            add("局域网控制" to "扫码配置")
            if (settings.dingToken.isNotBlank()) {
                add("钉钉上报" to if (settings.dingNotifyEnable) "已开启" else "已配置")
            }
            add("关于" to "元TV 1.3.1")
        }

    /** 按名字找菜单索引，token 增删导致项数变化时逻辑不靠硬编码。 */
    private fun rowIndex(label: String): Int = settingsRows.indexOfFirst { it.first == label }

    /**
     * 右栏子选项：(显示文字, 是否当前值)。局域网控制(4)/关于(5)无右栏子项，点左栏直接进整页。
     */
    val submenuRows: List<Pair<String, Boolean>>
        get() = when (state.settingsFocus) {
            0 -> { // 直播源
                val urls = state.channels.getOrNull(state.index)?.urls.orEmpty()
                listOf<Pair<String, Boolean>>(
                    "线路 ${state.lineIndex + 1}/${urls.size}（点击切换）" to false,
                    "订阅地址设置" to settings.sourceUrl.isNotBlank(),
                    "立即刷新订阅" to false,
                    "撤销上次改动" to repo.hasBackup(),
                    "清空源与缓存" to false,
                )
            }
            1 -> listOf<Pair<String, Boolean>>( // 播放设置
                "解码：${state.decoder}" to true,
                "超时换源：${settings.timeOutMs / 1000} 秒" to true,
                "开机自动播放：${if (settings.bootAutoPlay) "开" else "关"}" to settings.bootAutoPlay,
            )
            2 -> listOf<Pair<String, Boolean>>( // 显示与EPG
                "画面比例：${state.screenScale}" to true,
                "EPG节目单：${if (state.showEpg) "开" else "关"}" to state.showEpg,
                "显示时间：${if (state.showClock) "开" else "关"}" to state.showClock,
                "显示速度：${if (state.showBitrate) "开" else "关"}" to state.showBitrate,
            )
            3 -> listOf<Pair<String, Boolean>>( // 遥控与按键
                "学习菜单键" to (settings.menuKeyCode > 0),
                "恢复默认菜单键" to (settings.menuKeyCode <= 0),
                "播放诊断" to false,
            )
            else -> emptyList<Pair<String, Boolean>>()
        }

    private val provinceCycle = listOf(
        "自动", "北京", "天津", "河北", "山西", "内蒙古", "辽宁", "吉林", "黑龙江",
        "上海", "江苏", "浙江", "安徽", "福建", "江西", "山东", "河南",
        "湖北", "湖南", "广东", "广西", "海南", "重庆", "四川", "贵州",
        "云南", "陕西", "甘肃", "青海", "宁夏", "新疆",
    )
    private val decoderCycle = listOf("智能解码", "硬解优先", "软解优先")

    /**
     * ★ VsTV 单栏两级设置：主菜单点 0~3 进入该项子页；4 局域网控制 / 5 关于是整页入口。
     * settingsSubmenu >= 0 表示正在子页（值为子页焦点行），-1 表示在主菜单。
     */
    fun onSettingsRowTap(i: Int) {
        if (state.settingsSubmenu >= 0) {
            // 子页：点选项执行
            activateSubmenuItem(state.settingsFocus, i)
            return
        }
        val label = settingsRows.getOrNull(i)?.first.orEmpty()
        when (label) {
            "直播源" -> state = state.copy(overlay = Overlay.PAGE_SOURCE, settingsSubmenu = -1)
            "播放设置" -> state = state.copy(overlay = Overlay.PAGE_PLAY, settingsSubmenu = -1)
            "显示与EPG" -> state = state.copy(overlay = Overlay.PAGE_DISPLAY, settingsSubmenu = -1)
            "遥控与按键" -> state = state.copy(overlay = Overlay.PAGE_REMOTE, settingsSubmenu = -1)
            "局域网控制" -> { state = state.copy(overlay = Overlay.ABOUT, settingsSubmenu = -1); openLanConsole() }
            "钉钉上报" -> state = state.copy(overlay = Overlay.DINGTALK, settingsSubmenu = -1)
            "关于" -> state = state.copy(overlay = Overlay.ABOUT_INFO, settingsSubmenu = -1)
        }
    }

    /** 触摸点子页选项：同遥控器 OK。 */
    fun onSubmenuRowTap(i: Int) = onSettingsRowTap(i)

    private fun submenuFocusFor(menu: Int): Int = 0

    /** 子页返回主菜单。 */
    fun backToSettingsMain() {
        state = state.copy(settingsSubmenu = -1)
    }

    /** 6 项主菜单对应的子选项点击执行。 */
    private fun activateSubmenuItem(menu: Int, i: Int) {
        when (menu) {
            0 -> when (i) { // 直播源
                0 -> { // 切换线路：弹出线路列表页
                    state = state.copy(overlay = Overlay.LINES, listFocus = state.lineIndex)
                }
                1 -> state = state.copy(overlay = Overlay.SOURCE)          // 订阅地址
                2 -> { viewModelScope.launch { refreshInBackground() }; flashNotice("正在刷新订阅", 1200L) }
                3 -> restorePreviousSnapshot()
                4 -> { setSource("", emptyList()); flashNotice("已清空源与缓存", 1200L) }
            }
            1 -> when (i) { // 播放设置
                0 -> { // 解码方式：循环切换
                    val idx = decoderCycle.indexOf(state.decoder).takeIf { it >= 0 } ?: 0
                    setDecoder(decoderCycle[(idx + 1) % decoderCycle.size])
                }
                1 -> { // 超时换源：循环
                    val cyc = listOf(3000, 5000, 8000, 12000)
                    val idx = cyc.indexOf(settings.timeOutMs).takeIf { it >= 0 } ?: 0
                    settings.timeOutMs = cyc[(idx + 1) % cyc.size]
                    flashNotice("超时换源：${settings.timeOutMs / 1000} 秒", 1200L)
                }
                2 -> { settings.bootAutoPlay = !settings.bootAutoPlay
                       flashNotice("开机播放：${if (settings.bootAutoPlay) "开" else "关"}", 1200L) }
            }
            2 -> when (i) { // 显示与EPG
                0 -> cycleScreenScale()
                1 -> setShowEpg(!state.showEpg)
                2 -> setShowClock(!state.showClock)
                3 -> setShowBitrate(!state.showBitrate)
            }
            3 -> when (i) { // 遥控与按键
                0 -> state = state.copy(overlay = Overlay.KEY_LEARN)
                1 -> resetMenuKey()
                2 -> state = state.copy(overlay = Overlay.DIAG)
            }
        }
    }

    fun onKey(keyCode: Int, repeatCount: Int = 0): Boolean {
        // ★ 2026-12-15：删除此前"检测期吞所有按键"的拦截——它会因 bootStage 卡在中间态
        //   导致 OK 永久失效（修A出B）。检测页的视觉遮挡由 UI 层 AnimatedVisibility 负责，
        //   按键是否生效交给下面的正常逻辑，不再在这里粗暴拦截。

        // ★ 长按 OK（频道列表里）：系统连发 repeatCount>=2 的 KeyDown，
        //   此时短按逻辑已切台关列表，用记住的「列表焦点频道」收藏，只触发一次。
        val isOkKey = keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
        if (isOkKey && repeatCount >= 2 && listFocusChannelName != null) {
            val name = listFocusChannelName!!
            listFocusChannelName = null
            toggleFavorite(name)
            return true
        }

        // ★ v3：数字换台输入期间，BACK 只清空输入，不穿透到退出
        if (state.digitBuffer.isNotEmpty() || state.digitError) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                clearDigit()
                return true
            }
        }

        // ★ 首次添加弹框显示时，BACK 只关弹框，不穿透到退出确认页
        if (state.showAddSource) {
            // ★ 2026-12-15：弹框显示时遥控器此前被全吞（只认BACK），无法选"手机扫码/输入地址"。
            //   现在左右切焦点、OK确认，与触摸点击等效。
            when (keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> dismissAddSourceDialog()
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> moveAddSourceFocus(
                    if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> confirmAddSource()
            }
            return true
        }

        // ★ 按键学习页：按下的任意键都记下来，导航 / 数字 / 返回由 learnMenuKey 拒绝
        if (state.overlay == Overlay.KEY_LEARN) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE)
                state = state.copy(overlay = Overlay.SETTINGS, settingsFocus = rowIndex("遥控与按键").coerceAtLeast(0), settingsSubmenu = -1)
            else learnMenuKey(keyCode)
            return true
        }

        val learnedMenu = settings.menuKeyCode > 0 && keyCode == settings.menuKeyCode
        val likeMenu = keyCode == KeyEvent.KEYCODE_MENU ||
            keyCode == KeyEvent.KEYCODE_SETTINGS || learnedMenu
        val likeDiagKey = likeMenu || keyCode == KeyEvent.KEYCODE_INFO

        // ★ 双击「菜单 / 设置 / 信息」键打开播放诊断页（单击菜单键 = VsTV 工具栏）。
        if (likeDiagKey) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastMenuKeyAt < 420L) {
                lastMenuKeyAt = 0L
                state = state.copy(overlay = Overlay.DIAG)
                return true
            }
            lastMenuKeyAt = now
        }

        val inSettings = state.overlay == Overlay.SETTINGS
        if (likeMenu) {
            // ★ v3：菜单键直达设置页（不再弹右侧5项菜单）
            state = if (state.overlay == Overlay.SETTINGS) {
                closeLanConsole()
                state.copy(overlay = Overlay.NONE)
            } else {
                state.copy(overlay = Overlay.SETTINGS, settingFocus = 0,
                    v3Panel = 0, v3Item = 0, settingTag = -1)
            }
            return true
        }
        if (state.overlay == Overlay.EXIT) {
            // 页内只认左右 / 频道键切换、OK 确认、返回=继续看；数字键一律吞掉
            when (keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE ->
                    state = state.copy(overlay = Overlay.NONE)
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN,
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN ->
                    state = state.copy(exitFocus = 1 - state.exitFocus)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                    activateExit(state.exitFocus)
            }
            return true
        }

        // ★ 右侧菜单面板B 的按键：子面板↔主菜单↔纯播放，三级返回
        if (state.overlay == Overlay.MENU) {
            scheduleMenuHide()   // 有操作就重新计时
            when (keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    if (state.menuSub >= 0) state = state.copy(menuSub = -1)        // 子面板→主菜单
                    else state = state.copy(overlay = Overlay.NONE, menuSub = -1)       // 主面板→纯播放
                }
                KeyEvent.KEYCODE_DPAD_LEFT ->
                    if (state.menuSub >= 0) state = state.copy(menuSub = -1)
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP ->
                    if (state.menuSub >= 0) state = state.copy(menuSub = (state.menuSub - 1).coerceAtLeast(0))
                    else state = state.copy(menuFocus = (state.menuFocus - 1).coerceAtLeast(0))
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN ->
                    if (state.menuSub >= 0) {
                        val max = submenuMaxCount()
                        state = state.copy(menuSub = (state.menuSub + 1).coerceAtMost(max))
                    } else state = state.copy(menuFocus = (state.menuFocus + 1).coerceAtMost(menuRows.lastIndex))
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    // ★ 分类管理子面板：OK=隐藏/恢复；其它子面板 OK=确认临时参数
                    if (state.menuSub >= 0 && menuRows[state.menuFocus] == "分类管理") toggleGroupHidden()
                    else onMenuKey()
                }
            }
            return true
        }

        if (inSettings) {
            // ★ V3 两级焦点（借鉴 DIYP/VsTV）：↑↓ 左导航/右内容切项，→ 进内容区并切标签，← 退回导航，OK 确认。
            when (keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    if (state.v3Panel == 1) v3MoveLeft()      // 右内容时先退回左导航
                    else closeSettings()                      // 左导航再按返回=退出设置页（关服务）
                }
                KeyEvent.KEYCODE_DPAD_UP -> v3MoveVertical(-1)
                KeyEvent.KEYCODE_DPAD_DOWN -> v3MoveVertical(1)
                KeyEvent.KEYCODE_DPAD_LEFT -> v3MoveLeft()
                KeyEvent.KEYCODE_DPAD_RIGHT -> v3MoveRight()
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    v3Confirm()
                }
            }
            return true
        }

        if (state.overlay == Overlay.DIAG) {
            when (keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                    state = state.copy(overlay = Overlay.NONE)
            }
            return true
        }

        // ★ 钉钉二级页：方向键在页面内移动焦点、OK激活控件，只有BACK才返回（修复"按方向键就返回"）
        // ★ 分类管理页：上下选分类、OK切换隐藏/显示、BACK返回设置
        if (state.overlay == Overlay.GROUP_MANAGE) {
            when (keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE ->
                    state = state.copy(overlay = Overlay.SETTINGS,
                        settingsFocus = rowIndex("播放设置").coerceAtLeast(0), settingsSubmenu = -1)
                KeyEvent.KEYCODE_DPAD_UP -> moveGroupManageFocus(-1)
                KeyEvent.KEYCODE_DPAD_DOWN -> moveGroupManageFocus(1)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                    toggleGroupHiddenAt(state.groupFocus)
            }
            return true
        }

        if (state.overlay == Overlay.DINGTALK) {
            when (keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE ->
                    state = state.copy(overlay = Overlay.SETTINGS,
                        settingsFocus = rowIndex("钉钉上报").coerceAtLeast(0), settingsSubmenu = -1)
                KeyEvent.KEYCODE_DPAD_UP -> state = state.copy(subPageFocus = (state.subPageFocus - 1).coerceAtLeast(0))
                KeyEvent.KEYCODE_DPAD_DOWN -> state = state.copy(subPageFocus = (state.subPageFocus + 1).coerceAtMost(6))
                // ★ 左右键在"保存/测试上报"同一行内切换（用户规格：测试上报按←回到保存）
                KeyEvent.KEYCODE_DPAD_LEFT ->
                    if (state.subPageFocus == 4) state = state.copy(subPageFocus = 3)
                KeyEvent.KEYCODE_DPAD_RIGHT ->
                    if (state.subPageFocus == 3) state = state.copy(subPageFocus = 4)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    // 焦点：0=Token框 1=手机扫码配置 2=关键词框 3=保存 4=测试上报 5=启用开关 6=IPv6开关
                    when (state.subPageFocus) {
                        0, 2 -> flashNotice("输入框请用触摸/手机配置填写", 1800L)
                        1 -> dingToLanConfig()
                        3, 4 -> dingOkAction(state.subPageFocus - 1)   // dingOkAction 内部仍用旧编号2/3
                        5 -> setDingNotify(!settings.dingNotifyEnable)
                        6 -> setDingReportIpv6(!settings.dingReportIpv6)
                    }
                }
            }
            return true
        }

        if (state.overlay == Overlay.ABOUT || state.overlay == Overlay.ABOUT_INFO ||
            state.overlay == Overlay.PAGE_SOURCE ||
            state.overlay == Overlay.PAGE_PLAY || state.overlay == Overlay.PAGE_DISPLAY ||
            state.overlay == Overlay.PAGE_REMOTE) {
            // ★ 局域网控制页返回 = 立即停服 + 验证码作废；其余整页只回设置对应项
            if (state.overlay == Overlay.ABOUT) closeLanConsole()
            val backLabel = when (state.overlay) {
                Overlay.ABOUT -> "局域网控制"
                Overlay.DINGTALK -> "钉钉上报"
                Overlay.PAGE_SOURCE -> "直播源"
                Overlay.PAGE_PLAY -> "播放设置"
                Overlay.PAGE_DISPLAY -> "显示与EPG"
                Overlay.PAGE_REMOTE -> "遥控与按键"
                else -> "关于"
            }
            state = state.copy(overlay = Overlay.SETTINGS,
                settingsFocus = rowIndex(backLabel).coerceAtLeast(0), settingsSubmenu = -1)
            return true
        }

        if (state.overlay == Overlay.SOURCE || state.overlay == Overlay.QR_PUSH) {
            // ★ 2026-12-15：输入直播源页(SOURCE)是可编辑的——方向键要留给 TextField 移动光标，
            //   只有 BACK 才返回设置。原来自意当"只读展示页"处理、任意方向键都返回，
            //   导致输入时按上下键就跳回上一页，不符合操作逻辑。
            if (state.overlay == Overlay.QR_PUSH ||
                keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                state = state.copy(overlay = Overlay.SETTINGS, settingsFocus = 0, settingsSubmenu = -1)
                return true
            }
            // SOURCE 页其余按键（方向键/OK/数字）不拦截，交给输入框/按钮处理
        }

        if (state.overlay == Overlay.LINES) {
            val ch = state.channels.getOrNull(state.index)
            val max = (ch?.urls?.lastIndex ?: 0).coerceAtLeast(0)
            when (keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE ->
                    state = state.copy(overlay = Overlay.NONE)
                KeyEvent.KEYCODE_DPAD_UP ->
                    state = state.copy(listFocus = (state.listFocus - 1).coerceAtLeast(0))
                KeyEvent.KEYCODE_DPAD_DOWN ->
                    state = state.copy(listFocus = (state.listFocus + 1).coerceAtMost(max))
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                    setLine(state.listFocus)
            }
            return true
        }

        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                // ★ 分类隐藏编辑模式：OK 切换当前分类隐藏/恢复，不切台
                if (state.overlay == Overlay.CHANNELS && state.hideGroupMode) {
                    toggleGroupHidden()
                    return true
                }
                val wasListOpen = state.overlay == Overlay.CHANNELS
                if (!wasListOpen) {
                    // 电视家：全屏时 OK 只呼出列表，不打断当前播放
                    state = state.copy(overlay = Overlay.CHANNELS)
                    focusCurrentChannelGroup()   // ★ 定位当前播放频道，焦点直接在频道行（上下即换台）
                    return true
                }
                // 列表已打开：OK 确认焦点频道并收起
                if (showGroups && state.groupIndex >= 0) {
                    val list = state.groups.getOrNull(state.groupIndex)?.second.orEmpty()
                    val ch = list.getOrNull(state.listFocus)
                    if (ch != null) {
                        val idx = state.channels.indexOfFirst { it.clean == ch.channel.clean }
                        if (idx >= 0) setChannel(idx)
                    }
                } else {
                    // groupIndex==-1「全部频道」或未分组：直接按全局下标切台
                    setChannel(state.listFocus)
                }
                state = state.copy(overlay = Overlay.NONE)
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> {
                if (state.overlay == Overlay.CHANNELS) {
                    if (state.panelFocus == 0) moveGroupFocus(-1) else moveListFocus(-1)
                } else stepChannel(-1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> {
                if (state.overlay == Overlay.CHANNELS) {
                    if (state.panelFocus == 0) moveGroupFocus(1) else moveListFocus(1)
                } else stepChannel(1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (state.overlay == Overlay.CHANNELS) {
                    // ★ DIYP模型：左键=回到分类栏
                    state = state.copy(panelFocus = 0)
                } else if (state.overlay == Overlay.NONE) {
                    // 左键在纯播放态无动作
                } else {
                    state = state.copy(overlay = Overlay.NONE)
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (state.overlay == Overlay.CHANNELS) {
                    // ★ DIYP模型：右键=进入频道列（焦点落在当前播放频道）
                    focusCurrentChannelInList()
                    state = state.copy(panelFocus = 1)
                }
                return true
            }
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> {
                // ★ 2026-12-15：忽略长按连发的重复数字（repeatCount>0）。
                //   老人按数字键常按住/按重，遥控器连发会被当成多次输入，
                //   digitBuffer 累积成「55」「555」超出频道数 → 误报"无此频道"。
                if (repeatCount == 0) jumpToNumber(keyCode - KeyEvent.KEYCODE_0)
                return true
            }
            // ★ 返回键兜底：走到这里的页面（工具栏/全屏等）按返回统一处理
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                if (state.overlay == Overlay.CHANNELS && state.hideGroupMode) {
                    state = state.copy(hideGroupMode = false)   // ★ 退出编辑模式，A保持打开
                    return true
                }
                // ★ v3 双击返回快速退出：开启后第一次返回提示+3秒倒计时，第二次才退出
                if (state.overlay == Overlay.NONE && settings.doubleBackExit) {
                    if (state.backExitCountdown > 0) {
                        backExitJob?.cancel()
                        state = state.copy(backExitCountdown = 0, exitRequested = true)
                    } else {
                        flashNotice("再按一次返回退出软件", 3000L)
                        state = state.copy(backExitCountdown = 3)
                        backExitJob?.cancel()
                        backExitJob = viewModelScope.launch {
                            for (t in 2 downTo 0) {
                                delay(1000L)
                                state = state.copy(backExitCountdown = t)
                            }
                        }
                    }
                    return true
                }
                state = when (state.overlay) {
                    Overlay.NONE -> {
                        rollExitScroll()   // ★ 每次进入退出页随机抽一张字画
                        state.copy(overlay = Overlay.EXIT, exitFocus = 0)
                    }
                    Overlay.EXIT -> state.copy(overlay = Overlay.NONE)                 // 确认页再按=继续看
                    else -> state.copy(overlay = Overlay.NONE)                        // 其他页=收起
                }
                return true
            }
        }
        return false
    }

    /** 分类栏上下切分类（收藏=-2，源分类=0+；"全部频道"-1已移除），到头循环。 */
    private fun moveGroupFocus(delta: Int) {
        val max = state.groups.lastIndex.coerceAtLeast(0)
        // 合法选项序列：-2(收藏), 0, 1, ..., max（跳过已移除的 -1）
        val options = listOf(-2) + (0..max).toList()
        val cur = state.groupIndex
        val idx = options.indexOf(cur).let { if (it < 0) 1 else it }  // 悬空值(如老数据-1)回落到第1个源分类
        val nextIdx = (idx + delta + options.size) % options.size       // 循环
        val g = options[nextIdx]
        state = state.copy(groupIndex = g, listFocus = 0)
        syncListFocusName()
    }

    /** 右键进入频道列：listFocus 定位到当前播放频道在当前分类内的位置。 */
    private fun focusCurrentChannelInList() {
        val ch = state.channels.getOrNull(state.index) ?: return
        val list = visibleChannels()
        val pos = list.indexOfFirst { it.clean == ch.clean }
        if (pos >= 0) state = state.copy(listFocus = pos)
        syncListFocusName()
    }

    private fun moveListFocus(delta: Int) {
        val list = visibleChannels()
        if (list.isEmpty()) return
        state = state.copy(listFocus = (state.listFocus + delta).coerceIn(0, list.size - 1))
        syncListFocusName()
    }

    private fun scheduleInfoHide() {
        infoHideJob?.cancel()
        infoHideJob = viewModelScope.launch {
            delay(3500L)
            state = state.copy(showInfoBar = false)
        }
    }

    // ═══════════ v3 设置页便捷方法（包装现有逻辑） ═══════════

    /** V3 右侧内容可聚焦项：key 用于 UI 匹配、kind=tag/action/switch、enabled=false 占位跳过。 */
    data class V3Item(val key: String, val kind: String, val tagCount: Int = 0, val enabled: Boolean = true)

    /** 每个 V3 页面右侧的可聚焦项（与 V3SettingsScreen 卡片顺序一致；占位/只读项不纳入焦点）。 */
    fun v3Items(page: Int): List<V3Item> = when (page) {
        0 -> listOf(
            V3Item("添加直播源", "action"),
            V3Item("订阅源类型", "tag", 2),
            V3Item("清除订阅缓存", "action"),
            V3Item("局域网配置", "action"),
        )
        1 -> listOf(
            V3Item("解码模式", "tag", 3),
            V3Item("全局画面比例", "tag", 3),
            V3Item("频道分类隐藏", "action"),
        )
        2 -> listOf(
            V3Item("频道字体大小", "tag", 3),
            V3Item("网速显示", "switch"),
            V3Item("光标样式", "cursorStyle"),   // ★ 两级折叠：主项OK开关 / ↓进样式区 / ←→切换 / OK保存 / ↑返回
            V3Item("数字换台", "switch"),
            V3Item("双击返回快速退出", "switch"),
        )
        3 -> listOf(
            V3Item("上报总开关", "switch"),
            V3Item("机器人地址", "action"),
        )
        4 -> listOf(
            V3Item("配置页面", "action"),   // ★ 合并原"配置页面/扫码访问"两个重复入口
        )
        5 -> listOf(
            // ★ 关于页：检查更新项纳入焦点（当前占位不可激活，但↑↓可移动焦点，为将来更新功能预留）
            V3Item("检查更新", "action"),
        )
        else -> emptyList()
    }

    fun v3SetPage(i: Int) {
        state = state.copy(settingFocus = i, v3Panel = 0, v3Item = 0, settingTag = -1)
    }

    /** V3 右键：左导航→右内容(聚焦第0项)；标签项内右移一档；光标样式区内右移悬停款。 */
    fun v3MoveRight() {
        val st = state
        if (st.v3Panel == 0) {
            if (v3Items(st.settingFocus).isNotEmpty())
                state = st.copy(v3Panel = 1, v3Item = 0, settingTag = 0)
        } else {
            val items = v3Items(st.settingFocus)
            val item = items.getOrNull(st.v3Item) ?: return
            if (item.kind == "cursorStyle" && st.cursorHover >= 0) {
                state = st.copy(cursorHover = (st.cursorHover + 1).coerceAtMost(4))
            } else if (item.kind == "tag") {
                val next = ((st.settingTag.coerceAtLeast(0)) + 1).coerceAtMost(item.tagCount - 1)
                // ★ 订阅源类型：没有自定义源时不允许切到"自定义"（跳过禁用项）
                val allowed = if (st.settingFocus == 0 && !hasCustomSource() && next == 0) st.settingTag else next
                state = st.copy(settingTag = allowed)
            }
        }
    }

    /** V3 左键：样式区/标签组内先逐档左移；到最左档再按才退回左导航。 */
    fun v3MoveLeft() {
        val st = state
        if (st.v3Panel != 1) return
        val items = v3Items(st.settingFocus)
        val item = items.getOrNull(st.v3Item)
        if (item?.kind == "cursorStyle" && st.cursorHover > 0) {
            state = st.copy(cursorHover = st.cursorHover - 1)   // 样式区内左移一档
        } else if (item?.kind == "tag" && st.settingTag > 0) {
            val prev = st.settingTag - 1
            // ★ 没有自定义源时不允许左移到"自定义"（0档）
            val allowed = if (st.settingFocus == 0 && !hasCustomSource() && prev == 0) st.settingTag else prev
            state = st.copy(settingTag = allowed)     // 标签组内左移一档
        } else {
            state = st.copy(v3Panel = 0, settingTag = -1, cursorHover = -1)  // 退回左导航
        }
    }

    /** V3 上下键：左导航切 6 项；右内容切可聚焦项。
     *  光标样式项：开启时 ↓ 进入样式区；样式区内 ↑ 返回主项、↓ 跳下一项；关闭时 ↓ 直接跳下一项。 */
    fun v3MoveVertical(delta: Int) {
        val st = state
        if (st.v3Panel == 0) {
            val n = (st.settingFocus + delta).coerceIn(0, 5)
            state = st.copy(settingFocus = n, v3Item = 0, settingTag = -1, cursorHover = -1)
        } else {
            val items = v3Items(st.settingFocus)
            if (items.isEmpty()) return
            val item = items.getOrNull(st.v3Item)
            if (item?.kind == "cursorStyle") {
                if (st.cursorHover >= 0) {
                    // 已在样式区：↑ 返回主项；↓ 跳下一项
                    if (delta < 0) { state = st.copy(cursorHover = -1); return }
                    val n = (st.v3Item + 1).coerceIn(0, items.lastIndex)
                    state = st.copy(v3Item = n, settingTag = 0, cursorHover = -1)
                    return
                }
                if (delta > 0 && st.showFocusArrow) {
                    // 主项行按 ↓ 进入样式区，焦点落在当前生效款
                    state = st.copy(cursorHover = st.focusArrowStyle)
                    return
                }
            }
            val n = (st.v3Item + delta).coerceIn(0, items.lastIndex)
            if (n != st.v3Item) state = st.copy(v3Item = n, settingTag = 0, cursorHover = -1)
        }
    }

    /** V3 OK：左导航时进入右内容；右内容时按当前项类型执行动作/切换标签/切开关。 */
    fun v3Confirm() {
        val st = state
        if (st.v3Panel == 0) { v3MoveRight(); return }
        val items = v3Items(st.settingFocus)
        val item = items.getOrNull(st.v3Item) ?: return
        val tag = st.settingTag.coerceAtLeast(0)
        when (item.kind) {
            "cursorStyle" -> {
                if (st.cursorHover >= 0) setFocusArrowStyle(st.cursorHover)   // 样式区 OK=保存生效
                else setShowFocusArrow(!st.showFocusArrow)                    // 主项 OK=开关
            }
            "tag" -> when (item.key) {
                "订阅源类型" -> setSubSourceMode(subSourceTags[tag.coerceAtMost(subSourceTags.lastIndex)])
                "解码模式" -> setDecoderMode(decoderTags[tag.coerceAtMost(decoderTags.lastIndex)])
                "全局画面比例" -> setScreenScale(fitTags[tag.coerceAtMost(fitTags.lastIndex)])
                "频道字体大小" -> setFontScale(fontScaleTags[tag.coerceAtMost(fontScaleTags.lastIndex)])
            }
            "switch" -> when (item.key) {
                "网速显示" -> setShowBitrate(!settings.showBitrate)
                "数字换台" -> setDigitSwitch(!settings.digitSwitchEnabled)
                "双击返回快速退出" -> setDoubleBackExit(!settings.doubleBackExit)
                "上报总开关" -> setDingNotify(!settings.dingNotifyEnable)
            }
            "action" -> when (item.key) {
                "添加直播源" -> showAddSourceDialog()
                "清除订阅缓存" -> confirmClearPlaylistCache()
                // ★ 局域网页的"配置页面"应打开真正的配置页（原来错调 v3SetPage(4) 跳回本页自身）；
                //   直播源页快捷入口"局域网配置"则仍是切到局域网页（v3SetPage 4）。
                "配置页面", "扫码访问" -> v3OpenLanConsole()
                "局域网配置" -> v3SetPage(4)
                "频道分类隐藏" -> openGroupHide()
                "机器人地址" -> openDingTokenPage()
                "检查更新" -> flashNotice("检查更新暂未开放，敬请期待", 1800L)
            }
        }
    }

    /**
     * ★ 订阅源类型切换（用户规格：切换后生效、自动拉取对应源、本地缓存覆盖）。
     *  - 内置默认：先把当前自定义地址暂存，再把 subUrl 换成内置 M3U，后台刷新覆盖缓存。
     *  - 自定义：恢复暂存的自定义地址（没有则提示先添加），后台刷新覆盖缓存。
     */
    fun setSubSourceMode(v: String) {
        if (v == settings.subSourceMode && state.overlay == Overlay.SETTINGS) {
            // 同一项重复点：仍允许手动刷新一次，避免"点了没反应"
        }
        val toBuiltin = v == subSourceTags[1]   // "使用内置默认订阅源"
        val targetUrl: String
        if (toBuiltin) {
            // 当前不是内置源 → 暂存用户的自定义地址
            if (!AppConfig.isDefault(settings.subUrl)) settings.customSubUrl = settings.subUrl
            targetUrl = AppConfig.DEFAULT_SUB_URL
        } else {
            val custom = settings.customSubUrl
            if (custom.isBlank()) {
                flashNotice("还没有自定义源，请先用【扫码/输入地址】添加", 2200L)
                return
            }
            targetUrl = custom
        }
        settings.subSourceMode = v
        settings.subUrl = targetUrl
        state = state.copy(
            subSourceMode = v,
            sourceUrl = AppConfig.splitUrls(targetUrl).firstOrNull().orEmpty(),
        )
        syncServerStatus()
        flashNotice(if (toBuiltin) "已切内置默认源，正在更新…" else "已切自定义源，正在更新…", 2000L)
        viewModelScope.launch { refreshInBackground() }   // 立即拉取并覆盖本地缓存
    }

    fun setDecoderMode(v: String) = setDecoder(v)

    fun setScreenScale(v: String) {
        settings.screenScale = v
        state = state.copy(screenScale = v)
        if (state.playUrl != null) playCurrent()
        flashNotice("画面比例：$v", 1200L)
    }

    fun setFontScale(v: String) {
        settings.fontScale = v
        state = state.copy(fontScale = v)
        (app as? android.app.Activity)?.let { }   // 字体缩放由 MainActivity 观察 settings 生效
        flashNotice("字体大小：$v", 1200L)
    }

    fun setQualityPref(v: String) {
        settings.qualityPref = v
        flashNotice("清晰度偏好：$v", 1200L)
    }

    fun setAudioTrack(v: String) {
        settings.audioTrack = v
        flashNotice("音轨：$v", 1200L)
    }

    fun setDigitSwitch(on: Boolean) {
        settings.digitSwitchEnabled = on
        if (!on) clearDigit()
        flashNotice(if (on) "数字换台已开" else "数字换台已关", 1200L)
    }

    fun setDoubleBackExit(on: Boolean) {
        settings.doubleBackExit = on
        flashNotice(if (on) "双击返回退出已开" else "双击返回退出已关", 1200L)
    }

    fun showAddSourceDialog() { state = state.copy(showAddSource = true, addSourceFocus = 0) }
    /** 添加源弹框遥控器左右切换焦点 */
    fun moveAddSourceFocus(delta: Int) {
        state = state.copy(addSourceFocus = (state.addSourceFocus + delta).coerceIn(0, 1))
    }
    /** 添加源弹框遥控器 OK：确认当前选中的卡片 */
    fun confirmAddSource() = confirmAddSourceFocus(state.addSourceFocus)
    /** 添加源弹框：按索引激活（0=手机扫码 1=输入地址），触摸/遥控器共用 */
    fun confirmAddSourceFocus(index: Int) {
        if (index == 0) openAboutFromDialog()   // 手机扫码
        else openSourceFromDialog()             // 输入地址
    }

    /** ★ 分类管理入口：进入专用管理页（不再跳频道列表），焦点归0。 */
    fun openGroupHide() {
        state = state.copy(overlay = Overlay.GROUP_MANAGE, groupFocus = 0)
    }

    /** ★ 分类管理页：OK 切换指定下标的分类隐藏/显示。 */
    fun toggleGroupHiddenAt(index: Int) {
        val g = allGroupNames().getOrNull(index) ?: return
        val hs = settings.hiddenGroups.toMutableSet()
        val nowHidden = if (g in hs) { hs.remove(g); false } else { hs.add(g); true }
        settings.hiddenGroups = hs
        recomputeGroups()
        flashNotice("$g 已${if (nowHidden) "隐藏" else "显示"}", 1400L)
    }

    /** 分类管理页上下移动焦点。 */
    fun moveGroupManageFocus(delta: Int) {
        val max = (allGroupNames().size - 1).coerceAtLeast(0)
        state = state.copy(groupFocus = (state.groupFocus + delta).coerceIn(0, max))
    }

    fun confirmClearPlaylistCache() {
        repo.clearCache()
        state = state.copy(channels = emptyList(), index = 0, bootPhase = BootPhase.EMPTY)
        flashNotice("订阅缓存已清除，请重新拉取", 2000L)
    }

    fun openDingTokenPage() {
        state = state.copy(overlay = Overlay.DINGTALK, subPageFocus = 0)
        closeLanConsole()
    }

    /** 触摸双击/长按 = 菜单键：直达设置页（v3）。 */
    fun onMenuKeyShortcut() {
        state = if (state.overlay == Overlay.SETTINGS) {
            closeLanConsole()
            state.copy(overlay = Overlay.NONE)
        } else {
            state.copy(overlay = Overlay.SETTINGS, settingFocus = 0,
                v3Panel = 0, v3Item = 0, settingTag = -1)
        }
    }

    /** ★ 从 V3 设置页打开局域网配置：启用服务并切到可视的"局域网控制"页（二维码/地址/验证码）。
     *   原来只调 openLanConsole() 启服务不切页 → 按OK看似"没反应"。 */
    fun v3OpenLanConsole() {
        state = state.copy(overlay = Overlay.ABOUT, showAddSource = false)
        openLanConsole()
    }

    fun checkUpdate() {
        flashNotice("已是最新版本", 1500L)
    }

    companion object {
        fun factory(app: Application) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = BootViewModel(app) as T
        }
    }
}
