package app.fuckchanger.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread

/** Plays a finished clip once. */
class Player(private val pcm: ShortArray, private val onEnd: () -> Unit) {
    @Volatile private var running = true

    fun stop() {
        running = false
    }

    fun start() = thread(name = "player") {
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(monoOut())
            .setBufferSizeInBytes(Engine.RATE / 5 * 2)
            .build()
        try {
            track.play()
            var at = 0
            while (running && at < pcm.size) {
                val n = track.write(pcm, at, minOf(1920, pcm.size - at))
                if (n <= 0) break
                at += n
            }
            if (running) {
                track.stop() // Lets the buffered part finish.
                while (running && track.playbackHeadPosition < at) {
                    val before = track.playbackHeadPosition
                    Thread.sleep(40)
                    if (track.playbackHeadPosition == before) break
                }
            }
        } finally {
            track.release()
            onEnd()
        }
    }
}

fun monoOut(): AudioFormat = AudioFormat.Builder()
    .setSampleRate(Engine.RATE)
    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
    .build()
