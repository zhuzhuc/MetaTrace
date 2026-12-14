#!/bin/zsh
cd "$(dirname "$0")" || exit 1
export PATH="/opt/homebrew/opt/openjdk/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"

echo "=========================================="
echo "  净迹 MetaTrace · 桌面客户端 (macOS)"
echo "=========================================="

if [[ -f target/metatrace-client-1.0.0.jar && -d target/libs ]]; then
  exec java \
    --module-path target/libs \
    --add-modules javafx.controls \
    -cp "target/metatrace-client-1.0.0.jar:target/libs/*" \
    com.metatrace.client.Launcher
fi

exec mvn javafx:run
