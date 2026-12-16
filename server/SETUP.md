# Garnatah (PhoneDrive) — your own cloud drive on an Android phone

*Garnatah* (غرناطة, Gharnāṭa) is the public name; files, folders and PM2 processes are still called `phonedrive`.

How it fits together (same chain as the video):

```
Browser anywhere ──https──▶ Cloudflare ──tunnel──▶ cloudflared (on phone) ──▶ PhoneDrive :3000 (Node.js on phone)
                                                                                    └─ files + SQLite in ~/phonedrive/data
```

No router port-forwarding, no static IP needed. Cloudflare provides HTTPS for you.

---

## 1. Prepare the phone

- Install **Termux** from **F-Droid** or the Termux GitHub releases. The Play Store build is outdated and `pkg` breaks on it.
- Also install **Termux:Boot** (same source) so the server comes back after a reboot. Open it once after installing.
- Android settings → Apps → Termux → Battery → **Unrestricted / Don't optimise**. Otherwise Android kills the server when the screen is off.
- Keep the phone on the charger and Wi-Fi. If you can, enable a "protect battery / limit to 80%" charging option.

## 2. Turn on SSH so you can work from your laptop (video step 2–4)

In Termux on the phone:

```bash
pkg update && pkg upgrade -y
pkg install -y openssh
passwd          # set a password for SSH
whoami          # note the username, e.g. u0_a123
ifconfig        # note the phone's Wi-Fi IP, e.g. 192.168.1.42 (look under wlan0)
sshd            # starts SSH on port 8022
```

From your laptop (PowerShell or terminal), on the same Wi-Fi:

```bash
ssh -p 8022 u0_a123@192.168.1.42
```

Everything below can now be typed from your laptop.

### Reaching the phone from anywhere (Tailscale)

The phone's local IP changes between networks (home/office) and after reboots, and we can't change the router. Instead, use **Tailscale** (free): install it on the phone (Play Store) and on the laptop, sign in with the same account. The phone gets a fixed `100.x.x.x` address that works from any network:

```bash
ssh -p 8022 u0_a123@100.x.x.x
```

On the phone set Settings → Network → VPN → Tailscale → **Always-on VPN**, and Tailscale's battery use to **Unrestricted**, so it survives reboots. Tailscale only links your own devices; it doesn't affect the website or the Cloudflare tunnel.

## 3. Copy PhoneDrive to the phone

From the laptop, in the folder where you saved `phonedrive.zip`:

```bash
scp -P 8022 phonedrive.zip u0_a123@192.168.1.42:~
```

Then over SSH:

```bash
pkg install -y unzip
unzip phonedrive.zip && cd phonedrive
```

## 4. Install and start everything (one command)

```bash
bash scripts/termux-setup.sh
```

This installs Node.js, PM2, cloudflared and ffmpeg (for thumbnails), starts the drive and the tunnel under PM2, and registers the auto-start script for Termux:Boot.

## 5. Get your public URL

```bash
grep -o 'https://[a-z0-9-]*\.trycloudflare\.com' ~/.pm2/logs/tunnel-error.log | tail -1
```

You'll see something like `https://random-words-here.trycloudflare.com`. Open it from any device on any network, click **Create one**, and sign up. **The first account created becomes the admin.**

## 6. Day-to-day commands

| Task | Command |
|---|---|
| See status | `pm2 ls` |
| Live logs | `pm2 logs` |
| Restart after editing code | `pm2 restart phonedrive` |
| Stop everything | `pm2 stop all` |
| Close new sign-ups | edit `ALLOW_SIGNUP` in `ecosystem.config.js`, then `pm2 restart phonedrive --update-env` |
| Change per-user storage | edit `DEFAULT_QUOTA_GB` (applies to new accounts) |
| Back up | copy the `data/` folder (database + uploaded files) |

## 7. Permanent address on your own domain (garnatah.site)

**A. Cloudflare (free)** — sign up at cloudflare.com with your Proton email. *Add a domain* → `garnatah.site` → **Free** plan. Cloudflare shows **two nameservers** (like `xxx.ns.cloudflare.com`).

**B. Registrar** — in Namecheap: Domain List → `garnatah.site` → **Manage** → *Nameservers* → **Custom DNS** → paste the two Cloudflare nameservers → ✓ save. Wait until Cloudflare shows the domain as **Active** (minutes to a few hours; Cloudflare emails you).

**C. Phone** — one command:

```bash
bash ~/phonedrive/scripts/setup-domain.sh garnatah.site drive.garnatah.site www.garnatah.site
```

It prints a link: open it on the laptop, sign in to Cloudflare, pick `garnatah.site`, **Authorize**. The script then creates the permanent tunnel, the DNS record, sets `PUBLIC_URL` in `.env`, switches PM2 to the named tunnel and checks that `https://garnatah.site` answers. Extra names (`drive.`, `www.`) redirect to the first one. Safe to run again.

**D. Cloudflare settings (recommended)** — SSL/TLS → Edge Certificates → **Always Use HTTPS: On**. Security → Bots → **Bot Fight Mode: On**.

## 8. Email with Brevo (no Google)

