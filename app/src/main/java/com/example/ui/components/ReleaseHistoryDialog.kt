package com.example.ui.components

import com.example.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuIconButton
import com.example.ui.wenku.WenkuSectionHeader
import com.example.ui.wenku.WenkuSheetDialog
import com.example.ui.wenku.WenkuTextButton

internal data class ReleaseSummary(val version: String, val date: String, val summary: String)
internal val releaseHistory = listOf(
    ReleaseSummary("2.0.8.5", "01-02", "紧急修复 2.0.8.4 启动时闪退的问题。请直接覆盖安装，无需卸载或清除数据。"),
    ReleaseSummary("2.0.8.4", "01-02", "修复 TXT 目录误识别。长按书架中的 TXT，点更多可重新识别目录，保留阅读进度、书签和划线。改善部分设备的 AVIF 漫画显示，修复 Android 7 阅读器闪退。"),
    ReleaseSummary("2.0.8.3", "01-01", "优化小说与漫画存放位置及迁移界面，书架和下载管理新增小说与漫画打开文件夹入口，支持手动重命名书籍。"),
    ReleaseSummary("2.0.8.2", "01-01", "小说和漫画阅读器支持跟随系统深浅色；支持自定义存放目录、勾选或全选迁移、查看进度和失败重试；已下载漫画新增打开文件夹入口。发现页按书源陆续显示聚合结果，并改进分区切换与 Pixiv 小说发现。"),
    ReleaseSummary("2.0.8.1", "12-31", "修复备份/恢复与导入后重进丢失书籍、书架白屏卡死（防止误删同名真书、ImportJournal 同事务提交与隔离保护、孤儿清理保护回退资源、自动备份防空轮转、SAF 先写后删、恢复后状态刷新与分类回退、3D 书架动画恢复、启动维护延后）；大幅提速多文件批量导入并消除卡顿（有界并行预拷贝/预解析流水线、ImportDraft 锁外解析与 100 章批量入库、ImportIndex 增量查重、批量期间暂停书架重排与 80ms 进度节流）；修复番茄书评接口（reading.snssdk.com，配套 fanqie 3.0.4）并为划线页签新增本章与跨章一键「定位」按钮。"),
    ReleaseSummary("2.0.8", "12-31", "修复书源同步被镜像缓存卡在旧版本（manifest 追加防缓存参数与 Pragma: no-cache、重排低 TTL 镜像优先级、同版本时有界并发探测后续镜像自动发现新 revision）；修复番茄小说（公开聚合）无章评章节返回 comments: null 导致的报错（同步更新 FanqieGateway 与热更新书源 fanqie 3.0.3 / 2026.12.31.03）。"),
    ReleaseSummary("2.0.7", "12-31", "修复番茄小说（公开聚合）评论接口（切换至无签名 UGC 接口并补齐段评与章评）；修复小说评论「本句」与「本段」重复；强化热门划线定位（WeRead 1000 条/子章节聚合/8 段跨段/脚注忽略/高阈值模糊与分区展示）；重构「切换评论源」弹窗（常显移除、偏移说明、结果确认与一键查看评论）；修复漫评重复源栏与繁体搜索回退（含 Bangumi）。"),
    ReleaseSummary("2.0.6", "12-31", "修复 JM / E-Hentai / PicACG 漫画封面不显示（补齐 PicACG 301 图床与 JM 动态 CDN 路由、新增严格校验的 ehgt.org 无 SNI 缩略图直连）；重构独立单源漫画评论面板（移除聚合）；全面升级小说评论书籍匹配引擎（繁简多查询、副标题/作者/续作识别、容错目录指纹、跨源搜索与置信度徽章）。"),
    ReleaseSummary("2.0.5", "12-31", "全量评论源修复与聚合段评/章评/书评/划线全适配（热门排序、出处徽章、划线人数显示门槛）；新增目录快速滚动条、深色模式跟随系统及 DOC/RTF/ODT/UMD/PDB/ZIP 等本地多格式电子书导入。"),
    ReleaseSummary("2.0.4", "12-30", "修复 2.0.3 正式版点开小说立即闪退的问题（拆分阅读页评论弹层与提示副作用，规避 R8 字节码寄存器溢出导致的 VerifyError）。"),
    ReleaseSummary("2.0.3", "12-30", "小说与漫画支持多源段评、章评和书评聚合，可切换或筛选来源。跨源段评按原文与段序校准，评论与划线独立计数。微信读书保留三行引用卡和想法登录入口，游客可直接看其他来源的段评及微信读书、豆瓣书评。"),
    ReleaseSummary("2.0.2", "12-30", "全面重构小说与漫画评论体验：修复起点内置登录直达官方阅文登录页并支持第三方 Cookie 自动识别；升级纯绘制层微信读书风热力分级虚线下划线、永不消失的 5 级段评气泡与热门段热力边条，翻页与滚动模式均可直接点击划线句子查看段评；修复微信读书跨章文本锚定、起点双阶段热门句提纯、轻小说文库双域名容灾、腾讯动漫全讨论读取；新增爱丽丝书屋、Novelia、ComicK、漫蛙吧、绅士漫画原生评论及纵横、17K、AniList、Kitsu 等共 12 个跨源评论源（含 12 源实网探针与熔断保护）"),
    ReleaseSummary("2.0.1", "12-30", "修复无 VPN 直连环境下部分小说与漫画书源连接失败问题，完善全局网络策略、DNS 与代理回退机制"),
    ReleaseSummary("2.0.0", "12-29", "新增全栈小说与漫画多源评论系统（专属小说评论设置页、微信读书/起点/豆瓣内置登录、段评气泡与评论抽屉）、电子书音量键翻页、句级听书迷你栏与外部文件导入"),
    ReleaseSummary("1.10.5", "12-27", "新增 Pixiv 小说原生书源，支持爱丽丝书屋与 EPUB 章节内嵌插图与 SVG 渲染，修复阅读器进度跳转、搜索与 Pixiv 缓存问题"),
    ReleaseSummary("1.10.4", "12-26", "重构漫画章节过渡与完结反馈页：视觉重心移至偏中上、移除多余卡片与按钮，点击/滑动完全沿用用户个人翻页与触控分区设置"),
    ReleaseSummary("1.10.3", "12-26", "修复本地 Venera JS 源大尺寸 AVIF 无法显示（#23），修复听书清后台进度丢失并新增句级位置高亮与断点续听，漫画全阅读模式新增 Roxy 章节过渡与完结反馈页（可开关），修复 Pixiv 收藏不显示成年人作品并新增已关注画师列表"),
    ReleaseSummary("1.10.2", "12-25", "修复 E-Hentai 多页画廊打不开在线阅读器与图片重试，修复 MYCOMIC 直连 QUIC 协议头冲突与章节解析，修复哔哩漫画被误判登录、桌面端拦截与验证后搜索失效"),
    ReleaseSummary("1.10.1", "12-25", "修复 E-Hentai 书源、发现页单书源封面缺失、左侧按钮偶发点不了与下拉刷新失效，新增后台/熄屏下载与更新保活，书源仓库版本号改用日期.序号格式"),
    ReleaseSummary("1.10.0", "12-24", "修复小说翻页跳闪（#21、#22），新增 WebDAV 云同步与云端完整备份、首次启动书源同步横幅，全书源改为远端仓库拉取，PaperCrystal 视觉统一"),
    ReleaseSummary("1.9.15", "12-23", "爱丽丝书屋线路支持资源仓库热更新，自动从 alicesw.net 发布页发现新地址，并新增节点管理与自定义线路"),
    ReleaseSummary("1.9.14.1", "12-20", "将 Pixiv 同款 Cloudflare QUIC/HTTP3 直连移植至 PicACG、E-Hentai、nhentai、漫小肆、comick、H-Comic、19漫画、MYCOMIC 与扑飞，修复 comick 短词与网页误判；全面重做 Pixiv UI、纸晶交互与弹簧动效"),
    ReleaseSummary("1.9.14", "12-20", "Pixiv 升级 PixEz 级瀑布流画廊、作品直达页、动图播放、独立画师主页、真实收藏/关注/评论/相关作品、原图保存到相册；通用直连路由层与 v6/direct-routes.json 热更新同步"),
    ReleaseSummary("1.9.13.2", "12-20", "修复拷贝轻小说有目录但正文为空、无法在线阅读与下载；Pixiv 直连改用 Cronet QUIC/HTTP3"),
    ReleaseSummary("1.9.13.1", "12-20", "番茄书源改为可热更新 JS 书源，正文走签名通道无乱码；Pixiv 免代理直连"),
    ReleaseSummary("1.9.13", "12-19", "新增 Pixiv 原生书源（画师/作品 ID、推荐榜单、关注更新、热门标签），修正双页单页落位，加固登录与更新校验"),
    ReleaseSummary("1.9.12", "12-19", "书源规则同步补全国内镜像回退；新增忽略此版本与自定义天数免打扰更新提醒"),
    ReleaseSummary("1.9.11.7", "12-19", "修复爱下电子书 403 拦截，恢复搜索、发现、目录与正文阅读"),
    ReleaseSummary("1.9.11.6", "12-19", "修复 Z-Library 登录与已登录搜索详情链路，补全 503/513 原站入口提示"),
    ReleaseSummary("1.9.11.5", "12-19", "修复 SF 轻小说和 Z-Library 搜索，改进速读谷和爱下电子书的结果提示"),
    ReleaseSummary("1.9.11.4", "12-19", "修复聚合发现的状态筛选和日期窗口，补齐原站推荐与榜单"),
    ReleaseSummary("1.7.8.1", "12-17", "修复发现布局、跨段选词和逐页书签，优化批注与阅读设置"),
    ReleaseSummary("1.7.8", "12-17", "升级小说排版、纸张护眼和 3D 精装书架"),
    ReleaseSummary("1.7.7.1", "12-16", "优化换封面动效，修复裁剪返回与收藏选图"),
    ReleaseSummary("1.7.7", "12-16", "书架和收藏支持自定义封面、2D/3D 预览与备份"),
    ReleaseSummary("1.7.6", "12-16", "修复 ECDICT 等大型 StarDict 离线词典导入失败"),
    ReleaseSummary("1.7.5", "12-16", "修复书库小说搜索卡片、离线词典导入和横屏布局"),
    ReleaseSummary("1.7.4", "12-15", "平板与折叠屏适配、漫画源与离线阅读修复、纯净模式启动修正"),
    ReleaseSummary("1.7.3.1", "12-14", "修复滑块跟手、封面退场与小说翻页闪帧"),
    ReleaseSummary("1.7.3", "12-14", "发现画报、书库聚合轨、设置调校与晶体交互升级"),
    ReleaseSummary("1.7.2.1", "12-14", "区分搜索与词典图标，选段设置移至阅读器"),
    ReleaseSummary("1.7.2", "12-14", "长按正文选段、长按空白缩页与触发时长设置"),
    ReleaseSummary("1.7.1", "12-12", "小说目录多选、单章下载与补下缺章"),
    ReleaseSummary("1.7.0", "12-12", "在线阅读器、小说目录搜索与换源"),
    ReleaseSummary("1.6.4", "11-13", "修复一些已知bug"),
    ReleaseSummary("1.6.3", "11-12", "英文界面补齐 · 分类与统计文案 · 仓库清理"),
    ReleaseSummary("1.6.2", "11-12", "3D 书架单时间轴 · 黑封面修复 · 可覆盖安装的正式签名"),
    ReleaseSummary("1.6.1", "11-10", "平板排版 · 旋转重排 · 启动检查更新 · 镜像下载"),
    ReleaseSummary("1.6.0", "11-10", "Wenku8 UI · 平板布局 · 漫画预加载数量 · Roxy 动画"),
    ReleaseSummary("1.5.16", "11-07", "EPUB 连续插图修复 · 保留插图原始尺寸"),
    ReleaseSummary("1.5.15", "11-06", "Alice's Library · 自动备份"),
    ReleaseSummary("1.5.5", "10-26", "恢复原正式版包名与固定签名 · 覆盖升级修正"),
    ReleaseSummary("1.5.4", "10-26", "动效分档 · 启动异常保护与诊断导出"),
    ReleaseSummary("1.5.2", "10-26", "动效计算与缓冲复用 · 折叠分页保持 · 成人源固定启用"),
    ReleaseSummary("1.5.1", "10-23", "平板性能优化 · 滚动与章节复用 · 缓存预算"),
    ReleaseSummary("1.5.0", "10-21", "移除内置阅读指南 · 书架多选不再触发抽纸"),
    ReleaseSummary("1.4.18", "10-21", "小说多源推荐更新榜单 · 原站分类精准适配 · 卡片参数排版修复"),
    ReleaseSummary("1.4.17", "10-21", "小说与漫画独立发现 · 完整页面统一抽纸 · 阅读设置退出优化"),
    ReleaseSummary("1.4.16", "10-21", "按钮直达完整界面 · 弹层交接统一 · 抽纸平稳落定"),
    ReleaseSummary("1.4.15", "10-21", "轻量柔性抽纸 · 修复底栏跳动 · 移除弹层角落白光"),
    ReleaseSummary("1.4.14", "10-21", "快速滚动与连续点击稳定性修复 · 抽纸简化为统一轻量过渡"),
    ReleaseSummary("1.4.13", "10-21", "毛玻璃抽纸稳定性与性能打磨 · 滑动条触控修复"),
    ReleaseSummary("1.4.12", "10-21", "抽纸加速 · 弹层生命周期修复"),
    ReleaseSummary("1.4.11", "10-20", "原尺寸触控分区与滑动校准 · 统一纸面动效与液体玻璃滑条 · 书源修复"),
    ReleaseSummary("1.4.10", "10-19", "新增书阁小说源 · 完整目录、在线文字与 EPUB 下载"),
    ReleaseSummary("1.4.9", "10-19", "小说插图引用与下载修复 · 失效节点恢复"),
    ReleaseSummary("1.4.7", "10-18", "新增免登录漫画源 · 源站动态分类与筛选"),
    ReleaseSummary("1.4.6", "10-18", "互传合并书籍去重 · 原文件缺失与漫画路径识别"),
    ReleaseSummary("1.4.5", "10-18", "附近连接建组与角色修复 · 独立直连握手"),
    ReleaseSummary("1.4.4", "10-18", "互传毛玻璃界面统一 · 连接与 TLS 握手修复"),
    ReleaseSummary("1.4.3", "10-18", "设备互传与便携备份 · 卡片流转动效 · 精简文案"),
    ReleaseSummary("1.4.2", "10-17", "顶部留白压缩 · 发现榜单与状态分类联动"),
    ReleaseSummary("1.4.1", "10-15", "禁漫连接与线路恢复 · 移除热议 · 更新目录补齐"),
    ReleaseSummary("1.4.0", "10-15", "发现聚合与状态筛选 · Hitomi 与爱漫画修复"),
    ReleaseSummary("1.3.11", "10-15", "发现筛选与列表重构 · 分类窗口 · 栏目缓存"),
    ReleaseSummary("1.3.10", "10-14", "发现收藏与刷新 · 原站排序 · 元数据补全"),
    ReleaseSummary("1.3.9", "10-14", "发现设置与分类 · 共用顶栏 · 渐进加载"),
    ReleaseSummary("1.3.8", "10-14", "发现板块 · 爱漫画与 MYCOMIC 阅读链路"),
    ReleaseSummary("1.3.7", "10-13", "发布签名 · 书源响应与线路容错"),
    ReleaseSummary("1.3.6", "10-12", "完整增强 · GPU 加速"),
    ReleaseSummary("1.3.5", "10-12", "极速增强 · 后续预生成"),
    ReleaseSummary("1.3.4", "10-12", "漫画增强提速"),
    ReleaseSummary("1.3.3", "10-12", "增强加速 · 设置卡片统一"),
    ReleaseSummary("1.3.2", "10-12", "漫画增强 · 精确续读 · 极简渲染"),
    ReleaseSummary("1.3.1", "10-11", "动效与玻璃 · 导航修复"),
    ReleaseSummary("1.3.0", "10-09", "增强翻页无空白"),
    ReleaseSummary("1.2.9", "10-09", "增强细线与小字"),
    ReleaseSummary("1.2.8", "10-09", "画质增强重构"),
    ReleaseSummary("1.2.7", "10-07", "翻页与导航修复"),
    ReleaseSummary("1.2.6", "10-07", "分享与原归档"),
    ReleaseSummary("1.2.5", "10-07", "阅读体验与翻译"),
    ReleaseSummary("1.2.4", "10-06", "章节顺序修复"),
    ReleaseSummary("1.2.3", "10-05", "神回封面 · 应用更新"),
    ReleaseSummary("1.2.2", "10-05", "多语言搜索"),
    ReleaseSummary("1.2.1", "10-05", "书源与界面修复"),
    ReleaseSummary("1.2.0", "10-03", "小说与漫画阅读升级"),
    ReleaseSummary("1.1.5", "10-02", "聚合搜索 · 连续搜索"),
    ReleaseSummary("1.1.0", "09-24", "书源与键盘交互"),
    ReleaseSummary("1.0.7", "09-21", "界面适配 · 安装包瘦身"),
    ReleaseSummary("1.0.6", "09-08", "串珠翻页 · 漫画加载"),
    ReleaseSummary("1.0.5", "09-05", "漫画阅读 · 整页翻译"),
    ReleaseSummary("1.0.1", "08-29", "在线小说 · 聚合搜索"),
    ReleaseSummary("1.0.0", "08-28", "首次发布"),
)

