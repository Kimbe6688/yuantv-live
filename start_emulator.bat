@echo off
title 启动元TV测试模拟器
set ANDROID_HOME=D://WorkBuddy//android-toolchain//sdk
echo 正在启动模拟器（横屏 1920x1080，首次约 1 分钟）...
start "" "%ANDROID_HOME%\emulator\emulator.exe" -avd yuantv_test -gpu swiftshader_indirect -no-snapshot -memory 2048
echo 等模拟器出来后，双击 本地测试.bat 编译安装。
pause
