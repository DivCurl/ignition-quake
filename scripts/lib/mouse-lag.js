// Copyright (C) 2026 Mike Dillmann (DivCurl)
// GNU General Public License v3 or later; see LICENSE.
//
// The mouse test: an init script for scripts/lib/BrowserCheck.java (--init) that measures, on the
// play page, how mouse movement reaches the screen. Headless Chrome has no real display, so this
// script stands in for one: requestAnimationFrame fires on a grid of window.LAG_HZ refreshes a
// second (240 if unset), and the mouse moves as Chrome delivers it, one event per refresh (the
// browser coalesces mouse moves and dispatches them at the start of the frame, before the frame's
// callbacks).
//
// mouseLag() (from --run, once the player is in a level) runs three measures and leaves the
// result in window.mouseLagResult (read it with --eval "JSON.stringify(mouseLagResult)"):
//   pacing   the game's frames over 2 s: frames a second, and the gaps between them (ms)
//   step     40 single movements, each after a still moment: the time from the event to the end
//            of the first frame drawn with the new view (ms; the display shows it one refresh
//            later, the same for every build), and in refreshes
//   sweep    2 s of steady movement, one event a refresh: how much of it turned the view (%),
//            against what the single movements turned per pixel
//
// The view is read from the client (client/page.c qk_view_yaw: the yaw of the last frame drawn).
(function () {
  'use strict';
  const HZ = window.LAG_HZ || 240, PERIOD = 1000 / HZ;

  // ── The display: requestAnimationFrame on a HZ grid ──
  let callbacks = [], nextAt = 0, scheduled = false, hook = null, refreshes = 0;
  const channel = new MessageChannel();
  channel.port1.onmessage = () => { scheduled = false; pump(); };
  const schedule = () => { if (!scheduled) { scheduled = true; channel.port2.postMessage(0); } };
  function pump() {
    const now = performance.now();
    if (!nextAt) nextAt = now;
    if (now < nextAt) { schedule(); return; }
    while (nextAt <= now) nextAt += PERIOD;   // a long frame misses refreshes, as on a real display
    refreshes++;
    const due = callbacks;
    callbacks = [];
    if (hook) hook.before(now);
    for (const f of due) {
      try { f(now); } catch (e) { console.error(e); }
    }
    if (hook) hook.after(performance.now());
    if (callbacks.length || hook) schedule();
  }
  window.requestAnimationFrame = (f) => { callbacks.push(f); schedule(); return 1; };
  window.cancelAnimationFrame = () => {};

  // ── The mouse ──
  let x = 200;
  function move(dx) {
    const c = document.getElementById('canvas'), r = c.getBoundingClientRect();
    x += dx;
    c.dispatchEvent(new MouseEvent('mousemove', {
      bubbles: true, clientX: r.left + x, clientY: r.top + r.height / 2, movementX: dx, movementY: 0,
    }));
  }
  const yaw = () => Module._qk_view_yaw();
  const frames = () => Module._qk_frames();
  const turn = (a, b) => ((b - a + 540) % 360) - 180;   // degrees from a to b, the short way
  const median = (a) => { const b = a.slice().sort((p, q) => p - q); return b.length ? b[b.length >> 1] : NaN; };
  const mean = (a) => a.reduce((s, v) => s + v, 0) / (a.length || 1);
  const round = (v, d) => Math.round(v * 10 ** d) / 10 ** d;
  const pct = (a, p) => { const b = a.slice().sort((m, n) => m - n); return b[Math.min(b.length - 1, Math.floor(b.length * p))]; };

  // Runs fn(phase) on every refresh until it returns true
  function eachRefresh(fn) {
    return new Promise((resolve) => {
      hook = {
        before: (t) => { if (fn('before', t)) { hook = null; resolve(); } },
        after: (t) => { if (hook && fn('after', t)) { hook = null; resolve(); } },
      };
      schedule();
    });
  }
  const wait = (ms) => new Promise((r) => setTimeout(r, ms));
  const waitRefreshes = (n) => eachRefresh((phase) => phase === 'before' && --n <= 0);

  window.mouseLag = async function () {
    const result = window.mouseLagResult = { hz: HZ, renderer: Module.quakeStats && Module.quakeStats.renderer, running: true };
    try {
      Module.ccall('qk_cmd', null, ['string'], ['sensitivity 3\n']);
      // Qwasm drops the first movement (and asks for relative mode then)
      for (let i = 0; i < 3; i++) { move(1); await waitRefreshes(4); }
      await wait(300);

      // Pacing
      const gaps = [];
      let lastF = frames(), lastT = 0, until = performance.now() + 2000;
      await eachRefresh((phase, t) => {
        if (phase !== 'after') return false;
        const f = frames();
        if (f !== lastF) {
          if (lastT) gaps.push(t - lastT);
          lastT = t;
          lastF = f;
        }
        return t >= until;
      });
      result.pacing = {
        fps: round(1000 / mean(gaps), 1), gapMs: round(mean(gaps), 2), gapMedianMs: round(median(gaps), 2),
        gapMaxMs: round(Math.max(...gaps), 2), gapStdevMs: round(Math.sqrt(mean(gaps.map((g) => (g - mean(gaps)) ** 2))), 2),
        refreshesPerFrame: round(mean(gaps) / PERIOD, 2),
      };

      // Step: one movement after a still moment, at varied points of the game's frame cadence
      const lat = [], latRefreshes = [], perPx = [];
      for (let i = 0; i < 40; i++) {
        await wait(80);
        await waitRefreshes(1 + (i % 7));
        const dx = i % 2 ? -20 : 20;
        let y0 = 0, t0 = 0, n = 0;
        await eachRefresh((phase, t) => {
          if (phase === 'before') {
            if (!t0) { y0 = yaw(); t0 = performance.now(); move(dx); }
            else n++;
            return false;
          }
          if (Math.abs(turn(y0, yaw())) > 0.01) {
            lat.push(t - t0);
            latRefreshes.push(n);
            return true;
          }
          return t - t0 > 500;   // never seen: counted as missing
        });
        await wait(60);   // the whole movement in
        const got = Math.abs(turn(y0, yaw()));
        if (got > 0.01) perPx.push(got / Math.abs(dx));
      }
      result.step = {
        samples: lat.length, of: 40,
        meanMs: round(mean(lat), 2), medianMs: round(median(lat), 2), p90Ms: round(pct(lat, 0.9), 2), maxMs: round(Math.max(...lat), 2),
        refreshesMean: round(mean(latRefreshes), 2), refreshesMax: Math.max(...latRefreshes),
        degreesPerPx: round(median(perPx), 4),
      };

      // Sweep: steady movement, one event every refresh for 2 s
      // (the pointer goes on from where it is: headless, without pointer lock, SDL takes the
      // movement from the pointer's positions, so a jump would count)
      await wait(200);
      const y0 = yaw();
      let total = 0, last = y0, sent = 0, n = Math.round(2 * HZ);
      const dx = Math.max(1, Math.round(700 / n));
      await eachRefresh((phase) => {
        if (phase === 'before') { if (sent < n) { move(dx); sent++; } return false; }
        const y = yaw();
        total += turn(last, y);
        last = y;
        return sent >= n;
      });
      await wait(150);
      total += turn(last, yaw());
      const expected = sent * dx * median(perPx);
      result.sweep = { events: sent, px: sent * dx, degrees: round(Math.abs(total), 2), expected: round(expected, 2),
        reachedPct: round(100 * Math.abs(total) / expected, 1) };
    } catch (e) {
      result.error = String(e && e.stack || e);
    }
    result.running = false;
    result.refreshes = refreshes;
    return result;
  };
})();
