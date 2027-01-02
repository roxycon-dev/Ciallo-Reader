# assets

- `issue23-page.avif` 是 FFmpeg testsrc 生成的 1069×1500 AVIF 测试图，用于验证大图转码、封面和章节解码。
- `issue23/` 供 `OnlineAvifDeviceTest` 按 [Issue #23 的九章复测顺序](https://github.com/roxycon-dev/Ciallo-Reader/issues/23#issuecomment-8273098771) 走 HTTP、缓存和在线阅读器。测试图片仅打入 androidTest APK。

## 九章 AVIF 样本

| 章节 | 尺寸 | Alpha | 离线样本来源 |
| --- | --- | --- | --- |
| 1 | 640×480 | 无 | FFmpeg testsrc，YUV444 |
| 2、7 | 128×128、2048×2048 | 有 | [Plum blossom](https://github.com/link-u/avif-sample-images#plum-blossom---test-images-for-alpha-planes)，Ryo Hirafuji（@ledyba-z），[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)。原文件 `plum-blossom-{small,large}.profile0.8bpc.yuv420.alpha-full.avif`，仅改文件名，保留旧版编码器的分离属性表。 |
| 3、4、5 | 800×1066、800×1067、1069×1500 | 有 | FFmpeg testsrc，YUV420 和独立灰度 Alpha 平面，依次包含全透明、半透明和不透明区域 |
| 6 | 800×1067 | 无 | FFmpeg testsrc，YUV420 |
| 8、9 | 1203×800、1204×799 | 无 | [Fox Parade](https://github.com/link-u/avif-sample-images#fox-parade---odd-dimensions-images)，Kaede Fujisaki（@ledyba），[CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)。原文件 `fox.profile0.8bpc.yuv420.{odd-width,odd-height}.avif`，仅改文件名。 |

## 使用原始图源复测

默认测试用 MockWebServer 提供以上样本，不访问公网。联网模式校验[原 JS 附件](https://github.com/user-attachments/files/37070028/avif-demo.js)的 SHA-256 后，通过导入源查作品、取目录、取每章图片及请求头，访问 Cloudinary 和 jsDelivr，逐章验证缓存与屏幕像素。联网模式下第 3 至 5 章原图大部分像素透明，黑色背景上只能看到少量粉色区域。

在仓库根目录的 PowerShell 执行以下命令，使用一台已解锁的测试设备。x86_64 模拟器构建需加 `-PincludeX86`。

```powershell
.\gradlew.bat :app:installDebug :app:installDebugAndroidTest
$pkg = "com.aistudio.novelreader.kxmpzq.debug"
$demo = Join-Path $env:TEMP "avif-demo.js"
curl.exe -fL https://github.com/user-attachments/files/37070028/avif-demo.js -o $demo
if ((Get-FileHash -Algorithm SHA256 $demo).Hash -ne "152bfe6462c60231fce74d70f84be6e1909653439fd478b3f8f50c783511106c") { throw "Unexpected JS attachment" }
adb push $demo /data/local/tmp/avif-demo.js
adb shell run-as $pkg mkdir -p files/issue23
adb shell run-as $pkg cp /data/local/tmp/avif-demo.js files/issue23/avif-demo.js
adb shell am instrument -w -e issue23Live true -e issue23Screenshots true -e class com.example.library.OnlineAvifDeviceTest "$pkg.test/androidx.test.runner.AndroidJUnitRunner"
```

`issue23Screenshots` 可选，开启后在调试应用的 `cache/issue23-1.png` 至 `cache/issue23-9.png` 保存屏幕截图。去掉 `-e issue23Live true` 即可用回环样本复测，无需下载或推送 JS。

路径：`app/src/androidTest/assets/`。

## 用途

`app/src/androidTest/assets` 专用目录；文件按当前功能模块组织，移动或改名时同步更新本目录说明。

## 内容
- `pufei-layout/`
- `pufei-supplier/`
- `source-audit/`
- `README.md`

## 维护提示

记录回归输入和边界；模拟器或单次网络样本不能泛化为所有设备和源站。
