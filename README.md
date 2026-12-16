# 净迹 MetaTrace · 文件元数据清理与风险监测平台 (v1.0)

《基于 JavaFX 与 Spring Boot 的文件元数据清理与风险监测平台的设计与实现》

本平台采用 **JavaFX 21（macOS / Windows 跨平台桌面端） + Vue 3 & TypeScript（Web 管理平台） + Spring Boot 3 & Spring Security（后端 API + JWT 双令牌 + RBAC + 审计）** 架构，实现“规则发布 → 客户端登录拉取 → 本机检测与清除前后对比 → 脱敏摘要上报 → 按角色查看统计 → 审计追溯导出”完整闭环。

## 浏览器文件工作台

普通用户或管理员登录后，选取单个 Office、PDF 或 JPEG 文件（≤ 20 MB），按需打开原值、选择字段并生成副本，复检通过即可下载。本地处理不上传原件或同步任务。浏览器检查标准 Office 属性、PDF Info 与未压缩文档级 XMP、JPEG EXIF。请另行核对正文与版式。批量处理请使用桌面客户端。

![文件工作台](workspace.png)

## 核心亮点

1. **真实元数据解析与清除前后对比（桌面客户端）**：
   - 支持 **DOCX / XLSX / PPTX / PDF / JPG / JPEG** 五类文件。
   - 读取并展示真实元数据值与存储位置（支持默认**隐私遮罩**与**本地明文**一键切换）。
   - 清理后自动对 `_clean` 副本执行**真实复检**，展示字段级「清除前 → 清除后 → 已清除/保留」对比结果，绝不覆盖原文件或已有副本。
   - **macOS & Windows 全平台兼容**：自动调用 `ExifTool` 处理 JPEG，在无 `ExifTool` 的 Windows 环境下自动启用内置纯 Java EXIF/XMP 解析与清理引擎；支持 macOS 访达与 Windows 资源管理器定位输出文件。
2. **统一登录、JWT 双令牌与三权分立 RBAC**：
   - Web 与桌面端共用 Spring Boot 认证服务，BCrypt 哈希存储密码。
   - Access Token（15 分钟）+ Refresh Token（7 天，哈希入库、刷新轮换、重用检测自动吊销会话）。
   - 连续 5 次输错密码临时锁定 15 分钟；初始/重置密码 30 分钟有效且强制首次改密；停用、改密、改角色、重置密码立即吊销全部在线会话。
   - **普通用户 (`USER`)**：仅查看本人任务与统计；禁止按他人筛选，越权访问单条任务返回 `404`。
   - **管理员 (`ADMIN`)**：管理用户与角色、编辑/发布/回滚规则版本、查看全局风险与记录；禁止停用自身、禁止降级最后一位管理员、禁止读取审计日志（三权分立）。
   - **审计员 (`AUDITOR`)**：独立查阅登录日志与操作审计、查看全局只读记录与历史规则、导出防公式注入 CSV 报告（导出行为本身留痕）；禁止登录桌面端提交任务。
3. **Web 端与桌面端实时同步**：
   - 管理员在 Web 端发布新规则版本后，桌面端立即拉取并按新策略标定风险与默认清理项。
   - 用户在桌面端清理文件后，仅上报严格白名单校验的脱敏聚合摘要（绝不上传原文件、文件名、路径或元数据原值），Web 看板实时更新；断网时按账号隔离排队，恢复联网后一键补传；主动“仅本机离线使用”绝不排队或上报。

## 预置验收账号

| 账号 | 密码 | 角色 | 权限与默认首页 |
| --- | --- | --- | --- |
| `admin` | `Admin@123456` | 管理员 (`ADMIN`) | 风险概览、全局任务、规则发布/回滚、用户管理、角色权限 |
| `auditor` | `Meta@123456` | 审计员 (`AUDITOR`) | 审计中心、CSV 报告导出、全局只读记录与历史规则 |
| `alice` | `Meta@123456` | 普通用户 (`USER`) | 仅本人任务与统计、当前生效规则、桌面端同步 |
| `bob` | `Meta@123456` | 普通用户 (`USER`) | 仅本人任务与统计（数据隔离对照账号） |

## 快速启动

### 1. 启动 Spring Boot 后端 & Web 管理平台
- **macOS**：双击 `启动后端.command`（或终端运行 `java -jar server/target/metatrace-server-1.0.0.jar`）
- **Windows**：双击 `启动后端.bat`
- 启动后浏览器访问：**http://127.0.0.1:8080**（后端已内置编译好的 Vue 3 管理端；如需前端热更新开发，可进入 `web/` 执行 `npm run dev` 访问 `http://127.0.0.1:5173`）。
- 默认内置持久化 H2 数据库（零配置开箱即用，数据保存在 `data/metatrace.mv.db`）。如需切换至 **MySQL 8**，请先导入 `server/src/main/resources/db/migration/V1__init_mysql.sql` 并使用 `--spring.profiles.active=mysql` 或运行 `docker compose up -d`。

### 2. 启动 JavaFX 桌面客户端
- **macOS**：双击 `启动净迹.command`
- **Windows**：双击 `启动净迹.bat`

### 3. 打包原生安装包（macOS `.dmg` & Windows `.exe`）
- **macOS**：执行 `./scripts/package-macos.sh`（输出至 `target/dist-macos/`）
- **Windows (PowerShell)**：执行 `.\scripts\package-windows.ps1`（输出至 `target\dist-windows\`）

## 自动化测试验证

```bash
# 后端认证、RBAC、并发规则与脱敏上报集成测试
mvn -f server/pom.xml test

# 桌面端 DOCX / PDF / JPEG 元数据提取、清理前后对比与复检测试
mvn test

# Vue 3 + TypeScript 类型检查与构建
cd web && npm run build
```

## 端到端验收脚本

后端启动后，可直接运行两个只读验收脚本，按真实 HTTP 接口逐项输出 PASS / FAIL：

```bash
# 四账号闭环：登录 → 拉取规则 → 上报摘要 → 幂等/冲突/白名单 → 数据隔离 → 越权 → 统计 → 审计导出 → 会话撤销
python3 scripts/verify_e2e.py

# 规则生命周期：草稿校验 → 发布 → 生效切换 → 回滚 → 并发发布冲突
python3 scripts/verify_rules.py
```

两个脚本均按“上报前基线 + 增量”断言，可在已有历史数据的库上重复执行。

## 正式环境配置

首次启动会写入四个验收账号与示例任务，便于课程演示。正式部署时关闭引导数据，仅保留角色、权限与默认规则版本：

```bash
java -jar server/target/metatrace-server-1.0.0.jar \
  --metatrace.bootstrap.enabled=false \
  --metatrace.bootstrap.admin-password='<强密码>'
```

生产环境还需通过环境变量覆盖 `METATRACE_JWT_SECRET` 与数据库连接信息，不得使用仓库内默认值。
