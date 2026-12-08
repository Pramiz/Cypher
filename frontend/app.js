import { animate as motion } from 'motion';
import { animate } from 'animejs';

const $ = (id) => document.getElementById(id);
let register = false, currentUser = '', lastClients = '', polling = false, timer, packetAnimation;
const reduced = matchMedia('(prefers-reduced-motion: reduce)').matches;
const views = {
  overview: ['Network overview', 'Every connection, accounted for. Every message, protected.'],
  messages: ['Secure messaging', 'A protected channel between connected Java TCP clients.'],
  lab: ['Encryption laboratory', 'Explore authenticated encryption with real Java cryptographic operations.'],
  events: ['Connection logs', 'Inspect connection history, transmission metadata and security events.'],
};
function notice(message, error = false) { $('notice').textContent = message; $('notice').className = error ? 'error' : ''; $('notice').hidden = false; }
async function api(path, data = {}) {
  const response = await fetch(`/api/${path}`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(data) });
  const result = await response.json();
  if (!response.ok || !result.ok) { const err = new Error(result.message || 'Request failed'); err.status = response.status; throw err; }
  return result;
}
function selectView(view) {
  if (!views[view]) return;
  for (const [key] of Object.entries(views)) $(`view-${key}`).hidden = key !== view;
  document.querySelectorAll('.nav').forEach(el => el.classList.toggle('active', el.dataset.view === view));
  $('page-title').textContent = views[view][0]; $('page-description').textContent = views[view][1];
  $('crumb').textContent = view === 'overview' ? 'Overview' : views[view][0];
  if (!reduced) motion($(`view-${view}`), { opacity: [0, 1], y: [6, 0] }, { duration: .25 });
}
document.querySelectorAll('[data-view]').forEach(button => button.addEventListener('click', () => selectView(button.dataset.view)));
$('auth-toggle').addEventListener('click', () => {
  register = !register; $('auth-title').textContent = register ? 'Create your account' : 'Sign in to CYPHER';
  $('auth-submit').textContent = register ? 'Create secure account' : 'Establish connection';
  $('auth-toggle').textContent = register ? 'Already registered? Sign in' : 'New here? Create an account';
  $('auth-form').elements.password.autocomplete = register ? 'new-password' : 'current-password';
});
function signedOut() {
  clearTimeout(timer); currentUser = ''; lastClients = ''; $('auth').hidden = false; $('workspace').hidden = true; $('logout').hidden = true;
  $('connection').className = 'badge'; $('connection').textContent = 'Disconnected'; $('conversation').replaceChildren();
  packetAnimation?.pause();
}
$('auth-form').addEventListener('submit', async event => {
  event.preventDefault(); const button = $('auth-submit'); button.disabled = true;
  try {
    const data = Object.fromEntries(new FormData(event.target));
    await api(register ? 'register' : 'login', data); event.target.elements.password.value = '';
    if (register) { $('auth-toggle').click(); notice('Account created. Sign in to establish your TCP session.'); }
    else { $('notice').hidden = true; await poll(); }
  } catch (error) { notice(error.message, true); } finally { button.disabled = false; }
});
$('logout').addEventListener('click', async () => { try { await api('logout'); signedOut(); notice('Your TCP session has been closed.'); } catch (error) { notice(error.message, true); } });
function element(tag, text, cls) { const node = document.createElement(tag); if (text !== undefined) node.textContent = text; if (cls) node.className = cls; return node; }
function eventsInto(id, events) {
  const target = $(id); target.replaceChildren();
  if (!events.length) { target.append(element('p', 'No network activity recorded yet.', 'empty')); return; }
  for (const event of events) {
    const row = element('div', undefined, 'event-row'); const time = element('time', new Date(event.at).toLocaleTimeString()); time.title = event.at;
    row.append(time, element('span', event.kind, 'event-kind'), element('span', event.actor), element('span', event.detail, 'event-detail')); target.append(row);
  }
}
function svgNode(tag, attrs, text) { const node = document.createElementNS('http://www.w3.org/2000/svg', tag); for (const [key, value] of Object.entries(attrs)) node.setAttribute(key, value); if (text) node.textContent = text; return node; }
function topology(clients) {
  const signature = JSON.stringify(clients); if (signature === lastClients) return; lastClients = signature;
  const svg = $('topology'); packetAnimation?.pause(); svg.replaceChildren();
  const shown = clients.slice(0, 8);
  shown.forEach((name, index) => {
    const angle = -Math.PI / 2 + index * 2 * Math.PI / Math.max(shown.length, 3); const x = 330 + Math.cos(angle) * 220, y = 150 + Math.sin(angle) * 106;
    svg.append(svgNode('line', { x1: 330, y1: 150, x2: x, y2: y, stroke: '#2f536d', 'stroke-width': 1.3 }));
    svg.append(svgNode('line', { x1: 330, y1: 150, x2: x, y2: y, stroke: '#76c4ff', 'stroke-width': 2, 'stroke-dasharray': '6 45', class: 'packet' }));
    svg.append(svgNode('rect', { x: x - 48, y: y - 19, width: 96, height: 38, rx: 5, fill: '#152331', stroke: '#345673' }));
    svg.append(svgNode('text', { x, y: y + 5, 'text-anchor': 'middle', fill: '#c5e3f7' }, name));
  });
  svg.append(svgNode('rect', { x: 272, y: 116, width: 116, height: 68, rx: 7, fill: '#1b3145', stroke: '#72acdb' }));
  svg.append(svgNode('text', { x: 330, y: 145, 'text-anchor': 'middle', fill: '#e4f2ff' }, 'CYPHER'));
  svg.append(svgNode('text', { x: 330, y: 167, 'text-anchor': 'middle', fill: '#85a6c2', 'font-size': 10 }, 'JAVA TCP SERVER'));
  if (clients.length > 8) svg.append(svgNode('text', { x: 20, y: 287, fill: '#88a2b8' }, `+ ${clients.length - 8} additional clients`));
  if (!reduced && shown.length) packetAnimation = animate(svg.querySelectorAll('.packet'), { strokeDashoffset: [102, 0], duration: 3600, loop: true, ease: 'linear' });
}
function addMessage(message, received) {
  const container = $('conversation'); container.querySelector('.empty')?.remove();
  const box = element('article', undefined, `message${received ? ' received' : ''}`);
  box.append(element('div', `${message.from} → ${message.to} · ${new Date(message.at).toLocaleTimeString()}`, 'message-meta'), element('p', message.text), element('small', received ? 'Decrypted and authenticated · AES-256-GCM' : 'Server acknowledgment · accepted into recipient inbox'));
  container.append(box); while (container.children.length > 100) container.firstElementChild.remove(); container.scrollTop = container.scrollHeight;
}
async function poll() {
  if (polling) return; polling = true; clearTimeout(timer);
  try {
    const state = await api('state'); currentUser = state.name; $('auth').hidden = true; $('workspace').hidden = false; $('logout').hidden = false;
    $('connection').textContent = `${state.name} / connected`; $('connection').className = 'badge connected';
    $('server-status').textContent = state.stats.online ? 'Online' : 'Offline'; $('client-count').textContent = state.stats.activeClients;
    $('message-count').textContent = state.stats.messages; $('error-count').textContent = state.stats.errors; $('tcp-port').textContent = `TCP / ${state.stats.tcpPort}`;
    const recipient = $('recipient'), previous = recipient.value;
    recipient.replaceChildren(new Option('Select a connected client', ''));
    for (const name of state.stats.clients) recipient.add(new Option(name === currentUser ? `${name} (self test)` : name, name));
    if (state.stats.clients.includes(previous)) recipient.value = previous;
    topology(state.stats.clients); eventsInto('recent-events', state.events.slice(0, 5)); eventsInto('all-events', state.events);
    for (const message of state.messages) addMessage(message, true);
  } catch (error) { if (error.status === 401) { signedOut(); } else if (currentUser) notice(error.message, true); }
  finally { polling = false; if (currentUser) timer = setTimeout(poll, 2000); }
}
$('send-form').addEventListener('submit', async event => {
  event.preventDefault(); const button = event.target.querySelector('button'); button.disabled = true;
  try { const data = Object.fromEntries(new FormData(event.target)); const result = await api('send', data); addMessage({ ...data, from: currentUser, at: result.at }, false); event.target.elements.text.value = ''; notice('Message encrypted and accepted into the recipient inbox.'); await poll(); }
  catch (error) { notice(error.message, true); } finally { button.disabled = false; }
});
$('clear-messages').addEventListener('click', () => { $('conversation').replaceChildren(element('p', 'No messages in this browser session.', 'empty')); });
$('lab-form').addEventListener('submit', async event => {
  event.preventDefault(); const button = event.target.querySelector('button'); button.disabled = true;
  try { const result = await api('lab', Object.fromEntries(new FormData(event.target))); $('lab-nonce').textContent = result.nonce; $('lab-ciphertext').textContent = result.ciphertext; $('lab-recovered').textContent = result.recovered; $('lab-tamper').textContent = result.tamperRejected ? 'PASS / modified ciphertext rejected' : 'FAIL / authentication check'; $('lab-tamper').className = 'badge connected'; if (!reduced) motion($('lab-result'), { opacity: [.4, 1] }, { duration: .35 }); }
  catch (error) { notice(error.message, true); } finally { button.disabled = false; }
});
poll();
