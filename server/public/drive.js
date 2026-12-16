// PhoneDrive — main drive UI
const $ = (id) => document.getElementById(id);

// ---------- state ----------
const state = {
  view: 'drive',        // drive | recent | starred | trash | search
  folder: null,         // current folder id in My Drive
  crumbs: [],
  folders: [], files: [],
  selected: new Set(),  // keys: 'd:12' (folder) / 'f:34' (file)
  lastClicked: null,
  query: '',
  trashDays: 30,
};
const store = {
  get(k, d) { try { return localStorage.getItem(k) ?? d; } catch { return d; } },
  set(k, v) { try { localStorage.setItem(k, v); } catch {} },
  del(k) { try { localStorage.removeItem(k); } catch {} },
};
let layout = store.get('pd-view', 'list');
$('sort').value = store.get('pd-sort', 'name-asc');
$('filter').value = 'all';

// ---------- helpers ----------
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
  for (const [k, v] of Object.entries(attrs)) {
    if (v === undefined || v === null || v === false) continue;
    if (k.startsWith('on')) e[k] = v; else if (k === 'style') e.style.cssText = v; else e.setAttribute(k, v === true ? '' : v);
  }
  for (const k of kids) if (k !== null && k !== undefined) e.append(k);
  return e;
}
function size(n) {
  if (n < 1024) return n + ' B';
  const u = ['KB', 'MB', 'GB', 'TB']; let i = -1;
  do { n /= 1024; i++; } while (n >= 1024 && i < u.length - 1);
  return n.toFixed(n < 10 ? 1 : 0) + ' ' + u[i];
}
const date = (t) => new Date(t).toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' });
function toast(msg, action) {
  document.querySelectorAll('.toast').forEach((t) => t.remove());
  const t = el('div', { class: 'toast' }, msg);
  if (action) t.append(el('button', { class: 'toast-btn', onclick: () => { t.remove(); action.fn(); } }, action.label));
  document.body.append(t); setTimeout(() => t.remove(), action ? 6000 : 2800);
}
const keyOf = (kind, id) => (kind === 'folder' ? 'd:' : 'f:') + id;

function typeOf(f) {
  const m = f.mime || '', n = f.name.toLowerCase();
  if (m.startsWith('image/')) return 'image';
  if (m.startsWith('video/')) return 'video';
  if (m.startsWith('audio/')) return 'audio';
  if (/zip|rar|7z|tar|gzip|bzip|xz/.test(m) || /\.(zip|rar|7z|tar|gz|tgz|bz2|xz)$/.test(n)) return 'archive';
  if (/pdf|text\/|msword|officedocument|opendocument|rtf|csv|epub|json|xml/.test(m) || /\.(docx?|xlsx?|pptx?|odt|ods|txt|md|csv|pdf)$/.test(n)) return 'doc';
  return 'other';
}
function iconFor(name, mime, folder) {
  if (folder) return el('div', { class: 'icon folder-ico' }, icon('folder'));
  const ext = (name.split('.').pop() || '').slice(0, 4).toUpperCase();
  const t = typeOf({ name, mime });
  const color = { image: '#2e9e6a', video: '#7b4fd6', audio: '#d6731f', archive: '#6b7280', doc: mime === 'application/pdf' ? '#d9272e' : '#3a6fd8', other: '#3a6fd8' }[t];
  return el('div', { class: 'icon', style: 'background:' + color }, ext || 'FILE');
}
function thumbOrIcon(f, cls) {
  if (!f.thumb) return iconFor(f.name, f.mime);
  const img = el('img', { class: cls, src: `/api/files/${f.id}/thumb?v=${f.created_at}`, loading: 'lazy', alt: '' });
  img.onerror = () => img.replaceWith(iconFor(f.name, f.mime));
  return img;
}

// Floating menu (⋯) positioned next to its button.
function openMenu(btn, actions) {
  closeMenus();
  const menu = el('div', { class: 'menu' });
  for (const a of actions) {
    if (a === '-') { menu.append(el('hr')); continue; }
    menu.append(el('button', { class: a.danger ? 'danger-text' : null, onclick: (ev) => { ev.stopPropagation(); closeMenus(); a.fn(); } }, a.label));
  }
  document.body.append(menu);
  const r = btn.getBoundingClientRect();
  const mw = menu.offsetWidth, mh = menu.offsetHeight;
  menu.style.left = Math.max(8, Math.min(innerWidth - mw - 8, r.right - mw)) + 'px';
  menu.style.top = (r.bottom + mh + 8 > innerHeight ? Math.max(8, r.top - mh - 4) : r.bottom + 4) + 'px';
}
const closeMenus = () => document.querySelectorAll('.menu').forEach((m) => m.remove());
document.addEventListener('click', closeMenus);
addEventListener('scroll', closeMenus, true);
addEventListener('resize', closeMenus);

