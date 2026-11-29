// "Sign in to delete" on /delete-account (M17 S8, Q4a). States: signed out -> confirm -> done, or an error on confirm.
// Sign-in is the Firebase JS SDK (compat build, vendored in assets/vendor/, Apache-2.0), kept in memory only: nothing is stored in
// the browser and closing the tab ends the session. The ID token goes in the Authorization header of the same
// DELETE /v1/me the apps call (no cookies, so no CSRF); the API's CORS allow-list must name this site's origin.
// The words match the apps (shared PrivacyText), with the site's typographic apostrophes.
(() => {
  const $ = (id) => document.getElementById(id);
  const root = $('da');
  const config = window.YB_SITE_CONFIG; // assets/site-config.js: null where the site has no Firebase project yet
  if (!root || !config) return;

  const OFFLINE = 'You’re offline. Connect and try again.';
  const DELETE_FAILED = 'Couldn’t delete your account. Try again.';
  const SIGN_IN_FAILED = 'Sign-in was cancelled or failed. Try again.';
  const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

  // The SDK (~175 KB) loads on the first touch or focus inside the section, not on page load: a plain visit downloads
  // nothing extra, and on phones and Safari the SDK's start loads Google's sign-in iframe from apis.google.com.
  let auth = null;
  let ready = null;
  const load = (src) => new Promise((resolve, reject) => {
    const script = Object.assign(document.createElement('script'), { src, onload: resolve, onerror: reject });
    document.head.append(script);
  });
  const startAuth = () => (ready ??= (async () => {
    root.removeEventListener('pointerdown', warmUp, true);
    root.removeEventListener('focusin', warmUp);
    await load('/assets/vendor/firebase-app-compat.js'); // the auth build needs the app build first
    await load('/assets/vendor/firebase-auth-compat.js');
    auth = firebase.initializeApp(config.firebase, 'yb-delete').auth();
    if (config.authEmulator) auth.useEmulator(config.authEmulator, { disableWarnings: true });
    await auth.setPersistence(firebase.auth.Auth.Persistence.NONE);
  })().catch((e) => {
    ready = null; // offline at first touch: the next sign-in tries again
    throw e;
  }));
  const warmUp = () => { startAuth().catch(() => {}); };

  const views = { signin: $('da-signin'), confirm: $('da-confirm'), done: $('da-done') };
  const signInButtons = [$('da-google'), $('da-apple'), $('da-email-submit')];
  const confirmButtons = [$('da-cancel'), $('da-delete')];
  let idempotencyKey = null; // one per confirm screen, so a retry after a lost answer replays the same 202

  const show = (name, focus) => {
    for (const [key, el] of Object.entries(views)) el.hidden = key !== name;
    $('da-title').hidden = name !== 'signin'; // "Sign in to delete" heads the sign-in step only
    if (focus) focus.focus();
  };
  const message = (box, text) => {
    box.hidden = !text;
    box.lastElementChild.textContent = text || ''; // the text span after the icon
  };
  const setDisabled = (buttons, on) => buttons.forEach((b) => { b.disabled = on; });

  /** "27 Dec 2026" in the viewer's time zone, like the apps' notice; null when the API sent no usable date. */
  const day = (iso) => {
    const d = new Date(iso);
    return iso && !Number.isNaN(d.getTime()) ? `${d.getDate()} ${MONTHS[d.getMonth()]} ${d.getFullYear()}` : null;
  };

  const signIn = async (start) => {
    message($('da-signin-err'), null);
    setDisabled(signInButtons, true);
    try {
      await startAuth();
      const { user } = await start();
      $('da-password').value = '';
      $('da-who').textContent = user.email ? `Signed in as ${user.email}` : '';
      idempotencyKey = crypto.randomUUID();
      message($('da-error'), null);
      show('confirm', $('da-cancel')); // Cancel is the default, as in the app's dialog
    } catch (e) {
      const closed = e && (e.code === 'auth/popup-closed-by-user' || e.code === 'auth/cancelled-popup-request');
      if (!closed) message($('da-signin-err'), navigator.onLine ? SIGN_IN_FAILED : OFFLINE);
    } finally {
      setDisabled(signInButtons, false);
    }
  };

  const finish = async (dueAt) => {
    const date = day(dueAt);
    views.done.textContent = date
      ? `This account is being deleted. It’ll be gone by ${date}.`
      : 'This account is being deleted.';
    await auth.signOut().catch(() => {});
    show('done', views.done);
  };

  const fail = (text) => {
    views.confirm.removeAttribute('aria-busy');
    setDisabled(confirmButtons, false);
    message($('da-error'), text);
    $('da-delete').focus();
  };

  const deleteAccount = async () => {
    message($('da-error'), null);
    if (!navigator.onLine) return fail(OFFLINE);
    setDisabled(confirmButtons, true);
    views.confirm.setAttribute('aria-busy', 'true'); // the calling state: both buttons off until the API answers
    let response;
    try {
      const token = await auth.currentUser.getIdToken();
      response = await fetch(`${config.api}/v1/me`, {
        method: 'DELETE',
        headers: { Authorization: `Bearer ${token}`, 'Idempotency-Key': idempotencyKey },
        credentials: 'omit',
        cache: 'no-store',
      });
    } catch {
      return fail(navigator.onLine ? DELETE_FAILED : OFFLINE);
    }
    const body = await response.json().catch(() => null);
    if (response.status === 202) return finish(body && body.dueAt);
    // Already being deleted (another device, or a retry after the session was revoked): same notice, no date.
    if (response.status === 401 && body && body.error && body.error.code === 'account_deleting') return finish(null);
    return fail(DELETE_FAILED);
  };

  $('da-google').addEventListener('click', () => signIn(() => auth.signInWithPopup(new firebase.auth.GoogleAuthProvider())));
  $('da-apple').addEventListener('click', () => signIn(() => {
    const apple = new firebase.auth.OAuthProvider('apple.com'); // inside: the SDK is loaded by now
    apple.addScope('email');
    return auth.signInWithPopup(apple);
  }));
  $('da-email-form').addEventListener('submit', (e) => {
    e.preventDefault(); // the browser has already checked both fields are filled in (required)
    signIn(() => auth.signInWithEmailAndPassword($('da-email').value.trim(), $('da-password').value));
  });
  $('da-cancel').addEventListener('click', async () => {
    await auth.signOut().catch(() => {});
    $('da-password').value = '';
    show('signin', $('da-title'));
  });
  $('da-delete').addEventListener('click', deleteAccount);

  root.addEventListener('pointerdown', warmUp, true);
  root.addEventListener('focusin', warmUp);
  root.hidden = false;
})();
