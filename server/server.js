// PhoneDrive — a small self-hosted cloud drive.
// Runs on an Android phone (Termux) and is exposed to the internet with Cloudflare Tunnel.
// Load settings from .env (KEY=value per line) before anything reads process.env.
(function loadEnv() {
  const file = require('path').join(__dirname, '.env');
  if (!require('fs').existsSync(file)) return;
  const fileVals = {};
  for (const line of require('fs').readFileSync(file, 'utf8').split(/\r?\n/)) {
    const m = line.match(/^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*?)\s*$/);
    if (!m || line.trim().startsWith('#')) continue;
    let v = m[2];
    if ((v.startsWith('"') && v.endsWith('"')) || (v.startsWith("'") && v.endsWith("'"))) v = v.slice(1, -1);
    fileVals[m[1]] = v;                       // if a key appears twice, the LAST line wins
  }
  for (const [k, v] of Object.entries(fileVals)) if (process.env[k] === undefined) process.env[k] = v;
})();

process.env.NODE_ENV = process.env.NODE_ENV || 'production';   // production mode: no debug output, no stack traces to users
const express = require('express');
const cookieParser = require('cookie-parser');
const multer = require('multer');
const bcrypt = require('bcryptjs');
const crypto = require('crypto');
const path = require('path');
const fs = require('fs');
const { pipeline, Transform } = require('stream');
const { openDb } = require('./db');
const Thumbs = require('./thumbs');
const Media = require('./media');
const Mailer = require('./mailer');
const yazl = require('yazl');
const QRCode = require('qrcode');
const Sec = require('./security');

// ---------- config (override with environment variables) ----------
const PORT          = Number(process.env.PORT || 3000);
const HOST          = process.env.HOST || '127.0.0.1'; // set 0.0.0.0 to allow LAN access
const DATA_DIR      = path.resolve(process.env.DATA_DIR || path.join(__dirname, 'data'));
const UPLOAD_DIR    = path.join(DATA_DIR, 'uploads');
const TMP_DIR       = path.join(DATA_DIR, 'tmp');
const PARTS_DIR     = path.join(DATA_DIR, 'parts');   // chunked uploads in progress
// Lock down the secrets on disk: only this app's user can read the data folder, the database and .env.
function lockDown() {
  for (const [p, mode] of [[DATA_DIR, 0o700], [path.join(DATA_DIR, 'drive.db'), 0o600], [path.join(__dirname, '.env'), 0o600]]) {
    try { if (fs.existsSync(p)) fs.chmodSync(p, mode); } catch {}
  }
}
const CHUNK_MAX     = 16 * 1024 ** 2;                 // largest chunk accepted (client sends 8 MB)
const MAX_BIG_FILE  = Number(process.env.MAX_FILE_GB || 20) * 1024 ** 3; // per-file cap for chunked uploads
const QUOTA_BYTES   = Math.floor(Number(process.env.DEFAULT_QUOTA_GB || 5) * 1024 ** 3);
const MAX_FILE      = Number(process.env.MAX_FILE_MB || 100) * 1024 ** 2;
const ALLOW_SIGNUP  = (process.env.ALLOW_SIGNUP || 'true') === 'true';
const SESSION_DAYS  = 30;
const TRASH_DAYS    = Number(process.env.TRASH_DAYS || 30);   // Trash is emptied automatically after this
const REQUIRE_VERIFY = (process.env.REQUIRE_VERIFY || 'true') === 'true'; // new accounts must confirm their email
const PUBLIC_URL    = (process.env.PUBLIC_URL || '').replace(/\/$/, '');  // e.g. https://drive.example.com

fs.mkdirSync(UPLOAD_DIR, { recursive: true });
fs.mkdirSync(TMP_DIR, { recursive: true });
fs.mkdirSync(PARTS_DIR, { recursive: true });
const db = openDb(DATA_DIR);
lockDown();
const thumbs = Thumbs.create(DATA_DIR, UPLOAD_DIR);
const media = Media.create(DATA_DIR, UPLOAD_DIR);
const withThumb = (f) => ({ ...f, thumb: thumbs.canThumb(f.mime) });
const mailer = Mailer.create();

const app = express();
app.set('trust proxy', 'loopback'); // cloudflared connects from localhost
app.disable('x-powered-by');
// Extra domain names (e.g. www. or an old drive. address) redirect to the main PUBLIC_URL.
const PUBLIC_HOST = PUBLIC_URL ? new URL(PUBLIC_URL).host : null;
app.use((req, res, next) => {
  const host = String(req.get('host') || '').toLowerCase();
  const local = /^(localhost|127\.|\[::1\]|\d+\.\d+\.\d+\.\d+)/.test(host);
  if (PUBLIC_HOST && host && !local && host !== PUBLIC_HOST && (req.method === 'GET' || req.method === 'HEAD')) {
    return res.redirect(301, PUBLIC_URL + req.originalUrl);
  }
  next();
});
app.use(express.json({ limit: '100kb' }));
app.use(cookieParser());

// Security headers
app.use((req, res, next) => {
  res.set({
    'X-Content-Type-Options': 'nosniff',
    'X-Frame-Options': 'DENY',
    'Referrer-Policy': 'same-origin',
    'Content-Security-Policy': "default-src 'self'; img-src 'self' blob: data:; media-src 'self' blob:; style-src 'self' 'unsafe-inline'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'",
    'Permissions-Policy': 'camera=(), microphone=(), geolocation=(), payment=(), usb=()',
    'Cross-Origin-Opener-Policy': 'same-origin',
    'Cross-Origin-Resource-Policy': 'same-origin',
    'X-Permitted-Cross-Domain-Policies': 'none',
  });
  if (req.secure) res.set('Strict-Transport-Security', 'max-age=31536000; includeSubDomains'); // browsers stick to HTTPS for a year
  if (req.path.startsWith('/api/')) res.set('Cache-Control', 'no-store');
  next();
});

// Simple per-IP rate limits (fixed one-minute / one-hour windows, in memory).
const buckets = new Map();
function overLimit(key, max, windowMs) {
  const t = Date.now();
  let b = buckets.get(key);
  if (!b || t - b.start > windowMs) { b = { start: t, n: 0 }; buckets.set(key, b); }
  return ++b.n > max;
}
setInterval(() => { const t = Date.now(); for (const [k, b] of buckets) if (t - b.start > 3600e3) buckets.delete(k); }, 600e3).unref();
// Public share links: cap requests, and block an IP that keeps trying links that don't exist (guessing).
app.use(['/api/public', '/s/', '/f/'], (req, res, next) => {
  const ip = req.get('cf-connecting-ip') || req.ip;
  if (overLimit('pub:' + ip, 300, 60e3)) return res.status(429).json({ error: 'Too many requests — slow down a little' });
  const bad = buckets.get('badlink:' + ip);
  if (bad && bad.n >= 30 && Date.now() - bad.start < 3600e3) return res.status(429).json({ error: 'Too many invalid links. Try again later.' });
  next();
});
const badLink = (req) => overLimit('badlink:' + (req.get('cf-connecting-ip') || req.ip), 1e9, 3600e3);
app.use('/api', (req, res, next) => {
  if (overLimit('api:' + (req.get('cf-connecting-ip') || req.ip), 900, 60e3)) return res.status(429).json({ error: 'Too many requests — slow down a little' });
  next();
});

// ---------- helpers ----------
const now = () => Date.now();
const token = (n = 32) => crypto.randomBytes(n).toString('base64url');
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const clientIp = (req) => req.get('cf-connecting-ip') || req.ip;

function cleanName(name) {
  name = String(name || '').replace(/[\/\\\0]/g, '_').trim();
  return name.slice(0, 255);
}

function fail(res, status, error) { return res.status(status).json({ error }); }

// Sessions: the browser gets a random token; the database only keeps its SHA-256.
const hashTok = (t) => crypto.createHash('sha256').update(String(t)).digest('hex');
function setSession(res, req, userId) {
  db.prepare('UPDATE users SET last_login=? WHERE id=?').run(now(), userId);
  const t = token();
  db.prepare('INSERT INTO sessions(token,user_id,expires_at,created_at,last_seen,ip,ua) VALUES(?,?,?,?,?,?,?)')
    .run(hashTok(t), userId, now() + SESSION_DAYS * 864e5, now(), now(), clientIp(req), String(req.get('user-agent') || '').slice(0, 300));
  res.cookie('sid', t, {
    httpOnly: true, sameSite: 'lax', secure: req.secure,
    maxAge: SESSION_DAYS * 864e5, path: '/',
  });
}

// Security log: sign-ins, password/2FA changes, admin actions.
function logEvent(req, userId, email, type, detail) {
  try {
    db.prepare('INSERT INTO security_events(user_id,email,type,detail,ip,ua,created_at) VALUES(?,?,?,?,?,?,?)')
      .run(userId || null, email || null, type, detail || null, req ? clientIp(req) : null, req ? String(req.get('user-agent') || '').slice(0, 300) : null, now());
  } catch (e) { console.error('[log]', e.message); }
}

// Very small in-memory login throttle: 10 failures / 15 min per IP.
const failures = new Map();
function throttled(ip) {
  const f = failures.get(ip);
  if (!f) return false;
  if (now() - f.first > 15 * 60e3) { failures.delete(ip); return false; }
  return f.count >= 10;
}
function noteFailure(ip) {
  const f = failures.get(ip) || { count: 0, first: now() };
  f.count++; failures.set(ip, f);
}

