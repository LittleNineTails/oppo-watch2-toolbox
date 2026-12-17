# 棕榈工具箱 · OPPO Watch 2 / ColorOS Watch

面向 OPPO Watch 2 的第三方 Android 工具箱。当前以 **OW20W3 / Android 8.1** 为主要研究设备；其他型号和固件兼容性尚需测试。项目**继续开发中，不是归档**。

> [下载历史 APK](https://github.com/LittleNineTails/oppo-watch2-toolbox/releases) · [安装与使用](docs/guides/getting-started.md) · [实现原理](docs/guides/architecture.md) · [开发日志](docs/development-log.md) · [提交问题](https://github.com/LittleNineTails/oppo-watch2-toolbox/issues)

## 先从这里开始

- **想安装和使用**：阅读[完整使用教程](docs/guides/getting-started.md)，再对照[应用内原始教程](docs/guides/in-app-tutorial.md)。
- **想理解实现**：阅读[代码地图](docs/guides/architecture.md)和[应用内实现原理](docs/guides/in-app-principles.md)。
- **想继续开发**：从[开发时间线](docs/development-log.md)、[应用内版本日志](docs/in-app-changelog.md)与[现状/待办](docs/STATUS.md)入手。
- **想核对历史 APK**：查[最近版本说明](docs/releases/README.md)和[文件哈希清单](docs/release-inventory.csv)。

## 能做什么

| 模块 | 当前源码入口 | 说明 |
|---|---|---|
| 原生设置 | `MenuActivity`、`SettingsBrowserActivity` | 浏览并启动固件允许外部打开的设置页面；受 `exported` 和固件限制。 |
| 无线 ADB | `WifiAdbActivity`、`MiniAdbService` | 本地 ADB 通道与相关控制；需按设备提示授权。 |
| AOD / 表盘 | `Aod*`、`FacePlan`、`EngineRender` | AOD 设置、预览、素材解析和跟随表盘等实验性功能。 |
| 设备工具 | `AppManagerActivity`、`AutoBrightActivity` 等 | 应用管理、亮度与其他设备工具。 |

以上是**源码中存在的功能入口**，不是对所有功能已在当前设备完成回归测试的声明。权限清单请以 [`AndroidManifest.xml`](src/main/AndroidManifest.xml) 为准，旧文档中的早期权限描述已不适用。

## 下载、安装与签名

[Releases](https://github.com/LittleNineTails/oppo-watch2-toolbox/releases) 已补发最后一组可核对的历史 APK，均标为预发布。当前最高版本为 **6.19.307**；[逐版文件信息与差异](docs/releases/README.md)及[419 个现存 APK 的 SHA-256 清单](docs/release-inventory.csv)可供核验。历史 APK 并未在当前环境重新真机测试。

已核对的最后一组版本采用相同**调试证书**（SHA-256 `DE12E5C3027D1532F22ABDA8ED19A0C57E6366569F391FCCBF51681C47A34305`），与本地正式证书不同。**不同证书的同包名 APK 无法覆盖安装**；升级前请备份数据，不要盲目卸载。

## 从源码构建

需要 Windows PowerShell、JDK 17 和 Android SDK platform/build-tools：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1 `
  -JdkHome "C:\path\to\jdk-17" -SdkRoot "C:\path\to\Android\Sdk" `
  -VersionName "local" -VersionCode 1000
```

调试 APK 输出到 `dist/`。GitHub Actions 的 [Build APK](https://github.com/LittleNineTails/oppo-watch2-toolbox/actions/workflows/build.yml) 已成功验证构建并保存 CI 工件；CI 不持有发布密钥，也不自动把构建包标为稳定版。详细说明见[发布流程](docs/RELEASING.md)。

## 文档导航

- [安装与使用教程](docs/guides/getting-started.md)：安装、设置入口、无线 ADB、亮度与 AOD 的使用路径。
- [实现原理与代码地图](docs/guides/architecture.md)：功能边界、关键类与历史设计依据。
- [开发日志导读](docs/development-log.md)：按时间和模块追溯开发过程。
- [应用内逐版日志](docs/in-app-changelog.md)：直接提取应用内记录的版本说明，覆盖其所记载的开发阶段。
- [应用内使用教程](docs/guides/in-app-tutorial.md)与[应用内实现原理](docs/guides/in-app-principles.md)：保存产品内原始文字，再由上方的新文档校对和解释。
- [AOD 渲染修复原始记录](docs/CHANGELOG-AOD.md)：实验、回归与已知缺口。
- [最后一组历史版本说明](docs/releases/README.md)：APK 核验及逐版证据。

## 参与开发

- [项目现状和优先待办](docs/STATUS.md)
- [脱敏旧会话研究主题](docs/SESSION-SUMMARY.md)
- [原项目实测及历史文档](docs/README-legacy.md)（跨版本，部分内容过时）

建议先提交可复现的单点问题，再配合真机日志修复。提交日志、截图、备份或配置时务必移除个人信息、设备标识和凭据。
