package com.makancamara.teleprompteur

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder

/**
 * Décode la première piste audio d'un fichier (vidéo ou son) en PCM 16 bits entrelacé.
 * onFormat(sampleRate, channels) est appelé avant les premiers échantillons.
 * onPcm(data, count) reçoit les échantillons ; retourner false arrête le décodage.
 */
object AudioDecoder {

    class NoAudioException(msg: String) : Exception(msg)

    fun decode(
        context: Context,
        uri: Uri,
        onFormat: (sampleRate: Int, channels: Int) -> Unit,
        onPcm: (data: ShortArray, count: Int) -> Boolean
    ) {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, uri, null)
        var trackIndex = -1
        var inputFormat: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                trackIndex = i; inputFormat = f; break
            }
        }
        if (trackIndex < 0 || inputFormat == null) {
            extractor.release()
            throw NoAudioException("Aucune piste audio dans ce fichier.")
        }
        extractor.selectTrack(trackIndex)
        val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
        val codec = try {
            MediaCodec.createDecoderByType(mime)
        } catch (e: Exception) {
            extractor.release()
            throw NoAudioException("Format audio non pris en charge ($mime). Enregistrez en qualité « compressée » sur l'iPhone.")
        }
        codec.configure(inputFormat, null, null, 0)
        codec.start()

        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var formatSent = false
        var stop = false
        var buffer = ShortArray(0)

        fun sendFormat(f: MediaFormat) {
            if (!formatSent) {
                onFormat(f.getInteger(MediaFormat.KEY_SAMPLE_RATE), f.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                formatSent = true
            }
        }

        try {
            while (!stop) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(inBuf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> sendFormat(codec.outputFormat)
                    outIdx >= 0 -> {
                        if (info.size > 0) {
                            sendFormat(codec.getOutputFormat(outIdx))
                            val outBuf = codec.getOutputBuffer(outIdx)!!
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val sb = outBuf.order(ByteOrder.nativeOrder()).asShortBuffer()
                            val n = sb.remaining()
                            if (buffer.size < n) buffer = ShortArray(n)
                            sb.get(buffer, 0, n)
                            if (!onPcm(buffer, n)) stop = true
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) stop = true
                    }
                }
            }
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            codec.release()
            extractor.release()
        }
    }
}
