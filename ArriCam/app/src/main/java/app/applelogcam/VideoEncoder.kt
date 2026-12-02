package app.applelogcam

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.util.Size
import android.util.Log
import android.view.Surface

/** HEVC Main10 recebendo frames pela input surface (RGBA1010102 desenhado via EGL). */
class VideoEncoder(
    width: Int,
    height: Int,
    fps: Int,
    bitrate: Int,
    private val colorStandard: Int,
    private val colorTransfer: Int,
    private val sink: MuxerSink,
    private val codecName: String? = null
) {
    private var codec: MediaCodec
    val inputSurface: Surface
    private var track = -1
    private val info = MediaCodec.BufferInfo()
    private var released = false

    init {
        var c: MediaCodec
        try {
            c = configure(width, height, fps, bitrate, withLevel = true)
        } catch (t: Throwable) {
            Log.w(LogRenderer.TAG, "Encoder recusou o nível High Tier 5.1 (${t.message}); tentando sem nível")
            c = configure(width, height, fps, bitrate, withLevel = false)
        }
        codec = c
        inputSurface = codec.createInputSurface()
        codec.start()
    }

    private fun configure(width: Int, height: Int, fps: Int, bitrate: Int, withLevel: Boolean): MediaCodec {
        val c = if (codecName != null) MediaCodec.createByCodecName(codecName)
        else MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC)
        try {
            val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10)
                if (withLevel) setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel51)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                // Apple Log não tem rótulo no MediaCodec: sai marcado como BT.2020 + HLG (veja o README).
                setInteger(MediaFormat.KEY_COLOR_STANDARD, colorStandard)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, colorTransfer)
            }
            c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            return c
        } catch (t: Throwable) {
            c.release()
            throw t
        }
    }

    /** Esvazia o encoder. Com [endOfStream] sinaliza EOS e espera o último buffer. */
    fun drain(endOfStream: Boolean) {
        if (released) return
        if (endOfStream) codec.signalEndOfInputStream()
        var emptyReads = 0
        while (true) {
            val idx = codec.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
            when {
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) return
                    if (++emptyReads > 300) {
                        Log.w(LogRenderer.TAG, "Encoder não entregou EOS a tempo")
                        return
                    }
                }
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = sink.addTrack(codec.outputFormat)
                }
                idx >= 0 -> {
                    val buf = codec.getOutputBuffer(idx)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (buf != null && info.size > 0 && track >= 0) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        sink.write(track, buf, info)
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    fun release() {
        if (released) return
        released = true
        try { codec.stop() } catch (_: Throwable) {}
        codec.release()
        inputSurface.release()
    }
}

/** Pergunta aos encoders HEVC Main10 do aparelho quais tamanhos eles aceitam. */
object EncoderProbe {
    class Pick(val size: Size, val codec: String)

    private val WIDTHS = intArrayOf(4096, 4000, 3840, 3648, 3264, 2880, 2560, 2304, 2048, 1920, 1440)

    private fun align(v: Double) = (Math.round(v / 16.0) * 16).toInt()

    private fun main10Encoders(): List<Pair<String, MediaCodecInfo.VideoCapabilities>> =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true) } }
            .sortedByDescending { it.isHardwareAccelerated }
            .mapNotNull { info ->
                try {
                    val caps = info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_HEVC)
                    val main10 = caps.profileLevels.any { it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 }
                    val v = caps.videoCapabilities
                    if (main10 && v != null) info.name to v else null
                } catch (_: Throwable) {
                    null
                }
            }

    /**
     * Maior tamanho de gravação com a mesma proporção de [source] (até o tamanho dele) que algum encoder
     * HEVC Main10 aceita em [fps]. A GPU reduz o frame da câmera para esse tamanho.
     */
    fun bestFor(source: Size, fps: Int): Pick? {
        val encoders = main10Encoders()
        val ratio = source.height.toDouble() / source.width
        val widths = (listOf(source.width) + WIDTHS.toList()).distinct().filter { it <= source.width }
        for (w0 in widths) {
            val w = align(w0.toDouble())
            val h = align(w * ratio)
            if (w > source.width + 8 || h > source.height + 8) continue
            for ((name, v) in encoders) {
                val ok = try {
                    v.isSizeSupported(w, h) && v.areSizeAndRateSupported(w, h, fps.toDouble())
                } catch (_: Throwable) {
                    false
                }
                if (ok) return Pick(Size(w, h), name)
            }
        }
        return null
    }
}
