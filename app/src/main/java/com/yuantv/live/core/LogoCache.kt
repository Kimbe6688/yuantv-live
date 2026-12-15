package com.yuantv.live.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * ★ 台标缓存：内存 LRU 32MB + 本地磁盘持久缓存。
 *   - 加载顺序：内存 → 磁盘 → 网络；下载成功写盘，下次启动直接读，不重复下载。
 *   - 匹配增强：tvg-logo 404 时，用「频道中文名」或「英文名前4字母」在图库清单里找候选文件重试。
 *   - 加载失败写 .fail 标记（持久），不再反复请求。
 *   - 一键清理只清台标：内存 + 磁盘目录全清。
 */
object LogoCache {
    // ★ 2026-11-28 从 10MB 提到 32MB：185 张台标解码后约 12~15MB，10MB 会导致切分类时
    //   反复淘汰+重新磁盘解码（用户反馈"本地读取也不快"）。32MB 让常显台标全驻留内存，切换零解码。
    private const val MAX_BYTES = 32 * 1024 * 1024
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
        .build()
    private val lock = Any()
    private val map = LinkedHashMap<String, Bitmap>(0, 1.1f, true)
    private var size = 0
    private val loading = ConcurrentHashMap<String, Boolean>()
    private var cacheDir: File? = null

    /** 图库文件名清单（assets/logo_names.txt，1000 个），用于中文名/前4字母模糊匹配。 */
    private var galleryNames: List<String> = emptyList()
    private const val GALLERY_BASE = "https://gcore.jsdelivr.net/gh/taksssss/tv/icon/"
    /** ★ 自有台标仓库（用户 GitHub 仓库 icons/，含清徐/太原1等本省地方台真实台标）。
     *  改用 jsdelivr CDN 代理：raw.githubusercontent.com 在国内超时拿不到，
     *  经 jsdelivr 代理同一仓库稳定可达（实测清徐.png/太原1.png/manifest.json 均 200）。 */
    private const val ICONS_BASE = "https://gcore.jsdelivr.net/gh/Kimbe6688/shanxi-iptv-diyp@main/icons/"
    /** 台标下载失败后的重试间隔（1小时）：期间显示占位图，到期自动重试。 */
    private const val FAIL_RETRY_MS = 60 * 60 * 1000L

    fun init(context: Context) {
        cacheDir = File(context.filesDir, "logo_cache").apply { mkdirs() }
        if (galleryNames.isEmpty()) {
            galleryNames = runCatching {
                context.assets.open("logo_names.txt").bufferedReader().useLines { lines ->
                    lines.map { it.trim() }.filter { it.isNotBlank() }.toList()
                }
            }.getOrDefault(emptyList())
        }
    }

    private fun keyOf(url: String): String {
        var h = 1125899906842597L
        // v2 前缀：让旧的"文字假台标"缓存失效，重新加载真实台标
        "LOGO_V5$url".forEach { h = 31 * h + it.code }   // V5: download单候选失败跳过
        return java.lang.Long.toUnsignedString(h, 36)
    }

    private fun fileOf(url: String): File? = cacheDir?.let { File(it, keyOf(url) + ".png") }
    private fun failOf(url: String): File? = cacheDir?.let { File(it, keyOf(url) + ".fail") }

    fun get(url: String): Bitmap? = synchronized(lock) { map[url] }

    /** 加载台标；channelName 用于中文名/英文前4字母兜底匹配。 */
    suspend fun load(url: String, channelName: String = "", tvgId: String = ""): Bitmap? = withContext(Dispatchers.IO) {
        if (url.isBlank() && tvgId.isBlank()) return@withContext null
        val cacheKey = if (tvgId.isNotBlank()) "tvg:$tvgId" else url
        get(cacheKey)?.let { return@withContext it }

        fileOf(cacheKey)?.let { f ->
            if (f.exists()) {
                runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()?.let { bmp ->
                    put(cacheKey, bmp)   // ★ 修复：用 cacheKey 存内存（原来误用 url，导致 get(cacheKey) 读不到）
                    return@withContext bmp
                }
            }
        }
        // ★ 失败标记带 1 小时重试期：网络波动导致的下载失败不会永久卡死，
        //   1 小时后（或下次开机同步）自动重新尝试；期间显示中性占位图标。
        val failFile = failOf(cacheKey)
        if (failFile?.exists() == true &&
            System.currentTimeMillis() - failFile.lastModified() < FAIL_RETRY_MS) {
            return@withContext null
        }
        if (loading.putIfAbsent(cacheKey, true) != null) return@withContext null
        try {
            // 依次尝试候选 URL，任一成功就写回原 url 的缓存
            for (candidate in candidates(url, channelName, tvgId)) {
                val bmp = download(candidate)
                if (bmp != null) {
                    fileOf(cacheKey)?.let { f -> runCatching { f.outputStream().use { os -> bmp.compress(Bitmap.CompressFormat.PNG, 85, os) } } }
                    failOf(cacheKey)?.delete()
                    put(cacheKey, bmp)
                    return@withContext bmp
                }
            }
            // ★ 用户规格：不生成文字假台标（看着像自己做的）；真实台标加载失败就走中性占位图标
            runCatching { failOf(cacheKey)?.createNewFile() }
            null
        } catch (t: Throwable) {
            runCatching { failOf(cacheKey)?.createNewFile() }
            null
        } finally {
            loading.remove(cacheKey)
        }
    }

