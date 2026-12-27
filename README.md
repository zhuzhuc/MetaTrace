<div align="center">

<img src="web/src/assets/metatrace.svg" alt="MetaTrace Logo" width="68" height="68" />

# 净迹 MetaTrace

**文件元数据清理与风险监测平台 (v1.0)**

《基于 JavaFX 与 Spring Boot 的文件元数据清理与风险监测平台的设计与实现》

![JDK 21](https://img.shields.io/badge/JDK-21%20LTS-1B53EB?style=flat-square)
![JavaFX 21](https://img.shields.io/badge/Desktop-JavaFX%2021-284FB8?style=flat-square)
![Spring Boot 3](https://img.shields.io/badge/Backend-Spring%20Boot%203-087860?style=flat-square)
![Vue 3 + TS](https://img.shields.io/badge/Web-Vue%203%20%2B%20TypeScript-009886?style=flat-square)
![Database](https://img.shields.io/badge/DB-H2%20%2F%20MySQL%208-6941B4?style=flat-square)

[核心能力](#-核心能力) · [界面预览](#-界面预览) · [架构与设计文档](#-系统架构与工程文档) · [权限与预置账号](#-三权分立与预置账号) · [快速启动](#-快速启动) · [测试与验收](#-自动化测试与端到端验收)

</div>

---

## 项目简介

**净迹（MetaTrace）** 是一套面向文档外发防泄密场景的文件元数据检测、选择性清理与风险监测平台。系统采用 **JavaFX 21 跨平台桌面端（macOS / Windows） + Vue 3 & TypeScript Web 管理与工作台 + Spring Boot 3 & Spring Security 后端服务** 架构，打通从**策略发布 → 本机检测与清除前后复检 → 脱敏摘要上报 → 分角色风险统计 → 独立合规审计**的完整闭环。

> **隐私底线（绝不出本机）**：原始文件、`_clean` 清理副本、文件名、文件路径、文件哈希、缩略图以及作者 / 机器名 / GPS 等元数据原值**始终仅留在用户本机**；平台服务端仅接收经严格 JSON 白名单校验（`fail-on-unknown-properties: true`）的脱敏聚合计数摘要。

---

## 核心能力

### 1. 本机真实元数据检测与清除前后对比（桌面端 & Web 工作台）
- **六类常见格式**：支持 `DOCX` / `XLSX` / `PPTX` / `PDF` / `JPG` / `JPEG` / `PNG` 文档属性、PDF Info/XMP、图片 EXIF/GPS 及 PNG `tEXt/iTXt/zTXt/eXIf/tIME` 块解析。
- **隐私遮罩与本地明文**：默认隐藏元数据原值（`••••••`），支持一键切换本地明文，切换文件后自动恢复遮罩。
- **非破坏性清理、真实复检与合规凭证**：绝不覆盖原文件或已有副本；先写入临时文件并重新解析复检，核验全部勾选项消失、未勾选项未受损后，原子重命名为 `_clean` 副本，展示字段级「清除前 → 清除后 → 已清除 / 保留」对照结果，并支持**本机一键导出可打印《元数据清理合规凭证》（HTML/PDF，含双 SHA-256 与逐字段对比）**。
- **跨平台引擎、深浅色切换与并发队列（桌面端）**：自动优先调用 `ExifTool` 处理 JPEG，在未安装 `ExifTool` 的环境中自动回退内置纯 Java EXIF/XMP 与无损 PNG 清理引擎；支持顶栏一键切换浅色/暗黑模式并持久化；支持多文件并发调度（默认 `min(CPU核数-1, 最大堆/256MiB, 4)`，大文件 `≥ 20 MiB` 独占队列，支持 `-Dmetatrace.workers=2` 调优、暂停/取消与按阶段重试）。
- **浏览器文件工作台（Web 端）**：普通用户与管理员登录后，可直接在浏览器本地分块读取（1 / 2 / 4 / 8 MiB）单个 `≤ 100 MiB` 文件并完成清理与复检下载；复检通过后**自动上报严格白名单校验的脱敏摘要**至 `POST /api/v1/tasks`，实时更新「我的任务 / 清理记录」「风险概览」与审计日志（支持一键导出合规凭证、查看记录详情及失败重试同步）。

### 2. 统一认证、JWT 双令牌、多端会话治理与三权分立 RBAC
- **双令牌与多端活跃会话治理**：BCrypt 密码哈希存储；Access Token（15 分钟）+ Refresh Token（7 天，哈希入库、刷新轮换、重用检测自动吊销整条会话链）；「个人中心」支持查看本人所有在线 Web/桌面终端会话与来源 IP，支持**一键强制下线单台或其他全部设备**。
- **实时权限生效**：`JwtAuthFilter` 实时校验会话与账号状态，停用账号、修改密码、重置密码、变更角色后，Web 与桌面端全部旧会话在下一次请求立即失效。
- **账号安全护栏**：连续 5 次输错密码临时锁定 15 分钟；初始/重置密码 30 分钟有效且强制首次改密；禁止停用自身、悲观写锁保护最后一位可用管理员。
- **独立安全审计与态势告警**：`audit_events` 表只增不改不删；审计中心顶部展示**安全态势告警指标卡**（越权拦截 `AUTH_DENIED`、令牌重用告警 `TOKEN_REUSE_DETECTED`、登录失败与锁定人数、策略与导出留痕，点击即可联动筛选），并支持防公式注入 CSV 报告导出（导出行为本身留痕）。

### 3. 策略预设模板、版本化与断网补传闭环
- **合规预设模板与规则版本管理**：单一 `ACTIVE` 生效版本，历史版本不可改写；内置「严格涉密外发 / 标准办公均衡 / 图片隐私专项 / 轻度协作保留」4 套一键合规模板，支持历史版本与生效版字段级差异对比、必填发布理由、无损回滚及并发发布冲突保护（`409 Conflict`）。
- **断网隔离排队与幂等上报**：桌面端在线清理后实时上报脱敏摘要，断网时按账号隔离落盘至本机同步队列，重新登录或联网后支持自动/手动补传；基于 `(user_id, task_uuid)` + 负载摘要实现幂等重放与冲突检测；选择「仅本机离线使用」则绝不入队或上报。

---

## 界面预览

| Web 管理平台 · 风险概览（支持深浅色切换与折线/柱状图切换） | Web 浏览器文件工作台（本机清理复检 + 脱敏记录同步） |
| :---: | :---: |
| ![风险概览](web-preview.png) | ![文件工作台](workspace.png) |

| JavaFX 桌面客户端 · 三栏队列与清除前后对比 | JavaFX 桌面客户端 · 文件拖放首页 |
| :---: | :---: |
| ![桌面队列](preview.png) | ![桌面首页](home.png) |

- **交互细节**：顶部导航与时间筛选采用弹簧滑动胶囊；Web 端右上角支持一键切换深/浅色主题并记忆偏好，遵循系统 `prefers-reduced-motion` 设置；桌面端启动参数增加 `-Dmetatrace.reduceMotion=true` 可关闭过渡动效。
- **风险概览统计口径**：按北京时间统计，支持近 7 / 14 / 30 天与自定义区间（最长 365 天）；点击 KPI 指标可下钻至同日期范围任务列表；审计员可在任务详情与审计事件、历史规则版本之间双向跳转追溯。

---

## 系统架构与工程文档

### 系统上下文与 C/S 隐私边界
![系统上下文图](docs/system-context.svg)

### 五层总体架构（客户端 · 接入层 · 业务层 · 支撑层 · 数据层）
![分层架构图](docs/layered-architecture.svg)

### 数据库 ER 模型（四大数据域）
![数据库 ER 图](docs/er-diagram.svg)

### 完整工程文档索引

| 文档 | 说明 |
| --- | --- |
| [项目过程文档.md](项目过程文档.md) | 项目全生命周期过程文档（立项背景、M1~M7 里程碑、6 项 ADR 技术决策、需求基线演进、评审与缺陷闭环及交付清单） |
| [需求.md](需求.md) | 需求规格说明书（唯一需求事实来源，含 26 项验收用例 `P01~P15 / R01~R02 / F01~F05 / S01~S04`） |
| [设计概要5.md](设计概要5.md) | 系统概要设计报告（6 章正文 + 13 张高清晰度矢量 SVG 架构/时序/状态/ER 图） |
| [测试报告.md](测试报告.md) | 系统测试报告（全量自动化单测/集成测试、大文件实测、扩展功能验证、安全负向测试与缺陷修复闭环） |
| [测试设计.md](测试设计.md) | 测试策略分层、需求→用例追溯矩阵与安全/隐私负向用例设计 |
| [验收报告.md](验收报告.md) | 26 项验收清单逐项核对与端到端脚本验收记录 |
| [评审.md](评审.md) | 需求覆盖度评审与缺口闭环追踪记录 |
| [大模型协作与优化留痕.md](大模型协作与优化留痕.md) | 26 轮逐轮真实对话与指导大模型优化修改详尽留痕（含精确时间戳、人工指令原话、根因诊断、文件级修改、实测数据、Prompt 模板与 Commit 溯源） |
| [docs/](docs/) | 13 张无损矢量 SVG 图表（上下文、部署拓扑、五层架构、模块依赖、ER 图、鉴权流水线、桌面并发线程模型、会话/规则/清理/离线同步/端到端时序与状态图） |

---

## 三权分立与预置账号

| 账号 | 密码 | 角色 | 数据范围 | 默认首页与核心权限 |
| --- | --- | --- | --- | --- |
| `admin` | `Admin@123456` | 管理员 (`ADMIN`) | 全局可管理 | 风险概览、文件工作台、全局任务、规则发布/回滚、用户管理、角色权限（**不可读取审计日志**） |
| `auditor` | `Meta@123456` | 审计员 (`AUDITOR`) | 全局只读 | 审计中心、防公式注入 CSV 导出、全局只读记录与历史规则（**不可提交任务或改规则**） |
| `alice` | `Meta@123456` | 普通用户 (`USER`) | 仅本人 | 我的任务、文件工作台、个人风险统计、当前生效规则、桌面端同步（**越权访问他人任务返回 `404`**） |
| `bob` | `Meta@123456` | 普通用户 (`USER`) | 仅本人 | 同上（用于多账号数据隔离对照验证） |

> 正式 Web 构建不包含快捷填充按钮。需要演示快捷入口时，可在启动本机后端后于 `web/` 执行 `npm run demo`，或在启动桌面端时追加 JVM 参数 `-Dmetatrace.demo=true`（演示入口仍连接真实后端接口，不返回假数据）。

---

## 项目目录结构

```text
MetaTrace/
├── src/                        # JavaFX 21 桌面客户端源码与单元测试
│   └── main/java/com/metatrace/client/
│       ├── MetaTraceApp.java   # 三栏工作台 UI、并发调度与登录/同步交互
│       ├── BatchRunner.java    # 多文件并发执行器（大文件独占、暂停/取消）
│       ├── engine/             # Office / PDF / ExifTool / 纯 Java EXIF-XMP 清理与复检引擎
│       ├── net/                # 服务端 API 客户端与令牌续期
│       └── store/              # 凭据与按账号隔离的本机离线队列
├── server/                     # Spring Boot 3 后端服务与集成测试
│   └── src/main/
│       ├── java/com/metatrace/server/  # Controller / Service / Security / Repository / Entity
│       └── resources/
│           ├── db/migration/   # MySQL 8 初始化脚本 (V1__init_mysql.sql)
│           └── static/         # 内置单文件 Web 管理平台 (index.html)
├── web/                        # Vue 3 + TypeScript + Vite 前端源码
│   └── src/
│       ├── components/         # Login / Dashboard / Workspace / Tasks / Rules / Users / Roles / Audit / Profile
│       ├── api/                # REST API 封装与双令牌自动续期
│       └── local.ts            # 浏览器分块本地检测与清理引擎
├── docs/                       # 13 张高清晰度纯矢量 SVG 架构图与流程图
├── scripts/                    # macOS / Windows 打包脚本与端到端自动化验收脚本
├── docker-compose.yml          # MySQL 8 + 后端容器编排
├── 启动后端.command / .bat     # macOS / Windows 一键启动后端脚本
├── 启动净迹.command / .bat     # macOS / Windows 一键启动桌面客户端脚本
└── 管理端.html                 # 独立单文件 Web 管理平台（与后端内置版本同源构建）
```

---

## 快速启动

### 环境要求
- **JDK 21+**（内置或配置在 `PATH`）
- 前端开发/重新构建需 **Node.js 18+**；后端/客户端重新打包需 **Maven 3.9+**
- 可选：`ExifTool`（若未安装，桌面端自动启用内置纯 Java EXIF/XMP 引擎）

### 1. 启动 Spring Boot 后端 & Web 管理平台
- **macOS**：双击 [`启动后端.command`](启动后端.command)，或在终端运行：
  ```bash
  java -jar server/target/metatrace-server-1.0.0.jar
  ```
- **Windows**：双击 [`启动后端.bat`](启动后端.bat)
- 启动后浏览器访问：**http://127.0.0.1:8080**（后端已内置编译好的 Vue 3 管理平台；前端热更新开发可进入 `web/` 执行 `npm run dev` 访问 `http://127.0.0.1:5173`）。
- **数据库模式**：
  - 默认采用持久化 **H2 文件数据库**（零配置开箱即用，存储于 `data/metatrace.mv.db`）。
  - 切换至 **MySQL 8**：导入 `server/src/main/resources/db/migration/V1__init_mysql.sql` 并以 `--spring.profiles.active=mysql` 启动，或直接运行 `docker compose up -d`。

### 2. 启动 JavaFX 桌面客户端
- **macOS**：双击 [`启动净迹.command`](启动净迹.command)
- **Windows**：双击 [`启动净迹.bat`](启动净迹.bat)

### 3. 打包原生安装包（macOS `.dmg` & Windows `.exe`）
- **macOS**：`./scripts/package-macos.sh`（输出至 `target/dist-macos/`）
- **Windows (PowerShell)**：`.\scripts\package-windows.ps1`（输出至 `target\dist-windows\`）

---

## 自动化测试与端到端验收

### 单元与集成测试

```bash
# 1. 后端认证、JWT 轮换、RBAC 三权分立、并发规则与 Web/桌面脱敏上报集成测试
mvn -f server/pom.xml test

# 2. 桌面端 DOCX / PDF / JPEG 元数据提取、清理前后对比、复检与并发调度测试
mvn test

# 3. Vue 3 + TypeScript 类型检查与单文件构建
cd web && npm run build
```

### 同步构建全量产物

修改前端或 Java 代码后，在仓库根目录执行以下命令，确保独立 [`管理端.html`](管理端.html)、后端内置页面及可执行 JAR 保持完全一致：

```bash
(cd web && npm run build)
cp web/dist/index.html 管理端.html
cp web/dist/index.html server/src/main/resources/static/index.html
mvn -f server/pom.xml package
mvn package
```

### 端到端 HTTP 验收脚本

启动后端后，可执行两个端到端脚本（基于基线+增量断言，可重复执行）：

```bash
# 四账号闭环：登录 → 拉取规则 → 上报摘要 → 幂等/冲突/白名单 → 数据隔离 → 越权 → 统计 → 审计导出 → 会话撤销
python3 scripts/verify_e2e.py

# 规则生命周期：草稿校验 → 发布 → 生效切换 → 回滚 → 并发发布冲突
python3 scripts/verify_rules.py
```

---

## 生产环境安全配置

首次启动默认写入 4 个演示账号与示例任务以便课程/答辩体验。生产部署时**必须**关闭引导演示数据并覆盖默认密钥：

```bash
export METATRACE_JWT_SECRET='<至少 32 字节的高熵随机密钥>'

java -jar server/target/metatrace-server-1.0.0.jar \
  --spring.profiles.active=mysql \
  --metatrace.bootstrap.enabled=false \
  --metatrace.bootstrap.admin-password='<强管理员密码>'
```

- 生产环境不得使用仓库内的默认 JWT 密钥或数据库凭据。
- 品牌矢量图形位于 [`web/src/assets/metatrace.svg`](web/src/assets/metatrace.svg)，主色 `#1B53EB`，清理完成青绿 `#009886`，风险等级采用红 / 琥珀 / 蓝并保留明确文字标签。
