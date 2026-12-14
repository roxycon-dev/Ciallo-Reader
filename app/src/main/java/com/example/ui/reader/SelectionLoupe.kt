package com.example.ui.reader

import android.os.Build
import android.view.View
import android.widget.Magnifier
import androidx.annotation.DoNotInline
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.staticCompositionLocalOf

/** The API-24 load path never references a platform Magnifier in its signature. */
internal interface SelectionLoupe {
    fun show(point: Offset)
    fun dismiss()
}

// Isolate the platform surface from the drag state machine. A host without a real
// window (e.g. a preview) can provide a no-op lens without disabling selection.
internal val LocalSelectionLoupeFactory = staticCompositionLocalOf<(View) -> SelectionLoupe?> { ::selectionLoupe }

internal fun selectionLoupe(view: View): SelectionLoupe? {
    if (Build.VERSION.SDK_INT < 28 || !view.isAttachedToWindow || !view.isHardwareAccelerated ||
        !view.isShown || view.windowVisibility != View.VISIBLE || view.width <= 0 || view.height <= 0) return null
    return try { PlatformLoupe.create(view) } catch (_: RuntimeException) { null }
}

@RequiresApi(28)
private object PlatformLoupe {
    @DoNotInline
    fun create(view: View): SelectionLoupe {
        // Pie supports the native lens, but its public API has no zoom control.
        @Suppress("DEPRECATION")
        val lens = if (Build.VERSION.SDK_INT >= 29) ZoomLoupe.create(view) else Magnifier(view)
        return object : SelectionLoupe {
            override fun show(point: Offset) {
                if (!view.isAttachedToWindow || !point.x.isFinite() || !point.y.isFinite()) return
                try {
                    lens.show(point.x.coerceIn(0f, view.width.toFloat()), point.y.coerceIn(0f, view.height.toFloat()))
                } catch (_: RuntimeException) {
                    // A transient surface detach must not abort the selection or reader.
                    dismiss()
                }
            }
            override fun dismiss() {
                try { lens.dismiss() } catch (_: RuntimeException) { /* Window already detached. */ }
            }
        }
    }
}

@RequiresApi(29)
private object ZoomLoupe {
    @DoNotInline
    fun create(view: View): Magnifier = Magnifier.Builder(view).setInitialZoom(1.65f).build()
}
