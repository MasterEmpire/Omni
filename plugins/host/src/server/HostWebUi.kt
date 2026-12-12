package com.omni.plugin.host.server

object HostWebUi {

    fun buildHtml(): String = """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Host — Local Share</title>
<style>
  :root {
    --bg: #0b0e14;
    --card: #131822;
    --card2: #1a2130;
    --border: #252e42;
    --text: #f1f5f9;
    --muted: #8b9bb4;
    --blue: #3b82f6;
    --green: #22c55e;
    --red: #ef4444;
    --amber: #f59e0b;
  }
  * { box-sizing: border-box; }
  body {
    margin: 0; padding: 24px 16px 60px;
    background: var(--bg); color: var(--text);
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
  }
  .wrap { max-width: 920px; margin: 0 auto; }
  .topbar {
    display: flex; align-items: center; justify-content: space-between;
    margin-bottom: 20px; gap: 12px; flex-wrap: wrap;
  }
  .brand { display: flex; align-items: center; gap: 10px; }
  .dot { width: 10px; height: 10px; border-radius: 50%; background: var(--green); box-shadow: 0 0 10px var(--green); }
  h1 { margin: 0; font-size: 24px; letter-spacing: -0.4px; }
  .pill {
    font-size: 12px; color: var(--muted); background: var(--card);
    border: 1px solid var(--border); padding: 6px 12px; border-radius: 999px;
  }
  .grid { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 16px; }
  @media (max-width: 760px) { .grid { grid-template-columns: minmax(0, 1fr); } }
  .card {
    background: var(--card); border: 1px solid var(--border);
    border-radius: 18px; padding: 18px; min-width: 0;
  }
  .card h2 {
    margin: 0 0 12px; font-size: 15px; color: var(--muted);
    font-weight: 600; display: flex; align-items: center; justify-content: space-between;
  }
  textarea, input[type=password], input[type=text] {
    width: 100%; background: var(--card2); color: var(--text);
    border: 1px solid var(--border); border-radius: 12px;
    padding: 12px; font-size: 14px; outline: none; font-family: inherit;
  }
  textarea:focus, input:focus { border-color: var(--blue); }
  textarea { min-height: 110px; max-height: 240px; resize: vertical; }
  .btn {
    border: 0; border-radius: 11px; padding: 10px 16px;
    font-size: 13px; font-weight: 600; cursor: pointer;
    background: var(--blue); color: #fff; transition: opacity .15s;
  }
  .btn:hover { opacity: .9; }
  .btn:disabled { opacity: .45; cursor: not-allowed; }
  .btn-ghost { background: var(--card2); color: var(--text); border: 1px solid var(--border); }
  .btn-green { background: var(--green); color: #052e16; }
  .btn-red { background: rgba(239,68,68,.15); color: var(--red); border: 1px solid rgba(239,68,68,.3); padding: 6px 10px; font-size: 12px; }
  .row { display: flex; gap: 8px; align-items: center; margin-top: 10px; flex-wrap: wrap; }
  .dropzone {
    border: 2px dashed var(--border); border-radius: 14px;
    padding: 28px 16px; text-align: center; cursor: pointer;
    background: rgba(26,33,48,.5); transition: border-color .15s, background .15s;
  }
  .dropzone.drag { border-color: var(--blue); background: rgba(59,130,246,.12); }
  .dropzone p { margin: 0; font-size: 14px; color: var(--text); font-weight: 600; }
  .dropzone span { display: block; margin-top: 6px; font-size: 12px; color: var(--muted); }
  .list { display: flex; flex-direction: column; gap: 8px; margin-top: 12px; max-height: 360px; overflow-y: auto; }
  .item {
    background: var(--card2); border: 1px solid var(--border);
    border-radius: 12px; padding: 10px 12px;
    display: flex; align-items: center; justify-content: space-between; gap: 10px;
    min-width: 0;
  }
  .item-main { min-width: 0; flex: 1; }
  .item-title { font-size: 13px; font-weight: 600; overflow-wrap: anywhere; }
  .item-sub { font-size: 11px; color: var(--muted); margin-top: 3px; }
  .text-card {
    background: var(--card2); border: 1px solid var(--border);
    border-radius: 12px; padding: 10px 12px; min-width: 0;
  }
  .text-head {
    display: flex; align-items: center; justify-content: space-between; gap: 8px;
    margin-bottom: 6px;
  }
  .text-actions { display: flex; align-items: center; gap: 6px; flex-shrink: 0; }
  .text-body {
    font-size: 13px; white-space: pre-wrap; overflow-wrap: anywhere; word-break: normal;
    line-height: 1.45; max-height: 160px; overflow-y: auto;
  }
  .text-body.expanded { max-height: 460px; }
  .expand-link {
    display: inline-block; margin-top: 6px; font-size: 11px; font-weight: 600;
    color: var(--blue); cursor: pointer; background: none; border: 0; padding: 0;
  }
  .prog-wrap { margin-top: 12px; background: var(--card2); border-radius: 12px; padding: 12px; border: 1px solid var(--border); display: none; }
  .bar-bg { height: 7px; border-radius: 99px; background: #0b0e14; overflow: hidden; margin-top: 8px; }
  .bar-fill { height: 100%; width: 0%; background: var(--green); transition: width .1s; }
  .login-box {
    max-width: 380px; margin: 70px auto; background: var(--card);
    border: 1px solid var(--border); border-radius: 22px; padding: 28px;
    text-align: center;
  }
  .login-box h2 { margin: 0 0 8px; }
  .login-box p { margin: 0 0 18px; color: var(--muted); font-size: 13px; }
  .err { color: var(--red); font-size: 12px; margin-top: 10px; min-height: 16px; }
  .hidden { display: none !important; }
  a.btn { text-decoration: none; display: inline-block; }
</style>
</head>
<body>
<div class="wrap">

  <div id="loginView" class="login-box hidden">
    <h2>🔒 Host Protected</h2>
    <p>Enter the password shown on your phone to access files & text.</p>
    <form id="loginForm">
      <input id="pwInput" type="password" placeholder="Enter password" autocomplete="current-password" required>
      <div class="row" style="justify-content:center; margin-top:14px;">
        <button class="btn" type="submit" style="width:100%;">Unlock Host</button>
      </div>
      <div id="loginErr" class="err"></div>
    </form>
  </div>

  <div id="appView" class="hidden">
    <div class="topbar">
      <div class="brand">
        <div class="dot"></div>
        <h1>Host</h1>
        <span class="pill" id="connStatus">Connected directly to phone</span>
      </div>
      <button id="logoutBtn" class="btn btn-ghost hidden" onclick="logout()">Lock Session</button>
    </div>

    <div class="grid">
      <!-- Send Files (PC -> Phone) -->
      <div class="card">
        <h2>
          <span>Send Files to Phone</span>
          <span style="font-size:11px;font-weight:400;">Saved to Downloads/Host</span>
        </h2>
        <div id="dropzone" class="dropzone" onclick="document.getElementById('fileInput').click()">
          <p>Drop files here or click to browse</p>
          <span>Streams directly at full Wi-Fi / Hotspot / USB speed</span>
          <input id="fileInput" type="file" multiple class="hidden">
        </div>
        <div id="uploadProg" class="prog-wrap">
          <div style="display:flex;justify-content:space-between;font-size:12px;">
            <span id="progName" style="font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;max-width:65%;">Uploading...</span>
            <span id="progStat" style="color:var(--green);font-family:monospace;">0%</span>
          </div>
          <div class="bar-bg"><div id="progBar" class="bar-fill"></div></div>
        </div>
        <div class="list" id="receivedList"></div>
      </div>

      <!-- Instant Text Share -->
      <div class="card">
        <h2><span>Instant Text & Links</span></h2>
        <textarea id="textBox" placeholder="Type or paste text, URLs, code snippets to send straight to your phone..."></textarea>
        <div class="row">
          <button class="btn" onclick="sendText()">Send to Phone</button>
          <span id="textToast" style="font-size:12px;color:var(--green);"></span>
        </div>
        <div class="list" id="textsList"></div>
      </div>
    </div>

    <!-- Phone -> PC Shared Files -->
    <div class="card" style="margin-top:16px;">
      <h2>
        <span>Files Shared From Phone</span>
        <button class="btn btn-ghost" style="padding:5px 10px;font-size:11px;" onclick="refreshState()">Refresh</button>
      </h2>
      <div class="list" id="sharedList"></div>
    </div>
  </div>
</div>

<script>
let isUploading = false;
let currentTexts = [];
let expandedTextIds = new Set();
let lastTextsSignature = '';

function fmtBytes(b) {
  if (b < 1024) return b + ' B';
  if (b < 1048576) return (b / 1024).toFixed(1) + ' KB';
  if (b < 1073741824) return (b / 1048576).toFixed(1) + ' MB';
  return (b / 1073741824).toFixed(2) + ' GB';
}

function esc(s) {
  const d = document.createElement('div');
  d.textContent = s || '';
  return d.innerHTML;
}

function escAttr(s) {
  return String(s || '')
    .replace(/&/g, '&amp;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

async function refreshState() {
  try {
    const res = await fetch('/api/state', { cache: 'no-store' });
    if (!res.ok) return;
    const data = await res.json();
    if (!data.authenticated) {
      document.getElementById('loginView').classList.remove('hidden');
      document.getElementById('appView').classList.add('hidden');
      return;
    }
    document.getElementById('loginView').classList.add('hidden');
    document.getElementById('appView').classList.remove('hidden');
    document.getElementById('logoutBtn').classList.toggle('hidden', !data.passwordRequired);
    renderTexts(data.texts || []);
    renderShared(data.sharedFiles || []);
    renderReceived(data.receivedFiles || []);
  } catch (e) {}
}

function renderTexts(list, forceRender) {
  const sig = JSON.stringify(list);
  if (!forceRender && sig === lastTextsSignature) return;
  lastTextsSignature = sig;
  currentTexts = list;

  const el = document.getElementById('textsList');
  if (!list.length) {
    el.innerHTML = '<div style="color:var(--muted);font-size:12px;padding:8px 0;">No text shared yet.</div>';
    return;
  }
  el.innerHTML = list.map(t => {
    const safeId = escAttr(t.id);
    const isExp = expandedTextIds.has(t.id);
    const isLong = (t.text || '').length > 260 || (t.text || '').split('\n').length > 6;
    const expandBtn = isLong
      ? '<button type="button" class="expand-link" data-action="expand" data-id="' + safeId + '">' +
          (isExp ? 'Show less' : 'Show more (' + t.text.length + ' chars)') +
        '</button>'
      : '';
    return '<div class="text-card">' +
      '<div class="text-head">' +
        '<div class="item-sub" style="margin-top:0;">' + esc(t.sender) + ' • ' + new Date(t.createdAt).toLocaleTimeString() + '</div>' +
        '<div class="text-actions">' +
          '<button type="button" class="btn btn-ghost" style="padding:5px 10px;font-size:11px;" data-action="copy" data-id="' + safeId + '">Copy</button>' +
          '<button type="button" class="btn btn-red" data-action="del" data-id="' + safeId + '">Del</button>' +
        '</div>' +
      '</div>' +
      '<div class="text-body' + (isExp ? ' expanded' : '') + '">' + esc(t.text) + '</div>' +
      expandBtn +
    '</div>';
  }).join('');
}

document.getElementById('textsList').addEventListener('click', async (e) => {
  const btn = e.target.closest('button[data-action]');
  if (!btn) return;
  const action = btn.getAttribute('data-action');
  const id = btn.getAttribute('data-id');
  if (!id) return;

  if (action === 'copy') {
    const found = currentTexts.find(x => x.id === id);
    if (found) {
      await copyTxt(found.text);
      const prev = btn.textContent;
      btn.textContent = 'Copied!';
      setTimeout(() => { btn.textContent = prev; }, 1200);
    }
  } else if (action === 'del') {
    await delText(id);
  } else if (action === 'expand') {
    if (expandedTextIds.has(id)) expandedTextIds.delete(id);
    else expandedTextIds.add(id);
    renderTexts(currentTexts, true);
  }
});

function renderShared(list) {
  const el = document.getElementById('sharedList');
  if (!list.length) {
    el.innerHTML = '<div style="color:var(--muted);font-size:12px;padding:8px 0;">Tap "Pick Files" on your phone to make files downloadable here.</div>';
    return;
  }
  el.innerHTML = list.map(f =>
    '<div class="item"><div class="item-main">' +
      '<div class="item-title">' + esc(f.name) + '</div>' +
      '<div class="item-sub">' + fmtBytes(f.sizeBytes) + '</div>' +
    '</div>' +
    '<a class="btn btn-green" style="flex-shrink:0;" href="/api/shared/' + encodeURIComponent(f.id) + '" download="' + escAttr(f.name) + '">Download</a></div>'
  ).join('');
}

function renderReceived(list) {
  const el = document.getElementById('receivedList');
  if (!list.length) {
    el.innerHTML = '';
    return;
  }
  el.innerHTML = '<div style="font-size:11px;color:var(--muted);margin-top:4px;">Sent to phone (' + list.length + ')</div>' +
    list.map(f =>
      '<div class="item"><div class="item-main">' +
        '<div class="item-title">✓ ' + esc(f.name) + '</div>' +
        '<div class="item-sub">' + fmtBytes(f.sizeBytes) + ' • ' + esc(f.displayPath) + '</div>' +
      '</div></div>'
    ).join('');
}

async function copyTxt(txt) {
  try {
    await navigator.clipboard.writeText(txt);
  } catch (e) {
    const ta = document.createElement('textarea');
    ta.value = txt; document.body.appendChild(ta); ta.select();
    document.execCommand('copy'); document.body.removeChild(ta);
  }
}

async function sendText() {
  const box = document.getElementById('textBox');
  const val = box.value;
  if (!val.trim()) return;
  const res = await fetch('/api/text', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ text: val })
  });
  if (res.ok) {
    box.value = '';
    const t = document.getElementById('textToast');
    t.textContent = 'Sent!';
    setTimeout(() => { t.textContent = ''; }, 1800);
    refreshState();
  }
}

async function delText(id) {
  await fetch('/api/text?id=' + encodeURIComponent(id), { method: 'DELETE' });
  refreshState();
}

document.getElementById('loginForm').addEventListener('submit', async (e) => {
  e.preventDefault();
  const pw = document.getElementById('pwInput').value;
  const errEl = document.getElementById('loginErr');
  errEl.textContent = '';
  const res = await fetch('/api/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ password: pw })
  });
  if (res.ok) {
    document.getElementById('pwInput').value = '';
    refreshState();
  } else {
    const j = await res.json().catch(() => ({}));
    errEl.textContent = j.error || 'Incorrect password';
  }
});

async function logout() {
  await fetch('/api/logout', { method: 'POST' });
  refreshState();
}

const dz = document.getElementById('dropzone');
const fi = document.getElementById('fileInput');
dz.addEventListener('dragover', (e) => { e.preventDefault(); dz.classList.add('drag'); });
dz.addEventListener('dragleave', () => dz.classList.remove('drag'));
dz.addEventListener('drop', (e) => {
  e.preventDefault(); dz.classList.remove('drag');
  if (e.dataTransfer.files && e.dataTransfer.files.length) uploadQueue(Array.from(e.dataTransfer.files));
});
fi.addEventListener('change', () => {
  if (fi.files && fi.files.length) uploadQueue(Array.from(fi.files));
  fi.value = '';
});

async function uploadQueue(files) {
  if (isUploading) return;
  isUploading = true;
  const wrap = document.getElementById('uploadProg');
  const pName = document.getElementById('progName');
  const pStat = document.getElementById('progStat');
  const pBar = document.getElementById('progBar');
  wrap.style.display = 'block';

  for (let i = 0; i < files.length; i++) {
    const file = files[i];
    pName.textContent = '(' + (i + 1) + '/' + files.length + ') ' + file.name;
    pBar.style.width = '0%';
    pStat.textContent = '0%';
    try {
      await uploadSingle(file, (loaded, total, bps) => {
        const pct = total > 0 ? Math.min(100, Math.round((loaded * 100) / total)) : 0;
        pBar.style.width = pct + '%';
        pStat.textContent = pct + '% • ' + fmtBytes(bps) + '/s';
      });
    } catch (err) {
      alert('Failed uploading ' + file.name + ': ' + err);
    }
  }
  wrap.style.display = 'none';
  isUploading = false;
  refreshState();
}

function uploadSingle(file, onProgress) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    const t0 = Date.now();
    xhr.open('POST', '/api/upload?name=' + encodeURIComponent(file.name) + '&size=' + file.size, true);
    xhr.setRequestHeader('Content-Type', 'application/octet-stream');
    xhr.upload.onprogress = (e) => {
      if (e.lengthComputable) {
        const elapsed = Math.max(0.1, (Date.now() - t0) / 1000);
        onProgress(e.loaded, e.total, e.loaded / elapsed);
      }
    };
    xhr.onload = () => {
      if (xhr.status >= 200 && xhr.status < 300) resolve();
      else reject('HTTP ' + xhr.status);
    };
    xhr.onerror = () => reject('Network error');
    xhr.send(file);
  });
}

refreshState();
setInterval(() => { if (!isUploading) refreshState(); }, 2500);
</script>
</body>
</html>
""".trimIndent()
}