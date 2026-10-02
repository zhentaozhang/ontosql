// OntoIQ API 封装 · 端点与字段严格对齐后端 API
//
// devmock 说明：URL 携带 ?devmock=1 时不访问后端，改为返回按契约形状构造的假数据，
// 仅用于前端布局自测（devmock 假数据中的数字不得出现在正式演示口径中），默认关闭。

const DEVMOCK = typeof location !== 'undefined' && new URLSearchParams(location.search).has('devmock');

/** 契约第 7 节定义的核心演示问题 */
export const CORE_QUESTION = '近一个月诊断为2型糖尿病且HbA1c大于7的患者中，使用二甲双胍治疗的有多少人？';

const SERVICE_DOWN_CODE = 'B0001';
const SERVICE_DOWN_MESSAGE = '无法连接后端服务，请确认服务已启动（mvn spring-boot:run，端口 8080）';

/**
 * 构造统一错误对象 {code, message}；aborted 标记页面切换时的请求取消。
 * @param {string} code 5 位错误码
 * @param {string} message 用户可理解的错误信息
 * @param {boolean} aborted 是否为主动取消
 * @returns {Error} 携带 code/aborted 字段的错误
 */
function makeError(code, message, aborted) {
  const error = new Error(message);
  error.code = code;
  error.aborted = Boolean(aborted);
  return error;
}

function isErrorCode(code) {
  return typeof code === 'string' && /^[A-Z]\d{4}$/.test(code);
}

function isLoginPage() {
  return /\/login\.html$/.test(location.pathname);
}

/** 会话失效时跳转登录页（登录页本身不跳）。 */
function redirectToLogin() {
  if (!isLoginPage()) {
    const target = location.pathname + location.hash;
    location.href = '/login.html'
      + (target && target !== '/' ? '?next=' + encodeURIComponent(target) : '');
  }
}

/** 读取 XSRF-TOKEN Cookie（后端 CookieCsrfTokenRepository 下发，非 HttpOnly）。 */
function csrfCookie() {
  const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
  return match ? decodeURIComponent(match[1]) : '';
}

/** 令牌缺失时向公开端点获取并写 Cookie；失败返回空串（后续 403 由调用方提示）。 */
async function primeCsrf() {
  const current = csrfCookie();
  if (current) {
    return current;
  }
  try {
    const response = await fetch('/api/security/csrf');
    const data = await response.json().catch(() => null);
    return data && data.token ? String(data.token) : '';
  } catch (err) {
    return '';
  }
}

/**
 * 底层请求：统一 JSON 解析与错误转译；变更类请求自动附带 CSRF 头。
 * @param {string} path 请求路径
 * @param {Object} options method/body/signal
 * @returns {Promise<Object>} 响应 JSON
 */
async function request(path, options) {
  const config = options || {};
  const method = config.method || 'GET';
  const headers = {};
  const init = { method: method, signal: config.signal };
  if (method !== 'GET' && method !== 'HEAD') {
    let token = csrfCookie();
    if (!token) {
      token = await primeCsrf();
    }
    if (token) {
      headers['X-XSRF-TOKEN'] = token;
    }
  }
  if (config.body !== undefined) {
    headers['Content-Type'] = 'application/json';
    init.body = JSON.stringify(config.body);
  }
  if (Object.keys(headers).length > 0) {
    init.headers = headers;
  }
  let response;
  try {
    response = await fetch(path, init);
  } catch (err) {
    if (err && err.name === 'AbortError') {
      throw makeError('A0408', '请求已取消', true);
    }
    throw makeError(SERVICE_DOWN_CODE, SERVICE_DOWN_MESSAGE);
  }
  if (config.signal && config.signal.aborted) {
    throw makeError('A0408', '请求已取消', true);
  }
  let data = null;
  const text = await response.text().catch(() => '');
  if (text) {
    try {
      data = JSON.parse(text);
    } catch (err) {
      data = null;
    }
  }
  if (!response.ok) {
    if (response.status === 401) {
      redirectToLogin();
      throw makeError('A0401', '未登录或会话已过期，正在跳转登录页');
    }
    if (response.status === 403) {
      const msg = (data && data.message) ? data.message : '无权限访问该资源（需要管理员角色）';
      throw makeError('A0403', msg);
    }
    if (response.status === 503) {
      const msg = (data && data.message) ? data.message : '服务繁忙，请稍后重试';
      throw makeError('B0503', msg);
    }
    const code = data && isErrorCode(data.code) ? data.code : 'H0' + String(response.status).padStart(3, '0');
    const message = data && data.message ? data.message : '请求失败（HTTP ' + response.status + '）';
    throw makeError(code, message);
  }
  return data;
}

