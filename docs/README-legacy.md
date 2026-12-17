# NativeSettings —— OPPO Watch 2 等设备“原生设置直开”APK

针对把系统设置魔改、原生页面被藏起来的设备（如 OPPO Watch 2 / ColorOS Watch，Android 8.1）：
点一下图标，就用**显式组件 Intent** 打开 `com.android.settings` 里可被第三方启动的页面。
OW20W3（Android 8.1）实测：默认直达「开发者选项」，菜单里另有多个已验证入口。

- 不申请任何权限、无后台、无网络请求
- minSdk 24 / targetSdk 28，直接兼容 Android 8.1 手表

## 交付物
| 文件 | 说明 |
|---|---|
| `dist/NativeSettings-3.2.apk` | 可安装的成品 APK（最新；含无线 ADB） |
| `src/main/java/...` | 源码（Java，4 个类） |
| `src/main/res/...` | 资源（中英文案、图标） |
| `build.ps1` | 免 Gradle 一键打包脚本 |
| `tools/make_icons.ps1` | 图标生成脚本（Windows 自带 .NET 即可） |

## 安装
```powershell
adb install -r "<项目目录>\dist\NativeSettings-2.3.apk"
```
或在手表上直接打开 apk 安装。装好后第三方桌面里会出现两个图标：

- **原生设置**：点一下直接进（依次尝试：开发者选项 → 网络和互联网(原生) → 系统设置首页，哪个成功进哪个）
- **设置入口**：菜单：开发者选项（直开） / 网络和互联网（原生） / WLAN（原生） / 系统设置首页 / 关于手表 / **浏览全部页面**

## 工作原理
1. 魔改的只是入口/桌面层，`com.android.settings` 本体仍在设备里，多数页面仍可被第三方显式启动。
2. Android 8.1 上带 `intent-filter` 且未显式 `exported=false` 的活动默认可被外部启动；
   本机 286 个活动中有 77 个属于此类（详见下方实测表）。
3. 本应用只做一件事：`new Intent().setComponent(new ComponentName("com.android.settings", "类名"))` → `startActivity`。

## 真机验证结果（OW20W3 / Android 8.1，实测）
✅ 可被第三方应用直接打开（已逐条实测）：

| 功能 | 活动 |
|---|---|
| 开发者选项（含 USB 调试开关） | `com.android.settings.heytap.others.development.DevelopmentSettingsActivity` |
| 网络和互联网（AOSP 页） | `com.android.settings.Settings$NetworkDashboardActivity` |
| WLAN（AOSP 页） | `com.android.settings.Settings$WifiSettingsActivity` |
| 系统设置首页 | `com.android.settings.heytap.SettingsMainActivity` |
| 关于手表 | `com.android.settings.heytap.others.aboutwatch.AboutWatchActivity` |
| 蓝牙 | `com.android.settings.heytap.network.bluetooth.BluetoothSettingsActivity` |

⛔ 被固件锁死（`exported=false`，任何第三方应用、甚至 adb shell 都会被拒绝）：
`Settings$NightDisplaySettingsActivity`、`Settings$DisplaySettingsActivity`、
`Settings$DevelopmentSettingsActivity`（AOSP 原生开发者选项）等。
整包 286 个活动里只有 77 个能被外部启动——具体清单可在 App 的「浏览全部页面」里查看（未导出的标「受限」）。

## 遇到“已阻止（活动未导出）”
说明该页面在固件里被显式设为 `exported=false`（被锁死）。
实测这类页面第三方应用和 adb shell 都会被系统拒绝（`SecurityException: ... not exported from uid 1000`），换其它入口即可：
1. 优先用 App 菜单里的已验证入口（开发者选项等都在）；
2. 或在「浏览全部页面」里找同类页面（未导出的会标「受限」）。

## 桌面模式与「快捷方式」通道（真机验证②）
App 自带 HOME 支持，可被设为默认桌面（此时「设置入口」菜单即桌面）：
```powershell
adb shell cmd package set-home-activity com.watch.nativesettings/.MenuActivity   # 设为桌面
adb shell cmd package set-home-activity com.heytap.wearable.launcher/.Launcher   # 恢复原桌面
```
实测结论（OW20W3）：
1. 「必须默认桌面」这个前提**成立**：非桌面身份调用快捷方式 API 直接被拒
   （`SecurityException: Caller can't access shortcut information`）；设为默认桌面后，
   钉扎（`requestPinShortcut=true`，且被本 App 自动接受）与启动都放行。
2. 但该通道**不能绕过固件锁**：钉扎指向 `Settings$NightDisplaySettingsActivity` 的快捷方式成功后
   （dumpsys 可见 `Pinned: nsx_night`），启动仍被拒
   （`ActivityNotFoundException: Shortcut could not be started`）。
3. 对照组：同一通道钉扎并启动指向「开发者选项」（未锁死）的快捷方式 → **成功打开**。
4. 本固件《设置》只发布 3 个静态快捷方式（WLAN / 流量使用情况 / 电池），**没有「夜间模式」**。

→ 结论：在这台固件上，“默认桌面 + 夜间模式快捷方式 → 打开锁死页面”走不通；
能打开的最全集合仍是上文实测的 77 个入口（本 App 已覆盖主要入口）。

调试钩子（可复现以上全部实验）：
```powershell
adb shell am start -n com.watch.nativesettings/.MenuActivity --es run_night 1
adb shell am start -n com.watch.nativesettings/.MenuActivity --es run_pin 1
adb shell am start -n com.watch.nativesettings/.MenuActivity --es run_pin 1 --es pin_exported 1
adb shell am start -n com.watch.nativesettings/.MenuActivity --es run_launch_pinned 1
adb shell am start -n com.watch.nativesettings/.MenuActivity --es shortcut_id manifest-shortcut-wifi
```

## 桌面模式切换（v2.3 · 全手表端，免电脑）
菜单**顶部**的「桌面模式」按钮会自动显示当前状态，两个方向都不需要电脑：

| 方向 | 操作（全程在手表上完成） |
|---|---|
| 退出桌面模式 | 点顶部按钮「退出桌面模式」→ 系统弹出「选择主屏幕应用」→ 选「桌面」→「始终」 |
| 进入桌面模式 | 点「设为桌面（免电脑）」→ 在系统选择器里点选「原生设置」→（自动再次弹出）→ 点「始终」。共 2 次点击，全程免电脑 |
| 再次切换 | 重复以上任一方向即可；无需电脑、无需第三方桌面 |
| 更换打开的页面 | 桌面模式下点「重新选择页面」→ 在选择器里改选（推荐「夜间模式」），会覆盖旧选择 |

实测说明（OW20W3，2026-09-21）：
- 上述"进入"路径已全程实测走通：点选「设置入口」后默认桌面立即切换（`resolve-activity` 验证为 `com.watch.nativesettings/.MenuActivity`）。
- 列表项目顺序可能变化（选择器里「桌面」有时第一行、有时第二行），以屏幕显示为准。
- 备用方式：电脑脚本 `tools\set-home.cmd` / `restore-home.cmd`（仅在需要时使用）。
- 权限事实：应用可清除自己的桌面首选（无需权限），不能清除别家的（`SET_PREFERRED_APPLICATIONS`）——"退出"用清零自身 + 系统选择器实现。
- 全新安装引导：若还没有「原生设置（快捷方式）」也没有原生设置入口，可先用手表已有的任何方式（例如第三方桌面方法）切换一次到「设置入口」；此后即可完全靠本 App 免电脑切换。

## 原生设置快捷方式（v2.2 · 机制完全破解）
本项目复刻了社区方法（Square Home + 夜间模式快捷方式）的完整链路，且不依赖任何第三方桌面：

1. 《设置》内置「快捷方式选择器」（`android.intent.action.CREATE_SHORTCUT`，第三方可直接调起）；
2. 选中「夜间模式」后，返回的 Intent 里带一个 **PinItemRequest**（钉扎请求，extra 名 `android.content.pm.extra.PIN_ITEM_REQUEST`）；
3. **默认桌面应用**才能接受它 —— 本 App 会自动 accept，生成一条"归属《设置》"的钉扎快捷方式
   （id 形如 `component-shortcut-com.android.settings/.Settings$NightDisplaySettingsActivity`，本 App 会把 id 存入本机）；
4. 桌面身份用 `LauncherApps.startShortcut` 启动它 —— 启动由系统按《设置》自身身份放行，
   因此**能打开 exported=false 的锁死页面**。

→ 这就是"必须把应用设为默认桌面"的根本原因（接受钉扎 + 启动快捷方式都要求桌面身份；
   自建的快捷方式因归属本 App 而被导出检查拦截——此前四条通道实测全被拒，这是唯一直通车道）。

**实测链路（OW20W3）**：菜单点「原生设置（快捷方式）」→ 首次选择「夜间模式」→ 自动接受并打开
→ 直达原生 AOSP 设置首页（网络和互联网 / 已关联的设备 / 应用和通知 / 存储 / 安全性和位置 / 用户和帐号 / 无障碍 / 系统 / 关于手机）
→（已用"版本号 7 连击"开启开发者模式）→ 系统 → 开发者选项，完整 AOSP 开发者选项页。
之后每次点该按钮直接打开（无需再选，实测通过）。

依赖与实测：快捷方式“创建”（接受钉扎请求）需要当时为桌面模式；“启动”在非桌面状态下同样可用（清桌面缓存后重测通过）。

## 自己改入口 / 重新打包
1. 直开顺序：编辑 `src/main/java/com/watch/nativesettings/MainActivity.java` 的 `CHAIN` 数组；
   菜单按钮：`MenuActivity.java` 的 `wireMenu()`。
2. 重新打包（自动探测上层 `.toolchain\jdk-17` 与 `.toolchain\sdk`，也可用参数指定）：
```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File build.ps1
# 或： build.ps1 -JdkHome "C:\jdk17" -SdkRoot "C:\Android\Sdk"
```
3. 产物在 `dist\`。

## FAQ
- **为什么能打开设置里进不去的开发者选项？** 该活动本身在系统里且允许外部启动，只是入口被藏了；显式 Intent 可直达。被锁死的页面（如 `NightDisplaySettingsActivity`）则任何应用与 ADB 都进不去。
- **从原生页面按返回键为什么回桌面而不是上一级？** 设置页面运行在它自己的任务栈里，返回即退出；想继续逛别的页面，重新点“设置入口”即可。
- **个别页面点开闪退？** 个别活动依赖特定参数/账号状态，属正常；换「浏览全部页面」里其它入口。

---

## 无线 ADB（v3.1 / v3.2 · 一键启用，无需电脑）

菜单第二项「无线 ADB」→ 三个按钮：**一键启用** / **OPPO 工程模式页(#8020#)** / **恢复 USB 调试**。

### 原理（真机验证到的事实）
| 事实 | 验证方式 |
|---|---|
| adbd 只有在**启动时**读到属性 `service.adb.tcp.port` 才会监听 TCP | `setprop service.adb.tcp.port 6776` 之后不重启 adbd，端口不出现 |
| 该属性是**非持久**属性，重启即失效 | `persist.adb.tcp.port` 写不进（shell 被拒），`service.*` 重启丢失 |
| shell **可以**写 `service.adb.tcp.port` | `adb shell setprop …` 成功 |
| 改 `Settings.Global.ADB_ENABLED`（USB 调试开关）会让系统**重启 adbd** | 实测：置 0 时 USB/TCP 监听同时消失，置 1 后 adbd 重新启动（本 App 持 `WRITE_SECURE_SETTINGS`，可直接写这个开关） |
| 于是：**属性 + 重启 adbd = 无线 ADB** | PC 端 `adb tcpip 5555`、`adb connect 192.168.0.134:5555` = WIRELESS_OK |

### 一键启用做的事（每一步都写进页面下方的日志）
1. 读/写 `ADB_ENABLED`，保证 USB 调试是开的；
2. 依次尝试写 `service.adb.tcp.port = 5555`：`/system/bin/setprop` → `sh -c setprop` → 反射 `SystemProperties.set` → 若已有端口在监听，则用**应用自带的 ADB 客户端 + 自带 RSA 密钥**（`AdbKeyUtil`，127.0.0.1:5555 / :6776）以 shell 身份写（每次都回读属性验证）；
3. 没有监听（或监听端口≠属性）时，用「关→开 USB 调试」重启 adbd（写不了该开关时会跳过，避免“关得掉开不回来”）；
4. 轮询 127.0.0.1:5555 与 :6776，出现监听即成功，并用自带密钥做一次 `id` 自检；
5. 成功后页面顶部显示 **`adb connect <手表IP>:<端口>`**，并把「用户启用过」记入 SharedPreferences，配合 `BootReceiver` 在**每次开机后自动重放**（属性重启即失效，故需要自愈）。

### OPPO 工程模式通道（备选）
`*#8020#` 在 OPPO 工程模式里对应的就是官方无线 ADB 页 `com.oppo.engineermode.wireless.WifiAdbHelper`
（其 `WifiAdbHelperService.enableWifiAdb()` 用的是 **6776** 端口，字符串见 `adb` 反编译）。
本机实测：该包已被系统「保密策略」标记（`ActivityManager: ActivityInfo{…} is isInEncryptedAppList`），
从 shell/应用直接启动会被**静默拒绝**（不抛异常），点工程模式里的 `*#8020#` 也只会走到 `SecrecyServiceHelper.getAdbDecryptStatus=true` 后返回。
因此 App 里依次尝试：直接启动 → **经系统 `ResolverActivity`（system 进程）代为启动** → 指令广播 `com.oppo.engineermode.EngineerModeMain` + `*#8020#` → 打开工程模式首页手动点 `*#8020#`，
并把每一次的结果写进日志（用“是否离开本应用”判断是否真的打开了）。

### 电脑侧使用
```powershell
adb connect 192.168.0.134:5555      # 端口以 App 页面显示为准（OPPO 通道是 6776）
adb devices
```
首次连可能要在手表上点一次「允许 USB 调试」（按密钥授权，一次即可；与 USB 线用的是同一套授权）。

### 急救按钮
「恢复 USB 调试」只做一件事：把 `ADB_ENABLED` 写回 1。万一 USB 调试被关掉（示例：脚本里误执行 `settings put global adb_enabled 0`），
在手表上点这一下即可让 adbd/USB 调试回来。

### 验证脚本
```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools\verify-wifiadb.ps1 [-Ip 192.168.0.134]
```
自动完成：找设备 → 安装最新 APK → 补 `WRITE_SECURE_SETTINGS` → 打开无线 ADB 页并点「一键启用」→ 抓 `NsxWifiAdb` 日志 → PC 侧探测端口 → 截图存 `..\verify\`。

### 当前验证状态（务必看）
- ✅ 已验证：属性机制、adbd 重启机制、PC 端 `adb tcpip`/`adb connect`、应用 UI/logcat 正常。
- ⏳ 待验证（等设备恢复 ADB）：**应用自身**能否写进 `service.adb.tcp.port`（`/system/bin/setprop` / 反射 / 本机 ADB 通道三条路），以及 `ResolverActivity` 代启动 OPPO 页是否成功。
- ⚠️ 实验记录：验证 adbd 重启机制时用 PC 执行过 `settings put global adb_enabled 0`，当时设备立刻掉线、且后续 `… 1` 因设备不在线未执行 → **USB 调试处于关闭状态**，需要手表端点一次「一键启用 / 恢复 USB 调试」恢复（这也正是新增该按钮的原因）。


---

## v3.8 两种无线方式（2026-09-23 实测）

### 模式 A：真 adbd（原生体验）
1. 每次重启后插线一次 → PC 执行 `adb tcpip 5555` → 拔线；
2. 同一开机周期内，手表端「一键启用 / 修复」即可自助修复：App 用自有 RSA 密钥经本机 ADB 通道
   拿到真 `shell`（uid 2000），可 `setprop service.adb.tcp.port` 并重启 adbd。
3. 实测日志：`A/B/C setprop: rc=1（应用身份被 SELinux 拒绝）` → `D local adb shell(:5555): 5555`
   → `property = 5555 ✔`、`✔ local shell: uid=2000(shell) … context=u:r:shell:s0`。
   `service.*` 属性易失、`persist.adb.tcp.port` 仅 root 可写 ⇒ 每次重启需要插线一次。

### 模式 B：App 自带无线通道（不插线 / 不重启 / 不 root）
- 真 adbd 未监听时，应用自己 `bind(5555)` 并实现精简 ADB 服务端（MiniAdb）：接受 `adb connect`、
  `shell:`（以应用身份执行）、`tcp:`（`adb forward`）。
- 实测：`bind 5555 -> OK`；`adb connect 192.168.0.134:5555` → `device`；
  `adb shell "id"` → `uid=10102 … context=u:r:untrusted_app:s0`；`adb forward tcp:18000 tcp:5555` → PC 侧连通。
- 未支持：`adb push/pull`（sync 协议仍在调试：host 端 v1 STAT 失败即 FATAL、sync 消息走 WRTE 包裹、
  legacy shell 无 stdin 半关闭）——计划用 App 内文件收发通道补齐；`adb install` 无权限（用模式 A）。
- 真 adbd 在监听时应用自动让位（同端口真 adbd 优先）。

### 已排除的路径（均在设备上验证）
| 路径 | 结果 |
|---|---|
| 应用身份 `setprop service.adb.tcp.port` | ❌ `shell_prop` 仅允许 shell/adbd/engineermode_app 写 |
| 官方 `*#8020#`（WifiAdbHelper） | ❌ 固件保密策略在 ActivityStarter 拦截（不看调用者） |
| 解密保密策略 | ❌ 需 OPPO RSA 签名；`/opporeserve` shell 都进不去 |
| `cmd engineer` 工程 shell | ❌ 仅 `-get v/wp/bcc/bl/ds`、`-set bcc/er`、`-reset bcc` |
| `com.android.shell` 终端组件 | ❌ 只有 bugreport 接收器 |
| `/dev/socket/adbd` 智能套接字 | ❌ `neverallow appdomain adbd_socket` |
| `persist.adb.tcp.port` | ❌ 未声明属性，仅 root 可写 |

