const $ = (id) => document.getElementById(id);
let users = [], me = null;

async function api(url, opts = {}) {
  const init = { method: opts.method || 'GET', headers: { 'X-Drive': '1' } };
  if (opts.body !== undefined) { init.headers['Content-Type'] = 'application/json'; init.body = JSON.stringify(opts.body); }
  const r = await fetch(url, init);
  if (r.status === 401) { location.href = '/'; throw new Error('Not logged in'); }
  const data = await r.json().catch(() => ({}));
  if (r.status === 403) {
    if (/two-factor/i.test(data.error || '')) {   // admin without 2FA: say so instead of bouncing
      document.querySelector('main.admin').replaceChildren(el('section', { class: 'admin-box clip-off' },
        el('h2', {}, 'Turn on two-factor sign-in first'),
        el('p', { class: 'muted' }, 'For safety, the admin panel only opens for admins who have two-factor sign-in (Aegis) turned on.'),
        el('p', {}, el('a', { href: '/account', class: 'btn primary' }, 'Go to Account & security'))));
    } else location.href = '/drive';
    throw new Error(data.error || 'Admins only');
  }
  if (!r.ok) throw new Error(data.error || 'Request failed');
  return data;
}
function el(tag, attrs = {}, ...kids) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v === undefined || v === null || v === false) continue;
    if (k.startsWith('on')) e[k] = v; else if (k === 'style') e.style.cssText = v; else e.setAttribute(k, v === true ? '' : v);
  }
  for (const k of kids) if (k !== null && k !== undefined) e.append(k);
  return e;
}
function size(n) {
  if (n == null) return '—';
  if (n < 1024) return n + ' B';
  const u = ['KB', 'MB', 'GB', 'TB']; let i = -1;
  do { n /= 1024; i++; } while (n >= 1024 && i < u.length - 1);
  return n.toFixed(n < 10 ? 1 : 0) + ' ' + u[i];
}
const date = (t) => (t ? new Date(t).toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' }) : 'never');
const ago = (t) => {
  if (!t) return 'never';
  const m = Math.round((Date.now() - t) / 60000);
  if (m < 2) return 'just now'; if (m < 60) return m + ' min ago';
  const h = Math.round(m / 60); if (h < 48) return h + ' h ago';
  return date(t);
};
function toast(msg) {
  const t = el('div', { class: 'toast' }, msg);
  document.body.append(t); setTimeout(() => t.remove(), 2800);
}
function bar(frac, warn) {
  const pct = Math.max(0, Math.min(100, frac * 100));
  return el('div', { class: 'bar' + (warn ? ' warn' : '') }, el('div', { style: `width:${pct}%` }));
}

async function loadOverview() {
  const o = await api('/api/admin/overview');
  const cards = $('cards'); cards.replaceChildren();
  const card = (title, big, sub, extra) => cards.append(el('div', { class: 'card-stat' }, el('div', { class: 'cs-title' }, title), el('div', { class: 'cs-big' }, big), sub ? el('div', { class: 'cs-sub' }, sub) : null, extra || null));

  if (o.disk) {
    const used = o.disk.total - o.disk.free;
    card('Phone storage', `${size(o.disk.free)} free`, `${size(used)} used of ${size(o.disk.total)}`, bar(used / o.disk.total, o.disk.free < 5 * 1024 ** 3));
  }
  card('Stored by users', size(o.stored), `${o.files} files · ${size(o.trash)} in Trash`);
  card('Users', String(o.users), `New accounts get ${size(o.defaultQuota)}`);
  card('Server', `Up ${uptime(o.uptime)}`, `Node ${o.node} · thumbnails ${size(o.thumbs)}${o.partial ? ' · unfinished uploads ' + size(o.partial) : ''}`);

  const warn = $('warn');
  const msgs = [];
  if (o.disk && o.disk.free < 5 * 1024 ** 3) msgs.push(`Low storage: the phone has only ${size(o.disk.free)} free. Uploads will fail when it runs out — free up space or add a microSD card.`);
  if (o.disk && o.quotaAllocated - o.stored > o.disk.free) msgs.push(`Note: quotas promise ${size(o.quotaAllocated)} in total, more than the phone can hold (${size(o.disk.free + o.stored)}). Fine while users don’t fill up, but keep an eye on it.`);
  warn.replaceChildren(...msgs.map((m) => el('div', {}, m)));
  warn.classList.toggle('hidden', !msgs.length);

  const s = $('settings'); s.replaceChildren(
    el('h2', {}, 'Settings'),
    el('div', { class: 'settings-grid' },
      el('div', {}, 'Public address'), el('div', {}, o.publicUrl ? el('a', { href: o.publicUrl, target: '_blank', rel: 'noopener' }, o.publicUrl) : '—'),
      el('div', {}, 'New sign-ups'), el('div', {}, o.signupOpen ? 'Open' : 'Closed'),
      el('div', {}, 'Email confirmation'), el('div', {}, o.requireVerify ? 'Required' : 'Off'),
      el('div', {}, 'Email sending'), el('div', {}, o.mailConfigured ? 'Configured' : 'Not configured (links appear in the server log)'),
    ),
    el('p', { class: 'muted' }, 'To change these, edit ~/phonedrive/.env on the phone (or use the commands in SETUP.md) and restart with: pm2 restart phonedrive --update-env'),
  );
}
const uptime = (s) => { const d = Math.floor(s / 86400), h = Math.floor((s % 86400) / 3600), m = Math.floor((s % 3600) / 60); return d ? `${d}d ${h}h` : h ? `${h}h ${m}m` : `${m}m`; };

async function loadUsers() {
  const r = await api('/api/admin/users');
  users = r.users; me = r.me;
  renderUsers();
}

function renderUsers() {
  const q = $('filter').value.trim().toLowerCase();
  const rows = $('users'); rows.replaceChildren();
  for (const u of users.filter((x) => !q || x.email.includes(q))) {
    const badges = el('div', { class: 'badges' },
      u.id === me ? el('span', { class: 'badge you' }, 'you') : null,
      u.admin ? el('span', { class: 'badge admin' }, 'admin') : null,
      u.disabled ? el('span', { class: 'badge off' }, 'disabled') : null,
      !u.verified ? el('span', { class: 'badge unv' }, 'email not confirmed') : null,
      u.twofa ? el('span', { class: 'badge tfa' }, '2FA') : null,
      u.admin || u.clip ? el('span', { class: 'badge clipb' }, 'clipboard') : null,
      u.locked ? el('span', { class: 'badge off' }, 'locked') : null);
    const frac = u.quota ? u.used / u.quota : 0;
    rows.append(el('tr', { class: u.disabled ? 'disabled' : null },
      el('td', {}, el('div', { class: 'u-email' }, u.email), badges),
      el('td', { class: 'u-store' }, el('div', {}, `${size(u.used)} of ${size(u.quota)}`), bar(frac, frac > 0.9)),
      el('td', { class: 'num' }, String(u.files)),
      el('td', { class: 'hide-sm' }, date(u.created_at)),
      el('td', { class: 'hide-sm' }, ago(u.last_login)),
      el('td', { class: 'actions' }, el('button', { class: 'more', onclick: (e) => { e.stopPropagation(); openMenu(e.currentTarget, userActions(u)); } }, '⋯'))));
  }
}

function userActions(u) {
  const self = u.id === me;
  const patch = async (body, msg) => { try { await api(`/api/admin/users/${u.id}`, { method: 'PATCH', body }); toast(msg); } catch (e) { toast(e.message); } refreshAll(); };
  return [
    { label: 'Change storage quota…', fn: () => {
      const v = prompt(`Storage quota for ${u.email} in GB:`, (u.quota / 1024 ** 3).toFixed(2).replace(/\.?0+$/, ''));
      if (v === null) return; const n = Number(v);
      if (!(n >= 0)) return toast('Enter a number of GB, e.g. 10');
      patch({ quotaGb: n }, `Quota set to ${n} GB`);
    } },
    !u.verified ? { label: 'Mark email as confirmed', fn: () => patch({ verified: true }, 'Email marked as confirmed') } : null,
    self ? null : { label: u.admin ? 'Remove admin rights' : 'Make admin', fn: () => {
      if (!u.admin && !confirm(`Give ${u.email} full admin rights (see all users, change quotas, delete accounts)?`)) return;
      patch({ admin: !u.admin }, u.admin ? 'Admin rights removed' : 'Now an admin');
    } },
    u.admin ? null : { label: u.clip ? 'Turn off clipboard' : 'Turn on clipboard', fn: () => {
      if (u.clip && !confirm(`Turn off the clipboard for ${u.email}? Their clipboard history is deleted too.`)) return;
      patch({ clip: !u.clip }, u.clip ? 'Clipboard turned off' : 'Clipboard turned on');
    } },
    u.locked ? { label: 'Unlock (too many wrong passwords)', fn: () => patch({ unlock: true }, 'Account unlocked') } : null,
    u.twofa && !self ? { label: 'Reset two-factor sign-in…', fn: () => {
      if (!confirm(`Turn off 2FA for ${u.email}? Only do this if you’ve confirmed it’s really them (e.g. they lost their phone and recovery codes).`)) return;
      patch({ reset2fa: true }, '2FA turned off for this user');
    } } : null,
    { label: 'Sign out everywhere', fn: async () => { try { await api(`/api/admin/users/${u.id}/logout`, { method: 'POST' }); toast('Signed out of all devices'); } catch (e) { toast(e.message); } } },
    self ? null : '-',
    self ? null : { label: u.disabled ? 'Enable account' : 'Disable account', danger: !u.disabled, fn: () => {
      if (!u.disabled && !confirm(`Disable ${u.email}? They’ll be signed out and can’t sign in until you enable the account again. Their files are kept.`)) return;
      patch({ disabled: !u.disabled }, u.disabled ? 'Account enabled' : 'Account disabled');
    } },
    self ? null : { label: 'Delete account and all files…', danger: true, fn: async () => {
      const typed = prompt(`This permanently deletes ${u.email} and all ${u.files} of their files (${size(u.used)}).\n\nType the email address to confirm:`);
      if (typed === null) return;
      if (typed.trim().toLowerCase() !== u.email) return toast('Email didn’t match — nothing was deleted');
      try { const r = await api(`/api/admin/users/${u.id}`, { method: 'DELETE' }); toast(`Deleted ${u.email} and ${r.files} files`); } catch (e) { toast(e.message); }
      refreshAll();
    } },
  ].filter(Boolean);
}

function openMenu(btn, actions) {
  closeMenus();
  const menu = el('div', { class: 'menu' });
  for (const a of actions) {
    if (a === '-') { menu.append(el('hr')); continue; }
    menu.append(el('button', { class: a.danger ? 'danger-text' : null, onclick: (ev) => { ev.stopPropagation(); closeMenus(); a.fn(); } }, a.label));
  }
  document.body.append(menu);
  const r = btn.getBoundingClientRect();
  menu.style.left = Math.max(8, Math.min(innerWidth - menu.offsetWidth - 8, r.right - menu.offsetWidth)) + 'px';
  menu.style.top = (r.bottom + menu.offsetHeight + 8 > innerHeight ? Math.max(8, r.top - menu.offsetHeight - 4) : r.bottom + 4) + 'px';
}
const closeMenus = () => document.querySelectorAll('.menu').forEach((m) => m.remove());
document.addEventListener('click', closeMenus);
addEventListener('scroll', closeMenus, true);

// ---------- security log ----------
let events = [];
async function loadEvents() { events = (await api('/api/admin/events?limit=200')).events; renderEvents(); }
function renderEvents() {
  const f = $('evFilter').value;
  const t = $('events'); t.replaceChildren();
  const list = events.filter((e) => f === 'all' || (f === 'bad' && /failed|locked/.test(e.type)) || (f === 'login' && e.type === 'login') || (f === 'admin' && e.type.startsWith('admin_'))).slice(0, 100);
  if (!list.length) t.append(el('tr', {}, el('td', { class: 'muted' }, 'Nothing here.')));
  for (const e of list) {
    t.append(el('tr', { class: /failed|locked/.test(e.type) ? 'ev-bad' : null },
      el('td', {}, el('div', {}, eventLabel(e.type)), el('div', { class: 'muted' }, e.email || '—', e.detail ? ' · ' + e.detail : '')),
      el('td', { class: 'muted hide-sm' }, e.device || ''),
      el('td', { class: 'muted' }, e.ip || ''),
      el('td', { class: 'muted num' }, ago(e.created_at))));
  }
}
$('evFilter').onchange = renderEvents;

$('filter').oninput = renderUsers;
const refreshAll = () => Promise.all([loadOverview(), loadUsers(), loadEvents()]).catch((e) => toast(e.message));
refreshAll();
setInterval(loadOverview, 30000);
