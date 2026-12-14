#!/bin/zsh
cd "$(dirname "$0")" || exit 1
export PATH="/opt/homebrew/opt/openjdk/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"

echo "=================================================="
echo "  净迹 MetaTrace · Spring Boot 后端 & Web 管理平台"
echo "  访问地址: http://127.0.0.1:8080"
echo "  测试账号: admin / Admin@123456"
echo "            auditor / alice / bob -> Meta@123456"
echo "=================================================="

if [[ -f server/target/metatrace-server-1.0.0.jar ]]; then
  exec java -jar server/target/metatrace-server-1.0.0.jar
fi

exec mvn -f server/pom.xml spring-boot:run