// ---------- account / quota ----------
async function loadMe() {
  const me = await api('/api/me');
  $('email').textContent = me.email;
  $('adminLink').classList.toggle('hidden', !me.admin);
  $('clipLink').classList.toggle('hidden', !me.clip);
  const pct = Math.min(100, (me.used / me.quota) * 100);
  for (const [t, b] of [['quotaText', 'quotaBar'], ['quotaText2', 'quotaBar2']]) {
    $(t).textContent = `${size(me.used)} of ${size(me.quota)} used`;
    $(b).style.width = pct + '%';
  }
}

// ---------- navigation ----------
async function go(view, folder = null, { push = true } = {}) {
  state.view = view; state.folder = view === 'drive' ? folder : null;
  state.selected.clear(); state.lastClicked = null;
  if (view !== 'search') { state.query = ''; $('search').value = ''; }
  document.querySelectorAll('.nav-item').forEach((a) => a.classList.toggle('active', a.dataset.view === view));
  document.body.dataset.view = view;
  if (push) {
    const hash = view === 'drive' ? (folder ? `#f${folder}` : '') : view === 'search' ? '' : '#' + view;
    history.replaceState(null, '', '/drive' + hash);
  }
  await refresh();
}

async function refresh() {
  try {
    let data;
    if (state.view === 'drive') data = await api('/api/list' + (state.folder ? `?folder=${state.folder}` : ''));
    else if (state.view === 'search') data = await api('/api/search?q=' + encodeURIComponent(state.query));
    else data = await api('/api/view/' + state.view);
    state.folders = data.folders || []; state.files = data.files || [];
    state.crumbs = data.crumbs || [];
    if (data.trashDays) state.trashDays = data.trashDays;
    // Drop selections that no longer exist
    const keys = new Set([...state.folders.map((f) => keyOf('folder', f.id)), ...state.files.map((f) => keyOf('file', f.id))]);
    for (const k of [...state.selected]) if (!keys.has(k)) state.selected.delete(k);
  } catch (e) {
    if (state.view === 'drive' && state.folder) { toast(e.message); return go('drive', null); }
    toast(e.message);
  }
  render();
  loadMe().catch(() => {});
}

// ---------- sorting & filtering ----------
function visibleItems() {
  const [key, dir] = $('sort').value.split('-');
  const mul = dir === 'asc' ? 1 : -1;
  const byName = (a, b) => a.name.localeCompare(b.name, undefined, { numeric: true, sensitivity: 'base' });
  const cmp = (a, b) => {
    let v = 0;
    if (key === 'name') v = byName(a, b);
    else if (key === 'size') v = (a.size || 0) - (b.size || 0);
    else v = (a.trashed_at || a.created_at) - (b.trashed_at || b.created_at);
    return v * mul || byName(a, b);   // ties: alphabetical
  };
  const filter = $('filter').value;
  const files = state.files.filter((f) => filter === 'all' || typeOf(f) === filter).sort(cmp);
  // Folders always come first; "size" sorting keeps them alphabetical.
  const folders = [...state.folders].sort(key === 'size' ? byName : cmp);
  return { folders, files };
}

// ---------- rendering ----------
function render() {
  const { folders, files } = visibleItems();
  renderCrumbs();
  renderBanner();
  const v = state.view;
  $('emptyTrash').classList.toggle('hidden', v !== 'trash' || !(state.files.length || state.folders.length));
  $('dateHead').textContent = v === 'trash' ? 'Deleted' : 'Added';
  const total = folders.length + files.length;
  $('empty').classList.toggle('hidden', total > 0);
  $('empty').textContent = {
    drive: $('filter').value === 'all' ? 'This folder is empty. Drag files or folders here, or click Upload.' : 'Nothing of this type here.',
    recent: 'Nothing uploaded yet.', starred: 'No starred items yet. Use the star next to a file or folder.',
    trash: 'Trash is empty.', search: 'No matches.',
  }[v];
  $('table').classList.toggle('hidden', layout !== 'list' || total === 0);
  $('grid').classList.toggle('hidden', layout !== 'grid' || total === 0);
  $('viewToggle').replaceChildren(icon(layout === 'list' ? 'grid' : 'list'), layout === 'list' ? 'Grid' : 'List');
  if (layout === 'grid') renderGrid(folders, files); else renderList(folders, files);
  renderSelbar();
}

function renderCrumbs() {
  const c = $('crumbs'); c.replaceChildren();
  const titles = { recent: 'Recent', starred: 'Starred', trash: 'Trash' };
  if (titles[state.view]) { c.append(el('span', { class: 'crumb-title' }, titles[state.view])); return; }
  if (state.view === 'search') {
    c.append(el('a', { onclick: () => go('drive', null) }, 'My Drive'), el('span', {}, '›'), `Search: “${state.query}”`);
    return;
  }
  const root = el('a', { onclick: () => go('drive', null) }, 'My Drive');
  makeDropTarget(root, null);
  c.append(root);
  for (const f of state.crumbs) {
    const a = el('a', { onclick: () => go('drive', f.id) }, f.name);
    makeDropTarget(a, f.id);
    c.append(el('span', {}, '›'), a);
  }
}

