// Per-environment settings for the static site. Only the local stack has a Firebase project and API so far, so
// everywhere else this is null and /delete-account shows only the email link. PLACEHOLDER (M19): the real web config
// and API host come with the domain; a Firebase web API key is public, but it belongs to a project we don't have yet.
window.YB_SITE_CONFIG = ['localhost', '127.0.0.1'].includes(location.hostname)
  ? {
      firebase: { apiKey: 'demo-api-key', authDomain: 'localhost', projectId: 'demo-yeahbuddy' },
      authEmulator: 'http://localhost:9099', // local only: the Firebase Auth emulator
      api: 'http://localhost:8080',
    }
  : null;
