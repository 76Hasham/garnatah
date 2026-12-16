const $ = (id) => document.getElementById(id);
const token = new URLSearchParams(location.search).get('token') || '';
// Remove the token from the address bar so it isn't left in history or shared by accident.
history.replaceState(null, '', '/reset');

$('form').onsubmit = async (e) => {
  e.preventDefault();
  $('err').textContent = '';
  const password = $('password').value;
  if (password !== $('confirm').value) { $('err').textContent = 'Passwords do not match'; return; }
  $('submit').disabled = true;
  try {
    const r = await fetch('/api/reset', {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Drive': '1' },
      body: JSON.stringify({ token, password }),
    });
    const data = await r.json().catch(() => ({}));
    if (!r.ok) throw new Error(data.error || 'Something went wrong');
    location.href = data.login ? '/?msg=resetlogin' : '/drive?reset=1';
  } catch (err) {
    $('err').textContent = err.message;
    $('submit').disabled = false;
  }
};