---

## v4.0–v4.4 无线通道（免电脑）实测记录 2026-09-23

### 结论：不插线、不重启、不 root 的无线通道已经跑通（重启后自动恢复）
| 能力 | 状态 | 实测证据 |
|---|---|---|
| `adb connect 手表IP:5555` | ✅ | `192.168.0.134:5555  device` |
| `adb shell <cmd>`（App 身份） | ✅ | `uid=10102(u0_a102) … context=u:r:untrusted_app:s0` |
| `adb forward` | ✅ | `forward tcp:18000 tcp:5555` → PC 侧连通 |
| 文件 push / pull（二进制精确） | ✅ | 65 KB PNG：push 1.4 s；pull 回 MD5 完全一致 |
| 安装引导（推 APK → 手表点“安装”） | ✅ | `InstallStart` 已拉起（FileProvider 生效） |
| logcat | ✅ | 一次性 `pm grant android.permission.READ_LOGS` 后可读系统日志 |
| **重启后通道自动恢复** | ✅ | `adb reboot` → 25 s USB 回；日志 `boot: mini adb started on 5555`；`Test-NetConnection 5555 = True` |
| 打开 App 即自动启动通道 | ✅ | v4.4 起 `MenuActivity` 内自动 `MiniAdbService.start()` |

### 为什么不能用现成的 `adb push/pull` 与 stdin（实测）
- host 端 v1 的 `STAT` 失败会直接 `LOG(FATAL)` 退出；sync 消息被 `WRTE` 包裹且 v2/`stat_v2` 需设备声明；
- 即使对**真 adbd**，用管道喂 stdin 也会截断（1 KB 只到 777 B、65 KB 只到 5 B）；
- ⇒ 文件传输改为「**base64 分片写入命令**」（`miniadb-put <路径> <偏移> <base64>`），完全走命令参数，速度约 45 KB/s，二进制精确。

### 为什么真 adbd 仍要一次插线
`service.adb.tcp.port` 在 SELinux 里是 `shell_prop`（仅 shell/adbd/engineermode_app 可写），官方 `*#8020#` 页被固件保密策略在 ActivityStarter 拦截（不看调用者），保密解密需 OPPO 的 RSA 私钥，`/opporeserve` 连 shell 都进不去 ⇒ 应用无法直接开真 adbd 的 TCP 端口。
**Root 也不可行**：engineer 服务的所有方法 `checkPermission()` 只放行 uid 1000/1001；`fastbootUnlock`/`disablePartionWriteProtect` 都要求 OPPO 的签名数据；bootloader 锁定、EDL 需签名 firehose。

### 工具
- `tools\adb-file.ps1 push|pull|ls|install|logcat|shell`（走 App 通道，免电脑）
- `tools\verify-wifiadb.ps1`（走真 adbd，安装+端到端验证）

---

## v4.6 行为收敛：开机提示 + 纯手动通道 + 不再打断电脑端连接（2026-09-23）

用户反馈 → 原因 → 本版处理：

| 反馈 | 原因 | v4.6 处理 |
|---|---|---|
| 「用电脑开好无线 ADB，过一会儿自己掉了」 | 打开应用 / 开机自愈会写 `Settings.Global.ADB_ENABLED`；写它会重启 adbd，电脑上那条已连好的无线 adb 随之断开 | 所有自动写入删除：`MenuActivity` 不再自愈、`BootReceiver` 不再跑修复流程、`WifiAdbEnabler.run()` 不再自动重启 adbd；只保留手动按钮「恢复 USB 调试 / 重启 adbd」 |
| 「应用程序也打不开了」 | 同上（adbd 重启 + 端口被抢的连锁反应） | 同上；并把真 adbd 的目标端口固定为 **6776**，避免和 App 通道的 5555 抢端口 |
| 「假无线 adb 不要失败自动启动、不要开机自启，浪费电；只有手动启用才启动，并且维持后台」 | 失败路径自动降级 + 开机无条件自启 + 前台服务常驻 | `run()` 失败不再启动通道；`BootReceiver` 仅在 `mini_adb_user=true` 时恢复；手动启用后 `START_STICKY` + 前台服务常驻（通知里可一键【停止通道】） |
| 「非桌面模式退出不要隐藏最近任务、也不要占后台」 | 旧版 `MenuActivity` 恒为 `excludeFromRecents=true`，且离开即拉回 | 桌面身份独立到 `activity-alias .HomeAlias`（只有它 `excludeFromRecents`）；普通入口就是一个普通应用 |
| 「最好有个提示消息，问用户是否一键启动 ADB」 | — | 开机提示通知（`MiniAdbService.postBootPrompt`：【立即启动】/【不再提示】）+ 打开应用时的同款对话框 |

### 相关实现
- `MiniAdbService.postBootPrompt(ctx)`：通知渠道 `nsx_prompt`（提示，DEFAULT）与 `nsx_mini_adb`（常驻，LOW）；
  通知按钮全部走 `NsxNotifyReceiver`（`exported=false`，只接收本应用自己发出的显式广播）。
- 用户意愿持久化（`nsx` SharedPreferences）：`mini_adb_user`（手动启用过 → 重启后自动恢复；点【停止通道】即取消）、
  `mini_adb_prompt_muted`（不再提示）。
- 「保持后台（电池白名单）」：先试 `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`（需 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 权限）；
  本机固件把该页设为未导出（实测 `SecurityException: not exported`），于是自动退到
  `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` → `ACTION_APPLICATION_DETAILS_SETTINGS`，实测会落到 OPPO 的「应用管理」页（可在这里关省电限制）。
- 桌面模式下的「离开即拉回 + 弹选择器」守护逻辑保持不变 —— 仅「以桌面身份运行」时生效。

## v4.7 「启动提示」关闭（2026-09-23）

用户反馈「问要不要一键启动无线 ADB」的提示不好用 → 全部关闭：

| 位置 | v4.7 行为 |
|---|---|
| 开机提示通知 | 不再发送（`BootReceiver` 仅当 `mini_adb_prompt_enabled=true` 时才发，默认 false） |
| 打开应用弹窗 | 不再弹出（`MenuActivity` 同一开关，默认 false；打开应用时顺手清掉历史遗留的提示通知） |
| 想用无线 ADB 时 | 唯一入口：「无线 ADB」页 →【无线通道（App 服务端）】（手动启动 → 前台服务常驻 → 重启自动恢复） |

通道本身逻辑不变（纯手动、常驻后台、重启自动恢复；通知里可【停止通道】）。

## v4.8 「关闭充电动画」开关（2026-09-23）

需求：充电时那块亮屏动画很烦，想有个能一键关掉的开关（一次授权、永久有效）。

**做法（真机逆向 HeySystemUI.apk 得到）**：充电动画由 SystemUI 的 `ChargeManager` 显示（窗口 `SysUI.Charging`），
它在显示前会检查 `Settings.Global` 的 `aging_test_systemui`：**等于 1 就直接 return**（日志 `startCharge return, aging test`）。
同一判定链上还有 `special top activity`（白名单存在 SystemUI 自己的 `rus_white_list` / 无法外部写入）与
`BaseChargeView.onClick` 的隐藏手势（相邻点击 ≤2s、累计 5 次同样永久关闭）。

| 项目 | 内容 |
|---|---|
| 应用入口 | 主界面按钮「关闭充电动画（充电不再亮屏）」/「开启充电动画（恢复默认）」（文案跟当前状态走） |
| 落地方式 | `Settings.Global.putInt(cr, "aging_test_systemui", 1)`（关）/ `0`（开） |
| 一次性授权 | `adb shell pm grant com.watch.nativesettings android.permission.WRITE_SECURE_SETTINGS`（永久有效，重装后需重来） |
| 实测 | 写入后：日志 `[ChargeManager]startCharge return, aging test`，熄屏+充电时屏幕**全黑**、`SysUI.Charging` 窗口数为 0；重启后设置仍在 |
| 副作用 | **无**。已核实：该键在固件里只有充电动画这一处判定读取（launcher / Settings / 设备管理 等 APK 搜不到）；关机对话框的「腕带」布局由**另一个**属性 `sys.oppo.aging_test` 控制，与本开关无关 |
| 恢复 | 再点一次按钮即可（写回 0） |

同时记入手势备选方案：在充电动画界面连点 5 下（相邻间隔 ≤2 秒）也能永久关闭动画 —— 与开关操作的是同一个系统开关。

## v4.9 充电动画独立成页（开关 + 一键授权 + 复制指令）（2026-09-23）

主界面入口「充电动画：已关闭 / 开启中（点此管理）」→ 独立页面 `ChargeActivity`：

| 元素 | 说明 |
|---|---|
| 状态区 | 充电动画（开/关）、写权限（已授权/未授权）、ADB 通道（真 adbd :端口 / 只有 App 通道 :端口 / 没有） |
| 开关 | 「关闭充电动画（充电不再亮屏）」⇄「开启充电动画（恢复默认）」= 写 `Settings.Global["aging_test_systemui"]` 1/0 |
| 一键授权 | 走应用自带 RSA 密钥的本机 ADB 客户端（`LocalAdb`）连到**真 adbd**（127.0.0.1:6776/5555，shell 身份）执行 `pm grant ...`（永久有效）。会用 `id` 先识别身份：`uid=2000` = 真 adbd 可授权；`u0_a101` = 本应用 App 通道，按钮会提示改用复制指令 |
| 复制 adb 指令 | 把 `adb shell pm grant com.watch.nativesettings android.permission.WRITE_SECURE_SETTINGS` 复制到剪贴板（无无线 ADB 时用），页面同时把指令原文按可选中文本展示 |

实测（OW20W3）：页面开关来回切换正常（`0 ⇄ 1`，日志 `已关闭/已恢复充电动画`）；无 ADB 时授权按钮给出说明、复制按钮弹出「已复制 adb 指令」并写入剪贴板。

## v5.0 改名「棕榈工具箱」+ 启动器式首页（2026-09-23）

应用名改为 **棕榈工具箱 / Palm Toolbox**（`app_name`），首页从按钮列表改成手表启动器风格的**板块网格**（圆角卡片 + 彩色图标 + 名称 + 说明，2×2 一屏放下）：

| 板块 | 点击 | 长按 |
|---|---|---|
| **原生设置**（蓝·齿轮） | 直接打开原生 AOSP 设置（有钉扎快捷方式就直开；没有则拉起《设置》的快捷方式选择器） | 进入「原生设置」面板 `NativeSettingsActivity`：打开原生设置 / 重新选择页面 / 开发者选项 / 网络和互联网 / WLAN / 系统设置首页 / 关于手表 / 浏览全部页面 / 设为桌面·退出桌面模式 |
| **无线ADB**（绿·WiFi） | 进入 `WifiAdbActivity`（一键启用 / 无线通道 / 授权 / 电池白名单…） | — |
| **充电动画**（橙·闪电） | 进入 `ChargeActivity`（开关 / 一键授权 / 复制指令）；板块小字实时显示「已关闭 · 点此恢复」或「开启中 · 点此关闭」 | — |
| **关于**（紫·i） | 进入 `AboutActivity`（教程 / 原理 / 更新日志 / 开发者） | — |

工程变化：
- 新增 `NativeLauncher`（打开原生设置 + 钉扎结果处理，首页与面板共用）、`NativeSettingsActivity` + `activity_native.xml`、重写 `MenuActivity`（只留首页板块 + 桌面模式守护逻辑）、新 `activity_menu.xml` 板块网格；
- 图标为本地生成的 PNG（`drawable-xxhdpi/ic_tile_*.png`）+ `drawable/tile_bg.xml`（圆角卡片，带按压态）；
- 桌面模式守护（离开即拉回 / 退出两步引导 / 返回键守卫 / 最近任务策略）原样保留；
- 左滑仍可直接进「关于」。

## v5.1 首页改左右滑动翻页（一屏 4 个）（2026-09-23）

- 首页从「一屏 4 个固定」改成 **横向翻页**：一屏正好 4 个板块（2×2），左右滑动翻页，底部圆点显示页码；松手/甩动都会吸附成整页（自研 `TilePager`，基于 `HorizontalScrollView`，不依赖兼容库）。
- **第 1 页**：原生设置（点击直开 / 长按面板）· 无线ADB · 充电动画 · 关于
- **第 2 页**：开发者选项 · 网络和互联网 · WLAN · 设置首页（点击直开对应原生页面）
- 实测（OW20W3）：左右滑动翻页正常、圆点跟随；点第 2 页「WLAN」→ 直接进入 `Settings$WifiSettingsActivity`；第 1 页「原生设置」直开 / 长按面板均正常。
- 实现要点：`TilePager.applyPageWidths()` 用 `post` + `onSizeChanged` 双保险把每页宽度设成屏幕宽；`ACTION_UP` 里按手势方向（左滑/右滑 > 1/4 屏）决定翻页并吸附，`fling()` 置空避免自由滚动破坏分页。

## v5.2 / v5.3 修「右滑看不到快捷卡片、只能重启恢复」（2026-09-23）

**用户现象**：手表上右滑看不到「快捷卡片」，重启一次才恢复。

**根因（真机复现)**
1. 快捷卡片 / 表盘都由**原装桌面** `com.heytap.wearable.launcher` 提供；本应用当桌面（桌面模式）时，系统主屏就是本应用 → 表盘和卡片根本不存在，而本应用又会「离开即拉回」+ 隐藏最近任务，容易被困住。
2. 更关键：本应用的「设为桌面 / 退出桌面模式」都经由系统**主屏幕选择器**。若在选择器里只点了「仅此一次」（或点候选应用后没再选「始终」），系统主屏幕会停在**未选定**状态：按 Home 弹选择框、原装桌面不再以主屏幕身份运行 → 表盘右滑的快捷卡片失效，**只有重启**（系统重新解析主屏幕）才恢复。实测复现：`cmd package resolve-activity -c android.intent.category.HOME` 返回 `android/com.android.internal.app.ResolverActivity`。

**处理（v5.2 + v5.3）**
| 措施 | 说明 |
|---|---|
| 桌面模式横幅 | 本应用当桌面时，首页顶部红条：「原装表盘和快捷卡片都不会显示 → 点这里退出」 |
| 建好快捷方式后自动退出 | `NativeLauncher` 在钉扎（授权）成功后 1.5s 自动引导退出桌面模式，不再长期占用桌面身份 |
| 最左页右滑兜底 | 桌面模式下在第 1 页继续右滑 ＝ 直接进入退出桌面模式流程 |
| 清掉自己的主屏幕记录 | `armExitAndShowPicker()` 里调用 `clearPackagePreferredActivities(getPackageName())`，减少「主屏幕未选定」 |
| 主屏幕未选定检测 | 首页横幅自动切换为「系统主屏幕未选定（按 Home 会弹选择框）→ 点这里重选：选「桌面」再点「始终」」，点击拉起选择器并 toast 指引 |

**实测**：复现未选定状态 → 打开应用出现提示条 → 点它 → 选「桌面」→ 点「始终」→ `resolve-activity` 恢复为 `com.heytap.wearable.launcher/.Launcher`、按 Home 直接回表盘；提示条随后自动消失。

## v6.0 自动亮度（无极）+ 设置板块（六种保活开关）（2026-09-24）

**自动亮度**（`AutoBrightActivity` + `AutoBrightService`）
- OPPO Watch 2 的亮度只有挡位；本功能用 `Sensor.TYPE_LIGHT` + 对数曲线映射成连续亮度，直接写 `Settings.System.SCREEN_BRIGHTNESS`（范围实测 1–255），接管前把系统自动亮度模式切到手动、关闭时切回自动。
- 省电：只在亮屏采样（200ms），熄屏注销传感器；变化 <1% 量程或距上次写入 <300ms 不写；不持 WakeLock；前台服务用 IMPORTANCE_MIN 通知。
- 观感：`基准偏移` 滑杆（-50%…+50%，占量程比例），拖动即时预览；另有 5% 量程的**亮度下限保护**，防止传感器异常时屏幕暗到看不见。
- 实测：开 → 服务 running（前台）/ 模式=0 / 亮度按映射写入（暗环境 0 lux → 下限 14）；偏移 +30% → 亮度 14 → 62；关 → 模式回到 1（系统自动亮度）。

**设置板块**（`SettingsActivity`，全部真·滑动开关 `SwitchView`）

