<div align="center">

# OntoIQ

**把领域知识建模为轻量本体，用确定性管线把自然语言问题转成 SQL，并与纯 LLM 方案在同一份数据上并排对比。**

本体增强管线（确定性 Java） · 传统 NL2SQL 管线（DeepSeek） · Spring Boot 3.5 · MySQL 8

[项目简介](#项目简介) · [核心能力](#核心能力) · [双管线对比](#双管线对比) · [系统架构](#系统架构) · [本体推理管线](#本体推理管线) · [实测结果](#实测结果) · [数据库架构](#数据库架构) · [技术栈](#技术栈) · [功能矩阵](#功能矩阵) · [快速开始](#快速开始) · [api-文档](#api-文档) · [工程化与交付](#工程化与交付) · [项目结构](#项目结构) · [架构决策](#架构决策)

<p>
  <img src="https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&style=flat-square" alt="Java 21">
  <img src="https://img.shields.io/badge/Spring_Boot-3.5-6DB33F?logo=springboot&style=flat-square" alt="Spring Boot 3.5">
  <img src="https://img.shields.io/badge/MySQL-8.0-4479A1?logo=mysql&style=flat-square" alt="MySQL 8.0">
  <img src="https://img.shields.io/badge/JSqlParser-4.9-4B5563?style=flat-square" alt="JSqlParser 4.9">
  <img src="https://img.shields.io/badge/Prometheus-metrics-E6522C?logo=prometheus&style=flat-square" alt="Prometheus">
  <img src="https://img.shields.io/badge/Testcontainers-1.19-2496AB?logo=testcontainers&style=flat-square" alt="Testcontainers">
  <img src="https://img.shields.io/badge/Docker-compose-2496ED?logo=docker&style=flat-square" alt="Docker Compose">
  <img src="https://github.com/zhentaozhang/ontosql/actions/workflows/ci.yml/badge.svg" alt="CI">
</p>

</div>

---

## 项目简介

**OntoIQ** 是一个可运行的本体增强智能问数原型系统。它把领域知识建模成一套轻量本体（7 张 MySQL 元表，非图数据库、非三元组存储），用一条**全程确定性的 Java 管线**把自然语言问题编译成 SQL；同时内置一条**纯 LLM 的传统 NL2SQL 管线**作为对照。同一个自然语言问题，两条管线各自在数据库上真实执行 SQL、各自返回结果，页面上逐字并排对比。

差异不是脚本编排出来的，而是数据里真实存在的陷阱——同义词写法散布、时间修饰歧义、多表 JOIN 扇出、端到端黑盒——被两种方法真实处理的结果。

核心演示问题：

> 近一个月诊断为 2 型糖尿病且 HbA1c 大于 7 的患者中，使用二甲双胍治疗的有多少人？

内置确定性医疗演示数据（患者、就诊、诊断、检验、用药事实与疾病/药品/检验维度），以及 36 道分难度基准题，可在「对比分析」页现场复跑。

---

## 核心能力

- **本体增强管线（确定性）**：词典识别 → 关系链接 → 本体推理 → 路径规划 → SQL 生成与校验，全程确定性 Java，不调用 LLM，结果可复现。
- **传统 NL2SQL 管线**：模式读取 → 列名匹配 → 关联推断 → DeepSeek 生成 → 8 条风险规则检测。
- **公平对比**：两条管线共用同一个 `SafeQueryExecutor` 与同一份结果结构，数字同源，谁也不能绕过安全出口。
- **可解释**：本体侧每个决策（含未选中的分支与理由）写入结构化轨迹；置信度按公式逐项扣分并列出依据。
- **本体运维**：本体变更落审计表（`ont_change_log`），支持回滚、热重载与覆盖缺口扫描；运行期定时探测库端版本，自动同步多副本内存。
- **只读安全**：所有 SQL 只经 `SafeQueryExecutor` 一条出口，四层防线拦截；站点走 session 登录 + CSRF + RBAC。
- **健壮性**：LLM 调用双级缓存（L1 Caffeine + L2 数据库）与滑动窗口熔断，上游不可用时降级为确定性 Mock。
- **零构建前端**：原生 ES module 单页应用（七个页面），无需打包工具。

---

## 双管线对比

```mermaid
sequenceDiagram
    autonumber
    participant U as 浏览器 SPA
    participant Q as QueryController
    participant O as 本体增强管线
    participant T as 传统 NL2SQL 管线
    participant S as SafeQueryExecutor
    participant D as MySQL 8

    U->>Q: POST /api/query/compare {question}
    par 本体侧（确定性 Java，无 LLM）
        Q->>O: 词典识别→关系链接→本体推理→路径规划→SQL 生成校验
        O->>S: 候选 SQL（EXISTS 展开）
    and 传统侧（DeepSeek）
        Q->>T: 模式读取→列名匹配→关联推断→生成→风险检测
        T->>S: 候选 SQL
    end
    S->>D: 单条 SELECT（10s 超时 / 500 行上限）
    D-->>S: 结果集
    S-->>Q: 同源结果结构
    Q-->>U: 两侧结果 + SQL + 风险证据 + 语义轨迹
```

| 维度 | 本体增强管线 | 传统 NL2SQL 管线 |
|------|--------------|------------------|
| 决策来源 | 词典 / 关系 / 推理规则（确定性） | 大模型端到端生成 |
| 是否调用 LLM | 否 | 是（可降级 Mock） |
| 同义词处理 | `ont_synonym` 归一 + 标准码映射 | 字符串匹配，易漏配 |
| 时间修饰 | 本体规则就近挂靠 + 方言时间窗口 | 依赖模型自行理解 |
| 多表扇出 | 以患者为锚展开 `EXISTS` 子查询 | 直接 JOIN，存在扇出风险 |
| 可解释性 | 全决策轨迹 + 置信度扣分依据 | 仅输出 SQL 与风险提示 |
| 结果出口 | 共用 `SafeQueryExecutor` | 共用 `SafeQueryExecutor` |

---

## 系统架构

```mermaid
flowchart TB
    subgraph Client[浏览器]
        SPA[零构建 SPA · 原生 ES module · 七页面]
    end

    subgraph Web[Web 与安全层]
        TRACE[TraceIdFilter · MDC / X-Request-Id]
        SEC[Spring Security · session 登录 + CSRF + RBAC]
        CTRL[Controllers · query / ontology / meta / benchmark]
    end

    subgraph Engine[问数引擎]
        ONT[本体增强管线 · 确定性 Java]
        TRAD[传统 NL2SQL 管线 · DeepSeek]
        RISK[风险检测 · 8 规则 + 真实证据查询]
        BENCH[基准运行器 · 36 题同跑比对]
    end

    subgraph Guard[安全出口]
        SAFE[SafeQueryExecutor · 唯一 SQL 出口]
    end

    subgraph Data[数据与本体]
        META[(ont_* 本体元表)]
        BIZ[(dim_* / fact_* 业务表)]
        CACHE[(llm_cache)]
    end

    subgraph Obs[可观测性]
        PROM[Prometheus 指标 · /actuator/prometheus]
        LOG[JSON 日志 · logback-spring]
    end

    SPA --> SEC
    SEC --> CTRL
    TRACE -.-> CTRL
    CTRL --> ONT
    CTRL --> TRAD
    CTRL --> BENCH
    TRAD --> RISK
    ONT --> SAFE
    TRAD --> SAFE
    BENCH --> SAFE
    SAFE --> BIZ
    ONT --> META
    TRAD --> CACHE
    CTRL -.-> PROM
    CTRL -.-> LOG
```

**本体即 7 张 MySQL 元表**（启动时由 `OntologyRepository` 全量加载进内存），不依赖图数据库或三元组存储：类层级、实例、同义词、对象关系、数据属性、到物理表列的映射、推理规则。映射中的 `{t}` 是事件表别名占位符，同一实例经不同关系到达时由路径规划解析，本体因此与物理存储解耦。

**安全边界**：`SafeQueryExecutor` 是两侧唯一的 SQL 出口，四层防线依次为注释剥离 → 关键字白名单 → 字符串外分号扫描 → JSqlParser AST 只读校验，DML/DDL 关键字直接拒绝；执行侧再叠加单条 SELECT、10 秒超时、500 行上限。

---

## 本体推理管线

同义词写法与时间修饰歧义由确定性步骤消解，最终以患者为锚展开为若干 `EXISTS` 子查询，天然免疫多表 JOIN 扇出。

```mermaid
flowchart LR
    A[词典识别<br/>DictionaryNer] --> B[关系链接<br/>RelationLinker]
    B --> C[本体推理<br/>ReasoningService]
    C --> D[路径规划<br/>PathPlanner]
    D --> E[SQL 生成<br/>sqlgen 构建器]
    E --> F[SQL 校验<br/>QueryVerifier]
    F --> G[SafeQueryExecutor]
```

**本体推理**覆盖同义归一、子类闭包、时间就近挂靠、值域校验、合取/析取判别、否定识别等能力，每个决策（含未选中分支与理由）都写入轨迹。SQL 生成按意图分派到 `CountSqlBuilder` / `ListSqlBuilder` / `AvgSqlBuilder` / `RatioSqlBuilder` / `TopNSqlBuilder` / `GroupSqlBuilder`，并由 `SqlDialect` 抽象隔离 MySQL / PostgreSQL 专有函数（`DATE_SUB`、`TIMESTAMPDIFF` vs `INTERVAL`、`AGE`）。

---

## 实测结果

基准共 36 题（简单单表 / 两表关联 / 多表复杂 / 同义词理解 / 时间修饰歧义 / 多层推理，各 6 题）。每题的金标准 SQL 与待测 SQL 同时执行、按标量精确比对，因此时间相对题不依赖固定答案。

| 运行模式 | 本体准确率 | 传统准确率 |
|----------|------------|------------|
| 确定性 Mock（秒级） | 36/36（100%） | 2/36（6%） |
| 真实 `deepseek-flash` | 36/36（100%） | 18/36（50%） |

本体侧 36 题总耗时约 0.4 秒；传统侧走真实 LLM 时约 149 秒。除了「答错」，传统侧还有「答对但 SQL 脆弱」的情况：靠 `LIKE '%二甲双胍%'` 匹配名称列，风险检测跑真实证据查询后可量化出漏配比例，界面上直接给出命中行数、标准码全量与漏配行数。

> [!NOTE]
> 上面的数字来自本仓库的演示数据，可在「对比分析」页现场复跑。测试环境无法连接数据库时，集成测试会自动跳过，不影响单元测试结果。

---

## 数据库架构

库 `ontoiq`，共三类表：本体元表、业务维度/事实表、基础设施表。建表遵循《Java开发手册》规约（小写下划线、不可为空、无外键/级联、无存储过程），脚本幂等可重复执行。

### 本体模型

```mermaid
flowchart LR
    CLS[ont_class<br/>本体类] --> INS[ont_instance<br/>本体实例]
    CLS --> REL[ont_relation<br/>对象关系]
    CLS --> ATTR[ont_attribute<br/>数据属性]
    INS --> SYN[ont_synonym<br/>同义词]
    INS --> MAP[ont_mapping<br/>→ 物理表列]
    INS --> RULE[ont_rule<br/>推理规则]
    MAP --> BIZ[(dim_* / fact_*)]
```

| 表 | 职责 |
|----|------|
| `ont_class` | 本体类（概念层级，`parent_id` 构成树） |
| `ont_instance` | 本体实例，`code` 即业务标准编码（如 `E11` / `D_METFORMIN` / `LAB_HBA1C`） |
| `ont_synonym` | 同义词条，指向实例或类 |
| `ont_relation` | 类间对象关系（定义域 → 值域） |
| `ont_attribute` | 本体数据属性（类 → 属性名/类型） |
| `ont_mapping` | 本体到物理表列映射（`{t}` 为事件表别名占位） |
| `ont_rule` | 本体推理规则（同义/子类/时间/值域等） |
| `ont_change_log` | 本体变更审计与版本（运维回滚/热重载依据） |

### 业务与基础设施表

| 分类 | 表 |
|------|----|
| 维度 | `dim_department`、`dim_disease`、`dim_drug`、`dim_lab_test`、`dim_patient` |
| 事实 | `fact_visit`、`fact_diagnosis`、`fact_lab_result`、`fact_medication` |
| 基础设施 | `llm_cache`（LLM 响应缓存）、`benchmark_run` / `benchmark_item`（基准汇总与明细） |

### 数据库脚本与迁移

初始化脚本分两套，职责不同：

- `src/main/resources/db/01_schema.sql` ～ `04_ontology_ops.sql`：**容器入口初始化**。MySQL 容器首次启动时由 `docker-entrypoint` 按序号自动执行；脚本自带 `SET NAMES utf8mb4`，不依赖客户端字符集。
- `src/main/resources/db/migration/V1_0__schema.sql` ～ `V1_3__ontology_ops.sql`：**应用内迁移**。由 `DatabaseMigrationService` 在应用启动时执行，记录 SHA-256 校验和做防篡改，支持 `baseline-on-existing`；可通过 `ONTOIQ_MIGRATION_ENABLED=false` 关闭并交由外部 DBA 执行。

---

## 技术栈

| 分类 | 技术 |
|------|------|
| 语言 / 运行时 | Java 21 |
| 主框架 | Spring Boot 3.5（web / validation / jdbc / security / actuator，无 JPA、无 Lombok） |
| 数据库 | MySQL 8 + `mysql-connector-j`，HikariCP 连接池 |
| SQL 解析 | JSqlParser 4.9（AST 只读校验） |
| 缓存 | Caffeine 3.1.8（L1）+ `llm_cache` 表（L2） |
| 认证授权 | Spring Security（session 表单登录 + CSRF Cookie + RBAC） |
| 可观测性 | Micrometer + Prometheus、SLF4J + Logback（JSON 日志 + traceId） |
| API 文档 | SpringDoc OpenAPI 2.8.5（`/v3/api-docs`、`/swagger-ui/index.html`） |
| 测试 | JUnit 5 + Spring Boot Test + Testcontainers 1.19.8（MySQL）+ JaCoCo |
| 前端 | 原生 ES module 单页应用，零构建 |
| 容器化 | 多阶段 Dockerfile（非 root）+ Docker Compose |

---

## 功能矩阵

前端为原生 ES module 单页应用，共七个页面：

| 路由 | 页面 | 说明 |
|------|------|------|
| `#/compare` | 对比问答 | 主演示入口：同一问题，双管线并排对比 |
| `#/ontology-qa` | 本体问数 | 仅走本体增强管线 |
| `#/traditional-qa` | 传统问数 | 仅走传统 NL2SQL 管线 |
| `#/graph` | 本体图谱 | 类层级 / 关系 / 实例可视化 |
| `#/parser` | 语义解析过程 | 展示本体侧逐步决策轨迹与置信度 |
| `#/ops` | 本体运维 | 实例/同义词/映射增删改、回滚、热重载、覆盖扫描（需管理员） |
| `#/comparison` | 对比分析 | 36 题基准运行与历史结果对比 |

---

## 快速开始

### 方式一：Docker Compose（推荐）

只需一台装了 Docker 的机器。MySQL 容器首次启动时会按序号自动执行 `src/main/resources/db/` 下的初始化脚本。

> [!IMPORTANT]
> 站点登录口令没有内置默认值，`docker-compose.yml` 要求显式注入 `ONTOIQ_ADMIN_PASSWORD`，缺失时 compose 会直接报错。

```bash
ONTOIQ_ADMIN_PASSWORD=ontoiq-demo docker compose up -d --build
```

或在项目根目录新建 `.env`（未跟踪）：

```dotenv
ONTOIQ_ADMIN_PASSWORD=ontoiq-demo
# 可选：接入真实大模型；留空则传统侧降级为确定性 Mock
ONTOIQ_LLM_API_KEY=
ONTOIQ_LLM_MODEL=deepseek-flash
```

随后浏览器打开 http://localhost:8080 ，用 `admin` / `ontoiq-demo` 登录，从「对比问答」页开始。

> [!NOTE]
> 容器与应用均默认仅绑定回环地址（`127.0.0.1:8080`），避免未加反向代理直接向外网暴露未加密服务；对外部署时按需设置 `ONTOIQ_BIND_ADDRESS=0.0.0.0`。

### 方式二：本地 Maven

需要 JDK 21、Maven 3.9+，以及一个可建库建表的 MySQL 8。

1. 初始化数据库（四个脚本均幂等，可重复执行）：

```bash
M="mysql -udemo -pdemo --default-character-set=utf8mb4"
$M < src/main/resources/db/01_schema.sql
$M < src/main/resources/db/02_ontology_seed.sql
$M < src/main/resources/db/03_data.sql
$M < src/main/resources/db/04_ontology_ops.sql
```

2. 在项目根目录新建 `local.yml`（已被 `.gitignore` 忽略）：

```yaml
spring:
  datasource:
    username: demo
    password: demo
ontoiq:
  security:
    users:
      - username: admin
        password: 你的站点登录密码
        roles:
          - ROLE_ADMIN
  llm:
    api-key: sk-你的密钥    # 可留空
```

3. 构建并启动：

```bash
mvn -q package
mvn spring-boot:run        # http://localhost:8080
```

> [!IMPORTANT]
> 站点登录口令与数据库账号口令没有内置默认值，缺失时应用会拒绝启动。请通过 `local.yml` 或环境变量注入（环境变量优先级更高）。

> [!NOTE]
> 未配置 LLM 密钥时，传统侧会自动降级为确定性 Mock 生成器，界面以「模拟模式」徽标如实标注，系统照常可用。

### 环境变量

| 变量 | 默认 | 说明 |
|------|------|------|
| `SERVER_PORT` | `8080` | 服务端口 |
| `ONTOIQ_BIND_ADDRESS` | `127.0.0.1` | 绑定地址；对外部署设为 `0.0.0.0` |
| `ONTOIQ_DB_HOST` / `ONTOIQ_DB_PORT` | `127.0.0.1` / `3306` | MySQL 地址 |
| `ONTOIQ_DB_USERNAME` / `ONTOIQ_DB_PASSWORD` | `demo`（compose 默认） | 数据库账号，本地运行需显式提供 |
| `ONTOIQ_ADMIN_USERNAME` | `admin` | 站点管理员账号 |
| `ONTOIQ_ADMIN_PASSWORD` | 无 | 站点管理员口令（必须提供） |
| `ONTOIQ_LLM_ENABLED` | `true` | 关闭后传统侧固定走 Mock |
| `ONTOIQ_LLM_API_KEY` | 空 | DeepSeek 密钥，留空即 Mock |
| `ONTOIQ_LLM_MODEL` | `deepseek-flash` | 模型名 |
| `ONTOIQ_MIGRATION_ENABLED` | `true` | 是否启用应用内数据库迁移 |

---

## API 文档

SpringDoc 提供在线 OpenAPI 3 文档：

- Swagger UI：`http://localhost:8080/swagger-ui/index.html`
- OpenAPI JSON：`http://localhost:8080/v3/api-docs`

主要接口：

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | `/api/query/compare` | 双管线并行对比（主演示入口） |
| POST | `/api/query/ontology` | 仅本体管线 |
| POST | `/api/query/traditional` | 仅传统管线 |
| GET | `/api/ontology/tree` `/graph` `/entity/{code}` | 本体图谱三端点 |
| GET | `/api/meta/tables` | 数据源表字典（需管理员） |
| GET | `/api/meta/llm-status` `/cost-summary` | LLM 状态与 Token 成本汇总 |
| POST | `/api/meta/llm-cache/clear` | 清空 LLM 缓存（需管理员） |
| POST | `/api/benchmark/run?forceMock=true` | 运行 36 题基准（需管理员） |
| GET | `/api/benchmark/latest` | 最近一次基准结果（需管理员） |
| GET | `/api/ontology/admin/instances` `/changes` `/coverage` | 本体运维查询（需管理员） |
| POST | `/api/ontology/admin/instance` `/instance/update` `/instance/delete` | 实例增删改（需管理员） |
| POST | `/api/ontology/admin/synonym/add` `/synonym/delete` `/mapping/update` | 同义词与映射维护（需管理员） |
| POST | `/api/ontology/admin/reload` `/revert` | 热重载 / 变更回退（需管理员） |
| GET | `/api/security/csrf` | 公开 CSRF 令牌端点 |

**鉴权规则**：除公开端点（`/api/security/csrf`、`/actuator/health*`、`/actuator/info`、`/actuator/prometheus`、`/v3/api-docs/**`、`/swagger-ui/**`）外，`/api/**` 需登录（session 表单登录 + CSRF Cookie）；`/api/benchmark/**`、`/api/ontology/admin/**`、`/api/meta/llm-cache/**`、`/api/meta/tables` 需 `ROLE_ADMIN`。未登录或越权访问返回 JSON `{code, message}`（`A0401` / `A0403`）。

---

## 工程化与交付

### 持续集成（GitHub Actions）

`.github/workflows/ci.yml`，`push` 到 `main`/`master`/`develop` 或发起 PR 时触发，单个 `Build, Test & Smoke Gate` Job：

| 步骤 | 内容 |
|------|------|
| 初始化数据库 | 用 MySQL 8 服务容器执行 `db/01~04` 脚本 |
| 单元测试 | `mvn test`（Surefire） |
| 集成测试与基准冒烟 | `mvn verify -DskipUnitTests=true`（Failsafe + Testcontainers / 外部 MySQL） |
| 打包 | `mvn package -DskipTests`（可执行 Fat JAR） |
| 容器探活 | `docker build` 后拉起容器，校验 `/actuator/health`、`/v3/api-docs`、`/swagger-ui/index.html` |
| 归档 | 上传 Surefire / Failsafe 测试报告 |

### 质量门禁

- **Jacoco**：`verify` 阶段强制行覆盖 ≥ 0.70、分支覆盖 ≥ 0.60，未达标即构建失败。
- **测试规模**：单元测试 **254** 条（45 个测试类，纯内存）；集成测试 **35** 条，覆盖迁移、本体仓库、事务回滚与审计、上下文装配、安全过滤链、36 题问答冒烟等。无 Docker / MySQL 时集成测试自动跳过。

```bash
mvn test        # 只跑单元测试，无外部依赖
mvn verify      # 额外跑集成测试（需要 MySQL 或 Docker）
```

### 容器与运行时

- 多阶段 `Dockerfile`：`maven:3.9-eclipse-temurin-21-alpine` 构建 → `eclipse-temurin:21-jre-alpine` 运行，以非 root 账号启动，并内置健康检查探针。
- `docker-compose.yml`：`mysql:8.0` + 应用，MySQL 数据卷持久化，`depends_on` 健康门控。
- **可观测性**：`/actuator/prometheus` 暴露 Micrometer 指标（`ontoiq_query_duration_seconds`、`ontoiq_llm_tokens_total`、`ontoiq_safe_query_interceptions_total`、`ontoiq_cache_hits_total`、`ontoiq_ontology_queries_total`）；`TraceIdFilter` 为每个请求注入 traceId 写入 MDC 并在响应头回显 `X-Request-Id`；`logback-spring.xml` 输出单行 JSON 日志。

---

## 项目结构

```
src/main/java/com/ontoiq/
├── ontology/     本体模型 / 加载 / NER / 关系链接 / 推理 / 路径 / SQL 生成 / 校验 / 管线编排
│   ├── ops/        运维写操作、审计、回退、覆盖扫描
│   ├── reasoning/  意图解析与约束挂载
│   └── sqlgen/     各类意图的 SQL 构建器 + SqlDialect（MySQL / PostgreSQL）
├── tradnl/       传统管线：模式读取 / 列名匹配 / 关联推断 / 编排
├── llm/          DeepSeek 客户端 / 双级缓存 / 熔断 / SQL 抽取 / Mock 生成器
├── risk/         SQL 风险检测（8 条规则 + 真实证据查询）
├── compare/      双管线并行编排
├── benchmark/    基准运行器（36 题同跑比对）
├── sql/          SafeQueryExecutor（唯一 SQL 出口）
├── db/           应用内数据库迁移服务
├── metrics/      Micrometer / Prometheus 指标埋点
├── trace/        请求级 traceId 上下文
├── web/          控制器、全局异常、TraceIdFilter
├── config/       配置属性与安全过滤链、OpenAPI 配置
└── support/      共享 DTO、置信度模型与轻量分词

src/main/resources/
├── db/           01 建表 / 02 本体种子 / 03 确定性数据 / 04 本体变更审计
│   └── migration/ 应用内迁移脚本（V1_0 ~ V1_3）
├── benchmark/    questions.json（36 题题库）
├── static/       前端 SPA（七个页面，零构建）
└── logback-spring.xml  JSON 日志配置

Dockerfile             多阶段构建（非 root）
docker-compose.yml     MySQL + 应用编排
.github/workflows/     GitHub Actions CI
```

---

## 架构决策

| 决策项 | 方案 | 考虑 |
|--------|------|------|
| 知识表示 | 本体 = 7 张 MySQL 元表（内存加载） | 复用现有关系库，零额外部署；映射层 `{t}` 占位解耦本体与物理存储 |
| 问答引擎 | 确定性 Java 管线 + LLM 管线并存 | 确定性侧可复现、可解释；LLM 侧作为真实对照基线 |
| 多表关联 | 以患者为锚展开 `EXISTS` 子查询 | 天然免疫 JOIN 扇出导致的计数放大 |
| SQL 安全 | 单一出口 `SafeQueryExecutor` + 四层防线 | 两侧共用同一出口，数字同源且不可绕过 |
| LLM 健壮性 | 双级缓存（Caffeine + 表）+ 滑动窗口熔断 | 演示可复现、降本；上游异常时快速失败并降级 Mock |
| SQL 方言 | `SqlDialect` 抽象（MySQL / PostgreSQL） | 隔离数仓专有函数，便于横向替换底层库 |
| 数据库迁移 | 应用内 `DatabaseMigrationService` + SHA-256 校验和 | 结构变更可控可审计，支持在既有库上 baseline |
| 站点安全 | session 登录 + CSRF Cookie + RBAC | SPA 友好；管理员与普通用户分级，敏感端点显式提权 |
| 前端形态 | 原生 ES module，零构建 | 降低演示与部署门槛，无需 Node 构建链 |
