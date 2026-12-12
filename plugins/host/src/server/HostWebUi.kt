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
  .dot.offline { background: var(--red); box-shadow: 0 0 10px var(--red); }
  h1 { margin: 0; font-size: 24px; letter-spacing: -0.4px; }
  .pill {
    font-size: 12px; color: var(--muted); background: var(--card);
    border: 1px solid var(--border); padding: 6px 12px; border-radius: 999px;
  }
  .pill.offline { color: var(--red); border-color: rgba(239,68,68,.45); background: rgba(239,68,68,.12); }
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
    padding: 11px 12px; font-size: 14px; outline: none; font-family: inherit;
  }
  textarea:focus, input:focus { border-color: var(--blue); }
  textarea { min-height: 100px; max-height: 240px; resize: vertical; margin-top: 8px; }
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
    padding: 26px 16px; text-align: center; cursor: pointer;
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
  .q-item {
    background: var(--card2); border: 1px solid var(--border);
    border-radius: 12px; padding: 10px 12px; min-width: 0;
  }
  .q-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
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
  .text-title {
    font-size: 14px; font-weight: 700; color: #fff; margin-bottom: 4px;
    overflow-wrap: anywhere;
  }
  .text-body {
    font-size: 13px; white-space: pre-wrap; overflow-wrap: anywhere; word-break: normal;
    line-height: 1.45; max-height: 160px; overflow-y: auto; color: #e2e8f0;
  }
  .text-body.expanded { max-height: 460px; }
  .expand-link {
    display: inline-block; margin-top: 6px; font-size: 11px; font-weight: 600;
    color: var(--blue); cursor: pointer; background: none; border: 0; padding: 0;
  }
  .bar-bg { height: 6px; border-radius: 99px; background: #0b0e14; overflow: hidden; margin-top: 8px; }
  .bar-fill { height: 100%; width: 0%; background: var(--green); transition: width .12s; }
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
    <p>Enter the password shown on your phone to access files &amp; text.</p>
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
        <div id="connDot" class="dot"></div>
        <h1>Host</h1>
        <span class="pill" id="connStatus">Connected directly to phone</span>
      </div>
      <button id="logoutBtn" class="btn btn-ghost hidden" onclick="logout()">Lock Session</button>
    </div>
    <div style="display:flex;gap:8px;margin-bottom:16px;flex-wrap:wrap;align-items:center;">
      <button id="tabFilesBtn" class="btn" onclick="switchTab('files')">Files &amp; Text</button>
      <button id="tabScreenBtn" class="btn btn-ghost" onclick="switchTab('screen')">
        <span id="screenTabDot" style="display:inline-block;width:8px;height:8px;border-radius:50%;background:#64748b;margin-right:6px;"></span>Phone Screen
      </button>
    </div>

    <div id="filesSection">
    <div class="grid">
      <!-- Send Files (PC -> Phone) -->
    <div class="grid">
      <!-- Send Files (PC -> Phone) -->
      <div class="card">
        <h2>
          <span>Send Files to Phone</span>
          <span style="font-size:11px;font-weight:400;">Saved to Downloads/Host</span>
        </h2>
        <div id="dropzone" class="dropzone" onclick="document.getElementById('fileInput').click()">
          <p>Drop files here or click to browse</p>
          <span>Drop multiple files anytime — they queue &amp; stream in order</span>
          <input id="fileInput" type="file" multiple class="hidden">
        </div>
        <div class="list" id="uploadQueueList"></div>
        <div class="list" id="receivedList"></div>
      </div>

      <!-- Instant Text Share -->
      <div class="card">
        <h2><span>Instant Text &amp; Links</span></h2>
        <input id="textTitle" type="text" placeholder="Title (optional)">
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
    </div><!-- /filesSection -->

    <!-- Phone Screen Remote Mirror & Control Section -->
    <div id="screenSection" class="hidden">
      <div id="screenLoginCard" class="login-box hidden" style="margin:24px auto;">
        <h2>📱 Screen Lock</h2>
        <p>Enter your unique <b>Screen Password</b> from the Host app to view &amp; control your phone.</p>
        <form id="screenLoginForm">
          <input id="screenPwInput" type="password" placeholder="Enter screen password" required>
          <div class="row" style="justify-content:center;margin-top:14px;">
            <button class="btn" type="submit" style="width:100%;">Unlock Phone Screen</button>
          </div>
          <div id="screenLoginErr" class="err"></div>
        </form>
      </div>

      <div id="screenOfflineCard" class="card hidden" style="text-align:center;padding:36px 20px;">
        <h2 style="justify-content:center;color:var(--text);font-size:17px;">Screen Mirroring Is Off</h2>
        <p style="color:var(--muted);font-size:13px;margin:8px 0 0;">
          Tap <b>Start Mirror</b> in the <b>Host</b> app on your phone and pick <b>Entire screen</b> to stream it right here.
        </p>
      </div>

      <div id="screenStageCard" class="card hidden">
        <div style="display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap;margin-bottom:14px;">
          <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap;">
            <span style="font-size:14px;font-weight:700;color:#fff;">Live Phone</span>
            <span id="screenA11yBadge" class="pill" style="font-size:11px;padding:4px 10px;">Touch Ready</span>
          </div>
          <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap;">
            <label style="font-size:11px;color:var(--muted);">FPS
              <select id="fpsSelect" onchange="applyScreenConfig()" style="background:var(--card2);color:var(--text);border:1px solid var(--border);border-radius:8px;padding:4px 6px;font-size:12px;">
                <option value="5">5</option>
                <option value="10">10</option>
                <option value="15">15</option>
                <option value="20">20</option>
                <option value="25">25</option>
                <option value="30">30</option>
              </select>
            </label>
            <label style="font-size:11px;color:var(--muted);">Quality
              <select id="qualSelect" onchange="applyScreenConfig()" style="background:var(--card2);color:var(--text);border:1px solid var(--border);border-radius:8px;padding:4px 6px;font-size:12px;">
                <option value="40">Fast</option>
                <option value="65">Balanced</option>
                <option value="85">Crisp</option>
              </select>
            </label>
            <label style="font-size:11px;color:var(--muted);">Size
              <select id="resSelect" onchange="applyScreenConfig()" style="background:var(--card2);color:var(--text);border:1px solid var(--border);border-radius:8px;padding:4px 6px;font-size:12px;">
                <option value="480">480p</option>
                <option value="720">720p</option>
                <option value="960">960p</option>
              </select>
            </label>
            <button id="screenLockBtn" class="btn btn-red hidden" onclick="lockScreen()">Lock Screen</button>
          </div>
        </div>

        <div style="display:flex;flex-direction:column;align-items:center;gap:12px;">
          <div id="phoneFrame" style="position:relative;display:inline-block;background:#000;border:2px solid #2d3748;border-radius:24px;overflow:hidden;box-shadow:0 20px 50px rgba(0,0,0,.6);max-width:100%;">
            <img id="screenImg" alt="Live Phone Screen" draggable="false" style="display:block;max-height:72vh;max-width:100%;width:auto;height:auto;cursor:pointer;user-select:none;-webkit-user-drag:none;touch-action:none;">
            <div id="touchRipple" style="position:absolute;width:22px;height:22px;border-radius:50%;border:2px solid #3b82f6;background:rgba(59,130,246,.35);pointer-events:none;transform:translate(-50%,-50%);display:none;"></div>
          </div>

          <div style="display:flex;gap:8px;flex-wrap:wrap;justify-content:center;">
            <button class="btn btn-ghost" onclick="sendNav('back')">◀ Back</button>
            <button class="btn btn-ghost" onclick="sendNav('home')">● Home</button>
            <button class="btn btn-ghost" onclick="sendNav('recents')">▢ Recents</button>
            <button class="btn btn-ghost" onclick="sendNav('notifications')">▾ Shade</button>
          </div>

          <div style="display:flex;gap:8px;width:100%;max-width:460px;">
            <input id="remoteTypeInput" type="text" placeholder="Type text into focused phone box (Enter sends)...">
            <button class="btn" style="flex-shrink:0;" onclick="sendRemoteType(false)">Type</button>
            <button class="btn btn-green" style="flex-shrink:0;" onclick="sendRemoteType(true)">Send</button>
          </div>
          <div id="screenActionToast" style="font-size:12px;color:var(--amber);min-height:16px;"></div>
        </div>
      </div>
    </div>
  </div>
</div>

<script>
let currentTexts = [];
let expandedTextIds = new Set();
let lastTextsSignature = '';
let uploadQueueItems = [];
let uploadWorkerActive = false;
let queueSeq = 1;

function fmtBytes(b) {
  if (!b || b < 0) b = 0;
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

function setConnectedState(online, msg) {
  const dot = document.getElementById('connDot');
  const pill = document.getElementById('connStatus');
  if (!dot || !pill) return;
  dot.classList.toggle('offline', !online);
  pill.classList.toggle('offline', !online);
  pill.textContent = msg || (online ? 'Connected directly to phone' : 'Disconnected from phone — retrying...');
}

async function refreshState() {
  try {
    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), 4000);
    const res = await fetch('/api/state', { cache: 'no-store', signal: ctrl.signal });
    clearTimeout(timer);
    if (!res.ok) {
      setConnectedState(false, 'Phone returned HTTP ' + res.status);
      return;
    }
    const data = await res.json();
    setConnectedState(true, 'Connected directly to phone');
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
    renderScreenState(data.screen || null);
  } catch (e) {
    setConnectedState(false, 'Disconnected — check phone Hotspot & Host app');
  }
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
    const bodyText = t.text || '';
    const isLong = bodyText.length > 260 || bodyText.split('\n').length > 6;
    const titleHtml = (t.title && t.title.trim())
      ? '<div class="text-title">' + esc(t.title) + '</div>'
      : '';
    const expandBtn = isLong
      ? '<button type="button" class="expand-link" data-action="expand" data-id="' + safeId + '">' +
          (isExp ? 'Show less' : 'Show more (' + bodyText.length + ' chars)') +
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
      titleHtml +
      (bodyText ? '<div class="text-body' + (isExp ? ' expanded' : '') + '">' + esc(bodyText) + '</div>' : '') +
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
      await copyTxt(found.text || found.title || '');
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

function renderUploadQueue() {
  const el = document.getElementById('uploadQueueList');
  if (!uploadQueueItems.length) {
    el.innerHTML = '';
    return;
  }
  el.innerHTML = '<div style="font-size:11px;color:var(--muted);margin-top:4px;">Upload Queue (' + uploadQueueItems.length + ')</div>' +
    uploadQueueItems.map(item => {
      const safeId = escAttr(item.id);
      let badge = '';
      let actions = '';
      if (item.status === 'queued') {
        badge = '<span style="color:var(--amber);font-size:11px;font-weight:600;">Queued</span>';
        actions = '<button type="button" class="btn btn-red" data-qaction="remove" data-qid="' + safeId + '">Remove</button>';
      } else if (item.status === 'uploading') {
        badge = '<span style="color:var(--green);font-size:11px;font-family:monospace;font-weight:600;">' + item.pct + '% • ' + fmtBytes(item.speedBps) + '/s</span>';
        actions = '<button type="button" class="btn btn-red" data-qaction="cancel" data-qid="' + safeId + '">Cancel</button>';
      } else if (item.status === 'error') {
        badge = '<span style="color:var(--red);font-size:11px;font-weight:600;">Failed: ' + esc(item.error) + '</span>';
        actions = '<button type="button" class="btn btn-ghost" style="padding:5px 9px;font-size:11px;" data-qaction="retry" data-qid="' + safeId + '">Retry</button>' +
                  '<button type="button" class="btn btn-red" data-qaction="remove" data-qid="' + safeId + '">Remove</button>';
      } else {
        badge = '<span style="color:var(--green);font-size:11px;font-weight:600;">Sent ✓</span>';
      }
      const barHtml = item.status === 'uploading'
        ? '<div class="bar-bg"><div class="bar-fill" style="width:' + item.pct + '%;"></div></div>'
        : '';
      return '<div class="q-item">' +
        '<div class="q-top">' +
          '<div class="item-main">' +
            '<div class="item-title">' + esc(item.name) + '</div>' +
            '<div class="item-sub">' + fmtBytes(item.size) + ' • ' + badge + '</div>' +
          '</div>' +
          '<div class="text-actions">' + actions + '</div>' +
        '</div>' +
        barHtml +
      '</div>';
    }).join('');
}

document.getElementById('uploadQueueList').addEventListener('click', (e) => {
  const btn = e.target.closest('button[data-qaction]');
  if (!btn) return;
  const act = btn.getAttribute('data-qaction');
  const qid = btn.getAttribute('data-qid');
  const idx = uploadQueueItems.findIndex(x => x.id === qid);
  if (idx < 0) return;
  const item = uploadQueueItems[idx];

  if (act === 'remove') {
    uploadQueueItems.splice(idx, 1);
    renderUploadQueue();
  } else if (act === 'cancel') {
    if (item.xhr) {
      item.cancelled = true;
      item.xhr.abort();
    }
  } else if (act === 'retry') {
    item.status = 'queued';
    item.pct = 0;
    item.speedBps = 0;
    item.error = '';
    item.cancelled = false;
    renderUploadQueue();
    processUploadQueue();
  }
});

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
  const titleBox = document.getElementById('textTitle');
  const box = document.getElementById('textBox');
  const titleVal = titleBox.value.trim();
  const val = box.value;
  if (!val.trim() && !titleVal) return;
  try {
    const res = await fetch('/api/text', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ title: titleVal, text: val })
    });
    if (res.ok) {
      titleBox.value = '';
      box.value = '';
      const t = document.getElementById('textToast');
      t.textContent = 'Sent!';
      setTimeout(() => { t.textContent = ''; }, 1800);
      refreshState();
    }
  } catch (e) {
    setConnectedState(false, 'Disconnected — could not send text');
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
  if (e.dataTransfer.files && e.dataTransfer.files.length) enqueueFiles(Array.from(e.dataTransfer.files));
});
fi.addEventListener('change', () => {
  if (fi.files && fi.files.length) enqueueFiles(Array.from(fi.files));
  fi.value = '';
});

