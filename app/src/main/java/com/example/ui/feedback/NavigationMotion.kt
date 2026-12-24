package com.example.ui.feedback

import androidx.compose.animation.*
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween

/**
 * Telegram-inspired fluid depth navigation: fast exponential-out deceleration with subtle
 * background parallax, kept quiet enough to coexist cleanly with shared cover flights.
 */
object NavigationMotion {
    private val glide = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

    fun enter(reduce: Boolean): EnterTransition = if (reduce) EnterTransition.None else
        fadeIn(tween(170, easing = glide)) +
            slideInHorizontally(tween(260, easing = glide)) { it / 8 }

    fun leave(reduce: Boolean): ExitTransition = if (reduce) ExitTransition.None else
        fadeOut(tween(160, easing = glide)) +
            slideOutHorizontally(tween(240, easing = glide)) { -it / 16 }

    fun returnEnter(reduce: Boolean): EnterTransition = if (reduce) EnterTransition.None else
        fadeIn(tween(190, easing = glide)) +
            slideInHorizontally(tween(250, easing = glide)) { -it / 16 }

    fun returnLeave(reduce: Boolean): ExitTransition = if (reduce) ExitTransition.None else
        fadeOut(tween(150, easing = glide)) +
            slideOutHorizontally(tween(220, easing = glide)) { it / 7 }
}
