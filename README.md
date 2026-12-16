# Garnatah

**A self-hosted cloud drive, similar to MEGA or Google Drive, running entirely on an Android phone turned into a Linux server.**

Live at **[garnatah.site](https://garnatah.site)** since November 2026.

*Garnatah* (غرناطة) is the Arabic name of Granada. The motto on the sign-in page, *ولا غالب إلا الله* ("there is no victor but God"), is the motto of the Nasrid dynasty that built the Alhambra.

---

## How it works

```
Browser / Android app ──HTTPS──▶ Cloudflare ──Tunnel (outbound)──▶ cloudflared on the phone ──▶ Node.js server :3000
                                                                                                └─ SQLite + files on the phone
```

- An ordinary Android phone runs **Termux** as its Linux environment, with no root needed.
- The server is **Node.js + Express + SQLite**, kept alive by **PM2** and a watchdog script.
- The internet reaches it through a **Cloudflare Tunnel**. The phone opens the connection outwards, so **no ports are open** to the internet and no router changes are needed.
- **Tailscale** gives private SSH access for administration.

## Features

**Drive**
- Email accounts with confirmation, password reset, and optional TOTP two-factor sign-in (6 or 8 digits, recovery codes)
- Chunked, resumable uploads (8 MB chunks, so there's no 100 MB proxy limit), folder uploads, drag & drop
- Folders, search, sort and filter, starred items, recent files, a 30-day trash with undo
- Share links for single files or whole folders, folder download as ZIP
- Built-in photo viewer and video/audio player, with 480p/720p/1080p versions made by ffmpeg
- Per-user storage quotas
- PC-to-phone shared clipboard (admin-controlled per user)
- Installable web app (PWA)

**Admin panel** (web and app): users, quotas, permissions, 2FA reset, sign-out everywhere, server and disk health, and a security event log.

**Android app** (`android/`): native Java for Android 8 to 15, without Google Play Services or AndroidX. It has background transfers in a foreground service, the media player with picture-in-picture, a share target, and **over-the-air updates** checked with SHA-256.

## Security

Audited against an OWASP-style checklist (December 2026):

- Secrets only in `.env` on the server, which is never committed. The database and `.env` are readable only by the app's own user.
- bcrypt password hashing, weak-password checks, account lockout, and login and API rate limiting
- Ownership checks on every file and folder; the admin panel requires 2FA
- Strict Content-Security-Policy, HSTS, X-Frame-Options, nosniff, no CORS, and CSRF protection
- Risky upload types (HTML, SVG) are always downloaded, never shown in the browser
- Email sent through Brevo SMTP with SPF, DKIM and DMARC
- Results: Security Headers **A+**, Nuclei scan with no findings above informational, nmap shows no exposed web port

## Repository layout

| Folder | What it holds |
|---|---|
| [`server/`](server/) | Node.js server, web front end (`public/`), and Termux setup scripts. Install guide: [`server/SETUP.md`](server/SETUP.md) |
| [`android/`](android/) | Android app source and the Windows build script (`build.ps1`) |

## Quick start

See **[server/SETUP.md](server/SETUP.md)** for the full guide, from a fresh Termux install to a live domain. In short:

```bash
# in Termux on the phone
pkg install -y unzip && unzip phonedrive.zip && cd phonedrive
bash scripts/termux-setup.sh      # Node.js, PM2, cloudflared, ffmpeg
cp .env.example .env && nano .env # mail settings, public URL
```

## Tech stack

Node.js 24 · Express · node:sqlite (WAL) · bcryptjs · multer · ffmpeg · PM2 · Cloudflare Tunnel · Tailscale · Brevo SMTP · Termux · Java (Android SDK 35)
