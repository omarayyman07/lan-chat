// Everything the page knows.
// outbox = messages sent but not confirmed by the server yet (also saved in localStorage)
// lastId = highest message id we have, used for SYNC after a reconnect
const state = {
  protocol: Protocols.json,
  ws: null,
  live: false,
  login: null,
  me: null,
  users: [],
  online: [],
  groups: {},
  chats: {},
  outbox: [],
  lastId: 0,
  openChat: null,
  rtt: null,
  lastPong: 0,
};

const $ = (id) => document.getElementById(id);

// open the WebSocket to the same laptop that served this page, with the chosen protocol
function connect() {
  state.ws = new WebSocket('ws://' + location.host + '/ws?proto=' + state.protocol.name);
  state.lastPong = Date.now();
  state.ws.onopen = () => send('AUTH', state.login);
  state.ws.onmessage = (event) => handlePacket(state.protocol.decode(event.data));
  state.ws.onclose = () => disconnected();
}

// connection lost: show offline and try again in 2 seconds
function disconnected() {
  if (state.ws) {
    state.ws.onclose = null;
    state.ws.close();
  }
  state.ws = null;
  state.live = false;
  render();
  if (state.login) setTimeout(() => { if (!state.ws) connect(); }, 2000);
}

function send(type, fields = {}) {
  if (!state.ws || state.ws.readyState !== WebSocket.OPEN) return;
  const textFields = {};
  for (const name in fields) textFields[name] = String(fields[name]);
  state.ws.send(state.protocol.encode(type, textFields));
}

// heartbeat: PING every 3 s; if no PONG for 9 s the connection is dead, so reconnect
setInterval(() => {
  if (!state.ws) return;
  if (Date.now() - state.lastPong > 9000) return disconnected();
  send('PING', { t: Date.now(), rtt: state.rtt ?? -1 });
}, 3000);

// reconnect right away when the phone gets its network back
window.addEventListener('online', () => { if (state.login && !state.ws) connect(); });

// handles every packet the server sends
function handlePacket({ type, fields }) {
  if (type === 'AUTH_OK') {
    state.me = fields.user;
    state.login = { mode: 'token', token: fields.token };
    localStorage.setItem('session', JSON.stringify({ token: fields.token, protocol: state.protocol.name }));
    state.outbox = JSON.parse(localStorage.getItem('outbox-' + state.me) || '[]');
    $('login').hidden = true;
    $('app').hidden = false;
    // ask for everything we missed while offline
    send('SYNC', { after: state.lastId });
  } else if (type === 'USERS') {
    state.users = splitList(fields.all);
    state.online = splitList(fields.online);
  } else if (type === 'GROUP') {
    state.groups['g:' + fields.id] = { name: fields.name, members: splitList(fields.members) };
  } else if (type === 'MSG' || type === 'ACK') {
    // ACK = the server saved our message, so it can leave the outbox
    if (type === 'ACK') removeFromOutbox(fields.cid);
    saveMessage(fields);
  } else if (type === 'SYNC_DONE') {
    state.live = true;
    // re-send anything that was never confirmed (the server ignores duplicates by cid)
    for (const m of state.outbox) send('SEND', m);
  } else if (type === 'PONG') {
    state.lastPong = Date.now();
    state.rtt = Date.now() - Number(fields.t);
    return renderStatus();
  } else if (type === 'ERROR') {
    if (fields.code === 'auth_failed') return showLogin(fields.msg);
    alert(fields.msg);
  }
  render();
}

// stored by id, so getting the same message twice just overwrites it
function saveMessage(f) {
  if (!state.chats[f.chat]) state.chats[f.chat] = {};
  state.chats[f.chat][f.id] = { id: Number(f.id), from: f.from, text: f.text, time: Number(f.time) };
  state.lastId = Math.max(state.lastId, Number(f.id));
}

// new message: random cid, into the outbox first, then send if we are online
function sendMessage(text) {
  const message = { chat: state.openChat, cid: randomId(), text };
  state.outbox.push(message);
  saveOutbox();
  if (state.live) send('SEND', message);
  render();
}

function removeFromOutbox(cid) {
  state.outbox = state.outbox.filter((m) => m.cid !== cid);
  saveOutbox();
}

function saveOutbox() {
  localStorage.setItem('outbox-' + state.me, JSON.stringify(state.outbox));
}

function randomId() {
  return Array.from(crypto.getRandomValues(new Uint8Array(8)), (b) => b.toString(16).padStart(2, '0')).join('');
}

function render() {
  if (!state.me) return;
  $('me').textContent = state.me;
  renderStatus();
  renderChatList();
  renderMessages();
}

