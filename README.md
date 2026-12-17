# 棕榈工具箱 · OPPO Watch 2

面向 OPPO Watch 2 / ColorOS Watch 的第三方工具箱，主要在 OW20W3（Android 8.1）上开发和验证。**项目继续开发中**；上传仓库是为了保存源码、协作和建立可复现的发布流程，并非归档。

## 当前功能

- 原生系统设置入口与可启动页面浏览
- 无线 ADB 与设备管理工具
- AOD、表盘预览与跟随表盘相关功能
- 应用管理、通知及设备状态相关工具

功能受固件、权限及设备状态影响。当前代码为长期迭代的历史工程，不承诺所有功能在每台设备上可用。具体实现以 [`src/main`](src/main) 为准。

## 下载与版本

从 [Releases](https://github.com/LittleNineTails/oppo-watch2-toolbox/releases) 下载 APK。现存历史 APK 的文件名、大小及 SHA-256 见 [版本清单](docs/release-inventory.csv)。历史构建将分批补发；未发布在 Releases 的文件不应视为已验证的稳定版本。

现存最高历史版本为 **6.19.307**。本地源码已重新构建通过。已检查的 6.19.304 / .305 / .307 采用同一调试证书，**不是**本地保存的正式签名证书；不同签名不能覆盖安装。发布历史版本时使用原有 APK，不重新签名。详见[发布流程](docs/RELEASING.md)。

## 从源码构建

需要 Windows PowerShell、JDK 17 和 Android SDK（platform + build-tools）。

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1 `
  -JdkHome "C:\path\to\jdk-17" -SdkRoot "C:\path\to\Android\Sdk" `
  -VersionName "local" -VersionCode 1000
```

默认生成调试签名 APK 到 `dist/`。仓库不上传任何签名密钥；如需覆盖安装，必须使用与设备已安装版本相同的证书。

## 开发资料

- [旧会话研究主题（脱敏摘要）](docs/SESSION-SUMMARY.md)
- [原项目长篇文档及实测记录](docs/README-legacy.md)（跨版本，部分信息已过时）
- [历史版本清单](docs/release-inventory.csv)

## 下一步

1. 保持源码可构建，逐步补充自动验证和测试。
2. 按现存版本分批补发 Releases，并标注版本来源和校验值。
3. 以真机复测结果为依据修复 AOD、表盘和设备工具问题。

欢迎提交 Issue 和 PR。涉及设备日志、截图或配置时请先移除个人信息和凭据。

