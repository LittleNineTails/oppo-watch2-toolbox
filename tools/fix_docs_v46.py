# -*- coding: utf-8 -*-
# v4.6 doc text update: changelog / tutorial / principle, zh + en, into res/values*/strings.xml
# String-level replacements only; every anchor must match exactly once.
import io
import os

RES = r"C:\Users\Windows 10\Documents\OS\NativeSettingsOpener\src\main\res"
ZH = os.path.join(RES, "values-zh", "strings.xml")
EN = os.path.join(RES, "values", "strings.xml")


def load(p):
    with io.open(p, encoding="utf-8") as f:
        return f.read()


def save(p, s):
    with io.open(p, "w", encoding="utf-8", newline="") as f:
        f.write(s)


def sub(text, old, new, tag):
    n = text.count(old)
    if n != 1:
        raise SystemExit("[FAIL] %s: matched %d time(s), expected 1" % (tag, n))
    print("[ok] " + tag)
    return text.replace(old, new, 1)


ZH_LOG = (
    "v4.6 开机后新增一条「是否一键启动无线 ADB」提示通知：点一下才启动、不点不启动（省电）；"
    "App 无线通道改为纯手动——不再失败自动启动、不再开机自启，手动启动后常驻后台（通知里可一键停止），重启自动恢复；"
    "不再自动改动 adbd（以前打开应用/开机会写 USB 调试开关去重启 adbd，会把电脑上已连好的无线 adb 弄掉线、应用也会打不开）；"
    "非桌面模式下退出就是普通退出（不再隐藏最近任务、也不占后台），只有桌面模式误操作退出才自动拉回；"
    "无线 ADB 页新增「保持后台（电池白名单）」\\n"
)

ZH_TUT_HEAD = (
    "【无线ADB（v4.6：全手动、省电）】\\n"
    "本应用不再自动跑修复流程、也不再自动启动任何服务：开机后只发一条提示通知问你「是否一键启动无线 ADB」，"
    "点了才启动，不点就什么都不跑（不占后台、不耗电）。"
)

ZH_TUT_TAIL = (
    "\\n\\n【开机提示通知（v4.6）】\\n"
    "重启手表后会出现一条通知「是否一键启动无线 ADB？（点本条）」：\\n"
    "· 点通知本体（或点里面的【立即启动】）= 立刻启动 App 无线通道，并常驻后台、以后重启自动恢复；\\n"
    "· 【不再提示】= 以后不再问（仍然可以在「无线 ADB」页手动开启）；\\n"
    "· 通道运行时的常驻通知里点【停止通道】= 关掉通道，并取消「重启自动恢复」。\\n\\n"
    "【保持后台（建议点一次）】\\n"
    "点「保持后台（电池白名单）」→ 系统弹出「忽略电池优化」→ 点允许。这样省电策略不容易把无线通道杀掉。\\n\\n"
    "【为什么不再自动重启 adbd】\\n"
    "自动重启 adbd 会把电脑上已经连好的无线 adb 一起弄掉线（用户实测：还会连带出现应用打不开）。"
    "所以 v4.6 起，凡是会动 adbd 的动作都改成只在你点按钮时执行。"
)

ZH_PRIN = (
    "\\n\\n【v4.6 为什么把「自动」全部改回「手动」】\\n"
    "adbd 的状态只由两样东西决定：属性 service.adb.tcp.port（易失）与「USB 调试」开关（Settings.Global.ADB_ENABLED）。\\n"
    "写 ADB_ENABLED 会触发系统重启 adbd —— 这是让端口属性生效最省事的办法，但代价是：电脑上那条已经连好的无线 adb 会被打断"
    "（实测现象就是「用电脑开好无线 adb，过一会儿自己掉了」）。\\n"
    "所以 v4.6 的取舍是：\\n"
    "· 开机不再自动跑修复流程，只发一条提示通知；\\n"
    "· 打开应用不再自动写 USB 调试开关；\\n"
    "· 「一键启用」只做只读检测与端口属性尝试，不再自动重启 adbd；需要重启时由用户点「恢复 USB 调试 / 重启 adbd」；\\n"
    "· App 无线通道（前台服务，会一直占着监听与进程）不再自动启动：用 SharedPreferences 里的 mini_adb_user 记住用户意愿 —— "
    "用户手动启用过就重启后自动恢复，用户点过「停止通道」就不再自动恢复。\\n"
    "这样「省电」「不打断电脑端连接」「重启后依然可用」三件事同时成立。\\n\\n"
    "【非桌面模式 vs 桌面模式（v4.6）】\\n"
    "桌面身份被单独放在 activity-alias（.HomeAlias）上：只有「以桌面身份」启动时才隐藏最近任务、才启用「离开即拉回」守护；"
    "从图标或最近任务进入的普通入口就是一个普通应用 —— 退出即退出，不占后台、不弹选择器。"
)