// Auth middleware
function auth(req, res, next) {
  const t = req.cookies.sid;
  if (!t) return fail(res, 401, 'Not logged in');
  const h = hashTok(t);
  const row = db.prepare(`
    SELECT u.id, u.email, u.quota_bytes, u.used_bytes, u.is_admin, u.disabled, u.totp_secret, u.clip_enabled, s.expires_at, s.last_seen
    FROM sessions s JOIN users u ON u.id = s.user_id WHERE s.token = ?`).get(h);
  if (!row || row.expires_at < now()) return fail(res, 401, 'Session expired');
  if (row.disabled) { db.prepare('DELETE FROM sessions WHERE token=?').run(h); return fail(res, 401, 'This account has been disabled'); }
  if (!row.last_seen || now() - row.last_seen > 5 * 60e3) {
    db.prepare('UPDATE sessions SET last_seen=?, ip=? WHERE token=?').run(now(), clientIp(req), h);
  }
  req.user = row;
  req.sessionHash = h;
  next();
}

// The Android app's HTTP client can't send PATCH: it sends POST + X-HTTP-Method-Override: PATCH.
app.use('/api', (req, res, next) => {
  if (req.method === 'POST' && String(req.get('x-http-method-override') || '').toUpperCase() === 'PATCH') req.method = 'PATCH';
  next();
});

// CSRF guard: every state-changing API call must carry a custom header,
// which a cross-site form/page cannot send.
app.use('/api', (req, res, next) => {
  if (req.method !== 'GET') {
    if (req.get('x-drive') !== '1') return fail(res, 403, 'Bad request origin');
    const origin = req.get('origin');
    if (origin) { try { if (new URL(origin).host !== req.get('host')) return fail(res, 403, 'Bad request origin'); } catch { return fail(res, 403, 'Bad request origin'); } }
  }
  next();
});

function ownFolder(userId, folderId, { allowTrashed = false } = {}) {
  if (folderId == null || folderId === '' || folderId === 'root') return null;
  const f = db.prepare('SELECT * FROM folders WHERE id=? AND user_id=?').get(Number(folderId), userId);
  if (!f) throw Object.assign(new Error('Folder not found'), { status: 404 });
  if (!allowTrashed && deadFolders(userId).has(f.id)) throw Object.assign(new Error('That folder is in the Trash'), { status: 404 });
  return f;
}

// Folders that are in the Trash, plus everything inside them ("dead" = hidden from normal views).
function deadFolders(userId) {
  return new Set(db.prepare(`
    WITH RECURSIVE dead(id) AS (
      SELECT id FROM folders WHERE user_id=? AND trashed_at IS NOT NULL
      UNION SELECT f.id FROM folders f JOIN dead d ON f.parent_id = d.id)
    SELECT id FROM dead`).all(userId).map((r) => r.id));
}
const fileAlive = (f, dead) => f.trashed_at == null && !(f.folder_id && dead.has(f.folder_id));
const folderAlive = (f, dead) => !dead.has(f.id);

// All folder ids inside a folder (including itself).
function subtreeIds(folderId) {
  return db.prepare(`WITH RECURSIVE t(id) AS (SELECT ? UNION SELECT f.id FROM folders f JOIN t ON f.parent_id = t.id) SELECT id FROM t`)
    .all(folderId).map((r) => r.id);
}

// Find or create a chain of sub-folders ("Photos/2024/June") under parentId; returns the last folder's id.
function ensurePath(userId, parentId, relPath) {
  let cur = parentId;
  for (const raw of String(relPath || '').split('/')) {
    const name = cleanName(raw);
    if (!name || name === '.' || name === '..') continue;
    const hit = db.prepare('SELECT id FROM folders WHERE user_id=? AND parent_id IS ? AND name=? AND trashed_at IS NULL').get(userId, cur, name);
    cur = hit ? hit.id : Number(db.prepare('INSERT INTO folders(user_id,parent_id,name,created_at) VALUES(?,?,?,?)').run(userId, cur, name, now()).lastInsertRowid);
  }
  return cur;
}

// Permanently remove files from disk + database and give the space back.
function purgeFiles(userId, files) {
  if (!files.length) return 0;
  const freed = files.reduce((s, x) => s + x.size, 0);
  const del = db.prepare('DELETE FROM files WHERE id=?');
  db.exec('BEGIN');
  for (const f of files) del.run(f.id);
  db.prepare('UPDATE users SET used_bytes = MAX(0, used_bytes - ?) WHERE id=?').run(freed, userId);
  db.exec('COMMIT');
  for (const f of files) { fs.rm(path.join(UPLOAD_DIR, f.disk_name), { force: true }, () => {}); thumbs.remove(f.disk_name); media.remove(f.disk_name); }
  return freed;
}
function purgeFolder(userId, folderId) {
  const ids = subtreeIds(folderId);
  const files = db.prepare(`SELECT id, size, disk_name FROM files WHERE folder_id IN (${ids.map(() => '?').join(',')})`).all(...ids);
  const freed = purgeFiles(userId, files);
  db.prepare('DELETE FROM folders WHERE id=?').run(folderId); // cascades to sub-folders
  return freed;
}
function ownFile(userId, id) {
  const f = db.prepare('SELECT * FROM files WHERE id=? AND user_id=?').get(Number(id), userId);
  if (!f) throw Object.assign(new Error('File not found'), { status: 404 });
  return f;
}

// ---------- auth routes ----------
app.get('/api/config', (req, res) => res.json({ allowSignup: ALLOW_SIGNUP, requireVerify: REQUIRE_VERIFY }));

app.post('/api/signup', async (req, res) => {
  if (!ALLOW_SIGNUP) return fail(res, 403, 'Sign-ups are closed');
  const email = String(req.body.email || '').trim().toLowerCase();
  const password = String(req.body.password || '');
  if (!EMAIL_RE.test(email) || email.length > 254) return fail(res, 400, 'Enter a valid email');
  const pwErr = Sec.passwordProblem(password, email);
  if (pwErr) return fail(res, 400, pwErr);
  if (overLimit('signup:' + clientIp(req), 5, 3600e3)) return fail(res, 429, 'Too many new accounts from your network — try again later');
  if (db.prepare('SELECT 1 FROM users WHERE email=?').get(email)) return fail(res, 409, 'An account with this email already exists');
  const isFirst = !db.prepare('SELECT 1 FROM users LIMIT 1').get();
  const info = db.prepare('INSERT INTO users(email,pass_hash,quota_bytes,is_admin,created_at,email_verified) VALUES(?,?,?,?,?,?)')
    .run(email, bcrypt.hashSync(password, 10), QUOTA_BYTES, isFirst ? 1 : 0, now(), REQUIRE_VERIFY ? 0 : 1);
  const userId = Number(info.lastInsertRowid);
  logEvent(req, userId, email, 'signup');
  if (!REQUIRE_VERIFY) { setSession(res, req, userId); return res.json({ ok: true }); }
  noteMail('verify:' + email);
  const sent = await sendVerifyEmail(req, userId, email);
  res.json({ ok: true, verify: true, email, sent });
});

// Lockout: 10 wrong passwords/codes in a row lock the account for 15 minutes (even across many IPs).
const LOCK_AFTER = 10, LOCK_MINUTES = 15;
const DUMMY_HASH = bcrypt.hashSync('not-a-real-password-' + token(8), 10); // equal timing for unknown emails
function accountLocked(user) { return user && user.locked_until && user.locked_until > now(); }
function noteAccountFailure(req, user, what) {
  if (!user) return;
  const n = (user.failed_logins || 0) + 1;
  if (n >= LOCK_AFTER) {
    db.prepare('UPDATE users SET failed_logins=0, locked_until=? WHERE id=?').run(now() + LOCK_MINUTES * 60e3, user.id);
    logEvent(req, user.id, user.email, 'account_locked', `${LOCK_AFTER} failed attempts`);
  } else db.prepare('UPDATE users SET failed_logins=? WHERE id=?').run(n, user.id);
  logEvent(req, user.id, user.email, what);
}
const lockedMsg = (user) => `Too many wrong attempts — this account is locked for ${Math.ceil((user.locked_until - now()) / 60e3)} more minute(s).`;

// Pending 2FA sign-ins: password was right, waiting for the 6-digit code.
const tickets = new Map();
setInterval(() => { for (const [k, t] of tickets) if (t.exp < now()) tickets.delete(k); }, 60e3).unref();

app.post('/api/login', (req, res) => {
  const ip = clientIp(req);
  if (throttled(ip)) return fail(res, 429, 'Too many attempts. Try again in 15 minutes.');
  const email = String(req.body.email || '').trim().toLowerCase();
  const password = String(req.body.password || '');
  const user = db.prepare('SELECT * FROM users WHERE email=?').get(email);
  if (accountLocked(user)) return fail(res, 429, lockedMsg(user));
  const ok = user ? bcrypt.compareSync(password, user.pass_hash) : (bcrypt.compareSync(password, DUMMY_HASH), false);
  if (!ok) {
    noteFailure(ip);
    noteAccountFailure(req, user, 'login_failed');
    return fail(res, 401, 'Wrong email or password');
  }
  failures.delete(ip);
  db.prepare('UPDATE users SET failed_logins=0, locked_until=NULL WHERE id=?').run(user.id);
  if (user.disabled) return fail(res, 403, 'This account has been disabled. Contact the administrator.');
  if (!user.email_verified) return res.status(403).json({ error: 'Please verify your email first — check your inbox for the link.', code: 'unverified', email: user.email });
  if (user.totp_secret) {
    const ticket = token(24);
    tickets.set(ticket, { uid: user.id, exp: now() + 5 * 60e3, tries: 0 });
    return res.json({ twofa: true, ticket, digits: user.totp_digits === 8 ? 8 : 6 });
  }
  setSession(res, req, user.id);
  logEvent(req, user.id, user.email, 'login');
  res.json({ ok: true });
});