1. Sign up at **brevo.com** with your **Proton** email (don't use "Sign in with Google").
2. **Senders, Domains & Dedicated IPs → Domains → Add a domain** → `garnatah.site`. Brevo lists DNS records (a *brevo-code* TXT, DKIM records, a DMARC TXT). If Brevo offers **automatic setup with Cloudflare**, use it; otherwise add each record in Cloudflare → DNS → *Add record* exactly as shown, with the proxy **off (grey cloud / DNS only)**. Click **Authenticate** in Brevo until all show ✓.
3. **Senders → Add a sender**: name `PhoneDrive`, email `noreply@garnatah.site`.
4. **SMTP & API → SMTP → Generate a new SMTP key**. Note the **Login** (looks like `xxxx@smtp-brevo.com`) and the key (shown once).
5. On the phone: `nano ~/phonedrive/.env` and set:

```
SMTP_HOST=smtp-relay.brevo.com
SMTP_PORT=587
SMTP_USER=xxxx@smtp-brevo.com
SMTP_PASS="xsmtpsib-…"
MAIL_FROM="PhoneDrive <noreply@garnatah.site>"
REQUIRE_VERIFY=true
```

(keep the `PUBLIC_URL=` line the domain script added). Then:

```bash
cd ~/phonedrive && node scripts/test-mail.js you@proton.me && pm2 restart phonedrive
```

New Brevo accounts are sometimes reviewed before they can send; if the test fails with an "account not activated" style error, finish Brevo's activation steps (they email you).

Optional — **receiving** mail at your domain: Cloudflare → Email → **Email Routing** → forward e.g. `admin@garnatah.site` to your Proton address (free).

## 9. Two-factor sign-in with Aegis (no Google)

Install **Aegis Authenticator** from **F-Droid** (on the phone you carry, not the server phone). In PhoneDrive: click your email (top right) → **Turn on two-factor sign-in** → scan the QR code in Aegis → type the code → **save the 10 recovery codes** off the phone. In Aegis, turn on its encrypted backups.

## Troubleshooting

- **No thumbnails (just icons):** `pkg install ffmpeg`, then `pm2 restart phonedrive`.

- **Tunnel won't connect / keeps reconnecting:** add `--protocol http2` to the tunnel args (some mobile networks block QUIC/UDP).
- **Tunnel restarting over and over / `lookup api.trycloudflare.com: no such host`:** the phone has internet but can't resolve names (test: `curl -sI https://1.1.1.1` works but `curl -sI https://google.com` prints nothing). Fix the phone's DNS: Wi-Fi → network → Modify → Advanced → IP settings **Static** with DNS 1 `8.8.8.8`, DNS 2 `1.1.1.1` (type every box incl. IP, gateway, prefix `24`, or Save stays disabled), privacy **Use device MAC**; and/or Settings → **Private DNS → `dns.google`**. In Tailscale keep "Use Tailscale DNS" off. Then `pm2 restart tunnel`. (Happened on this phone on 25 Nov 2026.)
- **cloudflared DNS errors on Termux:** `pkg install resolv-conf` then restart the tunnel.
- **Server stops when the screen turns off:** run `termux-wake-lock` and recheck the battery setting from step 1.
- **"Node too old" / `node:sqlite` not found:** `pkg install nodejs` (needs Node 22.13 or newer).
- **Big files:** uploads are sent in 8 MB chunks, so Cloudflare's 100 MB-per-request limit doesn't apply. The per-file cap is `MAX_FILE_GB` (default 20) and each user's quota.
- **Upload interrupted:** it retries by itself. If you closed the tab, pick the same file again into the same folder and it continues from where it stopped (unfinished uploads are kept for 3 days).

## What's built (v1)

- Email + password accounts (passwords hashed with bcrypt, 30-day sessions, login rate-limit)
- Upload (button, multi-select, drag & drop) in resumable 8 MB chunks: no 100 MB limit, auto-retry on network drops, resume after closing the tab, speed + progress, cancel
- Download, rename, delete
- Folders with breadcrumbs, search across all your files
- Preview images, video, audio, PDF and text in the browser
- Thumbnails for images and videos (made with ffmpeg on the phone, cached), list/grid view toggle
- Public share links (turn on/off per file)
- Per-user storage quota with a usage bar
- **Sidebar views:** My Drive, Recent, Starred, Trash
- **Trash:** deleted items can be restored for 30 days (`TRASH_DAYS`), "Undo" right after deleting, Empty Trash
- **Multi-select:** checkboxes, Shift-click ranges, Ctrl+A, Delete key, Esc; bulk download (.zip), move, copy, star, trash
- **Move / Copy** with a folder picker, or drag items onto a folder, a breadcrumb, "My Drive" or "Trash"
- **Download folders as .zip** (stored, not re-compressed, so the phone's CPU stays free)
- **Folder upload** (button or drag & drop) keeps the sub-folder structure
- **Sort** by name/date/size and **filter** by photos/videos/audio/documents/archives
- **Admin page** (`/admin`, admins only): phone storage, usage per user, change quotas, disable/enable, make admin, sign out everywhere, delete account
- **Installable app (PWA):** "Install app" / "Add to Home screen" in Chrome/Edge/Safari
- **Garnatah theme:** black & pink, Nasrid star-and-arch logo, geometric tile background, arch welcome panel; no external fonts or images
- Email confirmation on sign-up, "Forgot password?" reset links by email
- Each user can only ever see their own files

## Roadmap ideas (next steps)

1. **Better sharing:** password/expiry on links, public folder links, sharing between users.
2. **Automatic backups**, WebDAV (map as a Windows drive).
3. **End-to-end encryption** (the MEGA approach) — files encrypted in the browser before upload.
4. **microSD storage** — put `DATA_DIR` on a USB-OTG drive or SD card for more space.
