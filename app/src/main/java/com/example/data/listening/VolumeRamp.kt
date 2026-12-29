package com.example.data.listening

import android.os.Handler
import kotlin.math.PI
import kotlin.math.sin

internal class VolumeRamp(private val handler: Handler, private val clock: () -> Long) {
    private var frame: Runnable? = null

    fun cancel() {
        frame?.let(handler::removeCallbacks)
        frame = null
    }

    fun run(duration: Long, rising: Boolean, apply: (Float) -> Unit, done: () -> Unit = {}) {
        cancel()
        val start = clock()
        val span = duration.coerceAtLeast(1L)
        val animation = object : Runnable {
            override fun run() {
                if (frame !== this) return
                val elapsed = (clock() - start).coerceAtLeast(0L)
                val progress = (elapsed.toDouble() / span).takeIf(Double::isFinite)
                    ?.coerceIn(0.0, 1.0) ?: 1.0
                apply(sin((if (rising) progress else 1.0 - progress) * PI / 2).toFloat())
                if (frame !== this) return
                if (progress < 1) handler.postDelayed(this, minOf(16, span - elapsed))
                else {
                    frame = null
                    done()
                }
            }
        }
        frame = animation
        animation.run()
    }
}
