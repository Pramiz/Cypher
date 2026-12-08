import { animate as motion, stagger, scroll } from 'motion';
import { animate } from 'animejs';

const $ = (id) => document.getElementById(id);
const MAX_FILE_SIZE = 10 * 1024 * 1024;
const CHUNK_SIZE = 32 * 1024;
let register = false, currentUser = '', lastClients = '', polling = false, timer, noticeTimer, packetAnimation;
let activeUpload = null;
let initialCheckDone = false;
const transfers = new Map();
const reduced = matchMedia('(prefers-reduced-motion: reduce)').matches;
const finePointer = matchMedia('(hover: hover) and (pointer: fine)').matches;

const views = {
  overview: ['Network overview', 'Every connection, accounted for. Every message and file, protected.'],
  messages: ['Secure messaging', 'Protected text messaging and encrypted file transfer between Java TCP clients.'],
  lab: ['Encryption laboratory', 'Explore authenticated encryption with real Java cryptographic operations.'],
  events: ['Connection logs', 'Inspect connection history, transmission metadata and security events.'],
};

function safeMotion(target, keyframes, options) {
  if (reduced || !target) return null;
  try { return motion(target, keyframes, options); } catch { return null; }
}

function notice(message, error = false) {
  const el = $('notice');
  clearTimeout(noticeTimer);
  el.textContent = message;
  el.className = error ? 'error' : '';
  el.hidden = false;
  safeMotion(el, { opacity: [0, 1], y: [-14, 0], scale: [0.96, 1] }, { duration: 0.22 });
  noticeTimer = setTimeout(async () => {
    const out = safeMotion(el, { opacity: [1, 0], y: [0, -10], scale: [1, 0.97] }, { duration: 0.2 });
    if (out?.finished) { try { await out.finished; } catch {} }
    el.hidden = true;
  }, 2000);
}

