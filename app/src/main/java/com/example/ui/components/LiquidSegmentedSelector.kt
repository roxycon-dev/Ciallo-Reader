package com.example.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal data class LiquidSegmentOption(val id: Int, val label: String, val badge: Int = 0, val favorite: Boolean = false)

/** Existing caller contract, including the shelf's favorite marker and item counts. */
@Composable
internal fun LiquidSegmentedSelector(
    options: List<LiquidSegmentOption>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 48.dp,
    fontSp: Float = 12f,
) = CialloSegmentedSelector(options, selected, onSelect, modifier, height, fontSp)