// Step 2 of a 2FA sign-in: { ticket, code } or { ticket, recovery }
app.post('/api/login/2fa', (req, res) => {
  const t = tickets.get(String(req.body.ticket || ''));
  if (!t || t.exp < now()) return fail(res, 401, 'Sign-in timed out — enter your password again.');
  const user = db.prepare('SELECT * FROM users WHERE id=?').get(t.uid);
  if (!user || user.disabled || !user.totp_secret) { tickets.delete(req.body.ticket); return fail(res, 401, 'Sign-in failed — start again.'); }
  if (accountLocked(user)) { tickets.delete(req.body.ticket); return fail(res, 429, lockedMsg(user)); }
  if (++t.tries > 5) { tickets.delete(req.body.ticket); return fail(res, 429, 'Too many wrong codes — enter your password again.'); }

  let how = 'authenticator code';
  if (req.body.recovery) {
    const codes = JSON.parse(user.recovery_codes || '[]');
    const h = Sec.sha256(Sec.normRecovery(req.body.recovery));
    const i = codes.indexOf(h);
    if (i < 0) { noteAccountFailure(req, user, 'login_2fa_failed'); return fail(res, 401, 'That recovery code isn’t valid (each code works only once).'); }
    codes.splice(i, 1);
    db.prepare('UPDATE users SET recovery_codes=? WHERE id=?').run(JSON.stringify(codes), user.id);
    how = `recovery code (${codes.length} left)`;
  } else {
    const step = Sec.verifyTotp(user.totp_secret, req.body.code, { digits: user.totp_digits });
    if (step === null || (user.totp_last_step && step <= user.totp_last_step)) {
      noteAccountFailure(req, user, 'login_2fa_failed');
      return fail(res, 401, 'Wrong code — check the time on your phone and try the newest code.');
    }
    db.prepare('UPDATE users SET totp_last_step=? WHERE id=?').run(step, user.id);
  }
  tickets.delete(req.body.ticket);
  db.prepare('UPDATE users SET failed_logins=0, locked_until=NULL WHERE id=?').run(user.id);
  setSession(res, req, user.id);
  logEvent(req, user.id, user.email, 'login', 'with ' + how);
  res.json({ ok: true, recoveryLeft: JSON.parse(db.prepare('SELECT recovery_codes FROM users WHERE id=?').get(user.id).recovery_codes || '[]').length });
});

// ---------- email: verification + password reset ----------
const sha256 = (t) => crypto.createHash('sha256').update(t).digest('hex');
const baseUrl = (req) => PUBLIC_URL || `${req.protocol}://${req.get('host')}`;
const VERIFY_HOURS = 24, RESET_MINUTES = 60;

function makeToken(userId, purpose, ttlMs) {
  db.prepare('DELETE FROM email_tokens WHERE user_id=? AND purpose=?').run(userId, purpose); // only the newest link works
  const t = token(32);
  db.prepare('INSERT INTO email_tokens(token_hash,user_id,purpose,expires_at) VALUES(?,?,?,?)')
    .run(sha256(t), userId, purpose, now() + ttlMs);
  return t;
}
function useToken(t, purpose) {
  const row = db.prepare('SELECT * FROM email_tokens WHERE token_hash=? AND purpose=?').get(sha256(String(t || '')), purpose);
  if (!row || row.used || row.expires_at < now()) return null;
  return row;
}

// Max 1 email per address per minute and 5 per hour (protects your mail account and the users' inboxes).
const mailLog = new Map();
function mailAllowed(key) {
  const times = (mailLog.get(key) || []).filter((t) => now() - t < 3600e3);
  mailLog.set(key, times);
  return times.length < 5 && !(times.length && now() - times[times.length - 1] < 60e3);
}
function noteMail(key) { mailLog.set(key, [...(mailLog.get(key) || []), now()]); }
// Separate limits per email type, e.g. 'verify:a@b.com' and 'reset:a@b.com'.

async function sendVerifyEmail(req, userId, email) {
  const url = `${baseUrl(req)}/verify?token=${makeToken(userId, 'verify', VERIFY_HOURS * 3600e3)}`;
  const body = Mailer.template({
    title: 'Confirm your email',
    intro: 'Thanks for signing up for Garnatah. Click the button below to confirm your email address and activate your account.',
    button: 'Confirm email', url,
    outro: `This link expires in ${VERIFY_HOURS} hours. If you didn't create an account, you can ignore this email.`,
  });
  try { await mailer.send({ to: email, subject: 'Confirm your Garnatah account', ...body }); return true; }
  catch (e) { console.error('[mail] verify email failed:', e.message); return false; }
}

app.post('/api/resend-verification', async (req, res) => {
  const email = String(req.body.email || '').trim().toLowerCase();
  const user = db.prepare('SELECT id, email_verified FROM users WHERE email=?').get(email);
  if (!mailAllowed('verify:' + email)) return fail(res, 429, 'Please wait a minute before asking for another email.');
  if (user && !user.email_verified) { noteMail('verify:' + email); await sendVerifyEmail(req, user.id, email); }
  res.json({ ok: true }); // same answer whether or not the account exists
});

app.get('/verify', (req, res) => {
  const row = useToken(req.query.token, 'verify');
  if (!row) return res.redirect('/?msg=badlink');
  db.prepare('UPDATE users SET email_verified=1 WHERE id=?').run(row.user_id);
  if (db.prepare('SELECT disabled FROM users WHERE id=?').get(row.user_id).disabled) return res.redirect('/?msg=badlink');
  db.prepare('UPDATE email_tokens SET used=1 WHERE token_hash=?').run(row.token_hash);
  const vu = db.prepare('SELECT email, totp_secret FROM users WHERE id=?').get(row.user_id);
  logEvent(req, row.user_id, vu.email, 'email_verified');
  if (vu.totp_secret) return res.redirect('/?msg=verified');
  setSession(res, req, row.user_id);
  res.redirect('/drive?welcome=1');
});

app.post('/api/forgot', async (req, res) => {
  const ip = clientIp(req);
  if (throttled(ip)) return fail(res, 429, 'Too many attempts. Try again in 15 minutes.');
  const email = String(req.body.email || '').trim().toLowerCase();
  if (!EMAIL_RE.test(email)) return fail(res, 400, 'Enter a valid email');
  noteFailure(ip); // counts toward the per-IP limit so this can't be used to spam
  const user = db.prepare('SELECT id FROM users WHERE email=?').get(email);
  if (user && mailAllowed('reset:' + email)) {
    noteMail('reset:' + email);
    const url = `${baseUrl(req)}/reset?token=${makeToken(user.id, 'reset', RESET_MINUTES * 60e3)}`;
    const body = Mailer.template({
      title: 'Reset your password',
      intro: 'Someone (hopefully you) asked to reset the password for your Garnatah account. Click below to choose a new one.',
      button: 'Choose a new password', url,
      outro: `This link expires in ${RESET_MINUTES} minutes and can be used once. If you didn't ask for this, ignore this email — your password stays the same.`,
    });
    mailer.send({ to: email, subject: 'Reset your Garnatah password', ...body })
      .catch((e) => console.error('[mail] reset email failed:', e.message));
  }
  res.json({ ok: true }); // never reveal whether an account exists
});

app.post('/api/reset', (req, res) => {
  if (overLimit('reset:' + clientIp(req), 10, 3600e3)) return fail(res, 429, 'Too many attempts. Try again later.');
  const row = useToken(req.body.token, 'reset');
  if (!row) return fail(res, 400, 'This reset link is invalid or has expired. Ask for a new one.');
  const password = String(req.body.password || '');
  const ru = db.prepare('SELECT * FROM users WHERE id=?').get(row.user_id);
  const pwErr = Sec.passwordProblem(password, ru.email);
  if (pwErr) return fail(res, 400, pwErr);
  db.exec('BEGIN');
  db.prepare('UPDATE users SET pass_hash=?, email_verified=1, failed_logins=0, locked_until=NULL WHERE id=?').run(bcrypt.hashSync(password, 10), row.user_id);
  db.prepare('UPDATE email_tokens SET used=1 WHERE token_hash=?').run(row.token_hash);
  db.prepare('DELETE FROM sessions WHERE user_id=?').run(row.user_id);   // log out everywhere
  db.exec('COMMIT');
  logEvent(req, ru.id, ru.email, 'password_reset', 'via email link');
  // With 2FA on, an email link alone must not sign anyone in: they still need their code.
  if (ru.totp_secret || ru.disabled) return res.json({ ok: true, login: true });
  setSession(res, req, row.user_id);
  res.json({ ok: true });
});

app.post('/api/logout', (req, res) => {
  if (req.cookies.sid) db.prepare('DELETE FROM sessions WHERE token=?').run(hashTok(req.cookies.sid));
  res.clearCookie('sid', { path: '/' });
  res.json({ ok: true });
});

// ---------- shared clipboard (your own devices only) ----------
const CLIP_MAX = 100 * 1024, CLIP_KEEP = 50;
// Admins always have it; other accounts only when an admin enables it for them.
const clipAllowed = (u) => !!(u.is_admin || u.clip_enabled);
app.use('/api/clips', auth, (req, res, next) => {
  if (!clipAllowed(req.user)) return res.status(403).json({ error: 'The clipboard is not enabled for your account. Ask the admin to turn it on.', code: 'clip_off' });
  next();
});
app.get('/api/clips', auth, (req, res) => {
  const since = Number(req.query.since) || 0;
  const clips = db.prepare('SELECT id, text, device, created_at FROM clips WHERE user_id=? AND id>? ORDER BY id DESC LIMIT ?').all(req.user.id, since, CLIP_KEEP);
  res.json({ clips });
});
app.post('/api/clips', auth, (req, res) => {
  const text = String(req.body.text ?? '');
  if (!text.trim()) return fail(res, 400, 'Nothing to send');
  if (Buffer.byteLength(text) > CLIP_MAX) return fail(res, 413, 'Too long (max 100 KB). Upload it as a file instead.');
  const info = db.prepare('INSERT INTO clips(user_id, text, device, created_at) VALUES(?,?,?,?)')
    .run(req.user.id, text, Sec.deviceName(String(req.get('user-agent') || '')), now());
  db.prepare('DELETE FROM clips WHERE user_id=? AND id NOT IN (SELECT id FROM clips WHERE user_id=? ORDER BY id DESC LIMIT ?)').run(req.user.id, req.user.id, CLIP_KEEP);
  res.json({ ok: true, id: Number(info.lastInsertRowid) });
});
app.delete('/api/clips/:id', auth, (req, res) => {
  db.prepare('DELETE FROM clips WHERE id=? AND user_id=?').run(Number(req.params.id), req.user.id);
  res.json({ ok: true });
});
app.delete('/api/clips', auth, (req, res) => {
  db.prepare('DELETE FROM clips WHERE user_id=?').run(req.user.id);
  res.json({ ok: true });
});

