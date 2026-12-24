package com.example.ui.pixiv

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.source.impl.PixivTrendingTag
import com.example.ui.components.pullOutClickable
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuSectionHeader
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.crystalRim

/** A small, bounded wall within the full-width header of the vertically scrolling feed. */
@Composable
internal fun PixivTrendingTagsGrid(
    tags: List<PixivTrendingTag>,
    onTag: (PixivTrendingTag) -> Unit,
    modifier: Modifier = Modifier,
) {
    val entries = tags.filter { it.name.isNotBlank() }.distinctBy { it.name }.take(30)
    if (entries.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val displayed = if (expanded) entries else entries.take(6)
    Column(
        modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow))
            .testTag("pixiv_trending_tags"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WenkuSectionHeader(
            "01",
            "PIXIV / TAGS",
            tr("热门标签"),
            trailing = if (entries.size > 6) {
                { WenkuTextButton(if (expanded) tr("收起") else tr("展开全部"), { expanded = !expanded }, compact = true) }
            } else null,
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cols = when {
                maxWidth >= 820.dp -> 6
                maxWidth >= 560.dp -> 4
                else -> 3
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                displayed.chunked(cols).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { tag ->
                            val shape = PaperCrystal.Panel
                            val interaction = remember { MutableInteractionSource() }
                            val secondary = tag.translatedName?.takeIf { it.isNotBlank() && it != tag.name }
                            Box(
                                Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .pixivSpringPress(interaction, pressedScale = 0.94f)
                                    .clip(shape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .crystalRim(shape, strength = 0.72f)
                                    .pullOutClickable(interaction, null, role = Role.Button, onClickLabel = tag.name) { onTag(tag) },
                            ) {
                                if (!tag.coverUrl.isNullOrBlank()) {
                                    PixivGalleryImage(tag.coverUrl, tag.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                }
                                Column(
                                    Modifier
                                        .align(Alignment.BottomStart)
                                        .fillMaxWidth()
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(Color.Transparent, Color(0x5A161411), Color(0xE6151310)),
                                            ),
                                        )
                                        .padding(start = 8.dp, end = 7.dp, top = 16.dp, bottom = 7.dp),
                                ) {
                                    Text(
                                        secondary ?: tag.name,
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (secondary != null) {
                                        Text(
                                            tag.name,
                                            color = Color.White.copy(alpha = 0.80f),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                        repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}
