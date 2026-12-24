package com.example.ui.help

import com.example.i18n.tr

import com.example.ui.components.PullOutBottomSheet
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpCenter
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.clickableWithFeedback
import com.example.ui.wenku.PaperCrystal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.example.ui.components.AppIconButton
import com.example.ui.components.AppToast

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryHelpBottomSheet(
    onDismissRequest: () -> Unit,
    onOpenSourceManager: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val colors = MaterialTheme.colorScheme

    PullOutBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState, wideMaxWidth = 840.dp,
        dragHandle = null,
        containerColor = colors.surface,
        modifier = modifier
            .fillMaxHeight(0.9f)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("library_help_bottom_sheet"),
        shape = PaperCrystal.Floating
    ) {
        val close = com.example.ui.components.paperDismiss {}
        val openSourceManager = com.example.ui.components.paperOpen(onOpenSourceManager)
        Column(Modifier.fillMaxSize()) {
            // 顶部标题栏
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.HelpCenter,
                            contentDescription = tr("帮助中心"),
                            tint = colors.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = tr("书库使用手册"),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp,
                            color = colors.onSurface
                        )
                    }
                    AppIconButton(
                        icon = Icons.Default.Close,
                        contentDescription = tr("关闭帮助"),
                        onClick = close,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.testTag("close_help_bottom_sheet_button")
                    )
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant.copy(alpha = 0.45f))

            com.example.ui.wenku.SheetColumns(
                modifier = Modifier.weight(1f).padding(16.dp),
                spacing = 16.dp,
                primary = {
                    // 1. 快速上手
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HelpSectionHeader(title = tr("1. 快速上手"))
                        FlowStepItem(
                            stepNumber = "1",
                            title = tr("选择书源"),
                            desc = tr("顶部切换小说或漫画源；聚合模式并行搜索已启用书源。")
                        )
                        FlowStepItem(
                            stepNumber = "2",
                            title = tr("搜索图书"),
                            desc = tr("输入书名或作者检索，点搜索框可快速复用历史词。")
                        )
                        FlowStepItem(
                            stepNumber = "3",
                            title = tr("下载与阅读"),
                            desc = tr("小说直接后台下载到书架；漫画进入章节页在线看或缓存。")
                        )
                        FlowStepItem(
                            stepNumber = "4",
                            title = tr("离线阅读"),
                            desc = tr("下载完成自动归入书架，无网也能顺畅阅读。")
                        )
                    }

                    // 2. 搜索与搜索历史
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HelpSectionHeader(title = tr("2. 搜索与历史"))
                        TextDetailCard(
                            text = tr("空搜索框显示最近 10 条记录。聚合搜索先返回先展示，单源异常不阻塞其他源。")
                        )
                    }

                    // 3. 下载与进度
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HelpSectionHeader(title = tr("3. 下载与进度"))
                        TextDetailCard(
                            text = tr("右上角下载入口可查看进度与速度，支持断点续传；部分源需先登录。")
                        )
                    }

                    // 4. 书源管理
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HelpSectionHeader(title = tr("4. 书源管理"))
                        TextDetailCard(
                            text = tr("支持启停、更新远端书源及导入自定义脚本/JSON 源，兼容 Legado 与 Venera 规则。")
                        )
                    }

                    // 5. 漫画阅读
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HelpSectionHeader(title = tr("5. 漫画阅读"))
                        TextDetailCard(
                            text = tr("支持单页、滚动、仿真翻页与书签；详情页可查看标签与神回。")
                        )
                    }
                },
                secondary = {
                    // 6. 常见问题
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HelpSectionHeader(title = tr("6. 常见问题"))

                        FaqExpandableItem(
                            question = tr("为什么搜索没有结果？"),
                            answer = tr("确认书源已启用且网络正常，可尝试切换聚合模式或更换关键词。")
                        )

                        FaqExpandableItem(
                            question = tr("下载后书架没有书？"),
                            answer = tr("下载完成后需短暂解析；漫画需在章节页下载章节才会进入书架。")
                        )

                        FaqExpandableItem(
                            question = tr("远端书源未显示？"),
                            answer = tr("在书源管理中拉取或更新远端书源，完成后返回书库即可选择。")
                        )

                        FaqExpandableItem(
                            question = tr("自定义 JSON 源搜不到？"),
                            answer = tr("核对 listSelector 与 detailUrl 是否匹配站点 HTML，推荐 @css: 规则。")
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // 快捷操作
                    HelpSectionHeader(title = tr("快捷操作"))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(PaperCrystal.Control)
                                .clickableWithFeedback {
                                    openSourceManager()
                                }
                                .testTag("shortcut_open_source_manager"),
                            color = colors.primary.copy(alpha = 0.09f),
                            border = BorderStroke(0.5.dp, colors.primary.copy(alpha = 0.24f)),
                            shape = PaperCrystal.Control
                        ) {
                            Text(
                                text = tr("打开书源管理"),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                color = colors.primary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp)
                            )
                        }

                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(PaperCrystal.Control)
                                .clickableWithFeedback {
                                    AppToast.makeText(context, tr("已复制 JSON 示例模板到剪贴板"), Toast.LENGTH_SHORT).show()
                                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                    val clip = android.content.ClipData.newPlainText("JSON_Template", """{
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
    }""")
                                    clipboard.setPrimaryClip(clip)
                                }
                                .testTag("shortcut_copy_template"),
                            color = colors.surfaceVariant.copy(alpha = 0.4f),
                            border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.45f)),
                            shape = PaperCrystal.Control
                        ) {
                            Text(
                                text = tr("复制 JSON 模板"),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                color = colors.onSurface,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp)
                            )
                        }
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(PaperCrystal.Control)
                            .clickableWithFeedback {
                                // 真正的下载临时文件在 filesDir/downloads/*.tmp；只清 30 分钟前的旧文件，
                                // 避免误伤进行中/暂停待续传的下载；磁盘 IO 放后台线程
                                scope.launch {
                                    val msg = withContext(Dispatchers.IO) {
                                        val dlDir = File(context.filesDir, "downloads")
                                        val cutoff = System.currentTimeMillis() - 30 * 60_000L
                                        val stale = dlDir.listFiles { f -> f.isFile && f.name.endsWith(".tmp") && f.lastModified() < cutoff }?.toList() ?: emptyList()
                                        stale.forEach { runCatching { it.delete() } }
                                        if (stale.isNotEmpty()) "已清除 ${stale.size} 个下载临时文件" else tr("没有可清理的下载临时文件")
                                    }
                                    AppToast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                            .testTag("shortcut_clear_cache"),
                        color = colors.error.copy(alpha = 0.08f),
                        border = BorderStroke(0.5.dp, colors.error.copy(alpha = 0.24f)),
                        shape = PaperCrystal.Control
                    ) {
                        Text(
                            text = tr("清除下载临时文件"),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            color = colors.error,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // 版本信息
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = tr("Ciallo Reader · 书库引擎"),
                            fontSize = 11.sp,
                            color = colors.onSurfaceVariant.copy(alpha = 0.65f),
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = tr("Legado Rule · Venera JS"),
                            fontSize = 10.sp,
                            color = colors.onSurfaceVariant.copy(alpha = 0.45f)
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                    }
                },
            )
        }
    }
}
