package com.example.data.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedQueue

interface RealtimeAudioPlayback {
    fun startPlayback()
    fun enqueueAudioChunk(pcmBytes: ByteArray)
    fun flush()
    fun stopPlayback()
}

class AndroidRealtimeAudioPlayback : RealtimeAudioPlayback {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var audioTrack: AudioTrack? = null
    private val chunkQueue = ConcurrentLinkedQueue<ByteArray>()
    private var isPlaying = false

    override fun startPlayback() {
        if (isPlaying) return
        val sampleRate = 24000 // 24kHz PCM
        val channelConfig = AudioFormat.CHANNEL_OUT_MONO
        val audioFormat = AudioFormat.ENCODING_PCM_16BIT
        val minBufferSize = AudioTrack.getMinBufferSize(sampleRate, channelConfig, audioFormat)
        val bufferSize = maxOf(minBufferSize * 4, sampleRate * 2)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(audioFormat)
                    .setChannelMask(channelConfig)
                    .build(),
            )
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        track.play()
        audioTrack = track
        isPlaying = true

        scope.launch {
            val writeBuffer = ByteArray(2048)
            while (isPlaying) {
                val chunk = chunkQueue.poll()
                if (chunk != null && chunk.isNotEmpty()) {
                    track.write(chunk, 0, chunk.size)
                } else {
                    kotlinx.coroutines.delay(10)
                }
            }
        }
    }

    override fun enqueueAudioChunk(pcmBytes: ByteArray) {
        if (pcmBytes.isNotEmpty()) {
            chunkQueue.offer(pcmBytes)
            if (!isPlaying) {
                startPlayback()
            }
        }
    }

    override fun flush() {
        chunkQueue.clear()
        runCatching {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.play()
        }
    }

    override fun stopPlayback() {
        isPlaying = false
        chunkQueue.clear()
        val track = audioTrack
        audioTrack = null
        scope.launch {
            runCatching {
                track?.stop()
                track?.release()
            }
        }
    }
}
