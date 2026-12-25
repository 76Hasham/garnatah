let mode = 'login';           // 'login' | 'signup' | 'forgot'
let pendingEmail = '';
const $ = (id) => document.getElementById(id);

async function api(url, body) {
  const r = await fetch(url, {
    method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Drive': '1' },
    body: JSON.stringify(body),
  });
  const data = await r.json().catch(() => ({}));
  if (!r.ok) throw Object.assign(new Error(data.error || 'Something went wrong'), { data });
  return data;
}

function note(text, kind = 'info') {
  const n = $('note');
  n.textContent = text; n.className = 'note ' + kind;
  n.classList.toggle('hidden', !text);
}

function setMode(m) {
  mode = m;
  $('form').classList.remove('hidden'); $('inbox').classList.add('hidden');
  const signup = m === 'signup', forgot = m === 'forgot';
  $('sub').textContent = signup ? 'Create your free account' : forgot ? 'Enter your email and we’ll send you a reset link' : 'Sign in to your cloud drive';
  $('submit').textContent = signup ? 'Create account' : forgot ? 'Send reset link' : 'Sign in';
  $('passWrap').classList.toggle('hidden', forgot);
  $('password').required = !forgot;
  $('confirmWrap').classList.toggle('hidden', !signup);
  $('forgotWrap').classList.toggle('hidden', m !== 'login');
  $('password').autocomplete = signup ? 'new-password' : 'current-password';
  $('switchText').textContent = signup ? 'Already have an account?' : forgot ? 'Remembered it?' : 'No account?';
  $('switch').textContent = signup || forgot ? 'Sign in' : 'Create one';
  $('err').textContent = '';
}

function showInbox(title, text, canResend) {
  $('form').classList.add('hidden'); $('inbox').classList.remove('hidden');
  $('inboxTitle').textContent = title;
  $('inboxText').textContent = text;
  $('resend').classList.toggle('hidden', !canResend);
  $('inboxErr').textContent = '';
}

$('switch').onclick = (e) => { e.preventDefault(); note(''); setMode(mode === 'login' ? 'signup' : 'login'); };
$('toForgot').onclick = (e) => { e.preventDefault(); note(''); setMode('forgot'); };
$('backToLogin').onclick = (e) => { e.preventDefault(); note(''); setMode('login'); };

$('form').onsubmit = async (e) => {
  e.preventDefault();
  $('err').textContent = '';
  const email = $('email').value.trim();
  const password = $('password').value;
  if (mode === 'signup' && password !== $('confirm').value) { $('err').textContent = 'Passwords do not match'; return; }
  $('submit').disabled = true;
  try {
    if (mode === 'forgot') {
      await api('/api/forgot', { email });
      showInbox('Check your inbox', `If an account exists for ${email}, we’ve sent a link to reset your password. It expires in 1 hour. Check your spam folder too.`, false);
    } else if (mode === 'signup') {
      const r = await api('/api/signup', { email, password });
      if (!r.verify) { location.href = '/drive'; return; }
      pendingEmail = email;
      showInbox('Confirm your email', `We sent a confirmation link to ${email}. Click it to activate your account, then you can start uploading. Check your spam folder if you don’t see it.`, true);
      if (r.sent === false) $('inboxErr').textContent = 'We couldn’t send the email right now. Try “Resend email” in a minute.';
    } else {
      const r = await api('/api/login', { email, password });
      if (r.twofa) return showTwofa(r.ticket, r.digits);
      location.href = '/drive';
    }
  } catch (err) {
    if (err.data && err.data.code === 'unverified') {
      pendingEmail = err.data.email || email;
      showInbox('Confirm your email first', `Your account isn’t activated yet. Click the link we sent to ${pendingEmail}, or send a new one.`, true);
    } else {
      $('err').textContent = err.message;
    }
  } finally { $('submit').disabled = false; }
};

$('resend').onclick = async () => {
  $('resend').disabled = true; $('inboxErr').textContent = '';
  try {
    await api('/api/resend-verification', { email: pendingEmail });
    $('inboxErr').textContent = 'Sent. Give it a minute and check spam too.';
  } catch (err) { $('inboxErr').textContent = err.message; }
  setTimeout(() => { $('resend').disabled = false; }, 60000); // matches the server's 1-per-minute limit
};

