// Copyright (C) 2026 Mike Dillmann (DivCurl)
// GNU General Public License v3 or later; see LICENSE.
//
// The full loadout's headless test on a test gateway: node quake-test.mjs [base URL] [shots dir]
// Starts games from the start page (its checkbox, Level and Start Game), then on the play page
// counts the give commands the page sends (Module.ccall('qk_cmd') hooked) and reads the player's
// items (qk_items: IT_* bits). Kills the player (kill: a restart in single player), saves and loads.
import { launch, sleep } from './cdp.mjs';

const BASE = process.argv[2] || 'http://127.0.0.1:18115';
const SHOTS = process.argv[3] || '.';
const PORTS = [9260, 9269];
const ALL_WEAPONS = 127, AXE = 4096, RED_ARMOR = 32768;
let failures = 0;
const check = (ok, what) => { console.log((ok ? 'PASS ' : 'FAIL ') + what); if (!ok) failures++; };

const HOOK = `window.open = () => null;
window.__cmds = window.__cmds || [];
(function hook() {
  const M = window.Module;
  if (M && M.ccall && !M.ccall.__hooked) {
    const o = M.ccall;
    M.ccall = function (n, r, t, a) { if (n === 'qk_cmd') window.__cmds.push(a[0]); return o.apply(this, arguments); };
    M.ccall.__hooked = true;
  }
  setTimeout(hook, 20);
})();`;

const gives = (p) => p.eval("window.__cmds.filter((c) => c.includes('give 2')).length");
const items = (p) => p.eval("Module.ccall('qk_map','string',[],[]) ? Module.ccall('qk_items','number',[],[]) : -1");
const mapIs = (map) => `Module.ccall && Module.ccall('qk_map','string',[],[]) === 'maps/${map}.bsp'`;
const send = (p, text) => p.eval(`Module.ccall('qk_cmd', null, ['string'], [${JSON.stringify(text)}])`);
const full = (it) => (it & ALL_WEAPONS) === ALL_WEAPONS && (it & RED_ARMOR) !== 0;
const shotgunOnly = (it) => (it & ALL_WEAPONS) === 1 && (it & RED_ARMOR) === 0;

async function start(map, loadout, name) {
  const p = await launch({ ports: PORTS });
  await p.init(HOOK);
  await p.goto(BASE + '/system/quake');
  await p.waitFor("document.getElementById('loadout') && document.getElementById('spMap').options.length > 1", 15000, 'start page');
  check(await p.eval("document.getElementById('loadout').checked") === false, name + ': the option is off on a new browser');
  if (loadout) await p.eval("document.getElementById('loadout').click()");
  check(await p.eval("localStorage.getItem('quake.loadout')") === (loadout ? '1' : null), name + ': remembered under quake.loadout');
  await p.eval(`(() => { const s = document.getElementById('spMap'); s.value = ${JSON.stringify(map)}; s.dispatchEvent(new Event('change')); })()`);
  await p.eval("document.getElementById('spStart').click()");
  await p.waitFor("location.pathname.endsWith('/play')", 15000, 'the play page');
  check(await p.eval('window.QUAKE_GAME.loadout') === (loadout ? map : null), name + ': the play page has loadout ' + (loadout ? map : 'null'));
  await p.waitFor(mapIs(map), 90000, 'in ' + map);
  await sleep(2500);
  return p;
}

async function restartByDying(p, map) {
  const before = await p.eval("window.__cmds.length");
  await send(p, 'kill\n');   // single player: respawn() restarts the level at once
  await p.waitFor(`!(${mapIs(map)})`, 10000, 'the restart');
  await p.waitFor(mapIs(map), 30000, 'back in ' + map);
  await sleep(2500);
  return before;
}

async function main() {
  // The first level (start), off then on
  let p = await start('start', false, 'start/off');
  check(await gives(p) === 0, 'start/off: no give commands');
  check(shotgunOnly(await items(p)), 'start/off: shotgun alone (items ' + await items(p) + ')');
  await p.shot(SHOTS + '/quake-start-off.png');
  await p.close();

  p = await start('start', true, 'start/on');
  check(await gives(p) === 1, 'start/on: the loadout given once');
  check(full(await items(p)), 'start/on: every weapon and red armor (items ' + await items(p) + ')');
  await p.shot(SHOTS + '/quake-start-on.png');
  // Remembered: a reload of the start page shows it ticked
  await p.goto(BASE + '/system/quake');
  await p.waitFor("document.getElementById('loadout')", 15000, 'start page again');
  check(await p.eval("document.getElementById('loadout').checked") === true, 'start/on: still ticked on the next visit');
  await p.close();

  // A later level (e1m3), off: nothing, and nothing after dying
  p = await start('e1m3', false, 'e1m3/off');
  check(await gives(p) === 0 && shotgunOnly(await items(p)), 'e1m3/off: shotgun alone, no gives (items ' + await items(p) + ')');
  await restartByDying(p, 'e1m3');
  check(await gives(p) === 0 && shotgunOnly(await items(p)), 'e1m3/off: after dying, shotgun alone (items ' + await items(p) + ')');
  await p.close();

  // A later level, on: given, again after dying, not on a loaded save, again after dying after it
  p = await start('e1m3', true, 'e1m3/on');
  check(await gives(p) === 1 && full(await items(p)), 'e1m3/on: given as the level begins (items ' + await items(p) + ')');
  await p.shot(SHOTS + '/quake-e1m3-on.png');
  // A reload rejoins the game: not a level beginning (the new page's count starts at 0)
  await p.goto(await p.eval('location.href'));
  await p.waitFor(mapIs('e1m3'), 60000, 'back in e1m3 after a reload');
  await sleep(2500);
  check(await gives(p) === 0 && full(await items(p)), 'e1m3/on: not given again on a reload (gives ' + await gives(p) + ', items ' + await items(p) + ')');
  await restartByDying(p, 'e1m3');
  check(await gives(p) === 1 && full(await items(p)), 'e1m3/on: given again after dying (gives ' + await gives(p) + ', items ' + await items(p) + ')');
  await send(p, 'save lt1\n');
  await sleep(2000);
  await send(p, 'load lt1\n');
  await p.waitFor(`!(${mapIs('e1m3')})`, 10000, 'the load');
  await p.waitFor(mapIs('e1m3'), 30000, 'back in e1m3 from the save');
  await sleep(3000);
  check(await gives(p) === 1, 'e1m3/on: not given on loading a save (gives ' + await gives(p) + ')');
  check(full(await items(p)), 'e1m3/on: the save kept what the player had (items ' + await items(p) + ')');
  await restartByDying(p, 'e1m3');
  check(await gives(p) === 2 && full(await items(p)), 'e1m3/on: given again after dying after the load (gives ' + await gives(p) + ')');
  await p.shot(SHOTS + '/quake-e1m3-on-after-load-death.png');
  await p.close();

  console.log(failures ? failures + ' FAILED' : 'all passed');
  process.exit(failures ? 1 : 0);
}
main().catch((e) => { console.error(e); process.exit(2); });
