package com.example.ui.pixiv

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.ui.components.GlassCard
import com.example.ui.components.PullOutBottomSheet
import com.example.ui.components.PullOutIconButton
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.crystalRim
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

private const val DayMillis = 86_400_000L
private val IsoDate = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

private fun isoFormatter(zone: String = "UTC") = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
    timeZone = TimeZone.getTimeZone(zone)
    isLenient = false
}

private fun dateMillis(value: String): Long? =
    if (!IsoDate.matches(value)) null else runCatching { isoFormatter().parse(value)?.time }.getOrNull()

private fun utcDate(millis: Long): String = isoFormatter().format(java.util.Date(millis))

internal fun pixivRankingMode(feedId: String?): String? = when (feedId) {
    "px:rank:day" -> "day"
    "px:rank:week" -> "week"
    "px:rank:month" -> "month"
    "px:rank:original" -> "week_original"
    "px:rank:rookie" -> "week_rookie"
    "px:rank:male" -> "day_male"
    "px:rank:female" -> "day_female"
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PixivRankingBar(date: String?, onDate: (String?) -> Unit, modifier: Modifier = Modifier) {
    val currentTokyoDate = isoFormatter("Asia/Tokyo").format(java.util.Date())
    val todayUtc = requireNotNull(dateMillis(currentTokyoDate))
    val minimumYear = 2007
    val maximumYear = currentTokyoDate.take(4).toInt()
    val earliest = requireNotNull(dateMillis("2007-01-01"))
    val selected = date?.let(::dateMillis)?.coerceIn(earliest, todayUtc) ?: todayUtc
    var showCalendar by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val centerInteraction = remember { MutableInteractionSource() }

    GlassCard(
        modifier.fillMaxWidth().testTag("pixiv_rank_date"),
        shape = PaperCrystal.Pill,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PullOutIconButton(
                Icons.Outlined.ChevronLeft, tr("前一天"),
                onClick = { if (selected > earliest) onDate(utcDate(selected - DayMillis)) },
                enabled = selected > earliest,
            )
            Row(
                Modifier
                    .weight(1f)
                    .pixivSpringPress(centerInteraction, pressedScale = 0.96f)
                    .clickable(centerInteraction, null, role = Role.Button) { showCalendar = true }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    Icons.Outlined.CalendarMonth,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(16.dp).padding(end = 0.dp),
                )
                AnimatedContent(
                    targetState = date ?: tr("榜单日期"),
                    transitionSpec = { (fadeIn() + slideInVertically { it / 3 }) togetherWith (fadeOut() + slideOutVertically { -it / 3 }) },
                    label = "rankDateText",
                ) { shown ->
                    Text(
                        text = shown,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
            PullOutIconButton(
                Icons.Outlined.ChevronRight, tr("后一天"),
                onClick = { if (date != null && selected < todayUtc) onDate(utcDate(selected + DayMillis)) },
                enabled = date != null && selected < todayUtc,
            )
            if (date != null) {
                val latestInteraction = remember { MutableInteractionSource() }
                Text(
                    tr("最新"),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primary,
                    modifier = Modifier
                        .pixivSpringPress(latestInteraction, pressedScale = 0.94f)
                        .background(colors.primary.copy(alpha = 0.13f), PaperCrystal.Pill)
                        .border(0.5.dp, colors.primary.copy(alpha = 0.28f), PaperCrystal.Pill)
                        .clickable(latestInteraction, null, role = Role.Button) { onDate(null) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
    if (showCalendar) {
        val allowed = remember(earliest, todayUtc, minimumYear, maximumYear) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis in earliest..todayUtc
                override fun isSelectableYear(year: Int): Boolean = year in minimumYear..maximumYear
            }
        }
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = selected,
            yearRange = minimumYear..maximumYear,
            selectableDates = allowed,
        )
        PullOutBottomSheet(onDismissRequest = { showCalendar = false }, shape = PaperCrystal.Sheet) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 14.dp)) {
                DatePicker(
                    state = picker,
                    showModeToggle = false,
                    colors = DatePickerDefaults.colors(containerColor = Color.Transparent),
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    WenkuTextButton(tr("取消"), { showCalendar = false }, compact = true)
                    WenkuTextButton(
                        tr("确定"),
                        {
                            picker.selectedDateMillis?.takeIf { it in earliest..todayUtc }?.let { onDate(utcDate(it)) }
                            showCalendar = false
                        },
                        compact = true,
                        selected = true,
                    )
                }
            }
        }
    }
}