// ---------- two-factor step ----------
let ticket = null, useRecovery = false, codeLen = 6;
function showTwofa(t, digits) {
  ticket = t; useRecovery = false; codeLen = digits === 8 ? 8 : 6;
  $('tfaCode').maxLength = codeLen; $('tfaCode').placeholder = codeLen === 8 ? '12345678' : '123456';
  $('form').classList.add('hidden'); $('inbox').classList.add('hidden'); $('twofa').classList.remove('hidden');
  setRecovery(false); $('tfaErr').textContent = ''; $('tfaCode').value = ''; $('tfaCode').focus();
}
function setRecovery(on) {
  useRecovery = on;
  $('tfaCode').classList.toggle('hidden', on); $('tfaRecovery').classList.toggle('hidden', !on);
  $('tfaText').textContent = on ? 'Enter one of the recovery codes you saved when you turned on two-factor sign-in. Each code works once.'
    : `Open your authenticator app (e.g. Aegis) and enter the ${codeLen}-digit code for Garnatah.`;
  $('tfaToggle').textContent = on ? 'Use the authenticator app instead' : 'Use a recovery code instead';
  (on ? $('tfaRecovery') : $('tfaCode')).focus();
}
$('tfaToggle').onclick = (e) => { e.preventDefault(); setRecovery(!useRecovery); };
$('tfaBack').onclick = (e) => { e.preventDefault(); $('twofa').classList.add('hidden'); setMode('login'); };
$('tfaCode').oninput = () => { $('tfaCode').value = $('tfaCode').value.replace(/\D/g, ''); if ($('tfaCode').value.length === codeLen) $('twofa').requestSubmit(); };
$('twofa').onsubmit = async (e) => {
  e.preventDefault(); $('tfaErr').textContent = ''; $('tfaSubmit').disabled = true;
  try {
    const body = useRecovery ? { ticket, recovery: $('tfaRecovery').value } : { ticket, code: $('tfaCode').value };
    const r = await api('/api/login/2fa', body);
    location.href = useRecovery ? `/drive?recovery=${r.recoveryLeft}` : '/drive';
  } catch (err) {
    $('tfaErr').textContent = err.message;
    if (/timed out|start again|password again/i.test(err.message)) setTimeout(() => { $('twofa').classList.add('hidden'); setMode('login'); }, 1800);
    $('tfaCode').value = '';
  } finally { $('tfaSubmit').disabled = false; }
};

// Messages passed back from /verify and /reset
const msg = new URLSearchParams(location.search).get('msg');
if (msg === 'resetlogin') note('Password changed. Sign in with your new password and your 2FA code.', 'info');
if (msg === 'verified') note('Email confirmed. Sign in to continue.', 'info');
if (msg === 'badlink') note('That link is invalid or has expired. Sign in to get a new confirmation email, or use “Forgot password?”.', 'error');

// Already logged in? Go straight to the drive. Hide sign-up if closed.
fetch('/api/me').then((r) => { if (r.ok) location.href = '/drive'; });
fetch('/api/config').then((r) => r.json()).then((c) => { if (!c.allowSignup) $('switchWrap').classList.add('hidden'); });
if (location.hash === '#signup') setMode('signup');
{ const m = new URLSearchParams(location.search).get('mode'); if (m === 'signup' || m === 'forgot') setMode(m); }   // links from the Android app

// "Get the app" buttons: shown only for apps that have been published (version files written by the build scripts).
function showApp(jsonUrl, btn, ver) {
  return fetch(jsonUrl, { cache: 'no-store' }).then((r) => (r.ok ? r.json() : null)).then((v) => {
    if (!v || !v.versionName) return false;
    const mb = v.size ? ` · ${(v.size / 1048576).toFixed(1)} MB` : '';
    $(ver).textContent = `Version ${v.versionName}${mb}`;
    $(btn).hidden = false;
    return true;
  }).catch(() => false);
}
Promise.all([
  showApp('/app/version.json', 'appAndroid', 'appAndroidVer'),
  showApp('/app/windows.json', 'appWindows', 'appWindowsVer'),
]).then((r) => { if (r.some(Boolean)) $('getApps').hidden = false; });
