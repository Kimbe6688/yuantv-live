package com.yuantv.live.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * ★ 阶段 A 的核心：把 DIYP「打开时卡在旧源上」的加载逻辑整个换掉。
 *
 * DIYP 的毛病：启动时同步去拉你填的节目地址，没有短超时、没有本地缓存兜底，
 * 请求挂住就把整个界面卡住 30 秒到 1 分钟；「超时换源」设 5 秒也没用。
 *
 * 我们的四条硬规则：
 *  1. 启动先读本地缓存快照，毫秒级出列表 + 直接播上次频道，UI 不等网络。
 *  2. 网络刷新放后台，connect 3s / read 5s / call 6s 三级熔断，且关闭自动重试。
 *  3. 刷新失败一律保留旧列表，绝不把界面清空、绝不转圈阻塞。
 *  4. 启动阶段不探测任何频道有效性（不 ping、不 HEAD、不 ffprobe）。
 *  EPG 同样独立异步，失败只是不显示节目名。
 *
 * 0.6.0 新增：**上一份成功快照兜底**。
 *  磁盘上仍只有一个主文件 playlist_snapshot.json（覆盖写、不累积历史版本），
 *  额外留一份 playlist_snapshot.bak —— 只在「人主动换源」时更新，
 *  自动刷新不覆盖它，所以「撤销上一次推送」永远能回到推送前那份。
 *  主文件损坏或写坏时，开机静默从 .bak 恢复，屏幕上什么都不说。
 */
class FastBootRepository(private val context: Context) {

