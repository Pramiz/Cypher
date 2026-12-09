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

function unreachableError(status) {
  const err = new Error('CYPHER Java server is not reachable. Run the Java app locally and open http://localhost:8080.');
  err.status = status;
  err.unreachable = true;
  return err;
}

async function api(path, data = {}) {
  let response;
  try {
    response = await fetch(`/api/${path}`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(data),
    });
  } catch {
    throw unreachableError(0);
  }
  let result;
  try {
    result = await response.json();
  } catch {
    throw unreachableError(response.status);
  }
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
  const titleText = views[view][0];
  const parts = titleText.split(' ');
  const lastWord = parts.pop();
  const h1 = $('page-title');
  h1.textContent = parts.length ? `${parts.join(' ')} ` : '';
  h1.append(element('span', lastWord, 'accent-word'));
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
    svg.append(svgNode('line', { x1: 330, y1: 150, x2: x, y2: y, stroke: '#3A3A3A', 'stroke-width': 1.4 }));
    svg.append(svgNode('line', { x1: 330, y1: 150, x2: x, y2: y, stroke: '#F43F5E', 'stroke-width': 2, 'stroke-dasharray': '6 45', class: 'packet' }));
    svg.append(svgNode('rect', { x: x - 50, y: y - 19, width: 100, height: 38, rx: 5, fill: '#000000', stroke: '#F43F5E' }));
    svg.append(svgNode('text', { x, y: y + 5, 'text-anchor': 'middle', fill: '#FFFFFF' }, name));
  });
  svg.append(svgNode('rect', { x: 254, y: 108, width: 152, height: 84, rx: 7, fill: '#000000', stroke: '#F43F5E', 'stroke-width': 1.4 }));
  const logoGroup = svgNode('g', { transform: 'translate(310, 114) scale(0.625)' });
  logoGroup.append(
    svgNode('polygon', { points: '32,4 56,18 56,46 32,60 8,46 8,18', stroke: '#F43F5E', 'stroke-opacity': '0.35', 'stroke-width': '2', fill: '#000000' }),
    svgNode('path', { d: 'M45 21.5L32 14L17 22.5V41.5L32 50L45 42.5', stroke: '#F43F5E', 'stroke-width': '3.2', 'stroke-linecap': 'square' }),
    svgNode('path', { d: 'M40 26L32 21.5L23 26.8V37.2L32 42.5L40 38', stroke: '#F43F5E', 'stroke-width': '1.75', 'stroke-linecap': 'square', opacity: '0.88' }),
    svgNode('circle', { cx: '32', cy: '32', r: '4.2', fill: '#FFFFFF' }),
    svgNode('line', { x1: '42', y1: '32', x2: '54', y2: '32', stroke: '#F43F5E', 'stroke-width': '2.2' }),
    svgNode('line', { x1: '8', y1: '32', x2: '14', y2: '32', stroke: '#F43F5E', 'stroke-opacity': '0.45', 'stroke-width': '2' })
  );
  svg.append(logoGroup);
  svg.append(svgNode('text', { x: 330, y: 176, 'text-anchor': 'middle', fill: '#FFFFFF', 'font-size': 11, 'font-weight': 700, 'letter-spacing': '0.8' }, 'CYPHER TCP SERVER'));
  if (clients.length > 8) svg.append(svgNode('text', { x: 20, y: 287, fill: '#C8C8C8' }, `+ ${clients.length - 8} additional clients`));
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
    } else if (!initialCheckDone) {
      signedOut(false);
      $('connection').textContent = error.unreachable ? 'Server unreachable' : 'Signed out';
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
    ctx.strokeStyle = 'rgba(244, 63, 94, 0.045)';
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
    grad.addColorStop(0, 'rgba(244, 63, 94, 0.28)');
    grad.addColorStop(0.25, 'rgba(244, 63, 94, 0.16)');
    grad.addColorStop(0.55, 'rgba(244, 63, 94, 0.065)');
    grad.addColorStop(1, 'rgba(0, 0, 0, 0)');
    ctx.fillStyle = grad;
    ctx.fillRect(0, 0, w, h);

    const px = (curX - 0.5) * 18, py = (curY - 0.5) * 14;
    for (const n of nodes) {
      n.x = (n.x + n.vx + 1) % 1;
      n.y = (n.y + n.vy + 1) % 1;
      const nx = n.x * w + px * n.depth;
      const ny = n.y * h + py * n.depth;
      ctx.fillStyle = 'rgba(251, 113, 133, 0.28)';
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

function initHoloCards() {
  const cards = document.querySelectorAll('.holo-card');
  if (!cards.length) return;
  const PRESETS = ['bursts', 'stars', 'shards', 'cosmos', 'rainbow', 'swirl', 'glitter', 'gold'];
  const PERSPECTIVE = 1100;
  const VERTEX = `#version 300 es
in vec2 position;
void main() { gl_Position = vec4(position, 0.0, 1.0); }`;
  const FRAGMENT = `#version 300 es
precision highp float;
uniform vec2 uSize;
uniform float uAspect;
uniform vec2 uTilt;
uniform vec2 uLight;
uniform float uDistance;
uniform int uPreset;
uniform float uIntensity;
uniform float uScale;
uniform float uEdge;
uniform float uFrame;
uniform float uRadius;
uniform float uGlare;
uniform vec3 uFoil;
out vec4 outColor;
const float TAU = 6.28318530718;
struct Foil { float mask; float angle; float jitter; vec2 facet; };
float hash(vec2 p) { p = fract(p * vec2(234.34, 435.345)); p += dot(p, p + 34.23); return fract(p.x * p.y); }
vec2 hash2(vec2 p) { return vec2(hash(p), hash(p + 17.31)); }
vec3 hue(float t) {
  t = abs(fract(t * 0.5) * 2.0 - 1.0);
  return mix(vec3(0.72), vec3(1.0), smoothstep(0.0, 1.0, t));
}
Foil bursts(vec2 p) {
  vec2 q = mat2(0.7071068, 0.7071068, -0.7071068, 0.7071068) * (p - vec2(0.5, 0.5 * uAspect)) / (0.283 / uScale);
  vec2 d = fract(q) - 0.5;
  float u = length(d) / 0.49;
  float angle = atan(d.y, d.x);
  if (u < 0.12) {
    float ring = min(floor(u / 0.045 + 0.5), 2.0);
    float count = max(1.0, ring * 6.0);
    float spot = (floor(angle / TAU * count) + 0.5) / count * TAU;
    vec2 pt = vec2(cos(spot), sin(spot)) * ring * 0.045;
    return Foil(smoothstep(0.024, 0.012, length(d / 0.49 - pt)), angle, 0.5, vec2(0.0));
  }
  bool inner = u < 0.66;
  float slot = angle / TAU * (inner ? 56.0 : 72.0);
  bool shifted = mod(floor(slot), 2.0) > 0.5;
  vec2 band = inner ? (shifted ? vec2(0.45, 0.61) : vec2(0.33, 0.49)) : (shifted ? vec2(0.84, 0.99) : vec2(0.7, 0.85));
  float across = abs(u - (band.x + band.y) * 0.5) / ((band.y - band.x) * 0.5);
  float along = abs(fract(slot) - 0.5) * 2.0;
  float width = inner ? 0.72 : 0.6;
  return Foil(smoothstep(1.0, 0.78, across) * smoothstep(width, width - 0.2, along), angle, 0.5, vec2(0.0));
}
Foil shards(vec2 p) {
  vec2 g = p * 19.0 * uScale;
  vec2 base = floor(g);
  float best = 9.0, second = 9.0;
  vec2 id = base;
  for (int j = -1; j <= 1; j++) {
    for (int i = -1; i <= 1; i++) {
      vec2 cell = base + vec2(float(i), float(j));
      float d = length(cell + 0.08 + hash2(cell) * 0.84 - g);
      if (d < best) { second = best; best = d; id = cell; }
      else if (d < second) { second = d; }
    }
  }
  float crack = smoothstep(0.015, 0.07, second - best);
  float shine = 0.25 + 0.75 * pow(hash(id + 7.7), 2.0);
  return Foil((0.2 + 0.8 * crack) * shine, hash(id + 3.17) * TAU, hash(id + 11.73), (hash2(id + 5.0) - 0.5) * 0.5);
}
Foil glitter(vec2 p) {
  vec2 g = p * 72.0 * uScale;
  vec2 cell = floor(g);
  float sz = mix(0.18, 0.4, hash(cell + 3.0));
  float m = smoothstep(sz, sz * 0.55, length(fract(g) - 0.5 - (hash2(cell) - 0.5) * 0.5)) * step(0.25, hash(cell + 5.0));
  return Foil(m, hash(cell + 7.0) * TAU, hash(cell + 9.0), (hash2(cell + 11.0) - 0.5) * 0.9);
}
vec3 sparkles(vec2 p, vec3 halfway, vec2 sweep, float awake) {
  vec2 g = p * 62.0;
  vec2 cell = floor(g);
  vec2 d = fract(g) - 0.5 - (hash2(cell) - 0.5) * 0.36;
  float spin = hash(cell + 3.0) * TAU;
  d = mat2(cos(spin), -sin(spin), sin(spin), cos(spin)) * d;
  vec2 a = abs(d);
  float hex = max(a.x * 0.866 + a.y * 0.5, a.y);
  float sz = mix(0.22, 0.38, hash(cell + 2.0));
  float piece = smoothstep(sz, sz - 0.07, hex) * step(0.42, hash(cell + 4.0));
  float flash = pow(max(dot(normalize(vec3((hash2(cell + 6.0) - 0.5) * 0.9, 1.0)), halfway), 0.0), 6.0);
  vec3 tint = hue(dot(sweep, vec2(cos(spin), sin(spin))) * 1.2 + dot(sweep, vec2(0.8, 0.6)) * 0.8 + hash(cell + 8.0) * 0.5);
  return piece * tint * (0.3 + 1.5 * flash) * awake;
}
void main() {
  vec2 uv = vec2(gl_FragCoord.x / uSize.x, 1.0 - gl_FragCoord.y / uSize.y);
  vec2 p = vec2(uv.x, uv.y * uAspect);
  vec2 center = vec2(0.5, 0.5 * uAspect);
  vec2 q = abs(p - center) - center + uRadius;
  float outside = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - uRadius;
  float pixel = 1.0 / uSize.x;
  float alpha = clamp(0.5 - outside / pixel, 0.0, 1.0);
  if (alpha <= 0.0) { outColor = vec4(0.0); return; }
  mat3 rx = mat3(1.0, 0.0, 0.0, 0.0, cos(uTilt.x), sin(uTilt.x), 0.0, -sin(uTilt.x), cos(uTilt.x));
  mat3 ry = mat3(cos(uTilt.y), 0.0, -sin(uTilt.y), 0.0, 1.0, 0.0, sin(uTilt.y), 0.0, cos(uTilt.y));
  mat3 turn = rx * ry;
  vec3 world = turn * vec3(p - center, 0.0);
  vec3 view = normalize(transpose(turn) * (vec3(0.0, 0.0, uDistance) - world));
  vec3 lamp = vec3((uLight - 0.5) * vec2(1.1, 1.1 * uAspect), 0.9);
  vec3 light = normalize(transpose(turn) * (lamp - world));
  vec3 halfway = normalize(light + view);
  vec2 sweep = light.xy + view.xy;
  float sheen = pow(max(halfway.z, 0.0), 10.0);
  float shine = pow(max(halfway.z, 0.0), 64.0);
  float borderMask = 1.0 - smoothstep(uFrame - pixel, uFrame + pixel, -outside);
  Foil f = uPreset == 0 ? bursts(p) : uPreset == 6 ? glitter(p) : shards(p);
  float phase = dot(sweep, vec2(cos(f.angle), sin(f.angle))) * 0.7 + dot(sweep, vec2(0.8, 0.6)) * 1.1 + f.jitter * 0.5;
  float tilted = smoothstep(0.015, 0.18, length(sin(uTilt)));
  float awake = mix(0.18, 1.0, tilted);
  vec3 foil = hue(phase) * (0.28 + 0.35 * sheen) * uIntensity * f.mask * (1.0 - borderMask) * awake;
  foil += sparkles(p, halfway, sweep, mix(0.45, 1.0, tilted)) * uEdge * borderMask * 0.65;
  foil += uFoil * sheen * 0.14 * borderMask;
  foil += uFoil * (sheen * 0.06 + shine * 0.22) * uGlare;
  outColor = vec4(clamp(foil, 0.0, 1.0) * alpha, alpha);
}`;

  const compile = (gl, type, src) => {
    const s = gl.createShader(type);
    if (!s) return null;
    gl.shaderSource(s, src);
    gl.compileShader(s);
    if (gl.getShaderParameter(s, gl.COMPILE_STATUS)) return s;
    gl.deleteShader(s);
    return null;
  };

  cards.forEach(root => {
    const rotor = root.querySelector('.holo-card__rotor');
    const shadow = root.querySelector('.holo-card__shadow');
    const canvas = root.querySelector('.holo-card__canvas');
    if (!rotor || !canvas) return;
    const presetIdx = Math.max(0, PRESETS.indexOf(root.dataset.holoPreset || 'shards'));
    const pointer = { x: 0.5, y: 0.5, inside: false };
    const state = { tiltX: 0, tiltY: 0, tiltVX: 0, tiltVY: 0, lightX: 0.36, lightY: 0.26, lightVX: 0, lightVY: 0, lift: 1, liftV: 0, clock: Math.random() * 40 };
    let raf = 0, last = 0, visible = true, calm = 0;

    const gl = reduced ? null : canvas.getContext('webgl2', { alpha: true, premultipliedAlpha: true, antialias: false });
    let program = null, uniforms = {};
    if (gl) {
      const vs = compile(gl, gl.VERTEX_SHADER, VERTEX), fs = compile(gl, gl.FRAGMENT_SHADER, FRAGMENT);
      if (vs && fs) {
        program = gl.createProgram();
        gl.attachShader(program, vs); gl.attachShader(program, fs);
        gl.bindAttribLocation(program, 0, 'position');
        gl.linkProgram(program);
        gl.deleteShader(vs); gl.deleteShader(fs);
        if (gl.getProgramParameter(program, gl.LINK_STATUS)) {
          const buf = gl.createBuffer();
          gl.bindBuffer(gl.ARRAY_BUFFER, buf);
          gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 3, -1, -1, 3]), gl.STATIC_DRAW);
          gl.enableVertexAttribArray(0);
          gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);
          ['uSize', 'uAspect', 'uTilt', 'uLight', 'uDistance', 'uPreset', 'uIntensity', 'uScale', 'uEdge', 'uFrame', 'uRadius', 'uGlare', 'uFoil'].forEach(n => {
            uniforms[n] = gl.getUniformLocation(program, n);
          });
          root.setAttribute('data-ready', '');
        } else { gl.deleteProgram(program); program = null; }
      }
    }

    const draw = () => {
      if (!gl || !program || !canvas.width || !canvas.height) return;
      gl.viewport(0, 0, canvas.width, canvas.height);
      gl.clearColor(0, 0, 0, 0);
      gl.clear(gl.COLOR_BUFFER_BIT);
      gl.useProgram(program);
      gl.uniform2f(uniforms.uSize, canvas.width, canvas.height);
      gl.uniform1f(uniforms.uAspect, canvas.height / canvas.width);
      gl.uniform2f(uniforms.uTilt, (state.tiltX * Math.PI) / 180, (state.tiltY * Math.PI) / 180);
      gl.uniform2f(uniforms.uLight, state.lightX, state.lightY);
      gl.uniform1f(uniforms.uDistance, PERSPECTIVE / Math.max(1, canvas.clientWidth));
      gl.uniform1i(uniforms.uPreset, presetIdx);
      gl.uniform1f(uniforms.uIntensity, 0.72);
      gl.uniform1f(uniforms.uScale, 1.0);
      gl.uniform1f(uniforms.uEdge, 0.8);
      gl.uniform1f(uniforms.uFrame, 0.03);
      gl.uniform1f(uniforms.uRadius, 6 / Math.max(1, canvas.clientWidth));
      gl.uniform1f(uniforms.uGlare, 0.42);
      gl.uniform3f(uniforms.uFoil, 1.0, 1.0, 1.0);
      gl.drawArrays(gl.TRIANGLES, 0, 3);
    };

    const spring = (v, vel, target, k, d, dt) => {
      const nv = vel + ((target - v) * k - vel * d) * dt;
      return [v + nv * dt, nv];
    };

    const tick = now => {
      raf = 0;
      if (document.hidden) return;
      const dt = Math.min(1 / 30, Math.max(1 / 240, (now - last) / 1000));
      last = now;
      const tiltMax = 10;
      let tx = 0, ty = 0, lx = 0.36, ly = 0.26, lift = 1;
      const drifting = !reduced && !pointer.inside;
      if (pointer.inside && !reduced && finePointer) {
        tx = (0.5 - pointer.y) * 2 * tiltMax;
        ty = (pointer.x - 0.5) * 2 * tiltMax;
        lx = pointer.x; ly = pointer.y; lift = 1.03;
      } else if (drifting) {
        state.clock += dt;
        tx = Math.sin(state.clock * 0.7) * tiltMax * 0.2;
        ty = Math.sin(state.clock * 0.53 + 1.2) * tiltMax * 0.28;
        lx = 0.5 + Math.sin(state.clock * 0.41) * 0.38;
        ly = 0.38 + Math.sin(state.clock * 0.33 + 0.6) * 0.26;
      }
      const steps = Math.ceil(dt / (1 / 240)), h = dt / steps;
      for (let i = 0; i < steps; i++) {
        [state.tiltX, state.tiltVX] = spring(state.tiltX, state.tiltVX, tx, 150, 16, h);
        [state.tiltY, state.tiltVY] = spring(state.tiltY, state.tiltVY, ty, 150, 16, h);
        [state.lightX, state.lightVX] = spring(state.lightX, state.lightVX, lx, 220, 30, h);
        [state.lightY, state.lightVY] = spring(state.lightY, state.lightVY, ly, 220, 30, h);
        [state.lift, state.liftV] = spring(state.lift, state.liftV, lift, 320, 30, h);
      }
      rotor.style.transform = `perspective(${PERSPECTIVE}px) scale(${state.lift}) rotateX(${state.tiltX}deg) rotateY(${state.tiltY}deg)`;
      if (shadow) shadow.style.transform = `translate(${-state.tiltY * 0.6}px, ${state.tiltX * 0.6}px) scale(${0.92 + (state.lift - 1) * 1.4})`;
      draw();
      const motionMag = Math.abs(state.tiltVX) + Math.abs(state.tiltVY) + Math.abs(state.liftV) * 40 + Math.abs(state.tiltX - tx) + Math.abs(state.tiltY - ty);
      calm = motionMag > 0.02 ? 0 : calm + dt;
      if (!visible || (!drifting && !pointer.inside && calm > 0.3)) return;
      raf = requestAnimationFrame(tick);
    };

    const wake = () => { if (!raf && !reduced) { calm = 0; last = performance.now(); raf = requestAnimationFrame(tick); } };
    const resize = () => {
      const dpr = Math.min(window.devicePixelRatio || 1, 1.5);
      const w = Math.max(1, Math.round(canvas.clientWidth * dpr)), h = Math.max(1, Math.round(canvas.clientHeight * dpr));
      if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; }
      draw(); wake();
    };
    if (typeof ResizeObserver !== 'undefined') new ResizeObserver(resize).observe(canvas);
    if (typeof IntersectionObserver !== 'undefined') {
      new IntersectionObserver(entries => { visible = entries.some(e => e.isIntersecting); if (visible) wake(); }).observe(root);
    }
    const track = e => {
      const rect = root.getBoundingClientRect();
      pointer.x = Math.min(1, Math.max(0, (e.clientX - rect.left) / Math.max(1, rect.width)));
      pointer.y = Math.min(1, Math.max(0, (e.clientY - rect.top) / Math.max(1, rect.height)));
      pointer.inside = true;
      wake();
    };
    root.addEventListener('pointerenter', track);
    root.addEventListener('pointermove', track);
    root.addEventListener('pointerleave', () => { pointer.inside = false; wake(); });
    document.addEventListener('visibilitychange', () => { if (!document.hidden && visible) wake(); });
    resize();
  });
}

