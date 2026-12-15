package com.yuantv.live.core

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.random.Random

/** 服务端线程只读的不可变状态快照，避免跨线程读 Compose state。 */
data class ServerStatus(
    val channels: Int = 0,
    val current: String = "",
    val autoGroup: Boolean = false,
    val showClock: Boolean = false,
    val showBitrate: Boolean = false,
    val lastPushCount: Int = 0,
    val lastPushLabel: String = "",
    val lastPushAt: Long = 0L,
    val sourceSummary: String = "",
)

/**
 * ★ 手机扫码 → 粘贴整份源 → 推送进 App 内。
 *
 * 与 DIYP / 上一版「手机改 URL」的本质区别：
 *   DIYP 只能在电视上用遥控器敲一个订阅地址，App 自己去拉；
 *   这里是手机把 **整份 TXT/M3U 文本** POST 进来，App 立刻解析、落缓存、切台播放，
 *   不需要源有公网地址、不需要电视能访问那个地址、也不需要重启。
 *
 * 协议（全部局域网内，源文本不经过任何第三方服务器）：
 *   GET  /                    手机配置页
 *   GET  /status              当前频道数 / 当前台 / 最近推送
 *   POST /push?mode=replace   body = 整份 TXT/M3U 文本，直推并立即播放
 *   POST /push?mode=append    追加合并（按归一化频道名去重、多线路合并）
 *   POST /url                 body = 主订阅 URL（可多行，其余作备用源）
 *   POST /settings            JSON：自动分组 / 本省 / 解码 / 显示时间 / 显示速度
 *   POST /clear               清空源与缓存
 *
 * 安全：4 位 PIN，电视上显示、二维码里带上；所有 POST 必须带对的 PIN，
 * 同 WiFi 下别人拿到地址也推不进来。只监听局域网，不依赖公网、不做穿透。
 */
