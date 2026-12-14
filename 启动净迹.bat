@echo off
chcp 65001 >nul
cd /d "%~dp0"
echo ==========================================
echo   净迹 MetaTrace · 桌面客户端 (Windows)
echo ==========================================

if exist "target\metatrace-client-1.0.0.jar" if exist "target\libs" (
    java --module-path "target\libs" --add-modules javafx.controls -cp "target\metatrace-client-1.0.0.jar;target\libs\*" com.metatrace.client.Launcher
    if %ERRORLEVEL% EQU 0 goto :eof
)

echo 未检测到已构建的 Windows 运行包，正在使用 Maven 启动...
call mvn -Pwin-x64 javafx:run
if %ERRORLEVEL% NEQ 0 (
    echo 启动失败，请确认已安装 JDK 21+ 与 Maven 3.9+。
    pause
)
