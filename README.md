# OPPO Watch 2 工具箱（NativeSettings）

面向 OPPO Watch 2 / ColorOS Watch（主要在 OW20W3、Android 8.1 上验证）的非官方工具箱。项目已停止更新，按现状归档；不保证适用于其他固件或新系统。

## 功能与源码

源码位于 `src/main/`，包含原生设置入口、无线 ADB、应用管理及表盘等功能。具体实测记录、使用方式和历史变更见 [原项目文档](docs/README-legacy.md)。该历史文档覆盖多个版本，部分早期描述与当前源码不一致，请以当前 `AndroidManifest.xml` 和源码为准。

## 构建

需要 Windows PowerShell、JDK 17 与 Android SDK build-tools。运行：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1 -JdkHome "C:\path\to\jdk-17" -SdkRoot "C:\path\to\Android\Sdk" -VersionName "local"
```

默认生成调试签名并输出到 `dist/`。正式发布签名密钥未上传；不能使用本仓库重建可覆盖原正式版的 APK。仓库不包含历史构建文件、设备数据或签名密钥。

## 状态

这是源码归档，不提供维护承诺。安装、ADB 和系统设置操作可能影响设备状态，请先自行备份。
