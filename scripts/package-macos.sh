#!/bin/zsh
set -euo pipefail
cd "$(dirname "$0")/.."
export PATH="/opt/homebrew/opt/openjdk/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"

ARCH=$(uname -m)
PROFILE="mac-aarch64"
if [[ "$ARCH" == "x86_64" ]]; then
  PROFILE="mac-x64"
fi

echo "[1/3] 构建桌面端 JAR 与依赖 ($PROFILE)..."
mvn -P"$PROFILE" clean package -DskipTests

STAGE_DIR="target/jpackage-input"
rm -rf "$STAGE_DIR" "target/dist-macos"
mkdir -p "$STAGE_DIR" "target/dist-macos"
cp target/metatrace-client-1.0.0.jar "$STAGE_DIR/"
cp target/libs/*.jar "$STAGE_DIR/"

echo "[2/3] 使用 jpackage 生成 macOS 原生应用 (.dmg)..."
jpackage \
  --type dmg \
  --name "MetaTrace" \
  --app-version "1.0.0" \
  --vendor "MetaTrace" \
  --description "净迹文件元数据清理与风险监测客户端" \
  --input "$STAGE_DIR" \
  --main-jar "metatrace-client-1.0.0.jar" \
  --main-class "com.metatrace.client.Launcher" \
  --java-options "--module-path \$APPDIR --add-modules javafx.controls" \
  --dest "target/dist-macos"

echo "[3/3] 完成！安装包位于: target/dist-macos/"
ls -lh target/dist-macos/