    /**
     * 生成候选 URL（去重、保序）：
     *  1. 原 URL
     *  2. 去 HD/SD/Ⅰ/Ⅱ 后缀
     *  3. 中文频道名在图库清单里精确匹配（如"山西卫视HD"→"山西卫视.png"）
     *  4. 英文名前4字母前缀匹配图库清单（最多取3个，避免乱猜）
     */
    private fun candidates(url: String, channelName: String, tvgId: String): List<String> {
        val out = LinkedHashSet<String>()
            // ★ 按 tvg-id 拼真实台标：优先自有仓库(含清徐/太原1等本省地方台)，再通用图库(CCTV)
            //   去画质后缀：山西卫视HD/SD/高清 → 山西卫视（同一台标），避免重复假图
            val cleanTvgId = tvgId.trim()
                .replace(Regex("(HD|SD|hd|sd|高清|标清|[ⅠⅡⅢⅣⅤⅠ]+)$"), "").trim()
            if (cleanTvgId.isNotBlank()) {
                val enc = URLEncoder.encode(cleanTvgId + ".png", "UTF-8")
                // ★ 通用图库优先：真实图形台标(CCTV/卫视等)；自有仓库兜底(清徐/太原1等本省地方台)
                out.add(GALLERY_BASE + enc)
                out.add(ICONS_BASE + enc)
                // 原 tvg-id 也试一次（有些台标仓库里就带 HD 后缀）
                if (cleanTvgId != tvgId.trim()) {
                    val encRaw = URLEncoder.encode(tvgId.trim() + ".png", "UTF-8")
                    out.add(GALLERY_BASE + encRaw)
                    out.add(ICONS_BASE + encRaw)
                }
            }
            out.add(url)
        stripQualitySuffix(url)?.let { out.add(it) }
        if (galleryNames.isEmpty()) return out.toList()

        val dir = url.substringBeforeLast('/', "") + "/"
        val fileName = try {
            java.net.URLDecoder.decode(url.substringAfterLast('/'), "UTF-8")
        } catch (t: Throwable) { url.substringAfterLast('/') }
        val stem = fileName.substringBeforeLast('.')

        // ★ 中文名/英文前4字母匹配：一律用自有仓库 ICONS_BASE 拼（用户规格）
        //   之前用 dir(原logo URL目录) 导致自有仓库的台标匹配不到。
        // 3) 中文名匹配：频道名去画质后缀 → 清单精确/包含匹配
        val cn = channelName.trim()
            .replace(Regex("(HD|SD|hd|sd|高清|标清|[ⅠⅡⅢⅣⅤⅠ]+)$"), "").trim()
        if (cn.isNotBlank()) {
            // 中文名精确匹配（含"朔州1"→"朔州-1"补横线特例）
            val nameCandidates = linkedMapOf<String, String>()
            nameCandidates[cn] = "$cn.png"
            // 数字前补横线：朔州1→朔州-1（仓库里带横线）
            cn.replace(Regex("(\\D)(\\d+)$"), "$1-$2").takeIf { it != cn }?.let {
                nameCandidates[it] = "$it.png"
            }
            if (cn.any { it.code > 0x2E80 }) {
                // 包含匹配：清单里以 cn 开头的文件（山西卫视*）
                galleryNames.filter { it.startsWith(cn) && it.endsWith(".png") }
                    .take(3).forEach { nameCandidates.putIfAbsent(it.removeSuffix(".png"), it) }
            }
            for ((_, file) in nameCandidates) {
                val enc = URLEncoder.encode(file, "UTF-8")
                out.add(GALLERY_BASE + enc)        // ★ 通用图库优先（真实图形台标）
                out.add(ICONS_BASE + enc)          // 自有仓库兜底（本省地方台）
                out.add(dir + enc)                 // 原URL目录兜底
            }
        }

        // 4) 英文前4字母匹配（如 CCTV2HD→CCTV→仓库 CCTV1/2/3...）
        val ascii = stem.ifBlank { cn }.replace(Regex("[^A-Za-z0-9]"), "")
        if (ascii.length >= 4) {
            val p4 = ascii.take(4).lowercase()
            galleryNames.filter { it.lowercase().startsWith(p4) && it.endsWith(".png") }
                .take(4).forEach {
                    val enc = URLEncoder.encode(it, "UTF-8")
                    out.add(GALLERY_BASE + enc)    // ★ 通用图库优先（真实图形台标）
                    out.add(ICONS_BASE + enc)      // 自有仓库兜底
                    out.add(dir + enc)
                }
        }
        return out.toList()
    }

