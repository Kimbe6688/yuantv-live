package com.yuantv.live.ui

import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.yuantv.live.core.BootViewModel
import com.yuantv.live.core.DiagSnapshot
import com.yuantv.live.core.codecCandidates
import com.yuantv.live.core.isSoftwareCodec
import kotlinx.coroutines.delay

/**
 * 播放器只认 (playUrl, playToken)：切台或换线路时 token +1，这里才重新 setMediaItem。
 * 启动第一帧 playUrl 就来自本地缓存，不等网络 —— 这是「秒开」的落点。
 *
 * 0.5.0：以 state.decoder 为 key 重建 ExoPlayer，解码策略真正生效。
 * 0.6.1：加 AnalyticsListener 数真实字节，退出页右下角「0.00MB · x Mbps」和
 *        诊断页的码率都来自它。**不是 DefaultBandwidthMeter 的带宽估计**，
 *        是 onLoadCompleted 里 bytesLoaded 的累加值，所以显示的是实际下行速率。
 */
@UnstableApi
@Composable
fun PlayerHost(vm: BootViewModel, modifier: Modifier = Modifier) {
    val state = vm.state

    key(state.decoder) {
        val playerRef = remember { mutableStateOf<ExoPlayer?>(null) }
        val lastToken = remember { mutableStateOf(-1L) }
        val lastUrl = remember { mutableStateOf<String?>(null) }

        DisposableEffect(Unit) {
            onDispose {
                playerRef.value?.release()
                playerRef.value = null
            }
        }

        /**
         * 常驻 1 秒循环（一个，不给低端盒子叠定时器）：
         *  ① 用累计字节差算真实码率 → vm.updateTraffic()，退出页右下角与诊断页都读它
         *  ② 只有诊断页打开时才采播放器真值；平时零 MediaCodecList 查询
         *
         * 用 vm.diagOpen() / vm.currentTraffic() 实时读，而不是在协程里捕获 vm.state
         * 快照 —— LaunchedEffect(Unit) 不会因为 state 变化重启，捕获值会一直是旧的。
         */
        LaunchedEffect(Unit) {
            val baseNet = vm.netRxBytes()      // ★ 本次运行基准：UID 累计接收字节
            var lastNet = baseNet
            var lastAt = SystemClock.elapsedRealtime()
            while (true) {
                delay(1_000L)
                val now = SystemClock.elapsedRealtime()
                val netNow = vm.netRxBytes()
                val dt = (now - lastAt).coerceAtLeast(1L)
                // diff[bytes] × 8 / dt[ms] = kbps（×1000 转秒、×8 转 bit、÷1000 转 k 抵消成 ×8）
                val kbps = ((netNow - lastNet) * 8L / dt).coerceAtLeast(0L)
                // 累计流量 = 系统 UID 流量 - 本次基准（右下角 MB），网速 = 每秒差值
                vm.updateTraffic((netNow - baseNet).coerceAtLeast(0L), kbps)
                lastNet = netNow
                lastAt = now

                // ★ 修复闪屏：诊断数据只在诊断页打开时才采集写入 state。
                //   此前每秒无条件 updateDiag，bufferedMs 直播缓冲量持续波动 → 每秒写 state →
                //   整个 App 重组 → 播放画面/UI 反复闪。平时零诊断写入。
                if (!vm.diagOpen()) continue
                val p = playerRef.value ?: continue
                val vf: Format? = p.videoFormat
                val af: Format? = p.audioFormat
                val mime = vf?.sampleMimeType.orEmpty()
                val candidates = if (mime.isNotEmpty()) codecCandidates(mime) else emptyList()
                vm.updateDiag(
                    DiagSnapshot(
                        videoMime = mime.ifEmpty { "—" },
                        videoWidth = (vf?.width ?: 0).coerceAtLeast(0),
                        videoHeight = (vf?.height ?: 0).coerceAtLeast(0),
                        frameRate = (vf?.frameRate ?: 0f).takeIf { it > 0f } ?: 0f,
                        audioMime = af?.sampleMimeType ?: "—",
                        decoderCandidates = candidates,
                        softwareCount = candidates.count { isSoftwareCodec(it) },
                        playbackState = when (p.playbackState) {
                            Player.STATE_IDLE -> "空闲"
                            Player.STATE_BUFFERING -> "缓冲中"
                            Player.STATE_READY -> if (p.playWhenReady) "播放中" else "已暂停"
                            Player.STATE_ENDED -> "已结束"
                            else -> "未知"
                        },
                        // 缓冲量按 1 秒粗化，避免毫秒抖动仍触发重组
                        bufferedMs = ((p.bufferedPosition - p.currentPosition).coerceAtLeast(0L) / 1000L) * 1000L,
                        liveOffsetMs = if (p.isCurrentMediaItemLive) p.currentLiveOffset else -1L,
                    )
                )
            }
        }

        AndroidView(
            modifier = modifier,
            factory = { ctx ->
                val player = ExoPlayer.Builder(ctx, buildRenderersFactory(ctx, state.decoder))
                    .build().apply { playWhenReady = true }
                player.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        vm.setLastPlayError(
                            "${error.errorCodeName} · ${error.message ?: "未知错误"}"
                        )
                        vm.onPlaybackError()   // 自动试下一条线路
                    }
                })
                // ★ 真实字节数：播放器线程回调，只累加原子量，不碰 Compose state
                // ★ 网速/流量改由系统 TrafficStats 按 UID 采样（见下方 1 秒循环），
                //   不再依赖 onLoadCompleted——HLS 分片几秒才完成一次，间隔期网速恒为 0。
                //   AnalyticsListener 保留空实现占位，避免影响 ExoPlayer 事件总线。
                player.addAnalyticsListener(object : AnalyticsListener {})
                playerRef.value = player
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false              // 电视家式：全屏无控件，只有五个键
                    resizeMode = scaleToResizeMode(state.screenScale)  // DIYP「画面比例」
                    keepScreenOn = true
                }
            },
            update = { view ->
                // DIYP「画面比例」即时生效：切换后重设 PlayerView 的 resizeMode。
                view.resizeMode = scaleToResizeMode(state.screenScale)
                val player = playerRef.value ?: return@AndroidView
                if (lastToken.value == state.playToken && lastUrl.value == state.playUrl) return@AndroidView
                lastToken.value = state.playToken
                lastUrl.value = state.playUrl
                vm.setLastPlayError("")       // 切台 / 换线路，清掉上一次的错误
                val url = state.playUrl
                player.stop()
                player.clearMediaItems()
                if (!url.isNullOrBlank()) {
                    player.setMediaItem(MediaItem.fromUri(Uri.parse(url)))
                    player.prepare()
                    player.playWhenReady = true
                }
            },
        )
    }
}

/** DIYP「画面比例」文本 → Media3 缩放模式（Media3 只有 FIT/FILL/ZOOM 三种）。 */
private fun scaleToResizeMode(scale: String): Int = when (scale) {
    "拉伸" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
    "裁剪", "铺满" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT   // 原始/适应
}
