#!/data/data/com.termux/files/usr/bin/bash
# PhoneDrive watchdog — runs forever under PM2 and keeps the server healthy.
#  * re-takes the Termux wake lock (stops the CPU sleeping)
#  * makes sure sshd is running
#  * restarts the app if it stops answering
#  * restarts the tunnel if the public address stops answering for ~3 minutes
#  * writes the current public address to ~/phonedrive/public-url.txt
# Start it with:  pm2 start scripts/watchdog.sh --name watchdog --interpreter bash && pm2 save

cd "$(dirname "$0")/.."
LOG=~/.pm2/logs/tunnel-error.log
APP_FAILS=0
NET_FAILS=0

log() { echo "$(date '+%F %T') $*"; }

while true; do
  # 1. Keep the CPU awake and SSH available.
  termux-wake-lock 2>/dev/null
  pgrep -x sshd >/dev/null || { sshd && log "sshd was down — started"; }

  # 2. Is the app answering locally?
  if curl -fsS -m 10 http://127.0.0.1:3000/api/config >/dev/null; then
    APP_FAILS=0
  else
    APP_FAILS=$((APP_FAILS + 1))
    log "app not answering ($APP_FAILS)"
    if [ "$APP_FAILS" -ge 2 ]; then pm2 restart phonedrive >/dev/null && log "restarted phonedrive"; APP_FAILS=0; fi
  fi

  # 3. Is the public address answering? (only if the phone has internet at all)
  # Own domain (PUBLIC_URL in .env) if set, otherwise the latest temporary trycloudflare address.
  URL=$(grep -E '^PUBLIC_URL=' .env 2>/dev/null | tail -1 | cut -d= -f2- | tr -d '"'"'"' ')
  [ -z "$URL" ] && URL=$(grep -ao 'https://[a-z0-9-]*\.trycloudflare\.com' "$LOG" 2>/dev/null | tail -1)
  [ -n "$URL" ] && echo "$URL" > public-url.txt
  if [ -n "$URL" ] && curl -fsS -m 10 -o /dev/null https://1.1.1.1/cdn-cgi/trace; then
    if curl -fsS -m 15 -o /dev/null "$URL/api/config"; then
      NET_FAILS=0
    else
      NET_FAILS=$((NET_FAILS + 1))
      log "public address not answering ($NET_FAILS): $URL"
      if [ "$NET_FAILS" -ge 3 ]; then
        pm2 restart tunnel >/dev/null && log "restarted tunnel"
        NET_FAILS=0
        sleep 30
      fi
    fi
  fi

  sleep 60
done