function renderBanner() {
  const b = $('banner');
  if (state.view === 'trash') {
    b.textContent = `Items in the Trash still count toward your storage and are deleted forever after ${state.trashDays} days.`;
    b.classList.remove('hidden');
  } else b.classList.add('hidden');
}

function starBtn(kind, item) {
  return el('button', {
    class: 'star' + (item.starred ? ' on' : ''), title: item.starred ? 'Unstar' : 'Star',
    onclick: (e) => { e.stopPropagation(); act(item.starred ? 'unstar' : 'star', [keyOf(kind, item.id)]); },
  }, icon('star'));
}

function itemMenu(kind, item) {
  const k = [keyOf(kind, item.id)];
  if (state.view === 'trash') {
    return [
      { label: 'Restore', fn: () => act('restore', k) },
      { label: 'Delete forever', danger: true, fn: () => act('purge', k) },
    ];
  }
  const common = [
    { label: 'Move to…', fn: () => pickFolder('move', k) },
    { label: 'Copy to…', fn: () => pickFolder('copy', k) },
    { label: item.starred ? 'Remove star' : 'Add star', fn: () => act(item.starred ? 'unstar' : 'star', k) },
    '-',
    { label: 'Move to Trash', danger: true, fn: () => act('trash', k) },
  ];
  if (kind === 'folder') {
    return [
      { label: 'Open', fn: () => go('drive', item.id) },
      { label: 'Download as .zip', fn: () => { location.href = `/api/zip?folders=${item.id}`; } },
      { label: item.share_token ? 'Share link…' : 'Share folder…', fn: () => share(item, 'folders') },
      { label: 'Rename', fn: () => rename('folder', item) },
      ...common,
    ];
  }
  return [
    { label: 'Download', fn: () => { location.href = `/api/files/${item.id}`; } },
    { label: item.share_token ? 'Share link…' : 'Share…', fn: () => share(item) },
    { label: 'Rename', fn: () => rename('file', item) },
    ...common,
  ];
}

function onItemClick(e, key, open) {
  // Ctrl/Cmd/Shift-click or an active selection = select; plain click = open
  if (e.target.closest('button, input')) return;
  if (e.shiftKey && state.lastClicked) return selectRange(state.lastClicked, key);
  if (e.ctrlKey || e.metaKey || state.selected.size) return toggleSelect(key);
  open();
}

function checkbox(key) {
  const cb = el('input', { type: 'checkbox', class: 'sel', title: 'Select' });
  cb.checked = state.selected.has(key);
  cb.onclick = (e) => { e.stopPropagation(); if (e.shiftKey && state.lastClicked) selectRange(state.lastClicked, key); else toggleSelect(key); };
  return cb;
}

function renderList(folders, files) {
  const rows = $('rows'); rows.replaceChildren();
  const trash = state.view === 'trash';
  for (const f of folders) {
    const key = keyOf('folder', f.id);
    const tr = el('tr', { class: state.selected.has(key) ? 'selected' : null, 'data-key': key },
      el('td', { class: 'chk' }, checkbox(key)),
      el('td', { class: 'name', onclick: (e) => onItemClick(e, key, () => !trash && go('drive', f.id)) },
        el('div', { class: 'cellwrap' }, iconFor(f.name, '', true), el('span', { class: 'nm' }, f.name),
          f.share_token && !trash ? el('span', { class: 'shared' }, 'shared') : null, trash ? null : starBtn('folder', f))),
      el('td', { class: 'num hide-sm' }, '—'),
      el('td', { class: 'num hide-sm' }, date(trash ? f.trashed_at : f.created_at)),
      el('td', { class: 'actions' }, moreBtn('folder', f)));
    if (!trash) { makeDraggable(tr, key); makeDropTarget(tr, f.id); }
    rows.append(tr);
  }
  for (const f of files) {
    const key = keyOf('file', f.id);
    const nameCell = el('td', { class: 'name', onclick: (e) => onItemClick(e, key, () => preview(f)) },
      el('div', { class: 'cellwrap' }, thumbOrIcon(f, 'row-thumb'), el('span', { class: 'nm' }, f.name),
        f.share_token && !trash ? el('span', { class: 'shared' }, 'shared') : null,
        trash ? null : starBtn('file', f)));
    const actions = el('td', { class: 'actions' });
    if (trash) actions.append(el('button', { class: 'act-inline', onclick: () => act('restore', [key]) }, 'Restore'));
    else actions.append(el('button', { class: 'act-inline', onclick: () => { location.href = `/api/files/${f.id}`; } }, 'Download'));
    actions.append(moreBtn('file', f));
    const tr = el('tr', { class: state.selected.has(key) ? 'selected' : null, 'data-key': key },
      el('td', { class: 'chk' }, checkbox(key)), nameCell,
      el('td', { class: 'num hide-sm' }, size(f.size)),
      el('td', { class: 'num hide-sm' }, date(trash ? f.trashed_at : f.created_at)), actions);
    if (!trash) makeDraggable(tr, key);
    rows.append(tr);
  }
  const all = folders.length + files.length;
  $('selAll').checked = all > 0 && state.selected.size === all;
  $('selAll').indeterminate = state.selected.size > 0 && state.selected.size < all;
}

