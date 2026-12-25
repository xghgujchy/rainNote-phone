// 测试用 preload：模拟 Android 端的 MojiConvert JS 桥
const { ipcRenderer } = require('electron');
window.MojiConvert = {
  onReady: () => ipcRenderer.send('conv:ready'),
  onDocx: (base64, name) => ipcRenderer.send('conv:docx', { base64, name }),
  onError: (msg) => ipcRenderer.send('conv:error', String(msg || '')),
};
