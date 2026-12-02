// Copyright (C) 2026 Mike Dillmann (DivCurl)
// GNU General Public License v3 or later; see LICENSE.
//
// The play page: Quake's own client in the browser (Qwasm, GLQuake or the software renderer),
// playing on its game's server on the gateway. The page (Pages.play) sets window.QUAKE_GAME:
//   {id, mode: "single"|"deathmatch"|"coop", game: "id1"|"hipnotic"|..., label, address,
//    music: {"2": "/system/quake/music/id1/track02.ogg", ...}, name: the signed-in player's or null,
//    loadout: the level a new game started on with the full loadout, or null}
// This script fetches the paks (cached in IndexedDB), joins the gateway's network (qnet.js), starts
// the engine, plays its CD music (client/cd_web.c), paces its frames to the display (the Player
// bar's Frame Rate), and runs the bar: Sound, Fullscreen, Quick Save, End Game, Back, and the
// status (renderer, size, frame rate, round trip; the level on the left).

(function () {
  'use strict';

  const G = window.QUAKE_GAME;
  const BASE = '/system/quake';
  const $ = (id) => document.getElementById(id);
  const params = new URLSearchParams(location.search);
  const asked = params.get('renderer') || localStorage.getItem('quake.renderer');
  const renderer = asked === 'soft' ? 'soft' : 'gl';   // the two builds; anything else is GLQuake
  const status = (t) => { $('status').textContent = t; };
  // The browser may refuse the mouse (just after Esc, or when not asked from a click or key), and
  // then the next click asks again. Every request, the page's and the engine's (SDL through
  // Emscripten), has its refusal caught here, so none lands in the console as an unhandled error
  const canvasLock = $('canvas').requestPointerLock;
  if (canvasLock) {
    $('canvas').requestPointerLock = function () {
      const p = canvasLock.apply(this, arguments);
      if (p && p.catch) p.catch(() => {});
      return p;
    };
  }
  // The Player bar's Frame Rate (static/start.js): "120" (the default), "60", or "display"
  const fpsChoice = localStorage.getItem('quake.fps');
  const fpsCap = fpsChoice === 'display' ? 0 : fpsChoice === '60' ? 60 : 120;

  // The full loadout (Single Player's "Start with Full Health, Armor and Weapons"), with Quake's
  // give command as QuakeSpasm has it (single player allows it): weapons 2 to 8, Scourge of
  // Armagon's proximity gun, laser cannon and Mjolnir too, each kind of ammo at its most, red armor
  // at 200 (give a, engine patch 11) and 100 health. Not impulse 9, which hands out the keys too
  const LOADOUT = 'give 2\ngive 3\ngive 4\ngive 5\ngive 6\ngive 7\ngive 8\n'
    + (G.game === 'hipnotic' ? 'give 6a\ngive 9\ngive 0\n' : '')
    + 'give s 100\ngive n 200\ngive r 100\ngive c 100\ngive a 200\ngive h 100\n';
  // The loadout's level: given each time it begins (a restart after dying too) but not when a save
  // brings it back (the save has what the player had); over once the player has moved on from it
  let loadoutMap = G.loadout ? 'maps/' + G.loadout + '.bsp' : null;
  let loadoutSeen = false;
  // A reload of this page rejoins the game where it was, which is no level beginning: the browser
  // keeps the id of the game whose loadout has been given (quake.loadoutGame)
  let rejoining = false;
  try { rejoining = !!loadoutMap && localStorage.getItem('quake.loadoutGame') === G.id; } catch (e) { /* none kept */ }
  // When the player last asked for a save (client patch 03 calls Module.loadingSave): the level
  // that begins next is the save's, if it begins within a few seconds (the server may refuse)
  let loadAsked = 0;
  const LOAD_WAIT_MS = 15000;

  // Modern binds over Quake's defaults (WASD, mouse buttons, wheel), QuakeSpasm-style, for a player
  // with no config of their own yet; from then on their config.cfg (kept in this browser) has them,
  // with whatever they changed
  const DEFAULT_BINDS = [
    'bind w +forward', 'bind s +back', 'bind a +moveleft', 'bind d +moveright',
    'bind SPACE +jump', 'bind MOUSE1 +attack', 'bind MOUSE2 +jump', 'bind e +moveup', 'bind c +movedown',
    'bind SHIFT +speed', 'bind MWHEELUP "impulse 12"', 'bind MWHEELDOWN "impulse 10"',
  ].join('\n') + '\n';

  let started = false, ended = false, muted = false;

  // ── The player's settings and binds (config.cfg): Qwasm keeps the game's folder in this browser
  // (IndexedDB), but id's code writes the file only as the game quits. So the page writes it when
  // it has changed, and has it kept. ──
  function keepConfig() {
    if (!started || ended || Module.restore_busy) return;   // a quit wrote and kept it; or not restored yet
    try {
      const fresh = Module.ccall('qk_write_config', 'string', [], []);
      if (!fresh) return;
      const text = FS.readFile(fresh, { encoding: 'utf8' });
      const path = Module.ccall('qk_config_path', 'string', [], []);
      const kept = FS.analyzePath(path).exists ? FS.readFile(path, { encoding: 'utf8' }) : null;
      if (text === kept) return;
      FS.writeFile(path, text);
      FS.syncfs(false, (err) => { if (err) console.warn('Could not keep the settings: ' + err); });
    } catch (e) {
      console.warn('Could not keep the settings: ' + e.message);
    }
  }
  setInterval(keepConfig, 15000);

  // ── Saves: a single-player game's are on the gateway (its server saves and loads them); Quake's
  // Load and Save menus list the files in the game's folder here, so the page writes a stub of
  // each (its version and title lines, all the menus read) and keeps them in step ──
  let stubs = '';
  async function syncSaveStubs() {
    if (G.mode !== 'single' || !started || ended || Module.restore_busy) return;
    let saves;
    try {
      const r = await fetch(BASE + '/saves.json?game=' + encodeURIComponent(G.id), { cache: 'no-store' });
      saves = (await r.json()).saves || {};
    } catch (e) {
      return;   // the next time
    }
    const text = JSON.stringify(saves);
    if (text === stubs || ended) return;
    stubs = text;
    const path = Module.ccall('qk_config_path', 'string', [], []);
    const dir = path.substring(0, path.lastIndexOf('/'));
    for (let i = 0; i < 12; i++) {   // the menus' slots, s0 to s11
      const file = dir + '/s' + i + '.sav', title = saves['s' + i];
      try {
        if (title !== undefined) FS.writeFile(file, '5\n' + (title.trim() || 'Saved game').replace(/\s/g, '_') + '\n');
        else if (FS.analyzePath(file).exists) FS.unlink(file);
      } catch (e) { /* the next time */ }
    }
  }
  setInterval(syncSaveStubs, 5000);

  // For tests (scripts/lib/SmokeTest.java) and curious players: seconds since the page opened
  const stats = Module.quakeStats = {
    renderer: renderer, dataMB: 0, downloadedMB: 0, dataSeconds: 0, levelSeconds: 0, map: '',
    refreshHz: 0, every: 1,   // the display's rate, and the game's frame on every Nth refresh
  };

  function overlay(title, sentence, reload) {
    ended = true;
    // The game stops behind the overlay: no drawing, keys or sound (after a quit it has stopped already)
    try { if (started) Module.ccall('qk_stop', null, [], []); } catch (e) { /* the runtime has exited */ }
    const ctx = Module.SDL2 && Module.SDL2.audioContext;
    if (ctx) ctx.suspend().catch(() => {});
    $('ovTitle').textContent = title;
    $('ovText').textContent = sentence;
    $('ovReload').style.display = reload ? '' : 'none';
    $('overlay').classList.add('visible');
    if (document.pointerLockElement) document.exitPointerLock();
    Module.cd.stop();
    // Every ending closes the page's socket, so the gateway sees the page go (a quit or a crash
    // would otherwise leave it open, and a single-player game with it)
    Module.qnet.shutdown();
  }

  function cmd(text) {
    if (started && !ended) Module.ccall('qk_cmd', null, ['string'], [text]);
  }

  // ── Frame rate: the game runs a frame on every Nth display refresh (client/page.c qk_pace), N
  // whole, so every frame stays on screen equally long: N brings the display's rate nearest the
  // Frame Rate (Display Rate: every refresh, up to 250 a second, as each frame sends the server a
  // packet). The display's rate is measured now and then (a window moved to another monitor).
  //
  //   display    60 Hz   120 Hz   144 Hz   165 Hz   240 Hz
  //   Up to 120   60      120      144      165      120
  //   Up to 60    60       60       72       55       60
  function pace() {
    if (!started || ended || document.hidden) return;
    const gaps = [];
    let last = 0;
    const step = (t) => {
      if (last && t - last > 0 && t - last < 200) gaps.push(t - last);
      last = t;
      if (gaps.length < 30) { requestAnimationFrame(step); return; }
      if (!started || ended || document.hidden) return;
      gaps.sort((a, b) => a - b);
      const hz = 1000 / gaps[gaps.length >> 1];
      stats.refreshHz = Math.round(hz);
      stats.every = fpsCap ? Math.max(1, Math.round(hz / fpsCap)) : Math.max(1, Math.ceil(hz / 250));
      Module.ccall('qk_pace', null, ['number'], [stats.every]);
    };
    requestAnimationFrame(step);
  }
  setInterval(pace, 5000);

  // ── The game area: GLQuake draws at its pixel size, the software renderer at half, doubled ──
  function videoSize() {
    const stage = $('stage');
    let w = stage.clientWidth, h = stage.clientHeight;
    if (renderer === 'soft') { w = Math.floor(w / 2); h = Math.floor(h / 2); }
    // Up to 1920x1200, keeping the area's shape (the canvas fills it: a squeezed size would stretch)
    const s = Math.min(1, 1920 / w, 1200 / h);
    w = Math.max(320, Math.floor(w * s)) & ~1;
    h = Math.max(200, Math.floor(h * s)) & ~1;
    return [w, h];
  }

  // ── CD music: the engine picks the track (client/cd_web.c), an audio element plays its file ──
  const music = new Audio();
  music.preload = 'auto';
  let musicWanted = false;   // playing, or would be but for the browser's autoplay rule

  function musicPlay() {
    if (musicWanted && !muted && music.paused) music.play().catch(() => {});   // before the first click the browser refuses
  }

  // Browsers start sound only after a click or key: SDL's audio context, then the music
  function wakeSound() {
    if (ended) return;
    const ctx = Module.SDL2 && Module.SDL2.audioContext;
    if (ctx && !muted && ctx.state === 'suspended') ctx.resume().catch(() => {});
    musicPlay();
  }

  Module.cd = {
    play: (track, loop) => {
      const url = (G.music || {})[track];
      if (!url) { Module.cd.stop(); return; }   // no file for this track on the gateway
      if (music.getAttribute('src') !== url) music.src = url;
      else if (!music.paused) { music.loop = loop; return; }   // already playing it
      else music.currentTime = 0;
      music.loop = loop;
      musicWanted = true;
      musicPlay();
    },
    stop: () => {
      musicWanted = false;
      music.pause();
      if (music.getAttribute('src')) { music.removeAttribute('src'); music.load(); }
    },
    pause: () => { musicWanted = false; music.pause(); },
    resume: () => { if (music.getAttribute('src')) { musicWanted = true; musicPlay(); } },
    volume: (v) => { music.volume = Math.max(0, Math.min(1, v)); },
  };
  document.addEventListener('keydown', wakeSound, true);
  document.addEventListener('mousedown', wakeSound, true);

  // ── Game data: paks from the gateway, kept in IndexedDB so a returning browser downloads nothing ──
  function openStore() {
    return new Promise((resolve) => {
      const r = indexedDB.open('ignition-quake', 1);
      r.onupgradeneeded = () => r.result.createObjectStore('paks');
      r.onsuccess = () => resolve(r.result);
      r.onerror = () => resolve(null);   // private mode: download every time
    });
  }

  function idb(db, mode, fn) {
    return new Promise((resolve) => {
      if (!db) return resolve(null);
      const t = db.transaction('paks', mode);
      const req = fn(t.objectStore('paks'));
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => resolve(null);
    });
  }

  async function fetchPak(db, dir, name, progress) {
    const url = BASE + '/data/' + dir + '/' + name;
    const head = await fetch(url, { method: 'HEAD' });
    if (!head.ok) return null;   // this game has no such pak
    const stamp = head.headers.get('Last-Modified') + '|' + head.headers.get('Content-Length');
    const cached = await idb(db, 'readonly', (s) => s.get(dir + '/' + name));
    if (cached && cached.stamp === stamp) return cached.data;
    const r = await fetch(url);
    if (!r.ok) throw new Error(dir + '/' + name + ': HTTP ' + r.status);
    const total = +r.headers.get('Content-Length') || 0;
    const reader = r.body.getReader();
    const parts = [];
    let got = 0;
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      parts.push(value);
      got += value.length;
      progress(got, total);
    }
    if (total && got !== total) throw new Error(dir + '/' + name + ' was cut short');   // not kept
    const data = new Uint8Array(got);
    let at = 0;
    for (const p of parts) { data.set(p, at); at += p.length; }
    stats.downloadedMB += got / 1048576;
    await idb(db, 'readwrite', (s) => s.put({ stamp: stamp, data: data }, dir + '/' + name));
    return data;
  }

  async function loadData() {
    const db = await openStore();
    const dirs = G.game === 'id1' ? ['id1'] : ['id1', G.game];
    const files = {};
    for (const dir of dirs) {
      // The gateway lists the paks (G.paks), so the page never asks for one that isn't there (a
      // browser logs each 404); without a list, ask for pak0, pak1, ... until one is missing
      const listed = G.paks ? G.paks[dir] || [] : null;
      for (let i = 0; i < (listed ? listed.length : 10); i++) {
        const name = listed ? listed[i] : 'pak' + i + '.pak';
        const data = await fetchPak(db, dir, name, (got, total) => {
          status('Loading ' + dir + '/' + name + (total ? ' ' + Math.round(got * 100 / total) + '%' : ''));
        });
        if (!data) break;   // paks are numbered without gaps
        files['/' + dir + '/' + name] = data;
        stats.dataMB += data.length / 1048576;
      }
    }
    return files;
  }

  // ── Start ──
  async function start() {
    status('Loading game data...');
    let files;
    try {
      files = await loadData();
    } catch (e) {
      overlay('Game data missing', 'The game data could not be loaded from the gateway (' + e.message + '). Reload to try again.', true);
      return;
    }
    stats.dataSeconds = performance.now() / 1000;
    status('Connecting...');
    const wsUrl = (location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/system/quake-net?game=' + encodeURIComponent(G.id);
    try {
      await Module.qnet.connect(wsUrl);
    } catch (e) {
      overlay('Connection lost', e.message + '. Go back to the start page to start or join a game.', false);
      return;
    }
    Module.qnet.onclose = () => {
      if (!ended) overlay('Connection lost', 'The connection to the gateway was lost. Reload to go back in.', true);
    };

    const [w, h] = videoSize();
    const args = ['-winsize', String(w), String(h)];
    // GLQuake's status bar, console and menus at twice their size (client patch 07), as big as the
    // software renderer's, which draws everything at half size
    if (renderer === 'gl' && w >= 640 && h >= 400) args.push('-conwidth', String(w / 2));
    if (G.game === 'hipnotic' || G.game === 'rogue') args.push('-' + G.game);
    else if (G.game !== 'id1') args.push('-game', G.game);
    const name = (G.name || localStorage.getItem('quakePlayer') || '').trim();
    if (name) args.push('+name', name);
    args.push('+connect', G.address);

    Object.assign(window.Module, {
      canvas: $('canvas'),
      arguments: args,
      print: (t) => console.log(t),
      printErr: (t) => console.warn(t),
      preRun: [() => {
        for (const path in files) {
          const dir = path.substring(0, path.lastIndexOf('/'));
          if (!FS.analyzePath(dir).exists) FS.mkdir(dir);
          FS.writeFile(path, files[path], { canOwn: true });   // the file system takes the data: no second copy
        }
        files = null;
      }],
      onRuntimeInitialized: () => {
        started = true;
        setTimeout(pace, 1000);   // once the main loop runs
        // Once Qwasm has restored the game's folder (and quake.rc has run the player's config, and
        // +connect): our binds for a player with no config yet, mouselook, and the start page's name
        // over the one in their config
        const nameCmd = name ? 'name "' + name.replace(/"/g, '') + '"\n' : '';
        let setUp = false;
        // The map the player is in, once in it (the first time: how long the page took to get there)
        setInterval(() => {
          if (ended) return;
          if (!setUp && !Module.restore_busy) {
            setUp = true;
            const hasConfig = FS.analyzePath(Module.ccall('qk_config_path', 'string', [], [])).exists;
            cmd((hasConfig ? '' : DEFAULT_BINDS) + '+mlook\n' + nameCmd);
          }
          const map = Module.ccall('qk_map', 'string', [], []);
          if (map && !stats.levelSeconds) stats.levelSeconds = performance.now() / 1000;
          // The full loadout, as the chosen level begins: each time, a restart after dying too, but
          // not a save's (past that level, the game carries the inventory on itself)
          if (loadoutMap && map && map !== stats.map) {
            const fromSave = loadAsked && performance.now() - loadAsked < LOAD_WAIT_MS;
            loadAsked = 0;
            const back = rejoining;
            rejoining = false;
            if (map !== loadoutMap) {
              if (loadoutSeen || back) loadoutMap = null;   // moved on from it
            } else {
              loadoutSeen = true;
              if (!fromSave && !back) {
                cmd(LOADOUT);
                try { localStorage.setItem('quake.loadoutGame', G.id); } catch (e) { /* this page only */ }
                // The shotgun again, once the server has given them: the game updates the ammo it
                // shows for the weapon in hand only as a weapon is chosen
                setTimeout(() => cmd('impulse 2\n'), 500);
              }
            }
          }
          stats.map = map;
        }, 250);
      },
      // A load asked of the gateway's server (the Load menu, or typed): the level it brings back
      // keeps what the save holds (client patch 03)
      loadingSave: () => { loadAsked = performance.now(); },
      // Quitting from the game ends it (a single-player game on the gateway too, at once) and closes
      // the tab the start page opened; a tab the browser won't close shows why it stopped
      onExit: () => {
        if (G.mode === 'single') {
          fetch(BASE + '/end?game=' + encodeURIComponent(G.id), { method: 'POST', keepalive: true }).catch(() => {});
        }
        overlay('Game closed', G.mode === 'single'
          ? 'You quit the game. Start a new one, or load a save, from the start page.'
          : 'You quit the match. Reload to join it again, or close this tab.', G.mode !== 'single');
        // The tab closes in a few seconds, unless the player stays (a tab the browser won't close stays)
        const note = document.createElement('span'), stay = document.createElement('button');
        stay.textContent = 'Stay on This Page';
        let left = 5;
        const tick = setInterval(() => {
          if (--left <= 0) { clearInterval(tick); note.remove(); stay.remove(); window.close(); return; }
          note.textContent = 'This tab closes in ' + left + ' s.';
        }, 1000);
        note.textContent = 'This tab closes in ' + left + ' s.';
        stay.addEventListener('click', () => { clearInterval(tick); note.remove(); stay.remove(); });
        $('overlay').insertBefore(stay, $('ovText').nextSibling);
        $('overlay').insertBefore(note, stay);
      },
      onAbort: (what) => overlay('Game stopped', 'The game stopped with an error (' + what + '). Reload to try again.', true),
    });
    const s = document.createElement('script');
    s.src = BASE + '/client/quake-' + renderer + '.js';
    s.onerror = () => overlay('Game stopped', 'The browser client (quake-' + renderer + '.js) could not be loaded from the gateway. '
      + 'Reload to try again.', true);
    document.body.appendChild(s);
  }

  // ── The bar ──
  // Sound off stops the page's audio, not the game's volume settings
  $('sound').addEventListener('click', () => {
    muted = !muted;
    const ctx = Module.SDL2 && Module.SDL2.audioContext;
    if (ctx) (muted ? ctx.suspend() : ctx.resume()).catch(() => {});
    if (muted) music.pause(); else musicPlay();
    $('sound').textContent = muted ? '[Sound: Off]' : '[Sound: On]';
  });
  // Fullscreen locks the keyboard where the browser can (Chrome, Edge; HTTPS or localhost), so Esc
  // and shortcuts such as Ctrl+W reach the game; holding Esc leaves full screen
  $('fullscreen').addEventListener('click', async () => {
    if (document.fullscreenElement) { document.exitFullscreen(); return; }
    try {
      await $('stage').requestFullscreen();
      if (navigator.keyboard && navigator.keyboard.lock) await navigator.keyboard.lock();
      $('canvas').requestPointerLock();
    } catch (e) { /* the browser refused: the game stays in the page */ }
  });
  document.addEventListener('fullscreenchange', () => {
    if (!document.fullscreenElement && navigator.keyboard && navigator.keyboard.unlock) navigator.keyboard.unlock();
  });
  if ($('quicksave')) {
    $('quicksave').addEventListener('click', () => {
      cmd('save quick\n');
      flash('Saving: Quick Save', 2000);
      setTimeout(syncSaveStubs, 2000);
    });
  }

  // Status: renderer, size, frame rate, round trip to the gateway; the level on the left. A note
  // (flash) shows instead for a moment.
  let note = '', noteUntil = 0, lastFrames = -1, lastAt = 0;
  function flash(text, ms) {
    note = text;
    noteUntil = performance.now() + ms;
    status(text);
  }
  // The frame rate for the gateway's Metrics page: each second's frames while a level shows (not
  // loading, not hidden), sent over the game's WebSocket five seconds at a time ("fps:N,N,...")
  let fpsSent = [], fpsLevel = false;
  setInterval(() => {
    if (!started || ended) return;
    const now = performance.now(), c = $('canvas');
    const parts = [renderer === 'soft' ? 'Software' : 'GLQuake'];
    if (c.width) parts.push(c.width + 'x' + c.height);
    const f = Module.ccall('qk_frames', 'number', [], []);
    const inLevel = !!stats.map && !document.hidden;
    if (lastFrames >= 0 && !document.hidden && now > lastAt) {
      const fps = Math.round((f - lastFrames) * 1000 / (now - lastAt));
      parts.push(fps + ' fps');
      if (inLevel && fpsLevel && now - lastAt > 500) fpsSent.push(fps);
    }
    fpsLevel = inLevel;
    if (fpsSent.length >= 5) {
      Module.qnet.text('fps:' + fpsSent.join(','));
      fpsSent = [];
    }
    lastFrames = f;
    lastAt = now;
    if (Module.qnet.rtt >= 0) parts.push(Math.round(Module.qnet.rtt) + ' ms');
    status(now < noteUntil ? note : parts.join(' · '));
    $('map').textContent = stats.map ? '· Level: ' + stats.map.replace(/^maps\//, '').replace(/\.bsp$/, '') : '';
  }, 1000);
  async function endGame() {
    keepConfig();
    if (started && !ended) Module.ccall('qk_disconnect', null, [], []);
    try { await fetch(BASE + '/end?game=' + encodeURIComponent(G.id), { method: 'POST' }); } catch (e) { /* gone anyway */ }
    overlay('Game ended', G.mode === 'single' ? 'You ended the game.' : 'You left the match.', false);
  }
  $('end').addEventListener('click', () => {
    if (confirm(G.mode === 'single' ? 'End this game? Unsaved progress is lost.' : 'Leave this match?')) endGame();
  });
  // Quake's New Game, in the game's menu (client patch 06): new games start on the start page
  Module.newGame = () => {
    if (!confirm('Start a new game? This one ends: unsaved progress is lost.')) return;
    endGame().then(() => { location.href = BASE; });
  };
  $('back').addEventListener('click', () => {
    window.close();   // the game opened in a tab of its own; if it didn't, go back instead
    location.href = BASE;
  });
  $('ovReload').addEventListener('click', () => location.reload());

  // A hidden tab: the game keeps running on a timer (page.c), so the server keeps the player. A
  // single-player game pauses while hidden, as nobody is there to play it; a match can't.
  let pausedByPage = false;
  document.addEventListener('visibilitychange', () => {
    if (!started || ended) return;
    if (document.hidden) keepConfig();
    Module.ccall('qk_background', null, ['number'], [document.hidden ? 1 : 0]);
    if (G.mode !== 'single' || !stats.map) return;
    if (document.hidden && !Module.ccall('qk_paused', 'number', [], [])) {
      cmd('pause\n');
      pausedByPage = true;
    } else if (!document.hidden && pausedByPage) {
      // The pause may still be on its way (a hidden tab runs about once a second): wait for it
      pausedByPage = false;
      let tries = 0;
      const wait = setInterval(() => {
        if (ended || document.hidden) { clearInterval(wait); return; }
        if (Module.ccall('qk_paused', 'number', [], [])) { cmd('pause\n'); clearInterval(wait); }
        else if (++tries > 15) clearInterval(wait);
      }, 200);
    }
  });

  // Leaving the page: tell the server now, not after its timeout, so the slot is free at once
  addEventListener('pagehide', () => {
    keepConfig();
    if (started && !ended) Module.ccall('qk_disconnect', null, [], []);
  });

  // The canvas takes the mouse on a click (Quake's mouselook)
  $('canvas').addEventListener('click', () => {
    if (!ended && !document.pointerLockElement && $('canvas').requestPointerLock) $('canvas').requestPointerLock();
  });

  start();
})();
