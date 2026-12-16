// Garnatah line icons (original, 24x24, drawn with currentColor). No emoji anywhere in the UI.
const ICON_PATHS = {
  folder: '<path d="M3 7.5A2.5 2.5 0 0 1 5.5 5H9l2 2h7.5A2.5 2.5 0 0 1 21 9.5v8A2.5 2.5 0 0 1 18.5 20h-13A2.5 2.5 0 0 1 3 17.5z"/>',
  clock: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3.2 2"/>',
  star: '<path d="M12 3.2l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17.3l-5.4 2.8 1-6.1-4.4-4.3 6.1-.9z"/>',
  trash: '<path d="M4 7h16M9.5 7V4.5h5V7M6 7l1 13h10l1-13M10 11v5.5M14 11v5.5"/>',
  grid: '<rect x="4" y="4" width="7" height="7" rx="1.5"/><rect x="13" y="4" width="7" height="7" rx="1.5"/><rect x="4" y="13" width="7" height="7" rx="1.5"/><rect x="13" y="13" width="7" height="7" rx="1.5"/>',
  list: '<path d="M9 6h11M9 12h11M9 18h11M4.5 6h.01M4.5 12h.01M4.5 18h.01"/>',
  upload: '<path d="M12 15.5V4M7 9l5-5 5 5M4 20h16"/>',
  download: '<path d="M12 4v11.5M7 11l5 5 5-5M4 20h16"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
  user: '<circle cx="12" cy="8" r="4"/><path d="M4 20.5c1.4-3.8 4.4-6 8-6s6.6 2.2 8 6"/>',
  userPlus: '<circle cx="10" cy="8" r="4"/><path d="M3 20.5c1.3-3.8 4-6 7-6s5.7 2.2 7 6M19 8v6M16 11h6"/>',
  mail: '<rect x="3" y="5" width="18" height="14" rx="2"/><path d="M3.5 7l8.5 6 8.5-6"/>',
  lock: '<rect x="5" y="11" width="14" height="10" rx="2"/><path d="M8 11V8a4 4 0 0 1 8 0v3"/>',
  unlock: '<rect x="5" y="11" width="14" height="10" rx="2"/><path d="M8 11V8a4 4 0 0 1 7.6-1.7"/>',
  key: '<circle cx="8" cy="15" r="4"/><path d="M11 12l9-9M16.5 6.5l3 3"/>',
  shield: '<path d="M12 3l8 3v6c0 5-3.4 8-8 9-4.6-1-8-4-8-9V6z"/><path d="M8.8 12.2l2.2 2.2 4.4-4.6"/>',
  laptop: '<rect x="4.5" y="5" width="15" height="10.5" rx="1.5"/><path d="M2 19h20"/>',
  phone: '<rect x="7" y="2.5" width="10" height="19" rx="2"/><path d="M11 18h2"/>',
  check: '<path d="M5 12.5l4.5 4.5L19 7.5"/>',
  x: '<path d="M6 6l12 12M18 6L6 18"/>',
  alert: '<path d="M12 3.5l9.5 16.5h-19z"/><path d="M12 10v4.5M12 17.2h.01"/>',
  info: '<circle cx="12" cy="12" r="9"/><path d="M12 11v5.5M12 8h.01"/>',
  logout: '<path d="M14 4h4.5A1.5 1.5 0 0 1 20 5.5v13a1.5 1.5 0 0 1-1.5 1.5H14M10 8l-4 4 4 4M6 12h10"/>',
  tools: '<path d="M4 6h9M17 6h3M4 12h3M11 12h9M4 18h11M19 18h1"/><circle cx="15" cy="6" r="2"/><circle cx="9" cy="12" r="2"/><circle cx="17" cy="18" r="2"/>',
  play: '<path d="M8 5.5v13l10.5-6.5z" fill="currentColor" stroke="none"/>',
  image: '<rect x="3.5" y="4.5" width="17" height="15" rx="2"/><circle cx="9" cy="10" r="1.8"/><path d="M4 17l5-4.5 4 3.5 3-2.5 4.5 4"/>',
  video: '<rect x="3" y="6" width="13" height="12" rx="2"/><path d="M16 10.5l5-3v9l-5-3"/>',
  music: '<path d="M9 18V5.5l10-2V16"/><circle cx="6.5" cy="18" r="2.5"/><circle cx="16.5" cy="16" r="2.5"/>',
  link: '<path d="M10 14a4.5 4.5 0 0 0 6.4 0l3-3a4.5 4.5 0 0 0-6.4-6.4l-1 1M14 10a4.5 4.5 0 0 0-6.4 0l-3 3a4.5 4.5 0 0 0 6.4 6.4l1-1"/>',
  pause: '<rect x="6.5" y="5" width="3.8" height="14" rx="1" fill="currentColor" stroke="none"/><rect x="13.7" y="5" width="3.8" height="14" rx="1" fill="currentColor" stroke="none"/>',
  next: '<path d="M6 5.5v13l9.5-6.5z" fill="currentColor" stroke="none"/><path d="M18.5 5.5v13"/>',
  prev: '<path d="M18 5.5v13l-9.5-6.5z" fill="currentColor" stroke="none"/><path d="M5.5 5.5v13"/>',
  rewind: '<path d="M5 12a7 7 0 1 0 2.1-5M5 3.5V7h3.5"/>',
  forward: '<path d="M19 12a7 7 0 1 1-2.1-5M19 3.5V7h-3.5"/>',
  repeat: '<path d="M17 3.5l3 3-3 3M20 6.5H8a4 4 0 0 0-4 4V12M7 20.5l-3-3 3-3M4 17.5h12a4 4 0 0 0 4-4V12"/>',
  fullscreen: '<path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5"/>',
  pip: '<rect x="3" y="5" width="18" height="14" rx="2"/><rect x="12" y="11" width="7" height="6" rx="1" fill="currentColor" stroke="none"/>',
  volume: '<path d="M4 9.5h3.5L12 5.5v13l-4.5-4H4z"/><path d="M15.5 9a4 4 0 0 1 0 6M18 6.5a7.5 7.5 0 0 1 0 11"/>',
  mute: '<path d="M4 9.5h3.5L12 5.5v13l-4.5-4H4z"/><path d="M16 9.5l5 5M21 9.5l-5 5"/>',
  zoomIn: '<circle cx="11" cy="11" r="6.5"/><path d="M16 16l4.5 4.5M11 8v6M8 11h6"/>',
  copy: '<rect x="8" y="8" width="12" height="12" rx="2"/><path d="M16 8V5.5A1.5 1.5 0 0 0 14.5 4h-9A1.5 1.5 0 0 0 4 5.5v9A1.5 1.5 0 0 0 5.5 16H8"/>',
  clipboard: '<rect x="5" y="4.5" width="14" height="16" rx="2"/><path d="M9 4.5V3.5h6v1M9 10h6M9 14h4"/>',
  wifiOff: '<path d="M2.5 9a15 15 0 0 1 19 0M5.5 12.5a10.5 10.5 0 0 1 13 0M9 16a5.5 5.5 0 0 1 6 0M12 19.5h.01M3 3l18 18"/>',
};
function icon(name, cls = '') {
  const t = document.createElement('template');
  t.innerHTML = `<svg class="ico ${cls}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${ICON_PATHS[name] || ''}</svg>`;
  return t.content.firstElementChild;
}

