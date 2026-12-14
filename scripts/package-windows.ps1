$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..")

Write-Host "[1/3] 构建 Windows 桌面端 JAR 与依赖 (win-x64)..." -ForegroundColor Cyan
mvn -Pwin-x64 clean package -DskipTests

$stage = "target\jpackage-input"
$dest = "target\dist-windows"
if (Test-Path $stage) { Remove-Item -Recurse -Force $stage }
if (Test-Path $dest) { Remove-Item -Recurse -Force $dest }
New-Item -ItemType Directory -Path $stage | Out-Null
New-Item -ItemType Directory -Path $dest | Out-Null

Copy-Item "target\metatrace-client-1.0.0.jar" $stage
Copy-Item "target\libs\*.jar" $stage

Write-Host "[2/3] 使用 jpackage 生成 Windows 原生安装包 (.exe)..." -ForegroundColor Cyan
jpackage `
  --type exe `
  --name "MetaTrace" `
  --app-version "1.0.0" `
  --vendor "MetaTrace" `
  --description "净迹文件元数据清理与风险监测客户端" `
  --input $stage `
  --main-jar "metatrace-client-1.0.0.jar" `
  --main-class "com.metatrace.client.Launcher" `
  --win-dir-chooser `
  --win-menu `
  --win-shortcut `
  --dest $dest

Write-Host "[3/3] 完成！Windows 安装包位于: target\dist-windows\" -ForegroundColor Green
Get-ChildItem $dest