async function api(path, data = {}) {
  const response = await fetch(`/api/${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(data),
  });
  const result = await response.json();
  if (!response.ok || !result.ok) {
    const err = new Error(result.message || 'Request failed');
    err.status = response.status;
    throw err;
  }
  return result;
}

function setProtectedNav(enabled) {
  document.querySelectorAll('.protected-nav').forEach(btn => {
    btn.disabled = !enabled;
    if (enabled) btn.removeAttribute('aria-disabled');
    else btn.setAttribute('aria-disabled', 'true');
  });
}

function selectView(view) {
  if (!views[view]) return;
  if (view !== 'overview' && !currentUser) return;
  for (const [key] of Object.entries(views)) $(`view-${key}`).hidden = key !== view;
  document.querySelectorAll('.nav').forEach(el => {
    const active = el.dataset.view === view;
    el.classList.toggle('active', active);
    if (active) {
      el.setAttribute('aria-current', 'page');
      el.setAttribute('data-selected', '');
    } else {
      el.removeAttribute('aria-current');
      el.removeAttribute('data-selected');
    }
  });
  if (typeof syncNavIndicator === 'function') syncNavIndicator();
  $('page-title').textContent = views[view][0];
  $('page-description').textContent = views[view][1];
  $('crumb').textContent = view === 'overview' ? 'Overview' : views[view][0];
  safeMotion($(`view-${view}`), { opacity: [0, 1], y: [6, 0] }, { duration: 0.22 });
}

document.querySelectorAll('[data-view]').forEach(button => {
  button.addEventListener('click', () => selectView(button.dataset.view));
});

$('auth-toggle').addEventListener('click', () => {
  register = !register;
  $('auth-title').textContent = register ? 'Create your account' : 'Sign in to CYPHER';
  $('auth-submit').textContent = register ? 'Create secure account' : 'Establish connection';
  $('auth-toggle').textContent = register ? 'Already registered? Sign in' : 'New here? Create an account';
  $('auth-form').elements.password.autocomplete = register ? 'new-password' : 'current-password';
  safeMotion($('auth-form'), { opacity: [0.85, 1] }, { duration: 0.16 });
});

function signedOut(resetOverview = true) {
  clearTimeout(timer);
  currentUser = '';
  lastClients = '';
  activeUpload = null;
  transfers.clear();
  setProtectedNav(false);
  if (resetOverview) selectView('overview');
  $('auth').hidden = false;
  $('workspace').hidden = true;
  $('logout').hidden = true;
  $('connection').className = 'badge';
  $('connection').textContent = 'Signed out';
  $('conversation').replaceChildren(element('p', 'No messages in this browser session.', 'empty'));
  $('file-meta').hidden = true;
  $('file-progress-wrap').hidden = true;
  $('file-cancel').hidden = true;
  renderTransfers();
  packetAnimation?.pause();
  safeMotion($('auth'), { opacity: [0, 1], y: [6, 0] }, { duration: 0.22 });
}

function revealOverviewStagger() {
  if (reduced) return;
  safeMotion($('app-header'), { opacity: [0.5, 1] }, { duration: 0.2 });
  safeMotion('#overview-metrics .card', { opacity: [0, 1], y: [8, 0] }, { duration: 0.24, delay: stagger(0.05) });
  safeMotion($('overview-fabric'), { opacity: [0, 1], y: [10, 0] }, { duration: 0.26, delay: 0.14 });
  safeMotion($('overview-activity'), { opacity: [0, 1], y: [10, 0] }, { duration: 0.26, delay: 0.21 });
}

$('auth-form').addEventListener('submit', async event => {
  event.preventDefault();
  const button = $('auth-submit');
  const form = event.target;
  const originalLabel = register ? 'Create secure account' : 'Establish connection';
  button.disabled = true;
  button.textContent = register ? 'Creating account…' : 'Establishing connection…';
  try {
    const data = Object.fromEntries(new FormData(form));
    await api(register ? 'register' : 'login', data);
    form.elements.password.value = '';
    if (register) {
      $('auth-toggle').click();
      notice('Account created. Sign in to establish your TCP session.');
      button.disabled = false;
    } else {
      button.textContent = 'Connection established';
      $('notice').hidden = true;
      const outAnim = safeMotion($('auth'), { opacity: [1, 0], y: [0, -8] }, { duration: 0.18 });
      if (outAnim?.finished) { try { await outAnim.finished; } catch {} }
      await poll(true);
      $('page-title').focus({ preventScroll: true });
      button.textContent = originalLabel;
      button.disabled = false;
    }
  } catch (error) {
    form.elements.password.value = '';
    notice(error.message, true);
    safeMotion($('auth-form'), { x: [0, -3, 3, -2, 0] }, { duration: 0.24 });
    button.textContent = originalLabel;
    button.disabled = false;
  }
});

$('logout').addEventListener('click', async () => {
  const btn = $('logout');
  btn.disabled = true;
  try {
    await api('logout');
    signedOut();
    notice('Your TCP session has been closed.');
  } catch (error) {
    notice(error.message, true);
  } finally {
    btn.disabled = false;
  }
});

function element(tag, text, cls) {
  const node = document.createElement(tag);
  if (text !== undefined) node.textContent = text;
  if (cls) node.className = cls;
  return node;
}

function eventsInto(id, events) {
  const target = $(id);
  target.replaceChildren();
  if (!events.length) { target.append(element('p', 'No network activity recorded yet.', 'empty')); return; }
  for (const event of events) {
    const row = element('div', undefined, 'event-row');
    const time = element('time', new Date(event.at).toLocaleTimeString());
    time.title = event.at;
    row.append(time, element('span', event.kind, 'event-kind'), element('span', event.actor), element('span', event.detail, 'event-detail'));
    target.append(row);
  }
}

function svgNode(tag, attrs, text) {
  const node = document.createElementNS('http://www.w3.org/2000/svg', tag);
  for (const [key, value] of Object.entries(attrs)) node.setAttribute(key, value);
  if (text) node.textContent = text;
  return node;
}

function topology(clients) {
  const signature = JSON.stringify(clients);
  if (signature === lastClients) return;
  lastClients = signature;
  const svg = $('topology');
  packetAnimation?.pause();
  svg.replaceChildren();
  const shown = clients.slice(0, 8);
  shown.forEach((name, index) => {
    const angle = -Math.PI / 2 + index * 2 * Math.PI / Math.max(shown.length, 3);
    const x = 330 + Math.cos(angle) * 220, y = 150 + Math.sin(angle) * 106;
    svg.append(svgNode('line', { x1: 330, y1: 150, x2: x, y2: y, stroke: '#4A2029', 'stroke-width': 1.4 }));
    svg.append(svgNode('line', { x1: 330, y1: 150, x2: x, y2: y, stroke: '#FF758F', 'stroke-width': 2, 'stroke-dasharray': '6 45', class: 'packet' }));
    svg.append(svgNode('rect', { x: x - 50, y: y - 19, width: 100, height: 38, rx: 5, fill: '#101116', stroke: '#D91E36' }));
    svg.append(svgNode('text', { x, y: y + 5, 'text-anchor': 'middle', fill: '#F8F9FA' }, name));
  });
  svg.append(svgNode('rect', { x: 270, y: 116, width: 120, height: 68, rx: 6, fill: '#171821', stroke: '#FF758F' }));
  svg.append(svgNode('text', { x: 330, y: 145, 'text-anchor': 'middle', fill: '#F8F9FA' }, 'CYPHER'));
  svg.append(svgNode('text', { x: 330, y: 167, 'text-anchor': 'middle', fill: '#FF758F', 'font-size': 10 }, 'JAVA TCP SERVER'));
  if (clients.length > 8) svg.append(svgNode('text', { x: 20, y: 287, fill: '#B0B7C3' }, `+ ${clients.length - 8} additional clients`));
  if (!reduced && shown.length) {
    packetAnimation = animate(svg.querySelectorAll('.packet'), { strokeDashoffset: [102, 0], duration: 3600, loop: true, ease: 'linear' });
  }
}

function addMessage(message, received) {
  const container = $('conversation');
  container.querySelector('.empty')?.remove();
  const box = element('article', undefined, `message${received ? ' received' : ''}`);
  box.append(
    element('div', `${message.from} → ${message.to} · ${new Date(message.at).toLocaleTimeString()}`, 'message-meta'),
    element('p', message.text),
    element('small', received ? 'Decrypted and authenticated · AES-256-GCM' : 'Server acknowledgment · accepted into recipient inbox')
  );
  container.append(box);
  while (container.children.length > 100) container.firstElementChild.remove();
  container.scrollTop = container.scrollHeight;
}

function formatBytes(bytes) {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KiB (${bytes.toLocaleString()} B)`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MiB (${bytes.toLocaleString()} B)`;
}

async function sha256Hex(file) {
  const digest = await crypto.subtle.digest('SHA-256', await file.arrayBuffer());
  return Array.from(new Uint8Array(digest), b => b.toString(16).padStart(2, '0')).join('');
}

function statusLabel(status) {
  switch (status) {
    case 'SERVER_ACCEPTED': return ['Server accepted', 'badge'];
    case 'RECIPIENT_RECEIVED': return ['Recipient received', 'badge connected'];
    case 'READY': return ['Ready to download', 'badge connected'];
    case 'DOWNLOADED': return ['Download completed', 'badge connected'];
    case 'CANCELLED': return ['Cancelled', 'badge warn'];
    case 'UPLOAD_TIMEOUT':
    case 'EXPIRED':
    case 'FAILED': return ['Expired / Failed', 'badge error'];
    default: return [status, 'badge'];
  }
}

function renderTransfers() {
  const target = $('file-transfers');
  target.replaceChildren();
  if (!transfers.size) { target.append(element('p', 'No file transfers in this browser session.', 'empty')); return; }
  const items = Array.from(transfers.values()).reverse();
  for (const item of items) {
    const card = element('article', undefined, `file-item${item.direction === 'received' ? ' received' : ''}`);
    const head = element('div', undefined, 'file-item-head');
    head.append(element('span', item.filename, 'file-item-name'));
    const [label, cls] = statusLabel(item.status);
    head.append(element('span', label, cls));
    const timeText = item.at ? new Date(item.at).toLocaleTimeString() : '—';
    const metaText = item.direction === 'received'
      ? `From ${item.from} · ${formatBytes(item.size)} · ${timeText}`
      : `To ${item.to} · ${formatBytes(item.size)} · ${timeText}`;
    const actions = element('div', undefined, 'file-item-actions');
    if (item.direction === 'received' && (item.status === 'READY' || item.status === 'RECIPIENT_RECEIVED')) {
      const dl = element('button', 'Download', 'primary small');
      dl.type = 'button';
      dl.addEventListener('click', () => downloadTransfer(item, dl));
      actions.append(dl);
    }
    if (item.status === 'SERVER_ACCEPTED' || item.status === 'RECIPIENT_RECEIVED' || item.status === 'READY') {
      const cancel = element('button', 'Cancel', 'quiet');
      cancel.type = 'button';
      cancel.addEventListener('click', async () => {
        cancel.disabled = true;
        try {
          await api('file/cancel', { id: item.id });
          item.status = 'CANCELLED';
          renderTransfers();
          notice('File transfer cancelled and temporary storage removed.');
        } catch (error) {
          notice(error.message, true);
          cancel.disabled = false;
        }
      });
      actions.append(cancel);
    }
    card.append(head, element('div', metaText, 'file-item-meta'));
    if (actions.childElementCount) card.append(actions);
    target.append(card);
  }
}

async function downloadTransfer(item, button) {
  button.disabled = true;
  button.textContent = 'Downloading…';
  try {
    const response = await fetch(`/api/file/download?id=${encodeURIComponent(item.id)}`);
    if (!response.ok) {
      let msg = 'Download failed';
      try { const err = await response.json(); msg = err.message || msg; } catch {}
      throw new Error(msg);
    }
    const blob = await response.blob();
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = item.filename || 'download.bin';
    document.body.append(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    item.status = 'DOWNLOADED';
    renderTransfers();
    notice(`Verified download handed to browser for ${item.filename}.`);
  } catch (error) {
    notice(error.message, true);
    button.textContent = 'Download';
    button.disabled = false;
  }
}

function syncRecipients(selectId, clients) {
  const select = $(selectId), previous = select.value;
  select.replaceChildren(new Option('Select a connected client', ''));
  for (const name of clients) select.add(new Option(name === currentUser ? `${name} (self test)` : name, name));
  if (clients.includes(previous)) select.value = previous;
}

async function poll(justLoggedIn = false) {
  if (polling) return;
  polling = true;
  clearTimeout(timer);
  try {
    const state = await api('state');
    const wasSignedOut = !currentUser;
    currentUser = state.name;
    setProtectedNav(true);
    $('auth').hidden = true;
    $('workspace').hidden = false;
    $('logout').hidden = false;
    $('connection').textContent = `${state.name} / connected`;
    $('connection').className = 'badge connected';
    $('server-status').textContent = state.stats.online ? 'Online' : 'Offline';
    $('client-count').textContent = state.stats.activeClients;
    $('message-count').textContent = state.stats.messages;
    $('error-count').textContent = state.stats.errors;
    $('tcp-port').textContent = `TCP / ${state.stats.tcpPort}`;
    syncRecipients('recipient', state.stats.clients);
    syncRecipients('file-recipient', state.stats.clients);
    topology(state.stats.clients);
    eventsInto('recent-events', state.events.slice(0, 5));
    eventsInto('all-events', state.events);
    for (const message of state.messages) addMessage(message, true);
    let transferChanged = false;
    for (const file of (state.files || [])) {
      transfers.set(file.id, {
        id: file.id, direction: 'received', from: file.from, to: file.to,
        filename: file.filename, size: file.size, at: file.at,
        status: file.status || 'READY', sha256: file.sha256,
      });
      transferChanged = true;
    }
    for (const upd of (state.fileUpdates || [])) {
      const existing = transfers.get(upd.id);
      if (existing) { existing.status = upd.status; transferChanged = true; }
    }
    if (transferChanged) renderTransfers();
    if (justLoggedIn || (wasSignedOut && !initialCheckDone)) revealOverviewStagger();
  } catch (error) {
    if (error.status === 401) {
      signedOut(initialCheckDone);
    } else if (currentUser) {
      notice(error.message, true);
    }
  } finally {
    initialCheckDone = true;
    polling = false;
    if (currentUser) timer = setTimeout(() => poll(false), 2000);
  }
}

$('send-form').addEventListener('submit', async event => {
  event.preventDefault();
  const button = event.target.querySelector('button');
  const label = button.textContent;
  button.disabled = true;
  button.textContent = 'Encrypting & sending…';
  try {
    const data = Object.fromEntries(new FormData(event.target));
    const result = await api('send', data);
    addMessage({ ...data, from: currentUser, at: result.at }, false);
    event.target.elements.text.value = '';
    notice('Message encrypted and accepted into the recipient inbox.');
    await poll();
  } catch (error) {
    notice(error.message, true);
  } finally {
    button.textContent = label;
    button.disabled = false;
  }
});

$('clear-messages').addEventListener('click', () => {
  $('conversation').replaceChildren(element('p', 'No messages in this browser session.', 'empty'));
});

$('file-input').addEventListener('change', () => {
  const file = $('file-input').files[0];
  const meta = $('file-meta');
  if (!file) { meta.hidden = true; return; }
  meta.hidden = false;
  if (file.size > MAX_FILE_SIZE) {
    meta.className = 'file-meta error';
    meta.textContent = `${file.name} — ${formatBytes(file.size)} exceeds the 10 MiB limit.`;
  } else {
    meta.className = 'file-meta';
    meta.textContent = `Selected: ${file.name} · ${formatBytes(file.size)}`;
  }
});

$('file-cancel').addEventListener('click', () => {
  if (activeUpload) { activeUpload.cancelled = true; $('file-cancel').disabled = true; }
});

$('file-form').addEventListener('submit', async event => {
  event.preventDefault();
  if (activeUpload) return;
  const to = $('file-recipient').value;
  const file = $('file-input').files[0];
  if (!to) { notice('Select a connected recipient.', true); return; }
  if (!file) { notice('Choose a file to send.', true); return; }
  if (file.size > MAX_FILE_SIZE) { notice('Selected file exceeds the 10 MiB limit.', true); return; }
  const sendBtn = $('file-send'), cancelBtn = $('file-cancel'), wrap = $('file-progress-wrap'), bar = $('file-progress'), text = $('file-progress-text');
  sendBtn.disabled = true;
  sendBtn.textContent = 'Encrypting & sending…';
  cancelBtn.hidden = false;
  cancelBtn.disabled = false;
  wrap.hidden = false;
  bar.value = 0;
  text.textContent = 'Computing SHA-256 and initializing encrypted TCP transfer…';
  let transferId = null;
  activeUpload = { cancelled: false };
  try {
    const sha256 = await sha256Hex(file);
    const init = await api('file/init', { to, filename: file.name, size: file.size, sha256 });
    transferId = init.id;
    const chunkSize = init.chunkSize || CHUNK_SIZE;
    if (file.size === 0) {
      text.textContent = 'Acknowledged: 0 / 0 B (100%)';
      bar.value = 100;
    } else {
      for (let offset = 0, index = 0; offset < file.size; offset += chunkSize, index++) {
        if (activeUpload.cancelled) {
          await api('file/cancel', { id: transferId });
          notice('File upload cancelled and temporary storage cleaned up.');
          text.textContent = 'Transfer cancelled.';
          return;
        }
        const slice = file.slice(offset, Math.min(file.size, offset + chunkSize));
        const res = await fetch(`/api/file/chunk?id=${encodeURIComponent(transferId)}&index=${index}`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/octet-stream' },
          body: slice,
        });
        const chunkResult = await res.json();
        if (!res.ok || !chunkResult.ok) throw new Error(chunkResult.message || 'Chunk upload failed');
        const pct = Math.round((chunkResult.receivedBytes / chunkResult.totalBytes) * 100);
        bar.value = pct;
        text.textContent = `Acknowledged by TCP server: ${formatBytes(chunkResult.receivedBytes)} / ${formatBytes(chunkResult.totalBytes)} (${pct}%)`;
      }
    }
    if (activeUpload.cancelled) {
      await api('file/cancel', { id: transferId });
      notice('File upload cancelled and temporary storage cleaned up.');
      text.textContent = 'Transfer cancelled.';
      return;
    }
    const done = await api('file/complete', { id: transferId });
    transfers.set(transferId, {
      id: transferId, direction: 'sent', from: currentUser, to,
      filename: file.name, size: file.size, at: done.at,
      status: done.status || 'SERVER_ACCEPTED', sha256,
    });
    renderTransfers();
    $('file-input').value = '';
    $('file-meta').hidden = true;
    text.textContent = `Server accepted (${formatBytes(file.size)} · SHA-256 verified).`;
    notice('File encrypted, verified with SHA-256, and accepted into recipient inbox.');
    await poll();
  } catch (error) {
    if (transferId) { try { await api('file/cancel', { id: transferId }); } catch {} }
    notice(error.message, true);
    text.textContent = 'Transfer failed.';
  } finally {
    activeUpload = null;
    sendBtn.textContent = 'Encrypt & send file';
    sendBtn.disabled = false;
    cancelBtn.hidden = true;
  }
});

$('lab-form').addEventListener('submit', async event => {
  event.preventDefault();
  const button = event.target.querySelector('button');
  const label = button.textContent;
  button.disabled = true;
  button.textContent = 'Running demonstration…';
  try {
    const result = await api('lab', Object.fromEntries(new FormData(event.target)));
    $('lab-nonce').textContent = result.nonce;
    $('lab-ciphertext').textContent = result.ciphertext;
    $('lab-recovered').textContent = result.recovered;
    $('lab-tamper').textContent = result.tamperRejected ? 'PASS / modified ciphertext rejected' : 'FAIL / authentication check';
    $('lab-tamper').className = 'badge connected';
    safeMotion($('lab-result'), { opacity: [0.55, 1] }, { duration: 0.25 });
  } catch (error) {
    notice(error.message, true);
  } finally {
    button.textContent = label;
    button.disabled = false;
  }
});

function initBackground() {
  const canvas = $('bg-canvas');
  if (!canvas) return;
  const ctx = canvas.getContext('2d');
  if (!ctx) return;

  let w = 0, h = 0, dpr = 1, raf = 0;
  let targetX = 0.5, targetY = 0.3, curX = 0.5, curY = 0.3;
  const nodes = Array.from({ length: 24 }, (_, i) => ({
    x: ((i * 73) % 100) / 100,
    y: ((i * 41 + 17) % 100) / 100,
    vx: (((i % 5) - 2) * 0.00004),
    vy: ((((i + 2) % 5) - 2) * 0.00004),
    depth: 0.3 + (i % 4) * 0.25,
  }));

  function resize() {
    dpr = Math.min(window.devicePixelRatio || 1, 1.5);
    w = window.innerWidth;
    h = window.innerHeight;
    canvas.width = Math.floor(w * dpr);
    canvas.height = Math.floor(h * dpr);
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  }

  function drawStaticGrid() {
    ctx.clearRect(0, 0, w, h);
    ctx.strokeStyle = 'rgba(217, 30, 54, 0.05)';
    ctx.lineWidth = 1;
    const step = 56;
    for (let x = 0; x < w; x += step) { ctx.beginPath(); ctx.moveTo(x, 0); ctx.lineTo(x, h); ctx.stroke(); }
    for (let y = 0; y < h; y += step) { ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(w, y); ctx.stroke(); }
  }

  function frame() {
    raf = 0;
    if (document.hidden) return;
    curX += (targetX - curX) * 0.07;
    curY += (targetY - curY) * 0.07;
    drawStaticGrid();

    const sx = curX * w, sy = curY * h;
    const grad = ctx.createRadialGradient(sx, sy, 0, sx, sy, Math.max(w, h) * 0.42);
    grad.addColorStop(0, 'rgba(239, 35, 60, 0.12)');
    grad.addColorStop(0.55, 'rgba(158, 27, 43, 0.045)');
    grad.addColorStop(1, 'rgba(5, 5, 7, 0)');
    ctx.fillStyle = grad;
    ctx.fillRect(0, 0, w, h);

    const px = (curX - 0.5) * 18, py = (curY - 0.5) * 14;
    for (const n of nodes) {
      n.x = (n.x + n.vx + 1) % 1;
      n.y = (n.y + n.vy + 1) % 1;
      const nx = n.x * w + px * n.depth;
      const ny = n.y * h + py * n.depth;
      ctx.fillStyle = 'rgba(255, 117, 143, 0.26)';
      ctx.beginPath();
      ctx.arc(nx, ny, 1.5, 0, Math.PI * 2);
      ctx.fill();
    }
    raf = requestAnimationFrame(frame);
  }

  resize();
  window.addEventListener('resize', () => {
    resize();
    if (reduced || !finePointer) drawStaticGrid();
  });

  if (reduced || !finePointer) {
    drawStaticGrid();
    return;
  }

  window.addEventListener('pointermove', e => {
    targetX = e.clientX / Math.max(w, 1);
    targetY = e.clientY / Math.max(h, 1);
  }, { passive: true });

  document.addEventListener('visibilitychange', () => {
    if (document.hidden && raf) { cancelAnimationFrame(raf); raf = 0; }
    else if (!document.hidden && !raf) { raf = requestAnimationFrame(frame); }
  });

  raf = requestAnimationFrame(frame);
}

function initTilt() {
  if (reduced || !finePointer) return;
  document.querySelectorAll('.shield, .tilt-row').forEach(el => {
    const maxDeg = el.classList.contains('shield') ? 14 : 4;
    el.addEventListener('pointermove', e => {
      const r = el.getBoundingClientRect();
      const nx = ((e.clientX - r.left) / Math.max(r.width, 1) - 0.5) * 2;
      const ny = ((e.clientY - r.top) / Math.max(r.height, 1) - 0.5) * 2;
      el.style.transform = `perspective(450px) rotateX(${(-ny * maxDeg).toFixed(2)}deg) rotateY(${(nx * maxDeg).toFixed(2)}deg) translateZ(4px)`;
    });
    el.addEventListener('pointerleave', () => { el.style.transform = ''; });
  });
}

function initScrollSlide() {
  if (reduced) return;
  let lastY = window.scrollY;
  let cooldown = 0;
  try {
    scroll(() => {
      const y = window.scrollY;
      const now = performance.now();
      if (y > lastY + 12 && now - cooldown > 260) {
        cooldown = now;
        safeMotion('.page', { y: [-6, 0], opacity: [0.95, 1] }, { duration: 0.22 });
      }
      lastY = y;
    });
  } catch {}
}

let syncNavIndicator = () => {};

function initAnimatedWorkspaceNav() {
  const root = $('workspace-nav');
  const indicator = $('nav-indicator');
  if (!root || !indicator) return;
  const items = Array.from(root.querySelectorAll('.animated-list__item'));
  const spring = { y: 0, h: 0, vy: 0, vh: 0, ty: 0, th: 0, ready: false };
  let raf = 0, last = 0, hoveredEl = null;

  const write = () => {
    indicator.style.transform = `translate3d(0, ${spring.y.toFixed(2)}px, 0)`;
    indicator.style.height = `${spring.h.toFixed(2)}px`;
  };

  const frame = now => {
    raf = 0;
    const dt = Math.min(0.05, (now - last) / 1000 || 0);
    last = now;
    const omega = 30, zeta = 0.78;
    const steps = Math.max(1, Math.ceil(dt / (1 / 240)));
    const h = dt / steps;
    for (let i = 0; i < steps; i++) {
      spring.vy += (omega * omega * (spring.ty - spring.y) - 2 * zeta * omega * spring.vy) * h;
      spring.vh += (omega * omega * (spring.th - spring.h) - 2 * zeta * omega * spring.vh) * h;
      spring.y += spring.vy * h;
      spring.h += spring.vh * h;
    }
    const moving = Math.abs(spring.ty - spring.y) > 0.05 || Math.abs(spring.th - spring.h) > 0.05 || Math.abs(spring.vy) + Math.abs(spring.vh) > 0.5;
    if (!moving) { spring.y = spring.ty; spring.h = spring.th; spring.vy = spring.vh = 0; }
    write();
    if (moving) raf = requestAnimationFrame(frame);
  };

  const place = (target, snap = false) => {
    const el = target || items.find(i => i.classList.contains('active')) || items[0];
    if (!el || el.offsetHeight === 0) { indicator.style.opacity = '0'; spring.ready = false; return; }
    indicator.style.opacity = '1';
    spring.ty = el.offsetTop;
    spring.th = el.offsetHeight;
    if (snap || reduced || !spring.ready) {
      spring.y = spring.ty; spring.h = spring.th; spring.vy = spring.vh = 0; spring.ready = true;
      write();
      return;
    }
    if (!raf) { last = performance.now(); raf = requestAnimationFrame(frame); }
  };

  syncNavIndicator = () => place(hoveredEl && !hoveredEl.disabled ? hoveredEl : null, false);

  items.forEach(item => {
    item.addEventListener('pointerenter', () => {
      if (item.disabled) return;
      hoveredEl = item;
      place(item, false);
    });
    item.addEventListener('focus', () => {
      if (!item.disabled) place(item, false);
    });
  });

  root.addEventListener('pointerleave', () => { hoveredEl = null; place(null, false); });

  root.addEventListener('keydown', e => {
    const enabled = items.filter(i => !i.disabled);
    if (!enabled.length) return;
    const idx = enabled.indexOf(document.activeElement);
    if (idx === -1) return;
    let next = -1;
    if (e.key === 'ArrowDown') next = (idx + 1) % enabled.length;
    else if (e.key === 'ArrowUp') next = (idx - 1 + enabled.length) % enabled.length;
    else if (e.key === 'Home') next = 0;
    else if (e.key === 'End') next = enabled.length - 1;
    if (next >= 0) {
      e.preventDefault();
      enabled[next].focus();
      place(enabled[next], false);
    }
  });

  if (typeof ResizeObserver !== 'undefined') new ResizeObserver(() => place(null, true)).observe(root);
  place(null, true);
}

initBackground();
initTilt();
initScrollSlide();
initAnimatedWorkspaceNav();
poll();
