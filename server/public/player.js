// Garnatah built-in media viewer for the website (same features as the Android app):
// videos & music: quality menu (Auto / Original / 1080p / 720p / 480p), -5s / +5s, previous / next in the
// folder's current sort order, repeat this video (default) / play all / off, speed, picture-in-picture,
// fullscreen, volume, keyboard shortcuts.  Photos: zoom (wheel, double-click, pinch), drag, previous / next.
/* global el, icon, size, toast */
const MV = (() => {
  const SPEEDS = [0.5, 0.75, 1, 1.25, 1.5, 2];
  const REPEAT = [['one', '1', 'Repeat this video'], ['all', 'All', 'Play the folder in order'], ['off', 'Off', 'Stop at the end']];
  const store = { get: (k, d) => { try { return localStorage.getItem('mv-' + k) ?? d; } catch { return d; } },
                  set: (k, v) => { try { localStorage.setItem('mv-' + k, v); } catch {} } };
  let root, list = [], idx = 0, kind = 'media', media = null, info = null, playingQ = 0, pollT = 0, hideT = 0, seq = 0, triedFallback = false;
  let repeat = store.get('repeat', 'one'), quality = store.get('quality', 'auto'), speed = 1;
  const isVideo = (f) => (f.mime || '').startsWith('video/');
  const fmt = (s) => { s = Math.max(0, Math.floor(s || 0)); const h = Math.floor(s / 3600), m = Math.floor(s / 60) % 60, x = s % 60;
    return h ? `${h}:${String(m).padStart(2, '0')}:${String(x).padStart(2, '0')}` : `${m}:${String(x).padStart(2, '0')}`; };
  const btn = (name, title, onclick, cls = '') => el('button', { class: 'mv-btn ' + cls, title, 'aria-label': title, onclick: (e) => { e.stopPropagation(); onclick(e); } }, icon(name));
  const chip = (text, title, onclick) => el('button', { class: 'mv-chip', title, onclick: (e) => { e.stopPropagation(); onclick(e); } }, text);
  const $q = (s) => root.querySelector(s);

  function open(items, start, type) {
    list = items; idx = start; kind = type;
    close(true);
    root = el('div', { class: 'mv', tabindex: '-1' });
    document.body.append(root);
    document.body.classList.add('mv-open');
    addEventListener('keydown', keys);
    show();
    root.focus();
  }

  function close(keepOpen) {
    clearTimeout(hideT); clearInterval(pollT); seq++;
    if (media) { try { media.pause(); media.removeAttribute('src'); media.load(); } catch {} media = null; }
    if (document.pictureInPictureElement) document.exitPictureInPicture().catch(() => {});
    if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
    if (root && !keepOpen) { root.remove(); root = null; document.body.classList.remove('mv-open'); removeEventListener('keydown', keys); }
    else if (root) root.replaceChildren();
  }

  // ---------------------------------------------------------------- layout
  function topBar(f) {
    return el('div', { class: 'mv-top' },
      el('div', { class: 'mv-title' }, el('div', { class: 'mv-name', title: f.name }, f.name), el('div', { class: 'mv-sub', id: 'mvSub' }, '')),
      el('a', { class: 'mv-btn', href: `/api/files/${f.id}`, title: 'Download', 'aria-label': 'Download', onclick: (e) => e.stopPropagation() }, icon('download')),
      btn('x', 'Close (Esc)', () => close()));
  }

  function show() {
    seq++; clearInterval(pollT); info = null; triedFallback = false;
    const f = list[idx];
    root.replaceChildren();
    if (kind === 'photo') return showPhoto(f);
    showMedia(f);
  }

  function step(d) {
    let n = idx + d;
    if (n >= list.length) { if (kind !== 'photo' && repeat === 'all') n = 0; else return toast(kind === 'photo' ? 'That’s the last photo in this folder' : 'That’s the last one in this folder'); }
    if (n < 0) return toast('That’s the first one in this folder');
    idx = n; show();
  }

  // ---------------------------------------------------------------- photos
  function showPhoto(f) {
    const img = el('img', { class: 'mv-photo', alt: f.name, draggable: 'false' });
    const stage = el('div', { class: 'mv-stage photo' }, img);
    const spinner = el('div', { class: 'mv-spin' });
    stage.append(spinner);
    if (f.thumb) img.src = `/api/files/${f.id}/thumb`;
    const full = new Image();
    full.onload = () => { img.src = full.src; spinner.remove(); };
    full.onerror = () => { spinner.remove(); stage.append(el('div', { class: 'mv-note' }, 'This photo format can’t be shown in the browser. Use Download.')); };
    full.src = `/api/files/${f.id}?inline=1`;
    if (idx + 1 < list.length) { const pre = new Image(); pre.src = `/api/files/${list[idx + 1].id}?inline=1`; }
    // zoom + pan
    let z = 1, x = 0, y = 0, drag = null;
    const apply = () => { img.style.transform = `translate(${x}px, ${y}px) scale(${z})`; img.style.cursor = z > 1 ? 'grab' : 'zoom-in'; };
    const zoomAt = (nz, cx, cy) => {
      const r = img.getBoundingClientRect(), ox = cx - (r.left + r.width / 2), oy = cy - (r.top + r.height / 2);
      nz = Math.min(6, Math.max(1, nz)); const k = nz / z;
      x = nz === 1 ? 0 : x - ox * (k - 1); y = nz === 1 ? 0 : y - oy * (k - 1); z = nz; apply();
    };
    stage.onwheel = (e) => { e.preventDefault(); zoomAt(z * (e.deltaY < 0 ? 1.2 : 1 / 1.2), e.clientX, e.clientY); };
    stage.ondblclick = (e) => zoomAt(z > 1 ? 1 : 2.5, e.clientX, e.clientY);
    stage.onpointerdown = (e) => { if (z > 1) { drag = { sx: e.clientX - x, sy: e.clientY - y }; stage.setPointerCapture(e.pointerId); } else drag = { swipe: e.clientX }; };
    stage.onpointermove = (e) => { if (drag && drag.sx !== undefined) { x = e.clientX - drag.sx; y = e.clientY - drag.sy; apply(); } };
    stage.onpointerup = (e) => { if (drag && drag.swipe !== undefined && Math.abs(e.clientX - drag.swipe) > 60) step(e.clientX < drag.swipe ? 1 : -1); drag = null; };
    stage.onclick = (e) => { if (e.target === stage) close(); };
    apply();
    root.append(topBar(f), stage,
      el('div', { class: 'mv-side left' }, btn('prev', 'Previous photo (←)', () => step(-1))),
      el('div', { class: 'mv-side right' }, btn('next', 'Next photo (→)', () => step(1))));
    $q('#mvSub').textContent = `${idx + 1} of ${list.length} · ${size(f.size)}`;
  }

  // ---------------------------------------------------------------- video / music
  function showMedia(f) {
    const vid = isVideo(f);
    const m = media = el(vid ? 'video' : 'audio', { class: 'mv-video', playsinline: '', preload: 'metadata' });   // m stays valid even after close
    m.volume = Number(store.get('volume', '1'));
    m.muted = store.get('muted', '0') === '1';
    const stage = el('div', { class: 'mv-stage' + (vid ? '' : ' audio') }, vid ? m : el('div', { class: 'mv-art' }, icon('music')), vid ? null : m);
    const spinner = el('div', { class: 'mv-spin' });
    const note = el('div', { class: 'mv-note hidden' });
    const bubble = el('div', { class: 'mv-bubble' });
    stage.append(spinner, note, bubble);

    const seek = el('input', { type: 'range', class: 'mv-seek', min: '0', max: '1000', value: '0', 'aria-label': 'Position' });
    const buffered = el('div', { class: 'mv-buf' });
    const tNow = el('span', { class: 'mv-time' }, '0:00'), tTot = el('span', { class: 'mv-time' }, '0:00');
    const playB = btn('pause', 'Play / pause (Space)', toggle, 'big');
    const skipB = (d) => { const b = btn(d < 0 ? 'rewind' : 'forward', d < 0 ? 'Back 5 seconds (←)' : 'Forward 5 seconds (→)', () => skip(d), 'skip'); b.append(el('span', { class: 'mv-five' }, '5')); return b; };
    const repB = chip('', 'Repeat', () => { const i = REPEAT.findIndex((r) => r[0] === repeat); repeat = REPEAT[(i + 1) % REPEAT.length][0]; store.set('repeat', repeat); applyRepeat(); flash(REPEAT.find((r) => r[0] === repeat)[2]); });
    repB.prepend(icon('repeat'));
    const spdB = chip('1x', 'Playback speed', (e) => menu(e.currentTarget, SPEEDS.map((s) => [`${s}x${s === 1 ? ' (normal)' : ''}`, s === speed, () => { speed = s; m.playbackRate = s; spdB.textContent = `${s}x`; }])));
    const qB = chip('Auto', 'Quality', (e) => qualityMenu(e.currentTarget));
    const muteB = btn(m.muted ? 'mute' : 'volume', 'Mute (M)', () => { m.muted = !m.muted; });
    const vol = el('input', { type: 'range', class: 'mv-vol', min: '0', max: '1', step: '0.05', value: String(m.volume), 'aria-label': 'Volume' });
    vol.oninput = () => { m.volume = Number(vol.value); m.muted = m.volume === 0; };
    const extra = [];
    if (vid && document.pictureInPictureEnabled) extra.push(btn('pip', 'Picture in picture (P)', pip));
    if (vid) extra.push(btn('fullscreen', 'Fullscreen (F)', fullscreen));

    const controls = el('div', { class: 'mv-controls' },
      el('div', { class: 'mv-seekrow' }, tNow, el('div', { class: 'mv-seekwrap' }, buffered, seek), tTot),
      el('div', { class: 'mv-row' },
        el('div', { class: 'mv-left' }, repB, spdB),
        el('div', { class: 'mv-center' }, btn('prev', 'Previous (Shift+P)', () => step(-1)), skipB(-5), playB, skipB(5), btn('next', 'Next (Shift+N)', () => step(1))),
        el('div', { class: 'mv-right' }, muteB, vol, qB, ...extra)));
    root.append(topBar(f), stage, controls);

    // events
    const upd = () => {
      const d = m.duration || 0;
      if (!seek.dragging) seek.value = d ? String(Math.round(m.currentTime / d * 1000)) : '0';
      tNow.textContent = fmt(m.currentTime); tTot.textContent = fmt(d);
      try { const b = m.buffered; if (b.length && d) buffered.style.width = (b.end(b.length - 1) / d * 100) + '%'; } catch {}
    };
    m.ontimeupdate = upd; m.ondurationchange = upd; m.onprogress = upd;
    seek.oninput = () => { seek.dragging = true; tNow.textContent = fmt((m.duration || 0) * seek.value / 1000); };
    seek.onchange = () => { seek.dragging = false; if (m.duration) m.currentTime = m.duration * seek.value / 1000; };
    m.onwaiting = () => spinner.classList.remove('hidden');
    m.onplaying = () => { spinner.classList.add('hidden'); note.classList.add('hidden'); };
    m.oncanplay = () => spinner.classList.add('hidden');
    m.onplay = m.onpause = () => { playB.replaceChildren(icon(m.paused ? 'play' : 'pause')); wake(); };
    m.onvolumechange = () => { muteB.replaceChildren(icon(m.muted || m.volume === 0 ? 'mute' : 'volume')); vol.value = String(m.muted ? 0 : m.volume);
      store.set('volume', String(m.volume)); store.set('muted', m.muted ? '1' : '0'); };
    m.onended = () => { if (repeat === 'all') step(1); };
    m.onerror = () => onError();
    root.onmousemove = wake;
    stage.onclick = (e) => { if (e.target === stage || e.target === m) toggle(); };
    stage.ondblclick = (e) => {
      const r = stage.getBoundingClientRect(), p = (e.clientX - r.left) / r.width;
      if (p < 0.35) skip(-5); else if (p > 0.65) skip(5); else if (vid) fullscreen();
    };

    function flash(t) { bubble.textContent = t; bubble.classList.remove('show'); void bubble.offsetWidth; bubble.classList.add('show'); }
    function skip(d) { if (!isFinite(m.duration)) return; m.currentTime = Math.min(m.duration, Math.max(0, m.currentTime + d)); flash(d > 0 ? '+5 s' : '−5 s'); }
    function toggle() { if (m.paused) m.play().catch(() => {}); else m.pause(); }
    function applyRepeat() { m.loop = repeat === 'one'; const r = REPEAT.find((x) => x[0] === repeat); repB.lastChild.textContent = r[1]; repB.title = r[2]; repB.classList.toggle('dim', repeat === 'off'); }
    repB.append(document.createTextNode(''));
    applyRepeat();
    MV._skip = skip; MV._toggle = toggle; MV._flash = flash;

    function setSub() {
      const q = playingQ ? `${playingQ}p` : (info && info.quality ? `${info.quality}p` : '');
      $q('#mvSub').textContent = `${idx + 1} of ${list.length}${vid && q ? ' · ' + q : ''} · ${size(f.size)}`;
      const pref = quality === 'auto' ? 'Auto' : quality === 'orig' ? 'Original' : quality + 'p';
      qB.textContent = !vid ? 'Audio' : quality === 'auto' && q ? `Auto · ${q}` : (q && quality !== 'auto' ? q : pref);
      qB.disabled = !vid;
    }

    function load(q, at) {
      const mySeq = seq;
      playingQ = q;
      const t = at || 0, wasPaused = m.paused && m.currentTime > 0;
      m.src = q ? `/api/files/${f.id}/stream?q=${q}` : `/api/files/${f.id}?inline=1`;
      m.playbackRate = speed;
      m.onloadedmetadata = () => { if (mySeq !== seq) return; if (t) m.currentTime = t; m.playbackRate = speed; if (!wasPaused) m.play().catch(() => {}); };
      setSub();
    }

    function bestReady(max) {
      let best = 0;
      for (const v of (info && info.variants) || []) if (v.ready && v.q <= max && v.q > best) best = v.q;
      return best;
    }
    function resolve() {
      if (quality === 'orig') return 0;
      if (quality === 'auto') {
        const c = navigator.connection || {};
        const light = c.saveData || /(^|-)(2g|3g)$/.test(c.effectiveType || '') || c.type === 'cellular';
        return light ? bestReady(720) : 0;
      }
      return bestReady(Number(quality));
    }
    function fetchInfo(first) {
      const mySeq = seq;
      fetch(`/api/files/${f.id}/media`).then((r) => r.ok ? r.json() : null).then((j) => {
        if (mySeq !== seq || !j) { if (first && mySeq === seq && !m.src) load(0); return; }
        info = j;
        const pending = (j.variants || []).some((v) => !v.ready && !v.failed);
        clearInterval(pollT);
        if (pending) pollT = setInterval(() => fetchInfo(false), 4000);
        if (MV._waiting) {
          const b = bestReady(10000);
          if (b) { MV._waiting = false; note.classList.add('hidden'); load(b, 0); }
          else { const p = (j.variants || []).find((v) => !v.ready && !v.failed); note.textContent = `Preparing a version your browser can play… ${p ? p.progress : 0}%`; note.classList.remove('hidden'); }
        } else if (first) {
          const want = resolve();
          if (!m.src || want !== playingQ) load(want, m.currentTime || 0);
        }
        setSub();
      }).catch(() => { if (first && mySeq === seq && !m.src) load(0); });
    }
    function onError() {
      spinner.classList.add('hidden');
      if (!triedFallback && playingQ === 0 && vid) {
        triedFallback = true;
        const b = bestReady(10000);
        if (b) { flash(`Switching to ${b}p (your browser can’t play the original)`); return load(b, m.currentTime || 0); }
        MV._waiting = true;
        note.textContent = 'Your browser can’t play the original format. Preparing a compatible version on the server…';
        note.classList.remove('hidden');
        return fetchInfo(false);
      }
      note.textContent = 'Playback stopped. Check your connection, or use Download.';
      note.classList.remove('hidden');
    }
    function qualityMenu(anchor) {
      if (!vid) return;
      const items = [['Auto (best on fast connections)', quality === 'auto', () => setQ('auto')],
                     [info && info.quality ? `Original · ${info.quality}p` : 'Original', quality === 'orig', () => setQ('orig')]];
      for (const v of (info && info.variants) || []) {
        const state = v.ready ? '' : v.failed ? ' (not available)' : ` (preparing ${v.progress}%)`;
        items.push([`${v.q}p${v.compat ? ' (compatible)' : ''}${state}`, quality === String(v.q), () => {
          if (!v.ready) return toast(v.failed ? `${v.q}p couldn’t be made for this video.` : `${v.q}p is still being prepared (${v.progress}%). Try again in a little while.`);
          setQ(String(v.q));
        }]);
      }
      if (!info) items.push(['Checking which qualities exist…', false, null]);
      else if (!(info.variants || []).length) items.push(['No smaller versions (already low resolution)', false, null]);
      menu(anchor, items);
      fetchInfo(false);
    }
    function setQ(q) { quality = q; store.set('quality', q); const want = resolve(); if (want !== playingQ) load(want, m.currentTime || 0); setSub(); }
    async function pip() { try { if (document.pictureInPictureElement) await document.exitPictureInPicture(); else await m.requestPictureInPicture(); } catch { toast('Picture in picture isn’t available here'); } }
    function fullscreen() { if (document.fullscreenElement) document.exitFullscreen(); else root.requestFullscreen && root.requestFullscreen().catch(() => {}); }
    MV._pip = pip; MV._fullscreen = fullscreen;

    // start: original immediately (no waiting), check versions in the background
    MV._waiting = false;
    if (vid && quality !== 'auto' && quality !== 'orig') fetchInfo(true); else { load(0); if (vid) fetchInfo(true); }
    setSub();
    wake();
  }

  function wake() {
    if (!root) return;
    root.classList.remove('idle');
    clearTimeout(hideT);
    if (media && !media.paused && kind !== 'photo') hideT = setTimeout(() => root && root.classList.add('idle'), 3000);
  }

  function menu(anchor, items) {
    document.querySelectorAll('.mv-menu').forEach((m) => m.remove());
    const m = el('div', { class: 'mv-menu' }, ...items.map(([label, on, fn]) =>
      el('button', { class: on ? 'on' : null, disabled: fn ? null : '', onclick: (e) => { e.stopPropagation(); m.remove(); fn && fn(); } }, label)));
    root.append(m);
    const r = anchor.getBoundingClientRect();
    m.style.right = Math.max(8, innerWidth - r.right) + 'px';
    m.style.bottom = (innerHeight - r.top + 8) + 'px';
    setTimeout(() => addEventListener('click', function off() { m.remove(); removeEventListener('click', off); }), 0);
  }

  function keys(e) {
    if (!root || e.target.closest('input[type=text], textarea')) return;
    const k = e.key;
    if (k === 'Escape') { if (document.querySelector('.mv-menu')) document.querySelector('.mv-menu').remove(); else close(); return; }
    if (kind === 'photo') {
      if (k === 'ArrowRight') step(1); else if (k === 'ArrowLeft') step(-1); else return;
      e.preventDefault(); return;
    }
    if (!media) return;
    if (k === ' ' || k === 'k') MV._toggle();
    else if (k === 'ArrowRight' || k === 'l') MV._skip(5);
    else if (k === 'ArrowLeft' || k === 'j') MV._skip(-5);
    else if (k === 'ArrowUp') media.volume = Math.min(1, media.volume + 0.1);
    else if (k === 'ArrowDown') media.volume = Math.max(0, media.volume - 0.1);
    else if (k === 'm') media.muted = !media.muted;
    else if (k === 'f') MV._fullscreen();
    else if (k === 'p') MV._pip();
    else if (k === 'N') step(1);
    else if (k === 'P') step(-1);
    else return;
    e.preventDefault(); wake();
  }

  return { open, close, isOpen: () => !!root };
})();
