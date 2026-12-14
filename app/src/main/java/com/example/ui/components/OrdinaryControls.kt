package com.example.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OrdinarySegmentedSelector(options: List<LiquidSegmentOption>, selected: Int,
    onSelect: (Int) -> Unit, modifier: Modifier, height: Dp, fontSp: Float) {
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth().height(height)) {
        options.forEachIndexed { index, option ->
            SegmentedButton(selected = selected == option.id, onClick = { if (selected != option.id) onSelect(option.id) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size), icon = {}) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(com.example.i18n.tr(option.label), fontSize = fontSp.sp, maxLines = 1)
                    if (option.favorite) Text("♥", fontSize = fontSp.sp)
                    if (option.badge > 0) Text(option.badge.toString(), fontSize = fontSp.sp)
                }
            }
        }
    }
}