function moreBtn(kind, item) {
  return el('button', { class: 'more', title: 'More', onclick: (e) => { e.stopPropagation(); openMenu(e.currentTarget, itemMenu(kind, item)); } }, '⋯');
}

function renderGrid(folders, files) {
  const g = $('grid'); g.replaceChildren();
  const trash = state.view === 'trash';
  for (const f of folders) {
    const key = keyOf('folder', f.id);
    const tile = el('div', { class: 'tile' + (state.selected.has(key) ? ' selected' : ''), 'data-key': key, onclick: (e) => onItemClick(e, key, () => !trash && go('drive', f.id)) },
      el('div', { class: 'tile-img folder' }, icon('folder', 'big'), checkbox(key), trash ? null : starBtn('folder', f)),
      el('div', { class: 'tile-name', title: f.name }, f.name),
      el('div', { class: 'tile-meta' }, trash ? 'Deleted ' + date(f.trashed_at) : 'Folder'),
      moreBtn('folder', f));
    if (!trash) { makeDraggable(tile, key); makeDropTarget(tile, f.id); }
    g.append(tile);
  }
  for (const f of files) {
    const key = keyOf('file', f.id);
    const imgBox = el('div', { class: 'tile-img' }, thumbOrIcon(f, 'tile-thumb'), checkbox(key), trash ? null : starBtn('file', f));
    if (f.mime.startsWith('video/')) imgBox.append(el('span', { class: 'play' }, icon('play')));
    if (f.share_token && !trash) imgBox.append(el('span', { class: 'shared tile-badge' }, 'shared'));
    const tile = el('div', { class: 'tile' + (state.selected.has(key) ? ' selected' : ''), 'data-key': key, onclick: (e) => onItemClick(e, key, () => preview(f)) },
      imgBox, el('div', { class: 'tile-name', title: f.name }, f.name),
      el('div', { class: 'tile-meta' }, size(f.size)), moreBtn('file', f));
    if (!trash) makeDraggable(tile, key);
    g.append(tile);
  }
}

// ---------- selection ----------
function orderedKeys() {
  const { folders, files } = visibleItems();
  return [...folders.map((f) => keyOf('folder', f.id)), ...files.map((f) => keyOf('file', f.id))];
}
function toggleSelect(key) {
  if (state.selected.has(key)) state.selected.delete(key); else state.selected.add(key);
  state.lastClicked = key; render();
}
function selectRange(a, b) {
  const keys = orderedKeys(); let i = keys.indexOf(a), j = keys.indexOf(b);
  if (i < 0 || j < 0) return toggleSelect(b);
  if (i > j) [i, j] = [j, i];
  keys.slice(i, j + 1).forEach((k) => state.selected.add(k));
  state.lastClicked = b; render();
}
$('selAll').onclick = () => {
  const keys = orderedKeys();
  if (state.selected.size === keys.length) state.selected.clear(); else keys.forEach((k) => state.selected.add(k));
  render();
};
$('selClear').onclick = () => { state.selected.clear(); render(); };

function renderSelbar() {
  const n = state.selected.size;
  $('selbar').classList.toggle('hidden', n === 0);
  if (!n) return;
  $('selCount').textContent = `${n} selected`;
  const keys = [...state.selected];
  const btns = state.view === 'trash'
    ? [['Restore', () => act('restore', keys)], ['Delete forever', () => act('purge', keys), 'danger']]
    : [
        ['Download', () => downloadKeys(keys)],
        ['Move…', () => pickFolder('move', keys)],
        ['Copy…', () => pickFolder('copy', keys)],
        ['Star', () => act('star', keys)],
        ['Trash', () => act('trash', keys), 'danger'],
      ];
  $('selActions').replaceChildren(...btns.map(([label, fn, cls]) => el('button', { class: cls || null, onclick: fn }, label)));
}

function splitKeys(keys) {
  const files = [], folders = [];
  for (const k of keys) (k.startsWith('d:') ? folders : files).push(Number(k.slice(2)));
  return { files, folders };
}

function downloadKeys(keys) {
  const { files, folders } = splitKeys(keys);
  if (files.length === 1 && !folders.length) { location.href = `/api/files/${files[0]}`; return; }
  location.href = `/api/zip?files=${files.join(',')}&folders=${folders.join(',')}`;
}

// ---------- actions ----------
async function act(action, keys, dest) {
  const { files, folders } = splitKeys(keys);
  if (action === 'purge') {
    const n = keys.length;
    if (!confirm(`Delete ${n === 1 ? 'this item' : n + ' items'} forever? This can't be undone.`)) return;
  }
  try {
    await api('/api/bulk', { method: 'POST', body: { action, files, folders, dest } });
    state.selected.clear();
    const n = keys.length, what = n === 1 ? '1 item' : `${n} items`;
    const msgs = {
      trash: [`Moved ${what} to Trash`, { label: 'Undo', fn: () => act('restore', keys) }],
      restore: [`Restored ${what}`], purge: [`Deleted ${what} forever`],
      move: [`Moved ${what}`], copy: [`Copied ${what}`],
    };
    if (msgs[action]) toast(...msgs[action]);
  } catch (e) { toast(e.message); }
  refresh();
}

