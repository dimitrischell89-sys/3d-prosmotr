const {app, BrowserWindow, protocol, ipcMain, shell, dialog, net, Menu} = require('electron');
const path = require('path');
const fs = require('fs');
const {pathToFileURL} = require('url');

const MODEL_RE = /\.(stl|3mf|step|stp|iges|igs|zip)$/i;
const WWW = path.join(__dirname, 'www');
let win = null, incoming = null;

protocol.registerSchemesAsPrivileged([{scheme: 'app', privileges: {standard: true, secure: true, supportFetchAPI: true, corsEnabled: true, stream: true}}]);

function fileFromArgs(argv) {
  for (let i = argv.length - 1; i >= 1; i--) {
    const a = argv[i];
    if (a && !a.startsWith('-') && MODEL_RE.test(a) && fs.existsSync(a)) return path.resolve(a);
  }
  return null;
}

if (!app.requestSingleInstanceLock()) { app.quit(); }
else {
  app.on('second-instance', (e, argv) => {
    const f = fileFromArgs(argv);
    if (win) { if (win.isMinimized()) win.restore(); win.focus(); }
    if (f) openFile(f);
  });
  incoming = fileFromArgs(process.argv);
  app.whenReady().then(start);
  app.on('window-all-closed', () => app.quit());
}

function openFile(f) {
  incoming = f;
  if (win) win.webContents.executeJavaScript('window.openIncoming && openIncoming()').catch(() => {});
}

function start() {
  protocol.handle('app', req => {
    const u = new URL(req.url);
    if (u.pathname === '/incoming') {
      if (!incoming) return new Response('Not found', {status: 404});
      return net.fetch(pathToFileURL(incoming).toString());
    }
    let p = decodeURIComponent(u.pathname);
    if (p === '/' || !p) p = '/index.html';
    const full = path.normalize(path.join(WWW, p));
    if (!full.startsWith(WWW)) return new Response('Forbidden', {status: 403});
    if (!fs.existsSync(full)) return new Response('Not found', {status: 404});
    return net.fetch(pathToFileURL(full).toString());
  });
  Menu.setApplicationMenu(null);
  win = new BrowserWindow({
    width: 1280, height: 860, minWidth: 420, minHeight: 500, title: '3D Просмотр', backgroundColor: '#f4f5f7',
    icon: path.join(__dirname, 'icon.png'),
    webPreferences: {preload: path.join(__dirname, 'preload.js'), contextIsolation: true, sandbox: false}
  });
  win.webContents.setWindowOpenHandler(({url}) => { if (/^https?:|^mailto:/.test(url)) shell.openExternal(url); return {action: 'deny'}; });
  win.webContents.on('will-navigate', (e, url) => { if (!url.startsWith('app://')) { e.preventDefault(); if (/^https?:|^mailto:/.test(url)) shell.openExternal(url); } });
  // drag & drop of a file onto the window is handled by the page itself
  win.loadURL('app://local/index.html');
  setTimeout(() => checkUpdates(false), 5000);
}

/* ---------- bridge ---------- */
const settingsFile = () => path.join(app.getPath('userData'), 'settings.json');
ipcMain.on('hasIncoming', e => { e.returnValue = !!incoming; });
ipcMain.on('incomingName', e => { e.returnValue = incoming ? path.basename(incoming) : null; });
ipcMain.on('saveSettings', (e, json) => { try { fs.writeFileSync(settingsFile(), json); e.returnValue = true; } catch (err) { e.returnValue = false; } });
ipcMain.on('loadSettings', e => { try { e.returnValue = fs.readFileSync(settingsFile(), 'utf8'); } catch (err) { e.returnValue = null; } });
ipcMain.on('version', e => { e.returnValue = app.getVersion(); });
ipcMain.on('toast', (e, msg) => { if (win) dialog.showMessageBox(win, {message: String(msg)}); });
ipcMain.on('checkUpdates', () => checkUpdates(true));

