package com.magmaslime.findwhatyouneed

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import kotlin.random.Random

/**
 * Sound effects (all synthesized by tools/make_sounds.py). They play on the media
 * volume, and in drunk mode they come out slower and a bit slurred.
 */
class Sfx(context: Context) {

    enum class Sound {
        LOCK, FANFARE, SPIN, REVEAL, BEER, CIGGIES, BOTH, TICK, CHIME, TROMBONE, GLUG, BEEP,
        CLICK, LASTCALL, HORN
    }

    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(6)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val ids = IntArray(Sound.values().size)

    var enabled = true

    /** Drunk level 0..1 from drunk mode. */
    var drunk = 0f

    init {
        val raw = mapOf(
            Sound.LOCK to R.raw.sfx_lock,
            Sound.FANFARE to R.raw.sfx_fanfare,
            Sound.SPIN to R.raw.sfx_spin,
            Sound.REVEAL to R.raw.sfx_reveal,
            Sound.BEER to R.raw.sfx_beer,
            Sound.CIGGIES to R.raw.sfx_ciggies,
            Sound.BOTH to R.raw.sfx_both,
            Sound.TICK to R.raw.sfx_tick,
            Sound.CHIME to R.raw.sfx_chime,
            Sound.TROMBONE to R.raw.sfx_trombone,
            Sound.GLUG to R.raw.sfx_glug,
            Sound.BEEP to R.raw.sfx_beep,
            Sound.CLICK to R.raw.sfx_click,
            Sound.LASTCALL to R.raw.sfx_lastcall,
            Sound.HORN to R.raw.sfx_horn
        )
        for ((sound, res) in raw) {
            try {
                ids[sound.ordinal] = pool.load(context, res, 1)
            } catch (e: Exception) {
                ids[sound.ordinal] = 0
            }
        }
    }

    fun play(sound: Sound, volume: Float = 1f) {
        if (!enabled) return
        val id = ids[sound.ordinal]
        if (id == 0) return
        val slur = (Random.nextFloat() - 0.5f) * 0.14f * drunk
        val rate = (1f - 0.2f * drunk + slur).coerceIn(0.5f, 2f)
        val v = volume.coerceIn(0f, 1f)
        pool.play(id, v, v, 1, 0, rate)
    }

    fun release() {
        pool.release()
    }
}