function enqueueFiles(files) {
  for (const f of files) {
    uploadQueueItems.push({
      id: 'q_' + (queueSeq++),
      file: f,
      name: f.name,
      size: f.size,
      status: 'queued',
      pct: 0,
      speedBps: 0,
      error: '',
      xhr: null,
      cancelled: false
    });
  }
  renderUploadQueue();
  processUploadQueue();
}

async function processUploadQueue() {
  if (uploadWorkerActive) return;
  uploadWorkerActive = true;
  try {
    while (true) {
      const next = uploadQueueItems.find(x => x.status === 'queued');
      if (!next) break;
      next.status = 'uploading';
      next.pct = 0;
      next.speedBps = 0;
      next.error = '';
      renderUploadQueue();

      try {
        await uploadSingle(next);
        uploadQueueItems = uploadQueueItems.filter(x => x.id !== next.id);
        renderUploadQueue();
        await refreshState();
      } catch (err) {
        if (next.cancelled) {
          uploadQueueItems = uploadQueueItems.filter(x => x.id !== next.id);
        } else {
          next.status = 'error';
          next.error = String(err || 'Upload failed');
        }
        renderUploadQueue();
      }
    }
  } finally {
    uploadWorkerActive = false;
  }
}

function uploadSingle(item) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    item.xhr = xhr;
    const t0 = Date.now();
    let lastUi = 0;

    xhr.open('POST', '/api/upload?name=' + encodeURIComponent(item.name) + '&size=' + item.size, true);
    xhr.setRequestHeader('Content-Type', 'application/octet-stream');
    xhr.upload.onprogress = (e) => {
      if (e.lengthComputable) {
        const now = Date.now();
        if (now - lastUi >= 120 || e.loaded === e.total) {
          lastUi = now;
          const elapsed = Math.max(0.1, (now - t0) / 1000);
          item.pct = e.total > 0 ? Math.min(100, Math.round((e.loaded * 100) / e.total)) : 0;
          item.speedBps = Math.round(e.loaded / elapsed);
          renderUploadQueue();
        }
      }
    };
    xhr.onload = () => {
      item.xhr = null;
      if (xhr.status >= 200 && xhr.status < 300) {
        resolve();
      } else {
        let msg = 'HTTP ' + xhr.status;
        try {
          const j = JSON.parse(xhr.responseText);
          if (j && j.error) msg = j.error;
        } catch (e) {}
        reject(msg);
      }
    };
    xhr.onerror = () => {
      item.xhr = null;
      reject('Connection lost or phone closed');
    };
    xhr.onabort = () => {
      item.xhr = null;
      reject('Cancelled');
    };
    xhr.send(item.file);
  });
}