| 开关 | 实现 |
|---|---|
| 前台服务保活 | `KeepAliveService`（常驻通知 + START_STICKY）；开机自启 + 进页面自愈 |
| 开机自启 | `setComponentEnabledSetting(BootReceiver, ENABLED/DISABLED)` |
| 隐藏最近任务卡片 | `AppTask.setExcludeFromRecents(true/false)` |
| 无障碍保活 | `NsxAccessibilityService`（不读内容，仅被系统绑定；开关跳系统无障碍页） |
| 设备管理器保活 | `NsxDeviceAdminReceiver`（空策略，激活/取消都在应用内） |
| 电池白名单 | `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` |

## v6.1 新 Logo + 板块标题栏（i 教程）+ 排版重做（2026-09-24）

- **新 Logo**：Material `home_repair_service`（工具箱）白色字形 + 蓝色渐变圆角方块，5 档密度 PNG 全部重生成。
- **每个板块加标题栏**：左侧板块名，右侧「ⓘ」按钮（整条标题栏可点）→ 弹出「本板块教程」；教程文案按板块写在 `help_*` 字符串里（原生设置 / 无线ADB / 自动亮度 / 设置 / 充电动画 / 蓝牙 / 关于）。
- **条目长按**：卡片行长按弹出该功能的说明（`info_*` 字符串），平时副标题只显示当前状态（如「当前：已关闭」）。
- **更新日志 / 教程 / 原理排版重做**（`InfoActivity`）：版本号渲染成蓝色小标签、每条之间自动加分隔线，`【小节】` 渲染成主题色小标题，`·` 行渲染成圆点条目。
- 首页调整：第 1 页 = 原生设置 / 无线ADB / 自动亮度 / 设置；第 2 页 = 充电动画 / 蓝牙名称 / 关于。

## v6.3 / v6.3.1 自动亮度：亮度缓冲 + 阳光屏 + 省电（2026-09-25）

**v6.3 新增两个开关**（自动亮度页面，状态卡实时显示状态）
| 开关 | 行为 |
|---|---|
| **亮度缓冲** | 细微变化慢慢过渡（≈1.5–3 s，80 ms/步、指数逼近）；大变化（如屋里→太阳下，阈值 15% 量程）快速切换（≈0.3–0.5 s，25 ms/步）。关掉则统一中速 |
| **阳光屏模式** | 环境光 ≥ 5000 lux 直接满亮（`maxBrightness`），**不受基准偏移影响**；回到普通光照自动回到曲线调节 |

**修掉的 bug**：熄屏广播偶尔收不到 → 传感器未重新注册 → 亮度卡住不再跟随。

**v6.3.1 省电与资源占用**（用户要求"不能影响续航、别占系统资源"）
- **熄屏零采样**：`ACTION_SCREEN_OFF` 立刻 `unregisterListener`（实测熄屏 6 秒后光感 `active-count` 为空 → 完全不采样）；亮屏才注册并按 **1 秒**采样（on-change、非 wakeUp 传感器）。
- **写入节流**：变化 < 1% 量程不写、同值不写、熄屏绝不写；常驻通知 **30 秒**最多刷新一次（IMPORTANCE_MIN 静音无打扰）。
- **无常驻 WakeLock**、无轮询定时器；仅一个 **30 秒自检看门狗**（一次 `Settings` 读 + 标志位判断，几乎零开销），用于兜底：亮屏广播丢失、传感器被固件关闭、亮度被别的应用改跑。
- 前台服务**只在用户打开开关时**运行（默认关闭），关掉即退出并交还系统自动亮度。

## v5.4 二级页面卡片化 + 蓝牙名称修改（2026-09-23）

**首页**：第 2 页从「原生设置快捷入口」改回**工具页**（原生设置相关入口只存在于「原生设置」面板，不再拆到首页），首件工具 = **蓝牙名称**。

**新功能：设备蓝牙名称修改**（`BluetoothNameActivity`）
- 读 `BluetoothAdapter.getName()` / 写 `setName()`，权限 `BLUETOOTH` + `BLUETOOTH_ADMIN`（普通权限，装包即授予）。
- 页面：状态卡（当前设备名 / 蓝牙开关状态）、输入框（预填当前名，最长 31 字符）、
  「保存新名称」主卡片、「恢复默认名称」（第一次打开时记下的名字）、「打开/关闭蓝牙」。
- 实测：`bt: ✔ 已把设备蓝牙名称改为：OPPO Watch 2 F296`（`setName` 返回 true；BLUETOOTH/ADMIN 均 granted=true）。

**二级页面统一样式**（新增 `Ui.java` 助手 + `row_bg` / `row_bg_primary` 两个 drawable）
- 原生设置面板：常用（打开原生设置 / 重新选择页面）· 快捷入口（开发者选项 / 网络 / WLAN / 设置首页）· 桌面（设为桌面·退出）· 其它（浏览全部页面 / 关于手表）
- 无线ADB：状态卡 + 主卡片「一键启用/修复」 + OPPO 工程页 / 恢复 USB 调试 / 保密检查 / 解除保密 / 端口测试 / 无线通道 / 电池白名单
- 充电动画：状态卡 + 主卡片（文案跟着开关状态变） + 一键授权 / 复制指令
- 关于：版本卡 + 更新日志 / 使用教程 / 实现原理 / 打开系统桌面
- 新增 16 个统一风格图标（`ic_row_*.png`：蓝牙/钥匙/复制/芯片/刷新/锁/解锁/端口/电池/文档/问号/灯泡/铅笔/home/list/watch），全部本地生成

## v6.5 自动亮度抗干扰 + 线性大变化（2026-09-25）
- 抗干扰开关（默认开）：3 点中值滤波抹掉单次尖峰（手指划过、灯闪一下）；大跳变「连续出现才认」（变暗观察 2.2s、变亮 1.5s）；0.45x-2.2x 正常波动立即跟随，不拖慢。
- 大变化线性化：|Δ| >= 15% 量程时改为固定步长线性过渡（25ms/步，整量程约 1s）；细微信号仍走「亮度缓冲」（80ms/步）。三者互相兼容。

## v7.0 应用管理板块 + 内置路径选择器（2026-09-25）
- AppManagerActivity：应用列表（真实图标 + 名称 + 包名 + 系统标记）、按应用名/包名实时搜索、全部/三方/系统筛选、A-Z + # 首字母定位、计数（实测本机 191 个应用）。
- 点条目：应用信息（版本/UID/安装时间/大小/APK/数据目录 + 系统信息页）/ 复制包名 / 提取安装包 / 启动 / 卸载；长按或点行尾小图标 = 一键复制包名。
- FilePickerActivity（内置路径选择器，专为手表小屏，不调用系统文件管理器）：目录浏览、上级目录、新建文件夹、选择此文件夹返回路径；应用管理的提取安装包即用它选目标目录。
- 注意：写 /sdcard 需要 WRITE_EXTERNAL_STORAGE（已授权）；文件管理板块（v7.1）会复用同一路径继续验证。

## v6.6 / v6.7 偏移量 → 6 点曲线 → 图表化（2026-09-25）
- **v6.6**：单一「基准偏移」改为 **6 点非线性曲线**（0/20/40/60/80/100% 传感器区间各自可调 ±50，中间线性插值）；默认基准曲线 gamma `1.25 → 2.2`，**中低亮度约为原先的 50%**（实测 71 lux：目标 61 → 21），贴着环境亮度更省电；提供「全部归零」。
- **v6.7**：曲线改成**可交互图表**（`CurveChartView`）——橙线＝实际亮度曲线、细灰线＝默认基准、蓝点+蓝虚线＝当前环境光位置；6 个白点直接在图上下拖动调整该区间偏移，拖完即时生效并显示数值摘要（如 `0%:0 20%:0 40%:0 …`）。
- **v6.7.1 修交互**：拖点命中判定改为「横 24dp + 纵 22dp 同时命中」，避免页面上下滚动误拖动曲线点。
- 兼容链路不变：抗干扰滤波 → 6 点曲线 → 缓冲/线性过渡 → 阳光屏。

---

## 【里程碑】2026-09-26 · 自动亮度板块完成

本机（OPPO Watch 2 / OW20W3）成为首台运行「柔和平滑渐变自动亮度」的 OPPO Watch 2：原厂自动亮度只有非线性跳变（挡位跳变），本项目用 1 秒采样 + 平滑步进（小变化 80ms/步、大变化 25ms/步）做到连续无跳变。

板块功能全貌：
- 无级自动亮度（对数映射 + gamma 1.4 基准曲线）
- 亮度缓冲（小变化慢慢来、大变化快速切换）
- 抗干扰（3 点中值滤波 + 大跳变需连续出现）
- 阳光屏（≥5000 lux 满亮，不受偏移影响）
- 睡眠调暗（`Settings.System.disturb_mode=1` + <80 lux → 基准 ×0.6）
- 手动亮度滑块
- 最低亮度（全黑时允许暗到 1..40，默认 14）
- 6 点非线性偏移曲线（图上直接点选 + ±5/±1 微调）
- 左滑「运行输出」独立页

关键系统键（实测确认）：睡眠模式 = `Settings.System.disturb_mode`；腕部睡眠检测 = `Settings.Global.wrist_in_sleep`；亮度 = `Settings.System.SCREEN_BRIGHTNESS`。

---

## v6.19.5 待机耗电大修复：一夜 40~50% → 正常（2026-10-09）

### 现象
开启本应用后，整夜待机耗电从约 5% 涨到 40~50%（远超设计预期）。

### 根因（已 A/B 实机复现）
自动亮度服务（`AutoBrightService`）的屏幕状态字段 `screenOn` 默认值是 `true`，
且只在收到 `ACTION_SCREEN_OFF` 广播时才会被置为 `false`。当系统在**熄屏状态**下重新拉起该服务
（被系统后台清理杀掉后 `START_STICKY` 自愈 / 开机恢复 / 进程重启）时，熄屏广播早已发生过、
服务永远收不到 —— 于是整晚都以为「屏幕还亮着」：

- 光感按 **1 秒/次** 全速采样（而不是熄屏应有的「停采样」或「熄屏预调慢速采光」）；
- 每次采样都走完整滤波 → 亮度换算 → **写 `Settings.System.SCREEN_BRIGHTNESS`**；
- 亮度渐变循环以 20~300 ms 一步持续逼近目标，每一步都写一次系统设置；
- 夜里环境光变化 / 抬腕 / 灯光都会触发新一轮渐变 —— 系统整晚无法进入低功耗状态。

### 复现实测（修复前 vs 修复后）
同一台手表（OW20W3 / Android 8.1）、同一操作：屏幕熄灭后执行
`adb shell am crash com.watch.nativesettings`（模拟「系统在夜里杀掉进程后又把它拉起来」）：

| 观察项（熄屏中） | 修复前 6.19.4 | 修复后 6.19.5 |
|---|---|---|
| 传感器注册速率 | `samplingPeriod=1000000us`（1 秒/次，全速） | `samplingPeriod=1680000us`（熄屏预调慢速） |
| 熄屏期间写亮度 | 有（`applied=92`） | **0 次** |
| 启动日志 | 无屏幕状态判断 | `onCreate: screenOn=false（按系统真实状态校正）`、`onStartCommand: 熄屏状态启动（不采样，仅熄屏预调慢速采光）` |
| 熄屏静置 150 秒 CPU 占用 | 全速采样 + 持续渐变 | **20 ms（≈0.01%）** |

### 修复内容（`AutoBrightService.java`）
1. 服务每次启动/重启（`onCreate` / `onStartCommand`）都通过 `PowerManager.isInteractive()`
   向系统查询**真实屏幕状态**，不再依赖字段默认值；
2. 30 秒自检看门狗每轮核对真实状态：「自认为亮屏、实际已熄屏」→ 立即停采样（广播丢失自愈），反之同样纠正；
3. 熄屏瞬间 `removeCallbacks(rampStep)` 强制掐断渐变循环；`rampStep` 每次执行前也检查屏幕状态；
4. 亮度写入去重：与上次写入相同的值不再重复写系统设置；
5. 渐变兜底：单次渐变最长 12 秒，超过直接到位（防止任何情况下无限逼近）；
6. 熄屏状态下启动时直接按「熄屏预调」的间隔注册传感器，不会先全速跑一秒一次。

应用内「更新日志 / 使用教程 / 实现原理」三处文案已同步更新。

---

## v6.19.6 待机耗电二次修复：熄屏预调的采样方式（2026-10-09）

### 现象
v6.19.5 修复后实测一夜仍掉 29%（正常 ~5%）。

### 定位过程（内核日志实锤）
1. `dumpsys batterystats`（一夜 10h27m 电池窗口）：**19,574 次"未知"唤醒、累计 2h10m 处于苏醒态（uptime 23%，正常应为 1~2%）** —— 掉电全部对得上这段苏醒时间。
2. `logcat -b kernel` 抓现行：熄灭的 12:22–12:39 每 **~1.7 秒**一次
   `PM: suspend entry/exit` 循环，每次唤醒前都跟着一条
   `ocm: wakeup by packet: channel(std_sns) size(42)`（唤醒源 `ws_std_sns`）。
3. 对照 `dumpsys sensorservice`：同一时段**只有本应用的熄屏预调在常驻注册光感**，
   且注册记录的 `samplingPeriod=1680000us` ——
   **这块表的光感 HAL 会把任何请求间隔强制压到 1.68 秒**（请求 30 秒也一样）。

### 根因
熄屏预调初版是「常驻注册」：熄屏期间保持光感注册不放 → HAL 以 1.68 秒节拍经 MCU
推送 `std_sns` 包 → **每包唤醒 AP 一次** → 整夜 ~2 万次唤醒、23% 时间无法入睡 →
29% 掉电。与"抬手先采样"的功能本身无关，是**挂在传感器上的方式**错了。

### 修复（`AutoBrightService.java`，v6.19.6）
- 熄屏预调改为「**按需采样**」：每轮注册一次 → 取到一帧读数 → **立刻注销** →
  等间隔（默认 30s，可调）→ 再注册。单轮最多一次采样、传感器不再整夜挂着。
- 采样超时保护（7 秒收不到读数自动进下一轮）；亮屏/熄屏/刷新时正确取消循环。
- 亮屏第一帧仅当最后一帧读数 ≤2 分钟「新鲜」时才直接到位，否则交回正常 1 秒采样 + 渐变。

### 实测对比（同一台表）
| 观察项（熄屏中） | 旧实现 | v6.19.6 |
|---|---|---|
| 传感器连接状态 | 一直保持连接（1.68s 节拍推送） | 约 30 秒里只连接 1~3 秒 |
| 唤醒节奏 | 每 ~1.7 秒唤醒 AP 一次（一夜约 2 万次） | 每轮 ≤1 次、随系统自然唤醒发生 |
| 应用 CPU（熄屏 150 秒） | —— | **10 ms（≈0.007%）** |
| 预调能力 | 实时 | 保留（读数随自然唤醒刷新；抬手时若新鲜仍直接到位） |

熄屏预调现在可以放心开着；想要极致省电也可以直接关掉它（熄屏零采样）。

---

## v6.19.7 抗干扰修复：确认时长真正生效（2026-10-11）

### 问题 1：确认时长形同虚设（用户报「抗干扰没有正确生效」）
`onSensorChanged` 的大跳变判定原来是：
```java
if (pendingCount >= 2 || now - pendingSince >= need) { ...接受... }
```
那个 `pendingCount >= 2` 的快捷条件让**任何持续两帧的大跳变都能通过**（采样 1s 级，
≈1~2 秒即生效）—— 于是「变暗确认 3.5 秒」实际 1~2 秒就变，手指遮挡两秒、
灯亮三秒都会跟着走，确认时长设置根本不起作用。

### 问题 2：观察期读数波动会重置计时器
旧逻辑里新读数与候选值相差 >50% 就把计时器清零 —— 连续快速变暗（每一步都超过 50%）
时会一直重新计时，亮度可能长时间卡在旧值（另一种「不生效」）。

### 修复（`AutoBrightService.java`）
- 严格计时：从第一次偏离开始，必须**持续满确认时长（500~8000ms 可调）**才接受；
- 观察期读数波动**不再重置计时器**，候选值跟随最新读数；
- 中途一旦回到正常波动带（0.45~2.2 倍）立即取消观察、亮度保持不动。

### 附带修复（`TuneActivity.java`）
抗干扰页顶部摘要的「变亮/变暗」两个数值**传参传反了**：卡片里是
变亮 0.8 / 变暗 3.5 秒时，摘要却显示成 变亮 3.5 / 变暗 0.8 —— 已对调。

### 验证
离线仿真（`verify/FilterSim.java`，复刻同一判定链）：

| 场景（1s 采样） | 旧逻辑 | 新逻辑 |
|---|---|---|
| 持续变暗，变暗确认=3.5s | 约 1~2 秒就接受 ❌ | 持续 ≥3.5 秒才接受 ✅ |
| 3 帧（约 3 秒）灯光闪变，变亮确认=1.5s | 2 帧即接受 ❌ | 按 1.5 秒确认，短闪变不接受 ✅ |
| 连续快速变暗（每步 >50%） | 计时器反复清零，接受时机混乱 | 持续偏离满时长即接受 ✅ |
| 带外闪烁（60/200 交替） | **永远不接受**（亮度卡死）❌ | 持续偏离满时长后接受 ✅ |

实机：页面摘要与两张卡片的数值完全一致（变亮 0.8 秒 · 变暗 3.5 秒）。
注：实际生效时刻 = 确认时长 + 一个采样周期（3 点中值滤波本身有一帧延迟）。

