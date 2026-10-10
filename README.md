<div align="center">

# OntoIQ

**把领域知识建模为轻量本体，用确定性管线把自然语言问题转成 SQL，并与纯 LLM 方案在同一份数据上并排对比。**

本体增强管线（确定性 Java） · 传统 NL2SQL 管线（DeepSeek） · Spring Boot · MySQL 8

[功能](#功能) · [快速开始](#快速开始) · [工作原理](#工作原理) · [实测结果](#实测结果) · [接口](#接口) · [技术栈](#技术栈) · [项目结构](#项目结构) · [开发与测试](#开发与测试)

</div>

---

OntoIQ 是一个可运行的原型系统。同一个自然语言问题，两条管线各自在数据库上真实执行 SQL、各自返回结果，页面上逐字对比。差异不是脚本编排出来的，而是数据里真实存在的陷阱——同义词写法散布、时间修饰歧义、多表 JOIN 扇出、端到端黑盒——被两种方法真实处理的结果。

核心演示问题：

> 近一个月诊断为 2 型糖尿病且 HbA1c 大于 7 的患者中，使用二甲双胍治疗的有多少人？

## 功能

- **本体增强管线**：词典识别 → 关系链接 → 本体推理 → 路径规划 → SQL 生成与校验，全程确定性 Java，不调用 LLM。
- **传统 NL2SQL 管线**：模式读取 → 列名匹配 → 关联推断 → DeepSeek 生成 → 8 条风险规则检测。
- **公平对比**：两条管线共用同一个 `SafeQueryExecutor` 与同一份结果结构，数字同源，谁也不能绕过安全出口。
- **可解释**：本体侧每个决策（含未选中的分支与理由）写入结构化轨迹；置信度按公式逐项扣分并列出依据。
- **本体运维**：本体变更落审计表，支持回滚、热重载与覆盖缺口扫描。
- **只读安全**：所有 SQL 只经 `SafeQueryExecutor` 一条出口。
- **零构建前端**：原生 ES module 单页应用，无需打包工具。

## 快速开始

### 方式一：Docker Compose（推荐）

只需一台装了 Docker 的机器。MySQL 容器首次启动时会按序号自动执行 `src/main/resources/db/` 下的初始化脚本。

```bash
docker compose up -d --build
```

浏览器打开 http://localhost:8080 ，用 `admin` / `ontoiq-demo` 登录（可用环境变量 `ONTOIQ_ADMIN_PASSWORD` 覆盖），从「对比问答」页开始。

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

## 工作原理

```
浏览器 SPA（static/，原生 ES module，零构建）
  │  fetch JSON（字段契约见「接口」表）
  ▼
Spring Boot 8080（Java 21）
  ├─ 本体增强管线（确定性 Java，无 LLM）
  │    词典识别 → 关系链接 → 本体推理 → 路径规划 → SQL 生成校验
  ├─ 传统 NL2SQL 管线
  │    模式读取 → 列名匹配 → 关联推断 → DeepSeek 生成 → 风险检测
  └─ SafeQueryExecutor（唯一 SQL 出口：单条 SELECT、10 秒超时、500 行上限）
         │
         ▼
      MySQL 8（ontoiq 库：ont_* 本体元表 + dim_*/fact_* 业务表）
```

**本体即 7 张 MySQL 元表**（启动时全量加载进内存），不依赖图数据库或三元组存储：类层级、实例、同义词、对象关系、数据属性、到物理表列的映射、推理规则。映射中的 `{t}` 是事件表别名占位符，同一实例经不同关系到达时由路径规划解析，本体因此与物理存储解耦。

**本体推理**覆盖同义归一、子类闭包、时间就近挂靠、值域校验、合取/析取判别、否定识别等能力，每个决策都写入轨迹。生成的 SQL 以患者为锚展开为若干 `EXISTS` 子查询，天然免疫多表 JOIN 扇出。

**安全边界**：`SafeQueryExecutor` 是两侧唯一的 SQL 出口，四层防线依次为注释剥离 → 关键字白名单 → 字符串外分号扫描 → JSqlParser AST 只读校验，DML/DDL 关键字直接拒绝。

## 实测结果

基准共 36 题（简单单表 / 两表关联 / 多表复杂 / 同义词理解 / 时间修饰歧义 / 多层推理，各 6 题）。每题的金标准 SQL 与待测 SQL 同时执行、按标量精确比对，因此时间相对题不依赖固定答案。

| 运行模式 | 本体准确率 | 传统准确率 |
|---|---|---|
| 确定性 Mock（秒级） | 36/36（100%） | 2/36（6%） |
| 真实 `deepseek-flash` | 36/36（100%） | 18/36（50%） |

本体侧 36 题总耗时约 0.4 秒；传统侧走真实 LLM 时约 149 秒。除了「答错」，传统侧还有「答对但 SQL 脆弱」的情况：靠 `LIKE '%二甲双胍%'` 匹配名称列，风险检测跑真实证据查询后可量化出漏配比例，界面上直接给出命中行数、标准码全量与漏配行数。

> [!NOTE]
> 上面的数字来自本仓库的演示数据，可用「效果分析」页现场复跑。测试环境无法连接数据库时，集成测试会自动跳过，不影响单元测试结果。

## 接口

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/query/compare` | 双管线并行对比（主演示入口） |
| POST | `/api/query/ontology` | 仅本体管线 |
| POST | `/api/query/traditional` | 仅传统管线 |
| GET | `/api/ontology/tree` `/graph` `/entity/{code}` | 本体图谱三端点 |
| GET | `/api/meta/tables` `/llm-status` | 数据源与 LLM 状态 |
| POST | `/api/meta/llm-cache/clear` | 清空 LLM 缓存（演示前重置） |
| POST | `/api/benchmark/run?forceMock=true` | 运行 36 题基准 |
| GET | `/api/benchmark/latest` | 最近一次基准结果 |
| GET/POST | `/api/ontology/admin/*` | 本体运维（需 `ROLE_ADMIN`） |
| GET | `/api/security/csrf` | 公开 CSRF 令牌端点 |

除公开的 CSRF 令牌端点外，`/api/**` 需要登录（session 表单登录 + CSRF Cookie）；`/api/ontology/admin/**` 与 `/api/benchmark/**` 需要 `ROLE_ADMIN`。未登录或越权访问返回 JSON `{code, message}`（`A0401` / `A0403`）。默认只监听 `127.0.0.1`，对外部署时经反向代理按需放开 `ONTOIQ_BIND_ADDRESS=0.0.0.0`。

## 技术栈

- Java 21 + Spring Boot 3.5（starter-web / starter-jdbc / starter-security / starter-actuator，无 JPA、无 Lombok）
- MySQL 8 + `mysql-connector-j`
- JSqlParser 4.9（SQL AST 只读校验）
- 原生 ES module 前端，零构建

## 项目结构

```
src/main/java/com/ontoiq/
├── ontology/    本体模型 / 加载 / NER / 关系链接 / 推理 / 路径 / SQL 生成 / 校验 / 管线编排
│   ├── ops/     运维写操作、审计、回退、覆盖扫描
│   ├── reasoning/ 意图解析与约束挂载
│   └── sqlgen/  各类意图的 SQL 构建器
├── tradnl/      传统管线：模式读取 / 列名匹配 / 关联推断 / 编排
├── llm/         DeepSeek 客户端 / 缓存 / SQL 抽取 / Mock 生成器
├── risk/        SQL 风险检测（8 条规则 + 真实证据查询）
├── compare/     双管线并行编排
├── benchmark/   基准运行器（36 题同跑比对）
├── sql/         SafeQueryExecutor（唯一 SQL 出口）
├── web/         控制器与全局异常
├── config/      配置属性与安全过滤链
└── support/     共享 DTO 与轻量分词

src/main/resources/
├── db/          01 建表 / 02 本体种子 / 03 确定性数据 / 04 本体变更审计
├── benchmark/   questions.json（36 题题库）
└── static/      前端 SPA（七个页面）
```

## 开发与测试

```bash
mvn test        # 只跑单元测试，无外部依赖
mvn verify      # 额外跑集成测试（需要 MySQL）
```

- 单元测试 233 条（42 个测试类），纯内存执行；其中包含一条无数据库依赖的 Spring 上下文装配冒烟测试，可在无 Docker 环境下捕获 Bean 装配回归。
- 集成测试 33 条，覆盖迁移、本体仓库、事务回滚与审计、Spring 上下文装配、安全过滤链、36 题问答冒烟等；当 MySQL（Docker）不可达时自动跳过。
- CI 配置位于 `.github/workflows/ci.yml`，会拉起 MySQL 服务并执行单元测试、集成测试、打包、容器探活（`/actuator/health`、`/v3/api-docs`、`/swagger-ui/index.html`）与 JaCoCo 覆盖率门禁。
