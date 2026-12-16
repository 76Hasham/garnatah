// SQLite via Node's built-in driver (no native compile needed on Termux).
const { DatabaseSync } = require('node:sqlite');
const path = require('path');
const fs = require('fs');

function openDb(dataDir) {
  fs.mkdirSync(dataDir, { recursive: true });
  const db = new DatabaseSync(path.join(dataDir, 'drive.db'));
  db.exec(`
    PRAGMA journal_mode = WAL;
    PRAGMA foreign_keys = ON;

    CREATE TABLE IF NOT EXISTS users (
      id          INTEGER PRIMARY KEY,
      email       TEXT NOT NULL UNIQUE COLLATE NOCASE,
      pass_hash   TEXT NOT NULL,
      quota_bytes INTEGER NOT NULL,
      used_bytes  INTEGER NOT NULL DEFAULT 0,
      is_admin    INTEGER NOT NULL DEFAULT 0,
      created_at  INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS sessions (
      token      TEXT PRIMARY KEY,
      user_id    INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      expires_at INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS folders (
      id         INTEGER PRIMARY KEY,
      user_id    INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      parent_id  INTEGER REFERENCES folders(id) ON DELETE CASCADE,
      name       TEXT NOT NULL,
      created_at INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS files (
      id          INTEGER PRIMARY KEY,
      user_id     INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      folder_id   INTEGER REFERENCES folders(id) ON DELETE CASCADE,
      name        TEXT NOT NULL,
      size        INTEGER NOT NULL,
      mime        TEXT NOT NULL,
      disk_name   TEXT NOT NULL UNIQUE,
      share_token TEXT UNIQUE,
      created_at  INTEGER NOT NULL
    );

    -- In-progress chunked uploads (survive server restarts so they can resume)
    CREATE TABLE IF NOT EXISTS uploads (
      id         TEXT PRIMARY KEY,
      user_id    INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      folder_id  INTEGER REFERENCES folders(id) ON DELETE SET NULL,
      name       TEXT NOT NULL,
      size       INTEGER NOT NULL,
      mime       TEXT NOT NULL,
      created_at INTEGER NOT NULL,
      updated_at INTEGER NOT NULL
    );

    CREATE INDEX IF NOT EXISTS idx_files_owner   ON files(user_id, folder_id);
    CREATE INDEX IF NOT EXISTS idx_folders_owner ON folders(user_id, parent_id);

    -- One-time links sent by email (verify address / reset password). Only a hash of the token is stored.
    CREATE TABLE IF NOT EXISTS email_tokens (
      token_hash TEXT PRIMARY KEY,
      user_id    INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      purpose    TEXT NOT NULL,            -- 'verify' | 'reset'
      expires_at INTEGER NOT NULL,
      used       INTEGER NOT NULL DEFAULT 0
    );
  `);

  // ---- migrations: add columns that older databases don't have yet ----
  const addColumn = (table, col, def) => {
    const cols = db.prepare(`PRAGMA table_info(${table})`).all().map((c) => c.name);
    if (!cols.includes(col)) db.exec(`ALTER TABLE ${table} ADD COLUMN ${col} ${def}`);
  };
  // Email verification. Existing accounts count as verified (DEFAULT 1); new sign-ups insert 0.
  addColumn('users', 'email_verified', 'INTEGER NOT NULL DEFAULT 1');
  addColumn('users', 'disabled', 'INTEGER NOT NULL DEFAULT 0');      // blocked by an admin
  addColumn('users', 'last_login', 'INTEGER');
  addColumn('users', 'clip_enabled', 'INTEGER NOT NULL DEFAULT 0');   // shared clipboard: admins always, others only if an admin turns it on
  addColumn('files', 'trashed_at', 'INTEGER');                       // in the Trash since…
  addColumn('files', 'starred', 'INTEGER NOT NULL DEFAULT 0');
  addColumn('folders', 'trashed_at', 'INTEGER');
  addColumn('folders', 'starred', 'INTEGER NOT NULL DEFAULT 0');
  addColumn('uploads', 'rel_path', "TEXT NOT NULL DEFAULT ''");       // sub-folder for folder uploads

  // ---- security (v8) ----
  addColumn('sessions', 'created_at', 'INTEGER');
  addColumn('sessions', 'last_seen', 'INTEGER');
  addColumn('sessions', 'ip', 'TEXT');
  addColumn('sessions', 'ua', 'TEXT');
  addColumn('users', 'totp_secret', 'TEXT');                  // active 2FA secret
  addColumn('users', 'totp_pending', 'TEXT');                 // secret being set up, not yet confirmed
  addColumn('users', 'totp_last_step', 'INTEGER');            // blocks re-using the same code
  addColumn('users', 'recovery_codes', 'TEXT');
  addColumn('users', 'totp_digits', 'INTEGER');
  addColumn('folders', 'share_token', 'TEXT');                 // public link to a whole folder
  db.exec('CREATE UNIQUE INDEX IF NOT EXISTS folders_share ON folders(share_token)');                // 6 or 8 (NULL = 6)               // JSON array of sha256 hashes
  addColumn('users', 'failed_logins', 'INTEGER NOT NULL DEFAULT 0');
  addColumn('users', 'locked_until', 'INTEGER');
  db.exec(`
    CREATE TABLE IF NOT EXISTS security_events (
      id         INTEGER PRIMARY KEY,
      user_id    INTEGER REFERENCES users(id) ON DELETE CASCADE,
      email      TEXT,
      type       TEXT NOT NULL,
      detail     TEXT,
      ip         TEXT,
      ua         TEXT,
      created_at INTEGER NOT NULL
    );
    CREATE INDEX IF NOT EXISTS idx_events_user ON security_events(user_id, created_at);
    -- Shared clipboard: text sent from one of your devices to the others (PC <-> phone)
    CREATE TABLE IF NOT EXISTS clips (
      id         INTEGER PRIMARY KEY,
      user_id    INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      text       TEXT NOT NULL,
      device     TEXT,
      created_at INTEGER NOT NULL
    );
    CREATE INDEX IF NOT EXISTS idx_clips_user ON clips(user_id, created_at);
  `);
  // Session tokens used to be stored as-is; store only their SHA-256 now (existing sessions keep working).
  const crypto = require('crypto');
  const raw = db.prepare("SELECT token FROM sessions WHERE length(token) <> 64").all();
  const upd = db.prepare('UPDATE sessions SET token=? WHERE token=?');
  for (const r of raw) upd.run(crypto.createHash('sha256').update(r.token).digest('hex'), r.token);
  return db;
}

module.exports = { openDb };