---

## v6.19.8 跟手提速：亮屏采样率 1s → 200ms（2026-10-11）

### 背景
用户反馈：环境变亮后屏幕要好几秒才跟上，「变亮确认」明明设为 0.8 秒。

### 实测（内置采样率自检，每档跑 5 秒）
| 请求间隔 | 样本数 | 首帧延迟 | 实测平均间隔 | lux 范围 | 零值 |
|---|---|---|---|---|---|
| 1000ms | 5 | 2ms | **1230ms** | 210~345 | 0 |
| 500ms | 11 | 5ms | 468ms | 209~343 | 0 |
| 300ms | 18 | 5ms | 287ms | 226~371 | 0 |
| 200ms | 26 | 7ms | **195ms** | 226~371 | 0 |

两个关键发现：
1. 旧的「1 秒采样」实际到点是 **1.23 秒/帧** —— 中值滤波、确认链路据此整体被放大；
2. 早年在 v6.2 记录的「200ms 返回 0.00」现已不成立（200ms 下 26 帧全部正常）。

### 修复
`INTERVAL_ON_US` 从 1s 改为 200ms（与系统自带自动亮度同一档）。链路实测构成：
光变 → 首帧 ≤0.2s → 3 点中值 ≈0.4s → 确认时长（用户设 0.8s）→ 过渡（亮度缓冲，大变化 0.8s）
≈ **2 秒走完**（修复前约 3.5~4.5 秒）。熄屏路径不变（按需采样），不影响待机耗电。

### 调参提示（写给用户）
小幅度变亮仍受「亮度缓冲 → 小变化」（当前 3.0s）约束；想更干脆：调短该项，或把「大变化阈值」从 15% 调低，让更多变化走大变化档（0.8s）。

---

## v6.19.9 「采样时间」变成可调项（2026-10-11）

### 新功能
自动亮度页在**总开关正下方**新增「采样时间」行（两种算法共用，不随算法切换变化）：
- 可调范围 **100~1000 毫秒**，默认 200（与系统自带自动亮度同档）；
- 点击弹出手感一致的**刻度尺面板**（100ms/格、每 2 格带数字、完成键确认）；
- 选完立即生效：走 `ACTION_REFRESH` → 服务按新周期重新注册光感（实机验证：
  选 400ms 后 `dumpsys sensorservice` 记录 `samplingPeriod=400000us`，改回 200ms
  后为 `200000us`，全程不重启）；
- 行副标题实时显示当前值（「200 毫秒 · 两种算法共用」），长按弹详细说明。

### 实现
- `AutoBrightService`：新增 `P_ON_RATE_MS`（100~1000，默认 200）与 `onRateMs/onRateUs`；
  所有「亮屏周期」赋值改走该偏好；`registerSensor()` 兜底下限 50ms；
  `ACTION_REFRESH` 亮屏分支改为「先注销 → 按新周期重注册 → 再应用亮度」。
- `RulerPicker`：新增 `showMs()`（单行毫秒刻度尺，顶部显示「xxx 毫秒」）。
- `AutoBrightActivity`：新增 `buildRateRow()`（放在 `buildMasterSwitch` 之后、
  `buildAlgoCard` 之前 → 天然对两种算法生效）。
- `Icons`：新增 `timer` = \ue425（全套 Material Icons 字体已含该字形，实机渲染正常）。

---

## v6.19.10 「尖峰忽略」做成可调（中值窗 1/3/5 点）（2026-10-11）

### 新功能（抗干扰页面底部）
「尖峰忽略」卡片，三档 chip 可选（与算法切换同一种样式）：
- **关闭（1 点）**：原始值直通，最快、无额外延迟；但正常波动带（0.45~2.2 倍）内的
  单帧毛刺会直达亮度（带内变化设计上不走确认层，这是唯一挡板）；
- **3 点（默认）**：抹掉 1 帧毛刺（200ms 采样下约 0.2s 宽），所有变化 +约 1 帧延迟；
- **5 点**：抹掉 2 帧毛刺（约 0.4s 宽），所有变化 +约 2 帧延迟。

说明：对超出波动带的大跳变尖峰，「确认时长」层本身就能挡；中值窗主要保护带内毛刺，
并让喂给状态机的值更干净。抗干扰开关关闭时该项不生效。

### 实现
- `AutoBrightService`：`P_MEDIAN_N`（1/3/5，默认 3）；`hist` 扩为 5 槽、
  `histCount = Math.min(histCount + 1, win)`（窗缩小时自动收敛）；`median(count)` 通用化；
  `ACTION_REFRESH` 亮屏分支重置 `histCount` 重建窗口，并输出
  「参数刷新：采样 Xms · 尖峰忽略中值 N 点」日志（实机验证：点 5 点/3 点各触发一次）。
- `TuneActivity`：STABLE 模式新增 `buildMedianCard()`（标题 + 说明 + 三枚 chip），
  `refreshMedChips()` 随 render 1.5s 刷新选中态。
- 文案：中英 `tune_med_*` + `help_stable` 增补说明；中文更新日志/实现原理同步。

---

## v6.19.11 抗干扰「一视同仁」：确认层只管算不算数，快慢交给缓冲（2026-10-11）

### 背景（用户提出的设计一致性问题）
此前确认时长只拦「大跳变」（0.45~2.2 倍以外的变化），带内的中等变化（例如手半遮挡
让环境光衰减到 0.6 倍）**立即跟随**、绕过抗干扰 —— 与用户预期的模型不一致：
确认层应该回答「这个变化算不算数」（不分大小），「快慢」才由亮度缓冲按大/小区分。

### 改动
- 立即跟随的「正常波动带」从 0.45~2.2 倍收窄为**噪声底带 0.8~1.25 倍（几何 ±约 22%）**；
- **超出噪声底带的变化不分大小**，一律进入确认观察，须持续满「变亮/变暗确认时长」才生效；
  中途回到底带内立即取消；
- 缓冲层不变：确认通过、目标亮度算完后，按屏幕亮度差（大变化阈值 15%）分两套速度过渡。

### 验证
离线仿真（195ms 格，用户设置 变亮 0.8s / 变暗 3.5s）：
| 场景 | 旧带 0.45~2.2 | 新噪声带 0.8~1.25 |
|---|---|---|
| 手半遮挡 0.6x 持续 1.2s | **立即变暗**（漏网） | **完全忽略**（需 3.5s）|
| 手半遮挡 0.6x 持续 4s | 立即变暗 | 3.5s 确认后接受 ✓ |
| 1.6x 中等变亮持续 1s | 立即变亮 | 0.8s 确认后接受 ✓ |
| ±15% 微抖动 | 立即跟随 | 立即跟随（不受影响）✓ |

实机：更新后第一次真实光变（370→227 lux，0.61 倍）就命中新路径 ——
`filter: 疑似瞬时波动 lux=227（保持旧亮度，观察中）` →
`filter: 判定为真实变化 lux=227（持续 3587ms ≥ 确认时长 3500ms）`。

### 副作用与调参
真实的中等环境变化同样会吃确认延迟（如日常变暗要等 3.5s）——觉得慢就调小
「变暗确认时长」（1.5~2s 通常够用）。

---

## v6.19.12 「免确认区」做成可调（±10 / 15 / 25 / 40%）（2026-10-11）

### 新功能（抗干扰页面底部）
「免确认区」卡片（4 枚 chip，默认 ±25%）：环境光变化在这个幅度以内 → **直接跟随**
（不等确认）；超出（不分大小）→ **走确认时长**。
- 收窄（如 ±10%）＝ 更稳：连 10~40% 的半遮挡/反光也会被确认拦下；代价是日常小变化
  开始吃确认延迟、屏幕略显犹豫；
- 放宽（如 ±40%）＝ 更跟手：+30% 以内的变化都立即跟；代价是 20~40% 的短暂干扰
  会跟一下。

### 实现
- `AutoBrightService`：`P_BAND_PCT`（默认 25，5~100 夹取）+ `bandPct/setBandPct/bandHi/bandLo`；
  `onSensorChanged` 的分带判断改用动态带宽；`ACTION_REFRESH` 日志追加「免确认区 ±X%」。
- `TuneActivity`：STABLE 模式新增 `buildBandCard()`（复用 chip 样式）。
- 文案：中英 `tune_band_*` + `help_stable` / `ab_stable_info` 更新（`ab_stable_info` 因含多个
  `%` 改为 `formatted="false"`，否则 aapt2 报「multiple substitutions in non-positional format」）；
  中文更新日志 / 实现原理同步。

### 实机验证
- 点 ±10% → `NsxAutoBright: 参数刷新：采样 200ms · 尖峰忽略中值 3 点 · 免确认区 ±10%`；
  点回 ±25% → 同步日志；无崩溃。
- 仿真对照（+18% 反光持续 0.6s）：±25% → 会轻微跟一下；±10% → **完全忽略**（走确认被拦）。

---

## v6.19.13 恒定亮度：波动范围「绝对值 lux」→「百分比」（2026-10-11）

### 问题（用户指出）
±150 lux 这类绝对值在不同亮度下含义完全不同：
- 50 lux 的暗环境里 ±150 lux 覆盖了几乎全部可感知范围 → 死区形同虚设；
- 3000 lux 的强光下 ±150 lux 只有 ±5% → 几乎没有死区。

### 改动
- 波动范围改为 **±百分比**：范围 10~100%（默认 30%，可选 10/20/…/100 步进 10）；
- 死区 = 锚点 × 百分比（暗环境 3 lux 兜底，防止死区归零）：
  ±30% 在 300 lux 是 ±90 lux、在 30 lux 是 ±9 lux —— 任何亮度下行为一致；
- 曲线图上的橙色保持范围、状态卡（`tune_st3_fmt`）、行副标题（`sub_hold_on_fmt`）、
  参数卡（`hold_band_title` / `hold_band_val_fmt`）、长按说明与板块教程全部同步为 %；
- 旧设置（lux 值）不迁移：升级后使用默认 30%（想复刻原来的手感 ≈ ±50%）。

### 实现
- `AutoBrightService`：`P_HOLD_PCT`（10~100，默认 30）+ `holdBandPct()` + `holdBandLux()`；
  `applyGated` 死区改为 `max(3, anchor × pct%)`；移除旧的 `holdBand()/P_HOLD_BAND`。
- `AutoBrightActivity/CurveActivity`：`chart.setHoldBand(anchor, holdBandLux())`；
- `TuneActivity`：KIND_HOLD_BAND 改用百分比键/范围，新增 10~100% 步进 10 的刻度尺。
- 文案：中英 `sub_hold_on_fmt / hold_band_* / tune_st3_fmt / help_hold`；
  `hold_band_info` 因含多个 `%` 加 `formatted="false"`（避免 aapt2 校验报错）。

### 实机验证
页面显示「波动范围 ±30%（超出才重新调整）」「波动范围（±%）±30%」；刻度尺调到 50% → 状态卡与卡片同步为 ±50%；调回 30% ✓ 无崩溃。

---

## v6.19.14 曲线图：加入「免确认区」指示 + 屏幕实际亮度横线（2026-10-11）

### 新指示
- **青色竖带 = 抗干扰「免确认区」**：以最近接受值（确认锚点）为中心、±当前百分比
  （几何带宽，与判定逻辑完全一致）—— 带内变化直接跟随、出带进入确认观察；
  仅抗干扰开启且有锚点时显示。
- **绿色横线 + 右端圆点 = 屏幕「实际亮度」**（SCREEN_BRIGHTNESS，Y 轴）：
  此前的蓝点只是「当前环境光对应的目标亮度」；过渡未完成/被别处改亮度时，
  实际值与目标分离，绿线能直观看到收敛过程。仅亮度曲线模式显示。

### 实现
- `AutoBrightService`：`lastAccepted` 改为 `static volatile` + 新增 `confirmAnchor()`；
- `CurveChartView`：新增 `setConfirmBand(loLux, hiLux)`（青色填充 0x1E + 边线 0x88）
  与 `setActualBrightness(int)`（绿色横线 0xCC + 端点圆点），绿线画在竖带之上；
- `AutoBrightActivity`：新增 `updateChartIndicators()`，在两处图表刷新点调用
  （构建时 + 1.5 秒 tick）；`CurveActivity` 同步加入；
- 文案：`help_ab` 增加「曲线图指示」图例一行（中英）；中文更新日志 / 实现原理同步。

### 实机验证
抗干扰（±25%）+ 恒定亮度（±30%）同时开启时：图上可见青色带（窄）与橙色带（宽）
嵌套、蓝色当前光位置线、绿色实际亮度横线；无崩溃。

---

## v6.19.15 自动亮度页刷新提速：1.5s → 400ms（2026-10-11）

### 改动
- `AutoBrightActivity` 的实时 tick 从 **1500ms 改为 400ms**（`TICK_MS` 常量；onResume 后
  首次 300ms）；**只在页面可见时运行**（onPause 即 removeCallbacks），离开页面零开销。
- 读数来源优先用**服务的 200ms 采样**（`AutoBrightService.lastLux()`，服务运行时），
  页面自带的兜底监听同时从 1s 提到 500ms（服务未运行时用）。
- 高频刷新是安全的：`Ui.setRowSub` 早已有「内容没变不 setText」保护，状态卡也有
  diff 判断，不会引起整页重排。

### 实机验证（精确计时）
- `settings put system screen_brightness 62` → 状态卡「当前亮度 62 · 手动亮度 24%」；
- 0.45 秒后改成 205 → 页面已显示「当前亮度 205 · 手动亮度 80%」（旧版 1.5s tick
  不可能在这个窗口内刷新）；环境光读数同一时间窗内也同步跳动。

---

## v6.19.16 熄屏预调：新增「熄屏立即采样」开关（2026-10-11）

- 熄屏的瞬间先立刻采一帧光（默认开）：熄屏几秒后再抬腕，亮屏第一帧用的就是
  「熄屏那一刻」的读数；关掉则等第一个采样间隔到点再采第一帧。
- `handleScreenOff / 服务熄屏启动 / ACTION_REFRESH` 三处路径统一按开关处理；
  日志追加「（熄屏立即采样：开/关）」。实机验证：开 → 熄屏后 ~3s 出
  `预调采样（熄屏）`；关 → 第一帧推迟到第一个间隔（15s）后。
- （v6.19.17 起该开关迁入熄屏预调二级页面。）

---

## v6.19.17 熄屏预调改为标准二级页面（2026-10-11）

### 改动
主页面上原来「总开关 + 熄屏立即采样开关 + 间隔 chips」堆在一张卡片里显得杂乱，
现收成**一行入口**（小字实时显示状态：「熄屏 15 秒采光 · 立即采样」/「熄屏 15 秒采光」/
「已关闭」），点击进入独立页面（与抗干扰/亮度缓冲/恒定亮度同款样式）：
顶栏 → 状态卡（「已开启 / 采样间隔 15 秒一帧 · 熄屏立即采样 开」）→ 总开关 →
「熄屏采光间隔」挡位 chips（5/10/15/30/60 秒）→「熄屏立即采样」开关；右上角 ⓘ 附完整教程。

### 实现
- `TuneActivity`：新增 `MODE_PRE = 3`（标题/帮助/开关色与图标、`buildPreSection()`：
  间隔 chips + snap 开关、render 的状态卡与联动）；med/band chips 的刷新收窄到 `MODE_STABLE`；
- `AutoBrightActivity`：删除内联的 pre 卡片与 `buildPreChips/refreshPreChips/PRE_SECS`，
  改为 `preRow` 入口行（`Ui.row` → `TuneActivity(MODE_PRE)`），渲染时按状态刷新小字；
- 文案：中英 `help_pre / sub_pre_row_snap_fmt / tune_pre_st_fmt / pre_snap_on_tag / pre_snap_off_tag`。

### 实机验证
主页面入口行小字 = 「熄屏 15 秒采光 · 立即采样」；页面内开关与 chips 同步；
切「熄屏立即采样」开/关后状态卡即时更新；无崩溃。

---

## v6.19.20 滚轮「滚不到 100%」修复 + 弹性过冲（2026-10-11）

- 根因：滑轮总格数按 `(max-min)/step` 取整 —— 1~255 步进 5 时 `254/5=50 格`，
  最后一格只到 251（98%），差的 4 级永远够不着。改为**向上取整 + 最后一格钳到 max**
  （`kMaxK()/valOfK()`），拖到最右 = 100%；所有「范围除不尽步进」的刻度尺一并修好。
- 滚轮样式（`plain`：手动亮度 / 震动拨轮）新增**弹性过冲**：两端各可再多滑出 40dp，
  数值锁死在两端，松手弹回端头（保留到底撞击震动）；普通标尺维持硬停。
- 实机验证：拖动到两端分别是 100% / 0%。

---

## v6.19.21 自动亮度联动波轮 + 波轮动画优化（2026-10-11）

### ① 联动波轮
- 新增 `wheelFollow`（125ms）：服务在跑时读 `AutoBrightService.lastApplied()`
  （服务每次 `writeBrightness` 即更新，零开销、无 ContentProvider 调用），
  用 `setValueAnimated()`（80ms 平滑动画、不回调 listener）把波轮转过去 ——
  自动亮度平滑调亮/调暗时波轮跟着一格一格转；服务没跑时回退到系统亮度、400ms 读一次。
