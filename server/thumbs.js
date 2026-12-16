// Thumbnail generation for images and videos using ffmpeg.
// Thumbnails are small JPEGs cached in DATA_DIR/thumbs/<disk_name>.jpg.
// A "<disk_name>.none" marker records files that can't be thumbnailed, so we don't retry forever.
const { spawn, spawnSync } = require('child_process');
const path = require('path');
const fs = require('fs');

const SIZE = 320;           // longest edge in pixels
const MAX_JOBS = 2;         // ffmpeg processes at once (keeps the phone responsive)
const TIMEOUT_MS = 30000;

const THUMBABLE = (mime) => /^(image|video)\//.test(mime) && !/^image\/svg/.test(mime);

function create(dataDir, uploadDir) {
  const dir = path.join(dataDir, 'thumbs');
  fs.mkdirSync(dir, { recursive: true });

  const available = spawnSync('ffmpeg', ['-version'], { stdio: 'ignore' }).status === 0;
  if (!available) console.warn('[thumbs] ffmpeg not found — thumbnails disabled. Install with: pkg install ffmpeg');

  const thumbPath = (diskName) => path.join(dir, diskName + '.jpg');
  const nonePath = (diskName) => path.join(dir, diskName + '.none');

  // --- small job queue so a big upload batch doesn't spawn 50 ffmpegs ---
  let running = 0;
  const queue = [];
  const inflight = new Map(); // diskName -> Promise

  function pump() {
    while (running < MAX_JOBS && queue.length) {
      const job = queue.shift();
      running++;
      job().finally(() => { running--; pump(); });
    }
  }

  function runFfmpeg(args) {
    return new Promise((resolve) => {
      const p = spawn('ffmpeg', args, { stdio: 'ignore' });
      const t = setTimeout(() => p.kill('SIGKILL'), TIMEOUT_MS);
      p.on('close', (code) => { clearTimeout(t); resolve(code === 0); });
      p.on('error', () => { clearTimeout(t); resolve(false); });
    });
  }

  async function generate(file) {
    const src = path.join(uploadDir, file.disk_name);
    const out = thumbPath(file.disk_name);
    const tmp = out + '.tmp.jpg';
    const scale = `scale=${SIZE}:${SIZE}:force_original_aspect_ratio=decrease`;
    const common = ['-hide_banner', '-loglevel', 'error', '-y'];
    const tail = ['-frames:v', '1', '-vf', scale, '-q:v', '5', '-f', 'image2', tmp];

    let ok;
    if (file.mime.startsWith('video/')) {
      // Grab a frame 1s in (skips black intro frames); fall back to the very first frame for short clips.
      ok = await runFfmpeg([...common, '-ss', '1', '-i', src, ...tail]) && fs.existsSync(tmp);
      if (!ok) ok = await runFfmpeg([...common, '-i', src, ...tail]) && fs.existsSync(tmp);
    } else {
      ok = await runFfmpeg([...common, '-i', src, ...tail]) && fs.existsSync(tmp);
    }

    if (ok) fs.renameSync(tmp, out);
    else { fs.rmSync(tmp, { force: true }); fs.writeFileSync(nonePath(file.disk_name), ''); }
    return ok;
  }

  // Returns the thumbnail path, generating it if needed; null if not possible.
  function get(file) {
    if (!available || !THUMBABLE(file.mime)) return Promise.resolve(null);
    const p = thumbPath(file.disk_name);
    if (fs.existsSync(p)) return Promise.resolve(p);
    if (fs.existsSync(nonePath(file.disk_name))) return Promise.resolve(null);
    if (inflight.has(file.disk_name)) return inflight.get(file.disk_name);

    const promise = new Promise((resolve) => {
      queue.push(() => generate(file).then((ok) => resolve(ok ? p : null), () => resolve(null)));
      pump();
    }).finally(() => inflight.delete(file.disk_name));
    inflight.set(file.disk_name, promise);
    return promise;
  }

  // Fire-and-forget pre-generation right after upload.
  const warm = (file) => { get(file).catch(() => {}); };

  function remove(diskName) {
    fs.rm(thumbPath(diskName), { force: true }, () => {});
    fs.rm(nonePath(diskName), { force: true }, () => {});
  }

  return { available, get, warm, remove, canThumb: (mime) => available && THUMBABLE(mime) };
}

module.exports = { create };
