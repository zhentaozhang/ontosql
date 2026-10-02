// OntoIQ 全局事件总线 (Global Event Bus) · 基于浏览器原生 EventTarget

const emitter = new EventTarget();

/**
 * 触发全局事件
 * @param {string} eventName 事件名称（如 'ontology:updated'）
 * @param {any} [detail] 事件携带的数据
 */
export function emit(eventName, detail) {
  emitter.dispatchEvent(new CustomEvent(eventName, { detail }));
}

/**
 * 监听全局事件
 * @param {string} eventName 事件名称
 * @param {Function} handler 回调函数，接收 detail 参数
 * @returns {Function} 取消监听的清理函数 (unsubscribe)
 */
export function on(eventName, handler) {
  const listener = (event) => handler(event.detail);
  emitter.addEventListener(eventName, listener);
  return () => emitter.removeEventListener(eventName, listener);
}
