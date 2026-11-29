// Admin sign-in (s-auth step 1). Google popup through the Firebase JS SDK (compat build, vendored next to this file),
// then the ID token goes to POST /session, which checks it and sets the session cookie. The browser keeps no
// Firebase session afterwards: the admin service's own cookie is the session.
(function () {
  "use strict";
  var button = document.getElementById("google-sign-in");
  var error = document.getElementById("sign-in-error");
  if (!button || !window.firebase) return;

  var app = firebase.initializeApp({
    apiKey: button.dataset.apiKey,
    authDomain: button.dataset.authDomain,
    projectId: button.dataset.projectId,
  }, "yb-admin");
  var auth = app.auth();
  if (button.dataset.emulator) auth.useEmulator(button.dataset.emulator, { disableWarnings: true });

  function show(message) {
    error.textContent = message;
    button.disabled = false;
  }

  button.addEventListener("click", function () {
    button.disabled = true;
    error.textContent = "";
    auth.signInWithPopup(new firebase.auth.GoogleAuthProvider())
      .then(function (credential) { return credential.user.getIdToken(); })
      .then(function (idToken) {
        return fetch("/session", {
          method: "POST",
          credentials: "same-origin",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ idToken: idToken }),
        });
      })
      .then(function (response) {
        return response.json().then(function (body) {
          auth.signOut();
          if (response.ok) window.location.assign(body.next);
          else show((body.error && body.error.message) || "Sign-in failed.");
        });
      })
      .catch(function () { show("Sign-in was cancelled or failed. Try again."); });
  });
})();
