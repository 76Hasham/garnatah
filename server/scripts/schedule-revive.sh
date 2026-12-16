#!/data/data/com.termux/files/usr/bin/bash
# Registers revive.sh with Android's JobScheduler (needs the Termux:API app + `pkg install termux-api`).
# --persisted keeps the job across reboots. Android's minimum period is 15 minutes.
# Note: "--network none" crashes Termux:API 0.53 (NullPointerException in formatJobInfo), so we use "any".
set -e
cd "$(dirname "$0")"
chmod +x revive.sh
termux-job-scheduler --cancel --job-id 7 >/dev/null 2>&1 || true
termux-job-scheduler \
  --job-id 7 \
  --script "$PWD/revive.sh" \
  --period-ms 900000 \
  --persisted true \
  --network any --battery-not-low false
echo "Scheduled. Check with: termux-job-scheduler --pending"
