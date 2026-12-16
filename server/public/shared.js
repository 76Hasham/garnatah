// Public view of a shared folder: browse sub-folders, preview photos/videos, download files or everything as .zip.
const token = location.pathname.split('/').filter(Boolean)[1] || '';
const base = `/api/public/folder/${encodeURIComponent(token)}`;
const $ = (id) => document.getElementById(id);
function el(tag, attrs = {}, ...kids) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v == null) continue;
    if (k.startsWith('on')) e[k] = v; else e.setAttribute(k, v);
  }
  for (const k of kids) if (k != null) e.append(k);
  return e;
}
const size = (b) => { const u = ['B', 'KB', 'MB', 'GB', 'TB']; let i = 0; while (b >= 1024 && i < 4) { b /= 1024; i++; } return (i ? b.toFixed(b >= 100 ? 0 : 1) : b) + ' ' + u[i]; };
const kind = (f) => /^image\//.test(f.mime) && !/svg/.test(f.mime) ? 'image' : /^video\//.test(f.mime) ? 'video' : /^audio\//.test(f.mime) ? 'audio'
  : (f.mime === 'application/pdf' || f.mime === 'text/plain') ? 'doc' : 'file';
let current = null, files = [];

async function load(folder) {
  const r = await fetch(base + (folder ? `?folder=${folder}` : ''));
  const j = await r.json().catch(() => ({}));
  if (!r.ok) {
    $('title').textContent = 'Link not available';
    $('stats').textContent = j.error || 'This link is invalid or has been turned off.';
    $('grid').replaceChildren(); $('crumbs').replaceChildren(); $('zipBtn').hidden = true;
    return;
  }
  current = j.folder; files = j.files;
  document.title = `${j.name} · Garnatah`;
  $('title').textContent = j.name;
  $('stats').textContent = `${j.total.n} file${j.total.n === 1 ? '' : 's'} · ${size(j.total.bytes)}`;
  $('zipBtn').hidden = false;
  $('zipBtn').textContent = j.crumbs.length > 1 ? `Download “${j.crumbs[j.crumbs.length - 1].name}” (.zip)` : 'Download all (.zip)';
  $('crumbs').replaceChildren(...j.crumbs.flatMap((c, i) => [
    i ? el('span', { class: 'sep' }, '›') : null,
    i === j.crumbs.length - 1 ? el('span', {}, c.name) : el('a', { href: '#', onclick: (e) => { e.preventDefault(); go(i ? c.id : null); } }, c.name)]).filter(Boolean));
  const tiles = [];
  for (const f of j.folders) {
    tiles.push(el('div', { class: 'tile', onclick: () => go(f.id) },
      el('div', { class: 'tile-img folder' }, icon('folder', 'big')),
      el('div', { class: 'tile-name', title: f.name }, f.name), el('div', { class: 'tile-meta' }, 'Folder')));
  }
  j.files.forEach((f, idx) => {
    const box = el('div', { class: 'tile-img' });
    if (f.thumb) {
      const img = el('img', { class: 'tile-thumb', loading: 'lazy', alt: '', src: `${base}/thumb/${f.id}` });
      img.onerror = () => img.replaceWith(icon(kind(f) === 'image' ? 'image' : kind(f) === 'video' ? 'video' : 'file', 'big'));
      box.append(img);
      if (kind(f) === 'video') box.append(el('span', { class: 'play-badge' }, icon('play')));
    } else box.append(icon(kind(f) === 'audio' ? 'music' : kind(f) === 'doc' ? 'file' : 'file', 'big'));
    tiles.push(el('div', { class: 'tile', onclick: () => open(idx) }, box,
      el('div', { class: 'tile-name', title: f.name }, f.name),
      el('div', { class: 'tile-meta' }, size(f.size),
        el('a', { class: 'dl', href: `${base}/file/${f.id}`, title: 'Download', onclick: (e) => e.stopPropagation() }, icon('download')))));
  });
  $('grid').replaceChildren(...tiles);
  $('empty').hidden = tiles.length > 0;
}

function go(folder) {
  history.pushState({ folder }, '', folder ? `#${folder}` : location.pathname);
  load(folder);
}
window.onpopstate = (e) => load(e.state && e.state.folder);

function open(idx) {
  const f = files[idx], k = kind(f), src = `${base}/file/${f.id}?inline=1`;
  if (k === 'file') { location.href = `${base}/file/${f.id}`; return; }
  if (k === 'doc') { window.open(src, '_blank', 'noopener'); return; }
  const m = $('modal');
  const node = k === 'image' ? el('img', { src, alt: f.name }) : el(k === 'video' ? 'video' : 'audio', { src, controls: '', autoplay: '', loop: '' });
  const nav = (step) => {
    for (let i = idx + step; i >= 0 && i < files.length; i += step) if (kind(files[i]) === k) { open(i); return; }
  };
  m.replaceChildren(
    el('div', { class: 'viewer' },
      el('div', { class: 'viewer-bar' }, el('span', { class: 'nm' }, f.name),
        el('a', { class: 'btn', href: `${base}/file/${f.id}` }, 'Download'),
        el('button', { onclick: close }, 'Close')),
      el('div', { class: 'viewer-body' },
        el('button', { class: 'nav', onclick: (e) => { e.stopPropagation(); nav(-1); }, 'aria-label': 'Previous' }, '‹'),
        node,
        el('button', { class: 'nav', onclick: (e) => { e.stopPropagation(); nav(1); }, 'aria-label': 'Next' }, '›'))));
  m.classList.remove('hidden');
  m.onclick = (e) => { if (e.target === m) close(); };
  document.onkeydown = (e) => { if (e.key === 'Escape') close(); if (e.key === 'ArrowRight') nav(1); if (e.key === 'ArrowLeft') nav(-1); };
}
function close() { const m = $('modal'); m.classList.add('hidden'); m.replaceChildren(); document.onkeydown = null; }

$('zipBtn').onclick = () => { location.href = `${base}/zip${current ? `?folder=${current}` : ''}`; };
load(Number(location.hash.slice(1)) || null);
