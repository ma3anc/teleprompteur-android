package com.makancamara.teleprompteur

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

/** Synchronise le son de l'iPhone sur la vidéo Android et fabrique une nouvelle vidéo. */
object AudioReplacer {

    /** Énergie par milliseconde des `maxSeconds` premières secondes (mono). */
    fun energyEnvelope(context: Context, uri: Uri, maxSeconds: Int): FloatArray {
        var sr = 48000; var ch = 1
        var frame = 0L
        val out = ArrayList<Float>(maxSeconds * 1000)
        var cur = 0; var acc = 0.0; var cnt = 0
        var maxFrames = Long.MAX_VALUE
        AudioDecoder.decode(context, uri,
            onFormat = { s, c -> sr = s; ch = c; maxFrames = maxSeconds.toLong() * s },
            onPcm = { data, count ->
                var i = 0
                while (i + ch <= count) {
                    var m = 0.0
                    for (k in 0 until ch) m += data[i + k]
                    m /= (ch * 32768.0)
                    val idx = (frame * 1000L / sr).toInt()
                    if (idx != cur) {
                        out.add(if (cnt > 0) (acc / cnt).toFloat() else 0f)
                        cur = idx; acc = 0.0; cnt = 0
                    }
                    acc += m * m; cnt++
                    frame++; i += ch
                }
                frame < maxFrames
            })
        return out.toFloatArray()
    }

    fun findOffset(context: Context, videoUri: Uri, phoneUri: Uri): SyncMath.Match {
        val a = energyEnvelope(context, videoUri, 60)
        val b = energyEnvelope(context, phoneUri, 180)
        return SyncMath.findOffset(a, b)
    }

    private class Encoded(val data: ByteArray, val ptsUs: Long, val flags: Int)

    /** Encodeur AAC qui garde les paquets en mémoire. */
    private class AacEncoder(private val sr: Int, private val ch: Int) {
        private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        private val info = MediaCodec.BufferInfo()
        private var frames = 0L
        val packets = ArrayList<Encoded>()
        var outputFormat: MediaFormat? = null

