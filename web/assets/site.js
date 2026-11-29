// Behaviour for the static site. One file for every page; each part runs only if its markup is on the page.
// No inline handlers in the HTML, no network calls, no third-party scripts.
(() => {
  const $ = (id) => document.getElementById(id);
  const validEmail = (v) => /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(v.trim());

  /* ---- Landing: founding member pass ----
     Decision 4 (M01 plan): the waitlist backend ships in M15. Until then a valid submit shows an honest
     "not saved yet" state. Nothing is sent or stored, and no member number is shown. */
  const form = $('pass-form');
  if (form) {
    const email = $('f-email');
    const err = $('f-email-err');
    const pending = $('pass-pending');
    $('pass-fields').disabled = false; // off in the HTML so the form can't submit without this script
    const showErr = (on) => {
      err.hidden = !on;
      email.setAttribute('aria-invalid', on ? 'true' : 'false');
    };
    email.addEventListener('input', () => {
      if (!err.hidden && validEmail(email.value)) showErr(false);
    });
    form.addEventListener('submit', (e) => {
      e.preventDefault();
      if (!validEmail(email.value)) {
        showErr(true);
        email.focus();
        return;
      }
      showErr(false);
      form.hidden = true;
      pending.hidden = false;
      pending.focus({ preventScroll: true });
    });
    $('pass-back').addEventListener('click', () => {
      pending.hidden = true;
      form.hidden = false;
      email.focus();
    });
  }

  /* ---- Landing: concept video placeholder ---- */
  const play = $('play');
  if (play) {
    play.addEventListener('click', () => {
      $('v-cap').textContent = 'The concept video is still being made. We’ll show it at launch.';
    });
  }

  /* ---- Landing: logger demo ---- */
  const logger = $('logger');
  if (logger) {
    const start = { kg: 120, rp: 10, cur: 3 };
    const v = { kg: start.kg, rp: start.rp };
    let cur = start.cur;
    const kgEl = $('lg-kg');
    const rpEl = $('lg-rp');
    const msg = $('lg-msg');
    const reset = $('lg-reset');
    const pos = $('lg-pos');
    const rows = [...logger.querySelectorAll('.setrow')];
    const fmt = (n) => (Math.round(n * 10) / 10).toString();
    const position = () => `Exercise 1 of 5 · set ${cur} of 4`;

    const paint = () => {
      kgEl.textContent = fmt(v.kg);
      rpEl.textContent = v.rp;
      const r = rows[cur - 1];
      if (r && r.classList.contains('current')) {
        r.querySelector('.kg').textContent = fmt(v.kg);
        r.querySelector('.rp').textContent = v.rp;
      }
    };
    // state: 'done' | 'current' | 'upcoming'
    const setRow = (r, i, state) => {
      r.className = `setrow ${state}`;
      const tick = r.querySelector('.tick');
      tick.disabled = state !== 'current';
      tick.querySelector('.ms').hidden = state === 'upcoming';
      const n = i + 1;
      tick.setAttribute('aria-label', state === 'done' ? `Set ${n} done` : state === 'current' ? `Complete set ${n}` : `Set ${n}, not started`);
    };

    logger.querySelectorAll('[data-step]').forEach((b) =>
      b.addEventListener('click', () => {
        const k = b.dataset.step;
        const [min, max] = k === 'kg' ? [0, 500] : [1, 50];
        v[k] = Math.max(min, Math.min(max, v[k] + parseFloat(b.dataset.d)));
        paint();
      }),
    );
    rows.forEach((r, i) =>
      r.querySelector('.tick').addEventListener('click', () => {
        if (i + 1 !== cur) return;
        setRow(r, i, 'done');
        msg.textContent = `Set ${cur} logged: ${fmt(v.kg)} kg × ${v.rp}. Rest 1:30.`;
        cur++;
        const next = rows[cur - 1];
        if (next) {
          setRow(next, cur - 1, 'current');
          pos.textContent = position();
          paint();
        } else {
          msg.textContent = 'Leg press done. 4 sets logged, free.';
          reset.hidden = false;
        }
      }),
    );
    reset.addEventListener('click', () => {
      cur = start.cur;
      v.kg = start.kg;
      v.rp = start.rp;
      rows.forEach((r, i) => {
        setRow(r, i, i < cur - 1 ? 'done' : i === cur - 1 ? 'current' : 'upcoming');
        r.querySelector('.kg').textContent = fmt(start.kg);
        r.querySelector('.rp').textContent = start.rp;
      });
      paint();
      reset.hidden = true;
      msg.textContent = 'Tap the circle on set 3.';
      pos.textContent = position();
      rows[cur - 1].querySelector('.tick').focus();
    });
  }

  /* ---- Privacy / terms: highlight the section being read, close the mobile contents after a jump ---- */
  const toc = document.querySelector('.toc-side');
  if (toc && 'IntersectionObserver' in window) {
    const links = new Map([...toc.querySelectorAll('a[href^="#"]')].map((a) => [a.getAttribute('href').slice(1), a]));
    const mark = (id) => links.forEach((a, key) => (key === id ? a.setAttribute('aria-current', 'true') : a.removeAttribute('aria-current')));
    const observer = new IntersectionObserver(
      (entries) => entries.filter((e) => e.isIntersecting).forEach((e) => mark(e.target.id)),
      { rootMargin: '0px 0px -70% 0px' },
    );
    links.forEach((_, id) => {
      const h = $(id);
      if (h) observer.observe(h);
    });
  }
  document.querySelectorAll('.toc-m a').forEach((a) =>
    a.addEventListener('click', () => {
      a.closest('details').open = false;
    }),
  );
})();
