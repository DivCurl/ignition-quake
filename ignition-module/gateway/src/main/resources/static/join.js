/*
 * Ignition Quake match link (/system/quake/join?match=ID): asks for the player's name (the one this
 * browser last used is filled in), then joins the match and turns into the game, with this
 * browser's renderer. Asks for the play password first when the gateway has one.
 *
 * Copyright (C) 2026 Mike Dillmann (DivCurl). GNU GPL v3 or later.
 */
(function () {
  'use strict';

  var cfg = window.QUAKE_JOIN;
  var $ = function (id) { return document.getElementById(id); };
  var NAME = /^[A-Za-z0-9 _.-]{1,15}$/;   // as the gateway allows

  var nameInput = $('joinName');   // none for a signed-in player: they play under their own
  if (nameInput) {
    try { nameInput.value = localStorage.getItem('quakePlayer') || ''; } catch (x) { /* private mode */ }
    setTimeout(function () { nameInput.focus(); nameInput.select(); }, 50);
  }

  function busy(on, text) {
    $('joinBtn').disabled = on;
    if (nameInput) nameInput.disabled = on;
    $('joinStatus').textContent = text || '';
  }

  async function join() {
    var name = nameInput ? nameInput.value.trim().replace(/\s+/g, ' ') : '';
    $('joinErr').textContent = '';
    if (nameInput && !NAME.test(name)) {
      $('joinErr').textContent = name ? 'Names are up to 15 letters, digits, spaces, dots, dashes or underscores.' : 'Enter a name to join.';
      nameInput.focus();
      return;
    }
    if (nameInput) {
      try { localStorage.setItem('quakePlayer', name); } catch (x) { /* private mode */ }
    }
    busy(true, 'Joining...');
    var body = new URLSearchParams({ match: cfg.match, name: name });
    try {
      var r = await fetch('/system/quake/join', { method: 'POST', body: body });
      var j = await r.json();
      if (j.game) {   // this page becomes the game
        location.replace('/system/quake/play?game=' + j.game);
        return;
      }
      if (j.needPassword) { busy(false); askPassword(); return; }
      busy(false);
      $('joinErr').textContent = j.error || 'Could not join the match';
    } catch (x) {
      busy(false);
      $('joinErr').textContent = 'Could not join the match: ' + x;
    }
  }

  $('joinForm').addEventListener('submit', function (e) { e.preventDefault(); join(); });

  // Play password: entering it sets a cookie, then the join goes ahead
  var dialog = $('playDialog'), pw = $('playPw'), msg = $('playMsg');

  function askPassword() {
    msg.textContent = '';
    pw.value = '';
    dialog.classList.add('visible');
    setTimeout(function () { pw.focus(); }, 50);
  }

  async function submitPassword() {
    msg.textContent = '';
    var r = await fetch('/system/quake/auth', { method: 'POST', body: new URLSearchParams({ password: pw.value }) });
    var j = await r.json().catch(function () { return {}; });
    if (r.ok) { dialog.classList.remove('visible'); join(); return; }
    msg.textContent = j.error || 'Could not check the password';
    pw.select();
  }

  $('playOk').addEventListener('click', submitPassword);
  pw.addEventListener('keydown', function (e) { if (e.key === 'Enter') submitPassword(); });
})();
