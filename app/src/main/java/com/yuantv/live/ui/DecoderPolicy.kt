package com.yuantv.live.ui

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.yuantv.live.core.isSoftwareCodec

/**
 * ★ 让设置页的「解码方式」不再是摆设。
 *
 * 0.4.0 里 setDecoder() 只把字符串存进 SharedPreferences 并显示出来，
 * 播放器完全没读它 —— 这正是「有画面没声音」那类问题最难自查的地方。
 * 这里把三种模式翻译成真正的 RenderersFactory：
 *
 *   智能解码  → 不过滤，保留 Media3 默认排序（硬解优先、失败回落）
 *   硬解优先  → 排除软件解码器；关闭 decoderFallback，避免静默退回软解
 *   软解优先  → 只留软件解码器（OMX.google / c2.android / FFmpeg 扩展）
 *
 * 关键防线：过滤结果为空时**一律回落到完整列表**。低端盒子可能根本没有
 * HEVC 软解，若不回落，「软解优先」会直接变成「什么都播不了」。
 *
 * 注意：本工程没有引入 FFmpeg 扩展库，软解候选来自设备自带的软件解码器；
 * 若设备连 MP2 / AC-3 的软解都没有，需在 build.gradle.kts 打开
 * media3ext / media3-decoder-ffmpeg 依赖（README 有说明）。
 */
@UnstableApi
private class YuanCodecSelector(private val mode: String) : MediaCodecSelector {
    override fun getDecoderInfos(
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean,
    ): MutableList<MediaCodecInfo> {
        val all = MediaCodecSelector.DEFAULT.getDecoderInfos(
            mimeType, requiresSecureDecoder, requiresTunnelingDecoder,
        )
        if (mode == "智能解码") return all.toMutableList()
        val preferSoftware = mode == "软解优先"
        val filtered = all.filter { info ->
            val sw = isSoftwareCodec(info.name)
            if (preferSoftware) sw else !sw
        }
        return filtered.toMutableList().ifEmpty { all.toMutableList() }
    }
}

@UnstableApi
fun buildRenderersFactory(ctx: Context, mode: String): DefaultRenderersFactory =
    DefaultRenderersFactory(ctx).apply {
        // 硬解优先时不许静默回落，否则诊断页上「硬解」两个字是假的
        setEnableDecoderFallback(mode != "硬解优先")
        setExtensionRendererMode(
            when (mode) {
                "软解优先" -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                "硬解优先" -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                else -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
            }
        )
        setMediaCodecSelector(YuanCodecSelector(mode))
    }
