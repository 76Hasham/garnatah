// Security helpers: TOTP (2FA), password rules, recovery codes, device names.
const crypto = require('crypto');

// ---------- TOTP (RFC 6238), compatible with Google Authenticator / Authy / Microsoft Authenticator ----------
const B32 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
function base32Encode(buf) {
  let bits = 0, value = 0, out = '';
  for (const byte of buf) {
    value = (value << 8) | byte; bits += 8;
    while (bits >= 5) { out += B32[(value >>> (bits - 5)) & 31]; bits -= 5; }
  }
  if (bits > 0) out += B32[(value << (5 - bits)) & 31];
  return out;
}
function base32Decode(str) {
  const clean = String(str).toUpperCase().replace(/[^A-Z2-7]/g, '');
  let bits = 0, value = 0; const out = [];
  for (const ch of clean) {
    value = (value << 5) | B32.indexOf(ch); bits += 5;
    if (bits >= 8) { out.push((value >>> (bits - 8)) & 255); bits -= 8; }
  }
  return Buffer.from(out);
}
function hotp(secretBuf, counter, digits = 6) {
  const msg = Buffer.alloc(8);
  msg.writeBigUInt64BE(BigInt(counter));
  const h = crypto.createHmac('sha1', secretBuf).update(msg).digest();
  const off = h[h.length - 1] & 15;
  const bin = ((h[off] & 127) << 24) | (h[off + 1] << 16) | (h[off + 2] << 8) | h[off + 3];
  return String(bin % 10 ** digits).padStart(digits, '0');
}
const newTotpSecret = () => base32Encode(crypto.randomBytes(20));
// Returns the time-step that matched (to block re-use of the same code), or null.
function verifyTotp(secretB32, code, { window = 1, now = Date.now(), digits = 6 } = {}) {
  digits = digits === 8 ? 8 : 6;
  code = String(code || '').replace(/\s/g, '');
  if (code.length !== digits || !/^\d+$/.test(code)) return null;
  const key = base32Decode(secretB32);
  const step = Math.floor(now / 1000 / 30);
  for (let w = -window; w <= window; w++) {
    const c = hotp(key, step + w, digits);
    if (crypto.timingSafeEqual(Buffer.from(c), Buffer.from(code))) return step + w;
  }
  return null;
}
const otpauthUrl = (secret, account, issuer = 'Garnatah', digits = 6) =>
  `otpauth://totp/${encodeURIComponent(issuer)}:${encodeURIComponent(account)}?secret=${secret}&issuer=${encodeURIComponent(issuer)}&algorithm=SHA1&digits=${digits === 8 ? 8 : 6}&period=30`;

// ---------- recovery codes ----------
const sha256 = (s) => crypto.createHash('sha256').update(String(s)).digest('hex');
function newRecoveryCodes(n = 10) {
  const codes = [];
  for (let i = 0; i < n; i++) {
    const raw = crypto.randomBytes(5).toString('hex');          // 10 hex chars
    codes.push(`${raw.slice(0, 5)}-${raw.slice(5)}`);
  }
  return codes;
}
const normRecovery = (c) => String(c || '').toLowerCase().replace(/[^0-9a-f]/g, '');

// ---------- password rules ----------
// A short list of the most-used passwords (and patterns) that attackers try first.
const COMMON = new Set(`123456 123456789 12345678 password qwerty123 qwerty 1q2w3e4r 111111 123123 1234567890 000000
password1 password123 iloveyou 1234567 abc123 qwertyuiop 654321 555555 lovely 7777777 888888 princess dragon
123qwe sunshine 666666 football monkey letmein welcome welcome1 admin admin123 login master hello123 freedom
whatever qazwsx trustno1 passw0rd starwars baseball shadow superman michael pakistan pakistan123 pakistan1
karachi lahore islamabad asdfghjkl asdfasdf zxcvbnm 11111111 12341234 87654321 00000000 99999999 abcd1234
1qaz2wsx changeme secret123 iloveyou1 google computer internet samsung android phonedrive phonedrive1
cloud123 drive123 mypassword password12 password1234 1234qwer q1w2e3r4 aa123456 a1b2c3d4 football1`.split(/\s+/));
function passwordProblem(pw, email) {
  pw = String(pw || '');
  if (pw.length < 8) return 'Password must be at least 8 characters';
  if (Buffer.byteLength(pw) > 72) return 'Password is too long (max 72 characters)';
  const low = pw.toLowerCase();
  if (COMMON.has(low)) return 'That password is too common — choose something harder to guess';
  if (/^(.)\1+$/.test(pw)) return 'Password can’t be one repeated character';
  if ('01234567890123456789'.includes(pw) || 'abcdefghijklmnopqrstuvwxyz'.includes(low) || 'qwertyuiopasdfghjklzxcvbnm'.includes(low)) return 'Password can’t be a simple sequence';
  if (email) {
    const user = String(email).toLowerCase().split('@')[0];
    if (low === String(email).toLowerCase() || (user.length >= 4 && low.includes(user))) return 'Password can’t contain your email name';
  }
  return null;
}

// ---------- "Chrome on Windows" from a User-Agent ----------
function deviceName(ua = '') {
  if (/Garnatah-Windows/.test(ua)) return 'Garnatah app on Windows';
  if (/Garnatah-Android/.test(ua)) { const m = ua.match(/\(Android [^;]*; ([^)]*)\)/); return 'Garnatah app on ' + (m ? m[1].trim() : 'Android'); }
  const b = /Edg\//.test(ua) ? 'Edge' : /OPR\/|Opera/.test(ua) ? 'Opera' : /Brave/.test(ua) ? 'Brave'
    : /Firefox\//.test(ua) ? 'Firefox' : /SamsungBrowser/.test(ua) ? 'Samsung Internet'
    : /Chrome\//.test(ua) ? 'Chrome' : /Safari\//.test(ua) ? 'Safari' : /curl|wget|node|python/i.test(ua) ? 'Script' : 'Browser';
  const o = /Windows/.test(ua) ? 'Windows' : /Android/.test(ua) ? 'Android' : /iPhone|iPad|iOS/.test(ua) ? 'iPhone/iPad'
    : /Mac OS X|Macintosh/.test(ua) ? 'Mac' : /CrOS/.test(ua) ? 'ChromeOS' : /Linux/.test(ua) ? 'Linux' : '';
  return o ? `${b} on ${o}` : b;
}

module.exports = { newTotpSecret, verifyTotp, otpauthUrl, hotp, base32Decode, base32Encode, newRecoveryCodes, normRecovery, sha256, passwordProblem, deviceName };