ipcMain.on('sharePdf', async (e, o) => {
  try {
    const dir = path.join(app.getPath('documents'), 'Angebote');
    fs.mkdirSync(dir, {recursive: true});
    let file = path.join(dir, o.name);
    if (o.target === 'share') {
      const r = await dialog.showSaveDialog(win, {defaultPath: file, filters: [{name: 'PDF', extensions: ['pdf']}]});
      if (r.canceled || !r.filePath) return;
      file = r.filePath;
    }
    fs.writeFileSync(file, Buffer.from(o.b64, 'base64'));
    shell.showItemInFolder(file);
    if (o.target === 'email') {
      const q = 'subject=' + encodeURIComponent(o.subject || '') + '&body=' + encodeURIComponent((o.body || '') + '\n\n');
      shell.openExternal('mailto:' + encodeURIComponent(o.email || '') + '?' + q);
      dialog.showMessageBox(win, {message: 'PDF: ' + file, detail: lang() === 'de' ? 'Das E-Mail-Programm ist geöffnet. Ziehen Sie die PDF aus dem Ordner in die E-Mail.' : lang() === 'en' ? 'Your email app is open. Drag the PDF from the folder into the email.' : 'Почтовая программа открыта. Перетащи PDF из открывшейся папки в письмо.'});
    } else if (o.target === 'whatsapp') {
      let d = String(o.phone || '').replace(/[^\d+]/g, '');
      if (d.startsWith('+')) d = d.slice(1); else if (d.startsWith('00')) d = d.slice(2); else if (d.startsWith('0')) d = '49' + d.slice(1);
      shell.openExternal('https://wa.me/' + d + '?text=' + encodeURIComponent(o.body || ''));
      dialog.showMessageBox(win, {message: 'PDF: ' + file, detail: lang() === 'de' ? 'WhatsApp ist geöffnet. Ziehen Sie die PDF aus dem Ordner in den Chat.' : lang() === 'en' ? 'WhatsApp is open. Drag the PDF from the folder into the chat.' : 'WhatsApp открыт. Перетащи PDF из открывшейся папки в чат.'});
    }
  } catch (err) {
    dialog.showErrorBox('PDF', String(err && err.message || err));
  }
});
function lang() { const l = (app.getLocale() || 'en').slice(0, 2); return ['ru', 'de'].includes(l) ? l : 'en'; }

/* ---------- updates from GitHub (release "desktop") ---------- */
let updater = null;
function checkUpdates(manual) {
  if (!app.isPackaged) { if (manual) dialog.showMessageBox(win, {message: 'Dev build ' + app.getVersion()}); return; }
  try { updater = updater || require('electron-updater').autoUpdater; } catch (e) { return; }
  updater.autoDownload = true;
  updater.removeAllListeners();
  const L = lang();
  updater.on('update-downloaded', info => {
    dialog.showMessageBox(win, {type: 'info', buttons: [L === 'de' ? 'Jetzt neu starten' : L === 'en' ? 'Restart now' : 'Перезапустить', L === 'de' ? 'Später' : L === 'en' ? 'Later' : 'Позже'],
      message: (L === 'de' ? 'Version ' : L === 'en' ? 'Version ' : 'Версия ') + info.version + (L === 'de' ? ' ist bereit.' : L === 'en' ? ' is ready.' : ' загружена.')})
      .then(r => { if (r.response === 0) updater.quitAndInstall(true, true); });
  });
  if (manual) {
    updater.on('update-not-available', () => dialog.showMessageBox(win, {message: (L === 'de' ? 'Sie haben die neueste Version ' : L === 'en' ? 'You have the latest version ' : 'У вас последняя версия ') + app.getVersion()}));
    updater.on('error', err => dialog.showMessageBox(win, {type: 'warning', message: (L === 'de' ? 'Update-Prüfung fehlgeschlagen' : L === 'en' ? 'Update check failed' : 'Не удалось проверить обновления'), detail: String(err && err.message || err).slice(0, 300)}));
    updater.on('update-available', info => dialog.showMessageBox(win, {message: (L === 'ru' ? 'Скачиваю версию ' : L === 'de' ? 'Lade Version ' : 'Downloading version ') + info.version + '…'}));
  }
  updater.checkForUpdates().catch(() => {});
}