// ==================== 查询端点（契约第 1、2 节） ====================

/**
 * POST /api/query/ontology
 * @param {string} question 自然语言问题
 * @param {AbortSignal} signal 取消信号
 * @returns {Promise<Object>} PipelineResult（engine=ontology）
 */
export async function queryOntology(question, signal) {
  if (DEVMOCK) {
    const { buildMockCompare, mockRespond } = await getMock();
    return mockRespond(buildMockCompare(question)).then((data) => data.ontology);
  }
  return request('/api/query/ontology', { method: 'POST', body: { question: question }, signal: signal });
}

/**
 * POST /api/query/traditional
 * @param {string} question 自然语言问题
 * @param {AbortSignal} signal 取消信号
 * @returns {Promise<Object>} PipelineResult（engine=traditional）
 */
export async function queryTraditional(question, signal) {
  if (DEVMOCK) {
    const { buildMockCompare, mockRespond } = await getMock();
    return mockRespond(buildMockCompare(question)).then((data) => data.traditional);
  }
  return request('/api/query/traditional', { method: 'POST', body: { question: question }, signal: signal });
}

/**
 * POST /api/query/compare
 * @param {string} question 自然语言问题
 * @param {AbortSignal} signal 取消信号
 * @returns {Promise<Object>} {question, ontology, traditional}
 */
export async function queryCompare(question, signal, forceMock) {
  if (DEVMOCK) {
    const { buildMockCompare, mockRespond } = await getMock();
    return mockRespond(buildMockCompare(question));
  }
  const body = { question: question };
  if (typeof forceMock === 'boolean') {
    body.forceMock = forceMock;
  }
  return request('/api/query/compare', { method: 'POST', body: body, signal: signal });
}

// ==================== 本体图谱端点（契约第 4 节） ====================

/** GET /api/ontology/tree */
export async function ontologyTree(signal) {
  if (DEVMOCK) {
    const { buildMockTree, mockRespond } = await getMock();
    return mockRespond(buildMockTree());
  }
  return request('/api/ontology/tree', { signal: signal });
}

/** GET /api/ontology/graph */
export async function ontologyGraph(signal) {
  if (DEVMOCK) {
    const { buildMockGraph, mockRespond } = await getMock();
    return mockRespond(buildMockGraph());
  }
  return request('/api/ontology/graph', { signal: signal });
}

/**
 * GET /api/ontology/entity/{code}
 * @param {string} code 类编码或实例编码
 */
export async function entity(code, signal) {
  if (DEVMOCK) {
    const { buildMockEntity, mockRespond } = await getMock();
    return mockRespond(buildMockEntity(code));
  }
  return request('/api/ontology/entity/' + encodeURIComponent(code), { signal: signal });
}

// ==================== 元数据端点（契约第 5 节） ====================

/** GET /api/meta/tables */
export async function metaTables(signal) {
  if (DEVMOCK) {
    const { buildMockTables, mockRespond } = await getMock();
    return mockRespond(buildMockTables());
  }
  return request('/api/meta/tables', { signal: signal });
}

/** GET /api/meta/llm-status */
export async function llmStatus(signal) {
  if (DEVMOCK) {
    const { buildMockLlmStatus, mockRespond } = await getMock();
    return mockRespond(buildMockLlmStatus());
  }
  return request('/api/meta/llm-status', { signal: signal });
}

/** POST /api/meta/llm-cache/clear，响应 {cleared: n} */
export async function clearCache(signal) {
  if (DEVMOCK) {
    const { mockRespond } = await getMock();
    return mockRespond({ cleared: 2 });
  }
  return request('/api/meta/llm-cache/clear', { method: 'POST', signal: signal });
}

/** GET /api/meta/cost-summary Token 消耗与成本量化统计 */
export async function costSummary(signal) {
  if (DEVMOCK) {
    const { mockRespond } = await getMock();
    return mockRespond({
      traditional: {
        cachedQueries: 36,
        promptTokens: 45000,
        completionTokens: 7200,
        totalTokens: 52200,
        estimatedCostCny: 0.0594,
        avgTokensPerQuery: 1450
      },
      ontology: {
        cachedQueries: 36,
        promptTokens: 0,
        completionTokens: 0,
        totalTokens: 0,
        estimatedCostCny: 0,
        avgTokensPerQuery: 0
      },
      costSavingsCny: 0.0594,
      costSavingsPercent: '100%',
      pricingStandard: 'DeepSeek V3 (输入 1.0元/M tokens, 输出 2.0元/M tokens)'
    });
  }
  return request('/api/meta/cost-summary', { signal: signal });
}