    /** 按 tvg-id 生成简洁文字台标（深灰底+白字圆角），多源/重命名都稳定。 */
    private fun generateTextLogo(tvgId: String): Bitmap {
        val w = 200; val h = 120
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(20, 23, 28))
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = Color.rgb(76, 141, 255); strokeWidth = 3f
        }
        c.drawRoundRect(RectF(4f, 4f, w - 4f, h - 4f), 16f, 16f, bg)
        val txt = if (tvgId.length <= 5) tvgId else tvgId.take(5)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = if (txt.length <= 4) 54f else 40f
            typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
        }
        val fm = tp.fontMetrics
        c.drawText(txt, (w / 2).toFloat(), h / 2f - (fm.ascent + fm.descent) / 2f, tp)
        return bmp
    }

    private fun download(url: String): Bitmap? {
        // ★ 单个候选失败只跳过，继续下一个候选：残缺的原始 logo URL（如 ...gh/）
        //   会抛异常，若不让步会让整个 load 直接进 catch，后面的有效候选全被跳过。
        return try {
            if (url.isBlank()) return null
            val resp = client.newCall(Request.Builder().url(url).build()).execute()
            resp.use { r ->
                if (!r.isSuccessful) return null
                val bytes = r.body?.bytes() ?: return null
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        } catch (t: Throwable) {
            null
        }
    }

    private fun put(url: String, bmp: Bitmap) = synchronized(lock) {
        val bytes = bmp.byteCount
        if (bytes > MAX_BYTES) return@synchronized
        map[url] = bmp
        size += bytes
        while (size > MAX_BYTES && map.isNotEmpty()) {
            val eldest = map.entries.first()
            map.remove(eldest.key)
            size -= eldest.value.byteCount
        }
    }

    /**
     * ★ 更新源时增量同步台标（并发4）：
     *   对比"仓库图标清单"与"本地缓存"——本地已有且成功 → 跳过；本地缺失/标失败但仓库有 → 下载。
     *   load() 内部会先查内存/磁盘命中直接返回，所以这层只是决定"要不要发起请求"，不会重复下载。
     */
    suspend fun prefetch(items: Set<Triple<String, String, String>>) = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext
        // 1) 拉仓库 manifest（tvg-id -> 文件名），用于判断仓库里有没有这个台标
        val remote = runCatching {
            val resp = client.newCall(Request.Builder().url(ICONS_BASE + "manifest.json").build()).execute()
            resp.use { r -> if (r.isSuccessful) r.body?.string().orEmpty() else "" }
        }.getOrDefault("").ifBlank { "" }
        android.util.Log.i("LogoCache", "台标清单拉取${if (remote.isNotBlank()) "成功" else "失败"}，对比本地缓存")

        var skip = 0; var need = 0
        val todo = items.filter { (url, name, tvgId) ->
            val key = if (tvgId.isNotBlank()) "tvg:$tvgId" else url
            val ff = failOf(key)
            // 失败标记超过重试期视为失效 → 重新尝试（开机也会触发）
            val failFresh = ff?.exists() == true && System.currentTimeMillis() - ff.lastModified() < FAIL_RETRY_MS
            val localOk = fileOf(key)?.exists() == true && !failFresh
            // 去画质后缀后再查 manifest（山西卫视HD → 山西卫视）
            val cleanId = tvgId.trim().replace(Regex("(HD|SD|hd|sd|高清|标清|[ⅠⅡⅢⅣⅤⅠ]+)$"), "").trim()
            val remoteHas = remote.isBlank() || tvgId.isBlank() ||
                remote.contains("\"$tvgId\"") || remote.contains("\"$cleanId\"")
            val shouldLoad = !localOk && remoteHas
            if (shouldLoad) need++ else skip++
            shouldLoad
        }
        // 2) 只下载"本地缺失且仓库有"的台标（增量，不重复下载已有的）
        val sem = Semaphore(4)
        coroutineScope {
            todo.map { (url, name, tvgId) ->
                async {
                    sem.withPermit {
                        load(url, name, tvgId)
                    }
                }
            }.awaitAll()
        }
        android.util.Log.i("LogoCache", "台标增量同步：本地已有跳过 $skip，需下载 $need")
    }

    fun clear() = synchronized(lock) {
        map.values.forEach { if (!it.isRecycled) it.recycle() }
        map.clear()
        size = 0
        cacheDir?.listFiles()?.forEach { runCatching { it.delete() } }
    }

    private fun stripQualitySuffix(url: String): String? {
        val q = url.indexOf('?')
        val base = if (q >= 0) url.substring(0, q) else url
        val slash = base.lastIndexOf('/')
        if (slash < 0) return null
        val dir = base.substring(0, slash + 1)
        val file = base.substring(slash + 1)
        val dot = file.lastIndexOf('.')
        if (dot <= 0) return null
        val name = file.substring(0, dot)
        val ext = file.substring(dot)
        val cleaned = name.replace(Regex("(HD|SD|hd|sd|高清|标清|[ⅠⅡⅢⅣⅤ]+)$"), "").trimEnd('-', '_')
        return if (cleaned.isBlank() || cleaned == name) null else dir + cleaned + ext
    }
}
