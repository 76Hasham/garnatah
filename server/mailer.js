// Sends emails over SMTP (Gmail, Brevo, Resend, Zoho... anything with SMTP).
// Settings come from .env (SMTP_HOST, SMTP_PORT, SMTP_USER, SMTP_PASS, MAIL_FROM).
// If SMTP isn't configured, emails are printed to the server log instead (pm2 logs phonedrive).
const nodemailer = require('nodemailer');

function create() {
  const host = process.env.SMTP_HOST;
  const port = Number(process.env.SMTP_PORT || 465);
  const from = process.env.MAIL_FROM || process.env.SMTP_USER;
  const configured = !!(host && process.env.SMTP_USER && process.env.SMTP_PASS);

  const transport = configured
    ? nodemailer.createTransport({
        host, port,
        secure: port === 465,                       // 465 = TLS from the start
        requireTLS: port === 587,                   // 587 = must upgrade with STARTTLS (never send in the clear)
        auth: { user: process.env.SMTP_USER, pass: process.env.SMTP_PASS },
        connectionTimeout: 15000, greetingTimeout: 15000, socketTimeout: 20000,
      })
    : null;

  if (!configured) console.warn('[mail] SMTP not configured — emails will be printed to this log instead of sent.');

  async function send({ to, subject, text, html }) {
    if (!transport) {
      console.log(`[mail] (not sent, SMTP not configured)\n  To: ${to}\n  Subject: ${subject}\n  ${text.replace(/\n/g, '\n  ')}`);
      return { logged: true };
    }
    await transport.sendMail({ from, to, subject, text, html });
    return { sent: true };
  }

  async function verify() {
    if (!transport) return 'not configured';
    await transport.verify();
    return 'ok';
  }

  return { configured, send, verify };
}

// Simple branded email with one button.
function template({ title, intro, button, url, outro }) {
  let host = 'Garnatah'; try { host = new URL(url).host; } catch {}
  const text = `${title}\n\n${intro}\n\n${button}: ${url}\n\n${outro}\n\nYou received this email because this address was used on Garnatah (${host}), a private cloud drive. If that wasn't you, you can ignore this message and nothing will change. This mailbox isn't monitored, so please don't reply.\n\n— Garnatah`;
  const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
  const html = `<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="color-scheme" content="dark light"><title>${esc(title)}</title></head><body style="margin:0;background:#0a0a0b;font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;color:#f6eff3">
  <table width="100%" cellpadding="0" cellspacing="0" style="background:#0a0a0b"><tr><td align="center" style="padding:32px 12px">
  <table width="100%" style="max-width:460px;background:#141315;border:1px solid #2b262a;border-radius:14px;padding:28px" cellpadding="0" cellspacing="0"><tr><td>
    <div style="font-weight:800;font-size:20px;letter-spacing:.03em;margin-bottom:18px;color:#f6eff3"><span style="display:inline-block;width:16px;height:16px;background:#c9367f;transform:rotate(45deg);border-radius:2px;vertical-align:-1px;margin:0 10px 0 2px"></span>Garnatah <span style="color:#e0559a;font-weight:400;font-size:16px">غرناطة</span></div>
    <h1 style="font-size:20px;margin:0 0 12px;color:#f6eff3">${esc(title)}</h1>
    <p style="font-size:15px;line-height:1.5;margin:0 0 22px;color:#d8cdd3">${esc(intro)}</p>
    <a href="${esc(url)}" style="display:inline-block;background:#c9367f;color:#ffffff;text-decoration:none;padding:12px 22px;border-radius:9px;font-weight:700">${esc(button)}</a>
    <p style="font-size:13px;color:#a79ca3;line-height:1.5;margin:22px 0 0">${esc(outro)}<br><br>If the button doesn't work, copy this link:<br><span style="word-break:break-all;color:#e0559a">${esc(url)}</span></p>
    <p style="font-size:12px;color:#7d7379;line-height:1.5;margin:22px 0 0;border-top:1px solid #2b262a;padding-top:14px">You received this email because this address was used on Garnatah (${esc(host)}), a private cloud drive. If that wasn't you, you can ignore this message and nothing will change. This mailbox isn't monitored, so please don't reply.</p>
  </td></tr></table></td></tr></table></body></html>`;
  return { text, html };
}

module.exports = { create, template };
