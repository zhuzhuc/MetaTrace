@echo off
chcp 65001 >nul
cd /d "%~dp0"
echo ==================================================
echo   净迹 MetaTrace · Spring Boot 后端与 Web 管理平台
echo   访问地址: http://127.0.0.1:8080
echo   测试账号: admin / Admin@123456
echo             auditor / alice / bob -^> Meta@123456
echo ==================================================

if exist "server\target\metatrace-server-1.0.0.jar" (
    java -jar "server\target\metatrace-server-1.0.0.jar"
    goto :eof
)

call mvn -f server\pom.xml spring-boot:run
if %ERRORLEVEL% NEQ 0 (
    echo 启动失败，请确认已安装 JDK 21+ 与 Maven 3.9+。
    pause
)
