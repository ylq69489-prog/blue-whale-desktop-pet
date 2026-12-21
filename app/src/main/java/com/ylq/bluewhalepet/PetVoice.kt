package com.ylq.bluewhalepet

import android.content.Context
import android.media.MediaPlayer

/**
 * Plays the bundled cute female Mandarin voice clips (res/raw/voice_*.mp3).
 * Replaces system TTS, whose voice the user disliked. Silently no-ops on error.
 */
class PetVoice(context: Context) {

    private val appContext = context.applicationContext
    private var player: MediaPlayer? = null

    fun play(resId: Int) {
        runCatching {
            player?.stop()
            player?.release()
            player = MediaPlayer.create(appContext, resId)?.apply {
                setOnCompletionListener {
                    it.release()
                    if (player === it) player = null
                }
                start()
            }
        }
    }

    fun stop() {
        runCatching {
            player?.stop()
            player?.release()
        }
        player = null
    }

    fun shutdown() = stop()
}