- 实机验证（外部改亮度触发 watchdog 重新接管的渐变过程连拍）：
  波轮百分比 20% → 26% → 30%（同一渐变过程），确认联动生效。

### ② 波轮卡顿修复
- 根因：旧版 400ms 的整页刷新会用系统亮度 `setValue()` 把**正在滑行的波轮硬吸到格子上**
  （每 400ms 打断一次滑行动画）。现在随动只在波轮空闲（`isBusy()` = 未拖动/未动画）时进行，
  不再打断；标尺的硬同步从 tick 中移除。
- 曲线图减负：两条曲线从「约 350 段×2 逐像素 `drawLine`」改为**整条 Path 一次 `drawPath`**；
  `setHoldBand / setConfirmBand / setActualBrightness / setCurrentLux` 增加「值没变不重绘」
  守卫，消除每 400ms 的无效整图重绘。

---

## v6.19.22 「新变化优先」：在途过渡遇上新变化先停再改向（2026-10-11）

### 问题（用户反馈）
上一段过渡（缓冲）还没走完，新的环境变化要等它走完才能生效 —— 不合理。

### 实现（亮度缓冲页开关，默认开）
`P_PREEMPT`（nsx / autobright_preempt）：
- **抢断**：观察到「未确认的新变化」（抗干扰 pending 启动）且**有渐变在途**时，
  `removeCallbacks(rampStep)` + `ramping=false` —— 在途过渡**停在原地等结论**
  （日志「缓冲抢断：暂停在途渐变」），不再把旧目标白走完；
- **改向**：结论为真 → 接受后 `apply()` 重新起跑，**从中途直接走向新目标**；
- **恢复**：结论为假（瞬时干扰被取消）→ 在 `apply()` 的「目标没变」早退分支里补一步重启
  （`!ramping && rampCurrent != rampTarget` → 重启渐变，日志「缓冲恢复」），继续走完原过渡。
- 关闭该开关 → 完全维持旧行为（在途渐变一路走完再说）。

### UI
亮度缓冲页顶部新增「新变化优先」开关（sync_alt 图标 / CYAN），实时小字状态；
`help_soft` 增补说明；中英文案 + 中文更新日志同步。

---

## v6.19.23 「新变化优先」补强：改向改用「大变化」速度（2026-10-11）

### 用户反馈
开启后仍感觉"在等旧动作" —— v6.19.22 的改向虽从断点出发，但仍沿用原速度：
若上一段是「小变化」（默认 3s 那套），改向也跟着慢慢爬，看着就像旧动作还在跑。

### 改动（`AutoBrightService`）
- 新增 `rampFast`（本段是中途改向 → 用大变化速度）与 `rampInterrupted`（抢断后等结论）。
- `apply()`：`redirect = isPreemptEnabled && (ramping || rampInterrupted)` → `rampFast = true`，
  日志「缓冲改向：这段用大变化速度 → X」；普通起跑清标记。
- `rampStep()`：`big = rampFast || |diff| ≥ 阈值`（大变化速度 = 默认 0.8s 那套，
  interval=dur/20≈40ms，立刻转向新值）；到达 / 12s 兜底 / 熄屏 / 新起跑时清理标记。
- 取消路径（瞬时干扰）恢复原过渡时保持原速度，并清 `rampInterrupted`。

### 完整行为链
新变化出现 → **立刻停**（抢断，屏幕冻结在断点）→ 确认通过 → **从断点用大变化速度直接转过去**
（不再被原来的慢速度拖着）；瞬时干扰 → 恢复原过渡（原速度）。

### 实机验证
watchdog 重接管场景命中「缓冲改向：这段用大变化速度 → 89」日志（改向路径确定性验证）；
结合 v6.19.22 已实拍完整的「抢断 → 确认 → 改向」序列。

---

## v6.19.18 撤掉自动亮度页的状态卡（2026-10-11）

信息全部重复：环境光 → 曲线图蓝线、目标亮度 → 蓝点（曲线交点）、实际亮度 → 绿横线；
开/关状态 → 总开关行小字；阳光屏 → 其行小字（待命/已触发）；睡眠 → 睡眠调暗行小字。
删除 `Ui.statusCard` 后，页面顶部直接从「手动亮度」开始，控制项上移一屏。
`renderStatusText()` 的早退守卫上移到状态块内部（`if (status != null)`），
保证曲线图/实际亮度/范围带的 400ms 刷新不受影响（实机确认曲线仍实时更新）。

---

## v6.19.24 「新变化优先」按设置改向 + 修「等旧过渡走完」的尾巴（2026-10-11）

### 用户反馈
- v6.19.23 的「改向一律用大变化速度」是错的：应当按「亮度缓冲」的设置真实反映快慢，
  统一压成大速度会改变调好的观感；
- 实机新现象：手捂屏幕 → 亮度被压到最低 → 手挪开后"还要等降到 0 的动画走完"才亮起来 ——
  希望这种在途过渡也能被打断。

### 根因（两处）
1. **过渡尾巴分类 bug（主因）**：`rampStep` 每一步都重算 `big = |diff| ≥ 阈值` ——
   一段大调整（如 90→1）前段用大变化速度快走，当剩余差值缩到阈值（约 38 级）以内后，
   尾巴每步都被重新判成「小变化」，切成慢速档（150ms/步）爬好几秒：
   这就是"等降到 0 的动画走完"的来源（尾巴时长恰好和慢速档一样长）。
2. **抢断时机**：v6.19.22/23 的抢断只在 pending 开始执行、且 v6.19.23 还把改向强行改速，
   于是出现"起作用了但不按设置"的别扭组合。

### 改动（`AutoBrightService`）
- 新增 `rampBigLeg`：一段过渡的快慢档**在整段开始时判定一次**
  （`classifyBig(起点, 新目标)`：|差值| ≥ 量程的 softThPercent% → 大变化档），
  `rampStep` 整段沿用、不再每步重算 —— 大调整从第一步到最后一步同一套速度走完，无慢尾巴。
- 删除 `rampFast` / `rampInterrupted`（v6.19.23 的强行改速机制整体移除）。
- 抢断 = 纯「暂停」：停回调、冻结在断点，**不动**快慢档；结论为真时：
  - 目标没变 → 按**原档**恢复（日志「缓冲恢复：继续走向 X（大/小变化档）」）；
  - 目标改变 → 从断点**按设置重新判定**（`classifyBig(断点, 新目标)`，
    日志「缓冲改向：大/小变化档 A → B」）。
- 普通起跑记一行「缓冲起跑：大/小变化档 A → B」；起跑 / 改向 / 恢复三条路径日志可查。
- 文案同步：`tune_preempt_info`、`help_soft` 改回中性描述（不再提「大变化速度」，改为"按当前设置"）。

### 实机验证（watchdog 重接管确定性测试，OW20W3）
本机设置：小变化 3.0/3.0 · 大变化 0.8/0.8 · 阈值 15% · 新变化优先开。
- `settings put screen_brightness 30` → 日志：
  「watchdog: 亮度被改跑 actual=30 ours=81 → 重新接管」→「缓冲起跑：大变化档 30 → 90」→
  整段 ~2 秒（含每步系统写值开销）均匀走完，**无旧版慢尾巴**
  （旧版此段最后 38 级要爬 ~3-4 秒，总时长 ~5 秒）。
- 抢断路径实机命中：「缓冲抢断：暂停在途渐变（等新变化的结论）」（新构建进程）。

### 顺带修复（潜伏 bug）
中文更新日志超过 aapt2 单条字符串上限（≈32767 字节）后被编译成 `STRING_TOO_LARGE`
（v6.19.21 起 更新日志页显示为占位符乱码）—— 拆成 `changelog_text` + `changelog_text_2`
两条由 `AboutActivity` 拼接显示；实机截图确认恢复完整内容（v6.19.24 条目正常可见）。

---

## v6.19.25 去掉亮度曲线图上绿线右端的圆点（2026-10-11）

### 用户反馈
亮度算法与耗电已完善；绿线（屏幕实际亮度）右端的小圆点显得多余、容易误认为显示故障 —— 直接去掉。

### 改动（`CurveChartView`）
- 删除 `MODE_BRIGHTNESS` 下绿线右端的 `drawCircle(padL + pw, …)` 与多余的 `setStyle` 两行；
  绿色横线保留、含义不变（过渡中与实际目标分离、收敛后重合）。
- 主页面曲线图与「曲线调整」页的两张图共用同一控件，一处修改全部生效。

### 实机验证
v6.19.25（325）装机后截图：绿线干净地延伸到图表右缘、右端无圆点；无崩溃；
中文更新日志已加对应条目。

---

## v6.19.26 最低亮度卡样式对齐「手动亮度」（2026-10-11）

### 用户反馈
手动亮度换成滚轮刻度尺后，最低亮度还是老式滑块 —— 样式不统一，改。

### 改动（`AutoBrightActivity.buildFloorCard`）
- 标题行：左「最低亮度」+ 右侧当前档位（与手动亮度的百分比同位同字号）+ ⓘ（点击/长按出说明）。
- 控制件：`SliderView` → 通栏 `RulerView` 滚轮刻度尺（1~FLOOR_MAX、每格 1 档、
  `setPlain` 透明细齿 + 磁吸 0.35 + 拨轮震动），与手动亮度完全同一套参数。
- 回调语义改成「拖动中只更新读数；松手吸附停稳（done）后才写 `P_FLOOR` + 刷新服务 + 记运行日志」。
- `SliderView` 自此不再被任何页面使用（类文件保留备查）。

### 实机验证
v6.19.26（326）装机实测：拖左 1 → 24（标题行读数实时更新、底部提示「最低亮度 → 24」、
服务日志同时出现「参数刷新」）；再拖回 1 恢复原值。无崩溃，测试后已熄屏。

---

## v6.19.27 全应用文案简化：状态只留一行、去掉括号说明（2026-10-11）

### 用户反馈
功能都完善了，但文案太复杂 —— 尽量简化到一行，不要括号，详情走长按。

### 改动（文案批量 + 两处 Java）
- 状态小字只留一行：
  - 自动亮度「已开启 · 平滑过渡」→「已开启」（`AutoBrightActivity` 里的硬编码字面量）；
  - 采样时间「200 毫秒 · 两种算法共用」→「200 毫秒」；
  - 亮度缓冲「已开启 · 上升/下降 …」→「已开启」；抗干扰「已开启 · 变亮/变暗 …」→「已开启」；
  - 恒定亮度「已开启 · 波动范围 ±x%」→「已开启」；阳光屏「待命 · 阈值 8000 lux」→「待命」；
  - 睡眠调暗「睡眠时自动调暗 / 睡眠中 · 已调暗」→「已开启 / 已生效」；
  - 熄屏预调「熄屏 30 秒采光 · 立即采样」→「已开启」；页内「已开启 · 熄屏后立刻采一帧」→「已开启」。
- 二级页状态卡（亮度缓冲 / 抗干扰 / 恒定亮度 / 熄屏预调）从 2~3 行参数摘要缩成一行状态
  （`TuneActivity.render()`）；参数仍在各自数值行可见，说明照旧 ⓘ / 长按。
- 卡片标题与区块名去括号：「上升时长（变亮）」→「上升时长」、「下降时长（变暗）」→「下降时长」、
  「小变化（细微光线变化）」→「小变化」、「大变化（开灯、走到户外这类跳变）」→「大变化」、
  「波动范围（±%）」→「波动范围」、「亮度偏移（-50 ~ +50）」→「亮度偏移」、「偏移点（…）」→「偏移点」、
  「基准偏移（整体调亮/调暗）」→「基准偏移」、「中值窗 —— 挡单帧/双帧毛刺（1/3/5 点）」→
  「挡单帧 / 双帧毛刺」、阈值卡「亮度差 ≥ 量程的 15% 就算大变化」→「量程的 15%」、
  「当前：8000 lux（默认 8000）」→「8000 lux」等。
- 其他板块行副标题顺带去括号：无线 ADB 五处、充电动画两处、设置「保持后台」、首页提示两处、
  目录选择器两处空态文案。英文资源同步状态小字 12 条。

### 实机验证
v6.19.27（327）装机截图：主页各行为一行状态（已开启 / 200 毫秒 / 待命）；
亮度缓冲页状态卡一行「已开启」、阈值卡「量程的 15%」、时长卡「上升时长 / 下降时长」、区块「大变化」——
全部无括号。无崩溃，测试后已熄屏。

---

## v6.19.28 更新日志排版修复：说明通栏、编号分段（2026-10-11）

### 用户反馈
更新日志界面不好看、像有 bug：每条版本的说明被挤在版本号胶囊右边，几百字长文压成一条窄墙。

### 根因
`InfoActivity.versionRow()` 用横向布局「胶囊 + 右侧说明」—— 正文一长，右侧列只占约 75% 宽，
几百字的条目就变成一条窄墙（用户截图确认）。另：竖排容器对子视图默认 MATCH_PARENT，
第一次改动时胶囊被拉成通栏蓝条，已用显式 WRAP_CONTENT 修正。

### 改动（`InfoActivity`）
- 版本条目改为竖排：版本号胶囊独占一行（小号圆角胶囊、WRAP_CONTENT），说明文字通栏显示。
- 说明里的「①/②/③」编号：跟在 ：/；/。 之后时自动另起一行分段，长条目不再是一整块墙。
- 教程 / 实现原理页的小节、圆点条目逻辑不变。

### 实机验证
v6.19.28（328）装机截图：新版各条目均为「胶囊 + 通栏文字」，「；② …」正确换行；
无崩溃，测试后已熄屏。

---

## v6.19.29 修「更新日志第一张卡片被顶栏压住」（2026-10-11）

### 用户反馈
（截图圈出）更新日志顶部：第一张卡片和版本号胶囊被悬浮顶栏压住一半 —— 这才是之前说的「bug」。

### 根因（uiautomator 实测坐标）
标题栏占 y=0..72；第一张卡片顶部在 y=34、版本号胶囊 y=52 —— 卡片顶部 38px（约 19dp）
整个藏在顶栏下面。原因：`InfoActivity` 找滚动容器时调用
`Ui.scrollUnderTitle(this, findViewById(R.id.info_scroll))`，而 `info_scroll` 这个 id 就挂在
ScrollView 自身上，该工具方法却是从「传入视图的父链」往上找 ScrollView —— 传容器自己永远
找不到（返回 null），于是「按顶栏高度留白」整段代码从建立以来就是死代码。

### 改动（`InfoActivity`）
- 改传容器内部的 `R.id.info_box` —— 正确找到所在 ScrollView。
- 留白时机从「onCreate 里 post 一次」改成 `OnGlobalLayoutListener`：量到顶栏真实高度后再设置
  滚动容器 paddingTop（算法与全 App 顶栏一致：顶栏高 − 12dp），设置成功即注销监听。

### 实机验证（v6.19.29 / 329）
修复后 uiautomator 实测：内容盒从 y=16 → y=64（48px 留白生效）；第一张卡片顶 y=34 → **y=82**
（顶栏底 72，完整露出、留 10px 间隙）；版本号胶囊 y=100 完全可见，截图确认。无崩溃，测试后已熄屏。

---

## v6.19.30 修两处「图标画成小圆点」（2026-10-11）

### 用户反馈
偏移曲线页两个图标不对：「添加偏移点」的图标和删除弹窗「取消」的图标都成了一个白色小圆点。

### 根因
`Icons.glyph()` 对未收录的图标名兜底返回「•」（避免空白）：
- 「添加偏移点」用的名字是 `add`、删除弹窗的「取消」用的是 `close`，两个名字都没在映射表里；
- 全量筛查（扫描所有 `Ui.row / primary / switchRow / set / setFlat / dialogRow` 调用 + 78 个已收录名字）
  确认：全 App 只有这两个名字缺失，其余 40 个在用名字全部有效。

### 改动（`Icons`）
- 补上映射：`add` → U+E145（＋）、`close` → U+E5CD（×），标准 Material 字形，随包字体完整（356KB）自带。

### 实机验证（v6.19.30 / 330）
「添加偏移点」蓝色方块显示 ＋；长按偏移点弹出的删除弹窗：删除 = 垃圾桶（原就正常）、
取消 = ×（修复）。截图确认，无崩溃，测试后已熄屏。

---

## v6.19.31 最低亮度改成二级页面（2026-10-11）

### 用户反馈
主页里的最低亮度卡片（标题行 + 滚轮刻度尺）收进二级页面。

### 改动
- 新增 `FloorActivity` + `activity_floor.xml`：顶栏（ⓘ = ab_floor_info）→ 状态卡「当前档位 X」
  → 控制卡（「左右滑动调整」+ 通栏滚轮刻度尺，参数与之前一致：1~FLOOR_MAX、每格 1 档、
  细齿 / 磁吸 / 拨轮震动）。拖动中只更新读数、松手吸附停稳后才写 P_FLOOR 并刷新服务；
  控制卡长按 → 说明弹窗。
- 主页 `buildFloorCard` 换成标准入口行（`Ui.row`）：新增图标名 `brightness_low`（U+E1AD，
  按 v6.19.30 的教训先对照图标表再上）；入口行小字实时显示「X 档」（renderStatusText 内刷新）。
- 新增字符串：`sub_floor_fmt` / `floor_cur_fmt` / `floor_drag_hint`（中英同步）。

