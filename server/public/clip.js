// Shared clipboard: send text between your own devices (PC <-> phone). Refreshes every few seconds.
const $ = (id) => document.getElementById(id);
async function api(url, opts = {}) {
  const init = { method: opts.method || 'GET', headers: { 'X-Drive': '1' } };
  if (opts.body !== undefined) { init.headers['Content-Type'] = 'application/json'; init.body = JSON.stringify(opts.body); }
  const r = await fetch(url, init);
  if (r.status === 401) { location.href = '/'; throw new Error('Not logged in'); }
  const data = await r.json().catch(() => ({}));
  if (!r.ok) throw new Error(data.error || 'Request failed');
  return data;
}
function el(tag, attrs = {}, ...kids) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) { if (v == null || v === false) continue; if (k.startsWith('on')) e[k] = v; else e.setAttribute(k, v === true ? '' : v); }
  for (const k of kids) if (k != null) e.append(k);
  return e;
}
function toast(msg) {
  document.querySelectorAll('.toast').forEach((t) => t.remove());
  const t = el('div', { class: 'toast' }, msg); document.body.append(t); setTimeout(() => t.remove(), 3000);
}
const when = (t) => { const m = Math.round((Date.now() - t) / 60000); if (m < 1) return 'just now'; if (m < 60) return m + ' min ago';
  const h = Math.round(m / 60); return h < 24 ? h + ' h ago' : new Date(t).toLocaleString(undefined, { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }); };

let clips = [], lastId = 0, first = true;
async function copy(text) {
  try { await navigator.clipboard.writeText(text); toast('Copied'); }
  catch { const t = el('textarea'); t.value = text; document.body.append(t); t.select(); document.execCommand('copy'); t.remove(); toast('Copied'); }
}
function render() {
  $('list').replaceChildren(...clips.map((c) => el('div', { class: 'clip' + (c.fresh ? ' fresh' : '') },
    el('pre', { class: 'clip-text' }, c.text),
    el('div', { class: 'clip-meta' },
      el('span', { class: 'muted' }, `${c.device || 'Unknown device'} · ${when(c.created_at)}`),
      el('span', { class: 'row-btns' },
        el('button', { onclick: () => copy(c.text) }, icon('copy'), 'Copy'),
        el('button', { class: 'danger', onclick: async () => { await api(`/api/clips/${c.id}`, { method: 'DELETE' }); clips = clips.filter((x) => x !== c); render(); } }, 'Delete'))))));
  $('empty').hidden = clips.length > 0;
}
async function load() {
  try {
    const { clips: got } = await api(`/api/clips?since=${lastId}`);
    if (got.length) {
      if (!first) { got.forEach((c) => { c.fresh = true; }); toast(`New from ${got[0].device || 'another device'}`); }
      clips = [...got, ...clips].slice(0, 50);
      lastId = Math.max(lastId, ...got.map((c) => c.id));
      render();
    } else if (first) render();
    first = false;
  } catch {}
}
async function send(text) {
  if (!text.trim()) return toast('Nothing to send');
  try { await api('/api/clips', { method: 'POST', body: { text } }); $('text').value = ''; first = false; await load(); toast('Sent to your devices'); }
  catch (e) { toast(e.message); }
}
$('send').onclick = () => send($('text').value);
$('pasteSend').onclick = async () => {
  try { const t = await navigator.clipboard.readText(); $('text').value = t; send(t); }
  catch { toast('Your browser blocked reading the clipboard. Paste with Ctrl+V, then Send.'); $('text').focus(); }
};
$('text').onkeydown = (e) => { if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) { e.preventDefault(); send($('text').value); } };
$('clearAll').onclick = async () => { if (!confirm('Delete everything in your clipboard history?')) return; await api('/api/clips', { method: 'DELETE' }); clips = []; render(); };
// own sends must not toast as "new": mark ids we just sent by reloading with first=false (they are ours, but harmless)
api('/api/me').then((me) => {
  if (!me.clip) {
    document.querySelectorAll('.clip-page > section, .clip-page > p').forEach((n) => n.remove());
    document.querySelector('.clip-page').append(el('section', { class: 'admin-box clip-off' },
      el('h2', {}, 'Clipboard is not enabled'),
      el('p', { class: 'muted' }, 'The shared clipboard is only available when the admin turns it on for your account.')));
    return;
  }
  load(); setInterval(() => { if (!document.hidden) load(); }, 3000);
  setInterval(render, 60000);
  $('text').focus();
}).catch(() => {});
