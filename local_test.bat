@echo off
title YuanTV - Build and Test
setlocal

set JAVA_HOME=D:\Program Files\JetBrains\PyCharm 2022.3.2\jbr
set ANDROID_HOME=D:\WorkBuddy\android-toolchain\sdk
set PATH=%JAVA_HOME%\bin;D:\WorkBuddy\android-toolchain\gradle-8.11.1\bin;%ANDROID_HOME%\platform-tools;%PATH%

cd /d %~dp0

echo ============================================
echo  1/3 Build APK
echo ============================================
call gradle assembleDebug --no-daemon
if errorlevel 1 (
  echo [FAIL] Build error, nothing installed.
  pause
  exit /b 1
)

echo.
echo ============================================
echo  2/3 Check device (emulator or USB phone)
echo ============================================
adb devices
adb get-state >nul 2>&1
if errorlevel 1 (
  echo [INFO] No device. Start emulator first:
  echo   1) Right-click "install_aehd_admin.bat" - Run as administrator (once)
  echo   2) "%ANDROID_HOME%\emulator\emulator.exe" -avd yuantv_test
  echo   Or connect a phone via USB with USB debugging on.
  pause
  exit /b 1
)

echo.
echo ============================================
echo  3/3 Install and launch
echo ============================================
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.yuantv.live/.MainActivity

echo.
echo [DONE] Installed and launched. You can close this window.
pause
