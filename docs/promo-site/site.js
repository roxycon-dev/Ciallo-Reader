(() => {
  const root = document.documentElement;
  const reduced = window.matchMedia('(prefers-reduced-motion: reduce)');
  const saveData = Boolean(navigator.connection && navigator.connection.saveData);

  // 1. Theme toggle (preserve ciallo-theme key)
  try {
    const btn = document.querySelector('.theme');
    const sys = window.matchMedia('(prefers-color-scheme: dark)');
    const key = 'ciallo-theme';
    try {
      const saved = localStorage.getItem(key);
      if (saved === 'light' || saved === 'dark') root.dataset.theme = saved;
    } catch {}
    const sync = () => {
      if (!btn) return;
      const dark = root.dataset.theme ? root.dataset.theme === 'dark' : sys.matches;
      btn.setAttribute('aria-pressed', String(dark));
    };
    if (btn) {
      btn.hidden = false;
      sync();
      sys.addEventListener('change', sync);
      btn.addEventListener('click', () => {
        root.dataset.theme = btn.getAttribute('aria-pressed') === 'true' ? 'light' : 'dark';
        sync();
        try { localStorage.setItem(key, root.dataset.theme); } catch {}
      });
    }
  } catch {}

  // 2. Ambient video manager
  const ambientVideos = [...document.querySelectorAll('video[data-ambient]')];
  const allowAutoplay = () => !reduced.matches && !saveData;

  function canPlayAmbient(v) {
    if (!allowAutoplay()) return false;
    if (v.closest('[hidden]')) return false;
    if (v.hasAttribute('data-step-media') && !v.classList.contains('is-active')) return false;
    return v.offsetParent !== null;
  }

  function playAmbient(v) {
    if (!canPlayAmbient(v)) return;
    v.play().catch(() => {});
  }

  function pauseAllAmbient() {
    for (const v of ambientVideos) {
      if (!v.paused) v.pause();
    }
  }

  try {
    if (allowAutoplay()) {
      for (const v of ambientVideos) v.removeAttribute('controls');
    }
    const visObserver = new IntersectionObserver((entries) => {
      for (const entry of entries) {
        const v = entry.target;
        if (entry.isIntersecting && allowAutoplay()) {
          playAmbient(v);
        } else if (!v.paused) {
          v.pause();
        }
      }
    }, { threshold: 0.35 });

    for (const v of ambientVideos) visObserver.observe(v);

    document.addEventListener('visibilitychange', () => {
      if (document.hidden) pauseAllAmbient();
    });
    reduced.addEventListener('change', () => {
      if (!allowAutoplay()) {
        pauseAllAmbient();
        for (const v of ambientVideos) v.setAttribute('controls', '');
      }
    });
  } catch {}

  // 3. Scrollytelling active-step crossfade
  try {
    const scrolly = document.querySelector('[data-scrolly]');
    if (scrolly) {
      const steps = [...scrolly.querySelectorAll('[data-step]')];
      const medias = [...scrolly.querySelectorAll('[data-step-media]')];
      const activate = (id) => {
        for (const s of steps) s.classList.toggle('is-active', s.dataset.step === id);
        for (const m of medias) {
          const match = m.dataset.stepMedia === id;
          m.classList.toggle('is-active', match);
          if (match) playAmbient(m);
          else if (!m.paused) m.pause();
        }
      };
      const stepObs = new IntersectionObserver((entries) => {
        for (const e of entries) {
          if (e.isIntersecting) activate(e.target.dataset.step);
        }
      }, { rootMargin: '-35% 0px -45% 0px' });
      for (const s of steps) stepObs.observe(s);
    }
  } catch {}

  // 4. Chapter status text & percent
  try {
    const chapEl = document.querySelector('[data-status-chapter]');
    const pctEl = document.querySelector('[data-status-pct]');
    const chapters = [...document.querySelectorAll('[data-chapter]')];
    if (chapEl && chapters.length) {
      const cObs = new IntersectionObserver((entries) => {
        for (const e of entries) {
          if (e.isIntersecting) chapEl.textContent = e.target.dataset.chapter;
        }
      }, { rootMargin: '-35% 0px -55% 0px' });
      for (const c of chapters) cObs.observe(c);
    }
    if (pctEl) {
      let raf = 0;
      const updatePct = () => {
        raf = 0;
        const max = Math.max(1, document.documentElement.scrollHeight - window.innerHeight);
        const pct = Math.min(100, Math.max(0, Math.round((window.scrollY / max) * 100)));
        pctEl.textContent = `${pct}%`;
      };
      window.addEventListener('scroll', () => {
        if (!raf) raf = requestAnimationFrame(updatePct);
      }, { passive: true });
      updatePct();
    }
  } catch {}

  // 5. ARIA tabs (novel & comic mode pickers)
  try {
    for (const group of document.querySelectorAll('[data-tabs-root]')) {
      const tabs = [...group.querySelectorAll('[role="tab"]')];
      const panels = [...group.querySelectorAll('[role="tabpanel"]')];
      const stage = group.querySelector('.mode-stage');
      if (stage) stage.classList.add('is-tabbed');

      const selectTab = (tab, moveFocus) => {
        const targetId = tab.getAttribute('aria-controls');
        for (const t of tabs) {
          const on = t === tab;
          t.setAttribute('aria-selected', String(on));
          t.tabIndex = on ? 0 : -1;
        }
        for (const p of panels) {
          const show = p.id === targetId;
          p.hidden = !show;
          const v = p.querySelector('video');
          if (v) {
            if (show) playAmbient(v);
            else if (!v.paused) v.pause();
          }
        }
        if (moveFocus) tab.focus();
      };

      const initial = tabs.find((t) => t.getAttribute('aria-selected') === 'true') || tabs[0];
      if (initial) selectTab(initial, false);

      for (const t of tabs) {
        t.addEventListener('click', () => selectTab(t, false));
        t.addEventListener('keydown', (e) => {
          const i = tabs.indexOf(t);
          let next = -1;
          if (e.key === 'ArrowRight') next = (i + 1) % tabs.length;
          else if (e.key === 'ArrowLeft') next = (i - 1 + tabs.length) % tabs.length;
          else if (e.key === 'Home') next = 0;
          else if (e.key === 'End') next = tabs.length - 1;
          if (next >= 0) {
            e.preventDefault();
            selectTab(tabs[next], true);
          }
        });
      }
    }
  } catch {}

  // 6. Compare sliders
  try {
    for (const box of document.querySelectorAll('[data-compare]')) {
      const range = box.querySelector('.compare-range');
      if (!range) continue;
      box.classList.add('is-ready');
      range.hidden = false;
      const sync = () => box.style.setProperty('--pos', `${range.value}%`);
      range.addEventListener('input', sync);
      range.addEventListener('change', sync);
      sync();
    }
  } catch {}

  // 7. Live typesetting specimen
  try {
    const spec = document.querySelector('[data-specimen]');
    if (spec) {
      const ctrl = spec.querySelector('.specimen-controls');
      if (ctrl) ctrl.hidden = false;
      const sizeIn = spec.querySelector('[data-spec="size"]');
      const lhIn = spec.querySelector('[data-spec="lh"]');
      const sizeOut = spec.querySelector('[data-out="size"]');
      const lhOut = spec.querySelector('[data-out="lh"]');
      const papers = [...spec.querySelectorAll('[data-paper-pick]')];
      const vertBtn = spec.querySelector('[data-spec-vert]');

      if (sizeIn) {
        const setS = () => {
          spec.style.setProperty('--spec-size', `${sizeIn.value}px`);
          if (sizeOut) sizeOut.textContent = sizeIn.value;
        };
        sizeIn.addEventListener('input', setS);
      }
      if (lhIn) {
        const setL = () => {
          spec.style.setProperty('--spec-lh', lhIn.value);
          if (lhOut) lhOut.textContent = lhIn.value;
        };
        lhIn.addEventListener('input', setL);
      }
      for (const p of papers) {
        p.addEventListener('click', () => {
          spec.dataset.paper = p.dataset.paperPick;
          for (const b of papers) b.setAttribute('aria-checked', String(b === p));
        });
      }
      if (vertBtn) {
        vertBtn.addEventListener('click', () => {
          const on = vertBtn.getAttribute('aria-pressed') !== 'true';
          vertBtn.setAttribute('aria-pressed', String(on));
          spec.dataset.vertical = String(on);
        });
      }
    }
  } catch {}

  // 8. Film dialog
  try {
    const dialog = document.getElementById('film-dialog');
    const vid = dialog && dialog.querySelector('video');
    const closeBtn = dialog && dialog.querySelector('[data-film-close]');
    if (dialog && vid && typeof dialog.showModal === 'function') {
      for (const link of document.querySelectorAll('a[data-film]')) {
        link.addEventListener('click', (e) => {
          e.preventDefault();
          pauseAllAmbient();
          dialog.showModal();
          vid.play().catch(() => {});
        });
      }
      if (closeBtn) closeBtn.addEventListener('click', () => dialog.close());
      dialog.addEventListener('click', (e) => {
        if (e.target === dialog) dialog.close();
      });
      dialog.addEventListener('close', () => {
        if (!vid.paused) vid.pause();
      });
    }
  } catch {}

  // 9. TOC popover link close
  try {
    const toc = document.getElementById('toc');
    if (toc && typeof toc.hidePopover === 'function') {
      for (const a of toc.querySelectorAll('a[href^="#"]')) {
        a.addEventListener('click', (e) => {
          const href = a.getAttribute('href');
          const target = href && document.querySelector(href);
          if (!target) {
            toc.hidePopover();
            return;
          }
          e.preventDefault();
          toc.hidePopover();
          requestAnimationFrame(() => {
            target.scrollIntoView({behavior: reduced.matches ? 'auto' : 'smooth', block: 'start'});
            try { history.replaceState(null, '', href); } catch {}
          });
        });
      }
    }
  } catch {}

  // 10. Transfer pair sync
  try {
    const pair = document.querySelector('[data-transfer-pair]');
    if (pair) {
      const vids = [...pair.querySelectorAll('video[data-transfer-video]')];
      if (vids.length === 2) {
        const pObs = new IntersectionObserver((entries) => {
          if (entries[0].isIntersecting && allowAutoplay()) {
            for (const v of vids) {
              v.currentTime = 0;
              v.play().catch(() => {});
            }
          }
        }, { threshold: 0.4 });
        pObs.observe(pair);
      }
    }
  } catch {}
})();
