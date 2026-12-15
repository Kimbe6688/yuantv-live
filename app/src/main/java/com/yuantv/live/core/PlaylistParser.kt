package com.yuantv.live.core

import java.nio.charset.Charset
import java.util.LinkedHashMap

/**
 * 只做「文本 -> 频道列表」，绝不做任何网络探测。
 *
 * 支持：
 *  - DIYP TXT：频道名,URL ；URL 用 # 分多线路，$ 后为线路名；分组行 xxx,#genre# 记录为 hint
 *  - 标准 M3U：#EXTINF 属性 + 下一行 URL，group-title / tvg-logo 记录为 hint/logo
 *  - 完全无分类的纯列表（用户当前这种情况）：原样顺序输出，不补任何分组
 */
object PlaylistParser {

    /**
     * ★ 直播源解码：DIYP 的 .txt 源多是 UTF-8，而国内大量 .m3u 订阅仍是 GBK/GB18030。
     * OkHttp 的 ResponseBody.string() 只会按 Content-Type 猜 charset（m3u 常常不声明或声明成
     * UTF-8），于是 GBK 中文频道名全变乱码。这里统一读原始字节，按下面顺序解码：
     *   1) UTF-8 BOM / UTF-16 BOM 直接按 BOM 解；
     *   2) 严格 UTF-8 能解码且不含替换符 → UTF-8；
     *   3) 否则按 GB18030（GBK 超集）解 —— 这是国内直播源事实上的默认中文编码。
     * 结果：同一个入口同时兼容 .txt 和 .m3u，乱码消失。
     */
    fun decodePlaylist(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        // 1) BOM 优先
        if (bytes.size >= 3 && (bytes[0].toInt() and 0xFF) == 0xEF &&
            (bytes[1].toInt() and 0xFF) == 0xBB && (bytes[2].toInt() and 0xFF) == 0xBF) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            if (b0 == 0xFE && b1 == 0xFF) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        // 2) 严格 UTF-8：解码后有 U+FFFD 说明不是合法 UTF-8
        val utf8 = Charset.forName("UTF-8").newDecoder()
        val strictUtf8 = try {
            val s = utf8.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
            if (s.indexOf('\uFFFD') < 0) s else null
        } catch (_: Exception) { null }
        if (strictUtf8 != null) return strictUtf8
        // 3) GB18030 兜底（覆盖 GBK / GB2312）
        return try {
            String(bytes, Charset.forName("GB18030"))
        } catch (_: Exception) {
            String(bytes, Charsets.UTF_8)   // 极端情况退回，绝不抛异常打断启动
        }
    }


    /**
     * 归一后缀：清晰度 / 编码 / 常见栏目名。
     * 前两类让「湖南卫视高清」= 「湖南卫视HD」；第三类让跨源别名
     * 「CCTV-1 综合」= 「CCTV1」、「CCTV-5 体育HD」= 「CCTV5体育」，
     * 这样多订阅合并时才能把同一个台攒成多线路（0.5.0 的核心）。
     * 分组规则用 Channel.name 原始名匹配，不受这里影响。
     */
    private val noise = Regex(
        """(?i)(HD|FHD|UHD|SD|高清|超清|标清|流畅|蓝光|HEVC|H\.?26[45]|AVS\+?|AAC|IPV6|HLS|RTMP|直播|频道|台标|FPS|综合|新闻|财经|综艺|体育|影视|纪录|科教|戏曲|少儿|音乐|农业|军事|法治)"""
    )
    private val cctv = Regex("""(?i)CCTV[\s_-]*(\d+)""")
    private val yangshi = Regex("""(?i)央视[\s_-]*(\d+)""")