### 实机验证（v6.19.31 / 331）
主页入口行「最低亮度 / 1 档 ›」+ 新图标渲染正常；点入页面：顶栏 → 当前档位 1 → 滚轮；
拖左到 23（状态卡实时跟随）→ 拖回 1；返回主页入口行同步为「1 档」。无崩溃，测试后已熄屏。

---

## v6.19.32 新增「阶梯算法」：七挡 + 独立设置 + 边界防抖（2026-10-11）

### 用户需求
传统算法已完善；新增阶梯算法：7 挡（默认档位表由用户提供），要有和传统一样的图表展示、支持
自定义挡位、边界 ±20% 防抖；缓冲 / 抗干扰 / 睡眠 / 阳光屏 / 熄屏预调 / 最低亮度全部要有、
且「独立于阶梯亮度功能之中」（阶梯专属的一套设置）。

### 实现
- **挡位与防抖（AutoBrightService）**：7 挡 = 6 条边界（默认 5/30/150/500/2000/8000 lux）+
  每挡亮度（默认 3/8/16/27/47/75/100%）。`ladderGear()`：向上换挡要 > 上边界 ×1.2、
  向下要 < 下边界 ×0.8（±20% 防抖）；`apply()` 按算法分支：阶梯 = 挡位亮度
  （仍受最低亮度下限 / 睡眠压暗 / 阳光屏满亮约束）。
- **独立设置**：整套 getter/setter 按「当前算法」自动选键 —— `lad_soft_*` / `lad_stable_*` /
  `lad_median/band` / `lad_sleep` / `lad_sun(_lux)` / `lad_pre(_sec/_snap)` / `lad_floor`；
  传统键不动。采样时间两算法共用（按用户早前要求）。
- **图表**：`CurveChartView.MODE_LADDER` 画台阶曲线（每挡水平段 + 边界竖直连接），蓝点落当前挡亮度。
- **界面**：算法切到阶梯后控制区重建为阶梯看板（曲线图 → 缓冲 / 抗干扰 / 睡眠 / 阳光屏 /
  熄屏预调 / 最低亮度，行内交互与传统一致但落在阶梯键上）；点阶梯曲线图进新页
  `LadderActivity`「阶梯挡位」：状态卡「当前 X 档 · 场景名」、七张挡位卡（场景名 + 范围 + 亮度%）、
  点某挡改「下边界」（双行 lux 尺）或「亮度」（% 滚轮尺）、底部「恢复默认挡位」；
  Tune / Sun / Floor 子页标题带「阶梯 ·」前缀。
- **顺带修 bug**：RulerView 纯点按（没滑动）松手也发回调 → 手动亮度卡会因此误关自动亮度；
  现在没真的拖动就不回调，且手动卡只在数值确实变化（与当前系统亮度差 >1）时才切手动。
- 新增字符串 ~20 条 + 挡位名数组 + `help_ladder`，中英同步。

### 实机验证（v6.19.32 / 332，全链路）
- 切到阶梯：曲线图变台阶；日志 `阶梯：4 档（lux=442）` → `缓冲起跑：小变化档 86 → 70` →
  实际亮度 70（4 档 = 27% ✓）。
- 「阶梯挡位」页：`当前 4 档 · 一般办公室`；七挡卡与用户给的默认表完全一致。
- 编辑：4 档下边界 150 → 450 → 3/4 档行同时更新；「恢复默认挡位」一键还原（30–150 ✓）。
- 切回传统：日志 `免确认区 ±15%`（用户传统设置原封不动）—— 两套设置互不影响，自动亮度保持开启。
- 无崩溃，测试后已熄屏。

---

## v6.19.33 阶梯边界百分比控制 + 图表显示边界/防抖（2026-10-11）

### 用户需求
阶梯挡位的「上下边界」改用百分比控制，并且显示在图表里。

### 实现
- **边界改 ％ 存储**（AutoBrightService）：新键 `lad_edges_pct`，对数刻度 lux = 10^(pct/25)
  （0% ≈ 1 lux、100% = 10000 lux）；默认 {18, 37, 54, 68, 83, 98}% ≈ 原来的
  5 / 30 / 150 / 500 / 2000 / 8000 lux（1% ≈ ×1.10，取整误差 ±5% 以内）。v6.19.32 存的
  lux 边界自动按 `pctOfLux()` 迁移（不写回，直到下次编辑）。
- **编辑**：某挡「下边界」改用双行刻度尺按 % 调（RulerPicker 新增自定义单位支持：顶部
  显示「83%」而不是「lux」）；值钳在相邻边界之间保持递增。
- **图表**：每条边界一条竖线 + 顶部百分比标签（过密自动省略），±防抖幅度画成淡色死区带。
- **换挡防抖可调**：从固定 ±20% 改为可调 0~50%（默认 20），「阶梯挡位」页新增
  「换挡防抖 ±20%」行，点开用刻度尺调；`ladderGear()` 使用可调幅度。

### 实机验证（v6.19.33 / 333）
- 图表：边界竖线 + 标签 18/37/54/68/83/98% + 死区淡带全部可见；阶梯曲线 / 蓝绿线正常。
- 编辑 6 档下边界：83% → 93%（刻度尺顶部显示「83%」「93%」）→ 挡位行同步
  2089 → 5248 lux；「恢复默认挡位」还原（525 / 2089 / 8318 等）；「换挡防抖 ±20%」行正常。
- 日志 `阶梯：4 档（lux=423）` 正常；无崩溃，测试后已熄屏。

---

## v6.19.34 阶梯边界改回「lux 直接控制」（2026-10-11）

### 用户反馈
（v6.19.33 截图）「下边界」显示 37% —— 这个边界对应的就是传感器的 lux，应该直接是 lux 数据。

### 改动
- `ladderEdges()` 改回**以 lux 直接存储**（`lad_edges` 键）；迁移链：lux 键 →（百分比模式下
  存的 `lad_edges_pct` 换算回 lux）→ 原默认 {5,30,150,500,2000,8000}。设备上 lux 键仍在，
  因此恢复为精确的原始档位表（不再有 145/525 之类的取整漂移）。
- `setLadderEdge()` 直接收 lux；编辑弹窗「下边界」显示「30 lux」；刻度尺改回 lux 双行尺。
- 图表边界标签从 % 改为直接标 lux（贴边自动内收）；防抖死区淡带与「换挡防抖 ±%」（可调）
  保持不变。

### 实机验证（v6.19.34 / 334）
- 挡位列表恢复精确表：5 / 30 / 150 / 500 / 2000 / 8000 lux；3 档弹窗「下边界 30 lux」；
  刻度尺「环境光（lux）30 lux」；图表边界标签 30 / 150 / 500 / 2000 / 8000。无崩溃，测试后已熄屏。

---

## v6.19.35 阶梯算法三处修正（2026-10-11）

### 用户反馈
① 阶梯不需要「免确认区」；② 边界刻度尺行程极短、拖不动；③ 一个挡位里应该能同时调整上下边界
（相邻挡位同步即可）。

### 改动
- **去掉阶梯的免确认区**：`onSensorChanged` 的频率过滤中，阶梯模式跳过免确认区快通道 ——
  读数稳定（±2% 以内）直接放过、真变化走确认时长；阶梯的抗干扰页不再显示「免确认区」卡片
  （只留 开关 / 变亮·变暗确认时长 / 尖峰忽略）；图表上也不再画青色免确认带（传统算法不变）。
- **边界刻度尺行程修复**：新增 `RulerPicker.showLuxEdge()` —— 按区间宽度自动选「1/2/5×10ⁿ」
  步进与刻度间距（窄区间用小步进、大间距），任何边界都能舒适拖动；旧版固定 100/10 步进在窄
  区间里只有一两个刻度。
- **一个挡位同时调上下边界**：`LadderActivity` 编辑弹窗按挡位显示「下边界 / 上边界 / 亮度」——
  7 档只有下边界、1 档只有上边界；同一条边界，相邻挡位自动同步（编辑 3 档上边界 = 编辑 4 档下边界）。
- 新增字符串 `lad_edit_edge_up`（中英同步）；`help_ladder` 同步更新。

### 实机验证（v6.19.35 / 335）
- 阶梯抗干扰页：只有 开关 / 变亮 0.5 秒 / 变暗 2.2 秒 / 尖峰忽略，无免确认区。
- 4 档弹窗：下边界 150 lux、上边界 500 lux、亮度 27%；点下边界 → 自适应刻度尺（区间 31–499，
  刻度铺满、拖动顺滑）→ 拖到 200 → 3 档「30–200」与 4 档「200–500」同步更新 →「恢复默认」还原。
- 重装后重开服务：日志不再出现「稳定值反复走确认」的循环（稳定值静默直达，真变化仍按
  0.5 / 2.2 秒确认）。无崩溃，测试后已熄屏。

---

## v6.19.36 修阶梯边界刻度尺的「零头」（2026-10-11）

### 用户反馈
（截图）拖动后数值出现 3501 这种零头（应为 3500）。

### 根因
`RulerPicker.showLuxEdge()` 两处：① 细调尺的网格没按步进对齐（从 501 这种奇数起点直接起排，
值全部带零头）；② 大尺回调从 `showDual` 照搬了「携带余数偏移」（val + hold%coarseStep），
把当前值的零头一路带下去。

### 改动
- 细调尺网格按步进对齐（fMin/fMax 取整到步长网格）；大尺不再携带余数 —— 拖出来就是整步长数值；
  细调步长保证能精确落在 50/100 这类点上（实测 4000 → 细调 -500 → 3500 精确命中）。
- 已存的零头值：重新拖一下即修正；本次顺手把用户拖出来的 3501 修正为 3500。

### 实机验证（v6.19.36 / 336）
6 档弹窗下边界 3501 → 拖动（2000 → 4000 → 细调 3500）→ 完成 → 列表「3500 – 8000 lux」。
无崩溃，测试后已熄屏。

---

## v6.19.37 每个挡位加「恢复本挡默认」（2026-10-11）

### 用户反馈
每个挡位缺少恢复默认的功能。

### 改动
- `AutoBrightService.resetLadderGear(c, idx)`：把某挡的下边界/上边界恢复成默认值
  （按相邻规则钳制、保持严格递增；边界共用所以相邻挡位同步），亮度回默认百分比。
- `LadderActivity` 编辑弹窗新增「恢复本挡默认」行（sync 图标），点按即恢复 + toast
  「已恢复本挡默认」；整组默认仍用底部的「恢复默认挡位」。
- 新增字符串 `lad_gear_reset` / `lad_gear_reset_done`（中英同步）。

### 实机验证（v6.19.37 / 337）
4 档亮度 27% → 改成 40% → 弹窗「恢复本挡默认」→ 回 27% + toast；无崩溃，测试后已熄屏。

---

## v6.19.38 把「大/小变化区分阈值」画进亮度曲线图（2026-10-11）

### 用户反馈
大变化阈值只显示在设置页（「量程的 15%」），图表上没有，不直观。

### 改动
- `CurveChartView.setBigThreshold(pct)`：以绿色横线（屏幕实际亮度）为中心、上下
  ±阈值（量程 %）画一条淡色带 + 细边线，右端标「±15%」；仅「亮度曲线」视图显示
  （偏移曲线不画）。蓝点（目标亮度）落在带内 = 小变化速度，落在带外 = 大变化速度。
- 自动亮度主页刷新里每 400ms 同步「当前算法的阈值」（传统 / 阶梯各自独立），
  阈值一改图上立刻跟着变。
- `help_soft` 与英文帮助同步补充说明。

### 实机验证（v6.19.38 / 338）
阶梯模式下曲线图：绿线上下淡色带 + 「±15%」标注清晰可见；无崩溃，测试后已熄屏。

---

## v6.19.39 阶梯亮度缓冲改用「挡位距离」判定快慢（2026-10-11）

### 用户反馈
阶梯的亮度缓冲用「量程 %」判大/小变化不合适 —— 应按挡位距离：上下相邻一个挡位 = 小变化，
超过一个挡位 = 大变化。

### 改动
- `AutoBrightService.apply()`：阶梯分支记录「旧挡位 → 新挡位」的距离，
  `ladLegBig = |Δ挡位| ≥ 2`（首次判定 oldGear<1 视为大变化，快速归位）；起跑 / 改向都改用
  这个判定；传统算法保持原来的量程 % 规则。
- 阶梯的缓冲页去掉「大变化阈值」卡片（TuneActivity 按算法门控）。
- 图表上的 ±% 淡色带只在传统算法显示（阶梯没有这个概念）。
- `help_soft` / `help_ladder` 同步说明。

### 实机验证（v6.19.39 / 339）
把 4 档下边界拖到 350 → 环境光 255 触发 4→3 换挡 → 日志：
「阶梯：3 档（lux=255）」→「缓冲起跑：小变化档 70 → 42」—— 相邻一挡 = 小变化 ✓；
随后用「恢复本挡默认」还原（用户的 6 档 3500 下边界也已确认无丢失）；
阶梯缓冲页无「大变化阈值」卡片、图表无 ± 带（截图确认）。无崩溃，测试后已熄屏。

---

## v6.19.40 新增「熄屏显示（AOD）」（2026-10-11）

### 需求
用表盘截图当全屏 AOD：熄屏后自动显示、随环境光调亮度、防烧屏、时段控制、充电暂停。

### 实现
- `AodService`（前台服务）：监听 `ACTION_SCREEN_OFF` → 条件判断（总开关 / 时段 / 充电暂停）
  → 拉起 `AodViewActivity`；每分钟 `:00.4` 触发 `captureRefresh()`：AOD 页面隐身 ~1 秒 →
  `LocalAdb` 对 127.0.0.1:5555/6776 执行 `screencap -p <外部目录>/aod_face.png` → 恢复显示新图
  （抓不到静默保留旧图）。
- `AodViewActivity`：黑底 + `ImageView(fitCenter)` + 数字时钟兜底；KEEP_SCREEN_ON /
  SHOW_WHEN_LOCKED / TURN_SCREEN_ON；轻触 / 返回 / Home 退出。
- 亮度：固定档（1~255）或随环境光 1~40 档（`WindowManager.LayoutParams.screenBrightness`）。
- 防烧屏：每分钟随机 ±4/±8/±16 px；时段：默认 23 时~7 时（支持跨零点）。
- 佩戴代理：V1 用「充电状态」（在充电座 = 未佩戴）暂代佩戴检测。
- 设置页 `AodSettingsActivity` + 首页第 2 页整行入口 `tile_aod`。

### 实机验证（v6.19.40 / 340）
开关可拉起前台服务、设置页渲染正常；**熄屏后 AOD 未接管** —— 定位到两个原因：
① 重装后应用处于 stopped 态，且系统限制后台拉活动；② 缺 `android.permission.WAKE_LOCK`，
服务无权限点亮屏幕。另发现：手表此充电座上（USB 供电）时「充电时暂停」按设计拦截。

---

## v6.19.41 AOD 接管修复 + 表盘图自由选择（2026-10-12）

### 用户反馈
熄屏后 AOD 没起来；担心表盘图只能靠无线 ADB 抓。

### 改动
- Manifest：补 `android.permission.WAKE_LOCK`；`AodViewActivity` 改为 show-when-locked
  （`exported=true` + 透明主题，便于调试拉起）。
- `AodService.wakeLock()`：熄屏广播后用 `SCREEN_BRIGHT_WAKE_LOCK | ACQUIRE_CAUSES_WAKEUP`
  点亮屏幕再 `startActivity`；12 秒兜底释放；`onDestroy` 释放。
- `AodViewActivity`：`onResume` 里同样拿唤醒锁（15 秒，`wakeFree` 4 秒后优先释放），
  屏幕由 `FLAG_KEEP_SCREEN_ON` 接管；新增 `SCREEN_OFF` 看守与 `touched` 标记。
- 新增「选择表盘图」：`FilePickerActivity` 选图 → 复制到 `aod_face.png`
  （`copyAsAodFace`，解码校验）——不依赖 adbd 的可靠来源。
- 表盘图上叠加「实时时间」：底部半透明底衬小条，每 5 秒刷新、与图片一起做防烧屏偏移
  （截图里的指针是冻结的，时间看这行；分钟级重抓仍由服务在 :00 尝试）。
- `Icons` 补 `image` / `photo` 字形映射（此前未映射会画成小圆点）。
- 更新日志 / 教程 `help_aod` / 英文同步。

### 实机验证（v6.19.41 / 341）
- 熄屏 → 7 秒内 `mCurrentFocus=AodViewActivity`、`mWakefulness=Awake`，屏幕被点亮 ✓
- 表盘图（`screencap` 抓的真表盘）+ 底部实时时间「00:05」显示正常 ✓
- 防烧屏偏移生效（两次截图画面有像素级位移）✓
- 轻触退出 → 回 launcher、无崩溃 ✓
- 结论：adbd 在线时 `screencap` 抓取链路可用（实测 72KB PNG）；无 adbd 时用「选择表盘图」
  或数字时钟兜底。

---

## v6.19.42 屏幕捕获调研与降级（2026-10-12）

- 为了实现"不用 adb 抓表盘"，接入系统屏幕捕获（MediaProjection）授权路径；
  实机检测发现本机固件把 `media_projection` 服务与授权框整个裁掉了
  （`service list` 无该服务、HeySystemUI 无 MediaProjectionPermissionActivity、
  `am start` 报 does not exist；`resolveActivity` 返回的是 ROM 重定向假象）。