/** Uses the common animated entrance/exit and follows reduced motion/minimal rendering. */
@Composable
internal fun ReleaseHistoryDialog(onDismiss: () -> Unit) {
    WenkuSheetDialog(onDismissRequest = onDismiss) {
        val close = LocalOverlayClose.current
        Column(
            Modifier.fillMaxWidth().heightIn(max = 520.dp).padding(horizontal = 20.dp).testTag("release-history"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("更新目录"), style = MaterialTheme.typography.titleMedium)
                    Text("SYSTEM / RELEASES", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                WenkuIconButton(Icons.Default.Close, "关闭更新目录", onClick = { close {} })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(tr("已安装版本"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    BuildConfig.VERSION_NAME,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), PaperCrystal.Pill)
                        .border(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.26f), PaperCrystal.Pill)
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
            WenkuSectionHeader("01", "RELEASE NOTES", tr("版本记录"))
            LazyColumn(
                Modifier.weight(1f, fill = false).fillMaxWidth().testTag("release-history-list"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(releaseHistory, key = { _, it -> it.version }) { index, release ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (release.version == BuildConfig.VERSION_NAME) tr("当前版本") else release.version,
                                fontWeight = FontWeight.SemiBold,
                                color = if (release.version == BuildConfig.VERSION_NAME) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(release.date, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(tr(release.summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (index < releaseHistory.lastIndex) {
                            HorizontalDivider(
                                Modifier.padding(top = 8.dp),
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )
                        }
                    }
                }
            }
            WenkuTextButton(tr("关闭"), { close {} }, Modifier.fillMaxWidth().padding(bottom = 6.dp))
        }
    }
}