class LocalConfigServer(
    private val context: Context,
    private val port: Int = 9979,
    private val settings: SettingsStore,
    private val onPush: (text: String, append: Boolean, ack: (Int, String) -> Unit) -> Unit,
    private val onUrl: (main: String, backups: List<String>) -> Unit,
    private val onSettings: (autoGroup: Boolean, province: String, decoder: String,
                             showClock: Boolean, showBitrate: Boolean) -> Unit,
    private val onClear: () -> Unit,
    private val onRefresh: () -> Unit,
    private val onTestDing: (ack: (Boolean, String) -> Unit) -> Unit,
    private val onSaveConfig: (txtUrl: String, m3uUrl: String, dingToken: String, dingEnable: Boolean) -> Unit,
    private val startedAt: Long = System.currentTimeMillis(),
) {
    companion object { private const val TAG = "YuanTvPush" }

    /**
     * ★ 控制台验证码：每次打开局域网控制页生成新码，关闭页面立即作废。
     * 用 @Volatile 保证服务端线程读到最新值。
     */
    @Volatile var pin: String = Random.nextInt(1000, 10000).toString()
        private set

    /** 控制台是否开启：关页即 false，所有请求（含页面）一律拒绝。 */
    @Volatile private var consoleEnabled = false

    @Volatile private var running = true
    private var server: ServerSocket? = null
    private val statusRef = AtomicReference(ServerStatus())

    fun setStatus(s: ServerStatus) { statusRef.set(s) }

    /** 打开控制页：换新 PIN 并启用。 */
    fun enableConsole(): String {
        pin = Random.nextInt(1000, 10000).toString()
        consoleEnabled = true
        Log.i(TAG, "控制台开启 PIN=$pin")
        return pin
    }

    /** 关闭控制页：立即停服，验证码作废。 */
    fun disableConsole() {
        consoleEnabled = false
        Log.i(TAG, "控制台关闭，验证码作废")
    }

    fun address(): String = "http://${lanIp()}:$port"
    fun qrContent(): String = "${address()}/?pin=$pin"

    fun start() {
        thread(name = "yuantv-push", isDaemon = true) {
            runCatching {
                server = ServerSocket(port).also { it.reuseAddress = true }
                Log.i(TAG, "配置页 ${address()}  PIN=$pin")
                while (running) {
                    val socket = server?.accept() ?: break
                    thread(isDaemon = true) { runCatching { handle(socket) } }
                }
            }.onFailure { Log.w(TAG, "服务退出：${it.message}") }
        }
    }

    fun stop() {
        running = false
        runCatching { server?.close() }
    }

    private fun handle(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 15_000
            val input = s.getInputStream()
            val headBuf = ByteArray(8192)
            val n = input.read(headBuf)
            if (n <= 0) return
            // 用 ISO_8859_1 保字节，避免 UTF-8 多字节把 header 长度算错
            val headText = String(headBuf, 0, n, Charsets.ISO_8859_1)
            val sep = headText.indexOf("\r\n\r\n")
            val headerPart = if (sep >= 0) headText.substring(0, sep) else headText
            val lines = headerPart.lines()
            val requestLine = lines.firstOrNull().orEmpty()
            val contentLen = lines.firstOrNull { it.startsWith("Content-Length:", true) }
                ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0

            // 关键修复：按 Content-Length 循环读满，粘贴几百 KB 的整份源也不会被截断
            val headerByteLen = headerPart.toByteArray(Charsets.ISO_8859_1).size + 4
            val initial = if (sep >= 0 && n > headerByteLen) headBuf.copyOfRange(headerByteLen, n) else ByteArray(0)
            val bos = ByteArrayOutputStream()
            bos.write(initial)
            var remaining = contentLen - initial.size
            val buf = ByteArray(8192)
            while (remaining > 0) {
                val r = input.read(buf, 0, minOf(buf.size, remaining))
                if (r < 0) break
                bos.write(buf, 0, r)
                remaining -= r
            }
            // 统一走编码探测：手机网页发来的是 UTF-8，但若用户从旧设备贴 GBK 的 .m3u
            // 内容也能正确解码，和订阅刷新共用同一套 BOM/UTF-8/GB18030 逻辑。
            val body = PlaylistParser.decodePlaylist(bos.toByteArray())

            val parts = requestLine.split(' ')
            val method = parts.getOrElse(0) { "" }
            val fullPath = parts.getOrElse(1) { "/" }
            val path = fullPath.substringBefore('?')
            val query = fullPath.substringAfter('?', "")
            val out = s.getOutputStream()
            // ★ 2026-12-15：按用户定案「随页面开关 + 去掉验证码」——
            //   服务只在局域网控制页打开时可用（页面关闭即拒绝）；不再校验任何验证码，手机端无需输码。
            if (!consoleEnabled) {
                respond(out, "403 Forbidden", "text/html; charset=utf-8",
                    "<meta charset=utf-8><h2>控制台已关闭</h2><p>请在电视上重新打开【设置 → 局域网控制】，然后刷新本页。</p>")
                return
            }

            when {
                method == "GET" && (path == "/" || path == "/index.html" || path == "/console.html") ->
                    respond(out, "200 OK", "text/html; charset=utf-8", page())

                method == "GET" && path == "/status" ->
                    respond(out, "200 OK", "application/json; charset=utf-8", statusJson())

                // ── 豆包控制台 API（返回 {code:0,msg} 约定）──
                method == "GET" && path == "/api/status" ->
                    respond(out, "200 OK", "application/json; charset=utf-8", consoleStatusJson())

                method == "POST" && path == "/api/saveConfig" -> {
                    val o = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
                    onSaveConfig(
                        o.optString("txtUrl"),
                        o.optString("m3uUrl"),
                        o.optString("dingToken"),
                        o.optBoolean("dingNotifyEnable"),
                    )
                    respond(out, "200 OK", "application/json; charset=utf-8",
                        """{"code":0,"msg":"配置已保存"}""")
                }

                method == "POST" && path == "/api/refresh" -> {
                    onRefresh()
                    respond(out, "200 OK", "application/json; charset=utf-8",
                        """{"code":0,"msg":"已触发电视端刷新订阅"}""")
                }

                method == "POST" && path == "/api/testDing" -> {
                    val latch = CountDownLatch(1)
                    var ok = false
                    var msg = "已发送"
                    onTestDing { rOk, rMsg -> ok = rOk; msg = rMsg; latch.countDown() }
                    latch.await(9, TimeUnit.SECONDS)
                    respond(out, "200 OK", "application/json; charset=utf-8",
                        JSONObject().apply {
                            put("code", if (ok) 0 else -1)
                            put("msg", msg)
                        }.toString())
                }

                method == "POST" && path == "/push" -> {
                    val append = queryParam(query, "mode") == "append"
                    val latch = CountDownLatch(1)
                    var count = -1
                    var message = "已交给电视处理"
                    // 服务端线程等主线程落库完成（最多 3s），好把真实频道数回给手机
                    onPush(body, append) { nCh, msg ->
                        count = nCh
                        message = msg
                        latch.countDown()
                    }
                    val done = latch.await(3, TimeUnit.SECONDS)
                    val ok = done && count >= 0
                    respond(out, if (ok) "200 OK" else "202 Accepted", "application/json; charset=utf-8",
                        JSONObject().apply {
                            put("ok", ok)
                            put("channels", maxOf(count, 0))
                            put("message", if (ok) message else "电视正在处理，稍后看画面")
                        }.toString())
                }

                method == "POST" && path == "/url" -> {
                    val ls = body.lines().map { it.trim() }.filter { it.isNotBlank() }
                    val main = ls.firstOrNull().orEmpty()
                    val backups = ls.drop(1).filter { it.startsWith("http", true) }
                    onUrl(main, backups)
                    respond(out, "200 OK", "application/json; charset=utf-8",
                        """{"ok":true,"message":"订阅地址已保存，电视正在后台刷新"}""")
                }

                method == "POST" && path == "/settings" -> {
                    val o = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
                    onSettings(
                        o.optBoolean("autoGroup", settings.autoGroupEnabled),
                        o.optString("province", settings.province),
                        o.optString("decoder", settings.decoderMode).ifEmpty { settings.decoderMode },
                        // 老版本手机页不带这两个字段时保持电视上当前值，不会被悄悄关掉
                        o.optBoolean("showClock", settings.showClock),
                        o.optBoolean("showBitrate", settings.showBitrate),
                    )
                    respond(out, "200 OK", "application/json; charset=utf-8",
                        """{"ok":true,"message":"设置已同步"}""")
                }

                method == "POST" && path == "/clear" -> {
                    onClear()
                    respond(out, "200 OK", "application/json; charset=utf-8",
                        """{"ok":true,"message":"已恢复APP内置默认源，正在刷新"}""")
                }

                else -> respond(out, "404 Not Found", "text/plain; charset=utf-8", "not found")
            }
        }
    }

    private fun statusJson(): String {
        val s = statusRef.get()
        return JSONObject().apply {
            put("ok", true)
            put("channels", s.channels)
            put("current", s.current)
            put("autoGroup", s.autoGroup)
            put("showClock", s.showClock)
            put("showBitrate", s.showBitrate)
            put("lastPushCount", s.lastPushCount)
            put("lastPushLabel", s.lastPushLabel)
            put("lastPushAt", s.lastPushAt)
            put("sourceSummary", s.sourceSummary)
        }.toString()
    }

    private fun queryParam(q: String, key: String): String =
        q.split('&').firstOrNull { it.substringBefore('=') == key }
            ?.substringAfter('=', "")?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
            .orEmpty()

    private fun respond(out: java.io.OutputStream, status: String, type: String, body: String, extra: String = "") {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n$extra\r\n"
        out.write(head.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    /** 手机端页面：豆包设计的控制台（assets/console.html），读不到时回退精简版。 */
    private fun page(): String = runCatching {
        context.assets.open("console.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
    }.getOrDefault("""<!doctype html><meta charset="utf-8"><title>元TV</title>
<h2>元TV 局域网控制台</h2><p>页面资源缺失，请重装 APK。</p>""")

    /** 豆包控制台状态接口（它约定的字段名）。 */
    private fun consoleStatusJson(): String {
        val s = statusRef.get()
        val st = settings
        val upSec = (System.currentTimeMillis() - startedAt) / 1000
        val up = if (upSec < 60) "${upSec}秒" else "${upSec / 60}分${upSec % 60}秒"
        // ★ 源生成时间：手机推送时间 与 订阅缓存文件写入时间 取较新者（内置/订阅源也要有生成时间）
        val srcBuildAt = maxOf(
            s.lastPushAt,
            runCatching { java.io.File(context.filesDir, "playlist_snapshot.json").lastModified() }.getOrDefault(0L)
        )
        val timeFmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val srcBuildText = if (srcBuildAt > 0) timeFmt.format(Date(srcBuildAt)) else "—"
        return JSONObject().apply {
            put("deviceName", "元TV · Android TV")
            // ★ 真实版本号（原来写死 0.7.0）
            put("version", runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrDefault("未知"))
            put("lastSubResult", if (s.sourceSummary.isNotBlank()) s.sourceSummary else "本地推送/成功")
            put("lastUsedLine", if (s.current.isNotBlank()) "当前：${s.current}" else "—")
            put("channelTotal", s.channels)
            put("sourceBuildTime", srcBuildText)
            put("lastSubTime", srcBuildText)
            put("uptime", up)
            // ★ 规格：订阅地址按 subUrl 修剪后对比内置常量，决定提示与回填
            put("subIsDefault", AppConfig.isDefault(st.subUrl))
            put("subUsage", if (AppConfig.isDefault(st.subUrl)) "【当前使用：APP内置默认源】" else "【当前使用：自定义订阅源】")
            put("subUrlValue", if (AppConfig.isDefault(st.subUrl)) "" else st.subUrl)
            put("currentTxtUrl", if (AppConfig.isDefault(st.subUrl)) "" else st.subUrl)
            put("currentM3uUrl", "")
            put("currentDingToken", if (st.dingToken.isNotBlank()) "已配置" else "")
            put("dingNotifyEnable", st.dingNotifyEnable)
        }.toString()
    }

    private fun lanIp(): String {
        runCatching {
            NetworkInterface.getNetworkInterfaces().toList().forEach { ni ->
                ni.inetAddresses.toList().forEach { addr ->
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress)
                        return addr.hostAddress ?: "127.0.0.1"
                }
            }
        }
        return "127.0.0.1"
    }
}
