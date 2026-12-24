package com.example.ui.help

import com.example.i18n.tr
import com.example.ui.components.PullOutVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.example.ui.theme.clickableRowFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.wenku.PaperCrystal

@Composable
fun FaqExpandableItem(
    question: String,
    answer: String,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("faq_item_${question.hashCode()}"),
        shape = PaperCrystal.Panel,
        color = colors.surfaceVariant.copy(alpha = 0.28f),
        border = BorderStroke(
            width = 0.5.dp,
            color = colors.outlineVariant.copy(alpha = 0.45f)
        )
    ) {
        Column(
            modifier = Modifier
                .clickableRowFeedback { expanded = !expanded }
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = question,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f)
                )
                com.example.ui.components.AnimatedChevron(
                    expanded = expanded,
                    contentDescription = if (expanded) tr("收起") else tr("展开"),
                    tint = colors.primary,
                    modifier = Modifier
                )
            }
            PullOutVisibility(
                visible = expanded) {
                Column {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = answer,
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                        lineHeight = 19.sp
                    )
                }
            }
        }
    }
}