app.get('/api/me', auth, (req, res) => {
  const { email, quota_bytes, used_bytes, is_admin, totp_secret } = req.user;
  res.json({ email, quota: quota_bytes, used: used_bytes, admin: !!is_admin, twofa: !!totp_secret, clip: clipAllowed(req.user) });
});

// ---------- my account: password, sessions, 2FA, security activity ----------
// Sensitive changes need the current password again (and the 2FA code when 2FA is on).
function checkPassword(req, user) {
  if (accountLocked(user)) throw Object.assign(new Error(lockedMsg(user)), { status: 429 });
  if (!bcrypt.compareSync(String(req.body.password || ''), user.pass_hash)) {
    noteAccountFailure(req, user, 'password_check_failed');
    throw Object.assign(new Error('Your password is wrong'), { status: 401 });
  }
}
function checkSecondFactor(req, user) {
  if (!user.totp_secret) return;
  if (req.body.recovery) {
    const codes = JSON.parse(user.recovery_codes || '[]');
    const i = codes.indexOf(Sec.sha256(Sec.normRecovery(req.body.recovery)));
    if (i < 0) throw Object.assign(new Error('That recovery code isn’t valid'), { status: 401 });
    codes.splice(i, 1);
    db.prepare('UPDATE users SET recovery_codes=? WHERE id=?').run(JSON.stringify(codes), user.id);
    return;
  }
  const step = Sec.verifyTotp(user.totp_secret, req.body.code, { digits: user.totp_digits });
  if (step === null || (user.totp_last_step && step <= user.totp_last_step)) {
    noteAccountFailure(req, user, '2fa_check_failed');
    throw Object.assign(new Error('Wrong 2FA code'), { status: 401 });
  }
  db.prepare('UPDATE users SET totp_last_step=? WHERE id=?').run(step, user.id);
}
const fullUser = (id) => db.prepare('SELECT * FROM users WHERE id=?').get(id);

app.get('/api/account', auth, (req, res) => {
  const u = fullUser(req.user.id);
  const sessions = db.prepare('SELECT token, created_at, last_seen, ip, ua, expires_at FROM sessions WHERE user_id=? AND expires_at>? ORDER BY last_seen DESC').all(u.id, now())
    .map((s) => ({ id: s.token.slice(0, 16), current: s.token === req.sessionHash, device: Sec.deviceName(s.ua || ''), ip: s.ip, created_at: s.created_at, last_seen: s.last_seen }));
  const events = db.prepare('SELECT type, detail, ip, ua, created_at FROM security_events WHERE user_id=? ORDER BY created_at DESC LIMIT 40').all(u.id)
    .map((e) => ({ ...e, device: Sec.deviceName(e.ua || ''), ua: undefined }));
  res.json({
    email: u.email, created_at: u.created_at, admin: !!u.is_admin,
    twofa: !!u.totp_secret, digits: u.totp_digits === 8 ? 8 : 6, recoveryLeft: JSON.parse(u.recovery_codes || '[]').length,
    sessions, events,
  });
});

app.post('/api/account/password', auth, (req, res) => {
  const u = fullUser(req.user.id);
  req.body.password = req.body.current;
  checkPassword(req, u);
  const pwErr = Sec.passwordProblem(req.body.next, u.email);
  if (pwErr) return fail(res, 400, pwErr);
  if (req.body.next === req.body.current) return fail(res, 400, 'The new password is the same as the old one');
  db.prepare('UPDATE users SET pass_hash=? WHERE id=?').run(bcrypt.hashSync(String(req.body.next), 10), u.id);
  const others = db.prepare('DELETE FROM sessions WHERE user_id=? AND token<>?').run(u.id, req.sessionHash).changes;
  logEvent(req, u.id, u.email, 'password_changed', others ? `signed out ${others} other session(s)` : null);
  res.json({ ok: true, signedOut: others });
});

app.delete('/api/account/sessions/:id', auth, (req, res) => {
  const id = String(req.params.id).replace(/[^0-9a-f]/g, '');
  if (id.length !== 16) return fail(res, 400, 'Bad session id');
  const r = db.prepare("DELETE FROM sessions WHERE user_id=? AND substr(token,1,16)=?").run(req.user.id, id);
  if (r.changes) logEvent(req, req.user.id, req.user.email, 'session_revoked');
  res.json({ ok: true, current: req.sessionHash.startsWith(id) });
});
app.post('/api/account/sessions/revoke-others', auth, (req, res) => {
  const n = db.prepare('DELETE FROM sessions WHERE user_id=? AND token<>?').run(req.user.id, req.sessionHash).changes;
  logEvent(req, req.user.id, req.user.email, 'sessions_revoked', `${n} other session(s)`);
  res.json({ ok: true, count: n });
});

// 2FA setup: 1) /setup with password -> QR code   2) /enable with the first code -> recovery codes
app.post('/api/2fa/setup', auth, async (req, res, next) => {
  try {
    const u = fullUser(req.user.id);
    checkPassword(req, u);
    if (u.totp_secret) return fail(res, 400, 'Two-factor sign-in is already on');
    const digits = Number(req.body.digits) === 8 ? 8 : 6;
    const secret = Sec.newTotpSecret();
    db.prepare('UPDATE users SET totp_pending=?, totp_digits=? WHERE id=?').run(secret, digits, u.id);
    const url = Sec.otpauthUrl(secret, u.email, 'Garnatah', digits);
    const qr = await QRCode.toDataURL(url, { margin: 1, width: 220, errorCorrectionLevel: 'M' });
    res.json({ secret: secret.replace(/(.{4})/g, '$1 ').trim(), url, qr, digits });
  } catch (e) { next(e); }
});
app.post('/api/2fa/enable', auth, (req, res) => {
  const u = fullUser(req.user.id);
  if (!u.totp_pending) return fail(res, 400, 'Start the setup again');
  const step = Sec.verifyTotp(u.totp_pending, req.body.code, { digits: u.totp_digits });
  if (step === null) return fail(res, 400, 'That code didn’t match — make sure the phone’s time is correct and use the newest code.');
  const codes = Sec.newRecoveryCodes();
  db.prepare('UPDATE users SET totp_secret=?, totp_pending=NULL, totp_last_step=?, recovery_codes=? WHERE id=?')
    .run(u.totp_pending, step, JSON.stringify(codes.map((c) => Sec.sha256(Sec.normRecovery(c)))), u.id);
  const others = db.prepare('DELETE FROM sessions WHERE user_id=? AND token<>?').run(u.id, req.sessionHash).changes;
  logEvent(req, u.id, u.email, '2fa_enabled', others ? `signed out ${others} other session(s)` : null);
  res.json({ ok: true, recoveryCodes: codes });
});
app.post('/api/2fa/disable', auth, (req, res) => {
  const u = fullUser(req.user.id);
  if (!u.totp_secret) return fail(res, 400, 'Two-factor sign-in is already off');
  checkPassword(req, u); checkSecondFactor(req, u);
  db.prepare('UPDATE users SET totp_secret=NULL, totp_pending=NULL, totp_last_step=NULL, recovery_codes=NULL, totp_digits=NULL WHERE id=?').run(u.id);
  logEvent(req, u.id, u.email, '2fa_disabled');
  res.json({ ok: true });
});
app.post('/api/2fa/recovery', auth, (req, res) => {
  const u = fullUser(req.user.id);
  if (!u.totp_secret) return fail(res, 400, 'Turn on two-factor sign-in first');
  checkPassword(req, u);
  const codes = Sec.newRecoveryCodes();
  db.prepare('UPDATE users SET recovery_codes=? WHERE id=?').run(JSON.stringify(codes.map((c) => Sec.sha256(Sec.normRecovery(c)))), u.id);
  logEvent(req, u.id, u.email, 'recovery_codes_regenerated');
  res.json({ ok: true, recoveryCodes: codes });
});

// Delete my own account (password + 2FA required). The last admin can't delete themselves while others exist.
app.post('/api/account/delete', auth, (req, res) => {
  const u = fullUser(req.user.id);
  checkPassword(req, u); checkSecondFactor(req, u);
  const admins = db.prepare('SELECT COUNT(*) AS n FROM users WHERE is_admin=1 AND disabled=0').get().n;
  const others = db.prepare('SELECT COUNT(*) AS n FROM users WHERE id<>?').get(u.id).n;
  if (u.is_admin && admins <= 1 && others > 0) return fail(res, 400, 'You’re the only admin. Make someone else an admin first, or delete the other accounts.');
  const r = deleteUser(u.id);
  logEvent(req, null, u.email, 'account_deleted', `by the user · ${r.files} files`);
  res.clearCookie('sid', { path: '/' });
  res.json({ ok: true });
});

// ---------- browsing ----------
app.get('/api/list', auth, (req, res) => {
  const uid = req.user.id;
  const folder = ownFolder(uid, req.query.folder);
  const fid = folder ? folder.id : null;

  const crumbs = [];
  for (let f = folder; f; f = f.parent_id ? db.prepare('SELECT * FROM folders WHERE id=?').get(f.parent_id) : null) {
    crumbs.unshift({ id: f.id, name: f.name });
  }
  const folders = db.prepare(`SELECT id,name,created_at,starred,share_token FROM folders WHERE user_id=? AND parent_id IS ? AND trashed_at IS NULL ORDER BY name COLLATE NOCASE`).all(uid, fid);
  const files = db.prepare(`SELECT id,name,size,mime,created_at,share_token,starred FROM files WHERE user_id=? AND folder_id IS ? AND trashed_at IS NULL ORDER BY name COLLATE NOCASE`).all(uid, fid);
  res.json({ folder: fid, crumbs, folders, files: files.map(withThumb) });
});

