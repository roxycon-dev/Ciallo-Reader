package com.example.ui.pageturn

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import kotlin.math.abs

/** A stationary focus field. Adjacent cards exchange the gold rim instead of swapping nodes. */
internal fun scrubberGoldStrength(distanceInPages: Float): Float {
    val u = (1f - abs(distanceInPages)).coerceIn(0f, 1f)
    return u * u * (3f - 2f * u)
}

/** The same page speed has the same pitch on a phone and a tablet, in either direction. */
internal fun scrubberRate(pages: Long, millis: Long): Float {
    if (millis <= 0L || pages <= 0L) return .92f
    val perSecond = pages * 1000f / millis
    return (.92f + .33f * ((perSecond - 2f) / 20f).coerceIn(0f, 1f)).coerceIn(.92f, 1.25f)
}

/** Accumulate crossings between throttled pulses, not just the last pointer event. */
internal class ScrubberCues(private var page: Int, private var timeMs: Long) {
    private var travel = 0L

    fun cross(index: Int, nowMs: Long, active: Boolean): Float? {
        if (!active || nowMs < timeMs) {
            travel = 0
            page = index
            timeMs = nowMs
            return null
        }
        if (page == index) return null
        travel += abs(index.toLong() - page)
        page = index
        val elapsed = nowMs - timeMs
        if (elapsed < 45L) return null
        val rate = scrubberRate(travel, elapsed)
        travel = 0
        timeMs = nowMs
        return rate
    }
}

/** Read once off the frame path; sonification remains on the system sound-effects stream. */
internal fun scrubberSoundAllowed(context: Context): Boolean = runCatching {
    val audio = context.getSystemService(AudioManager::class.java) ?: return false
    audio.ringerMode == AudioManager.RINGER_MODE_NORMAL &&
        !audio.isStreamMute(AudioManager.STREAM_SYSTEM) &&
        audio.getStreamVolume(AudioManager.STREAM_SYSTEM) > 0 &&
        Settings.System.getInt(context.contentResolver, Settings.System.SOUND_EFFECTS_ENABLED, 1) == 1
}.getOrDefault(false)
