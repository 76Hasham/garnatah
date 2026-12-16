#!/data/data/com.termux/files/usr/bin/bash
# Safety net: Android's JobScheduler runs this every ~15 minutes (and after reboots),
# even if Android killed Termux. If the server is down, it brings everything back.
# Schedule it once with:  bash scripts/schedule-revive.sh
# Jobs run without Termux's normal environment, so set it up and call node directly.
export PREFIX=/data/data/com.termux/files/usr
export HOME=/data/data/com.termux/files/home
export PATH=$PREFIX/bin:$PATH
export TMPDIR=$PREFIX/tmp
[ -f "$PREFIX/lib/libtermux-exec.so" ] && export LD_PRELOAD="$PREFIX/lib/libtermux-exec.so"
LOG=$HOME/revive.log
PM2="$PREFIX/bin/node $PREFIX/lib/node_modules/pm2/bin/pm2"

termux-wake-lock 2>/dev/null
pgrep -x sshd >/dev/null || { sshd; echo "$(date '+%F %T') sshd started" >> "$LOG"; }

if ! curl -fsS -m 10 -o /dev/null http://127.0.0.1:3000/api/config; then
  echo "$(date '+%F %T') server was down - resurrecting" >> "$LOG"
  $PM2 resurrect >> "$LOG" 2>&1
fi
tail -n 200 "$LOG" > "$LOG.tmp" 2>/dev/null && mv "$LOG.tmp" "$LOG"
