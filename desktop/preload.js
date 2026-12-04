// Same bridge the page already knows from the Android app.
const {contextBridge, ipcRenderer} = require('electron');
const sync = (ch, ...a) => ipcRenderer.sendSync(ch, ...a);
contextBridge.exposeInMainWorld('AndroidBridge', {
  hasIncoming: () => sync('hasIncoming'),
  incomingName: () => sync('incomingName'),
  sharePdf: (b64, name, target, email, phone, subject, body) => ipcRenderer.send('sharePdf', {b64, name, target, email, phone, subject, body}),
  saveSettings: json => sync('saveSettings', json),
  loadSettings: () => sync('loadSettings'),
  version: () => sync('version'),
  checkUpdates: () => ipcRenderer.send('checkUpdates'),
  toast: msg => ipcRenderer.send('toast', msg),
  desktop: true
});