    fun canonical(name: String): String {
        // ★ 顺序很关键：先提取 CCTV 编号（保住数字），再去 HD/SD 噪音，最后单独处理线路后缀。
        //   这样「山西卫视SD-1」「山西卫视SDⅠ」→ 都归到「山西卫视」，刷新时能匹配替换，不再新旧混显；
        //   而「CCTV-1」「CCTV-2」仍保持不同 clean，不会被误合并。
        var s = cctv.replace(name, "CCTV-$1")          // CCTV-1 先定下来
        s = yangshi.replace(s, "CCTV-$1")
        s = noise.replace(s, " ")                       // 去 HD/SD/高清等
        s = Regex("""[\s_\-]+""").replace(s, " ").trim(' ', '-', '_')
        // 末尾的线路后缀：阿拉伯数字( -1/-2 ) 或 罗马数字( Ⅰ/Ⅱ/Ⅲ ) 或 -N，统统去掉
        s = Regex("""[\s_]+?(Ⅰ|Ⅱ|Ⅲ|Ⅳ|Ⅴ|[0-9]+)$""").replace(s, "")
        return s.ifEmpty { name.trim() }
    }

    private fun isUrl(s: String) = "://" in s

    fun detect(text: String): String =
        if (text.contains("#EXTM3U") || Regex("""(?m)^#EXTINF""").containsMatchIn(text)) "m3u" else "txt"

    fun parse(text: String): List<Channel> {
        val raw = if (detect(text) == "m3u") parseM3u(text) else parseTxt(text)
        // ★ 不合并同名：源里每条线路独立成频道，老人直接选台（用户设计初衷）
        return raw
    }


    /** ★ 公共：把一条源记录转成独立频道（提取源编号 + 同名加后缀），不合并线路。 */
    private fun addChannel(out: ArrayList<Channel>, rawName: String, urls: List<String>, hint: String, logo: String? = null, tvgName: String = "", quality: String = "", tvgId: String = "") {
        var name = rawName
        var no = ""
        val numMatch = Regex("""^(\d{2,4})[\s._-]+(.+)$""").find(name)
        if (numMatch != null) {
            no = numMatch.groupValues[1]
            name = numMatch.groupValues[2].trim()
        }
        // ★ 同编号+同URL重复出现（如第2行本省 和第99行卫视 的 001 山西卫视HD）：
        //   不新增频道行，但把新出现的分组记进已有频道的 extraHints，这样它在两个分组里都能显示。
        val dupIdx = if (no.isNotBlank()) out.indexOfFirst {
            it.no == no && it.urls.firstOrNull() == urls.firstOrNull()
        } else -1
        if (dupIdx >= 0) {
            if (hint.isNotBlank()) {
                val old = out[dupIdx]
                val newHints = (old.extraHints + hint).distinct().filter { it != old.hint }
                out[dupIdx] = old.copy(extraHints = newHints)
            }
            return
        }
        // ★★ 铁律：显示名 = 源原名，零加工。绝不加 -1/-2、绝不归一化、绝不改写。
        //   唯一性只用内部标识 clean 解决（clean 永不显示），显示与源永远一致。
        val baseClean = canonical(name)   // 仅用于匹配/分组，不参与显示
        // ★★ 源里每一行都是独立频道（Models 铁律）：clean 必须保留每行的唯一性。
        //   canonical 会去掉 HD/SD/Ⅰ/Ⅱ 导致「山西卫视HD/SDⅠ/SDⅡ」塌缩成同一个 clean，
        //   后续 merge 时三条被合并成一条（185→122）。用「显示名参与 clean」区分每一行：
        //   clean 永不显示，只作内部唯一键，所以不影响"显示名=源原名"的承诺。
        val nameKey = name.lowercase().replace(Regex("""[\s_\-]+"""), "")
        val finalClean = if (no.isNotBlank()) "$baseClean#$no#$nameKey" else "$baseClean#$nameKey"
        out += Channel(name, urls, finalClean, hint, logo, no = no, tvgName = tvgName, quality = quality, tvgId = tvgId)
    }

