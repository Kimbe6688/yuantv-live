@echo off
title 安装模拟器加速驱动（需管理员）

net session >nul 2>&1
if errorlevel 1 (
  echo [错误] 请右键此文件 - 以管理员身份运行
  pause
  exit /b 1
)

echo ============================================
echo  正在安装 Android 模拟器加速驱动 AEHD
echo  驱动位置：D://WorkBuddy//android-toolchain//aehd-driver
echo ============================================
cd /d D://WorkBuddy//android-toolchain//aehd-driver
call silent_install.bat

echo.
echo ============================================
echo  驱动状态：
echo ============================================
sc query aehd

echo.
echo  如果上面显示 STATE : 4 RUNNING，说明成功。
echo  然后双击 start_emulator.bat 启动模拟器。
echo  若显示 STOPPED，请到 BIOS 打开虚拟化（VT-x/SVM）。
echo.
pause
