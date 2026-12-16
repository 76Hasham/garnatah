// Video "quality" versions (like YouTube's 720p / 480p), made with ffmpeg in the background.
// - probe(): reads width/height/duration/codec once and caches it in DATA_DIR/media/<disk>.json
// - lower-resolution H.264 MP4 copies are made on demand (the first time someone opens the video),
//   one at a time and at the lowest CPU priority, so the phone stays responsive.
// Files: DATA_DIR/media/<disk>_<height>.mp4 (ready), .part.mp4 (in progress), .fail (gave up)
const { spawn, spawnSync } = require('child_process');
const path = require('path');
const fs = require('fs');

const LADDER = [1080, 720, 480];          // versions offered below the original's quality

function create(dataDir, uploadDir) {
  const dir = path.join(dataDir, 'media');
  fs.mkdirSync(dir, { recursive: true });
  const has = (cmd) => spawnSync(cmd, ['-version'], { stdio: 'ignore' }).status === 0;
  const available = has('ffmpeg') && has('ffprobe');
  const nice = spawnSync('nice', ['-n', '19', 'true'], { stdio: 'ignore' }).status === 0;
  if (!available) console.warn('[media] ffmpeg/ffprobe not found — video quality options disabled.');

  const infoPath = (d) => path.join(dir, d + '.json');
  const outPath = (d, q) => path.join(dir, `${d}_${q}.mp4`);
  const partPath = (d, q) => path.join(dir, `${d}_${q}.part.mp4`);
  const failPath = (d, q) => path.join(dir, `${d}_${q}.fail`);

  // ---------- probe ----------
  const probing = new Map();
  function probe(file) {
    if (!available) return Promise.resolve(null);
    const ip = infoPath(file.disk_name);
    try { return Promise.resolve(JSON.parse(fs.readFileSync(ip, 'utf8'))); } catch {}
    if (probing.has(file.disk_name)) return probing.get(file.disk_name);
    const p = new Promise((resolve) => {
      const args = ['-v', 'error', '-select_streams', 'v:0', '-show_entries', 'stream=width,height,codec_name:stream_tags=rotate:stream_side_data=rotation:format=duration', '-of', 'json', path.join(uploadDir, file.disk_name)];
      const pr = spawn('ffprobe', args);
      let out = '';
      pr.stdout.on('data', (d) => { out += d; });
      const t = setTimeout(() => pr.kill('SIGKILL'), 20000);
      pr.on('error', () => { clearTimeout(t); resolve(null); });
      pr.on('close', () => {
        clearTimeout(t);
        try {
          const j = JSON.parse(out);
          const s = (j.streams || [])[0];
          if (!s) return resolve(null);
          let rot = Number((s.tags && s.tags.rotate) || 0);
          if (!rot && s.side_data_list) for (const sd of s.side_data_list) if (sd.rotation) rot = Number(sd.rotation);
          const turned = Math.abs(rot) % 180 === 90;
          const info = {
            width: turned ? s.height : s.width, height: turned ? s.width : s.height,
            codec: s.codec_name, duration: Number((j.format && j.format.duration) || 0),
          };
          info.quality = Math.min(info.width, info.height);         // "1080p" = the short side
          fs.writeFileSync(ip, JSON.stringify(info));
          resolve(info);
        } catch { resolve(null); }
      });
    }).finally(() => probing.delete(file.disk_name));
    probing.set(file.disk_name, p);
    return p;
  }

  // ---------- transcode queue (one at a time) ----------
  const queue = [];                 // { disk, q, info }
  const progress = new Map();       // "<disk>_<q>" -> 0..100
  let busy = false;

  function enqueue(disk, q, info) {
    const key = `${disk}_${q}`;
    if (progress.has(key) || queue.some((j) => j.disk === disk && j.q === q)) return;
    queue.push({ disk, q, info });
    pump();
  }

  function pump() {
    if (busy || !queue.length) return;
    const job = queue.shift();
    const key = `${job.disk}_${job.q}`;
    if (fs.existsSync(outPath(job.disk, job.q)) || fs.existsSync(failPath(job.disk, job.q))) return pump();
    busy = true;
    progress.set(key, 0);
    const portrait = job.info.height > job.info.width;
    const scale = portrait ? `scale=${job.q}:-2` : `scale=-2:${job.q}`;
    const ff = ['-hide_banner', '-loglevel', 'error', '-y', '-i', path.join(uploadDir, job.disk),
      '-map', '0:v:0', '-map', '0:a:0?', '-vf', scale, '-c:v', 'libx264', '-preset', 'veryfast', '-crf', job.q >= 1080 ? '23' : '25',
      '-pix_fmt', 'yuv420p', '-profile:v', 'high', '-threads', '2', '-c:a', 'aac', '-b:a', '128k', '-ac', '2',
      '-movflags', '+faststart', '-progress', 'pipe:1', '-nostats', partPath(job.disk, job.q)];
    const p = nice ? spawn('nice', ['-n', '19', 'ffmpeg', ...ff]) : spawn('ffmpeg', ff);
    const limit = Math.max(10 * 60e3, (job.info.duration || 600) * 8000);   // give up if it's hopelessly slow
    const t = setTimeout(() => p.kill('SIGKILL'), limit);
    p.stdout.on('data', (d) => {
      const m = /out_time_(?:us|ms)=(\d+)/.exec(String(d));
      if (m && job.info.duration) progress.set(key, Math.min(99, Math.round(Number(m[1]) / 1e6 / job.info.duration * 100)));
    });
    const done = (ok) => {
      clearTimeout(t);
      if (ok) fs.renameSync(partPath(job.disk, job.q), outPath(job.disk, job.q));
      else { fs.rmSync(partPath(job.disk, job.q), { force: true }); fs.writeFileSync(failPath(job.disk, job.q), ''); }
      progress.delete(key);
      busy = false;
      pump();
    };
    p.on('error', () => done(false));
    p.on('close', (code) => done(code === 0 && fs.existsSync(partPath(job.disk, job.q))));
  }

  // ---------- public ----------
  /** Info + the versions on offer. Starts making missing versions when `start` is true. */
  async function describe(file, start = true) {
    const info = await probe(file);
    if (!info) return null;
    const variants = [];
    for (const q of [...LADDER].reverse()) {          // make the small (quick) versions first
      if (q >= info.quality) continue;
      const ready = fs.existsSync(outPath(file.disk_name, q));
      const failed = !ready && fs.existsSync(failPath(file.disk_name, q));
      const key = `${file.disk_name}_${q}`;
      if (!ready && !failed && start) enqueue(file.disk_name, q, info);
      variants.push({ q, ready, failed, progress: ready ? 100 : (progress.get(key) || 0), queued: !ready && !failed && !progress.has(key) });
    }
    // An original the phone may not decode (HEVC/AV1/VP9) still gets a 1080p H.264 copy.
    if (info.codec !== 'h264' && info.quality >= 1080 && !variants.some((v) => v.q === 1080)) {
      const q = 1080, ready = fs.existsSync(outPath(file.disk_name, q)), failed = !ready && fs.existsSync(failPath(file.disk_name, q));
      if (!ready && !failed && start) enqueue(file.disk_name, q, info);
      variants.push({ q, ready, failed, progress: ready ? 100 : (progress.get(`${file.disk_name}_${q}`) || 0), compat: true });
    }
    variants.sort((a, b) => b.q - a.q);
    return { ...info, variants };
  }

  const variantPath = (file, q) => {
    const p = outPath(file.disk_name, Number(q));
    return fs.existsSync(p) ? p : null;
  };

  function remove(disk) {
    for (const q of LADDER) for (const p of [outPath(disk, q), partPath(disk, q), failPath(disk, q)]) fs.rm(p, { force: true }, () => {});
    fs.rm(infoPath(disk), { force: true }, () => {});
  }

  function usage() {
    let n = 0;
    try { for (const f of fs.readdirSync(dir)) { try { n += fs.statSync(path.join(dir, f)).size; } catch {} } } catch {}
    return n;
  }

  return { available, describe, variantPath, remove, usage };
}

module.exports = { create };