    private fun parseTxt(text: String): List<Channel> {
        val out = ArrayList<Channel>()
        var hint = ""
        for (line in text.lines()) {
            val s = line.trim()
            if (s.isEmpty()) continue
            if (s.contains("#genre#")) {
                hint = s.substringBefore(",").trim().substringBeforeLast("_")
                continue
            }
            if (s.startsWith("#")) continue
            val comma = s.indexOf(',')
            if (comma <= 0) continue
            var name = s.substring(0, comma).trim()
            val urlPart = s.substring(comma + 1).trim()
            if (name.isEmpty() || !isUrl(urlPart)) continue
            val urls = urlPart.split('#')
                .map { it.substringBefore('$').trim() }
                .filter { isUrl(it) }
            if (urls.isEmpty()) continue
            addChannel(out, name, urls, hint)
        }
        return out
    }

    private data class Quad(val first: String, val second: String, val third: String?, val fourth: String, val fifth: String, val sixth: String)

    private fun parseM3u(text: String): List<Channel> {
        val out = ArrayList<Channel>()
        var pending: Quad? = null
        for (line in text.lines()) {
            val s = line.trim()
            if (s.isEmpty()) continue
            if (s.startsWith("#EXTINF")) {
                val group = Regex("group-title=\"([^\"]*)\"").find(s)?.groupValues?.get(1).orEmpty()
                val tvg = Regex("tvg-name=\"([^\"]*)\"").find(s)?.groupValues?.get(1).orEmpty()
                val tvgId = Regex("tvg-id=\"([^\"]*)\"").find(s)?.groupValues?.get(1).orEmpty()
                val logo = Regex("tvg-logo=\"([^\"]*)\"").find(s)?.groupValues?.get(1)
                val display = if (s.contains(',')) s.substringAfterLast(',').trim() else ""
                val quality = Regex("""quality=(\w+)""").find(s)?.groupValues?.get(1)?.lowercase()
                    ?: if (Regex("""HD""", RegexOption.IGNORE_CASE).containsMatchIn(display)) "hd"
                       else if (Regex("""SD""", RegexOption.IGNORE_CASE).containsMatchIn(display)) "sd" else ""
                pending = Quad(display.ifEmpty { tvg }, group, logo, tvg.ifEmpty { display }, quality, tvgId)
                continue
            }
            if (s.startsWith("#")) continue
            val p = pending ?: continue
            if (isUrl(s)) {
                addChannel(out, p.first.ifEmpty { "未命名频道" }, listOf(s), p.second, p.third, p.fourth, p.fifth, p.sixth)
                pending = null
            }
        }
        return out
    }

    /** 同名频道合并成多线路，保持首次出现顺序 —— 这正是电视家「多线路」的数据基础。
     *  公开给「手机追加推送」复用：旧列表 + 新推送内容一起合并去重。 */
    fun mergeChannels(raw: List<Channel>): List<Channel> {
        val map = LinkedHashMap<String, Channel>()
        raw.forEach { c ->
            val key = c.clean
            val old = map[key]
            if (old == null) {
                map[key] = c
            } else {
                val urls = (old.urls + c.urls).distinct()
                map[key] = old.copy(
                    urls = urls,
                    hint = old.hint.ifEmpty { c.hint },
                    logo = old.logo ?: c.logo,
                )
            }
        }
        return map.values.toList()
    }

