package com.spizganed.quickbuds.ui

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build

/** Verify the route of a short silent media stream; never claims to inspect another app's playback. */
internal object BudLabOutputCheck {
    data class Result(val name: String?, val address: String?, val bluetooth: Boolean)

    fun check(callback: (Result?) -> Unit) {
        Thread {
            var track: AudioTrack? = null
            val result = runCatching {
                val rate = 48000
                val audio = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(rate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(rate / 2 * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC).build()
                track = audio
                if (audio.state != AudioTrack.STATE_INITIALIZED) return@runCatching null
                val silence = ShortArray(rate / 2)
                if (audio.write(silence, 0, silence.size) <= 0) return@runCatching null
                audio.play()
                var route: AudioDeviceInfo? = null
                repeat(10) {
                    if (route == null) {
                        Thread.sleep(30)
                        route = audio.routedDevice
                    }
                }
                route?.let {
                    Result(it.productName?.toString(), if (Build.VERSION.SDK_INT >= 28) it.address else null,
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
                }
            }.getOrNull()
            runCatching { track?.release() }
            android.os.Handler(android.os.Looper.getMainLooper()).post { callback(result) }
        }.apply { isDaemon = true; name = "BudLab-output-check" }.start()
    }
}
