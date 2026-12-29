package com.example.ui.reader.listening

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

@Stable
internal class ListeningHighlightAnimator {
    var sentence by mutableStateOf<IntRange?>(null)
        private set
    var clause by mutableStateOf<IntRange?>(null)
        private set
    var previous by mutableStateOf<IntRange?>(null)
        private set

    val clauseIn = Animatable(1f)
    val clauseOut = Animatable(0f)
    val presence = Animatable(0f)
    val dim = Animatable(1f)

    suspend fun onTarget(sentence: IntRange?, clause: IntRange?, playing: Boolean, reduceMotion: Boolean) = coroutineScope {
        val opacity = if (playing) 1f else .45f
        if (reduceMotion) {
            this@ListeningHighlightAnimator.sentence = sentence
            this@ListeningHighlightAnimator.clause = clause
            previous = null
            clauseIn.snapTo(1f)
            clauseOut.snapTo(0f)
            presence.snapTo(if (clause == null) 0f else 1f)
            dim.snapTo(opacity)
            return@coroutineScope
        }
        if (clause == null) {
            presence.animateTo(0f, tween(220))
            this@ListeningHighlightAnimator.sentence = null
            this@ListeningHighlightAnimator.clause = null
            previous = null
            return@coroutineScope
        }
        this@ListeningHighlightAnimator.sentence = sentence
        if (clause != this@ListeningHighlightAnimator.clause) {
            previous = this@ListeningHighlightAnimator.clause
            this@ListeningHighlightAnimator.clause = clause
            clauseIn.snapTo(if (previous == null) 1f else 0f)
            clauseOut.snapTo(if (previous == null) 0f else 1f)
        }
        if (presence.value == 0f) dim.snapTo(opacity)
        launch { presence.animateTo(1f, tween(160)) }
        launch { clauseIn.animateTo(1f, tween(160, easing = LinearOutSlowInEasing)) }
        launch { clauseOut.animateTo(0f, tween(120)); previous = null }
        launch { dim.animateTo(opacity, tween(if (playing) 180 else 240)) }
        Unit
    }
}
