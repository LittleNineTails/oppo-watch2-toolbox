@echo off
chcp 65001 >nul
setlocal
set "ADB=adb"
where adb >nul 2>nul || set "ADB=C:\Users\Windows 10\Documents\OS\.toolchain\platform-tools\adb.exe"
"%ADB%" shell cmd package set-home-activity com.watch.nativesettings/.MenuActivity
if errorlevel 1 (
    echo 切换失败：请确认手表已连接（adb devices 能看到设备）
) else (
    echo 已把「原生设置/设置入口」设为默认桌面。
    echo 想恢复原桌面时：在手表上打开本 App 菜单，点「退出桌面模式」即可。
)
pause