async function rename(kind, item) {
  const name = prompt(kind === 'folder' ? 'Rename folder' : 'Rename file', item.name);
  if (!name || name === item.name) return;
  try { await api(`/api/${kind === 'folder' ? 'folders' : 'files'}/${item.id}`, { method: 'PATCH', body: { name } }); }
  catch (e) { toast(e.message); }
  refresh();
}

async function share(f, kind = 'files') {
  try {
    const { url } = await api(`/api/${kind}/${f.id}/share`, { method: 'POST' });
    try { await navigator.clipboard.writeText(url); toast('Public link copied to clipboard'); } catch {}
    const what = kind === 'folders' ? 'see and download everything in this folder (and its sub-folders)' : 'download the file';
    if (confirm(`Anyone with this link can ${what}:\n\n${url}\n\nPress Cancel to turn the link OFF, OK to keep it.`) === false) {
      await api(`/api/${kind}/${f.id}/share`, { method: 'DELETE' }); toast('Link turned off');
    }
    refresh();
  } catch (e) { toast(e.message); }
}

function preview(f) {
  if (state.view === 'trash') return;
  const t = typeOf(f), files = visibleItems().files;   // the playlist follows the current sort order
  if (t === 'image' && !/svg/.test(f.mime)) {
    const l = files.filter((x) => typeOf(x) === 'image' && !/svg/.test(x.mime));
    return MV.open(l, Math.max(0, l.indexOf(f)), 'photo');
  }
  if (t === 'video' || t === 'audio') {
    const l = files.filter((x) => typeOf(x) === 'video' || typeOf(x) === 'audio');
    return MV.open(l, Math.max(0, l.indexOf(f)), 'media');
  }
  const src = `/api/files/${f.id}?inline=1`;
  let node;
  if (f.mime === 'application/pdf' || f.mime === 'text/plain') node = el('iframe', { src });
  else { location.href = `/api/files/${f.id}`; return; }
  const m = $('modal'); m.replaceChildren(node); m.classList.remove('hidden');
  m.onclick = (e) => { if (e.target === m) closeModal(); };
}
function closeModal() { const m = $('modal'); m.classList.add('hidden'); m.replaceChildren(); }

$('emptyTrash').onclick = async () => {
  if (!confirm('Delete everything in the Trash forever? This can’t be undone.')) return;
  try { const r = await api('/api/trash/empty', { method: 'POST' }); toast(`Trash emptied · freed ${size(r.freed)}`); }
  catch (e) { toast(e.message); }
  refresh();
};

$('newFolder').onclick = async () => {
  const name = prompt('Folder name'); if (!name) return;
  try { await api('/api/folders', { method: 'POST', body: { name, parent: state.folder } }); } catch (e) { toast(e.message); }
  refresh();
};
$('logout').onclick = async () => { await api('/api/logout', { method: 'POST' }); location.href = '/'; };

// ---------- "Move to…" / "Copy to…" folder picker ----------
async function pickFolder(mode, keys) {
  const { folders: moving } = splitKeys(keys);
  const m = $('modal'); m.classList.remove('hidden');
  const box = el('div', { class: 'picker' });
  m.replaceChildren(box);
  m.onclick = (e) => { if (e.target === m) closeModal(); };
  let at = state.view === 'drive' ? state.folder : null;

  async function show() {
    const data = await api('/api/list' + (at ? `?folder=${at}` : ''));
    const crumbs = el('div', { class: 'crumbs' }, el('a', { onclick: () => { at = null; show(); } }, 'My Drive'));
    for (const c of data.crumbs) crumbs.append(el('span', {}, '›'), el('a', { onclick: () => { at = c.id; show(); } }, c.name));
    const list = el('div', { class: 'picker-list' });
    const usable = data.folders.filter((f) => !moving.includes(f.id));
    if (!usable.length) list.append(el('div', { class: 'picker-empty' }, 'No folders here'));
    for (const f of usable) list.append(el('button', { class: 'picker-item', onclick: () => { at = f.id; show(); } }, icon('folder'), f.name, el('span', { class: 'chev' }, '›')));
    const verb = mode === 'move' ? 'Move' : 'Copy';
    box.replaceChildren(
      el('h3', {}, `${verb} ${keys.length === 1 ? '1 item' : keys.length + ' items'} to…`),
      crumbs, list,
      el('div', { class: 'picker-foot' },
        el('button', { onclick: async () => {
          const name = prompt('New folder name'); if (!name) return;
          try { const r = await api('/api/folders', { method: 'POST', body: { name, parent: at } }); at = r.id; show(); } catch (e) { toast(e.message); }
        } }, '+ New folder'),
        el('span', { style: 'flex:1' }),
        el('button', { onclick: closeModal }, 'Cancel'),
        el('button', { class: 'primary', onclick: () => { closeModal(); act(mode, keys, at); } }, `${verb} here`)),
    );
  }
  show().catch((e) => { toast(e.message); closeModal(); });
}

