# 糖果阅读更新库

`:updater` 是纯 Java Android Library，最低 API 23。它使用系统控件、前台服务和 `PackageInstaller`。运行时不需要外部依赖。用 `gradlew.bat :updater:assembleRelease` 可单独生成 AAR。

## 发版清单

1. 确定版本名和比上一版更大的 `versionCode`。同一批的包名、签名证书、版本名和版本码必须一致。正式版和测试版共享递增序列。例如 `1.1.0-beta.1` 用 3，`1.1.0` 用 4。
2. 在仓库根目录用 PowerShell 构建。全功能版需要项目规定的 NDK、CMake、中文识别模型和翻译模型，见[主项目构建说明](../README.md)。缓存齐全后可加 `-Offline`。

   ```powershell
   .\tools\build-update-apks.ps1 -Version 1.0.1 -VersionCode 2
   ```

3. 从 `app/build/updates/1.0.1-2/unsigned/` 取出三个文件，使用原有正式发布密钥签名，将签名结果存入单独的目录。以下示例使用 `signed/`。不要覆盖发布密钥，不要上传未签名包或调试包。
4. **完成签名后**再运行下列命令。工具使用 Android SDK 的 `aapt` 和 `apksigner`，核对版本和包内标识，验证签名并检查本批证书的一致性。它不持有旧版证书，请在发布前另行比对上一版证书指纹。

   ```powershell
   python tools/update_index.py v1.0.1 signed/candyreader.apk signed/candyreader_adblock_arm64.apk signed/candyreader_all_arm64.apk --output signed/updates.json
   ```

   可加 `--notes 文件名` 读取 UTF-8 发布说明。文件名与标签区分大小写。清单只包含包的元数据、SHA-256 和对应 GitHub 下载地址。
5. 创建同名标签的 GitHub Release 草稿。将三个签名 APK 和 `updates.json` 一起上传，核对文件名、摘要和签名后再发布。正式版应设为 Latest。预览版勾选 Pre-release，使用带 `-alpha.1`、`-beta.1` 或 `-rc.1` 的标签。工具不会上传文件、创建标签或发布。
6. 用上一版同签名安装包检查升级。分别测试三个版本都保持原功能，检查切换、拒绝安装、重试和非 ARM64 设备。不要用调试包测试正式签名的覆盖安装。

| APK | 编译功能 | 设备 |
|---|---|---|
| `candyreader.apk` | 青春版，Java 广告过滤 | 通用 |
| `candyreader_adblock_arm64.apk` | 原生广告过滤 | arm64-v8a |
| `candyreader_all_arm64.apk` | 原生广告过滤、中文 OCR、离线翻译 | arm64-v8a |

单独构建可用 `-PreaderVersion=1.0.1 -PreaderVersionCode=2` 指定版本，`-PupdateAbi=arm64` 限定架构。另支持 `arm32`、`x86`、`x86_64`、`universal`。通用包省略架构后缀。其他功能组合会生成独立标识，例如 `adblock_chineseocr`。功能标识取自编译开关，关闭应用内的广告过滤不会改变它。

## 运行规则

- `App.onCreate` 调用 `Updater.init`，传入项目路径、文件前缀、编译标识、已安装版本名和打开发布页的回调。初始化没有网络请求。`Updater.auto` 用于启动检查，`check` 和 `choose` 由用户点击触发。
- 三个联网开关默认关闭。启用启动检查后，每个渠道成功检查后至少间隔 24 小时。失败时下次启动可重试，遇到限流会等待 GitHub 指定的重试时间。跳过某个标签只影响自动提示。
- 正式渠道查 `/releases/latest`。测试渠道在最近 20 条记录里选择版本号最高的可用正式版或预览版。忽略草稿和无法识别的标签。不会自动降级。
- 备用源只在开关打开且主接口出错时读取同仓库 `releases/latest/download/updates.json`。默认清单对应最新正式版。如需同时提供预览版，将两个清单对象组成 JSON 数组附在最新正式版。GitHub 下载域名整体不可用时，备用源也可能不可用。
- 先按功能版本过滤，再按设备 ABI 偏好排序，最后尝试同功能的通用包。只接受当前项目、当前标签下的精确文件名，要求有效大小和 SHA-256。缺包时可查看发布页或手动切换。安装其他功能版本后，后续更新自动跟随新版本。
- 用户点击后才下载。进度显示在应用和系统通知中。通知权限关闭时可通过手动检查回到任务。暂停或断网后可续传，取消会丢弃当前下载。进程重启后重新检查并点下载可以复用同摘要的缓存，清除缓存后需要重下。
- 下载完成会检查摘要、包名、证书、调试标记、版本、功能和架构。安装前再次校验。只有用户确认后才提交系统安装。缓存文件只保留最近一个下载，Android 也可回收缓存。

## 回归检查

- [x] 用 6 种附件排列检验选包，覆盖缺包、重复文件、架构优先级、预览版顺序、限流和断点续传。
- [x] 在测试机使用本地模拟响应检验手动检查、跳过、功能切换、APK 拒绝及同签名包验证。
- [ ] 每次正式发布后，用真实 GitHub Release 和同签名旧版完成系统安装及重启验证。

```powershell
.\gradlew.bat :updater:testDebugUnitTest :updater:lintDebug :app:testDebugUnitTest :app:assembleDebug
```

设备测试沿用主项目的 `tools/devtest.sh com.rc.updater.UpdateScreenTest`。它会清空专用测试机上的应用数据。若要测试同签名下载，在启动测试前将同签名、ARM64 的 `1.0.1` 广告增强调试包放到测试应用的 `cache/adblock-debug.apk`，宿主使用 `1.0.0` 青春调试版。这种运行方式需在清空数据后自行启动指定的 instrumentation。

## 设计参考

| 项目 | 参考内容 |
|---|---|
| [XUpdate](https://github.com/xuexiangjys/XUpdate/tree/c726ae0) | 分开检查、解析、提示和安装 |
| [UpdateLib](https://github.com/miaoqidong/UpdateLib/tree/b01c8e2) | 限流时间和备用清单 |
| [github-updater-android](https://github.com/lwtor/github-updater-android/tree/f7bb556) | 后台进度和 HTTP Range 续传 |
| [android-cv-automation-library](https://github.com/steve1316/android-cv-automation-library/tree/12b993d) | ABI 顺序和文件名匹配 |

这些项目只作设计参考。更新库没有复制它们的源码，也不依赖它们的二进制包。