// Security-log events: icon, tone (ok / bad / info) and wording — shared by Account and Admin pages.
const EVENT_INFO = {
  login: ['check', 'ok', 'Signed in'], login_failed: ['alert', 'bad', 'Wrong password'], login_2fa_failed: ['alert', 'bad', 'Wrong 2FA code'],
  account_locked: ['lock', 'bad', 'Account locked (too many wrong attempts)'],
  password_changed: ['key', 'info', 'Password changed'], password_reset: ['key', 'info', 'Password reset by email'],
  password_check_failed: ['alert', 'bad', 'Wrong password (account settings)'],
  'email_changed': ['mail', 'info', 'Email address changed'],
  '2fa_enabled': ['shield', 'ok', 'Two-factor sign-in turned on'], '2fa_disabled': ['unlock', 'info', 'Two-factor sign-in turned off'],
  '2fa_check_failed': ['alert', 'bad', 'Wrong 2FA code (account settings)'], recovery_codes_regenerated: ['shield', 'info', 'New recovery codes made'],
  session_revoked: ['logout', 'info', 'Signed out a device'], sessions_revoked: ['logout', 'info', 'Signed out other devices'],
  signup: ['userPlus', 'ok', 'Account created'], email_verified: ['mail', 'ok', 'Email confirmed'], account_deleted: ['trash', 'bad', 'Account deleted'],
  admin_changed_user: ['tools', 'info', 'Admin changed a user'], admin_deleted_user: ['tools', 'bad', 'Admin deleted a user'],
  admin_signed_out_user: ['tools', 'info', 'Admin signed a user out'],
  folder_shared: ['link', 'info', 'Shared a folder with a link'],
};
function eventLabel(type) {
  const [ic, tone, text] = EVENT_INFO[type] || ['info', 'info', type];
  const span = document.createElement('span');
  span.className = 'ev ev-' + tone;
  span.append(icon(ic), document.createTextNode(text));
  return span;
}
