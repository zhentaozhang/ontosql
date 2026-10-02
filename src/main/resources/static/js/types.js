// OntoIQ 前端数据结构 JSDoc 规范 · 严格对齐后端 API 字段

/**
 * @typedef {'ontology'|'traditional'} EngineType
 * @typedef {'deterministic'|'llm_real'|'llm_cached'|'llm_mock'} PipelineMode
 * @typedef {'high'|'medium'|'low'} LevelType
 * @typedef {'success'|'syntax_error'|'schema_error'|'timeout'|'none'} SqlStatus
 *
 * @typedef {Object} TraceItem
 * @property {'entity-chip'|'relation-edge'|'leaf-expand'|'path'|'kv'|'sql-preview'|'rule'} type
 * @property {string} [from] 来源实体或文本
 * @property {string} [to] 目标实体或映射
 * @property {string} [label] 关系名称或 KV 键名
 * @property {LevelType|'info'|'ok'} [level] 状态等级
 * @property {string[]} [chain] 路径节点数组
 * @property {string} [rule] 命中规则
 * @property {boolean} [fired] 是否命中
 * @property {string} [detail] 规则说明
 * @property {string} [sql] 预览 SQL
 *
 * @typedef {Object} TraceStep
 * @property {string} key 步骤英文标识（ner/relation/reasoning/path_sql/validate 等）
 * @property {string} title 步骤中文标题
 * @property {'ok'|'warn'|'error'} status 步骤执行状态
 * @property {number} elapsedMs 该步骤耗时毫秒
 * @property {string} summary 一句话简短摘要
 * @property {TraceItem[]} items 步骤详情明细项
 *
 * @typedef {Object} ConfidenceFactor
 * @property {string} label 扣分或加分项名
 * @property {number} score 单项分值
 * @property {number} weight 权重系数
 *
 * @typedef {Object} ConfidenceDTO
 * @property {number} score 置信度分数（0.0 ~ 1.0）
 * @property {LevelType} level 置信度等级
 * @property {string} explanation 说明文案
 * @property {ConfidenceFactor[]} factors 影响因子列表
 *
 * @typedef {Object} RiskItem
 * @property {LevelType} level 风险等级
 * @property {string} rule 规则代码
 * @property {string} title 风险标题
 * @property {string} description 风险描述及证据
 * @property {string} suggestion 规避建议
 *
 * @typedef {Object} QueryResultTable
 * @property {string[]} columns 列名数组
 * @property {string[]} [columnTypes] 列类型数组
 * @property {Array<Array<any>>} rows 二维数据行
 * @property {number} rowCount 返回行数
 * @property {boolean} truncated 是否达到 500 行上限被截断
 *
 * @typedef {Object} PipelineResult
 * @property {EngineType} engine 引擎类型
 * @property {PipelineMode} mode 运行模式
 * @property {string} modeLabel 模式展示标签
 * @property {string|null} fallbackReason 降级原因
 * @property {string} question 自然语言问题
 * @property {TraceStep[]} steps 五步流水线步骤
 * @property {string} sql 生成的 SQL
 * @property {SqlStatus} sqlStatus SQL 状态
 * @property {QueryResultTable} result 执行结果
 * @property {ConfidenceDTO} confidence 置信度对象
 * @property {RiskItem[]} risks 风险检测清单
 * @property {number} totalElapsedMs 总执行耗时毫秒
 *
 * @typedef {Object} CompareResponse
 * @property {string} question 自然语言问题
 * @property {PipelineResult} ontology 本体侧执行结果
 * @property {PipelineResult} traditional 传统侧执行结果
 */
