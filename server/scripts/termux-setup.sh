#!/data/data/com.termux/files/usr/bin/bash
# One-shot installer for PhoneDrive on Termux. Run from the phonedrive folder:
#   bash scripts/termux-setup.sh
set -e
cd "$(dirname "$0")/.."

echo "==> Updating packages"
pkg update -y && pkg upgrade -y

echo "==> Installing Node.js, OpenSSH, cloudflared, ffmpeg"
pkg install -y nodejs-lts openssh cloudflared ffmpeg curl procps

NODE_MAJOR=$(node -p 'process.versions.node.split(".")[0]')
NODE_MINOR=$(node -p 'process.versions.node.split(".")[1]')
if [ "$NODE_MAJOR" -lt 22 ] || { [ "$NODE_MAJOR" -eq 22 ] && [ "$NODE_MINOR" -lt 13 ]; }; then
  echo "Node $(node -v) is too old; installing current nodejs instead"
  pkg install -y nodejs
fi

echo "==> Installing app dependencies"
npm install --omit=dev --no-audit --no-fund
npm install -g pm2

echo "==> Starting drive + tunnel under PM2"
pm2 start ecosystem.config.js
pm2 save

echo "==> Auto-start on phone reboot (needs the Termux:Boot app)"
mkdir -p ~/.termux/boot
cat > ~/.termux/boot/start-phonedrive.sh <<'EOF'
#!/data/data/com.termux/files/usr/bin/sh
exec >> ~/boot.log 2>&1
echo "=== boot $(date)"
termux-wake-lock
i=0
while ! curl -s -m 3 -o /dev/null https://1.1.1.1 && [ $i -lt 60 ]; do sleep 2; i=$((i+1)); done
/data/data/com.termux/files/usr/bin/bash ~/phonedrive/scripts/revive.sh
echo "started"
EOF
chmod +x ~/.termux/boot/start-phonedrive.sh

termux-wake-lock || true

echo
echo "Done. Your public address appears in the tunnel log in a few seconds:"
echo "   grep -o 'https://[a-z0-9-]*\.trycloudflare\.com' ~/.pm2/logs/tunnel-error.log | tail -1"
