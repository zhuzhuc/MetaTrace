#!/bin/zsh
cd "$(dirname "$0")" || exit 1
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
if [[ -f .runtime/app/MetaTrace.class ]]; then
  exec java --module-path .runtime/lib --add-modules javafx.controls -cp .runtime/app:.runtime/pdf.jar MetaTrace
fi
exec mvn javafx:run
