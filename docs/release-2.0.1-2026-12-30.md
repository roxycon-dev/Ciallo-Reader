# Ciallo Reader 2.0.1（328）更新说明 · 2026-12-30

本版本为紧急修复版，彻底解决**开 VPN 正常、关闭 VPN 后所有小说源与漫画源全部连接失败**的问题。由于全部根因均位于 Android 客户端网络层，无法仅通过更新书源仓库解决，故发布 **2.0.1**。

## 修复内容

### 1. 动态代理 / DNS / 认证策略（不再固化启动快照）
- `GlobalNetworkPolicy.apply()` 移除构建 `OkHttpClient` 时静态写入的 `proxy(...)`（避免屏蔽 `proxySelector`），统一挂接实时 `dynamicProxySelector()`、`dynamicProxyAuthenticator()` 与 `NetworkDns.dynamicDns()`，同时在 `DownloadWorker`、`ZLibraryCoverLoader`、`ZLibraryHttpClient` 中移除静态 `SystemProxyResolver` 绑定。
- 无论是开着 VPN 启动再关掉，还是在「网络工具箱」中动态切换代理模式/DoH/IPv4，已创建的客户端都会立即生效，无需重启应用。
- 显式配置的 `HTTP` / `SOCKS5` 代理严格仅走用户指定代理，不回退直连；`dynamicProxyAuthenticator()` 阻止重复 407 认证死循环。

### 2. 监听网络与 VPN 切换，自动清理连接池并重建 Cronet
- `GlobalNetworkPolicy.initialize()` 通过 `ConnectivityManager.registerDefaultNetworkCallback`（API 24+）监听网络变更、VPN 状态切换与链路代理/DNS 变更。
- 触发 `onNetworkChanged()` 时自动递增 `networkEpoch()`、清空 DNS / 代理 / 死代理冷却缓存、驱逐 `SharedHttpTransport` 与 `NetworkDns` DoH 连接池，并重置 `DirectCronetTransport` 与 `JsMessageHandler` 的 Cronet 实例（旧实例延迟 30s 关闭）。

### 3. 阻止残留 JVM 代理泄漏 & 失效系统代理自动直连回退
- Android 23+ 下 `SystemProxyResolver` 在 `ConnectivityManager.defaultProxy == null` 时直接返回 `null`，不再回退至可能残留旧代理地址的 `ProxySelector.getDefault()`。
- `ProxyMode.SYSTEM` 下 `dynamicProxySelector()` 返回 `[proxy, Proxy.NO_PROXY]`，并在 `connectFailed()` 与 `JsSourceProxy.failoverClient()` 代理失败回退直连成功时将失效系统代理加入 15s 冷却：冷却期内自动跳过失效代理并解锁 Cronet QUIC 直连增强通道；网络切换时自动清除冷却。

### 4. 修复 AliDNS JSON 端点与 DoH / Cronet 回退
- `DohProvider.ALI` 端点由 `https://dns.alidns.com/dns-query` 修正为 `https://dns.alidns.com/resolve`，修复 JSON 查询固定返回 HTTP 400 的问题。
- `NetworkDns` 的 DoH 返回空列表或抛出异常时自动回退至系统 DNS，避免全源 `UnknownHostException`；`bootstrapClient` 内置国内 DoH IPv4 引导地址与动态 `ProxySelector`。
- `SourceDns`、`JsSourceProxy` 与 `JsMessageHandler` 修复将 `Proxy.NO_PROXY` 误判为活动代理的问题；`JsSourceProxy.failoverClient()` 中直连回退改走独立 `directClient`；`JsMessageHandler.handleHttp()` 补齐 `GET`/`HEAD`（含二进制）及安全预发送 Cronet 错误向 OkHttp 的回退。

## 验证与产物信息

- **离线单元测试**：共 **128** 个定向用例通过（`failures=0, errors=0, skipped=4`，其中 3 个为按环境变量开关跳过的 `NoVpnLiveVerificationTest`），包括新增的 `GlobalNetworkPolicyDynamicTest`（6/6）、`DirectRouteTest`（11/11）、`PixivDnsTest`（3/3）、`NetworkErrorGuidanceTest`（9/9）、`UnifiedSourceRepoTest`（8/8，1 skipped）、`SourceCatalogSyncBehaviorTest`（10/10）、`PixivNetworkFailureTest`（4/4）、`SettingsServicesW6UiTest`（11/11）等。
- **无 VPN 直连实测（中国移动直连，无代理/无 TUN）**：
  - `NoVpnLiveVerificationTest`（Robolectric，`CIALLO_NO_VPN_LIVE=1`）：**3/3 通过**（`v6` 书源仓库拉取 rev 26 / 41 源 / 25 脚本 / 20 条直连路由；残留失效代理 `127.0.0.1:19999` 自动冷却并解锁 `DirectRouteInterceptor`；`ihuaben` 30、`sudugu` 35、`dingdian888` 1762、`wenku8_library` 24；AliDNS `/resolve`、DNSPod 与 Cloudflare 回退系统 DNS 全部正常）。
  - Android 35 模拟器真栈（`emulator-5554`，`http_proxy=:0`，Cronet + QuickJS）：`REPO_SYNC OK`、`DirectCronetTransport` 直连 Pixiv Cloudflare 边缘 **HTTP/3（`h3`）成功**；**6/6 小说源**（`ihuaben` 30、`sfacg` 28、`fanqie` 7、`sudugu` 35、`dingdian888` 1762、`wenku8_library` 24）与 **5/5 免验证漫画源**（`js_goda` 30、`js_pufei` 10、`js_copy_manga` 30、`js_mycomic` 30、`js_wnacg` 24）全部搜索成功（`js_bilimanga` 正常连通并返回站内验证提示）；AliDNS 与 Cloudflare DoH 回退均正常解析。
- **正式包构建**：`:app:verifyReleaseSigning` 与 `:app:assembleRelease`（含 R8 混淆、资源收缩、Lint Vital 与固定证书签名校验）通过。
- **安装包**：`Ciallo-Reader-v2.0.1.apk`（`versionCode = 328`，大小 `36,650,790` 字节）
- **APK SHA-256**：`f8ce1acce8a0a85b201ecb4d6878bf1f216920d5ffc47f0393c628a15da1892b`
- **正式签名证书 SHA-256**：`3ee5fb4018a00457eb24cbbfc43e78967d24069b760a5d386d6c9454b3770794`（与 `signing/release-cert.sha256` 一致，可直接覆盖安装）
