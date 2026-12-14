package com.example.ui.wenku

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.window.layout.DisplayFeature
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.Flow

/** Do not guess a hinge from a tablet's width or a particular device model. */
internal enum class FoldPose { None, Expanded, Book, Tabletop }

@Immutable
internal data class FoldPosture(val pose: FoldPose = FoldPose.None, val hinge: Rect? = null) {
    val isBook: Boolean get() = pose == FoldPose.Expanded || pose == FoldPose.Book
    val isTabletop: Boolean get() = pose == FoldPose.Tabletop

    /**
     * Window coordinates in, viewport-relative pixels out. A flexible display can have a real
     * crease with zero occlusion width, so Rect.intersect/isEmpty alone would drop valid folds.
     * Never split a fragment that lives wholly to one side or straddles a stale rotation.
     */
    fun bookGutter(viewport: Rect): Rect? {
        val h = hinge ?: return null
        if (!isBook || !viewport.valid() || !h.isFinite || h.width < 0f ||
            h.left <= viewport.left || h.right >= viewport.right ||
            h.top > viewport.top + 1f || h.bottom < viewport.bottom - 1f) return null
        return Rect(h.left - viewport.left, 0f, h.right - viewport.left, viewport.height)
    }

    fun tabletopGutter(viewport: Rect): Rect? {
        val h = hinge ?: return null
        if (!isTabletop || !viewport.valid() || !h.isFinite || h.height < 0f ||
            h.top <= viewport.top || h.bottom >= viewport.bottom ||
            h.left > viewport.left + 1f || h.right < viewport.right - 1f) return null
        return Rect(0f, h.top - viewport.top, viewport.width, h.bottom - viewport.top)
    }

    private fun Rect.valid() = isFinite && width > 0f && height > 0f

    companion object {
        val None = FoldPosture()

        fun from(features: List<DisplayFeature>): FoldPosture {
            var expanded: FoldPosture? = null
            for (feature in features) {
                if (feature !is FoldingFeature) continue
                val bounds = feature.bounds
                val rect = Rect(
                    bounds.left.toFloat(), bounds.top.toFloat(),
                    bounds.right.toFloat(), bounds.bottom.toFloat()
                )
                if (feature.orientation == FoldingFeature.Orientation.VERTICAL && rect.height > 0f) {
                    if (feature.state == FoldingFeature.State.HALF_OPENED) return FoldPosture(FoldPose.Book, rect)
                    if (feature.state == FoldingFeature.State.FLAT) expanded = FoldPosture(FoldPose.Expanded, rect)
                } else if (feature.orientation == FoldingFeature.Orientation.HORIZONTAL && rect.width > 0f &&
                    feature.state == FoldingFeature.State.HALF_OPENED) {
                    return FoldPosture(FoldPose.Tabletop, rect)
                }
            }
            return expanded ?: None
        }
    }
}

internal val LocalFoldPosture = compositionLocalOf { FoldPosture.None }

internal fun interface FoldReportSource {
    fun reports(activity: ComponentActivity): Flow<List<DisplayFeature>>
}

private val deviceFoldReports = FoldReportSource { activity ->
    WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).map { it.displayFeatures }
}

@Composable
internal fun rememberFoldPosture(
    activity: ComponentActivity, source: FoldReportSource = deviceFoldReports
): FoldPosture {
    // MainActivity handles rotation itself; refresh the subscription on window-size changes.
    val configuration = LocalConfiguration.current
    return produceState(
        FoldPosture.None, activity, source, IntSize(configuration.screenWidthDp, configuration.screenHeightDp)
    ) {
        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            value = FoldPosture.None
            try {
                source.reports(activity).map { FoldPosture.from(it) }
                    .distinctUntilChanged().collect { value = it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                // Missing or incompatible OEM extensions must leave ordinary reading available.
                value = FoldPosture.None
            } catch (_: LinkageError) {
                value = FoldPosture.None
            }
        }
    }.value
}
