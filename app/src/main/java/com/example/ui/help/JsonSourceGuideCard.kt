package com.example.ui.help

import com.example.i18n.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.PaperCrystal

@Composable
fun JsonSourceGuideCard(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = PaperCrystal.Panel,
        color = colors.surfaceVariant.copy(alpha = 0.28f),
        border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = tr("JSON 书源规则"),
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                color = colors.primary
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = tr("兼容 Legado 社区规则，通过选择器描述搜索、目录与图片规则："),
                fontSize = 13.sp,
                color = colors.onSurfaceVariant,
                lineHeight = 18.sp
            )

            Spacer(modifier = Modifier.height(12.dp))

            // JSON Code block
            Text(
                text = tr("示例模板："),
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = colors.onSurface
            )
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(PaperCrystal.Small)
                    .background(Color(0xFF181816))
                    .padding(12.dp)
            ) {
                Text(
                    text = """{
  "id": "example_comic",
  "name": "示例漫画源",
  "baseUrl": "https://example.com",
  "htmlSearch": {
    "url": "/search?q={keyword}",
    "listSelector": "@css:ul.list li.item",
    "title": "@css:a.book-name@text",
    "author": "@css:span.author@text",
    "cover": "@css:img.cover@data-src",
    "detailUrl": "@css:a.book-name@href"
  },
  "htmlChapters": {
    "url": "{id}",
    "listSelector": "@css:ul.chapters li",
    "name": "@css:a@text",
    "href": "@css:a@href"
  },
  "htmlContent": {
    "url": "{chapterUrl}",
    "imageSelector": "@css:div.reader img@data-src"
  }
}""",
                    fontFamily = AppFonts.Monospace,
                    fontSize = 11.sp,
                    color = Color(0xFFE4E0D8),
                    lineHeight = 16.sp
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Table Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(PaperCrystal.Small)
                    .background(colors.primary.copy(alpha = 0.08f))
                    .padding(8.dp)
            ) {
                Text(tr("字段"), fontWeight = FontWeight.SemiBold, fontSize = 12.sp, modifier = Modifier.weight(1.2f), color = colors.primary)
                Text(tr("说明"), fontWeight = FontWeight.SemiBold, fontSize = 12.sp, modifier = Modifier.weight(2.8f), color = colors.primary)
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.primary.copy(alpha = 0.25f))

            val fields = listOf(
                "id" to com.example.i18n.tr("唯一英文标识"),
                "name" to com.example.i18n.tr("列表显示名称"),
                "baseUrl" to com.example.i18n.tr("主站域名"),
                "htmlSearch.url" to com.example.i18n.tr("搜索地址（{keyword}/{page}）"),
                "htmlSearch.listSelector" to com.example.i18n.tr("结果列表规则（支持 @css:）"),
                "htmlChapters.url" to com.example.i18n.tr("目录地址（{id} 为详情链接）"),
                "htmlContent.imageSelector" to com.example.i18n.tr("图片规则（@src/@data-src/JSONPath）")
            )

            fields.forEachIndexed { index, (field, desc) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = field,
                        fontFamily = AppFonts.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1.2f)
                    )
                    Text(
                        text = desc,
                        fontSize = 11.sp,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(2.8f)
                    )
                }
                if (index < fields.lastIndex) {
                    HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = 0.35f))
                }
            }
        }
    }
}