app.get('/api/search', auth, (req, res) => {
  const q = String(req.query.q || '').trim();
  if (!q) return res.json({ files: [] });
  const like = '%' + q.replace(/[\\%_]/g, (m) => '\\' + m) + '%';
  const dead = deadFolders(req.user.id);
  const files = db.prepare(`SELECT id,name,size,mime,created_at,share_token,folder_id,starred,trashed_at FROM files
    WHERE user_id=? AND name LIKE ? ESCAPE '\\' ORDER BY created_at DESC LIMIT 300`).all(req.user.id, like).filter((f) => fileAlive(f, dead));
  const folders = db.prepare(`SELECT id,name,created_at,starred,share_token FROM folders WHERE user_id=? AND name LIKE ? ESCAPE '\\' LIMIT 100`)
    .all(req.user.id, like).filter((f) => folderAlive(f, dead));
  res.json({ folders, files: files.map(withThumb) });
});

// ---------- folders ----------
app.post('/api/folders', auth, (req, res) => {
  const parent = ownFolder(req.user.id, req.body.parent);
  const name = cleanName(req.body.name);
  if (!name) return fail(res, 400, 'Folder name required');
  const info = db.prepare('INSERT INTO folders(user_id,parent_id,name,created_at) VALUES(?,?,?,?)')
    .run(req.user.id, parent ? parent.id : null, name, now());
  res.json({ id: Number(info.lastInsertRowid) });
});

app.patch('/api/folders/:id', auth, (req, res) => {
  const f = ownFolder(req.user.id, req.params.id);
  const name = cleanName(req.body.name);
  if (!name) return fail(res, 400, 'Name required');
  db.prepare('UPDATE folders SET name=? WHERE id=?').run(name, f.id);
  res.json({ ok: true });
});

// DELETE moves to Trash (add ?permanent=1 to delete for good).
app.delete('/api/folders/:id', auth, (req, res) => {
  const r = bulk(req.user.id, req.query.permanent === '1' ? 'purge' : 'trash', { folders: [req.params.id] });
  res.json(r);
});

// ---------- files ----------
const upload = multer({
  storage: multer.diskStorage({
    destination: TMP_DIR,
    filename: (req, file, cb) => cb(null, token(18)),
  }),
  limits: { fileSize: MAX_FILE, files: 50 },
});

app.post('/api/upload', auth, (req, res, next) => {
  upload.array('files')(req, res, (err) => {
    if (err) {
      for (const f of req.files || []) fs.rm(f.path, { force: true }, () => {});
      if (err.code === 'LIMIT_FILE_SIZE') return fail(res, 413, `File too large (max ${process.env.MAX_FILE_MB || 100} MB)`);
      return next(err);
    }
    const uploaded = req.files || [];
    const cleanup = () => uploaded.forEach((f) => fs.rm(f.path, { force: true }, () => {}));
    try {
      const folder = ownFolder(req.user.id, req.query.folder);
      const total = uploaded.reduce((s, f) => s + f.size, 0);
      const user = db.prepare('SELECT used_bytes, quota_bytes FROM users WHERE id=?').get(req.user.id);
      if (user.used_bytes + total > user.quota_bytes) { cleanup(); return fail(res, 507, 'Not enough storage left in your quota'); }

      const ins = db.prepare('INSERT INTO files(user_id,folder_id,name,size,mime,disk_name,created_at) VALUES(?,?,?,?,?,?,?)');
      const out = [];
      for (const f of uploaded) {
        // multer decodes filenames as latin1; fix so non-English names survive.
        const original = cleanName(Buffer.from(f.originalname, 'latin1').toString('utf8')) || 'untitled';
        fs.renameSync(f.path, path.join(UPLOAD_DIR, f.filename));
        // Trust the browser's type, but fill it in from the extension when it's missing/generic.
        if (!f.mimetype || f.mimetype === 'application/octet-stream') {
          f.mimetype = express.static.mime.lookup(original) || 'application/octet-stream';
        }
        const info = ins.run(req.user.id, folder ? folder.id : null, original, f.size, f.mimetype || 'application/octet-stream', f.filename, now());
        out.push({ id: Number(info.lastInsertRowid), name: original, size: f.size });
        thumbs.warm({ disk_name: f.filename, mime: f.mimetype || '' });
      }
      db.prepare('UPDATE users SET used_bytes = used_bytes + ? WHERE id=?').run(total, req.user.id);
      res.json({ files: out });
    } catch (e) { cleanup(); next(e); }
  });
});

// ---------- chunked, resumable uploads ----------
// 1. POST /api/uploads            {name,size,mime,folder} -> {id, received}
// 2. PUT  /api/uploads/:id?offset=N  raw bytes            -> {received} ... or {done, file}
//    GET  /api/uploads/:id        -> {received}   (resume after a drop / page reload)
//    DELETE /api/uploads/:id      -> cancel
// Each chunk is all-or-nothing: if it's cut off midway, the partial bytes are thrown away.
const partPath = (id) => path.join(PARTS_DIR, id + '.part');
const partSize = (id) => { try { return fs.statSync(partPath(id)).size; } catch { return 0; } };
const busy = new Set();

function ownUpload(userId, id) {
  const u = db.prepare('SELECT * FROM uploads WHERE id=? AND user_id=?').get(String(id), userId);
  if (!u) throw Object.assign(new Error('Upload not found (it may have expired)'), { status: 404 });
  return u;
}
function pendingBytes(userId) {
  return db.prepare('SELECT COALESCE(SUM(size),0) AS n FROM uploads WHERE user_id=?').get(userId).n;
}

app.post('/api/uploads', auth, (req, res) => {
  const name = cleanName(req.body.name) || 'untitled';
  const size = Number(req.body.size);
  if (!Number.isSafeInteger(size) || size < 0) return fail(res, 400, 'Bad file size');
  if (size > MAX_BIG_FILE) return fail(res, 413, `File too large (max ${process.env.MAX_FILE_GB || 20} GB)`);
  const folder = ownFolder(req.user.id, req.body.folder);
  const relPath = String(req.body.path || '').slice(0, 1000);    // folder uploads: "Holiday/Day 1"
  const user = db.prepare('SELECT used_bytes, quota_bytes FROM users WHERE id=?').get(req.user.id);
  if (user.used_bytes + pendingBytes(req.user.id) + size > user.quota_bytes) return fail(res, 507, 'Not enough storage left in your quota');

  let mime = String(req.body.mime || '');
  if (!mime || mime === 'application/octet-stream') mime = express.static.mime.lookup(name) || 'application/octet-stream';
  const id = token(18);
  db.prepare('INSERT INTO uploads(id,user_id,folder_id,name,size,mime,created_at,updated_at,rel_path) VALUES(?,?,?,?,?,?,?,?,?)')
    .run(id, req.user.id, folder ? folder.id : null, name, size, mime.slice(0, 127), now(), now(), relPath);
  fs.writeFileSync(partPath(id), '');
  if (size === 0) return finishUpload(req, res, ownUpload(req.user.id, id));
  res.json({ id, received: 0 });
});

app.get('/api/uploads/:id', auth, (req, res) => {
  const u = ownUpload(req.user.id, req.params.id);
  res.json({ id: u.id, received: partSize(u.id), size: u.size });
});

app.delete('/api/uploads/:id', auth, (req, res) => {
  const u = ownUpload(req.user.id, req.params.id);
  db.prepare('DELETE FROM uploads WHERE id=?').run(u.id);
  fs.rm(partPath(u.id), { force: true }, () => {});
  res.json({ ok: true });
});

app.put('/api/uploads/:id', auth, (req, res, next) => {
  let u;
  try { u = ownUpload(req.user.id, req.params.id); } catch (e) { req.resume(); return next(e); }
  const offset = Number(req.query.offset);
  const have = partSize(u.id);
  if (busy.has(u.id)) { req.resume(); return res.status(409).json({ error: 'Chunk already in progress', received: have }); }
  if (offset !== have) { req.resume(); return res.status(409).json({ error: 'Offset mismatch', received: have }); }

  const limit = Math.min(CHUNK_MAX, u.size - have);
  let count = 0;
  const counter = new Transform({
    transform(chunk, enc, cb) {
      count += chunk.length;
      if (count > limit) return cb(Object.assign(new Error('Chunk too large'), { status: 413 }));
      cb(null, chunk);
    },
  });

  busy.add(u.id);
  pipeline(req, counter, fs.createWriteStream(partPath(u.id), { flags: 'a' }), (err) => {
    busy.delete(u.id);
    if (err || count === 0) {
      try { fs.truncateSync(partPath(u.id), have); } catch {}      // roll back the partial chunk
      if (res.headersSent) return;
      return res.status(err && err.status ? err.status : 400).json({ error: err ? err.message : 'Empty chunk', received: have });
    }
    db.prepare('UPDATE uploads SET updated_at=? WHERE id=?').run(now(), u.id);
    const received = partSize(u.id);
    if (received >= u.size) return finishUpload(req, res, u);
    res.json({ received });
  });
});

function finishUpload(req, res, u) {
  const diskName = token(18);
  fs.renameSync(partPath(u.id), path.join(UPLOAD_DIR, diskName));
  // The target folder may have been deleted or trashed while uploading; fall back to My Drive.
  const folderOk = u.folder_id && db.prepare('SELECT 1 FROM folders WHERE id=? AND user_id=?').get(u.folder_id, u.user_id)
    && !deadFolders(u.user_id).has(u.folder_id);
  db.exec('BEGIN');
  const target = u.rel_path ? ensurePath(u.user_id, folderOk ? u.folder_id : null, u.rel_path) : (folderOk ? u.folder_id : null);
  const info = db.prepare('INSERT INTO files(user_id,folder_id,name,size,mime,disk_name,created_at) VALUES(?,?,?,?,?,?,?)')
    .run(u.user_id, target, u.name, u.size, u.mime, diskName, now());
  db.prepare('UPDATE users SET used_bytes = used_bytes + ? WHERE id=?').run(u.size, u.user_id);
  db.prepare('DELETE FROM uploads WHERE id=?').run(u.id);
  db.exec('COMMIT');
  thumbs.warm({ disk_name: diskName, mime: u.mime });
  res.json({ done: true, received: u.size, file: { id: Number(info.lastInsertRowid), name: u.name, size: u.size } });
}