EN_LOG = (
    "v4.6 Boot now posts a prompt notification (Start wireless ADB?) - nothing starts until you tap it; "
    "the app channel is manual-only and, once started, stays in the background with a Stop action and auto-restore after reboot; "
    "the app no longer touches adbd automatically (it used to write the USB-debug switch, which killed a live wireless adb link and could make the app unopenable); "
    "outside home mode the app exits like a normal app (no recents hiding, no background comeback) - only an accidental exit in home mode is pulled back; "
    "new Keep alive (battery whitelist) button\\n"
)

EN_TUT_TAIL = (
    "\\n\\nBoot prompt (v4.6): after a reboot a notification asks Start wireless ADB? - tap it (or Start now) to run the app channel; "
    "Don't ask again mutes the prompt. Once started manually the channel keeps running in the background and restores itself after a reboot; "
    "tap Stop channel in its notification to stop it and cancel the auto-restore.\\n"
    "Tap Keep alive (battery whitelist) once so the system power saver does not kill the channel.\\n"
    "v4.6 also stops restarting adbd automatically: toggling the USB-debug switch drops any wireless adb session that is already connected."
)

EN_PRIN = (
    "\\n\\n3) v4.6 - why every automatic action became manual\\n"
    "adbd state depends on service.adb.tcp.port (volatile) and Settings.Global.ADB_ENABLED. Writing the latter restarts adbd, "
    "which is the cheapest way to make the port property take effect - but it also tears down a wireless adb session that is already connected. "
    "v4.6 therefore: no boot-time repair (a prompt notification instead), no USB-debug write when the app is opened, "
    "one-tap enable only reads state and tries the port property, and the app-side channel (a foreground service) starts only when the user asks - "
    "remembered in SharedPreferences (mini_adb_user) so it can auto-restore after a reboot, and cancelled when the user taps Stop."
)


def zh(text):
    text = sub(text, '<string name="changelog_text">v4.5 ',
               '<string name="changelog_text">' + ZH_LOG + 'v4.5 ', "zh/changelog")
    text = sub(text, "【无线ADB（免电脑，v3.1/v3.2）】", ZH_TUT_HEAD, "zh/tutorial-head")
    text = sub(text,
               "说明：端口属性（service.adb.tcp.port）重启即失效——本应用开机后会自动重放一次；",
               "说明：端口属性（service.adb.tcp.port）重启即失效——每次重启都要重做一次"
               "（v4.6 起本应用不再自动重放，只发一条提示通知）；",
               "zh/tutorial-port")
    text = sub(text,
               "· 重启手表后通道会自己回来，不用电脑、不用点按钮（打开 App 也会自动启动它）。",
               "· 手动启用过之后，重启手表通道会自己回来（不用电脑、不用点按钮）；"
               "没启用过就完全不跑 —— 想用时点按钮，或在开机提示通知里点【立即启动】。",
               "zh/tutorial-restore")
    text = sub(text, "用 5555 也可以，直接就是真 adbd。）</string>",
               "用 5555 也可以，直接就是真 adbd。）" + ZH_TUT_TAIL + "</string>",
               "zh/tutorial-tail")
    text = sub(text, "拿到的是真 adbd 的完整能力）。</string>",
               "拿到的是真 adbd 的完整能力）。" + ZH_PRIN + "</string>",
               "zh/principle-tail")
    return text


def en(text):
    text = sub(text, '<string name="changelog_text">v4.5 ',
               '<string name="changelog_text">' + EN_LOG + 'v4.5 ', "en/changelog")
    text = sub(text,
               "- The port property is not persistent: after a reboot repeat step 2 (the app also tries it automatically on boot once you enabled it once).",
               "- The port property is not persistent: it must be redone after every reboot (v4.6 no longer replays it automatically).",
               "en/tutorial-port")
    text = sub(text,
               "- /app = the app private dir (/sdcard/Android/data/com.watch.nativesettings/files).</string>",
               "- /app = the app private dir (/sdcard/Android/data/com.watch.nativesettings/files)." + EN_TUT_TAIL + "</string>",
               "en/tutorial-tail")
    text = sub(text, "Build: Java + Android SDK (JDK 17), no Gradle (aapt2 / d8 / apksigner).</string>",
               "Build: Java + Android SDK (JDK 17), no Gradle (aapt2 / d8 / apksigner)." + EN_PRIN + "</string>",
               "en/principle-tail")
    return text


def main():
    z = load(ZH)
    e = load(EN)
    z2 = zh(z)
    e2 = en(e)
    if z2 != z:
        save(ZH, z2)
        print("[write] " + ZH)
    if e2 != e:
        save(EN, e2)
        print("[write] " + EN)
    print("DONE")


main()
