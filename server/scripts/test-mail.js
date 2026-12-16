// Checks the email settings in .env and sends a test message.
//   node scripts/test-mail.js you@example.com
process.chdir(require('path').join(__dirname, '..'));
const fs = require('fs');
if (fs.existsSync('.env')) for (const line of fs.readFileSync('.env', 'utf8').split(/\r?\n/)) {
  const m = line.match(/^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*?)\s*$/);
  if (m && !line.trim().startsWith('#')) process.env[m[1]] = m[2].replace(/^(["'])(.*)\1$/, '$2');
}
const Mailer = require('../mailer');
const to = process.argv[2];
if (!to) { console.log('Usage: node scripts/test-mail.js you@example.com'); process.exit(1); }
(async () => {
  const mailer = Mailer.create();
  if (!mailer.configured) { console.log('✗ SMTP is not configured in .env'); process.exit(1); }
  try {
    console.log('Connecting to', process.env.SMTP_HOST + ':' + (process.env.SMTP_PORT || 465), '…');
    await mailer.verify();
    console.log('✓ Login to the mail server worked');
    await mailer.send({ to, subject: 'Garnatah test email', ...Mailer.template({
      title: 'It works!', intro: 'Your Garnatah server can send email.', button: 'Open Garnatah',
      url: process.env.PUBLIC_URL || 'https://example.com', outro: 'You can delete this message.' }) });
    console.log('✓ Test email sent to', to, '(check spam too)');
  } catch (e) {
    console.log('✗ Failed:', e.message);
    if (/Invalid login|Username and Password not accepted|535/.test(e.message)) console.log('  → Wrong user or App Password. Gmail needs an App Password, not your normal password.');
    if (/ETIMEDOUT|ECONNREFUSED|ENOTFOUND/.test(e.message)) console.log('  → Can’t reach the mail server. Check internet/DNS, or try SMTP_PORT=587.');
    process.exit(1);
  }
})();