// Only these types are ever shown inline in the browser; everything else downloads.
const INLINE_OK = /^(image\/(png|jpe?g|gif|webp|avif|bmp)|video\/(mp4|webm|ogg)|audio\/.+|application\/pdf|text\/plain)$/;

function sendStored(res, file, inline) {
  const p = path.join(UPLOAD_DIR, file.disk_name);
  const canInline = inline && INLINE_OK.test(file.mime);
  const disp = canInline ? 'inline' : 'attachment';
  res.set('Content-Disposition', `${disp}; filename="${file.name.replace(/[^\x20-\x7e]|"/g, '_')}"; filename*=UTF-8''${encodeURIComponent(file.name)}`);
  res.set('Content-Type', canInline ? file.mime : 'application/octet-stream');
  res.sendFile(p, { headers: { 'Cache-Control': 'private, max-age=0' } }, (err) => {
    if (err && !res.headersSent) fail(res, 404, 'File missing on disk');
  });
}

app.get('/api/files/:id', auth, (req, res) => sendStored(res, ownFile(req.user.id, req.params.id), req.query.inline === '1'));

// Thumbnail (generated on first request, then cached on disk)
app.get('/api/files/:id/thumb', auth, async (req, res, next) => {
  try {
    const f = ownFile(req.user.id, req.params.id);
    const p = await thumbs.get(f);
    if (!p) return res.status(404).end();
    res.set('Content-Type', 'image/jpeg');
    res.sendFile(p, { headers: { 'Cache-Control': 'private, max-age=604800, immutable' } });
  } catch (e) { next(e); }
});