// ---------- drag & drop: move items onto folders / Trash ----------
const DND = 'application/x-phonedrive';
function makeDraggable(node, key) {
  node.draggable = true;
  node.addEventListener('dragstart', (e) => {
    const keys = state.selected.has(key) ? [...state.selected] : [key];
    e.dataTransfer.setData(DND, JSON.stringify(keys));
    e.dataTransfer.effectAllowed = 'move';
    const n = keys.length;
    const ghost = el('div', { class: 'drag-ghost' }, n === 1 ? '1 item' : `${n} items`);
    document.body.append(ghost); e.dataTransfer.setDragImage(ghost, 10, 10); setTimeout(() => ghost.remove(), 0);
  });
}
function makeDropTarget(node, folderId, action = 'move') {
  node.addEventListener('dragover', (e) => {
    if (!e.dataTransfer.types.includes(DND)) return;
    e.preventDefault(); e.stopPropagation(); node.classList.add('drop-hover');
  });
  node.addEventListener('dragleave', () => node.classList.remove('drop-hover'));
  node.addEventListener('drop', (e) => {
    if (!e.dataTransfer.types.includes(DND)) return;
    e.preventDefault(); e.stopPropagation(); node.classList.remove('drop-hover');
    const keys = JSON.parse(e.dataTransfer.getData(DND));
    if (action === 'move' && keys.includes(keyOf('folder', folderId))) return;
    act(action, keys, folderId);
  });
}
// Sidebar: drop on "My Drive" = move to top level, drop on "Trash" = trash
makeDropTarget(document.querySelector('[data-view="drive"]'), null, 'move');
makeDropTarget(document.querySelector('[data-view="trash"]'), null, 'trash');

// ---------- search ----------
let st;
$('search').oninput = () => {
  clearTimeout(st);
  st = setTimeout(() => {
    const q = $('search').value.trim();
    if (!q) return go('drive', null);
    state.query = q; go('search', null, { push: false });
  }, 250);
};

// ---------- toolbar ----------
document.querySelectorAll('.nav-item').forEach((a) => { a.onclick = () => go(a.dataset.view, null); });
$('viewToggle').onclick = () => { layout = layout === 'list' ? 'grid' : 'list'; store.set('pd-view', layout); render(); };
$('sort').onchange = () => { store.set('pd-sort', $('sort').value); render(); };
$('filter').onchange = render;
$('uploadBtn').onclick = (e) => {
  e.stopPropagation();
  openMenu(e.currentTarget, [
    { label: 'Upload files', fn: () => $('fileInput').click() },
    { label: 'Upload a folder', fn: () => $('folderInput').click() },
  ]);
};
$('fileInput').onchange = (e) => { uploadFiles([...e.target.files].map((file) => ({ file, path: '' }))); e.target.value = ''; };
$('folderInput').onchange = (e) => {
  // webkitRelativePath = "Holiday/Day 1/photo.jpg" -> path "Holiday/Day 1"
  uploadFiles([...e.target.files].map((file) => ({ file, path: (file.webkitRelativePath || '').split('/').slice(0, -1).join('/') })));
  e.target.value = '';
};

// Keyboard shortcuts
addEventListener('keydown', (e) => {
  if (MV.isOpen() || e.target.closest('input, textarea, select')) return;   // the media viewer has its own keys
  if (e.key === 'Escape') { if (!$('modal').classList.contains('hidden')) closeModal(); else if (state.selected.size) { state.selected.clear(); render(); } }
  if ((e.key === 'Delete' || e.key === 'Backspace') && state.selected.size) {
    e.preventDefault(); act(state.view === 'trash' ? 'purge' : 'trash', [...state.selected]);
  }
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'a') { e.preventDefault(); orderedKeys().forEach((k) => state.selected.add(k)); render(); }
});

// ---------- uploads: chunked + resumable, files and whole folders ----------
// Files go up in 8 MB chunks (under Cloudflare's 100 MB limit), retry on network drops,
// and resume after a page reload if the same file is picked again.
const CHUNK = 8 * 1024 * 1024;
const PARALLEL = 2;
const queue = [];
let active = 0;
const resumeKey = (job) => `pd-up:${job.folder || 'root'}:${job.path}:${job.file.name}:${job.file.size}:${job.file.lastModified}`;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let refreshTimer;
const refreshSoon = () => { clearTimeout(refreshTimer); refreshTimer = setTimeout(refresh, 500); };

function uploadFiles(items) {
  if (!items.length) return;
  const folder = state.view === 'drive' ? state.folder : null;   // other views upload to My Drive
  if (state.view !== 'drive') toast('Uploading to My Drive');
  const ui = items.length > 30 ? groupRow(items.length) : null;
  for (const { file, path } of items) {
    const job = { file, path, folder, cancelled: false, xhr: null, group: ui };
    job.ui = ui ? ui.member(job) : uploadRow(job);
    queue.push(job);
  }
  pumpUploads();
}

