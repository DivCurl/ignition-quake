/* Copyright (C) 2026 Mike Dillmann (DivCurl)
   GNU General Public License v3 or later; see LICENSE.
   The presenter closing TIC-101's loop for spike/demo/loop.sh, run in the play page (joined to one
   line: semicolons, block comments only). It looks at the floor and fires single shotgun blasts at a
   rate a person would pick: the rate that holds SP (two blasts every three seconds are 72 degC) plus
   a little for the error it sees, read from the demo's own state route 10 times a second, 0.4 s
   late, as eyes and hands are. L.dry() takes the shells away for a while (out of ammo: WINDUP),
   L.spray() holds the trigger (the overshoot), L.hurt() fires rockets at the presenter's own feet
   (the Windup Furnace), L.stop() lets go. */
window.L = (() => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const cmd = (c) => Module.ccall('qk_cmd', null, ['string'], [c + '\n']);
  const st = { on: false, shots: 0, t0: 0, last: null, seen: [], log: [], paused: false };
  const say = (s) => st.log.push(Math.round((performance.now() - st.t0) / 100) / 10 + 's ' + s);
  async function state() {
    try {
      return await fetch('/system/quake/demo/state', { cache: 'no-store' }).then((r) => r.json());
    } catch (e) {
      return st.last;
    }
  }
  async function poll() {
    while (st.on) {
      const s = await state();
      if (s) { st.last = s; st.seen.push(s.mirror); if (st.seen.length > 50) { st.seen.shift(); } }
      await sleep(100);
    }
  }
  async function tap() {
    cmd('+attack');
    await sleep(60);
    cmd('-attack');
  }
  async function hold() {
    let acc = 0, lastT = performance.now();
    while (st.on) {
      await sleep(50);
      const now = performance.now();
      const dt = (now - lastT) / 1000;
      lastT = now;
      if (st.paused || st.seen.length < 5) { continue; }
      const m = st.seen[st.seen.length - 5];   /* what was on screen 0.4 s ago */
      const rate = Math.max(0, Math.min(2, (m.sp - 60) / 0.6 / 30 + 0.35 * (m.sp - m.pv)));
      acc = Math.min(1.5, acc + rate * dt);
      if (acc >= 1) { acc -= 1; st.shots++; tap(); }
    }
  }
  async function look(down, ms) {
    cmd(down ? '+lookdown' : '+lookup');
    await sleep(ms);
    cmd(down ? '-lookdown' : '-lookup');
  }
  return {
    st,
    log() { return JSON.stringify(st.log.splice(0)); },
    /* The shotgun with a full box of shells, god mode, unseen by the monsters, eyes on the floor; then the band */
    async start() {
      cmd('notarget');
      cmd('god');
      cmd('give s 100');
      cmd('impulse 2');
      await look(true, 700);
      st.on = true;
      st.t0 = performance.now();
      poll();
      hold();
      say('holding');
      return 'holding';
    },
    /* Out of shells for ms (the axe in hand: no lead, the actuator saturated), then a box and the shotgun again */
    async dry(ms) {
      /* give leaves the count in hand as it was: the shotgun fires once more (to -1), then the axe */
      st.paused = true;
      cmd('give s 0');
      await sleep(600);
      await tap();
      await sleep(700);
      await tap();
      st.paused = false;
      say('dry');
      await sleep(ms);
      cmd('give s 100');
      await sleep(200);
      cmd('impulse 2');
      say('shells again');
      return 'dry for ' + ms + ' ms';
    },
    /* The trigger held for ms: the shotgun at its full rate, two blasts a second */
    async spray(ms) {
      st.paused = true;
      cmd('+attack');
      await sleep(ms);
      cmd('-attack');
      st.paused = false;
      say('sprayed ' + ms + ' ms');
      return 'sprayed ' + ms + ' ms';
    },
    /* God mode off, rockets at the presenter's own feet until the Windup Furnace's Zone 3 is past its limit */
    async hurt() {
      st.paused = true;
      cmd('god');
      cmd('give 7');
      cmd('give r 20');
      cmd('give h 200');
      await sleep(300);
      cmd('impulse 7');
      await sleep(800);
      await look(true, 900);
      for (let i = 0; i < 6; i++) {
        const s = await state();
        if (s && s.mirror.windupZ3 > 76.5) { break; }
        await tap();
        await sleep(1000);
      }
      cmd('god');
      cmd('impulse 2');
      st.paused = false;
      say('hurt');
      return 'hurt: Windup Furnace Zone 3 ' + ((await state()) || { mirror: {} }).mirror.windupZ3;
    },
    stop() { st.on = false; say('stopped after ' + st.shots + ' taps'); return 'stopped after ' + st.shots + ' taps'; },
  };
})();
'loop ready';