function initSplitFlapPosture() {
  const targets = document.querySelectorAll('.posture-row b');
  if (!targets.length) return;
  const CHARSET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789';
  const flipMs = 75, staggerMs = 28, flips = 5;
  const toGlyph = c => (c === ' ' ? '\u00A0' : c);

  targets.forEach(host => {
    const label = host.textContent.trim();
    const chars = label.split('');
    host.textContent = '';
    const board = document.createElement('span');
    board.className = 'split-flap-text';
    board.style.setProperty('--split-flap-flip-duration', `${flipMs / 1000}s`);
    const sr = document.createElement('span');
    sr.className = 'split-flap-text__sr';
    sr.textContent = label;
    board.append(sr);

    const tileEls = chars.map(ch => {
      const tile = document.createElement('span');
      tile.className = 'split-flap-text__tile';
      tile.setAttribute('aria-hidden', 'true');
      const top = document.createElement('span');
      top.className = 'split-flap-text__half split-flap-text__half--top';
      const topC = document.createElement('span');
      topC.className = 'split-flap-text__char';
      topC.textContent = toGlyph(ch);
      top.append(topC);
      const bot = document.createElement('span');
      bot.className = 'split-flap-text__half split-flap-text__half--bottom';
      const botC = document.createElement('span');
      botC.className = 'split-flap-text__char';
      botC.textContent = toGlyph(ch);
      bot.append(botC);
      tile.append(top, bot);
      board.append(tile);
      return { tile, topC, botC, target: ch };
    });
    host.append(board);

    if (reduced) return;

    let raf = 0;
    const clearFlaps = t => {
      t.tile.querySelectorAll('.split-flap-text__flap').forEach(n => n.remove());
    };
    const triggerFlip = (fromBlank = false) => {
      if (raf) cancelAnimationFrame(raf);
      const plans = tileEls.map((t, i) => {
        const seq = [];
        for (let k = 0; k < flips; k++) seq.push(CHARSET.charAt(Math.floor(Math.random() * CHARSET.length)));
        seq.push(t.target);
        return { ...t, from: fromBlank ? ' ' : t.target, seq, start: i * staggerMs, step: -1, done: false };
      });
      const startedAt = performance.now();
      const tick = now => {
        const elapsed = now - startedAt;
        let running = false;
        for (const p of plans) {
          const local = elapsed - p.start;
          if (local < 0) { running = true; continue; }
          const step = Math.floor(local / flipMs);
          if (step < p.seq.length) {
            running = true;
            if (step !== p.step) {
              p.step = step;
              const cur = step === 0 ? p.from : p.seq[step - 1];
              const nxt = p.seq[step];
              p.topC.textContent = toGlyph(nxt);
              p.botC.textContent = toGlyph(cur);
              clearFlaps(p);
              const f = document.createElement('span');
              f.className = 'split-flap-text__flap split-flap-text__flap--front';
              const fc = document.createElement('span'); fc.className = 'split-flap-text__char'; fc.textContent = toGlyph(cur); f.append(fc);
              const b = document.createElement('span');
              b.className = 'split-flap-text__flap split-flap-text__flap--back';
              const bc = document.createElement('span'); bc.className = 'split-flap-text__char'; bc.textContent = toGlyph(nxt); b.append(bc);
              p.tile.append(f, b);
            }
          } else if (!p.done) {
            p.done = true;
            clearFlaps(p);
            p.topC.textContent = toGlyph(p.target);
            p.botC.textContent = toGlyph(p.target);
          }
        }
        if (running) raf = requestAnimationFrame(tick);
        else raf = 0;
      };
      raf = requestAnimationFrame(tick);
    };

    const row = host.closest('.posture-row');
    if (row && finePointer) row.addEventListener('pointerenter', () => { if (!raf) triggerFlip(false); });
    if (typeof IntersectionObserver !== 'undefined') {
      let played = false;
      new IntersectionObserver(entries => {
        if (!played && entries.some(e => e.isIntersecting)) { played = true; triggerFlip(true); }
      }).observe(board);
    } else {
      triggerFlip(true);
    }
  });
}

initBackground();
initTilt();
initScrollSlide();
initAnimatedWorkspaceNav();
initHoloCards();
initSplitFlapPosture();
poll();