// Video details + quality versions (480p/720p/1080p made in the background on first request)
app.get('/api/files/:id/media', auth, async (req, res, next) => {
  try {
    const f = ownFile(req.user.id, req.params.id);
    if (!/^video\//.test(f.mime) && !/\.(mp4|m4v|mkv|webm|mov|avi|3gp|ts)$/i.test(f.name)) return fail(res, 400, 'Not a video');
    const info = await media.describe(f, req.query.start !== '0');
    res.json(info || { variants: [] });
  } catch (e) { next(e); }
});

// Stream one quality version (supports seeking with Range requests)
app.get('/api/files/:id/stream', auth, (req, res) => {
  const f = ownFile(req.user.id, req.params.id);
  const p = media.variantPath(f, req.query.q);
  if (!p) return fail(res, 404, 'That quality is not ready yet');
  res.sendFile(p, { headers: { 'Content-Type': 'video/mp4', 'Cache-Control': 'private, max-age=0' } });
});

app.patch('/api/files/:id', auth, (req, res) => {
  const f = ownFile(req.user.id, req.params.id);
  if (req.body.name !== undefined) {
    const name = cleanName(req.body.name);
    if (!name) return fail(res, 400, 'Name required');
    db.prepare('UPDATE files SET name=? WHERE id=?').run(name, f.id);
  }
  if (req.body.folder !== undefined) {
    const dest = ownFolder(req.user.id, req.body.folder);
    db.prepare('UPDATE files SET folder_id=? WHERE id=?').run(dest ? dest.id : null, f.id);
  }
  res.json({ ok: true });
});

app.delete('/api/files/:id', auth, (req, res) => {
  const r = bulk(req.user.id, req.query.permanent === '1' ? 'purge' : 'trash', { files: [req.params.id] });
  res.json(r);
});

// ---------- views: Recent, Starred, Trash ----------
app.get('/api/view/:name', auth, (req, res) => {
  const uid = req.user.id, dead = deadFolders(uid);
  const cols = 'id,name,size,mime,created_at,share_token,starred,folder_id,trashed_at';
  if (req.params.name === 'recent') {
    const files = db.prepare(`SELECT ${cols} FROM files WHERE user_id=? ORDER BY created_at DESC LIMIT 400`).all(uid)
      .filter((f) => fileAlive(f, dead)).slice(0, 100);
    return res.json({ folders: [], files: files.map(withThumb) });
  }
  if (req.params.name === 'starred') {
    const files = db.prepare(`SELECT ${cols} FROM files WHERE user_id=? AND starred=1`).all(uid).filter((f) => fileAlive(f, dead));
    const folders = db.prepare('SELECT id,name,created_at,starred,share_token FROM folders WHERE user_id=? AND starred=1').all(uid).filter((f) => folderAlive(f, dead));
    return res.json({ folders, files: files.map(withThumb) });
  }
  if (req.params.name === 'trash') {
    // Only the items that were trashed directly (their contents come back with them).
    // Things inside a trashed folder are listed with that folder, not separately.
    const topFiles = db.prepare(`SELECT ${cols} FROM files WHERE user_id=? AND trashed_at IS NOT NULL ORDER BY trashed_at DESC`).all(uid)
      .filter((f) => !(f.folder_id && dead.has(f.folder_id)));
    const folders = db.prepare('SELECT id,name,created_at,starred,trashed_at,parent_id FROM folders WHERE user_id=? AND trashed_at IS NOT NULL ORDER BY trashed_at DESC').all(uid)
      .filter((f) => !(f.parent_id && dead.has(f.parent_id)));
    return res.json({ folders, files: topFiles.map(withThumb), trashDays: TRASH_DAYS });
  }
  fail(res, 404, 'Unknown view');
});

// ---------- bulk actions: trash, restore, purge, move, copy, star, unstar ----------
function bulk(uid, action, { files = [], folders = [], dest } = {}) {
  const any = { allowTrashed: true };
  const fileRows = [...new Set(files.map(Number))].map((id) => ownFile(uid, id));
  const folderRows = [...new Set(folders.map(Number))].map((id) => ownFolder(uid, id, any));
  const t = now();
  let freed = 0;

  switch (action) {
    case 'trash':
      for (const f of fileRows) db.prepare('UPDATE files SET trashed_at=? WHERE id=?').run(t, f.id);
      for (const f of folderRows) db.prepare('UPDATE folders SET trashed_at=? WHERE id=?').run(t, f.id);
      break;
    case 'restore': {
      // Put things back where they were; if that folder is gone or still in the Trash, use My Drive.
      for (const f of folderRows) db.prepare('UPDATE folders SET trashed_at=NULL WHERE id=?').run(f.id);
      const dead = deadFolders(uid);
      for (const f of folderRows) if (f.parent_id && dead.has(f.parent_id)) db.prepare('UPDATE folders SET parent_id=NULL WHERE id=?').run(f.id);
      for (const f of fileRows) {
        db.prepare('UPDATE files SET trashed_at=NULL WHERE id=?').run(f.id);
        if (f.folder_id && dead.has(f.folder_id)) db.prepare('UPDATE files SET folder_id=NULL WHERE id=?').run(f.id);
      }
      break;
    }
    case 'purge':
      freed += purgeFiles(uid, fileRows);
      for (const f of folderRows) freed += purgeFolder(uid, f.id);
      break;
    case 'star': case 'unstar': {
      const v = action === 'star' ? 1 : 0;
      for (const f of fileRows) db.prepare('UPDATE files SET starred=? WHERE id=?').run(v, f.id);
      for (const f of folderRows) db.prepare('UPDATE folders SET starred=? WHERE id=?').run(v, f.id);
      break;
    }
    case 'move': {
      const target = ownFolder(uid, dest);
      const tid = target ? target.id : null;
      for (const f of folderRows) {
        if (tid != null && subtreeIds(f.id).includes(tid)) throw Object.assign(new Error(`Can't move “${f.name}” into itself`), { status: 400 });
      }
      for (const f of fileRows) db.prepare('UPDATE files SET folder_id=? WHERE id=?').run(tid, f.id);
      for (const f of folderRows) db.prepare('UPDATE folders SET parent_id=? WHERE id=?').run(tid, f.id);
      break;
    }
    case 'copy': {
      const target = ownFolder(uid, dest);
      const tid = target ? target.id : null;
      const dead = deadFolders(uid);
      for (const f of folderRows) {
        if (tid != null && subtreeIds(f.id).includes(tid)) throw Object.assign(new Error(`Can't copy “${f.name}” into itself`), { status: 400 });
      }
      // Work out everything to copy first so we can check the quota before touching anything.
      const jobs = [];   // { file, parentKey }
      const newFolders = []; // { key, name, parentKey }
      fileRows.filter((f) => fileAlive(f, dead)).forEach((f) => jobs.push({ file: f, parentKey: 'dest' }));
      const walk = (folder, parentKey) => {
        const key = 'f' + folder.id + ':' + newFolders.length;
        newFolders.push({ key, name: folder.name, parentKey });
        db.prepare('SELECT * FROM files WHERE folder_id=? AND trashed_at IS NULL').all(folder.id).forEach((f) => jobs.push({ file: f, parentKey: key }));
        db.prepare('SELECT * FROM folders WHERE parent_id=? AND trashed_at IS NULL').all(folder.id).forEach((sub) => walk(sub, key));
      };
      folderRows.filter((f) => folderAlive(f, dead)).forEach((f) => walk(f, 'dest'));
      const total = jobs.reduce((s, j) => s + j.file.size, 0);
      const u = db.prepare('SELECT used_bytes, quota_bytes FROM users WHERE id=?').get(uid);
      if (u.used_bytes + pendingBytes(uid) + total > u.quota_bytes) throw Object.assign(new Error('Not enough storage left in your quota for this copy'), { status: 507 });

      const ids = { dest: tid };
      for (const nf of newFolders) {
        const parent = ids[nf.parentKey];
        const name = nf.parentKey === 'dest' && folderRows.some((f) => f.parent_id === tid && f.name === nf.name) ? nf.name + ' (copy)' : nf.name;
        ids[nf.key] = Number(db.prepare('INSERT INTO folders(user_id,parent_id,name,created_at) VALUES(?,?,?,?)').run(uid, parent, name, t).lastInsertRowid);
      }
      for (const j of jobs) {
        const diskName = token(18);
        fs.copyFileSync(path.join(UPLOAD_DIR, j.file.disk_name), path.join(UPLOAD_DIR, diskName));
        const sameFolder = j.parentKey === 'dest' && j.file.folder_id === tid;
        const name = sameFolder ? j.file.name.replace(/(\.[^.]*)?$/, (ext) => ' (copy)' + (ext || '')) : j.file.name;
        db.prepare('INSERT INTO files(user_id,folder_id,name,size,mime,disk_name,created_at) VALUES(?,?,?,?,?,?,?)')
          .run(uid, ids[j.parentKey], name, j.file.size, j.file.mime, diskName, t);
        thumbs.warm({ disk_name: diskName, mime: j.file.mime });
      }
      db.prepare('UPDATE users SET used_bytes = used_bytes + ? WHERE id=?').run(total, uid);
      break;
    }
    default:
      throw Object.assign(new Error('Unknown action'), { status: 400 });
  }
  return { ok: true, freed };
}

app.post('/api/bulk', auth, (req, res) => {
  const { action, files, folders, dest } = req.body || {};
  res.json(bulk(req.user.id, String(action), { files: files || [], folders: folders || [], dest }));
});

app.post('/api/trash/empty', auth, (req, res) => {
  const uid = req.user.id;
  const folders = db.prepare('SELECT id FROM folders WHERE user_id=? AND trashed_at IS NOT NULL').all(uid).map((r) => r.id);
  const files = db.prepare('SELECT id FROM files WHERE user_id=? AND trashed_at IS NOT NULL').all(uid).map((r) => r.id);
  // Purge folders first (their contents go with them), then any loose trashed files that remain.
  let freed = 0;
  for (const id of folders) if (db.prepare('SELECT 1 FROM folders WHERE id=?').get(id)) freed += purgeFolder(uid, id);
  freed += purgeFiles(uid, files.map((id) => db.prepare('SELECT id,size,disk_name FROM files WHERE id=?').get(id)).filter(Boolean));
  res.json({ ok: true, freed });
});

// ---------- download several files / folders as one .zip ----------
// GET /api/zip?files=1,2&folders=3   (files are stored, not re-compressed: the phone's CPU stays free)
app.get('/api/zip', auth, (req, res) => {
  const uid = req.user.id, dead = deadFolders(uid);
  const ids = (v) => String(v || '').split(',').filter(Boolean).map(Number);
  const files = ids(req.query.files).map((id) => ownFile(uid, id)).filter((f) => fileAlive(f, dead));
  const folders = ids(req.query.folders).map((id) => ownFolder(uid, id));
  if (!files.length && !folders.length) return fail(res, 400, 'Nothing selected');

  sendZip(res, files, folders, folders.length === 1 && !files.length ? folders[0].name + '.zip' : 'Garnatah.zip');
});

function sendZip(res, files, folders, name) {
  const zip = new yazl.ZipFile();
  const used = new Set();
  const unique = (p) => { let n = p, i = 2; while (used.has(n.toLowerCase())) n = p.replace(/(\.[^./]*)?$/, (e) => ` (${i++})${e || ''}`); used.add(n.toLowerCase()); return n; };
  const addFile = (f, dir) => {
    const src = path.join(UPLOAD_DIR, f.disk_name);
    if (fs.existsSync(src)) zip.addFile(src, unique(dir + f.name), { compress: false, mtime: new Date(f.created_at) });
  };
  const addFolder = (folder, dir) => {
    const base = unique(dir + folder.name) + '/';
    const kids = db.prepare('SELECT * FROM files WHERE folder_id=? AND trashed_at IS NULL').all(folder.id);
    const subs = db.prepare('SELECT * FROM folders WHERE parent_id=? AND trashed_at IS NULL').all(folder.id);
    if (!kids.length && !subs.length) zip.addEmptyDirectory(base);
    kids.forEach((f) => addFile(f, base));
    subs.forEach((s) => addFolder(s, base));
  };
  files.forEach((f) => addFile(f, ''));
  folders.forEach((f) => addFolder(f, ''));
  zip.end();
  res.set('Content-Type', 'application/zip');
  res.set('Content-Disposition', `attachment; filename="${name.replace(/[^\x20-\x7e]|"/g, '_')}"; filename*=UTF-8''${encodeURIComponent(name)}`);
  zip.outputStream.pipe(res);
}

// ---------- admin ----------
function adminOnly(req, res, next) {
  if (!req.user.is_admin) return fail(res, 403, 'Admins only');
  if (!req.user.totp_secret) return fail(res, 403, 'Turn on two-factor sign-in (Account & security) to use the admin panel.');
  next();
}
function diskStats() {
  try {
    const s = fs.statfsSync(DATA_DIR);
    return { total: s.blocks * s.bsize, free: s.bavail * s.bsize };
  } catch { return null; }
}
function dirSize(dir) {
  let n = 0;
  try { for (const f of fs.readdirSync(dir)) { try { n += fs.statSync(path.join(dir, f)).size; } catch {} } } catch {}
  return n;
}

app.get('/api/admin/overview', auth, adminOnly, (req, res) => {
  const count = (sql) => db.prepare(sql).get().n;
  let publicUrl = null;
  if (PUBLIC_URL) publicUrl = PUBLIC_URL;
  else try { publicUrl = fs.readFileSync(path.join(__dirname, 'public-url.txt'), 'utf8').trim() || null; } catch {}
  res.json({
    disk: diskStats(),
    users: count('SELECT COUNT(*) AS n FROM users'),
    files: count('SELECT COUNT(*) AS n FROM files'),
    stored: count('SELECT COALESCE(SUM(size),0) AS n FROM files'),
    trash: count('SELECT COALESCE(SUM(size),0) AS n FROM files WHERE trashed_at IS NOT NULL'),
    quotaAllocated: count('SELECT COALESCE(SUM(quota_bytes),0) AS n FROM users WHERE disabled=0'),
    thumbs: dirSize(path.join(DATA_DIR, 'thumbs')),
    videoVersions: media.usage(),
    partial: dirSize(PARTS_DIR),
    defaultQuota: QUOTA_BYTES,
    signupOpen: ALLOW_SIGNUP,
    requireVerify: REQUIRE_VERIFY,
    mailConfigured: mailer.configured,
    uptime: process.uptime(),
    node: process.version,
    publicUrl,
  });
});

app.get('/api/admin/users', auth, adminOnly, (req, res) => {
  res.json({ users: db.prepare(`
    SELECT u.id, u.email, u.is_admin AS admin, u.disabled, u.email_verified AS verified, u.used_bytes AS used,
           u.quota_bytes AS quota, u.created_at, u.last_login, (u.totp_secret IS NOT NULL) AS twofa, u.clip_enabled AS clip,
           (u.locked_until IS NOT NULL AND u.locked_until > ?) AS locked,
           (SELECT COUNT(*) FROM files f WHERE f.user_id = u.id) AS files
    FROM users u ORDER BY u.created_at`).all(now()), me: req.user.id });
});

app.patch('/api/admin/users/:id', auth, adminOnly, (req, res) => {
  const id = Number(req.params.id);
  const u = db.prepare('SELECT * FROM users WHERE id=?').get(id);
  if (!u) return fail(res, 404, 'User not found');
  const b = req.body || {};
  if (id === req.user.id && (b.disabled === true || b.admin === false)) return fail(res, 400, "You can't disable yourself or remove your own admin rights");
  if (b.quotaGb !== undefined) {
    const q = Number(b.quotaGb);
    if (!(q >= 0 && q <= 100000)) return fail(res, 400, 'Quota must be a number of GB');
    db.prepare('UPDATE users SET quota_bytes=? WHERE id=?').run(Math.round(q * 1024 ** 3), id);
  }
  if (b.disabled !== undefined) {
    db.prepare('UPDATE users SET disabled=? WHERE id=?').run(b.disabled ? 1 : 0, id);
    if (b.disabled) db.prepare('DELETE FROM sessions WHERE user_id=?').run(id);
  }
  if (b.admin !== undefined) {
    db.prepare('UPDATE users SET is_admin=? WHERE id=?').run(b.admin ? 1 : 0, id);
    if (!b.admin && !u.clip_enabled && b.clip === undefined) db.prepare('DELETE FROM clips WHERE user_id=?').run(id);
  }
  if (b.verified !== undefined) db.prepare('UPDATE users SET email_verified=? WHERE id=?').run(b.verified ? 1 : 0, id);
  if (b.clip !== undefined) {
    db.prepare('UPDATE users SET clip_enabled=? WHERE id=?').run(b.clip ? 1 : 0, id);
    if (!b.clip) db.prepare('DELETE FROM clips WHERE user_id=?').run(id);   // switching it off also wipes their clipboard history
  }
  if (b.reset2fa) db.prepare('UPDATE users SET totp_secret=NULL, totp_pending=NULL, totp_last_step=NULL, recovery_codes=NULL, totp_digits=NULL WHERE id=?').run(id);
  if (b.unlock) db.prepare('UPDATE users SET failed_logins=0, locked_until=NULL WHERE id=?').run(id);
  const what = Object.entries(b).map(([k, v]) => `${k}=${v}`).join(', ');
  logEvent(req, req.user.id, req.user.email, 'admin_changed_user', `${u.email}: ${what}`);
  res.json({ ok: true });
});

app.post('/api/admin/users/:id/logout', auth, adminOnly, (req, res) => {
  db.prepare('DELETE FROM sessions WHERE user_id=?').run(Number(req.params.id));
  const lu = db.prepare('SELECT email FROM users WHERE id=?').get(Number(req.params.id));
  logEvent(req, req.user.id, req.user.email, 'admin_signed_out_user', lu && lu.email);
  res.json({ ok: true });
});

function deleteUser(id) {
  const files = db.prepare('SELECT disk_name FROM files WHERE user_id=?').all(id);
  const parts = db.prepare('SELECT id FROM uploads WHERE user_id=?').all(id);
  db.prepare('UPDATE security_events SET user_id=NULL WHERE user_id=?').run(id); // keep the audit trail
  db.prepare('DELETE FROM users WHERE id=?').run(id); // cascades: sessions, folders, files, uploads, tokens
  for (const f of files) { fs.rm(path.join(UPLOAD_DIR, f.disk_name), { force: true }, () => {}); thumbs.remove(f.disk_name); media.remove(f.disk_name); }
  for (const p of parts) fs.rm(partPath(p.id), { force: true }, () => {});
  return { files: files.length };
}

app.delete('/api/admin/users/:id', auth, adminOnly, (req, res) => {
  const id = Number(req.params.id);
  if (id === req.user.id) return fail(res, 400, "You can't delete your own account here");
  const u = db.prepare('SELECT * FROM users WHERE id=?').get(id);
  if (!u) return fail(res, 404, 'User not found');
  const r = deleteUser(id);
  logEvent(req, req.user.id, req.user.email, 'admin_deleted_user', `${u.email} · ${r.files} files`);
  res.json({ ok: true, files: r.files });
});

app.get('/api/admin/events', auth, adminOnly, (req, res) => {
  const limit = Math.min(500, Number(req.query.limit) || 100);
  const rows = db.prepare('SELECT e.type, e.detail, e.ip, e.ua, e.created_at, COALESCE(u.email, e.email) AS email FROM security_events e LEFT JOIN users u ON u.id = e.user_id ORDER BY e.created_at DESC LIMIT ?').all(limit);
  res.json({ events: rows.map((e) => ({ ...e, device: Sec.deviceName(e.ua || ''), ua: undefined })) });
});

// ---------- public share links ----------
app.post('/api/files/:id/share', auth, (req, res) => {
  const f = ownFile(req.user.id, req.params.id);
  const t = f.share_token || token(16);
  db.prepare('UPDATE files SET share_token=? WHERE id=?').run(t, f.id);
  res.json({ url: `${baseUrl(req)}/s/${t}` });
});

app.delete('/api/files/:id/share', auth, (req, res) => {
  const f = ownFile(req.user.id, req.params.id);
  db.prepare('UPDATE files SET share_token=NULL WHERE id=?').run(f.id);
  res.json({ ok: true });
});

// ---------- shared folders ----------
app.post('/api/folders/:id/share', auth, (req, res) => {
  const f = ownFolder(req.user.id, req.params.id);
  const t = f.share_token || token(16);
  db.prepare('UPDATE folders SET share_token=? WHERE id=?').run(t, f.id);
  logEvent(req, req.user.id, req.user.email, 'folder_shared', f.name);
  res.json({ url: `${baseUrl(req)}/f/${t}` });
});

app.delete('/api/folders/:id/share', auth, (req, res) => {
  const f = ownFolder(req.user.id, req.params.id, { allowTrashed: true });
  db.prepare('UPDATE folders SET share_token=NULL WHERE id=?').run(f.id);
  res.json({ ok: true });
});

// Resolves a public folder link (and optionally a sub-folder inside it). Never reaches outside the shared folder.
function sharedFolder(req) {
  const root = db.prepare('SELECT * FROM folders WHERE share_token=?').get(String(req.params.token || ''));
  const gone = () => Object.assign(new Error('This link is invalid or has been turned off.'), { status: 404 });
  if (!root) { badLink(req); throw gone(); }
  const owner = db.prepare('SELECT disabled FROM users WHERE id=?').get(root.user_id);
  const dead = deadFolders(root.user_id);
  if (!owner || owner.disabled || dead.has(root.id)) throw gone();
  const inside = new Set(subtreeIds(root.id).filter((id) => !dead.has(id)));
  let target = root;
  if (req.query.folder && Number(req.query.folder) !== root.id) {
    target = db.prepare('SELECT * FROM folders WHERE id=?').get(Number(req.query.folder));
    if (!target || !inside.has(target.id)) throw gone();
  }
  return { root, target, inside, dead };
}

app.get('/api/public/folder/:token', (req, res) => {
  const { root, target, inside } = sharedFolder(req);
  const crumbs = [];
  for (let f = target; f; f = f.id === root.id ? null : db.prepare('SELECT * FROM folders WHERE id=?').get(f.parent_id)) crumbs.unshift({ id: f.id, name: f.name });
  const folders = db.prepare('SELECT id,name,created_at FROM folders WHERE parent_id=? ORDER BY name COLLATE NOCASE').all(target.id).filter((f) => inside.has(f.id));
  const files = db.prepare('SELECT id,name,size,mime,created_at FROM files WHERE folder_id=? AND trashed_at IS NULL ORDER BY name COLLATE NOCASE').all(target.id);
  const total = db.prepare(`SELECT COUNT(*) AS n, COALESCE(SUM(size),0) AS bytes FROM files WHERE trashed_at IS NULL AND folder_id IN (${[...inside].map(() => '?').join(',') || 'NULL'})`).get(...inside);
  res.json({ name: root.name, folder: target.id, crumbs, folders, files: files.map(withThumb), total });
});

function sharedFile(req) {
  const s = sharedFolder(req);
  const f = db.prepare('SELECT * FROM files WHERE id=?').get(Number(req.params.file));
  if (!f || f.trashed_at != null || !s.inside.has(f.folder_id)) throw Object.assign(new Error('File not found'), { status: 404 });
  return f;
}
app.get('/api/public/folder/:token/file/:file', (req, res) => sendStored(res, sharedFile(req), req.query.inline === '1'));
app.get('/api/public/folder/:token/thumb/:file', async (req, res, next) => {
  try {
    const p = await thumbs.get(sharedFile(req));
    if (!p) return res.status(404).end();
    res.set('Content-Type', 'image/jpeg');
    res.sendFile(p, { headers: { 'Cache-Control': 'private, max-age=86400' } });
  } catch (e) { next(e); }
});
app.get('/api/public/folder/:token/zip', (req, res) => {
  const { target } = sharedFolder(req);
  sendZip(res, [], [target], target.name + '.zip');
});
app.get('/f/:token', (req, res) => {
  res.set('Cache-Control', 'no-cache');
  res.sendFile(path.join(__dirname, 'public', 'shared.html'));
});

app.get('/s/:token', (req, res) => {
  const f = db.prepare('SELECT * FROM files WHERE share_token=?').get(String(req.params.token));
  if (!f) badLink(req);
  if (!f || !fileAlive(f, deadFolders(f.user_id))) return res.status(404).send('This link is invalid or has been turned off.');
  sendStored(res, f, req.query.inline === '1');
});

// ---------- frontend ----------
app.use(express.static(path.join(__dirname, 'public'), {
  extensions: ['html'],
  setHeaders(res, file) {
    if (/\.(apk|exe)$/.test(file) || /[\\/]app[\\/](version|windows)\.json$/.test(file)) res.set('Cache-Control', 'no-store');   // app updates: never serve a stale copy (Cloudflare included)
    if (/\.exe$/.test(file)) res.set({ 'Content-Type': 'application/octet-stream', 'Content-Disposition': 'attachment; filename="Garnatah-Setup.exe"' });
    else if (/\.(html|webmanifest)$/.test(file) || /sw\.js$/.test(file)) res.set('Cache-Control', 'no-cache');
    else res.set('Cache-Control', 'public, max-age=0, must-revalidate');
  },
}));

// ---------- errors ----------
app.use((err, req, res, next) => {
  if (err.status) return fail(res, err.status, err.message);
  console.error(err);
  fail(res, 500, 'Server error');
});

// Housekeeping: drop expired sessions hourly, clear stale temp uploads on boot.
setInterval(() => {
  db.prepare('DELETE FROM sessions WHERE expires_at < ?').run(now());
  db.prepare('DELETE FROM email_tokens WHERE expires_at < ? OR used = 1').run(now());
  db.prepare('DELETE FROM security_events WHERE created_at < ?').run(now() - 180 * 864e5);
  // Trash older than TRASH_DAYS is deleted for good.
  const cutoff = now() - TRASH_DAYS * 864e5;
  for (const f of db.prepare('SELECT id, user_id FROM folders WHERE trashed_at IS NOT NULL AND trashed_at < ?').all(cutoff)) {
    if (db.prepare('SELECT 1 FROM folders WHERE id=?').get(f.id)) purgeFolder(f.user_id, f.id);
  }
  const oldFiles = db.prepare('SELECT id, user_id, size, disk_name FROM files WHERE trashed_at IS NOT NULL AND trashed_at < ?').all(cutoff);
  for (const uid of new Set(oldFiles.map((f) => f.user_id))) purgeFiles(uid, oldFiles.filter((f) => f.user_id === uid));
  // Abandoned uploads: drop after 3 days without progress.
  for (const u of db.prepare('SELECT id FROM uploads WHERE updated_at < ?').all(now() - 3 * 864e5)) {
    db.prepare('DELETE FROM uploads WHERE id=?').run(u.id);
    fs.rm(partPath(u.id), { force: true }, () => {});
  }
}, 3600e3).unref();
for (const f of fs.readdirSync(TMP_DIR)) fs.rmSync(path.join(TMP_DIR, f), { force: true });

app.listen(PORT, HOST, () => {
  console.log(`Garnatah (PhoneDrive) running on http://${HOST}:${PORT}  (data: ${DATA_DIR})`);
});
