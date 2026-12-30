@echo off
chcp 65001 >nul
cd /d "%~dp0"
echo 正在启动【云韵音乐】后台服务与独立桌面窗口...
start "" "%~dp0.venv\Scripts\pythonw.exe" "%~dp0app\tray.py"
exit
