# 实现原理与代码地图

本文把历史实验结论连接到当前源码。旧日志描述的是当时设备上的观察，不表示所有固件都相同。

## 原生设置边界

`MenuActivity` 是工具入口，`SettingsBrowserActivity` 枚举设置页面，`NativeSettingsActivity` 负责跳转。核心是显式 `ComponentName` Intent：目标 `com.android.settings` Activity 必须允许外部启动。未导出页面会被 Android 权限检查拒绝；桌面身份和快捷方式也不能普遍绕过这个边界。[早期逐项实测](../README-legacy.md#桌面模式与快捷方式通道真机验证②)记录了可启动与被拒的实例。

## 两种 ADB

`WifiAdbActivity` 管理用户入口，`WifiAdbEnabler` 操作系统 adbd 的设置，`LocalAdb` 与 `AdbKeyUtil` 处理本地 ADB 协议和认证。系统 adbd 的 TCP 端口由启动时读取的属性决定，修改属性后需重启 adbd；在 OPPO 固件上应用 UID 受 SELinux 约束。`MiniAdb` / `MiniAdbService` 提供应用内通道，只拥有应用权限，不能等同系统 shell。历史实测还记录了文件分片传输、前台服务及手动停止行为；见[原文](../README-legacy.md#v40v44-无线通道免电脑实测记录-2026-09-23)。

## 亮度链路

`AutoBrightService` 读取光照传感器，用亮度曲线、抗干扰与缓冲逻辑产生目标亮度；`CurveChartView` 提供曲线交互，`TuneActivity` 等页面承载参数。历史 6.19.5/6.19.6 的耗电修复说明：熄屏阶段采样和前台服务时序会直接影响续航，不能只凭亮屏功能测试判断安全。详见[开发日志](../development-log.md)。

## AOD 与表盘

`AodEngineService`、`AodOverlay`、`AodContentView` 管理显示生命周期及内容；`FacePlan`、`StyleBin`、`EngineRender` 负责素材、引擎结构与绘制。`WearState` 处理佩戴状态。历史调试表明素材格式、层级顺序、字体基线和防烧屏偏移都会影响视觉对齐；[AOD 修复记录](../development-log.md#aod-渲染)保存了已验证案例和未解决边界。

## 构建边界

`build.ps1` 使用 aapt2、javac、d8、zipalign、apksigner 构建；GitHub Actions 验证调试 APK 可以构建。签名密钥和历史 APK 不放进 Git 历史。发布时应核对 APK 内 `versionName`/`versionCode`、SHA-256 和签名证书，按[发布流程](../RELEASING.md)执行。