let activeTab = 'files';
let streamConnected = false;
let lastScreenCfgSig = '';

function switchTab(tab) {
  activeTab = tab;
  const isScreen = (tab === 'screen');
  document.getElementById('filesSection').classList.toggle('hidden', isScreen);
  document.getElementById('screenSection').classList.toggle('hidden', !isScreen);
  document.getElementById('tabFilesBtn').className = isScreen ? 'btn btn-ghost' : 'btn';
  document.getElementById('tabScreenBtn').className = isScreen ? 'btn' : 'btn btn-ghost';

  if (!isScreen) {
    stopScreenImg();
  } else {
    refreshState();
  }
}

function stopScreenImg() {
  const img = document.getElementById('screenImg');
  if (img && img.getAttribute('src')) {
    img.removeAttribute('src');
  }
  streamConnected = false;
}

function renderScreenState(scr) {
  if (!scr) return;
  const tabDot = document.getElementById('screenTabDot');
  if (tabDot) {
    tabDot.style.background = scr.active ? '#22c55e' : '#64748b';
  }
  if (activeTab !== 'screen') return;

  const loginCard = document.getElementById('screenLoginCard');
  const offCard = document.getElementById('screenOfflineCard');
  const stageCard = document.getElementById('screenStageCard');
  const lockBtn = document.getElementById('screenLockBtn');

  if (!scr.authenticated) {
    stopScreenImg();
    loginCard.classList.remove('hidden');
    offCard.classList.add('hidden');
    stageCard.classList.add('hidden');
    return;
  }

  loginCard.classList.add('hidden');
  if (!scr.active) {
    stopScreenImg();
    offCard.classList.remove('hidden');
    stageCard.classList.add('hidden');
    return;
  }

  offCard.classList.add('hidden');
  stageCard.classList.remove('hidden');
  lockBtn.classList.toggle('hidden', !scr.passwordRequired);

  const badge = document.getElementById('screenA11yBadge');
  if (!scr.controlEnabled) {
    badge.textContent = 'View Only (Control Off)';
    badge.style.color = '#f59e0b';
  } else if (!scr.accessibilityActive) {
    badge.textContent = 'View Only — Enable Accessibility on Phone';
    badge.style.color = '#ef4444';
  } else {
    badge.textContent = 'Touch Control Active';
    badge.style.color = '#22c55e';
  }

  const cfgSig = scr.fps + '|' + scr.quality + '|' + scr.maxWidth;
  if (cfgSig !== lastScreenCfgSig) {
    lastScreenCfgSig = cfgSig;
    document.getElementById('fpsSelect').value = String(scr.fps);
    document.getElementById('qualSelect').value = String(closestOption([40, 65, 85], scr.quality));
    document.getElementById('resSelect').value = String(closestOption([480, 720, 960], scr.maxWidth));
  }

  const img = document.getElementById('screenImg');
  if (!streamConnected && !img.getAttribute('src')) {
    streamConnected = true;
    img.src = '/api/screen/stream?t=' + Date.now();
  }
}