        init {
            val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sr, ch)
            f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            f.setInteger(MediaFormat.KEY_BIT_RATE, if (ch == 2) 256_000 else 160_000)
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32_768)
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        }

        fun write(data: ShortArray, off: Int, len: Int) {
            var pos = off
            val end = off + len
            while (pos < end) {
                val idx = codec.dequeueInputBuffer(10_000)
                if (idx >= 0) {
                    val buf = codec.getInputBuffer(idx)!!
                    buf.clear()
                    var n = min(buf.remaining() / 2, end - pos)
                    n -= n % ch
                    buf.order(ByteOrder.nativeOrder()).asShortBuffer().put(data, pos, n)
                    codec.queueInputBuffer(idx, 0, n * 2, frames * 1_000_000L / sr, 0)
                    frames += n / ch
                    pos += n
                }
                drain(false)
            }
        }

        fun finish() {
            while (true) {
                val idx = codec.dequeueInputBuffer(10_000)
                if (idx >= 0) {
                    codec.queueInputBuffer(idx, 0, 0, frames * 1_000_000L / sr, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    break
                }
                drain(false)
            }
            drain(true)
            codec.stop(); codec.release()
        }

        private fun drain(untilEos: Boolean) {
            while (true) {
                val idx = codec.dequeueOutputBuffer(info, 10_000)
                if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (untilEos) continue else return
                } else if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    outputFormat = codec.outputFormat
                } else if (idx >= 0) {
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!isConfig && info.size > 0) {
                        val b = codec.getOutputBuffer(idx)!!
                        b.position(info.offset); b.limit(info.offset + info.size)
                        val bytes = ByteArray(info.size); b.get(bytes)
                        packets.add(Encoded(bytes, info.presentationTimeUs, info.flags))
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    /**
     * Crée la vidéo finale : image de la vidéo Android + son de l'iPhone décalé de offsetMs.
     * Retourne l'adresse de la vidéo enregistrée dans Films/Teleprompteur.
     */
    fun replace(context: Context, videoUri: Uri, phoneUri: Uri, offsetMs: Long, progress: (Float) -> Unit): Uri {
        // 1. Piste vidéo.
        val vEx = MediaExtractor()
        vEx.setDataSource(context, videoUri, null)
        var vTrack = -1
        var found: MediaFormat? = null
        for (i in 0 until vEx.trackCount) {
            val f = vEx.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) { vTrack = i; found = f; break }
        }
        val vFormat: MediaFormat = found ?: run {
            vEx.release()
            throw IllegalArgumentException("Aucune image dans la vidéo choisie.")
        }
        vEx.selectTrack(vTrack)
        val durationUs = if (vFormat.containsKey(MediaFormat.KEY_DURATION)) vFormat.getLong(MediaFormat.KEY_DURATION) else Long.MAX_VALUE
        val rotation = if (vFormat.containsKey(MediaFormat.KEY_ROTATION)) vFormat.getInteger(MediaFormat.KEY_ROTATION) else 0

        // 2. Son de l'iPhone : décodage, décalage, ré-encodage AAC.
        var encoder: AacEncoder? = null
        var sr = 48000; var inCh = 1; var outCh = 1
        var inFrame = 0L          // position dans le son de l'iPhone
        var outFrames = 0L        // position dans la vidéo finale
        var totalOutFrames = Long.MAX_VALUE
        var offsetFrames = 0L
        var tmp = ShortArray(0)

        AudioDecoder.decode(context, phoneUri,
            onFormat = { s, c ->
                sr = s; inCh = c; outCh = min(c, 2)
                encoder = AacEncoder(sr, outCh)
                offsetFrames = offsetMs * sr / 1000
                totalOutFrames = if (durationUs == Long.MAX_VALUE) Long.MAX_VALUE else durationUs * sr / 1_000_000
                // Si l'iPhone a démarré après la vidéo : silence au début.
                if (offsetFrames < 0) {
                    var silence = min(-offsetFrames, totalOutFrames)
                    val zeros = ShortArray(4096 * outCh)
                    while (silence > 0) {
                        val n = min(silence, 4096L).toInt()
                        encoder!!.write(zeros, 0, n * outCh)
                        silence -= n; outFrames += n
                    }
                }
            },
            onPcm = { data, count ->
                val enc = encoder!!
                val frames = count / inCh
                // Images de ce bloc à garder (après le décalage).
                var startF = 0
                if (inFrame < offsetFrames) startF = min(frames.toLong(), offsetFrames - inFrame).toInt()
                var keep = frames - startF
                val remaining = totalOutFrames - outFrames
                if (keep > remaining) keep = remaining.toInt().coerceAtLeast(0)
                if (keep > 0) {
                    if (inCh == outCh) {
                        enc.write(data, startF * inCh, keep * inCh)
                    } else {
                        if (tmp.size < keep * outCh) tmp = ShortArray(keep * outCh)
                        for (f in 0 until keep) for (c in 0 until outCh) tmp[f * outCh + c] = data[(startF + f) * inCh + c]
                        enc.write(tmp, 0, keep * outCh)
                    }
                    outFrames += keep
                }
                inFrame += frames
                if (totalOutFrames != Long.MAX_VALUE) progress(0.8f * outFrames / totalOutFrames)
                outFrames < totalOutFrames
            })

        val enc = encoder ?: throw IllegalStateException("Son illisible.")
        enc.finish()
        val aFormat = enc.outputFormat ?: throw IllegalStateException("Encodage du son impossible.")

        // 3. Assemblage MP4 (images copiées telles quelles + nouveau son).
        val outFile = File(context.cacheDir, "studio_${System.currentTimeMillis()}.mp4")
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer.setOrientationHint(rotation)
        val outV = muxer.addTrack(vFormat)
        val outA = muxer.addTrack(aFormat)
        muxer.start()

        val maxIn = if (vFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) vFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
        val vBuf = ByteBuffer.allocateDirect(maxOf(maxIn, 8 * 1024 * 1024))
        val info = MediaCodec.BufferInfo()
        var aIdx = 0
        val packets = enc.packets
        while (true) {
            val size = vEx.readSampleData(vBuf, 0)
            val vTime = vEx.sampleTime
            // Écrire d'abord le son qui précède cette image (entrelacement).
            while (aIdx < packets.size && (size < 0 || packets[aIdx].ptsUs <= vTime)) {
                val p = packets[aIdx++]
                info.set(0, p.data.size, p.ptsUs, p.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv())
                muxer.writeSampleData(outA, ByteBuffer.wrap(p.data), info)
            }
            if (size < 0) break
            var flags = 0
            if (vEx.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
            info.set(0, size, vTime, flags)
            muxer.writeSampleData(outV, vBuf, info)
            vEx.advance()
            if (durationUs != Long.MAX_VALUE) progress(0.8f + 0.15f * vTime / durationUs)
        }
        muxer.stop(); muxer.release(); vEx.release()

        // 4. Copie dans la galerie (Films/Teleprompteur).
        val name = "Studio_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/Teleprompteur")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val dest = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Impossible d'enregistrer dans la galerie.")
        resolver.openOutputStream(dest)!!.use { o -> outFile.inputStream().use { it.copyTo(o) } }
        values.clear(); values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(dest, values, null, null)
        outFile.delete()
        progress(1f)
        return dest
    }
}