- 处理：`ScreenCap` 支持性检测改为 `ServiceManager.getService("media_projection") != null`，
  不支持时自动隐藏「屏幕捕获授权」入口（带完整投影服务的固件会自动启用）。
- 分钟刷新在无任何抓取通道时不再做"隐身"动作（`capture skip: no adbd`），避免空闪。

## v6.19.43 AOD 每分钟刷新定稿（无线 ADB 路径）

- 流程定为「AOD 短暂退场 → 真实表盘重新绘制（当前时间）→ adbd screencap → 回到 AOD」；
  实测"露出约 1 秒"即可拿到干净新画面（秒针位置与真实时间一致）。
- 抓图从每分钟 :00 前 0.6 秒开始，截图落在 :00 附近（指针压在整点刻度）；
  首次熄屏显示也会先抓一张。前提：仅有 adbd 通道时生效。

## v6.19.44 新增「合成表盘」——不用 adb 的 AOD（2026-10-12）

### 发现的原理
OPPO 表盘 APK（/system/app/WatchFace*、/data/app/WatchFace*）自带
476x402（或 430x372）的**分层素材**：底图 `bg.png` + 独立 `ic_hand_hour/minute/second.png`
（也有 `bg_style_preview_0.png` 等预览图）。把素材抽出来按时间旋转指针 = 实时表盘，
**完全不需要抓屏**。

### 实现
- `FaceArt`：枚举 `com.heytap.wearable.watchface.*` 表盘包 → 从 APK 抽取素材到
  filesDir/face/{bg,h,m,s}.png（776/430 两个尺寸目录、多候选名兼容）。
- `FaceView`：自绘表盘 —— 底图 + 每秒重绘的三根指针（含秒针）；
  注意 Android `Matrix.post*` 是前乘，矩阵按 逆序书写（详见类内注释）。
- `AodFaceActivity`：表盘列表（中文名 + 当前使用中标记）→ 点击抽取并应用。
- `AodViewActivity`：合成就绪时优先用 FaceView（含防烧屏偏移、隐身兼容）；
  `AodService.captureRefresh` 在合成模式下直接跳过（不再抓屏）。
- 选图片/抓图会退出合成模式（图片优先）；「合成表盘」入口在熄屏显示设置页。

### 实机验证（v6.19.44 / 344）
- 用「健康刻度」表盘验证：合成结果与真实表盘一致（含 STEPS/KCAL 刻度盘底图），
  时针/分针/秒针位置与真实时间逐秒吻合（同秒位离线复现对比确认）；AOD 上实时走动 ✓
- 表盘列表 34 个中文表盘名正常，选中即应用（"当前使用中"标记）✓

### 已知限制：无法自动识别"系统当前表盘"
三条路都被 OPPO 签名权限堵死（实测）：
1. `EngineWfProvider`（content://com.heytap.wearable.provider.watchfaces）——
   需要 `heytap.wearable.permission.watchface.INVOKE_WATCH_FACE_API`（signature|privileged）；
2. `WatchFaceApiService`（导出服务）——同权限；
3. Settings 仅有 `wf_is_show` / `watchface_uuid`（空），无当前表盘标识；
   APK 访问时间（atime）也被挂载参数冻结。
→ 结论：三方应用读不到系统当前表盘，需用户在工具箱里手动选一次（2 步）；
   未来可用"无障碍读表盘选择器界面"做旁路跟随（需用户授权读取屏幕内容）。

## v6.19.45 「跟随表盘变化」——零 adb 自动跟随（2026-10-12）

### 实机发现（换表盘实验）
- 换表盘后：Settings（system/secure/global）**无任何变化**；/sdcard（含 HeyTap 树）**无新文件**
  （注意：本机 toybox `find` 在 /sdcard FUSE 上不可用，需用 `ls -lat` 验证）；启动器数据库
  `EngineWfProvider` 与 `WatchFaceApiService` 均为 signature 权限 → **静默信号不存在**。
- **但系统表盘选择器把"当前浏览的表盘名"暴露为文字节点**（如"健康刻度"，uiautomator 可读）
  → 无障碍可以读到 → 这就是零 adb 的自动跟随通道。
- 选择器交互：长按表盘打开；左右滑浏览（名字实时更新）；**点击=选中生效并关闭**；
  BACK 不会退出。选择器打开时显示的即当前表盘，可作为"当前表盘"的读取口。

### 实现
- `accessibility_service.xml`：加 `typeWindowContentChanged` +
  `flagRetrieveInteractiveWindows` + `canRetrieveWindowContent=true`。
- `NsxAccessibilityService`：监听 launcher 的事件 → 在窗口树里找"已安装表盘名"
  （FaceArt.labels 缓存）→ 记录"最后看到的表盘名"；当该文字消失（选择器点选关闭）时，
  自动调 `FaceArt.extract` 把合成表盘切到同名表盘。只开启于「跟随表盘变化」开关
  （AodService.P_FOLLOW，默认开）；日志 tag `NsxFollow`。
- AOD 设置页新增开关「跟随表盘变化」（sync 图标，默认开）。

### 实机验证（v6.19.45 / 345）
- 打开选择器：`picker shows: 健康刻度`；滑到 Re-Ana-Digi：`picker shows: Re-Ana-Digi`；
  点击后：`follow -> com.heytap.wearable.watchface.reanadigi ok=true`，工具箱 AOD 同步切换 ✓
- 反向切回：`follow -> ...healthscale ok=true` ✓（两个方向都验证）
- 注意：选择器偶发"点击未生效"（settling 竞态）时跟随也不会误切——
  名字没消失就不触发；最终状态与用户点击的面一致（自纠正）。

## v6.19.46~48 跟随修复 + AOD 悬浮窗架构（2026-10-12）

### v6.19.46 跟随不生效修复
- 根因：无障碍扫描没过滤"可见节点"，选择器残留的旧名字节点被优先读到
  （实测：滑到 Re-Ana-Digi 后扫描又读回"健康刻度"→ 应用错表盘 = "already current"）。
- 修复：只认 `isVisibleToUser()` 的节点 + 取最靠近屏幕顶部中央的名字；
  提取素材改为"四件全部找到才写文件"（防缺件表盘覆盖坏旧素材）。实测双向跟随通过。

### v6.19.47~48 AOD 秒出、不再闪表盘（页面 → 系统悬浮窗）
- 实测：本机系统把 App 活动显示延后 ~4.5 秒（连已存在实例也一样），
  所以"熄屏后先闪几秒表盘再进 AOD"用页面方案躲不开；变体实验（不提前亮屏）
  还会导致 AOD 页 resume 后立刻被 pause、回不到前台。
- 最终方案：AOD 改由服务用 **TYPE_SYSTEM_ALERT 悬浮窗**全屏盖屏（我们有悬浮窗权限），
  熄屏后 **~0.3 秒**就位（实测 284ms/268ms），屏幕亮起时 AOD 已就位、零闪表盘；
  支持合成分针表盘（FaceView）、静态图兜底、底部实时时间、亮度窗参、
  点按退出（3 秒冷却防回弹）、真实亮屏（表冠/抬腕）自动收起 AOD。
- 过渡：页面版保留淡入；悬浮窗版本身即"无缝盖屏"，无需过渡。

## v6.19.49~53 与「艾凡熄屏」对齐（2026-10-12/13）

### 参考应用分析（艾凡熄屏，ifvx.com）
- 包名伪装为 `com.heytap.wearable.flashlight`（手电筒），内部类为
  `com.ifvx.wearable.watchaod.*`，通知通道 `watch_aod`，版本 v1.0.8。
- 权限：WAKE_LOCK / DISABLE_KEYGUARD / FOREGROUND_SERVICE / 无障碍服务；
  **没有拿到 DEVICE_POWER**（签名级不给）→ 不直接控制屏幕电源。
- dex 里有 `AlphaAnimation`、`SCREEN_OFF`/`SCREEN_ON` 监听 → 模型 =
  **接受熄屏 → 短暂黑屏 → 唤醒锁重新点亮 → AOD 淡入**，不做"对抗熄屏"。

### 移植到本应用（v6.19.53）
- 移除冷却与"免疫"逻辑：每一次 SCREEN_OFF（捂屏/按键/超时）都触发
  `wakeLock + aodWakeup`；AOD 已在时重播淡入（420ms）。
- `SCREEN_ON` 时若 AOD 已在 → 重播淡入（呈现"短暂黑屏后渐变亮起"）。
- 淡入只作用于内容层（底衬保持全黑），不会在渐变过程透出真实表盘。
- 实测：熄屏 0.27s 出 AOD；捂 AOD 可熄屏、黑屏后 AOD 自动回来；
  "关屏→立即点亮→再熄屏"连续三次全部触发（旧版 3 秒冷却误拦的问题已除）。

## v6.19.54 时序修正：先铺 AOD 再点亮（2026-10-13）

- 用户报"每次从表盘熄屏都先亮一下表盘再进 AOD"：根因是唤醒时序 ——
  旧版在 SCREEN_OFF 后立即 `wakeLock()`（屏幕开始重亮），而 AOD 悬浮窗在 +250ms 才铺，
  屏幕"热亮"很快时就闪出真实表盘。
- 修正：SCREEN_OFF 后**不点亮**；先 showOverlay（屏幕保持黑），
  再 `lightAfter(220ms)` 点亮 —— 屏幕亮起时 AOD 已就位。
- 连拍实测（熄屏后 1.4s/1.9s/2.3s）：纯黑 → AOD 淡入中 → AOD 完成，
  全程无表盘画面 ✓（与艾凡熄屏"短暂黑屏后渐变亮起"一致）。

## v6.19.55 单次淡入 + 重亮节流/看门狗（2026-10-13）

- "AOD 闪两下"根因：淡入播了两次（showOverlay 一次[屏黑不可见] + SCREEN_ON 重播一次）
  → 观感"出现→闪一下→再现"。修正：铺窗时不作动画、内容层 alpha=0；
  淡入只在屏幕真正亮起时播一次（1.5s 去重门限）；内容层含表盘+时钟一起淡入。
- "被捂灭"根因：重亮太急（+470ms 就点亮），手没拿开时被系统再熄，产生连闪/看着像灭掉。
  修正：铺好 AOD 后 +650ms 再点亮；`lightAfter` 带 1.2s 节流 + 2.2s 看门狗
  （屏幕仍未亮则慢节奏再试）→ 手没拿开不连闪、手一拿开必然亮起。
- 连拍实测：熄屏 1.4s 黑 / 2.0s 黑 / 2.5s AOD 单次淡入 / 3.4s 稳定；
  捂 AOD：1.8s 黑 / 2.7s AOD 回来（无二次闪烁）。

## v6.19.56 捂屏节奏修正（据实机全量日志，2026-10-13）

### 实锤发现（用户真实捂屏期间的 PowerManager 日志）
```
01:56:01.0 捂屏 → Going to sleep (sleep button)
01:56:01.3 NsxAod: re-light → 1.6s 亮起
01:56:03.0 Going to sleep (sleep button)   ← 手还捂着
01:56:04.2 re-light → 05.5 又被杀 …（每 ~2 秒一轮）
```
→ **捂屏检测在屏幕被点亮后每 ~2 秒会再杀一次**；旧版以 2.2 秒对打 = 连闪/被捂灭的根源。
另：实测真实捂屏时系统**没有**发出 `COVER_HAND_COMPLETE`（注册表里有、实际不发），
因此不能依赖该广播判断捂屏。

### 修正
- `fightDelay()`：若上一次点亮在 4 秒内被系统再熄（判定"被捂打架"）→ 放慢到 **4.5 秒**才试一次；
  正常熄屏仍走 **0.65 秒**快速拉起。aodWakeup / aodRetry / 看门狗统一使用该节奏。
- 实测（连压 3 次熄屏）：灯光节奏自动切换到 4.5s、屏幕最终保持点亮、AOD 稳定。

## v6.19.57~58 熄屏拉起机制重做（2026-10-13）

### v6.19.57 照搬艾凡（反汇编确认其真实逻辑）
- 反汇编 `com.heytap.wearable.flashlight`（艾凡熄屏）确认：其核心 = 
  `SCREEN_OFF → startActivity(AOD页, NEW_TASK)`；AOD 页 `onCreate` 里
  `FULL_WAKE_LOCK|ACQUIRE_CAUSES_WAKEUP` 4 秒 + `setTurnScreenOn(true)` 自己点亮；
  标准启动模式 = 每次熄屏一个全新实例；无对抗、无冷却、无兜底。
- 本机实测：纯活动方案（不带服务侧唤醒）会被系统"跳过"（屏幕保持黑、焦点回到桌面），
  与艾凡未武装时的表现一致 → 在本 ROM 上改用 v6.19.58 的悬浮窗 + 看门狗方案。

### v6.19.58 悬浮窗 + 「永不掉链」看门狗（最终方案）
- SCREEN_OFF → `showOverlay()`（屏幕仍黑，先铺好）→ 250ms 后 `wakeLock()` 点亮。
- `ensureTick`：每 2.5 秒检查一次 —— AOD 还在而屏幕被灭（捂屏检测每 ~2 秒杀一次）
  → 立即重新点亮；**永远重新武装**（旧版"一次性链条"会被节流掐断 → 捂灭后一直黑，已弃用）。
- 淡入仍只在"屏幕真正亮起"时播一次（1.5s 去重）。
- 实测：连续 4 次熄屏模拟捂屏击杀 → 屏幕保持点亮、AOD 稳定；正常熄屏 0.02s 铺好+点亮。

## v6.19.59 提速（2026-10-13）
- 看门狗周期 2.5s → **1.2s**；首亮延迟 250ms → **150ms**。
- 效果：正常熄屏 ~0.2s 进 AOD；被捂灭后 **≤1.4s** 必被拉回（点亮本身 ~0.1s）。
- 实测：3 次连续击杀下 display 持续 ON、AOD 稳定。

### 为什么不能"原样拷贝艾凡的 dex"
1. 其代码重度混淆（类/方法名均为 Unicode 符号），无源码可抄；
2. 其字节码内嵌的是**它自己的资源 ID**，嵌入我的 APK 会与我的资源表冲突（运行时崩）；
   连它的服务自检（无特定 tag 启动就自杀）都需要配套入口，整体嵌入不可行；
3. 本 ROM 对两套 App 的启动策略不同（我的活动启动会被系统跳过，必须持唤醒锁先行点亮），
   所以"同一份代码"在两边行为也不会一致。
→ 采用"机制级复刻"：SCREEN_OFF→拉起、被灭→再拉、无对抗，并用永不掉链的 1.2s 看门狗实现。


## v6.19.65 单 APK AOD 引擎接线（2026-10-14）

把 10-13 中断的 `WatchAodService` + `WatchAodActivity`（「单 APK AOD」：把艾凡熄屏的
SCREEN_OFF→拉起全屏活动的机制在工具箱内原生重写）接进正式构建，**取代**
`AodService` + `AodViewActivity`。旧引擎代码保留不删（可随时切回）。

### 改了什么
- **清单**：登记 `.WatchAodActivity`（`singleInstance` + `excludeFromRecents` +
  `showOnLockScreen` + `turnScreenOn` + 黑底全屏主题）与 `.WatchAodService`。
- **入口改接**：`BootReceiver` / `MenuActivity.onResume` / AOD 设置页开关
  （`start` / `stop` / `isServiceRunning`）全部指向 `WatchAodService`；旧引擎启动点已清零。
- **状态桥**：`WatchAodActivity` 新增 `static volatile sVisible`（语义同旧
  `AodViewActivity.sVisible`）；`AutoBrightService` 4 处、`NsxAccessibilityService`
  跟随表盘刷新 1 处全部改读新引擎 —— 否则 AOD 期间自动亮度会抢屏、跟表盘会静默失效。

### 真机实测（watch 6430b39e）
| 项 | 结果 |
|---|---|
| 熄屏 → AOD 显示（从别的应用熄屏） | **662ms**（`Going to sleep` → `Displayed +248ms`） |
| 熄屏 → 活动 START（从桌面熄屏） | **251ms**，点亮 +276ms |
| 首屏渲染 | 合成表盘正常（黑底 / 指针 / 副盘；按设计不画秒针，每分钟一跳） |
| 开关 / 开机 / 打开应用自愈 | ✓ 前台服务 `isForeground=true`、通道 `nsx_watch_aod` |

### 实测发现的缺陷与修复（本次关键）
AOD **显示中**再熄屏（＝真捂屏）时，本机 ROM 的盖屏/睡眠流程会把桌面拉到前台：

    21:09:55.658 START .../.WatchAodActivity from uid 10075
    21:09:55.666 Waking up from sleep (reason=turnScreenOnFlag)      ← 屏幕已亮
    21:09:55.688 START .../com.heytap.wearable.launcher/.Launcher    ← +22ms 桌面抢走焦点

结果用户看到的是**表盘而不是 AOD**（此后 10 秒焦点一直在 Launcher）。这正是
v6.19.53/57 记录过的那场「约 300ms 竞速」。

**修复**：照搬 `AodService.reassertAod()` 的真机实测参数 —— 熄屏后**立即拉起一次**
（抢速度）＋**+800ms 反顶一次**（等桌面就位后抢回前台，节流 1500ms）。判据用
`sVisible` 而非「活动是否存在」，因为活动会被压到桌面后面而仍然存在。