function closestOption(opts, val) {
  return opts.reduce((a, b) => Math.abs(b - val) < Math.abs(a - val) ? b : a);
}

document.getElementById('screenImg').addEventListener('error', () => {
  streamConnected = false;
  if (activeTab === 'screen') {
    setTimeout(() => refreshState(), 900);
  }
});

document.getElementById('screenLoginForm').addEventListener('submit', async (e) => {
  e.preventDefault();
  const pw = document.getElementById('screenPwInput').value;
  const err = document.getElementById('screenLoginErr');
  err.textContent = '';
  const res = await fetch('/api/screen/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ password: pw })
  });
  if (res.ok) {
    document.getElementById('screenPwInput').value = '';
    refreshState();
  } else {
    const j = await res.json().catch(() => ({}));
    err.textContent = j.error || 'Incorrect screen password';
  }
});

async function lockScreen() {
  stopScreenImg();
  await fetch('/api/screen/logout', { method: 'POST' });
  refreshState();
}

async function applyScreenConfig() {
  const fps = parseInt(document.getElementById('fpsSelect').value, 10) || 15;
  const quality = parseInt(document.getElementById('qualSelect').value, 10) || 65;
  const maxWidth = parseInt(document.getElementById('resSelect').value, 10) || 720;
  await fetch('/api/screen/config', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ fps, quality, maxWidth })
  });
}

