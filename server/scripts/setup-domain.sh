#!/data/data/com.termux/files/usr/bin/bash
# Switch PhoneDrive from the temporary trycloudflare.com address to your own domain
# using a permanent Cloudflare "named tunnel".
#
#   bash ~/phonedrive/scripts/setup-domain.sh garnatah.site drive.garnatah.site www.garnatah.site
#
# The first name is the main address; any extra names point at the same server and are
# redirected to the main one by Garnatah itself (so old links keep working).
#
# Before running: the domain must already be added to your Cloudflare account
# (nameservers changed at the registrar and showing "Active" in Cloudflare).
set -e
HOST="$1"
EXTRA=("${@:2}")
NAME="phonedrive"
APP_DIR="$(cd "$(dirname "$0")/.." && pwd)"
CF="$HOME/.cloudflared"

for h in "$HOST" "${EXTRA[@]}"; do
  if [ -z "$h" ] || ! echo "$h" | grep -qE '^[a-z0-9.-]+\.[a-z]{2,}$'; then
    echo "Usage: bash scripts/setup-domain.sh main.domain [other.names ...]"; exit 1
  fi
done
mkdir -p "$CF"

# 1. Authorise this phone for your Cloudflare account (one time).
if [ ! -f "$CF/cert.pem" ]; then
  echo
  echo "==> STEP 1/4: authorise this phone with Cloudflare"
  echo "    A link will appear below. Open it on your laptop, sign in to Cloudflare,"
  echo "    pick your domain, and click Authorize. This window continues by itself."
  echo
  cloudflared tunnel login
fi

# 2. Create the permanent tunnel (once).
echo "==> STEP 2/4: creating the tunnel '$NAME' (if it doesn't exist yet)"
tunnel_id() {
  cloudflared tunnel list --output json 2>/dev/null | node -e '
    let s = ""; process.stdin.on("data", (d) => (s += d)).on("end", () => {
      try { const t = JSON.parse(s).find((x) => x.name === process.argv[1] && (!x.deleted_at || String(x.deleted_at).startsWith("0001"))); if (t) console.log(t.id); } catch {}
    });' "$NAME"
}
ID="$(tunnel_id)"
if [ -z "$ID" ]; then cloudflared tunnel create "$NAME"; ID="$(tunnel_id)"; fi
if [ -z "$ID" ] || [ ! -f "$CF/$ID.json" ]; then
  echo "!! Couldn't find the tunnel credentials ($CF/$ID.json)."
  echo "   If the tunnel was created on another device, delete it in the Cloudflare dashboard and run this again."
  exit 1
fi
echo "    tunnel id: $ID"

cat > "$CF/config.yml" <<EOF
# Written by PhoneDrive's setup-domain.sh
tunnel: $ID
credentials-file: $CF/$ID.json
ingress:
$(for h in "$HOST" "${EXTRA[@]}"; do printf '  - hostname: %s\n    service: http://localhost:3000\n' "$h"; done)
  - service: http_status:404
EOF

# 3. Point drive.yourdomain at the tunnel (creates the DNS record in Cloudflare).
echo "==> STEP 3/4: pointing ${HOST} ${EXTRA[*]} at the tunnel"
for h in "$HOST" "${EXTRA[@]}"; do cloudflared tunnel route dns --overwrite-dns "$NAME" "$h"; done

# 4. Tell PhoneDrive its address and restart everything on the permanent tunnel.
echo "==> STEP 4/4: switching Garnatah over"
cd "$APP_DIR"
touch .env
sed -i '/^PUBLIC_URL=/d' .env
echo "PUBLIC_URL=https://$HOST" >> .env
echo "https://$HOST" > public-url.txt
# Keep ecosystem.config.js in step, so a fresh "pm2 start ecosystem.config.js" uses the named tunnel too.
if [ -f ecosystem.config.js ]; then
  sed -i "s#^\(\s*\)args: 'tunnel .*#\1args: 'tunnel --no-autoupdate --config $CF/config.yml run $NAME',#" ecosystem.config.js
fi
pm2 delete tunnel >/dev/null 2>&1 || true
pm2 start cloudflared --name tunnel --interpreter none -- tunnel --no-autoupdate --config "$CF/config.yml" run "$NAME"
pm2 restart phonedrive --update-env >/dev/null
pm2 restart watchdog >/dev/null 2>&1 || true
pm2 save >/dev/null

echo
echo "    Waiting for the tunnel to connect…"
for i in $(seq 1 20); do
  sleep 3
  if curl -fsS -m 10 -o /dev/null "https://$HOST/api/config"; then
    echo; echo "✅ Done! Garnatah is now at:  https://$HOST"; echo "   This address is permanent — it survives restarts and reboots."; exit 0
  fi
done
echo
echo "⚠️  The tunnel is running but https://$HOST isn't answering yet."
echo "    New DNS can take a few minutes. Check with:  pm2 logs tunnel --lines 20 --nostream"