修复后连测 3 轮捂屏：

    第1轮 AOD/Awake ✓   第2轮 AOD/Awake ✓   第3轮 +0.7s=Launcher → +2.7s=AOD ✓

第 3 轮直接拍到了竞速过程：桌面先赢 0.7 秒，反顶把它抢了回来 —— 证明这一步必需。

### 仍未做的（已知，非本次范围）
- 旧引擎的**每分钟 :00.4 adb 重抓表盘**没有迁移（新引擎走合成表盘/静态图，不需要）；
  「立即抓取表盘」按钮不受影响（`captureNow` 自包含，只用 LocalAdb + 偏好设置）。
- 旧引擎的**系统悬浮窗兜底**没有迁移 —— 实测本机不再需要（最快路径 276~662ms）。
- 重装 APK 会杀掉前台服务；自愈入口目前只有 `MenuActivity.onResume`
  （开机广播与打开应用都会恢复，但直接进 AOD 设置页不会）。

---

## 2026-10-14 夜间：防烧屏、星期映射、崩溃修复、style0.bin 接入

装机版本：**6.19.65 / versionCode 388**（含本节全部改动；381~387 为过程中的中间版本）。

### 1. 防烧屏（本次改动最多的一块）

**原先的问题**：直接平移整屏内容 → 推出屏幕的一侧被裁断、留出的一侧露黑，用户看到「边缘崩坏」。

**现在的做法**（`AodContentView.shift()`）：

1. **先整体缩小，再偏移**，顺序不能反。缩小量按"最大偏移也不出界"算：
   `s = min(1 - 2*amp/宽, 1 - 2*amp/高)`（`amp = 幅度 × density`）。数学上永不超出屏幕。
2. **缩放后把其中一条边推到贴住屏幕边缘**（左/右/上/下随机挑一条），另一轴继续随机偏。
   观感是「满屏画面 + 一侧黑边」而非「四面镶一圈黑边」；像素位置仍在持续变化，防烧屏目的不变。

**「偏移掉的区域画面崩坏」的根因**（用户报告，已修）：

`AodOverlay` 原来把 `AodContentView` **直接加进 WindowManager**，它自己就是窗口根视图。
一缩放/偏移，让出来的区域**没有任何东西盖着** → 透出窗口后面的桌面/表盘 = 用户看到的崩坏。

修法：加一层**不缩放的纯黑 `FrameLayout` 容器**（`root`），窗口挂容器、容器挂内容，
缩放只作用于内容。（活动路径 `AodScreenActivity` 本来就有这层黑底，所以只有悬浮窗路径出问题。）

**开关**：设置页第二屏「防烧屏偏移」行（旁边 ±4 / ±8 / ±16 三档幅度）。
关掉时 `shift()` 走 `amplitude=0` 分支 → **scale=1、零偏移 = 1:1 原样渲染**，便于和官方对照。
本次改动让它**切换后立即生效**（原先要等下次熄屏才重画），三处补了重算：
`AodSettingsActivity`（开关回调）、`AodOverlay.refresh`、`AodScreenActivity.refreshIfVisible`。

> **开发建议**：调试渲染时把防烧屏关掉。它会整体缩放约 4% 并随机偏移 ±8px，
> **开着它做像素级测量会量出"偏大""偏移"这类假故障**（本任务为此误判过三次）。

### 2. 星期环显示前一天（off-by-one）

**症状**：星期环高亮的是前一天（周三显示 TUE）。机主在真机上确认。

**根因**：`FaceView` 里 `WEEK_IDX = {0,6,0,1,2,3,4,5}` 按「week_0 = 周一」建立映射，
但素材的真实约定是 **week_0 = 周日**。

**证据链**（离线量素材 + 真机确认）：

- 素材 `week_0..6` 的高亮角度依次为 **1°/56°/111°/164°/218°/266°/312°**（间隔约 51.4° = 360/7）
- 与表盘环上的标签顺序 `WED→THU→FRI→SAT→SUN→MON→TUE` 逐一对上
- 机主实测「周三点亮 TUE」→ 对应 `week_2 = 111° = TUE` → 故 `week_3 = WED`
- 即 **索引 = `Calendar.DAY_OF_WEEK - 1`**

修后真机实测高亮方位角从 ~111°（TUE）变为 **153°**（期望 WED=164°，差 11° 在环心估计误差内），
**距 TUE 的 111° 差 42°，远超噪声**；机主已确认正确。

### 3. AOD 崩溃：没有模块组的表盘必崩

**症状**：切到 `uranusdial` 后 AOD 反复崩溃。

```
java.lang.NullPointerException: Attempt to get length of null array
    at com.watch.nativesettings.FaceView.drawMods(FaceView.java:206)
```

**根因**：`private Bitmap[][] mods;` 是**裸声明**，只有 `if (!p.mods.isEmpty())` 分支才会赋值，
所以**任何模块组数为 0 的表盘**（uranusdial 就是）都会在 `mods.length` 上 NPE。

**修法**：`digits`/`mods` 都初始化为空数组，`drawMods` 里加 `p.mods == null` 兜底，
并用 `Math.min(mods.length, p.mods.size())` 定上界。

**连带修掉一个自己引入的回归**：`digits` 从 null 变成空数组后，`if (digits != null)` 恒为真，
指针表盘会误入数字分支并越界。判据改成 `digits.length > 0`（`load()` 里的可用性判断同理）。

> 这个 NPE **离线测试测不出来**——离线只跑解析 + 合成图，不走 `FaceView.onDraw` 这条真实路径。
> 离线验证覆盖的是解析器，不是渲染器。

### 4. `style0.bin`：官方的 AOD 渲染控制数据（已解出）

`assets/mcu-<高>x<宽>/style<N>.bin` 是给手表**常显协处理器（MCU）** 用的数据 ——
OPPO 的 AOD 就是它画的。格式已解出（**未压缩、未加密**），详见 **`verify\STYLE0_FORMAT.md`**、
解码器 `verify\style_decode.ps1`、以及 OPPO 自家写盘类的反编译源码 `verify\style_decode_evidence\`。

```
[0]  24B 全局头 {u32 magic, u32 widgetNum, u32 secondHeadLen, u32 datLen, ...}
[24] 记录表：widgetNum 条，每条 = 24B WidgetHead + 体（头里 u16 mLength 是本记录总长）
[24+secondHeadLen] 数据段 = 图像块首尾相接
     图像块: u16 w, u16 h, u16 fmt, u16 res, u32 size(=光栅+4), u8[size-4] 光栅, u32 crc32
文件长 = 24 + secondHeadLen + datLen      ← 56/56 样本成立
```

类型：1=StaticPic、2=RotationPic、3=IndicatorPic、10=TimeTemplate、13=GroupText、15=Jump 已确证；
**5/6/7/11/14 未确证**（遇到即跳过）。已跑通 33/34 个表盘共 56 个文件，结构自检与 503 块 CRC 全过。

**它比"从预览图反推坐标"准确得多**，而且给出反推拿不到的东西：

- **数字槽是逐槽错落的**：`officialbignumbers` 四槽 x=**18/110/202/294**（严格等距 92）、
  字形 **92×276**、**逐槽 y = 70/56/84/70**（刻意的高低起伏；以前渲染端只有一个 `dy`，结构上画不出）
- **底部日期行一直都在**：`type=13 GroupText @ (0,406)`，4 个子文本框 —— 以前误判为"动态文本，plan 里没有"

**增量 1（已接入）**：新增 `StyleBin.java` 纯解析；`FacePlan` **按项**优先采用 style 数据
（数字槽只在「单行 4 槽 + 字形数 3/10/6/10 + 同尺寸 + 等距」时采用；模块坐标只在唯一匹配时覆盖），
其余保留反推值；plan.txt 只**新增** `digit_y0..3` 与一行 `# style:` 注释，**已有字段名一个没删没改**。
离线比对 34 个 APK / 56 个文件：**9114/9114 字段零不一致**；31 个表盘的 plan 除注释外逐字节不变。

**增量 2（本次）**：`FaceView.drawDigits` 真正使用 `digit_y0..3`（缺项回退统一 `dy`），
冒号取第 2、3 槽 y 的中点。

> 顺带纠正一个数据错误：原先 plan 里的 `digit_pitch=87` 是在缩略图上粗量的（那组 18/112/207/294
> 相邻差是 94/95/87，本身就非等距）。官方预览实测墨迹带 18/111/203/294、间距 **93/92/91**，
> 与 style 文件的 **92** 一致。`digit_w` 也由 90 修正为 92。

### 5. 排查探针（新增，出问题先看这两个）

应用会在 `/sdcard/PalmTools/` 下留两份文件（外部存储不可用时静默跳过，不影响主流程）：

| 文件 | 内容 |
|---|---|
| `plan_debug.txt` | **设备上真正生成的 plan**（应用私有目录的 plan.txt 在非 debuggable 机器上 `run-as` 读不到） |
| `draw_debug.txt` | **渲染端实际算出来的几何量**：viewW/H、artw/arth、rx/ry、k、ox/oy、digit 各项、位图尺寸、最终字形盒 |

这两个探针把"plan 里写的"和"渲染端算的"分开暴露出来，是定位渲染问题最快的入口。

### 6. 两条路线（用户已定）

1. **跟随表盘**：用 `style0.bin` 的权威布局，渐进完善（增量 1+2 已完成）
2. **内置模板**：把艾凡（AiFan）的样式做成内置模板，与"跟随表盘"可切换

艾凡共 **12 套样式**：`Girl人像 / 简约大数字-实 / 简约大数字-空 / 简约数字-空 / 简约问候语 /
蒙特塞拉复刻 / 果风大数字 / 蒙特塞拉-空心 / 简约指针-方 / 简约指针-圆 / 官方息屏复刻 / 默认息屏`。
字体等素材在艾凡 APK 的 `assets/font/`（约 20 个 ttf/otf），可复用。

### 7. 尚未处理的（已知）

- **表盘小功能还是空的**：步数、卡路里、心率、温度/天气 —— 数据源调研进行中。
  电量与星期已经在读。
- `type 5/6/7/11/14` 的记录语义未确证（132 条，分布见 `verify\stylebin_test\EVIDENCE.md`）
- 数字表盘只有**单行 4 槽**走 style 路径；两行 HH/MM 的表盘（sportsnumber、swellnumber、
  diptyque、foldoverfigure）仍走反推 —— 渲染端 `dx/dy/pitch/gap` 模型表达不了两行
- `StyleBin` 里的字形位图（92×276 ALPHA8）没有导出，仍用 res 里的 `num_*.png`（90×276），
  所以 `digit_w` 90→92 时字形被横向拉伸约 2%。若要消除，改成「布局用 style、宽高用素材」
- `uranusdial` 的**边缘碎片**：离线合成图是干净的、设备上有碎片；怀疑与那个 402×944 的遮罩层有关，未定论

---

## 2026-10-15：布局来源升级为「表盘自带引擎」+ 小功能可显示 + 12 套模板

装机版本 **6.19.67 / versionCode 396**。这一节的结论细节见
`verify\AOD_项目进展.md`（权威进展记录，含逐项验收与明确没验到的）。

### 1. 每个表盘 APK 都带着它自己的官方引擎类（35/35）

锚点 `WatchFaceServiceImpl.createEngine()`，类名被 R8 保留（配置 JSON 用它命名），
所以**混淆的表盘也能找回**（healthscale → `c.d.a.b.a.c`）。引擎里写着每个元素的坐标、字号、颜色、字体与绘制公式。

> **别搞混两条路**：引擎类 = **正常显示**路径（源码在 APK 里）；
> `style0.bin` = **AOD** 路径，读方在 **MCU 固件**里（全工作区 259 个 dex 都扫过，确证不存在）。
> 我们复刻 AOD 画面，但**元素布局照正常显示引擎的版式**。

### 2. ⚠️ 坐标是 `R.dimen` 且按屏幕尺寸分档 —— 读错档会静默错位

`values/`、`values-360x320/`、`values-430x372/`、**`values-476x402/`**（我们手表用这一档）。

| dimen | 默认档 | 目标档 | 差 |
|---|---|---|---|
| `battery_y`（healthscale 电量环） | 192 | **188** | 4px ← 旧「预览 vs APK 差 4px」悬案的真正成因 |
| `step_text_y` | 247 | **129** | **118px** |

**防线**：生成器唯一取值入口 `pick()` 取不到目标档就 `die()`（注释明写不许写成 `.get(PROFILE, {})`）；
**`PROFILE` 按包名取**（`sportsnumber` 是 `430x372`）；**陷阱足迹报告**主动列出所有「默认档 ≠ 目标档」的 dimen。

### 3. 布局来源优先级与"能不能套用"的判据

> **引擎 dimen（目标尺寸档） > `style0.bin` > configs JSON > 预览图量取**

覆盖表 `FaceEngineLayout.java`（**每行带 `文件:行号` 可审计**，分 A/B/L 三档证据强度）。
**语义判据**：渲染端锚点语义必须与引擎 `drawText` 一致才能覆盖 ——
`bat_*`/`date_*` 都是「居中锚点 + 基线」⇒ 覆盖；
我们的 `step_*`/`kcal_*` 用「墨迹顶边锚点」，换算需运行期字体 ascent（规划端拿不到）⇒ **不套用**。

### 4. 素材栈与档目录

- 两套素材栈（`mcu-476x402` / `mcu-430x372`）：**35 行里 29 行两栈同分、全靠平局判据赢**，
  所以"掉一个组"就整张表盘换坐标系。`group()` 已放宽到 **1px 容差**（渲染端用每帧自己的位图尺寸，差 1px 不画错）
- **判别口诀**：rank0 的**被拒组数非空 ⇒ 规则问题（该修）**；**被拒组为空且分数 0 ⇒ 素材缺失（不该修）**
- 档目录已从"写死两条"改成**声明表**：`476x402`/`430x372` = `CANVAS`；`496x378`/`360x320` = `SUPP`
  （**只登记、不当画布**，进 plan 必须逐条准入，本批为空）
- **跨档混用 = 拒绝，不换算** —— 两档长宽比不同，不存在统一缩放，任何换算都是凑近似值

### 5. 表盘"小功能"

| 数据 | 来源 | 状态 |
|---|---|---|
| 电量 | `ACTION_BATTERY_CHANGED` 粘性广播（**事件驱动**；修掉了"只在 `load()` 读一次"的陈旧 bug） | ✅ 真机验过（显示与实际一致） |
| 当月日期 | `Calendar.DAY_OF_MONTH` 每帧现算 | ✅ 真机验过 |
| 步数 | `Sensor.TYPE_STEP_COUNTER`（`Step_Sensor`，注册成功且被传感器服务确认 active） | ⚠️ **这块 HAL 只在真的走出步数时才推第一个值**；拿不到就不画 |
| 心率 | `Sensor.TYPE_HEART_RATE` | ⚠️ **必须用 `SENSOR_DELAY_FASTEST`**（`NORMAL` 会返回 false 静默失败）；需 `BODY_SENSORS`（危险权限，已加 manifest，可用 `pm grant`） |
| 温度 | — | ❌ **设备 37 个传感器里没有温度传感器**（确证） |
| 天气 | weather provider | ❌ **provider 硬编码调用方白名单**（确证，不是权限问题） |
| 卡路里 | — | ❌ 无数据源。**已解析位置但只记录不画**（不许拿步数折算去编） |

**位置来源**：表盘 JSON 的 `mExtraJson`（`mStepMarginLeft=x194` 这种）+ `mComplicationConfigs` 的
`mCoordinates`/`mSizes` + **表盘自带引擎的 dimen**（最权威）。
数值一律**拿不到就不画**，没有 `--`、没有占位符。

### 6. 12 套内置模板（艾凡）

`AodStyle.java`（**纯 Java 参数表 + LinearLayout 布局数学，Android 视图与离线渲染台共用同一份**）
+ `AodTemplateView.java`。设置页有「跟随表盘 / 内置模板」来源开关。
字体随包（`assets/fonts/`）—— 注意 **aapt2 在 Windows 上把 assets 条目名写成反斜杠**
（`assets/fonts\DroidSans.ttf`），加载做了三级兜底，真机已验证有效。

**修过一个通用排版缺陷**：基线公式用**单行**行盒去居中**多行**盒 ⇒ 两行盒被压下 56px、末行砸在兄弟控件上。
改成 `countLines()` 统一口径，并配通用自查（7 时刻 × 12 套，**墨迹溢出 0/12、文本相交 0/12**）。

### 7. 仍未处理（已知）

- **12 套模板只真机目视了 3 套**（离线 12/12 结构自查全过）
- 跟随表盘**增量 1/2/3 的真机验证仍欠**（只有离线证据）
- 7 张表盘**本来就没有声明式坐标**（4 视频 + 2 整屏 canvas + 1 物理动画）
- 11 组"有声明但语义对不上渲染端"的元素（`step/kcal`、`classic` 的 logo 层、`aod` 的 `signature_*` 等）
- `type 9` 的尾部 16 字节、`type 13` 子框级 att 命名空间、`type 5` 的 `fontIndex → 字模表`
- `swellnumber` 的数字帧**在 `496x378` 档目录里、从未被解析器看见**（现已"认出来并写明拒绝理由"，但不落地）