function pumpUploads() {
  while (active < PARALLEL && queue.length) {
    const job = queue.shift();
    if (job.cancelled) continue;
    active++;
    runUpload(job).finally(() => { active--; pumpUploads(); });
  }
}

function uploadRow(job) {
  const box = $('uploads'); box.classList.remove('hidden');
  const status = el('span', { class: 'up-status' }, 'Waiting…');
  const fill = el('div', { style: 'width:0%' });
  const cancel = el('button', { class: 'up-cancel', title: 'Cancel' }, '✕');
  const label = job.path ? `${job.path}/${job.file.name}` : job.file.name;
  const row = el('div', { class: 'up' },
    el('div', { class: 'up-top' }, el('span', { class: 'up-name', title: label }, label), cancel),
    el('div', { class: 'bar' }, fill), status);
  cancel.onclick = () => cancelUpload(job);
  box.append(row);
  return {
    status: (t) => { status.textContent = t; },
    progress: (p) => { fill.style.width = (p * 100).toFixed(1) + '%'; },
    done: (ok, msg) => {
      status.textContent = msg; cancel.remove(); row.classList.add(ok ? 'ok' : 'bad');
      setTimeout(() => { row.remove(); if (!box.children.length) box.classList.add('hidden'); }, ok ? 3000 : 8000);
    },
  };
}

// Big folder uploads: one combined progress row instead of hundreds.
function groupRow(count) {
  const box = $('uploads'); box.classList.remove('hidden');
  const status = el('span', { class: 'up-status' }, `0 of ${count} files`);
  const fill = el('div', { style: 'width:0%' });
  const jobs = [];
  const cancel = el('button', { class: 'up-cancel', title: 'Cancel all' }, '✕');
  const row = el('div', { class: 'up' }, el('div', { class: 'up-top' }, el('span', { class: 'up-name' }, `Uploading ${count} files`), cancel), el('div', { class: 'bar' }, fill), status);
  box.append(row);
  let done = 0, failed = 0, bytes = 0;
  const totalBytes = () => jobs.reduce((s, j) => s + j.file.size, 0) || 1;
  const sent = new Map();
  const update = (extra) => {
    fill.style.width = (Math.min(1, ([...sent.values()].reduce((a, b) => a + b, 0)) / totalBytes()) * 100).toFixed(1) + '%';
    status.textContent = `${done} of ${count} files${failed ? ` · ${failed} failed` : ''}${extra ? ' · ' + extra : ''}`;
  };
  cancel.onclick = () => { jobs.forEach((j) => cancelUpload(j, true)); status.textContent = 'Cancelled'; cancel.remove(); setTimeout(() => { row.remove(); if (!box.children.length) box.classList.add('hidden'); }, 3000); };
  return {
    member(job) {
      jobs.push(job);
      return {
        status: (t) => { if (/retrying/i.test(t)) update(t); },
        progress: (p) => { sent.set(job, p * job.file.size); update(); },
        done: (ok) => {
          ok ? done++ : failed++; sent.set(job, job.file.size); update();
          if (done + failed === count) {
            row.classList.add(failed ? 'bad' : 'ok'); cancel.remove();
            setTimeout(() => { row.remove(); if (!box.children.length) box.classList.add('hidden'); }, failed ? 8000 : 3000);
          }
        },
      };
    },
  };
}

async function cancelUpload(job, quiet) {
  job.cancelled = true;
  if (job.xhr) job.xhr.abort();
  if (job.id) { api(`/api/uploads/${job.id}`, { method: 'DELETE' }).catch(() => {}); store.del(job.key); }
  if (!quiet) job.ui.done(false, 'Cancelled');
}

function sendChunk(job, offset, blob, onProgress) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest(); job.xhr = xhr;
    xhr.open('PUT', `/api/uploads/${job.id}?offset=${offset}`);
    xhr.setRequestHeader('X-Drive', '1');
    xhr.setRequestHeader('Content-Type', 'application/octet-stream');
    xhr.upload.onprogress = (e) => onProgress(e.loaded);
    xhr.onload = () => {
      let body = {}; try { body = JSON.parse(xhr.responseText); } catch {}
      if (xhr.status < 400) resolve(body); else reject({ status: xhr.status, body });
    };
    xhr.onerror = () => reject({ status: 0, body: {} });
    xhr.onabort = () => reject({ status: -1, body: {} });
    xhr.send(blob);
  });
}