function renderStatus() {
  $('status').textContent = state.live
    ? 'Online, ' + state.protocol.name.toUpperCase() + ', ' + (state.rtt ?? '...') + ' ms'
    : 'Offline, reconnecting...';
}

function renderChatList() {
  const list = $('chats');
  list.innerHTML = '';
  for (const [chatId, group] of Object.entries(state.groups)) {
    addChatButton(list, chatId, group.name, 'group');
  }
  for (const user of state.users) {
    if (user === state.me) continue;
    addChatButton(list, directChatId(state.me, user), user, state.online.includes(user) ? 'online' : '');
  }
}

function addChatButton(list, chatId, label, className) {
  const button = document.createElement('button');
  button.textContent = label;
  button.className = className + (chatId === state.openChat ? ' selected' : '');
  button.onclick = () => {
    state.openChat = chatId;
    document.body.classList.add('chat-open');
    render();
  };
  const item = document.createElement('li');
  item.append(button);
  list.append(item);
}

// confirmed messages first (sorted by id), then the outbox ones marked "sending..."
function renderMessages() {
  const box = $('messages');
  box.innerHTML = '';
  const chatId = state.openChat;
  $('chat-title').textContent = chatId ? chatName(chatId) : 'Choose a chat';
  if (!chatId) return;

  const isGroup = chatId.startsWith('g:');
  const received = Object.values(state.chats[chatId] || {}).sort((a, b) => a.id - b.id);
  for (const m of received) {
    addBubble(box, m.from, m.text, formatTime(m.time) + (m.from === state.me ? ' ✓' : ''), isGroup);
  }
  for (const m of state.outbox.filter((m) => m.chat === chatId)) {
    addBubble(box, state.me, m.text, 'sending...', isGroup);
  }
  box.scrollTop = box.scrollHeight;
}

function addBubble(box, from, text, info, isGroup) {
  const bubble = document.createElement('div');
  bubble.className = from === state.me ? 'bubble mine' : 'bubble';
  if (isGroup && from !== state.me) bubble.append(smallText(from, 'sender'));
  bubble.append(text);
  bubble.append(smallText(info, 'info'));
  box.append(bubble);
}

function smallText(text, className) {
  const div = document.createElement('div');
  div.className = className;
  div.textContent = text;
  return div;
}

// both sides sort the two names, so they build the same chat id
function directChatId(a, b) {
  return 'd:' + [a, b].sort().join(':');
}

function chatName(chatId) {
  if (chatId.startsWith('g:')) return state.groups[chatId].name;
  return chatId.split(':').slice(1).find((user) => user !== state.me);
}

function splitList(text) {
  return text ? text.split(',') : [];
}

function formatTime(time) {
  return new Date(time).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
}

function showLogin(error) {
  localStorage.removeItem('session');
  state.login = null;
  state.me = null;
  if (state.ws) state.ws.close();
  $('app').hidden = true;
  $('login').hidden = false;
  $('login-error').textContent = error;
}

// the clicked button decides the mode: "login" or "register"
$('login').onsubmit = (event) => {
  event.preventDefault();
  state.protocol = Protocols[$('protocol').value];
  state.login = {
    mode: event.submitter.value,
    user: $('username').value.trim().toLowerCase(),
    pass: $('password').value,
  };
  $('login-error').textContent = 'Connecting...';
  connect();
};

$('composer').onsubmit = (event) => {
  event.preventDefault();
  const text = $('text').value.trim();
  if (text && state.openChat) sendMessage(text);
  $('text').value = '';
};

$('back').onclick = () => {
  state.openChat = null;
  document.body.classList.remove('chat-open');
  render();
};

$('logout').onclick = () => {
  localStorage.removeItem('session');
  location.reload();
};

$('new-group').ontoggle = () => {
  const box = $('group-members');
  box.innerHTML = '';
  for (const user of state.users) {
    if (user === state.me) continue;
    const checkbox = document.createElement('input');
    checkbox.type = 'checkbox';
    checkbox.value = user;
    const label = document.createElement('label');
    label.append(checkbox, ' ' + user);
    box.append(label);
  }
};

$('group-form').onsubmit = (event) => {
  event.preventDefault();
  const members = [...$('group-members').querySelectorAll('input:checked')].map((c) => c.value);
  send('CREATE_GROUP', { name: $('group-name').value, members: members.join(',') });
  $('group-name').value = '';
  $('new-group').open = false;
};

// logged in before? reconnect with the saved token instead of the password
const saved = JSON.parse(localStorage.getItem('session') || 'null');
if (saved) {
  state.protocol = Protocols[saved.protocol];
  state.login = { mode: 'token', token: saved.token };
  connect();
}
