# Android 1.9.11 书源同步

在「书源管理 → 官方书源仓库」点「立即同步」。默认启动时后台检查，可在设置中关闭自动检查。同步不需要删除原书源、退出账号或重新导入收藏。失败时继续使用本地快照。

## 维护

修改 [书源仓库 main 分支的规则目录](https://github.com/roxycon-dev/Ciallo-Reader-Sources/tree/main/runtime-v5/sources)，详见[新增、下线和回退示例](https://github.com/roxycon-dev/Ciallo-Reader-Sources/tree/main/runtime-v5)。编译器按目录生成 `runtime-v5/catalog.json`，Android 读取 schema 4、engine 5 的稳定通道。不要手改生成文件。移除目录会保留暂停记录，重新添加时沿用 ID 和类型。回退时恢复旧规则并生成更高修订号。

- publicAdapter 提供匿名 HTTPS GET、HTML 搜索和详情、章节正文或图页、整书下载、分类、榜单、排序和分页。jsonList 支持 JSON 搜索或发现列表。详情和阅读用原有接口或同站网页。
- directory 可单独给旧源增加发现，沿用原来的详情和阅读入口。速读谷示例使用路径分页。
- nativeNovel、nativeComic 等字段由既有解析器消费。旧 Venera 源需要先有本地脚本，comicPayload 用于映射脚本输出。登录、签名、专有解码和未抽出的站点请求仍依赖原适配器。仓库的条目数量不代表各网站都能正常阅读。
- 新版同步只接受声明数据，不执行仓库下发的程序。旧版通道和调试预览相互独立。

## 验证

`RepositorySyncDeviceTest` 使用同一个安装包和同一份本地存储，模拟新增源、连接发现并翻页、打开详情与章节、修复旧站正文、拒绝错误选择器以及回退与停用。测试网页是固定样本。传入 `-e liveCatalog true` 可另行检查 GitHub 线上目录下载和解析。测试包内的 catalog-v5.json 是回归样本，不作为生产更新通道。
