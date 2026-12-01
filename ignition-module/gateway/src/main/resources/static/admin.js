/*
 * Ignition Quake start page: Admin Settings.
 * First-visit setup of the master password (with the setup code from the gateway log), login,
 * and the settings dialog (play password, game limits, master password). Talks to
 * /system/quake/admin/*. (Ending games and matches is start.js's: the admin's End goes to /end.)
 *
 * Copyright (C) 2026 Mike Dillmann (DivCurl). GNU GPL v3 or later.
 */
(function () {
  'use strict';

  var API = '/system/quake/admin/';
  var state = null;
  var changed = false;   // reload the page when the dialog closes, so it shows the new settings

  function $(id) { return document.getElementById(id); }

  function post(action, params) {
    return fetch(API + action, { method: 'POST', body: new URLSearchParams(params || {}) })
      .then(function (r) {
        return r.json().catch(function () { return {}; }).then(function (j) {
          if (!r.ok) throw new Error(j.error || ('Request failed (' + r.status + ')'));
          return j;
        });
      });
  }

  function loadState() {
    return fetch(API + 'state').then(function (r) {
      if (!r.ok) throw new Error('Admin state unavailable (' + r.status + ')');
      return r.json();
    }).then(function (s) { state = s; return s; });
  }

  // ── building blocks ──────────────────────────────────────────────────────────
  function el(tag, attrs, children) {
    var e = document.createElement(tag);
    Object.keys(attrs || {}).forEach(function (k) {
      if (k === 'text') e.textContent = attrs[k];
      else if (k === 'onclick') e.addEventListener('click', attrs[k]);
      else e.setAttribute(k, attrs[k]);
    });
    (children || []).forEach(function (c) { if (c) e.appendChild(c); });
    return e;
  }

  function input(id, type, attrs) {
    var a = { id: id, type: type || 'text', autocomplete: 'off', spellcheck: 'false' };
    Object.keys(attrs || {}).forEach(function (k) { a[k] = attrs[k]; });
    return el('input', a);
  }

  function field(label, control, hint) {
    return el('div', { 'class': 'd-field' }, [
      el('label', { text: label }), control,
      hint ? el('div', { 'class': 'd-hint', text: hint }) : null
    ]);
  }

  function msg(id) { return el('div', { id: id, 'class': 'd-msg' }); }

  function say(id, text, ok) {
    var m = $(id);
    if (!m) return;
    m.textContent = text || '';
    m.className = 'd-msg' + (ok ? ' ok' : '');
  }

  function show(content) {
    var box = $('adminBox');
    box.innerHTML = '';
    box.appendChild(content);
    $('adminDialog').classList.add('visible');
    var first = box.querySelector('input:not([type=checkbox])');
    if (first) setTimeout(function () { first.focus(); }, 50);
  }

  function close() {
    $('adminDialog').classList.remove('visible');
    if (changed) location.reload();
  }

  function onEnter(ids, fn) {
    ids.forEach(function (id) {
      var i = $(id);
      if (i) i.addEventListener('keydown', function (e) { if (e.key === 'Enter') fn(); });
    });
  }

  // ── setting the master password (first visit, or forgotten) ─────────────────
  function openSetup(reset) {
    show(el('div', {}, [
      el('div', { 'class': 'd-title', text: reset ? 'Reset Master Password' : 'Welcome to Ignition Quake' }),
      el('p', { 'class': 'd-text', text: reset
        ? 'Enter the setup code from the gateway log and choose a new master password.'
        : 'Choose a master password to finish setting up. It opens Admin Settings, where you can require a password to play (off by default), set game limits and end running games.' }),
      field('Setup Code', input('aCode', 'text', { placeholder: 'XXXX-XXXX-XXXX' }),
        'Printed in the gateway log at every start: search for "setup code". In Docker: docker logs <container> | grep "setup code"'),
      field('New Master Password', input('aPw', 'password', { placeholder: 'At least 8 characters' })),
      field('Confirm Password', input('aPw2', 'password')),
      msg('aMsg'),
      el('div', { 'class': 'd-actions' }, [
        el('button', { 'class': 'btn', text: 'Set Password', onclick: submitSetup }),
        el('button', { 'class': 'd-link', text: reset ? 'Cancel' : 'Not Now', onclick: function () {
          try { sessionStorage.setItem('quakeSetupLater', '1'); } catch (x) { }
          close();
        } })
      ])
    ]));
    onEnter(['aCode', 'aPw', 'aPw2'], submitSetup);
  }

  function submitSetup() {
    if ($('aPw').value !== $('aPw2').value) { say('aMsg', 'The passwords do not match.'); return; }
    say('aMsg', 'Saving...', true);
    post('setup', { code: $('aCode').value, password: $('aPw').value })
      .then(function (j) { changed = true; return loadState().then(function () { openSettings(j.warning); }); })
      .catch(function (e) { say('aMsg', e.message); });
  }

  // ── login ────────────────────────────────────────────────────────────────────
  function openLogin() {
    show(el('div', {}, [
      el('div', { 'class': 'd-title', text: 'Admin Settings' }),
      el('p', { 'class': 'd-text', text: 'Enter the master password.' }),
      input('aLogin', 'password', { placeholder: 'Master password' }),
      msg('aMsg'),
      el('div', { 'class': 'd-actions' }, [
        el('button', { 'class': 'btn', text: 'Log In', onclick: submitLogin }),
        el('button', { 'class': 'd-link', text: 'Cancel', onclick: close })
      ]),
      el('button', { 'class': 'd-link block', text: 'Forgot it? Reset with the setup code', onclick: function () { openSetup(true); } })
    ]));
    onEnter(['aLogin'], submitLogin);
  }

  function submitLogin() {
    say('aMsg', 'Checking...', true);
    post('login', { password: $('aLogin').value })
      .then(function () { changed = true; return loadState().then(function () { openSettings(); }); })
      .catch(function (e) { say('aMsg', e.message); $('aLogin').select(); });
  }

  // ── the settings dialog ──────────────────────────────────────────────────────
  function openSettings(warning) {
    if (!state || state.setupRequired) { openSetup(false); return; }
    if (!state.admin) { openLogin(); return; }
    var s = state;

    var req = el('input', { type: 'checkbox', id: 'sReq' });
    req.checked = !!s.playRequired;
    var pw = input('sPlayPw', 'text', { placeholder: 'No password set' });
    pw.value = s.playPassword || '';

    show(el('div', {}, [
      el('div', { 'class': 'd-title', text: 'Admin Settings' }),
      !s.persistent ? el('div', { 'class': 'd-msg', text: 'Settings could not be saved on the gateway; changes last until the next restart.' }) : null,

      el('div', { 'class': 'd-section', text: 'Play Password' }),
      el('label', { 'class': 'check', style: 'margin: 0 0 10px 0' }, [req, document.createTextNode(' Require a password to play')]),
      el('div', { 'class': 'd-row' }, [
        pw,
        el('button', { 'class': 'd-small-btn', text: 'Generate', onclick: function () {
          post('generate').then(function (j) { $('sPlayPw').value = j.password; say('sMsg', 'New password generated. Click Save Changes to use it.', true); })
            .catch(function (e) { say('sMsg', e.message); });
        } }),
        el('button', { 'class': 'd-small-btn', text: 'Copy', onclick: function () { copy($('sPlayPw').value, 'sMsg'); } })
      ]),
      el('div', { 'class': 'd-hint', text: 'Needed to start or open a game (case, spaces and dashes are ignored). A new password asks every browser for it again; games already running keep going.' }),

      el('div', { 'class': 'd-section', text: 'Games' }),
      el('div', { 'class': 'fields' }, [
        field('Max Games', input('sMax', 'number', { min: '1', max: '64', value: String(s.maxGames) }),
          'Single-player games running at once, across all players.'),
        field('Idle Timeout (Minutes)', input('sIdle', 'number', { min: '1', max: '240', value: String(s.idleMinutes) }),
          'A match with no players for this long is ended.'),
        field('Saves Kept (Days)', input('sKept', 'number', { min: '0', max: '3650', value: String(s.savesKeptDays) }),
          'A signed-in player\'s saves are deleted this long after they last played; 0 keeps them.')
      ]),

      msg('sMsg'),
      el('div', { 'class': 'd-actions' }, [
        el('button', { 'class': 'btn', text: 'Save Changes', onclick: save })
      ]),

      el('div', { 'class': 'd-section', text: 'Master Password' }),
      el('div', { id: 'sMaster' }, [
        el('button', { 'class': 'd-small-btn', text: 'Change Master Password', onclick: showChangeMaster })
      ]),

      el('div', { 'class': 'd-footer' }, [
        el('button', { 'class': 'd-link', text: 'Log Out', onclick: logout }),
        el('button', { 'class': 'd-link', text: 'Close', onclick: close })
      ])
    ]));
    if (warning) say('sMsg', warning);
  }

  function save() {
    var required = $('sReq').checked;
    say('sMsg', 'Saving...', true);
    post('settings', {
      playRequired: required, playPassword: $('sPlayPw').value.trim(),
      maxGames: $('sMax').value, idleMinutes: $('sIdle').value, savesKeptDays: $('sKept').value
    }).then(function (j) {
      changed = true;
      return loadState().then(function () {
        say('sMsg', j.warning || (required ? 'Saved. Players now need the play password.' : 'Saved. No password is needed to play.'), !j.warning);
      });
    }).catch(function (e) { say('sMsg', e.message); });
  }

  function showChangeMaster() {
    var area = $('sMaster');
    area.innerHTML = '';
    area.appendChild(el('div', {}, [
      field('Current Password', input('mCur', 'password')),
      field('New Password', input('mNew', 'password', { placeholder: 'At least 8 characters' })),
      field('Confirm New Password', input('mNew2', 'password')),
      msg('mMsg'),
      el('button', { 'class': 'd-small-btn', text: 'Update Master Password', onclick: function () {
        if ($('mNew').value !== $('mNew2').value) { say('mMsg', 'The passwords do not match.'); return; }
        post('password', { current: $('mCur').value, password: $('mNew').value })
          .then(function (j) { say('mMsg', j.warning || 'Master password changed.', !j.warning); })
          .catch(function (e) { say('mMsg', e.message); });
      } })
    ]));
    $('mCur').focus();
  }

  function logout() {
    post('logout').finally(function () { changed = true; close(); });
  }

  function copy(text, msgId) {
    if (!text) return;
    var done = function () { say(msgId, 'Copied.', true); };
    if (navigator.clipboard && window.isSecureContext) {
      navigator.clipboard.writeText(text).then(done).catch(function () { copyFallback(text); done(); });
    } else { copyFallback(text); done(); }
  }

  function copyFallback(text) {   // the clipboard API needs HTTPS; plain-HTTP gateways land here
    var t = el('textarea', {});
    t.value = text;
    document.body.appendChild(t);
    t.select();
    try { document.execCommand('copy'); } catch (x) { /* nothing more to try */ }
    document.body.removeChild(t);
  }

  window.openAdminSettings = function () {
    loadState().then(function () { openSettings(); }).catch(function () { openLogin(); });
  };

  loadState().then(function (s) {
    var later = false;
    try { later = sessionStorage.getItem('quakeSetupLater') === '1'; } catch (x) { }
    // First-visit setup is for whoever runs the gateway, not a player following a match link
    var fromMatchLink = /[?&]match=/.test(location.search);
    if (s.setupRequired && !later && !fromMatchLink) openSetup(false);
    else if (/[?&]settings=1/.test(location.search)) openSettings();
  }).catch(function (e) { console.warn(e.message); });
})();
