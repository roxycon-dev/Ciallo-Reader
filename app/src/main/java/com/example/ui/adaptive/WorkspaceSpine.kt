package com.example.ui.adaptive

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.wenku.FoldPosture
import com.example.ui.wenku.LocalFoldPosture

@Immutable
internal data class WorkspaceSpine(val startWidth: Dp, val gap: Dp)

/** WindowManager reports physical screen coordinates. Never halve the whole screen:
 * side navigation, page caps and system insets can all offset this particular row. */
internal fun workspaceSpine(
    posture: FoldPosture,
    viewport: Rect,
    density: Float,
    rtl: Boolean,
): WorkspaceSpine? {
    if (!density.isFinite() || density <= 0f) return null
    val crease = posture.bookGutter(viewport) ?: return null
    val left = crease.left / density - 8f
    val right = (viewport.width - crease.right) / density - 8f
    // Reject stale/unusable folds during a split-screen transition.
    if (minOf(left, right) < 232f) return null
    return WorkspaceSpine((if (rtl) right else left).dp, (crease.width / density + 16f).dp)
}

/** Measure the outer, unpartitioned row once. Changing the two inner widths must
 * not recursively change the coordinate system used to compute them. */
@Composable
internal fun rememberWorkspaceSpine(): Pair<Modifier, WorkspaceSpine?> {
    val fold = LocalFoldPosture.current
    if (!fold.isBook || fold.hinge == null) return Modifier to null
    val density = LocalDensity.current.density
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var spine by remember(fold, density, rtl) { mutableStateOf<WorkspaceSpine?>(null) }
    val measure = Modifier.onGloballyPositioned {
        spine = workspaceSpine(fold, it.boundsInWindow(), density, rtl)
    }
    return measure to spine
}
