/*
 * Ignition Quake start page: the Player bar (Sign In and Sign Out, the renderer, the frame rate),
 * Single Player (the game, skill and level, Continue My Game), the signed-in player's Saves (load,
 * delete), hosting a match (Multiplayer, with Name in Matches), joining a match (also from a shared
 * link: ?match=ID), links to a match, ending games and matches, the play password prompt, and the
 * uptime clock. The name, renderer and frame rate are kept in this browser for the play page. The
 * map lists come from the page (window.QUAKE_MAPS: each game's levels in play order, with their
 * names). Admin Settings are admin.js's.
 *
 * Copyright (C) 2026 Mike Dillmann (DivCurl). GNU GPL v3 or later.
 */
(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const load = (k, d) => { try { const v = localStorage.getItem(k); return v === null ? d : v; } catch (e) { return d; } };
  const store = (k, v) => { try { localStorage.setItem(k, v); } catch (e) { /* this visit only */ } };
  const maps = window.QUAKE_MAPS || {};

  // ── The Player bar, and what Single Player last started with ──
  // quake.renderer (gl or soft) and quake.fps ("120", "60" or "display") are read by the play page;
  // quakePlayer is the name of a player not signed in (the play page and match links read it)
  const signedAs = ($('acct') && $('acct').dataset.player) || '';
  if (!signedAs) {
    $('player').value = load('quakePlayer', '');
    $('player').addEventListener('input', () => store('quakePlayer', $('player').value.trim()));
  }
  const fields = { renderer: ['quake.renderer', 'gl'], fps: ['quake.fps', '120'],
    spGame: ['quake.game', 'id1'], spSkill: ['quake.skill', '1'] };
  for (const [id, [key, def]] of Object.entries(fields)) {
    const el = $(id);
    el.value = load(key, def);
    if (el.value === '') el.value = def;   // a value this page no longer offers
    el.addEventListener('change', () => store(key, el.value));
  }

  /** [name, level name] as an option: "e1m1 (the Slipgate Complex)". */
  const fill = (sel, list) => {
    const was = sel.value;
    sel.innerHTML = '';
    for (const [name, title] of list) {
      const o = document.createElement('option');
      o.value = name;
      o.textContent = title ? name + ' (' + title + ')' : name;
      sel.appendChild(o);
    }
    if ([...sel.options].some((o) => o.value === was)) sel.value = was;
  };

  // ── Single Player: the chosen game's levels, in the order they are played ──
  // Start with Full Health, Armor and Weapons, on any level: off unless this browser turned it on
  // (a key of its own: the old quake.kit meant on unless turned off)
  const loadout = $('loadout');
  loadout.checked = load('quake.loadout', '0') === '1';
  loadout.addEventListener('change', () => store('quake.loadout', loadout.checked ? '1' : '0'));
  const showLevels = () => {
    $('spMap').value = '';   // a new game starts at its first level
    fill($('spMap'), (maps[$('spGame').value] || {}).sp || []);
  };
  $('spGame').addEventListener('change', showLevels);
  showLevels();

  // ── Games open in a tab of their own, so the start page stays open: one tab, reused by the next
  // game. Browsers allow a new tab only while handling a click, so it is opened at the click,
  // before the gateway is asked, and shows the game once it has started (closed again if it
  // can't). Without a tab (blocked, or no click: a signed-in player's shared link), the game
  // opens here.
  const GAME_TAB = 'quake-game';
  // This page in the game's own tab (its Back where the tab can't close, New Game from the game's
  // menu, a typed address) would find itself by that name, and the next game would load over it
  if (window.name === GAME_TAB) window.name = '';
  let openedGame = false;
  let heldTab = null;   // opened at the play password's click, for the game it lets start
  const openTab = () => {
    const held = heldTab;
    heldTab = null;
    if (held && !held.closed) return held;
    try {
      return window.open('', GAME_TAB);
    } catch (e) {
      return null;
    }
  };
  // A click (or key) is being handled: a tab may open now
  const clicked = () => !!(navigator.userActivation && navigator.userActivation.isActive);
  const playPage = (id) => '/system/quake/play?game=' + encodeURIComponent(id);
  const showGame = (tab, url) => {
    if (!tab || tab.closed) {
      location.href = url;
      return;
    }
    tab.location.href = url;
    tab.focus();
    openedGame = true;
    setTimeout(() => location.reload(), 1500);   // the new game in the Games table, Continue
  };
  const dropTab = (tab) => {
    try {
      if (tab && !tab.closed && tab.location.href === 'about:blank') tab.close();
    } catch (e) { /* the game tab's page: leave it */ }
  };
  // Back from the game tab (it closes itself): the games as they are now
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden && openedGame) location.reload();
  });

  const post = async (path, params) => {
    const r = await fetch('/system/quake/' + path, { method: 'POST', body: new URLSearchParams(params) });
    const j = await r.json().catch(() => ({}));
    if (!r.ok || j.needPassword) throw Object.assign(new Error(j.error || ('HTTP ' + r.status)), { needPassword: !!j.needPassword });
    return j;
  };
  /** The name to play under ("" when signed in: the gateway uses the sign-in name). The Player bar
   * is kept again as a game opens, so the play page has it even if a field changed without an event */
  const name = () => {
    store('quake.renderer', $('renderer').value);
    store('quake.fps', $('fps').value);
    if (signedAs) return '';
    store('quakePlayer', $('player').value.trim());
    return $('player').value.trim();
  };

  const startGame = async () => {
    const btn = $('spStart');
    btn.disabled = true;
    $('spErr').textContent = '';
    const tab = openTab();
    try {
      const j = await post('start', { mode: 'single', game: $('spGame').value, skill: $('spSkill').value,
        map: $('spMap').value, loadout: loadout.checked ? '1' : '0', name: name() });
      showGame(tab, playPage(j.game));
    } catch (e) {
      dropTab(tab);
      if (e.needPassword) askPlayPassword(startGame, true);
      else $('spErr').textContent = e.message;
    } finally {
      btn.disabled = false;
    }
  };
  $('spStart').addEventListener('click', startGame);

  // ── Multiplayer: the chosen mode's maps for the chosen game ──
  const showMode = () => {
    const coop = $('mpMode').value === 'coop';
    for (const e of document.querySelectorAll('.dm-only')) e.style.display = coop ? 'none' : '';
    for (const e of document.querySelectorAll('.coop-only')) e.style.display = coop ? '' : 'none';
    const g = maps[$('mpGame').value] || {};
    fill($('mpMap'), (coop ? g.coop : g.dm) || []);
  };
  // A new mode starts on its first map: a deathmatch map, or the start map for co-op
  $('mpMode').addEventListener('change', () => { $('mpMap').value = ''; showMode(); });
  $('mpGame').addEventListener('change', showMode);
  showMode();

  // Host and Play, or Start Server Only (the match then shows under Matches, ready to share)
  const host = async (serverOnly) => {
    const btn = $(serverOnly ? 'mpServer' : 'mpHost');
    btn.disabled = true;
    $('mpErr').textContent = '';
    const tab = serverOnly ? null : openTab();
    try {
      const j = await post('start', {
        mode: $('mpMode').value, game: $('mpGame').value, map: $('mpMap').value, maxPlayers: $('mpMax').value,
        fragLimit: $('mpFrag').value, timeLimit: $('mpTime').value, skill: $('mpSkill').value,
        name: name(), join: serverOnly ? '0' : '1',
        persistent: $('mpPersist') && $('mpPersist').checked ? '1' : '0'
      });
      if (j.game) {
        showGame(tab, playPage(j.game));
      } else {
        dropTab(tab);
        location.href = '/system/quake?match=' + encodeURIComponent(j.match) + '&hosted=1';
      }
    } catch (e) {
      dropTab(tab);
      if (e.needPassword) askPlayPassword(() => host(serverOnly), !serverOnly);
      else $('mpErr').textContent = e.message;
    } finally {
      btn.disabled = false;
    }
  };

  // A match needs a name: the signed-in player's, else Name in Matches. An anonymous player is
  // asked for one when it is empty, and always when arriving by a shared link (prefilled with the
  // name used before), before joining. The dialog's button is a click, so the game's tab can open.
  // onCancel: the dialog was closed
  let nameThen = null, nameOnCancel = null;
  const validName = (v) => /^[A-Za-z0-9 _.-]{1,15}$/.test(v);
  const askName = (title, button, then, always, onCancel) => {
    const typed = name();
    if (signedAs || (validName(typed) && !always)) return then();
    nameThen = then;
    nameOnCancel = onCancel || null;
    $('nameTitle').textContent = title;
    $('nameOk').textContent = button;
    $('nameAsk').value = typed;
    $('nameMsg').textContent = '';
    $('nameDialog').classList.add('visible');
    setTimeout(() => $('nameAsk').focus(), 50);
  };
  const closeName = () => $('nameDialog').classList.remove('visible');
  const cancelName = () => {
    closeName();
    if (nameOnCancel) nameOnCancel();
  };
  const submitName = () => {
    const v = $('nameAsk').value.trim().replace(/\s+/g, ' ');
    if (!validName(v)) {
      $('nameMsg').textContent = 'A name is 1 to 15 letters, digits, spaces, dots, dashes or underscores.';
      return;
    }
    $('player').value = v;
    store('quakePlayer', v);
    closeName();
    if (nameThen) nameThen();
  };
  $('nameOk').addEventListener('click', submitName);
  $('nameAsk').addEventListener('keydown', (e) => {
    if (e.key === 'Enter') submitName();
    if (e.key === 'Escape') cancelName();
  });
  $('nameCancel').addEventListener('click', cancelName);
  // Signing in reloads the page; a shared link's ?match= is kept, so it joins under the sign-in name
  $('nameSignIn').addEventListener('click', () => { closeName(); openSignIn(); });

  $('mpHost').addEventListener('click', () => askName('Host a Match', 'Host and Play', () => host(false)));
  $('mpServer').addEventListener('click', () => host(true));

  // ── Matches: join under the sign-in name or Name in Matches; copy a link ──
  const join = async (id, btn, here) => {
    if (btn) btn.disabled = true;
    $('joinErr').textContent = '';
    const tab = here ? null : openTab();
    try {
      const j = await post('join', { match: id, name: name() });
      showGame(tab, playPage(j.game));
    } catch (e) {
      dropTab(tab);
      if (e.needPassword) askPlayPassword(() => join(id, btn), true);
      else $('joinErr').textContent = e.message;
    } finally {
      if (btn) btn.disabled = false;
    }
  };
  for (const b of document.querySelectorAll('.join-btn')) {
    b.addEventListener('click', () => askName('Join Match', 'Join', () => join(b.dataset.match, b)));
  }
  for (const b of document.querySelectorAll('.link-btn')) {
    b.addEventListener('click', () => {
      const link = location.origin + '/system/quake/join?match=' + b.dataset.match;   // opens straight into the game
      const done = () => { b.textContent = 'Copied'; setTimeout(() => { b.textContent = 'Link'; }, 1500); };
      if (navigator.clipboard && window.isSecureContext) navigator.clipboard.writeText(link).then(done, () => prompt('Link to this match:', link));
      else prompt('Link to this match:', link);   // the clipboard API needs HTTPS
    });
  }

  // A shared link (?match=ID): that match in view, joined once a name is chosen (or why not). The
  // link is then taken out of the address, so a reload (the page reloads itself after a game
  // opens, and on returning from the game's tab) or the Back button doesn't join again; signing in
  // from the name dialog keeps it, to join under the new sign-in after the reload
  const params = new URLSearchParams(location.search);
  const linked = params.get('match');
  const dropLink = () => { if (location.search) history.replaceState(null, '', location.pathname); };
  if (linked) {
    const row = document.querySelector('tr[data-match="' + CSS.escape(linked) + '"]');
    if (row) {
      row.classList.add('picked');
      row.scrollIntoView({ block: 'center' });
      const b = row.querySelector('.join-btn');
      // Start Server Only brings its host here too (hosted=1): they choose whether to join
      if (b && !b.disabled && !params.has('hosted')) {
        // The dialog's Join is a click: the game's tab opens. A signed-in player joins at once,
        // without one, so here
        askName('Join Match', 'Join', () => { dropLink(); join(linked, b, !clicked()); }, true, dropLink);
      } else {
        dropLink();
      }
    } else {
      $('joinErr').textContent = 'That match has ended.';
      dropLink();
    }
  }

  // ── The play password (when the admin requires one): entering it sets a play pass cookie, then
  // the start goes ahead. game: the start opens a game, so its tab opens at this click, not after
  // the password is checked (a tab opened then may be a blocked pop-up) ──
  const dialog = $('playDialog'), pw = $('playPw'), msg = $('playMsg');
  let retry = null, retryGame = false;
  const askPlayPassword = (again, game) => {
    retry = again;
    retryGame = !!game;
    msg.textContent = '';
    pw.value = '';
    dialog.classList.add('visible');
    setTimeout(() => pw.focus(), 50);
  };
  const closePlayPassword = () => dialog.classList.remove('visible');
  const submitPlayPassword = async () => {
    msg.textContent = '';
    const tab = retryGame ? openTab() : null;
    try {
      await post('auth', { password: pw.value });
      closePlayPassword();
      heldTab = tab;
      if (retry) retry();
    } catch (e) {
      dropTab(tab);
      msg.textContent = e.message;
      pw.select();
    } finally {
      if (heldTab) dropTab(heldTab);   // not taken: no game started
      heldTab = null;
    }
  };
  $('playOk').addEventListener('click', submitPlayPassword);
  pw.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') submitPlayPassword();
    if (e.key === 'Escape') closePlayPassword();
  });
  $('playCancel').addEventListener('click', closePlayPassword);
  $('playAdmin').addEventListener('click', () => { closePlayPassword(); window.openAdminSettings(); });
  $('adminLink').addEventListener('click', (e) => { e.preventDefault(); window.openAdminSettings(); });

  // ── Sign In and Sign Out: a name and a password find the player's saves on the gateway ──
  // A pair the gateway hasn't seen asks before making a new player (a mistyped password shows
  // there), and offers the anonymous game being played now: its saves become the new player's
  const signDialog = $('signDialog');
  let creating = false;
  const SIGN_TEXT = 'Your saves are kept on the gateway under your name and password, for any browser you '
    + 'sign in from. A name and password not used before make a new player.';
  function openSignIn() {
    creating = false;
    $('signMsg').textContent = '';
    $('signPw').value = '';
    $('signName').disabled = $('signPw').disabled = false;
    $('signKeepRow').style.display = 'none';
    $('signOk').textContent = 'Sign In';
    $('signText').textContent = SIGN_TEXT;
    signDialog.classList.add('visible');
    setTimeout(() => ($('signName').value ? $('signPw') : $('signName')).focus(), 50);
  }
  const submitSignIn = async () => {
    const body = { name: $('signName').value.trim(), password: $('signPw').value };
    if (creating) {
      body.create = '1';
      if ($('signKeepRow').style.display !== 'none' && $('signKeep').checked) body.keep = '1';
    }
    $('signMsg').textContent = creating ? 'Making the player...' : 'Signing in...';
    $('signOk').disabled = true;
    try {
      const j = await post('player/signin', body);
      if (j.new) {   // nobody with that name and password: make them?
        creating = true;
        $('signName').disabled = $('signPw').disabled = true;
        $('signText').textContent = 'No player has that name and password. Make a new player, ' + j.name
          + '? (If you meant an existing player, check the password and try again.)';
        if (j.anonSaves > 0) {
          $('signKeepText').textContent = 'Keep the ' + j.anonSaves + (j.anonSaves === 1 ? ' save' : ' saves')
            + ' of the game you\'re playing';
          $('signKeepRow').style.display = '';
        }
        $('signOk').textContent = 'Make Player';
        $('signMsg').textContent = '';
        return;
      }
      location.reload();   // the Player bar, signed in
    } catch (e) {
      if (e.needPassword) {
        signDialog.classList.remove('visible');
        askPlayPassword(openSignIn);
      } else {
        $('signMsg').textContent = e.message;
      }
    } finally {
      $('signOk').disabled = false;
    }
  };
  if ($('signIn')) $('signIn').addEventListener('click', openSignIn);
  if ($('savesSignIn')) $('savesSignIn').addEventListener('click', (e) => { e.preventDefault(); openSignIn(); });
  $('signOk').addEventListener('click', submitSignIn);
  $('signPw').addEventListener('keydown', (e) => { if (e.key === 'Enter') submitSignIn(); });
  $('signCancel').addEventListener('click', () => {
    if (creating) { openSignIn(); return; }   // back to the name and password
    signDialog.classList.remove('visible');
  });
  if ($('signOut')) {
    $('signOut').addEventListener('click', async () => {
      if (!confirm('Sign out? A game you have running in this browser ends.')) return;
      await post('player/signout', {}).catch(() => {});
      location.reload();
    });
  }

  // ── Saves: a signed-in player's, to load (a new game from the save) or delete ──
  const loadSave = async (game, slot, btn, err) => {
    if (btn) btn.disabled = true;
    err.textContent = '';
    const tab = openTab();
    try {
      const j = await post('start', { mode: 'single', game: game, load: slot, skill: $('spSkill').value, name: name() });
      showGame(tab, playPage(j.game));
    } catch (e) {
      dropTab(tab);
      if (e.needPassword) askPlayPassword(() => loadSave(game, slot, btn, err), true);
      else err.textContent = e.message;
    } finally {
      if (btn) btn.disabled = false;
    }
  };
  // "12 min ago · Nov 29, 10:52 PM", in this browser's time zone
  const savedWhen = (t) => {
    const s = Math.max(0, (Date.now() - t) / 1000), days = Math.floor(s / 86400);
    const ago = s < 60 ? 'Just now' : s < 3600 ? Math.floor(s / 60) + ' min ago' : s < 86400 ? Math.floor(s / 3600) + ' h ago'
      : days === 1 ? 'Yesterday' : days + ' days ago';
    return ago + ' · ' + new Date(t).toLocaleString(undefined, { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' });
  };
  for (const row of document.querySelectorAll('.save')) {
    const at = row.querySelector('.save-when');
    at.textContent = savedWhen(+at.dataset.time);
    at.title = new Date(+at.dataset.time).toLocaleString();
    const loadBtn = row.querySelector('.save-load');
    loadBtn.addEventListener('click', () => loadSave(row.dataset.game, row.dataset.save, loadBtn, $('savesErr')));
    // Delete: a second click within 4 s
    const del = row.querySelector('.save-delete');
    let undo = null;
    del.addEventListener('click', async () => {
      if (!del.classList.contains('confirm')) {
        del.classList.add('confirm');
        del.textContent = 'Sure?';
        undo = setTimeout(() => { del.classList.remove('confirm'); del.textContent = 'Delete'; }, 4000);
        return;
      }
      clearTimeout(undo);
      del.disabled = true;
      try {
        await post('player/deletesave', { game: row.dataset.game, save: row.dataset.save });
        location.reload();   // the list, Continue and the Player bar's count, all current
      } catch (e) {
        $('savesErr').textContent = e.message;
        del.disabled = false;
        del.classList.remove('confirm');   // a new try starts with the first click again
        del.textContent = 'Delete';
      }
    });
  }

  // ── Continue My Game: the running game; without one, the signed-in player's newest save ──
  $('spContinue').addEventListener('click', () => {
    const c = $('spContinue').dataset;
    name();   // the Player bar, for the play page
    if (c.game) showGame(openTab(), playPage(c.game));
    else if (c.load) loadSave(c.loadgame, c.load, $('spContinue'), $('spErr'));
  });
  // Open, in the Games table: in the game's tab
  for (const a of document.querySelectorAll('.open-game')) {
    a.addEventListener('click', (e) => { e.preventDefault(); name(); showGame(openTab(), a.href); });
  }

  // ── End: this browser's game or hosted match, or (the admin) any ──
  for (const b of document.querySelectorAll('.end-btn')) {
    b.addEventListener('click', async () => {
      // A match: everyone in it is disconnected. The admin's End on another browser's game: its
      // player is disconnected
      if (b.dataset.match) {
        if (!confirm('End this match? Every player in it is disconnected.')) return;
      } else if (b.dataset.other) {
        if (!confirm(b.dataset.anon ? 'End this game? Its player is disconnected, and as they play anonymously, its saves are deleted.'
          : 'End this game? Its player is disconnected; their saves are kept.')) return;
      } else if (!confirm(b.dataset.anon ? 'End this game? You are playing anonymously: its saves are deleted.'
        : 'End this game? Unsaved progress is lost; your saves are kept.')) return;
      b.disabled = true;
      try {
        await post('end', b.dataset.match ? { match: b.dataset.match } : { game: b.dataset.game });
        location.reload();
      } catch (e) {
        (b.dataset.match ? $('joinErr') : $('endErr')).textContent = e.message;
        b.disabled = false;
      }
    });
  }

  // ── The uptime shown at page load, ticking ──
  const up = $('uptime');
  if (up) {
    const t0 = Date.now(), s0 = +up.dataset.start;
    const fmt = (s) => { const d = Math.floor(s / 86400), h = Math.floor(s / 3600) % 24, m = Math.floor(s / 60) % 60;
      return (d ? d + 'd ' : '') + (d || h ? h + 'h ' : '') + m + 'm ' + (s % 60) + 's'; };
    setInterval(() => { up.textContent = 'Uptime: ' + fmt(s0 + Math.floor((Date.now() - t0) / 1000)); }, 1000);
  }
})();
