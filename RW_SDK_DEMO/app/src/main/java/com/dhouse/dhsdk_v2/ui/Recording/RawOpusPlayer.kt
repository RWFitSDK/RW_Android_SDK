package com.dhouse.dhsdk_v2.ui.Recording

import android.media.*
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Raw 20 ms packets (not Ogg). The platform decoder may output 48 kHz for a 16 kHz source. */
internal object RawOpusPlayer {
    private const val FRAME = 40

    fun play(file: File, running: () -> Boolean) {
        val length = file.length()
        require(length > 0 && length % FRAME == 0L) { "录音帧不完整" }
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, 16000, 1)
        val head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("OpusHead".toByteArray(Charsets.US_ASCII)); put(1); put(1)
            putShort(0); putInt(16000); putShort(0); put(0); flip()
        }
        format.setByteBuffer("csd-0", head)
        format.setByteBuffer("csd-1", ByteBuffer.allocate(8)) // no container pre-skip
        format.setByteBuffer("csd-2", ByteBuffer.allocate(8))
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        var track: AudioTrack? = null
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            DataInputStream(file.inputStream().buffered()).use { input ->
                val packet = ByteArray(FRAME)
                val info = MediaCodec.BufferInfo()
                var packets = 0L
                var inputDone = false
                var outputDone = false
                var submitted = 0L
                while (running() && !outputDone) {
                    if (!inputDone) {
                        val index = codec.dequeueInputBuffer(5000)
                        if (index >= 0) {
                            inputDone = packets == length / FRAME
                            val pts = packets * 20000
                            if (!inputDone) {
                                input.readFully(packet)
                                codec.getInputBuffer(index)!!.apply { clear(); put(packet) }
                                packets++
                            }
                            codec.queueInputBuffer(index, 0, if (inputDone) 0 else FRAME, pts,
                                if (inputDone) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        }
                    }
                    val index = codec.dequeueOutputBuffer(info, 5000)
                    if (index >= 0) {
                        try {
                            if (info.size > 0) {
                                val audio = track ?: makeTrack(codec.outputFormat).also { track = it; it.play() }
                                val pcm = codec.getOutputBuffer(index)!!
                                pcm.position(info.offset); pcm.limit(info.offset + info.size)
                                while (running() && pcm.hasRemaining()) {
                                    val n = audio.write(pcm, pcm.remaining(), AudioTrack.WRITE_NON_BLOCKING)
                                    check(n >= 0) { "音轨写入失败 ($n)" }
                                    if (n == 0) Thread.sleep(5) else submitted += n
                                }
                            }
                            outputDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        } finally { codec.releaseOutputBuffer(index, false) }
                    }
                }
                track?.let { audio ->
                    while (running() && (audio.playbackHeadPosition.toLong() and 0xffffffffL) < submitted / 2)
                        Thread.sleep(10)
                }
            }
        } finally {
            try { track?.release() } finally { codec.release() }
        }
    }

    private fun makeTrack(format: MediaFormat): AudioTrack {
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        check(format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == 1)
        val channels = AudioFormat.CHANNEL_OUT_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val buffer = AudioTrack.getMinBufferSize(rate, channels, encoding)
        check(buffer > 0) { "音轨不支持当前采样率" }
        return AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(encoding)
                .setChannelMask(channels).build()).setBufferSizeInBytes(buffer).build()
    }
}
