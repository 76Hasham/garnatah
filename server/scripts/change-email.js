// Change an account's email address from the phone (SSH). Usage:
//   node scripts/change-email.js old@example.com new@example.com
// Keeps the files, admin rights, password and 2FA. Signs the account out everywhere.
process.removeAllListeners('warning');
const path = require('path');
const { openDb } = require('../db');
const [oldE, newE] = process.argv.slice(2).map((s) => String(s || '').trim().toLowerCase());
if (!oldE || !newE) { console.log('Usage: node scripts/change-email.js old@example.com new@example.com'); process.exit(1); }
if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(newE)) { console.log('✗ That new address doesn’t look like an email'); process.exit(1); }
const db = openDb(path.resolve(process.env.DATA_DIR || path.join(__dirname, '..', 'data')));
const u = db.prepare('SELECT id, is_admin FROM users WHERE email=?').get(oldE);
if (!u) { console.log(`✗ No account with ${oldE}`); process.exit(1); }
const clash = db.prepare('SELECT id FROM users WHERE email=?').get(newE);
if (clash) { console.log(`✗ ${newE} already has its own account. Delete that account in Admin → Users first (if it’s empty), then run this again.`); process.exit(1); }
db.prepare('UPDATE users SET email=?, email_verified=1 WHERE id=?').run(newE, u.id);
db.prepare('DELETE FROM email_tokens WHERE user_id=?').run(u.id);
const out = db.prepare('DELETE FROM sessions WHERE user_id=?').run(u.id).changes;
db.prepare('INSERT INTO security_events(user_id,email,type,detail,created_at) VALUES(?,?,?,?,?)')
  .run(u.id, newE, 'email_changed', `from ${oldE} (via SSH)`, Date.now());
console.log(`✓ ${oldE} is now ${newE}${u.is_admin ? ' (still admin)' : ''}`);
console.log(`✓ Signed out ${out} session(s). Sign in again with ${newE} and the same password.`);
