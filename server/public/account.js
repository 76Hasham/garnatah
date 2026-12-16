const $ = (id) => document.getElementById(id);
let acc = null;

async function api(url, opts = {}) {
  const init = { method: opts.method || 'GET', headers: { 'X-Drive': '1' } };
  if (opts.body !== undefined) { init.headers['Content-Type'] = 'application/json'; init.body = JSON.stringify(opts.body); }
  const r = await fetch(url, init);
  if (r.status === 401 && !opts.allow401) { location.href = '/'; throw new Error('Not logged in'); }
  const data = await r.json().catch(() => ({}));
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
function toast(msg) {
  document.querySelectorAll('.toast').forEach((t) => t.remove());
  const t = el('div', { class: 'toast' }, msg); document.body.append(t); setTimeout(() => t.remove(), 3200);
}
const when = (t) => {
  if (!t) return '—';
  const m = Math.round((Date.now() - t) / 60000);
  if (m < 2) return 'just now'; if (m < 60) return m + ' min ago';
  const h = Math.round(m / 60); if (h < 24) return h + ' h ago';
  return new Date(t).toLocaleString(undefined, { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' });
};
// Modal with a password (+ optional 2FA code) prompt. Resolves with { password, code|recovery } or null.
function askCredentials(title, text, { needCode = false, confirmLabel = 'Continue', danger = false } = {}) {
  return new Promise((resolve) => {
    const m = $('modal'); m.classList.remove('hidden');
    const pw = el('input', { type: 'password', placeholder: 'Your password', autocomplete: 'current-password' });
    const code = el('input', { inputmode: 'numeric', placeholder: 'Authenticator code or recovery code', autocomplete: 'one-time-code' });
    const close = (v) => { m.classList.add('hidden'); m.replaceChildren(); resolve(v); };
    const form = el('form', { class: 'picker stack' },
      el('h3', {}, title), text ? el('p', { class: 'muted' }, text) : null,
      el('label', {}, 'Password', pw),
      needCode ? el('label', {}, 'Two-factor code', code) : null,
      el('div', { class: 'picker-foot' }, el('span', { style: 'flex:1' }),
        el('button', { type: 'button', onclick: () => close(null) }, 'Cancel'),
        el('button', { class: danger ? 'primary danger-bg' : 'primary', type: 'submit' }, confirmLabel)));
    form.onsubmit = (e) => {
      e.preventDefault();
      const c = code.value.trim();
      const extra = !needCode ? {} : /^(\d{6}|\d{8})$/.test(c.replace(/\s/g, '')) ? { code: c } : { recovery: c };
      close({ password: pw.value, ...extra });
    };
    m.replaceChildren(form); m.onclick = (e) => { if (e.target === m) close(null); };
    pw.focus();
  });
}

async function load() {
  acc = await api('/api/account');
  $('who').textContent = `Signed in as ${acc.email}${acc.admin ? ' (admin)' : ''} · member since ${new Date(acc.created_at).toLocaleDateString()}`;
  render2fa(); renderSessions(); renderEvents();
}

// ---------- password ----------
$('pwForm').onsubmit = async (e) => {
  e.preventDefault(); $('pwErr').textContent = '';
  if ($('pwNext').value !== $('pwNext2').value) { $('pwErr').textContent = 'The new passwords don’t match'; return; }
  try {
    const r = await api('/api/account/password', { method: 'POST', body: { current: $('pwCurrent').value, next: $('pwNext').value } });
    $('pwForm').reset();
    toast(r.signedOut ? `Password changed · signed out ${r.signedOut} other device(s)` : 'Password changed');
    load();
  } catch (err) { $('pwErr').textContent = err.message; }
};

// ---------- 2FA ----------
function render2fa() {
  const box = $('sec2fa');
  if (acc.twofa) {
    box.replaceChildren(
      el('div', { class: 'admin-head' }, el('h2', {}, 'Two-factor sign-in'), el('span', { class: 'pill on' }, 'ON')),
      el('p', {}, `Signing in needs your password and a ${acc.digits}-digit code from your authenticator app.`),
      el('p', { class: acc.recoveryLeft <= 3 ? 'warn-text' : 'muted' }, `${acc.recoveryLeft} of 10 recovery codes left.${acc.recoveryLeft <= 3 ? ' Make new ones soon.' : ''}`),
      el('div', { class: 'row-btns' },
        el('button', { onclick: newCodes }, 'Make new recovery codes'),
        el('button', { class: 'danger', onclick: disable2fa }, 'Turn off')));
  } else {
    box.replaceChildren(
      el('div', { class: 'admin-head' }, el('h2', {}, 'Two-factor sign-in'), el('span', { class: 'pill' }, 'OFF')),
      el('p', {}, 'Protect your drive even if someone learns your password: signing in will also need a code from an authenticator app on your phone — e.g. Aegis (open source, on F-Droid), Ente Auth, 2FAS or Proton Pass.'),
      el('button', { class: 'primary', onclick: start2fa }, 'Turn on two-factor sign-in'));
  }
}

function start2fa() {
  // Step 0: choose code length (6 is the usual; 8 is harder to guess).
  const box = $('sec2fa');
  const pick = (n, label, hint) => el('label', { class: 'choice' },
    el('input', { type: 'radio', name: 'digits', value: String(n), ...(n === 6 ? { checked: '' } : {}) }),
    el('span', {}, el('b', {}, label), el('span', { class: 'muted' }, ' — ' + hint)));
  const form = el('form', { class: 'stack' },
    el('h2', {}, 'Set up two-factor sign-in'),
    el('p', {}, 'How long should the codes be?'),
    pick(6, '6 digits', 'standard, works with every authenticator app'),
    pick(8, '8 digits', 'harder to guess; works in Aegis and most modern authenticator apps'),
    el('div', { class: 'row-btns' }, el('button', { class: 'primary', type: 'submit' }, 'Continue'), el('button', { type: 'button', onclick: () => render2fa() }, 'Cancel')));
  form.onsubmit = (e) => { e.preventDefault(); setup2fa(Number(form.querySelector('input[name=digits]:checked').value)); };
  box.replaceChildren(form);
}

async function setup2fa(digits) {
  const cred = await askCredentials('Turn on two-factor sign-in', 'Confirm your password to continue.');
  if (!cred) return;
  let setup;
  try { setup = await api('/api/2fa/setup', { method: 'POST', body: { ...cred, digits } }); } catch (e) { return toast(e.message); }
  const n = setup.digits || 6;
  const box = $('sec2fa');
  const code = el('input', { inputmode: 'numeric', maxlength: String(n), placeholder: n === 8 ? '12345678' : '123456', class: 'code-input', autocomplete: 'one-time-code' });
  const err = el('div', { class: 'err' });
  const form = el('form', { class: 'stack' },
    el('label', {}, `Enter the ${n}-digit code the app shows`, code),
    el('div', { class: 'row-btns' }, el('button', { class: 'primary', type: 'submit' }, 'Confirm and turn on'), el('button', { type: 'button', onclick: () => render2fa() }, 'Cancel')), err);
  form.onsubmit = async (e) => {
    e.preventDefault(); err.textContent = '';
    try {
      const r = await api('/api/2fa/enable', { method: 'POST', body: { code: code.value } });
      acc.twofa = true; acc.recoveryLeft = 10;
      showCodes(r.recoveryCodes, true);
    } catch (e2) { err.textContent = e2.message; code.value = ''; }
  };
  box.replaceChildren(
    el('h2', {}, 'Set up two-factor sign-in'),
    el('ol', { class: 'steps' },
      el('li', {}, 'Install an authenticator app on your phone — we suggest Aegis (free, open source, on F-Droid). Ente Auth, 2FAS and Proton Pass work too.'),
      el('li', {}, 'In the app tap ', el('b', {}, '+'), ' and scan this QR code:',
        el('div', { class: 'qr' }, el('img', { src: setup.qr, alt: 'QR code', width: '200', height: '200' })),
        el('div', { class: 'muted' }, 'Can’t scan? Enter this key manually: ', el('code', { class: 'secret' }, setup.secret), n === 8 ? ' (set Digits to 8, Period 30, SHA1)' : '')),
      el('li', {}, form)));
  code.focus();
}

function showCodes(codes, first) {
  const text = `Garnatah recovery codes for ${acc.email}\nEach code can be used once if you lose your phone.\n\n${codes.join('\n')}\n`;
  const box = $('sec2fa');
  box.replaceChildren(
    el('h2', { class: 'with-ico' }, first ? icon('shield') : null, first ? 'Two-factor sign-in is on' : 'New recovery codes'),
    el('p', {}, el('b', {}, 'Save these recovery codes now'), ' — they’re shown only once. Each one lets you sign in once if you lose your phone. Old codes no longer work.'),
    el('div', { class: 'codes' }, ...codes.map((c) => el('code', {}, c))),
    el('div', { class: 'row-btns' },
      el('button', { onclick: () => { const a = el('a', { href: URL.createObjectURL(new Blob([text], { type: 'text/plain' })), download: 'garnatah-recovery-codes.txt' }); a.click(); } }, 'Download .txt'),
      el('button', { onclick: async () => { try { await navigator.clipboard.writeText(text); toast('Copied'); } catch { toast('Copy failed — download instead'); } } }, 'Copy'),
      el('button', { class: 'primary', onclick: () => load() }, 'I’ve saved them')));
}

async function newCodes() {
  const cred = await askCredentials('Make new recovery codes', 'Your old recovery codes will stop working.');
  if (!cred) return;
  try { const r = await api('/api/2fa/recovery', { method: 'POST', body: cred }); showCodes(r.recoveryCodes, false); } catch (e) { toast(e.message); }
}
async function disable2fa() {
  const cred = await askCredentials('Turn off two-factor sign-in', 'Your account will be protected by your password only.', { needCode: true, confirmLabel: 'Turn off', danger: true });
  if (!cred) return;
  try { await api('/api/2fa/disable', { method: 'POST', body: cred }); toast('Two-factor sign-in turned off'); load(); } catch (e) { toast(e.message); }
}

// ---------- sessions ----------
function renderSessions() {
  const t = $('sessions'); t.replaceChildren();
  for (const s of acc.sessions) {
    t.append(el('tr', {},
      el('td', {}, el('div', { class: 'u-email with-ico' }, icon(/Android|iPhone|Garnatah app/.test(s.device) ? 'phone' : 'laptop'), s.device), s.current ? el('span', { class: 'badge you' }, 'this device') : null),
      el('td', { class: 'muted' }, s.ip || ''),
      el('td', { class: 'muted hide-sm' }, 'Signed in ' + when(s.created_at)),
      el('td', { class: 'muted' }, 'Active ' + when(s.last_seen)),
      el('td', { class: 'actions' }, el('button', { onclick: () => revoke(s) }, s.current ? 'Sign out' : 'Sign out'))));
  }
  $('revokeOthers').disabled = acc.sessions.length <= 1;
}
async function revoke(s) {
  try {
    const r = await api(`/api/account/sessions/${s.id}`, { method: 'DELETE', allow401: true });
    if (r.current) { location.href = '/'; return; }
    toast('Device signed out'); load();
  } catch (e) { toast(e.message); }
}
$('revokeOthers').onclick = async () => {
  try { const r = await api('/api/account/sessions/revoke-others', { method: 'POST' }); toast(`Signed out ${r.count} other device(s)`); load(); } catch (e) { toast(e.message); }
};

// ---------- events ----------
function renderEvents() {
  const t = $('events'); t.replaceChildren();
  if (!acc.events.length) t.append(el('tr', {}, el('td', { class: 'muted' }, 'Nothing yet.')));
  for (const e of acc.events) {
    t.append(el('tr', { class: /failed|locked/.test(e.type) ? 'ev-bad' : null },
      el('td', {}, eventLabel(e.type), e.detail ? el('div', { class: 'muted' }, e.detail) : null),
      el('td', { class: 'muted hide-sm' }, e.device || ''),
      el('td', { class: 'muted' }, e.ip || ''),
      el('td', { class: 'muted num' }, when(e.created_at))));
  }
}

// ---------- delete account ----------
$('deleteAcc').onclick = async () => {
  const cred = await askCredentials('Delete your account?', `This permanently deletes ${acc.email} and all your files. There’s no undo.`, { needCode: acc.twofa, confirmLabel: 'Delete everything', danger: true });
  if (!cred) return;
  if (!confirm('Last check: delete your account and all files forever?')) return;
  try { await api('/api/account/delete', { method: 'POST', body: cred }); alert('Your account has been deleted.'); location.href = '/'; } catch (e) { toast(e.message); }
};

load().catch((e) => toast(e.message));
