# Ciallo Reader 1.6.16

版本 **1.6.16 / 279**（2026-12-05），支持 Android 7.0+ 的 ARM64 设备。

- 修复公开书源 EPUB 因少量分散的缺字标记被拒绝下载入库的问题。校验依据单章缺字密度，保留源站正文，并继续拦截密集乱码、缺章占位和损坏文件。
- 修复完整性校验拒绝内嵌位图和含空格的包内路径的问题。

## English

- Fixed downloads of otherwise readable EPUBs from public sources that were rejected because of a few isolated replacement characters. Validation now checks the density per chapter and preserves the source text.
- Fixed validation failures for embedded bitmap images and package paths containing spaces.

[GitHub Release 与安装包校验文件](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.16)
