package com.example.ui.wenku

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Rich, non-lazy sheet content. One scroll owner on the phone, one per pane
 * once both panes can display at least a normal phone column. */
@Composable
internal fun SheetColumns(
    modifier: Modifier = Modifier,
    spacing: Dp = 12.dp,
    primary: @Composable ColumnScope.() -> Unit,
    secondary: @Composable ColumnScope.() -> Unit,
) {
    val first = rememberScrollState()
    val second = rememberScrollState()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        if (maxWidth >= 700.dp) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1f).verticalScroll(first),
                    verticalArrangement = Arrangement.spacedBy(spacing),
                    horizontalAlignment = Alignment.CenterHorizontally, content = primary)
                Column(Modifier.weight(1f).verticalScroll(second),
                    verticalArrangement = Arrangement.spacedBy(spacing),
                    horizontalAlignment = Alignment.CenterHorizontally, content = secondary)
            }
        } else {
            Column(Modifier.fillMaxWidth().verticalScroll(first),
                verticalArrangement = Arrangement.spacedBy(spacing),
                horizontalAlignment = Alignment.CenterHorizontally) {
                primary()
                secondary()
            }
        }
    }
}
