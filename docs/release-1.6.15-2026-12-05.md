# Ciallo Reader 1.6.15

版本 **1.6.15 / 278**（2026-12-05），支持 Android 7.0+ 的 ARM64 设备。

- **设置页（#16）**：移除列表末尾多余的留白，最后一项仍会避开底部导航。
- **书架隐私**：从书架或设置移除分类的密码锁，均须重新验证当前 PIN。删除受保护的分类前，须先验证 PIN 并移除保护。

## 验证

- 19 项定向回归测试通过。安装包已验证签名、版本号和 16 KiB 对齐，与 1.6.14（277）满足覆盖安装条件；未做真机覆盖安装测试。

## English

- Fixed excess space below the last item in Settings (#16) while keeping it clear of bottom navigation.
- Removing a shelf category lock now requires the current PIN in both Shelf and Settings, even if the category is temporarily unlocked. Protected categories must have their lock removed before deletion.

[GitHub Release：APK 与 SHA-256 校验文件](https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.6.15)