function showScreenToast(msg) {
  const el = document.getElementById('screenActionToast');
  el.textContent = msg || '';
  if (msg) setTimeout(() => { if (el.textContent === msg) el.textContent = ''; }, 2400);
}

async function sendNav(action) {
  const res = await fetch('/api/screen/nav', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ action })
  });
  if (!res.ok) {
    const j = await res.json().catch(() => ({}));
    showScreenToast(j.error || 'Control failed');
  }
}

async function sendRemoteType(submit) {
  const inp = document.getElementById('remoteTypeInput');
  const text = inp.value;
  if (!text) return;
  const res = await fetch('/api/screen/type', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ text, submit })
  });
  if (res.ok) {
    inp.value = '';
  } else {
    const j = await res.json().catch(() => ({}));
    showScreenToast(j.error || 'Type failed (tap a text box first)');
  }
}

document.getElementById('remoteTypeInput').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') {
    e.preventDefault();
    sendRemoteType(true);
  }
});

(function setupPointerTouch() {
  const img = document.getElementById('screenImg');
  const ripple = document.getElementById('touchRipple');
  let downPos = null;
  let downTime = 0;

  function normCoords(ev) {
    const rect = img.getBoundingClientRect();
    const nx = Math.max(0, Math.min(1, (ev.clientX - rect.left) / Math.max(1, rect.width)));
    const ny = Math.max(0, Math.min(1, (ev.clientY - rect.top) / Math.max(1, rect.height)));
    return { nx, ny, px: ev.clientX - rect.left, py: ev.clientY - rect.top };
  }

  function flashRipple(px, py) {
    ripple.style.left = px + 'px';
    ripple.style.top = py + 'px';
    ripple.style.display = 'block';
    setTimeout(() => { ripple.style.display = 'none'; }, 240);
  }

  img.addEventListener('pointerdown', (ev) => {
    if (ev.button !== 0) return;
    ev.preventDefault();
    img.setPointerCapture(ev.pointerId);
    downPos = normCoords(ev);
    downTime = Date.now();
  });

  img.addEventListener('pointerup', async (ev) => {
    if (!downPos) return;
    const upPos = normCoords(ev);
    const dt = Date.now() - downTime;
    const dxPx = upPos.px - downPos.px;
    const dyPx = upPos.py - downPos.py;
    const dist = Math.hypot(dxPx, dyPx);

    let payload;
    if (dist >= 12) {
      payload = {
        type: 'swipe',
        x1: downPos.nx, y1: downPos.ny,
        x2: upPos.nx, y2: upPos.ny,
        durationMs: Math.min(900, Math.max(140, dt))
      };
    } else if (dt >= 450) {
      payload = { type: 'long_press', x1: upPos.nx, y1: upPos.ny };
    } else {
      payload = { type: 'tap', x1: upPos.nx, y1: upPos.ny };
    }
    downPos = null;
    flashRipple(upPos.px, upPos.py);

    const res = await fetch('/api/screen/touch', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    });
    if (!res.ok) {
      const j = await res.json().catch(() => ({}));
      showScreenToast(j.error || 'Touch failed');
    }
  });

  img.addEventListener('pointercancel', () => { downPos = null; });

  let wheelTimer = null;
  let wheelAcc = 0;
  let wheelAnchor = { nx: 0.5, ny: 0.5 };
  img.addEventListener('wheel', (ev) => {
    ev.preventDefault();
    wheelAnchor = normCoords(ev);
    wheelAcc += ev.deltaY;
    if (wheelTimer) return;
    wheelTimer = setTimeout(async () => {
      const dy = wheelAcc;
      wheelAcc = 0;
      wheelTimer = null;
      const shift = dy > 0 ? -0.22 : 0.22;
      const y2 = Math.max(0.05, Math.min(0.95, wheelAnchor.ny + shift));
      await fetch('/api/screen/touch', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          type: 'swipe',
          x1: wheelAnchor.nx, y1: wheelAnchor.ny,
          x2: wheelAnchor.nx, y2,
          durationMs: 220
        })
      });
    }, 90);
  }, { passive: false });
})();

refreshState();
setInterval(() => { refreshState(); }, 2500);
</script>
</body>
</html>
""".trimIndent()
}