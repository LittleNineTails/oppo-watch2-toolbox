@echo off
chcp 65001 >nul
setlocal
set "ADB=adb"
where adb >nul 2>nul || set "ADB=C:\Users\Windows 10\Documents\OS\.toolchain\platform-tools\adb.exe"
"%ADB%" shell cmd package set-home-activity com.heytap.wearable.launcher/.Launcher
if errorlevel 1 (
    echo 恢复失败：请确认手表已连接（adb devices 能看到设备）
) else (
    echo 已恢复原装桌面（heytap.wearable.launcher）。
)
pause
