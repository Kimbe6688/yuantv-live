package com.yuantv.live.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.Inet6Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * ★ 钉钉订阅状态上报（按用户规格重写）：
 *  - 三套 Markdown 模板：订阅更新成功 / 订阅更新失败 / 故障恢复
 *  - 10 个字段：设备型号 / 软件版本 / 更新时间 / 订阅地址(内置|自定义) / 网络类型 /
 *    网络归属 / 生效源序号 / 频道总数 / 状态 / IPv6地址:[ip]:5555
 *  - 附属信息（IPv6、归属地、网络类型）获取失败不阻断订阅、不阻断发送，只填兜底文本
 *  - Token 为空直接跳过（由调用方保证，这里也守一道）
 */
object NetworkReport {

    private const val PORT = 5555
    private val client = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .callTimeout(4, TimeUnit.SECONDS)
        .build()

    /** 网络类型（UI徽标用）：只区分有线/WiFi，其它归未知（规格）。 */
    fun networkType(ctx: Context): NetType {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return NetType.NONE
        val net = cm.activeNetwork ?: return NetType.NONE
        val caps = cm.getNetworkCapabilities(net) ?: return NetType.NONE
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetType.ETHERNET
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetType.WIFI
            else -> NetType.NONE   // 蜂窝/VPN 在电视盒子基本不存在，归未知
        }
    }

    enum class NetType { ETHERNET, WIFI, NONE }

    /** 规格里的网络类型文案：有线 / WIFI / 未知。 */
    fun netTypeText(ctx: Context): String = when (networkType(ctx)) {
        NetType.ETHERNET -> "有线"
        NetType.WIFI -> "WIFI"
        NetType.NONE -> "未知"
    }

    /** 网络是否可用（开机检测第 1 步）。 */
    fun isOnline(ctx: Context): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /**
     * 附属信息：公网 IPv6 + 归属地。独立异步、短超时，失败填兜底，绝不抛异常。
     */
    data class Extra(
        val ipv6: String = "无可用公网IPv6",
        val location: String = "归属地查询失败",
    )

    suspend fun collectExtra(): Extra = withContext(Dispatchers.IO) {
        withTimeoutOrNull(5_000L) {
            coroutineScope {
                val ip6Def = async { publicIpv6() }
                val ip6 = ip6Def.await()
                val locDef = async { location(ip6) }
                Extra(ipv6 = ip6, location = locDef.await())
            }
        } ?: Extra()
    }

    private fun get(url: String): String? = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()
        client.newCall(req).execute().use { r ->
            if (r.isSuccessful) r.body?.string()?.trim() else null
        }
    }.getOrNull()

    /** 公网 IPv6：优先网卡枚举（规格：遍历网卡过滤 fe80:: 取第一个全局地址），再走公网 API 兜底。 */
    private fun publicIpv6(): String {
        // 1) 本地网卡全局 IPv6（过滤 fe80:: 链路本地）
        val local = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet6Address>()
                .map { it.hostAddress.orEmpty().substringBefore('%') }
                .firstOrNull { addr ->
                    !addr.startsWith("fe80", true) &&
                    !addr.equals("::1", true) &&
                    !addr.startsWith("fc", true) && !addr.startsWith("fd", true) &&  // 排除ULA私有
                    !addr.startsWith("fec0", true)                                    // ★ 排除站点本地私有(fec0::)，否则拿到假IPv6
                }
        }.getOrNull()
        if (!local.isNullOrBlank()) return local
        // 2) 公网查询接口兜底
        for (url in listOf("https://api6.ipify.org", "https://ipv6.ip.sb")) {
            val s = get(url)
            if (!s.isNullOrBlank() && s.contains(':') && !s.startsWith("fe80", true)) return s.trim()
        }
        return "无可用公网IPv6"
    }

    /**
     * 归属地（省份+运营商）：查公网出口 IP 的归属地。
     * ★ 修复此前一直"归属地查询失败"：ip9 返回结构是 {"ret":200,"data":{prov,isp}}，
     *   旧代码直接读顶层 prov/isp 取不到；且不该拿本地 IPv6 去查（私有IPv6无归属信息）。
     */
    private fun location(ip6: String): String {
        // 主接口：ip9.com.cn，响应 data 嵌套
        val resp = get("https://ip9.com.cn/get")
        if (!resp.isNullOrBlank()) {
            val loc = runCatching {
                val o = JSONObject(resp)
                val data = o.optJSONObject("data") ?: o
                val prov = data.optString("prov", "").ifBlank { data.optString("country", "") }
                val isp = data.optString("isp", "")
                when {
                    prov.isNotBlank() && isp.isNotBlank() && !prov.contains(isp) -> "$prov $isp"
                    prov.isNotBlank() -> prov
                    isp.isNotBlank() -> isp
                    else -> ""
                }
            }.getOrDefault("")
            if (loc.isNotBlank()) return loc.replace(Regex("(.)\\1"), "$1").trim()
        }
        // 兜底1：myip.ipip.net 纯文本「当前 IP：x 来自于：中国 北京 北京 联通」
        val txt = get("https://myip.ipip.net")
        if (!txt.isNullOrBlank()) {
            val tail = txt.substringAfter("来自于：", "").trim()
            if (tail.isNotBlank()) return tail.replace(Regex("\\s+"), " ").replace(Regex("(.)\\1"), "$1").trim()
        }
        // 兜底2：传入 IPv6 用 cip.cc 查（仅当是真公网 IPv6）
        if (ip6.contains(':') && !ip6.startsWith("fec0", true) && !ip6.startsWith("fe80", true)) {
            val cip = get("https://cip.cc/$ip6")
            if (!cip.isNullOrBlank()) {
                val isp = cip.lineFirst("运营商")
                val addr = cip.lineFirst("地址")
                val prov = addr.split(Regex("\\s+")).take(2).joinToString(" ")
                val loc = when {
                    prov.isNotBlank() && isp.isNotBlank() && !prov.contains(isp) -> "$prov $isp"
                    prov.isNotBlank() -> prov
                    isp.isNotBlank() -> isp
                    else -> ""
                }
                if (loc.isNotBlank()) return loc.replace(Regex("(.)\\1"), "$1").trim()
            }
        }
        return "归属地查询失败"
    }

    private fun String.lineFirst(key: String): String = lineSequence()
        .firstOrNull { it.trimStart().startsWith(key) }
        ?.substringAfter(':')?.trim().orEmpty()

    /** 上报类型：成功 / 失败 / 故障恢复（上次失败本次成功）。 */
    enum class Kind { SUCCESS, FAILURE, RECOVERY }

    /** 组装三套模板之一。所有字段都有兜底，附属信息失败不阻断。 */
    fun buildMessage(
        kind: Kind,
        deviceModel: String,
        appVersion: String,
        subDisplay: String,
        netType: String,
        extra: Extra,
        sourceIndexText: String,
        channelCount: Int,
        errorMsg: String = "",
    ): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())
        val model = deviceModel.ifBlank { "未知设备" }
        val version = if (appVersion.isBlank()) "未知版本" else "v$appVersion"
        // ★ 网络类型/归属地原文完整显示（豆包格式里为"查询失败"）
        val loc = extra.location.ifBlank { "查询失败" }
        android.util.Log.d("YuanTV_Ding", "归属地查询结果=$loc IPv6=${extra.ipv6}")
        // ★ IPv6 固定格式：[IPv6地址]:5555
        val ip6 = "[${extra.ipv6.ifBlank { "无可用公网IPv6" }}]:$PORT"

        // ★ 豆包设计格式（用户指定，三种状态统一套用，只换状态行文案）：
        //   📺【元TV上线通知】/ ✅状态 / ──── / 📌订阅源 / 📺频道数 / 🔗生效源 /
        //   🖥️设备 / 📦版本 / 🕒上报时间 / 🌐网络类型 / 📍归属地 / 🟣IPv6
        //   标题含关键词"上线"；行尾两空格=钉钉硬换行。
        val statusLine = when (kind) {
            Kind.SUCCESS -> "✅ 订阅更新成功"
            Kind.FAILURE -> "❌ 订阅更新失败"
            Kind.RECOVERY -> "✅ 订阅已恢复"
        }
        return buildString {
            append("📺【元TV上线通知】  \n")
            append("$statusLine  \n")
            append("────────────────  \n")
            // ★ 合并"订阅源"与"生效源"为一行的"生效订阅源"（用户反馈重复）
            if (kind == Kind.FAILURE) {
                // ★ 失败时没有生效源，写"生效订阅源"自相矛盾 → 只写"订阅源"
                append("📌 订阅源：$subDisplay  \n")
                append("⚠️ 失败原因：${errorMsg.ifBlank { "多地址降级全部失败" }}  \n")
            } else {
                append("📌 生效订阅源：$subDisplay（$sourceIndexText）  \n")
                append("📺 频道总数：$channelCount  \n")
            }
            append("🖥️ 设备：$model  \n")
            append("📦 版本：$version  \n")
            append("🕒 上报时间：$time  \n")
            append("🌐 网络类型：$netType  \n")
            append("📍 归属地：$loc  \n")
            append("🟣 IPv6：$ip6")
        }
    }

    /** 最近一次 send 的失败原因（供 UI 提示，不含 token）。 */
    @Volatile var lastError: String = ""

    /** 发送消息。Token 空跳过；钉钉 errcode=0 视为成功。 */
    suspend fun send(token: String, content: String, keyword: String = ""): Boolean = withContext(Dispatchers.IO) {
        if (token.isBlank()) {
            android.util.Log.w("YuanTV_Ding", "send: token 为空，跳过")
            return@withContext false
        }
        val result = runCatching {
            // ★ 钉钉机器人安全关键词：群机器人若设了"自定义关键词"，消息文本必须含该词，
            //   否则 errcode=310000。把关键词附在标题与正文，确保校验通过。
            val title = content.lineSequence().firstOrNull().orEmpty().ifBlank { "元TV 订阅状态" }
            val kw = keyword.trim()
            // ★ 关键词只放钉钉通知标题(title)，正文(text)完全不带——实测钉钉校验只看 title 即通过。
            //   用户在钉钉群看到的消息里干净无"关键词：xx"字样。
            val finalTitle = if (kw.isNotBlank() && !title.contains(kw)) "$title · $kw" else title
            val finalText = content
            val json = JSONObject().apply {
                put("msgtype", "markdown")
                put("markdown", JSONObject().apply {
                    put("title", finalTitle)
                    put("text", finalText)
                })
            }.toString()
            val req = Request.Builder()
                .url("https://oapi.dingtalk.com/robot/send?access_token=$token")
                .post(json.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { r ->
                val body = r.body?.string().orEmpty()
                val obj = runCatching { JSONObject(body) }.getOrNull()
                val code = obj?.optInt("errcode", -1) ?: -1
                val errmsg = obj?.optString("errmsg", "").orEmpty()
                val ok = code == 0
                lastError = if (ok) "" else "钉钉返回 $code：${errmsg.ifBlank { body.take(120) }}"
                android.util.Log.d("YuanTV_Ding", "send: HTTP ${r.code} body=$body ok=$ok")
                ok
            }
        }.getOrElse { e ->
            lastError = "网络异常：${e.message ?: e.javaClass.simpleName}"
            android.util.Log.e("YuanTV_Ding", "send: 异常 ${e.javaClass.simpleName}: ${e.message}")
            false
        }
        android.util.Log.d("YuanTV_Ding", "send 最终结果=$result 原因=${lastError}")
        result
    }
}
