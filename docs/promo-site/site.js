(() => {
  const root = document.documentElement;
  const reduced = window.matchMedia('(prefers-reduced-motion: reduce)');
  const finePointer = window.matchMedia('(hover: hover) and (pointer: fine)');
  const saveData = Boolean(navigator.connection && navigator.connection.saveData);
  const allowMotion = () => !reduced.matches;
  const allowAutoplay = () => allowMotion() && !saveData;

  // 1. WebGL2 Generative Sumi-e Ink & Washi Paper Shader
  const MOODS = {
    ink: [0.04, 0.11, 0.13, 0.12, 0.62, 0.45],
    paper: [0.95, 0.91, 0.84, 0.12, 0.62, 0.45],
    jade: [0.05, 0.16, 0.18, 0.15, 0.72, 0.52],
    cinnabar: [0.07, 0.11, 0.14, 0.78, 0.27, 0.18],
  };
  const MOODS_DARK = {
    ink: [0.03, 0.08, 0.10, 0.12, 0.62, 0.45],
    paper: [0.06, 0.15, 0.18, 0.14, 0.66, 0.48],
    jade: [0.04, 0.13, 0.15, 0.15, 0.72, 0.52],
    cinnabar: [0.06, 0.09, 0.12, 0.78, 0.27, 0.18],
  };
  let targetMood = 'ink';

  try {
    const canvas = document.querySelector('.stage-gl');
    const gl = canvas && canvas.getContext('webgl2', {alpha: false, antialias: false, powerPreference: 'low-power'});
    if (gl) {
      const vs = `#version 300 es
        in vec2 p;
        out vec2 v_uv;
        void main(){ v_uv = p * 0.5 + 0.5; gl_Position = vec4(p, 0.0, 1.0); }`;
      const fs = `#version 300 es
        precision highp float;
        in vec2 v_uv;
        out vec4 fragColor;
        uniform vec2 u_res;
        uniform float u_time;
        uniform vec2 u_mouse;
        uniform float u_vel;
        uniform vec3 u_base;
        uniform vec3 u_acc;

        float hash(vec2 p){ return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453123); }
        float noise(vec2 p){
          vec2 i = floor(p); vec2 f = fract(p);
          vec2 u = f * f * (3.0 - 2.0 * f);
          return mix(mix(hash(i), hash(i + vec2(1,0)), u.x),
                     mix(hash(i + vec2(0,1)), hash(i + vec2(1,1)), u.x), u.y);
        }
        float fbm(vec2 p){
          float v = 0.0, a = 0.5;
          mat2 r = mat2(0.8, 0.6, -0.6, 0.8);
          for(int i = 0; i < 4; i++){ v += a * noise(p); p = r * p * 2.02; a *= 0.5; }
          return v;
        }
        void main(){
          vec2 uv = (gl_FragCoord.xy - 0.5 * u_res) / min(u_res.x, u_res.y);
          vec2 m = (u_mouse - 0.5) * vec2(u_res.x / min(u_res.x, u_res.y), u_res.y / min(u_res.x, u_res.y));
          float d = length(uv - m);
          float ripple = sin(d * 18.0 - u_time * 3.0) * exp(-d * 3.8) * (0.035 + u_vel * 0.08);
          vec2 q = vec2(fbm(uv * 1.4 + u_time * 0.04), fbm(uv * 1.4 + vec2(5.2, 1.3) - u_time * 0.03));
          float f = fbm(uv * 1.8 + q * 1.6 + ripple);
          float grain = (hash(gl_FragCoord.xy + fract(u_time) * 60.0) - 0.5) * 0.03;
          vec3 col = mix(u_base * 0.88, u_base * 1.08, f);
          col = mix(col, u_acc, smoothstep(0.58, 0.92, f) * 0.24);
          col += exp(-d * 4.5) * u_acc * 0.12 + grain;
          fragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
        }`;
      const compile = (type, src) => {
        const s = gl.createShader(type);
        gl.shaderSource(s, src);
        gl.compileShader(s);
        return s;
      };
      const prog = gl.createProgram();
      gl.attachShader(prog, compile(gl.VERTEX_SHADER, vs));
      gl.attachShader(prog, compile(gl.FRAGMENT_SHADER, fs));
      gl.linkProgram(prog);
      if (gl.getProgramParameter(prog, gl.LINK_STATUS)) {
        gl.useProgram(prog);
        const buf = gl.createBuffer();
        gl.bindBuffer(gl.ARRAY_BUFFER, buf);
        gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1,-1, 1,-1, -1,1, 1,1]), gl.STATIC_DRAW);
        const loc = gl.getAttribLocation(prog, 'p');
        gl.enableVertexAttribArray(loc);
        gl.vertexAttribPointer(loc, 2, gl.FLOAT, false, 0, 0);

        const uRes = gl.getUniformLocation(prog, 'u_res');
        const uTime = gl.getUniformLocation(prog, 'u_time');
        const uMouse = gl.getUniformLocation(prog, 'u_mouse');
        const uVel = gl.getUniformLocation(prog, 'u_vel');
        const uBase = gl.getUniformLocation(prog, 'u_base');
        const uAcc = gl.getUniformLocation(prog, 'u_acc');

        let mx = 0.6, my = 0.4, tx = 0.6, ty = 0.4, vel = 0;
        const cur = [...MOODS.ink];

        const resize = () => {
          const dpr = Math.min(window.devicePixelRatio || 1, 1.5);
          canvas.width = Math.max(1, Math.floor(window.innerWidth * dpr));
          canvas.height = Math.max(1, Math.floor(window.innerHeight * dpr));
          gl.viewport(0, 0, canvas.width, canvas.height);
        };
        resize();
        window.addEventListener('resize', resize, {passive: true});
        window.addEventListener('pointermove', (e) => {
          const nx = e.clientX / Math.max(1, window.innerWidth);
          const ny = 1 - e.clientY / Math.max(1, window.innerHeight);
          vel = Math.min(1, vel + Math.hypot(nx - tx, ny - ty) * 4);
          tx = nx; ty = ny;
        }, {passive: true});

        let rafId = 0;
        const render = (now) => {
          mx += (tx - mx) * 0.08;
          my += (ty - my) * 0.08;
          vel *= 0.92;
          const isDark = root.dataset.theme ? root.dataset.theme === 'dark' : window.matchMedia('(prefers-color-scheme: dark)').matches;
          const pal = (isDark ? MOODS_DARK : MOODS)[targetMood] || MOODS.ink;
          for (let i = 0; i < 6; i++) cur[i] += (pal[i] - cur[i]) * 0.06;

          gl.uniform2f(uRes, canvas.width, canvas.height);
          gl.uniform1f(uTime, now * 0.001);
          gl.uniform2f(uMouse, mx, my);
          gl.uniform1f(uVel, vel);
          gl.uniform3f(uBase, cur[0], cur[1], cur[2]);
          gl.uniform3f(uAcc, cur[3], cur[4], cur[5]);
          gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
          if (allowMotion() && !document.hidden) rafId = requestAnimationFrame(render);
        };
        rafId = requestAnimationFrame(render);
        document.addEventListener('visibilitychange', () => {
          if (document.hidden && rafId) { cancelAnimationFrame(rafId); rafId = 0; }
          else if (!document.hidden && allowMotion() && !rafId) rafId = requestAnimationFrame(render);
        });
      }
    }
  } catch {}

  // 2. Theme Toggle with Circular Ink-Drop View Transition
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
      btn.addEventListener('click', (e) => {
        const apply = () => {
          root.dataset.theme = btn.getAttribute('aria-pressed') === 'true' ? 'light' : 'dark';
          sync();
          try { localStorage.setItem(key, root.dataset.theme); } catch {}
        };
        if (!document.startViewTransition || !allowMotion()) { apply(); return; }
        const rect = btn.getBoundingClientRect();
        const x = e.clientX || (rect.left + rect.width / 2);
        const y = e.clientY || (rect.top + rect.height / 2);
        const endR = Math.hypot(Math.max(x, window.innerWidth - x), Math.max(y, window.innerHeight - y));
        const vt = document.startViewTransition(apply);
        vt.ready.then(() => {
          root.animate(
            {clipPath: [`circle(0px at ${x}px ${y}px)`, `circle(${endR}px at ${x}px ${y}px)`]},
            {duration: 640, easing: 'cubic-bezier(0.22, 1, 0.36, 1)', pseudoElement: '::view-transition-new(root)'},
          );
        }).catch(() => {});
      });
    }
  } catch {}

  // 3. Magnetic Cursor & Pointer 3D Tilt
  try {
    if (finePointer.matches && allowMotion()) {
      const cfx = document.querySelector('.cursor-fx');
      const clabel = cfx && cfx.querySelector('.cursor-label');
      if (cfx) {
        cfx.classList.add('is-active');
        let cx = -100, cy = -100, tx = -100, ty = -100;
        const tick = () => {
          cx += (tx - cx) * 0.22;
          cy += (ty - cy) * 0.22;
          cfx.style.setProperty('--cx', `${cx.toFixed(1)}px`);
          cfx.style.setProperty('--cy', `${cy.toFixed(1)}px`);
          requestAnimationFrame(tick);
        };
        requestAnimationFrame(tick);
        window.addEventListener('pointermove', (e) => {
          tx = e.clientX; ty = e.clientY;
          const hit = e.target.closest && e.target.closest('[data-cursor]');
          if (hit && clabel) {
            clabel.textContent = hit.dataset.cursor;
            cfx.classList.add('has-label');
          } else {
            cfx.classList.remove('has-label');
          }
        }, {passive: true});
        window.addEventListener('scroll', () => cfx.classList.remove('has-label'), {passive: true});
      }

      for (const mag of document.querySelectorAll('.magnetic')) {
        mag.addEventListener('pointermove', (e) => {
          const r = mag.getBoundingClientRect();
          const dx = (e.clientX - (r.left + r.width / 2)) * 0.22;
          const dy = (e.clientY - (r.top + r.height / 2)) * 0.22;
          mag.style.transform = `translate3d(${dx.toFixed(1)}px, ${dy.toFixed(1)}px, 0)`;
        });
        mag.addEventListener('pointerleave', () => { mag.style.transform = ''; });
      }

      for (const ph of document.querySelectorAll('[data-tilt]')) {
        ph.addEventListener('pointermove', (e) => {
          const r = ph.getBoundingClientRect();
          const px = (e.clientX - r.left) / r.width;
          const py = (e.clientY - r.top) / r.height;
          ph.style.setProperty('--ry', `${((px - 0.5) * 16).toFixed(2)}deg`);
          ph.style.setProperty('--rx', `${((0.5 - py) * 12).toFixed(2)}deg`);
          ph.style.setProperty('--sx', `${(px * 100).toFixed(1)}%`);
          ph.style.setProperty('--sy', `${(py * 100).toFixed(1)}%`);
        });
        ph.addEventListener('pointerleave', () => {
          ph.style.setProperty('--ry', '0deg');
          ph.style.setProperty('--rx', '0deg');
        });
      }
    }
  } catch {}

  // 4. Ambient Video Manager
  const ambientVideos = [...document.querySelectorAll('video[data-ambient]')];
  function canPlayAmbient(v) {
    if (!allowAutoplay()) return false;
    if (v.closest('[hidden]')) return false;
    const cf = v.closest('[data-cf-card]');
    if (cf && cf.dataset.pos !== 'center') return false;
    return v.offsetParent !== null;
  }
  function playAmbient(v) {
    if (!canPlayAmbient(v)) return;
    v.play().catch(() => {});
  }
  function pauseAllAmbient() {
    for (const v of ambientVideos) { if (!v.paused) v.pause(); }
  }
  try {
    if (allowAutoplay()) {
      for (const v of ambientVideos) v.removeAttribute('controls');
    }
    const visObs = new IntersectionObserver((entries) => {
      for (const entry of entries) {
        if (entry.isIntersecting && allowAutoplay()) playAmbient(entry.target);
        else if (!entry.target.paused) entry.target.pause();
      }
    }, {threshold: 0.35});
    for (const v of ambientVideos) visObs.observe(v);
    document.addEventListener('visibilitychange', () => { if (document.hidden) pauseAllAmbient(); });
    reduced.addEventListener('change', () => {
      if (!allowAutoplay()) {
        pauseAllAmbient();
        for (const v of ambientVideos) v.setAttribute('controls', '');
      }
    });
  } catch {}

  // 5. Pinned Horizontal Cinema Rail (Act II desktop)
  try {
    const rail = document.querySelector('[data-cinema-rail]');
    const track = rail && rail.querySelector('[data-cinema-track]');
    const meter = rail && rail.querySelector('[data-rail-meter]');
    if (rail && track) {
      let lastX = 0, lastT = performance.now();
      const mqDesktop = window.matchMedia('(min-width: 901px)');
      const updateRail = () => {
        const active = mqDesktop.matches && allowMotion();
        rail.classList.toggle('is-rail-active', active);
        if (!active) {
          track.style.removeProperty('--rail-x');
          track.style.removeProperty('--rail-skew');
          return;
        }
        const rect = rail.getBoundingClientRect();
        const span = Math.max(1, rail.offsetHeight - window.innerHeight);
        const prog = Math.min(1, Math.max(0, -rect.top / span));
        const maxShift = Math.max(0, track.scrollWidth - window.innerWidth);
        const x = -prog * maxShift;
        const now = performance.now();
        const dt = Math.max(16, now - lastT);
        const skew = Math.max(-3.2, Math.min(3.2, ((x - lastX) / dt) * 0.25));
        lastX = x; lastT = now;
        track.style.setProperty('--rail-x', `${x.toFixed(1)}px`);
        track.style.setProperty('--rail-skew', `${skew.toFixed(2)}deg`);
        const idx = Math.min(3, Math.floor(prog * 2.99) + 1);
        if (meter) meter.textContent = `0${idx} / 03`;
      };
      let raf = 0;
      const onScroll = () => { if (!raf) raf = requestAnimationFrame(() => { raf = 0; updateRail(); }); };
      window.addEventListener('scroll', onScroll, {passive: true});
      window.addEventListener('resize', updateRail, {passive: true});
      updateRail();
    }
  } catch {}

  // 6. Interactive 3D Coverflow Bookshelf Fan (Act III)
  try {
    const cf = document.querySelector('[data-coverflow]');
    if (cf) {
      const cards = [...cf.querySelectorAll('[data-cf-card]')];
      const ctrl = cf.querySelector('.cf-controls');
      const idxEl = cf.querySelector('[data-cf-index]');
      const prevBtn = cf.querySelector('[data-cf-prev]');
      const nextBtn = cf.querySelector('[data-cf-next]');
      let active = Number(cf.dataset.cfActive || 1);

      cf.classList.add('is-cf-ready');
      if (ctrl) ctrl.hidden = false;

      const layout = () => {
        const n = cards.length;
        cards.forEach((card, i) => {
          const diff = (i - active + n) % n;
          const pos = diff === 0 ? 'center' : (diff === 1 ? 'right' : 'left');
          card.dataset.pos = pos;
          card.classList.toggle('is-center', pos === 'center');
          const v = card.querySelector('video');
          if (v) {
            if (pos === 'center') playAmbient(v);
            else if (!v.paused) v.pause();
          }
        });
        if (idxEl) idxEl.textContent = `0${active + 1} / 0${n}`;
        cf.dataset.cfActive = String(active);
      };

      const step = (delta) => { active = (active + delta + cards.length) % cards.length; layout(); };
      if (prevBtn) prevBtn.addEventListener('click', () => step(-1));
      if (nextBtn) nextBtn.addEventListener('click', () => step(1));
      cards.forEach((c, i) => c.addEventListener('click', () => { if (i !== active) { active = i; layout(); } }));

      let dragX = null;
      const stage = cf.querySelector('.coverflow-stage');
      if (stage) {
        stage.addEventListener('pointerdown', (e) => { if (!e.target.closest('button')) dragX = e.clientX; });
        stage.addEventListener('pointerup', (e) => {
          if (dragX === null) return;
          const dx = e.clientX - dragX;
          dragX = null;
          if (Math.abs(dx) > 36) step(dx < 0 ? 1 : -1);
        });
      }
      layout();
    }
  } catch {}

  // 7. Chapter Status HUD + Shader Mood Sync
  try {
    const chapEl = document.querySelector('[data-status-chapter]');
    const pctEl = document.querySelector('[data-status-pct]');
    const chapters = [...document.querySelectorAll('[data-chapter]')];
    if (chapters.length) {
      const cObs = new IntersectionObserver((entries) => {
        for (const e of entries) {
          if (e.isIntersecting) {
            if (chapEl) chapEl.textContent = e.target.dataset.chapter;
            if (e.target.dataset.mood) targetMood = e.target.dataset.mood;
          }
        }
      }, {rootMargin: '-35% 0px -55% 0px'});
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
      window.addEventListener('scroll', () => { if (!raf) raf = requestAnimationFrame(updatePct); }, {passive: true});
      updatePct();
    }
  } catch {}

  // 8. ARIA Tabs (Novel & Comic mode pickers)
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
          if (next >= 0) { e.preventDefault(); selectTab(tabs[next], true); }
        });
      }
    }
  } catch {}

  // 9. Living Book Laboratory (Size / Line / Variable Weight / Paper / Vertical / Leaf Turn)
  try {
    const spec = document.querySelector('[data-specimen]');
    if (spec) {
      const ctrl = spec.querySelector('.specimen-controls');
      if (ctrl) ctrl.hidden = false;
      const bindRange = (key, cssVar, unit = '') => {
        const inp = spec.querySelector(`[data-spec="${key}"]`);
        const out = spec.querySelector(`[data-out="${key}"]`);
        if (!inp) return;
        const apply = () => {
          spec.style.setProperty(cssVar, `${inp.value}${unit}`);
          if (out) out.textContent = inp.value;
        };
        inp.addEventListener('input', apply);
        apply();
      };
      bindRange('size', '--spec-size', 'px');
      bindRange('lh', '--spec-lh');
      bindRange('wght', '--spec-wght');

      const papers = [...spec.querySelectorAll('[data-paper-pick]')];
      for (const p of papers) {
        p.addEventListener('click', () => {
          spec.dataset.paper = p.dataset.paperPick;
          for (const b of papers) b.setAttribute('aria-checked', String(b === p));
        });
      }
      const vertBtn = spec.querySelector('[data-spec-vert]');
      if (vertBtn) {
        vertBtn.addEventListener('click', () => {
          const on = vertBtn.getAttribute('aria-pressed') !== 'true';
          vertBtn.setAttribute('aria-pressed', String(on));
          spec.dataset.vertical = String(on);
        });
      }
      const leafBtn = spec.querySelector('[data-turn-leaf]');
      if (leafBtn) {
        leafBtn.addEventListener('click', () => {
          spec.classList.add('is-turning');
          setTimeout(() => {
            const next = spec.dataset.leaf === '1' ? '0' : '1';
            spec.dataset.leaf = next;
            leafBtn.setAttribute('aria-pressed', String(next === '1'));
            spec.classList.remove('is-turning');
          }, 220);
        });
      }
    }
  } catch {}

  // 10. Compare Sliders & 2.4x Optical Magnifier Loupe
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

      if (box.hasAttribute('data-loupe') && finePointer.matches) {
        const loupe = box.querySelector('.loupe');
        const beforeImg = box.querySelector('.compare-before img');
        const afterImg = box.querySelector('.compare-after img');
        if (loupe && beforeImg && afterImg) {
          const zoom = 2.4;
          const moveLoupe = (e) => {
            const r = box.getBoundingClientRect();
            const x = e.clientX - r.left;
            const y = e.clientY - r.top;
            const pct = (x / r.width) * 100;
            const split = Number(range.value);
            const src = pct <= split ? afterImg.src : beforeImg.src;
            loupe.style.left = `${x.toFixed(1)}px`;
            loupe.style.top = `${y.toFixed(1)}px`;
            loupe.style.backgroundImage = `url("${src}")`;
            loupe.style.backgroundSize = `${(r.width * zoom).toFixed(0)}px ${(r.height * zoom).toFixed(0)}px`;
            loupe.style.backgroundPosition = `${(-(x * zoom - 76)).toFixed(1)}px ${(-(y * zoom - 76)).toFixed(1)}px`;
            loupe.classList.add('is-on');
          };
          box.addEventListener('pointermove', moveLoupe);
          box.addEventListener('pointerleave', () => loupe.classList.remove('is-on'));
        }
      }
    }
  } catch {}

  // 11. Film Dialog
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
      dialog.addEventListener('click', (e) => { if (e.target === dialog) dialog.close(); });
      dialog.addEventListener('close', () => { if (!vid.paused) vid.pause(); });
    }
  } catch {}

  // 12. TOC Popover Smooth Navigation
  try {
    const toc = document.getElementById('toc');
    if (toc && typeof toc.hidePopover === 'function') {
      for (const a of toc.querySelectorAll('a[href^="#"]')) {
        a.addEventListener('click', (e) => {
          const href = a.getAttribute('href');
          const target = href && document.querySelector(href);
          if (!target) { toc.hidePopover(); return; }
          e.preventDefault();
          toc.hidePopover();
          requestAnimationFrame(() => {
            target.scrollIntoView({behavior: allowMotion() ? 'smooth' : 'auto', block: 'start'});
            try { history.replaceState(null, '', href); } catch {}
          });
        });
      }
    }
  } catch {}

  // 13. Transfer Pair Sync + 3D Format Spine Pull
  try {
    const pair = document.querySelector('[data-transfer-pair]');
    if (pair) {
      const vids = [...pair.querySelectorAll('video[data-transfer-video]')];
      if (vids.length === 2) {
        const pObs = new IntersectionObserver((entries) => {
          if (entries[0].isIntersecting && allowAutoplay()) {
            for (const v of vids) { v.currentTime = 0; v.play().catch(() => {}); }
          }
        }, {threshold: 0.4});
        pObs.observe(pair);
      }
    }
    for (const spine of document.querySelectorAll('.spine[tabindex]')) {
      spine.addEventListener('click', () => {
        const on = !spine.classList.contains('is-pulled');
        for (const s of document.querySelectorAll('.spine.is-pulled')) s.classList.remove('is-pulled');
        if (on) spine.classList.add('is-pulled');
      });
    }
  } catch {}
})();
