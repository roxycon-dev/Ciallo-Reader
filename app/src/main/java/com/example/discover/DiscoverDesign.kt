package com.example.discover

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.example.ui.components.*

val DiscoverRise = Color(0xFFC84B47)
val DiscoverFall = Color(0xFF2C8265)
val DiscoverWarning = Color(0xFFC9841E)
val DiscoverStopped = Color(0xFF8E8A82)
val DiscoverMedals = listOf(Color(0xFFC99A3B), Color(0xFF9EA6B2), Color(0xFFB57B52))
fun contrast(a: Color, b: Color): Float = (maxOf(a.luminance(), b.luminance()) + .05f) /
    (minOf(a.luminance(), b.luminance()) + .05f)
fun contrastInk(background: Color): Color = if (contrast(Color.Black, background) >= contrast(Color.White, background)) Color.Black else Color.White
fun themeText(primary: Color, background: Color, minimum: Float = 4.5f): Color {
    val target = contrastInk(background)
    var color = primary.copy(alpha = 1f)
    var mix = 0f
    while (contrast(color, background) < minimum && mix < 1f) {
        mix += .02f
        color = androidx.compose.ui.graphics.lerp(primary.copy(alpha = 1f), target, mix.coerceAtMost(1f))
    }
    return color
}

@Composable
fun discoverInk(): Color = MaterialTheme.colorScheme.onSurface
@Composable
fun discoverTint(): Color = MaterialTheme.colorScheme.primary.copy(alpha = if (MaterialTheme.colorScheme.surface.luminance() < .5f) .18f else .11f)
@Composable
fun discoverAccentText(): Color = themeText(MaterialTheme.colorScheme.primary,
    discoverTint().compositeOver(MaterialTheme.colorScheme.surface), 5.2f)

@Composable
fun DiscoverGlass(modifier: Modifier = Modifier, shape: Shape? = null,
    padding: PaddingValues = PaddingValues(10.dp), content: @Composable ColumnScope.() -> Unit) {
    GlassCard(modifier = modifier, shape = shape, contentPadding = padding, content = content)
}

@Composable
fun DiscoverEmptyState(mascotResId: Int, title: String, description: String, actionLabel: String, onActionClick: () -> Unit) {
    MascotEmptyState(
        mascotResId, title, description,
        actionLabel = actionLabel, onActionClick = onActionClick,
        testTagPrefix = "discover_empty_state",
    )
}