/** POST /logout 退出登录（会话式表单登录），成功后重定向到登录页 */
export async function logout(signal) {
  if (DEVMOCK) {
    const { mockRespond } = await getMock();
    return mockRespond({});
  }
  return request('/logout', { method: 'POST', signal: signal });
}

// ==================== 基准端点（契约第 6 节） ====================

/** POST /api/benchmark/run?forceMock=true */
export async function runBenchmark(signal) {
  if (DEVMOCK) {
    const { buildMockBenchmark, mockRespond } = await getMock();
    return mockRespond(buildMockBenchmark(2000));
  }
  return request('/api/benchmark/run?forceMock=true', { method: 'POST', signal: signal });
}

/** GET /api/benchmark/latest；无历史时后端返回 {run: null} */
export async function latestBenchmark(signal) {
  if (DEVMOCK) {
    const { buildMockBenchmark, mockRespond } = await getMock();
    return mockRespond(buildMockBenchmark(0));
  }
  return request('/api/benchmark/latest', { signal: signal });
}

// 仅在 ?devmock=1 时动态加载 mock 假数据模块
function getMock() {
  return import('./mock.js');
}

// ==================== 本体运维端点（契约第 9 节，不设 devmock） ====================

/**
 * GET /api/ontology/admin/instances
 * @param {string} classCode 可选，按类过滤
 * @param {AbortSignal} signal 取消信号
 * @returns {Promise<Array>} 实例列表（含 protected/synonyms/mapping）
 */
export function adminInstances(classCode, signal) {
  const suffix = classCode ? '?classCode=' + encodeURIComponent(classCode) : '';
  return request('/api/ontology/admin/instances' + suffix, { signal: signal });
}

/** POST /api/ontology/admin/instance（body: {classCode,code,nameCn,remark?,synonyms?[],mapping?}） */
export function adminCreateInstance(body, signal) {
  return request('/api/ontology/admin/instance', { method: 'POST', body: body, signal: signal });
}

/** POST /api/ontology/admin/instance/update（body: {code,nameCn?,remark?}） */
export function adminUpdateInstance(body, signal) {
  return request('/api/ontology/admin/instance/update', { method: 'POST', body: body, signal: signal });
}

/** POST /api/ontology/admin/instance/delete（body: {code}） */
export function adminDeleteInstance(code, signal) {
  return request('/api/ontology/admin/instance/delete', {
    method: 'POST', body: { code: code }, signal: signal
  });
}

/** POST /api/ontology/admin/synonym/add（body: {term,targetCode}） */
export function adminAddSynonym(term, targetCode, signal) {
  return request('/api/ontology/admin/synonym/add', {
    method: 'POST', body: { term: term, targetCode: targetCode }, signal: signal
  });
}

/** POST /api/ontology/admin/synonym/delete（body: {term}） */
export function adminDeleteSynonym(term, signal) {
  return request('/api/ontology/admin/synonym/delete', {
    method: 'POST', body: { term: term }, signal: signal
  });
}

/** POST /api/ontology/admin/mapping/update（body: {instanceCode,table,column,valueExpr}） */
export function adminUpdateMapping(body, signal) {
  return request('/api/ontology/admin/mapping/update', { method: 'POST', body: body, signal: signal });
}

/** POST /api/ontology/admin/reload，响应 {reloaded: true} */
export function adminReload(signal) {
  return request('/api/ontology/admin/reload', { method: 'POST', signal: signal });
}

/** GET /api/ontology/admin/changes，响应最近 50 个变更集 */
export function adminChanges(signal) {
  return request('/api/ontology/admin/changes', { signal: signal });
}

/** POST /api/ontology/admin/revert，回退最近一次变更（最新集须非回退集） */
export function adminRevert(signal) {
  return request('/api/ontology/admin/revert', { method: 'POST', signal: signal });
}

/** GET /api/ontology/admin/coverage，响应 {columns:[...]} */
export function adminCoverage(signal) {
  return request('/api/ontology/admin/coverage', { signal: signal });
}