    /**
     * ★ 0.6.0 稳定性核心：**刷新时保序合并**。
     *
     * 与 mergeChannels() 的区别：mergeChannels 以「新源」为准重排整张表，
     * 源里频道顺序一变，编号就跟着变 —— 老人记的「按 3 是北京卫视」当场作废。
     * 这里反过来，以**当前可见列表**为骨架：
     *
     *  1. 骨架顺序 100% 不动，编号 001/002/003 永远对应同一台；
     *  2. 新源里同名（clean 相同）的台，只更新线路：新地址在前，旧地址去重后留在后面兜底；
     *  3. 新源里多出来的台，按新源顺序**追加到末尾**，不插队、不重排；
     *  4. 新源里删掉的台仍保留 —— 稳定优先，宁可多一个不能播的旧台，
     *     也不要让老人一觉醒来发现「3 台变了」。要彻底重建，用直推「替换」或清空源。
     *
     * 刷新成功后不打断正在播的画面：playUrl 不变，只是可选线路悄悄多了一条。
     */
    fun mergePreservingOrder(visible: List<Channel>, incoming: List<Channel>): List<Channel> {
        if (visible.isEmpty()) return incoming
        val fresh = LinkedHashMap<String, Channel>()
        incoming.forEach { c ->
            if (!fresh.containsKey(c.clean)) fresh[c.clean] = c
        }
        // ★ 后缀风格变化检测（用户报的 bug：源从 -1/-2 改成 Ⅰ/Ⅱ，旧台残留）：
        //   新源出现罗马数字后缀，而旧缓存存在 -N 后缀的同名台 → 后缀规则变了，必须整体重建，
        //   否则旧的 SD-1/SD-2 会被当"删掉的台"保留，和新 SDⅠ/SDⅡ 混在一起。
        val newHasRoman = incoming.any { Regex("""[ⅠⅡⅢⅣⅤ]$""").containsMatchIn(it.name) }
        val oldHasDashNum = visible.any { Regex("""-\d+$""").containsMatchIn(it.name) }
        if (newHasRoman && oldHasDashNum) return incoming

        // ★ 源更换检测（修「旧台不消失」bug）：
        //   旧缓存里能按 clean 匹配上新源的频道比例 < 50%，说明源换过了（比如后缀从 -1 改成 Ⅰ、IP 全换），
        //   此时必须以新源为准整体重建，不能把匹配不上的旧台当"删掉的台"保留，否则新旧混显。
        //   正常刷新（只是个别台增减）匹配率很高，仍走保序合并，老人记的频道号不变。
        // ★ 稳定键：名字 + 后缀序号（罗马 ⅠⅡ 和阿拉伯 -1/-2 统一成 #1/#2）。
        //   这样「山西卫视SD-1」→ key「山西卫视sd#1」和「山西卫视SDⅠ」→ 同 key，能精确一一替换；
        //   而 SD-1/SD-2 不会塌缩成同一个 key（否则第二条线路会丢）。
        fun stableKey(c: Channel): String {
            var n = c.name.trim()
            val roman = Regex("""[ⅠⅡⅢⅣⅤ]$""").find(n)
            val digits = Regex("""(?:-|\s)(\d+)$""").find(n)
            val suffix = when {
                roman != null -> "#" + when (roman.value) {
                    "Ⅰ" -> 1; "Ⅱ" -> 2; "Ⅲ" -> 3; "Ⅳ" -> 4; else -> 5
                }
                digits != null -> "#" + digits.groupValues[1]
                else -> ""
            }
            if (roman != null) n = n.dropLast(1)
            else if (digits != null) n = n.substring(0, digits.range.first).trim()
            return n.lowercase() + suffix
        }
        // clean→新频道的映射；再建 stableKey→新频道 映射，用于「后缀写法变了」时的替换
        val byStable = LinkedHashMap<String, Channel>()
        fresh.values.forEach { c -> byStable.putIfAbsent(stableKey(c), c) }
        val matched = visible.count { stableKey(it) in byStable }
        val matchRate = if (visible.isEmpty()) 1f else matched.toFloat() / visible.size
        if (matchRate < 0.5f) return incoming   // 源真换过了：整体重建，丢弃旧缓存

        val out = ArrayList<Channel>(visible.size + fresh.size)
        val seen = HashSet<String>()
        visible.forEach { base ->
            // ★ 优先按 clean 匹配；clean 不同但 stableKey 相同（后缀 -1→Ⅰ）→ 用新台替换，旧台不再残留
            val f = fresh[base.clean] ?: byStable[stableKey(base)]
            if (f != null) {
                out += f.copy(hint = f.hint.ifEmpty { base.hint })
                seen += f.clean
            } else {
                out += base   // 新源确实删掉的台，保留（稳定优先）
                seen += base.clean
            }
        }
        fresh.values.forEach { c -> if (c.clean !in seen) out += c }
        // 去重：同一个新台可能被多个旧台通过 stableKey 命中，只保留第一次
        val dedup = LinkedHashMap<String, Channel>()
        out.forEach { c -> dedup.putIfAbsent(c.clean, c) }
        return dedup.values.toList()
    }
}
