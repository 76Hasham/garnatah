// PM2 process file: keeps the drive and the Cloudflare tunnel running and restarts them if they crash.
module.exports = {
  apps: [
    {
      name: 'phonedrive',
      script: 'server.js',
      cwd: __dirname,
      env: {
        PORT: 3000,
        DEFAULT_QUOTA_GB: 5,   // storage per user
        MAX_FILE_GB: 20,       // largest single file (uploaded in 8 MB chunks)
        ALLOW_SIGNUP: 'true',  // set to 'false' once your users have signed up
        NODE_NO_WARNINGS: 1,
      },
    },
    {
      // Quick tunnel: gives a random https://xxxx.trycloudflare.com address (changes on restart).
      // For a permanent address on your own domain, see SETUP.md step 7.
      name: 'tunnel',
      script: 'cloudflared',
      args: 'tunnel --no-autoupdate --url http://localhost:3000',
      interpreter: 'none',
    },
    {
      // Health checks every minute: wake lock, sshd, app and tunnel (see scripts/watchdog.sh).
      name: 'watchdog',
      script: 'scripts/watchdog.sh',
      interpreter: 'bash',
    },
  ],
};
