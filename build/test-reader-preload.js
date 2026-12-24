/* 测试用 preload：模拟 Android 注入的 window.MojiReader 桥接 */
const { contextBridge } = require('electron');
// contextIsolation:false 时直接挂到 window
window.__readerCalls = [];
window.MojiReader = {
  onReady() { window.__readerCalls.push('ready'); },
  onProgress(pct) { window.__readerCalls.push('progress:' + pct); },
  onClose() { window.__readerCalls.push('close'); }
};