async function runUpload(job) {
  const { file } = job;
  job.key = resumeKey(job);
  try {
    let received = 0;
    const prev = store.get(job.key);
    if (prev) {
      try { const s = await api(`/api/uploads/${prev}`); job.id = prev; received = s.received; }
      catch { store.del(job.key); }
    }
    if (!job.id) {
      const r = await api('/api/uploads', { method: 'POST', body: { name: file.name, size: file.size, mime: file.type, folder: job.folder, path: job.path } });
      if (r.done) { job.ui.progress(1); job.ui.done(true, 'Uploaded'); refreshSoon(); return; }
      job.id = r.id; received = r.received; store.set(job.key, job.id);
    }
    if (received > 0) job.ui.status(`Resuming from ${size(received)}…`);

    let failures = 0, t0 = performance.now(), bytes0 = received;
    while (!job.cancelled) {
      const end = Math.min(received + CHUNK, file.size);
      try {
        const res = await sendChunk(job, received, file.slice(received, end), (loaded) => {
          const sent = received + loaded;
          job.ui.progress(sent / file.size);
          const secs = (performance.now() - t0) / 1000;
          const speed = secs > 0.5 ? (sent - bytes0) / secs : 0;
          job.ui.status(`${size(sent)} of ${size(file.size)}${speed ? ' · ' + size(speed) + '/s' : ''}`);
        });
        failures = 0; received = res.received;
        if (res.done) {
          store.del(job.key);
          job.ui.progress(1); job.ui.done(true, `Uploaded ${size(file.size)}`);
          refreshSoon();
          return;
        }
      } catch (err) {
        if (job.cancelled || err.status === -1) return;
        if (err.status === 409 && typeof err.body.received === 'number') { received = err.body.received; continue; }
        if (err.status === 401) { location.href = '/'; return; }
        if ([404, 413, 507].includes(err.status)) throw new Error(err.body.error || 'Upload failed');
        failures++;
        const wait = Math.min(30, 2 ** Math.min(failures, 5));
        for (let s = wait; s > 0 && !job.cancelled; s--) {
          job.ui.status(`Connection problem — retrying in ${s}s (${size(received)} saved)`);
          await sleep(1000);
        }
        try { received = (await api(`/api/uploads/${job.id}`)).received; } catch {}
        t0 = performance.now(); bytes0 = received;
      }
    }
  } catch (e) {
    if (!job.cancelled) job.ui.done(false, 'Failed: ' + e.message);
  }
}

addEventListener('beforeunload', (e) => { if (active || queue.length) { e.preventDefault(); e.returnValue = ''; } });

// Drag & drop from the computer: files and whole folders
async function entriesToItems(dataTransfer) {
  const items = [...(dataTransfer.items || [])];
  const entries = items.map((i) => (i.webkitGetAsEntry ? i.webkitGetAsEntry() : null));
  if (!entries.some(Boolean)) return [...dataTransfer.files].map((file) => ({ file, path: '' }));
  const out = [];
  const readAll = (reader) => new Promise((res, rej) => {
    const all = [];
    const next = () => reader.readEntries((batch) => { if (!batch.length) return res(all); all.push(...batch); next(); }, rej);
    next();
  });
  async function walk(entry, dir) {
    if (entry.isFile) {
      const file = await new Promise((res, rej) => entry.file(res, rej));
      out.push({ file, path: dir });
    } else if (entry.isDirectory) {
      const sub = dir ? `${dir}/${entry.name}` : entry.name;
      for (const child of await readAll(entry.createReader())) await walk(child, sub);
    }
  }
  for (const entry of entries) if (entry) await walk(entry, '');
  return out;
}
let dragDepth = 0;
const isExternal = (e) => e.dataTransfer && e.dataTransfer.types.includes('Files') && !e.dataTransfer.types.includes(DND);
addEventListener('dragenter', (e) => { if (isExternal(e)) { dragDepth++; $('drop').classList.remove('hidden'); } });
addEventListener('dragleave', (e) => { if (isExternal(e) && --dragDepth <= 0) { dragDepth = 0; $('drop').classList.add('hidden'); } });
addEventListener('dragover', (e) => { if (isExternal(e)) e.preventDefault(); });
addEventListener('drop', async (e) => {
  if (!isExternal(e)) return;
  e.preventDefault(); dragDepth = 0; $('drop').classList.add('hidden');
  try { uploadFiles(await entriesToItems(e.dataTransfer)); } catch (err) { toast('Could not read the dropped items'); }
});

// ---------- icons in static buttons ----------
document.querySelectorAll('[data-icon]').forEach((n) => n.prepend(icon(n.dataset.icon)));
document.querySelectorAll('.acct-ico').forEach((n) => n.append(icon('user')));

// ---------- boot ----------
{
  const q = new URLSearchParams(location.search);
  if (q.has('welcome')) setTimeout(() => toast('Email confirmed — welcome to Garnatah!'), 300);
  if (q.has('reset')) setTimeout(() => toast('Password changed. You’re signed in.'), 300);
  if (q.has('recovery')) { const n = Number(q.get('recovery')); setTimeout(() => toast(n <= 3 ? `Signed in with a recovery code — only ${n} left. Make new ones in Account.` : `Signed in with a recovery code (${n} left)`), 300); }
  const h = location.hash;
  const fm = h.match(/^#f(\d+)$/);
  const view = ['#recent', '#starred', '#trash'].includes(h) ? h.slice(1) : 'drive';
  history.replaceState(null, '', '/drive' + h);
  go(view, fm ? Number(fm[1]) : null);
}
if ('serviceWorker' in navigator) navigator.serviceWorker.register('/sw.js').catch(() => {});