    private val cacheFile = File(context.filesDir, "playlist_snapshot.json")
    private val backupFile = File(context.filesDir, "playlist_snapshot.bak")

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)   // 关键：别让 OkHttp 自动重试把 3 秒拖成 30 秒
        .build()

    /**
     * 同步读缓存。文件很小，正常 1~5ms；UI 线程调用也安全（无网络、无解析大对象）。
     * 主文件读不出来时自动回退到上一份成功快照，并把它写回主文件 —— 全程静默，
     * 老人不该看到「文件损坏」这类字。
     */
    fun cachedSnapshot(): Snapshot? {
        val main = readSnapshot(cacheFile)
        if (main != null && main.channels.isNotEmpty()) return main
        val bak = readSnapshot(backupFile)
        if (bak != null && bak.channels.isNotEmpty()) {
            runCatching { cacheFile.writeText(backupFile.readText()) }
            return bak
        }
        return null
    }

    private fun readSnapshot(f: File): Snapshot? = runCatching {
        if (!f.exists()) return null
        val root = JSONObject(f.readText())
        val arr = root.getJSONArray("channels")
        val channels = ArrayList<Channel>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val u = o.getJSONArray("urls")
            val urls = ArrayList<String>(u.length())
            for (j in 0 until u.length()) urls += u.getString(j)
            val extraHints = runCatching {
                val eh = o.getJSONArray("extraHints")
                (0 until eh.length()).map { eh.getString(it) }
            }.getOrDefault(emptyList())
            channels += Channel(
                name = o.getString("name"),
                urls = urls,
                clean = o.optString("clean", o.getString("name")),
                hint = o.optString("hint", ""),
                logo = o.optString("logo", "").takeIf { it.isNotEmpty() },
                no = o.optString("no", ""),
                tvgName = o.optString("tvgName", ""),
                quality = o.optString("quality", ""),
                tvgId = o.optString("tvgId", ""),
                extraHints = extraHints,
            )
        }
        Snapshot(channels, root.optLong("fetchedAt", 0L), root.optString("sourceUrl", ""))
    }.getOrNull()

    /**
     * 后台刷新。调用方必须 fire-and-forget，不要 await 它的结果再决定要不要显示界面。
     * 空地址直接返回失败，不会发起任何请求。
     * 注意：这里**不写盘**，由 ViewModel 把所有成功的源合并成一张表后统一 persist，
     * 否则多源并发时每个源都写会互相覆盖。
     */
    suspend fun refresh(url: String, timeOutMs: Int = 5000): Result<Snapshot> = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext Result.failure(IllegalStateException("未设置订阅地址"))
        // DIYP「超时换源」：按用户设置的超时临时克隆一个 client，不动默认 client。
        val clientForCall = if (timeOutMs == 5000) client else client.newBuilder()
            .readTimeout(timeOutMs.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout((timeOutMs + 1000).toLong(), TimeUnit.MILLISECONDS)
            .build()
        runCatching {
            val request = Request.Builder().url(url).header("User-Agent", "YuanTV/0.6").build()
            // ★ 读原始字节再自己解码：.m3u 订阅常是 GBK 编码，resp.body.string() 按 UTF-8
            // 解会中文乱码。统一交给 PlaylistParser.decodePlaylist() 做 BOM + UTF-8/GB18030 探测。
            val body = clientForCall.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                PlaylistParser.decodePlaylist(bytes).also {
                    if (it.isBlank()) error("订阅返回空内容")
                }
            }
            // 只解析文本。这里没有循环、没有对每个 URL 发请求。
            val channels = PlaylistParser.parse(body)
            if (channels.isEmpty()) error("订阅里没有可解析的频道")
            Snapshot(channels, System.currentTimeMillis(), url)
        }
    }

    /** 手机扫码直推整份源文本时调用：解析结果直接落进同一份缓存快照。 */
    fun persist(channels: List<Channel>, label: String, keepBackup: Boolean = true) {
        persist(Snapshot(channels, System.currentTimeMillis(), label), keepBackup)
    }

    /**
     * @param keepBackup 是否把「当前主文件」留作可撤销的上一份。
     *   人主动换源（直推 / 追加 / 手动改地址）传 true；开机自动刷新传 false，
     *   否则每次开机都会把备份往前推一层，撤销就回不到推送前那份了。
     */
    fun persist(s: Snapshot, keepBackup: Boolean = true) {
        if (keepBackup && s.channels.isNotEmpty() && cacheFile.exists()) {
            val existing = readSnapshot(cacheFile)
            if (existing != null && existing.channels.isNotEmpty()) {
                val btmp = File(cacheFile.parentFile, "playlist_snapshot.bak.tmp")
                runCatching {
                    btmp.writeText(cacheFile.readText())
                    if (!btmp.renameTo(backupFile)) backupFile.writeText(cacheFile.readText())
                }
            }
        }

        val arr = JSONArray()
        s.channels.forEach { c ->
            arr.put(JSONObject().apply {
                put("name", c.name)
                put("clean", c.clean)
                put("hint", c.hint)
                put("logo", c.logo.orEmpty())
                put("urls", JSONArray().apply { c.urls.forEach { put(it) } })
                put("extraHints", JSONArray().apply { c.extraHints.forEach { put(it) } })
                put("no", c.no)
                put("tvgName", c.tvgName)
                put("quality", c.quality)
                put("tvgId", c.tvgId)
            })
        }
        val root = JSONObject().apply {
            put("fetchedAt", s.fetchedAt)
            put("sourceUrl", s.sourceUrl)
            put("channels", arr)
        }
        // 先写临时文件再重命名，避免写到一半断电把缓存弄坏
        val tmp = File(cacheFile.parentFile, "playlist_snapshot.tmp")
        tmp.writeText(root.toString())
        if (!tmp.renameTo(cacheFile)) cacheFile.writeText(root.toString())
    }

    /** 设置页「撤销上一次改动」：把上一份成功快照写回主文件。 */
    fun restorePrevious(): Snapshot? {
        val bak = readSnapshot(backupFile) ?: return null
        if (bak.channels.isEmpty()) return null
        runCatching { cacheFile.writeText(backupFile.readText()) }
        return bak
    }

    fun hasBackup(): Boolean = readSnapshot(backupFile)?.channels?.isNotEmpty() == true

    fun clearCache() {
        if (cacheFile.exists()) cacheFile.delete()
        if (backupFile.exists()) backupFile.delete()
    }
}
