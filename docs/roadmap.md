# Roadmap

[← Back to the README](../README.md)

How Quake ended up running inside an industrial automation server, one milestone at a time, and
what might come next. The README has the short version.

Statuses: **Done**, **In progress**, **Next**, **Planned**, **Idea**, **On hold**.

- [Milestones](#milestones)
- [M0 — Engine in the JVM](#m0--engine-in-the-jvm)
- [M1 — Streamed prototype](#m1--streamed-prototype)
- [M2 — Browser client](#m2--browser-client)
- [M3 — Games on the gateway](#m3--games-on-the-gateway)
- [M4 — Players and saves](#m4--players-and-saves)
- [M5 — Release 1.0.0](#m5--release-100)
- [M6 — Release 1.1.0](#m6--release-110)
- [M7 — Game events and the demo](#m7--game-events-and-the-demo)
- [Later](#later)
- [Decisions](#decisions)

---

## Milestones

| Milestone | Goal | Status |
|---|---|---|
| [M0 — Engine in the JVM](#m0--engine-in-the-jvm) | Get id's WinQuake running inside the JVM, fast enough to be worth the trouble | Done (2026-11-27) |
| [M1 — Streamed prototype](#m1--streamed-prototype) | The whole game on the gateway, frames streamed to the browser; the module around it | Done (2026-11-28) |
| [M2 — Browser client](#m2--browser-client) | Quake's own client in the browser, talking to a server on the gateway | Done (2026-11-30) |
| [M3 — Games on the gateway](#m3--games-on-the-gateway) | Single-player servers, matches, saves and reconnects | Done (2026-11-30) |
| [M4 — Players and saves](#m4--players-and-saves) | Anonymous or signed-in players, the Saves card, the family's pages | Done (2026-11-30) |
| [M5 — Release 1.0.0](#m5--release-100) | Version-tested, latency-checked, documented, packaged | Done (2026-12-01) |
| [M6 — Release 1.1.0](#m6--release-110) | Usage numbers and a connection log for the admin, and a full loadout for single player | Done (2026-12-02) |
| [M7 — Game events and the demo](#m7--game-events-and-the-demo) | Ignition and the game, both ways | In progress: the owner's play test |

---

## M0 — Engine in the JVM

id's WinQuake, compiled to a single WebAssembly module and run by Chicory, a pure-Java WebAssembly
runtime. No native code on the gateway.

| Deliverable | Status | Notes |
|---|---|---|
| Engine compiled to WebAssembly | Done | A headless platform layer and small patches to id's source ([Engine patches](building.md#engine-patches)) |
| Benchmark | Done | About 195 fps for one engine at 640x480 on Ignition's Java 17. The target was 35 ([Benchmark](building.md#benchmark)) |
| Many engines in one JVM | Done | Each engine is its own WebAssembly instance, so no class-loader tricks |

## M1 — Streamed prototype

The first take: the whole game on the gateway, its frames sent to the browser as JPEG. It played
well, and most of the module carried over to M2. The streaming didn't: it cost a core and 15 to 33
Mbit/s per player.

| Deliverable | Status | Notes |
|---|---|---|
| Module, packaging and signing | Done | 8.3 and 2027 builds, one shaded `gateway.jar` ([Build and package the module](building.md#build-and-package-the-module)) |
| Start page, Controls Help, test gateway scripts | Done | The family's layout in Quake's rust; Docker scripts for a throwaway gateway |
| Game data import, mission packs and mods | Done | `import-game-data` takes any install layout; the mission packs show up when their data is there |
| Access control and Admin Settings | Done | Master password set with a code from the gateway log, optional play password, game cap, idle timeout, optional logos |
| Multiplayer servers | Done | A dedicated server per match on the gateway's own network (`NetHub`); deathmatch and co-op |
| Frame streaming | Done | 56–126% of a core and 15–33 Mbit/s per player. Retired in M2 |

## M2 — Browser client

The big fork in the road. The gateway runs only Quake's servers, and the browser runs Quake's own
client, GLQuake on WebGL or the software renderer. They talk Quake's own network protocol over a
WebSocket. The gateway never draws a pixel.

| Deliverable | Status | Notes |
|---|---|---|
| Spike and go/no-go | Done | Every criterion met: about 1.5% of a core and 2 to 3 KB/s per player, in the level 2.5 s after opening the page with a fresh browser |
| Qwasm client, GLQuake and software | Done | Qwasm's WinQuake and GLQuake built with Emscripten; GLQuake draws through GL4ES ([Build the browser client](building.md#build-the-browser-client)) |
| The network bridge | Done | Each play page joins the gateway's network over its WebSocket and reaches only its own game's server |
| Play page | Done | The family's bar, paks kept in IndexedDB, settings kept in the browser, a hidden tab that keeps playing ([The play page](building.md#the-play-page)) |
| CD music | Done | The client picks the track; the page plays the gateway's OGG files |
| Streaming retired | Done | Its session, WebSocket, frame encoder and audio path are gone from the module |

## M3 — Games on the gateway

| Deliverable | Status | Notes |
|---|---|---|
| A server per single-player game | Done | Owned by the browser that started it; ends a minute after its page closes ([Games on the gateway](building.md#games-on-the-gateway)) |
| Saves on the gateway | Done | The game's own menus, F6/F9 and the console all save on the server |
| Reconnects keep the player | Done | A reload takes the player's place back at once, with their weapons and keys in single player |
| Matches | Done | Host from the start page; others join from the Matches list or a shared link. A vanished player's slot frees after a minute |
| Smoke, version and load tests | Done | Real games in headless Chrome, both renderers, and a deathmatch joined by its link |

## M4 — Players and saves

Mostly borrowed from the Quake II port, which is how a family of ports is supposed to work.

| Deliverable | Status | Notes |
|---|---|---|
| Anonymous and signed-in players | Done | Anonymous by default; sign in with a name and password to keep your saves and reach them from any browser. No passwords stored |
| Saves card | Done | A signed-in player's saves, newest first, to load or delete. Saves expire after the admin's Saves Kept days (7 by default) |
| Quick Save, tab titles, licenses page | Done | The family's play bar, "Ignition Quake" in the tab, every component's license at `/system/quake/licenses` |

## M5 — Release 1.0.0

The "make it actually shippable" milestone. The release is 1.0.0, on a fresh public history.

| Deliverable | Status | Notes |
|---|---|---|
| Docs and install guide | Done | [Install](install.md), [Building](building.md), [Deployment](deployment.md), [Architecture](architecture.md) |
| Release tooling | Done | `package-release` gathers the signed modules, a setup zip, a source zip with the upstream code, and checksums, and drafts the GitHub release ([Releases](building.md#releases)) |
| Version tests | Done | The signed modules passed on 8.3.0, 8.3.1, 8.3.10, 8.3.11-rc1 and 2027.2.0-beta2 (the README's compatibility table); Chrome, Edge and Firefox |
| Latency check | Done | Single player over +100, +200 and +500 ms and a lossy link, and a match beside a direct player: every link stays connected; under about 100 ms plays as on a LAN ([Resource Requirements](deployment.md#resource-requirements)) |
| Playtest fixes | Done | On a 240 Hz display: every mouse movement counts, the Player bar's Frame Rate (Up to 120, Up to 60, Display Rate), GLQuake's HUD at 2x, the play bar's frame rate and round trip; `scripts/lib/mouse-lag.js` measures it ([Mouse test](building.md#mouse-test)) |
| Start page as Quake II's | Done | Single Player's Level list with the level names, a later level with all weapons, full ammo and body armor, Continue My Game; Name in Matches; End for a match's host; the games' memory and traffic |

## M6 — Release 1.1.0

The first update. Mostly for the admin, who can now see whether anyone actually plays. Plus a
full loadout for single player, for those who do.

| Deliverable | Status | Notes |
|---|---|---|
| Metrics page and connection log | Done | Usage over time (counts only, two years in about a megabyte) and who connected when, kept 30 days or Off. See [Deployment](deployment.md#metrics-and-the-connection-log) |
| Behind a reverse proxy | Done | A trusted proxy's host is accepted, and nginx in front of the gateway is tested and documented ([Reverse proxies](deployment.md#reverse-proxies)) |
| Build every module at once | Done | `-Target all` builds the 8.3 and 2027 modules in one go, asking for the signing password once ([Build and package the module](building.md#build-and-package-the-module)) |
| GLQuake's colors as QuakeSpasm's | Done | id's GLQuake brightened every texture and capped the lighting, so the picture came out washed out. Now it's as dark and as bright as the software renderer, with QuakeSpasm's defaults ([Client patches](building.md#client-patches)) |
| Full loadout option | Done | "Start with Full Health, Armor and Weapons" on the Single Player card, off by default, for any level: every weapon, full ammo, red armor and 100 health as the chosen level begins, and again after dying there. Replaces the later-level kit that was on by default |
| Version tests | Done | The unsigned 1.1.0 build passes the smoke test on all five Ignition versions, 8.3.0 to 2027.2.0-beta2 |
| Signed modules and the release | Done | Played through, signed and out as `v1.1.0` |

## M7 — Game events and the demo

Ignition and the game, both ways. Not released yet.

| Deliverable | Status | Notes |
|---|---|---|
| Game events as tags | Done | Matches' kills, deaths, levels and frag limits in `[GameQuake]`, off by default, for a project's own alarms and scripts ([Deployment](deployment.md#game-events-as-tags)) |
| The demo build | Done | A separate module with a plant the game runs (walk and the Stride Pump runs, hold down the thunderbolt and the Lead Smelter overheats, die and it's Man Down), a Perspective dashboard, and buttons that reach back into the game ([Deployment](deployment.md#the-demo)). Kept local |
| A loop the player closes | Done | TIC-101: your shotgun holds the Lead Smelter in a band around a setpoint the audience can move, and a PID on a copy of the furnace keeps score. Quake has no reload, so running out of shells is the windup. Plenty of shells is the cure, as always |

---

## Later

| Item | Status | Notes |
|---|---|---|
| README screenshots | Planned | The start page and a few staged fights as a player sees them, picked by me, as for Quake II |
| Server-only engine | Planned | Optional: build the gateway's engine without its renderer, sound and input, for a faster compile and less memory per server |
| Mouse recapture hint | Idea | A "Click to capture the mouse" hint when the browser lets the mouse go, as Quake II's play page has |
| Sound in time with the picture | Idea | A shorter mix-ahead once the game runs, as the other route C ports do |
| GLQuake's model meshes kept | Idea | GLQuake meshes its models on every visit; keeping them in IndexedDB would save that |
| QuakeSpasm's protocol 666 | Idea | Bigger limits for modern maps |
| Build-time compilation of the engine | Idea | Chicory's Maven plugin; removes the compile at gateway start |
| Compiled against the 2027 SDK | Idea | The 2027 build passes on 2027.2.0-beta2 but is compiled against the 8.3 SDK |

---

## Decisions

The calls that shaped the project, newest last.

| Date | Decision |
|---|---|
| 2026-11-27 | Quake 1 first; Quake II or later only after Quake 1 works |
| 2026-11-27 | id's WinQuake compiled to WebAssembly, run by Chicory in the gateway JVM. No native code |
| 2026-11-27 | No per-session class loader: each engine is its own WebAssembly instance |
| 2026-11-27 | One shaded `gateway.jar`, ASM relocated, instead of separate dependency jars |
| 2026-11-28 | Multiplayer as Quake's own client-server, a dedicated server per match |
| 2026-11-30 | The browser runs Quake's own client and the gateway only the servers ("route C"), replacing frame streaming |
| 2026-11-30 | Single player runs a server per game on the gateway, not the whole game in the browser: one path for single player and matches, saves on the gateway, a reload rejoins |
| 2026-11-30 | GLQuake by default, the software renderer as the second choice |
| 2026-11-30 | Whole paks kept in IndexedDB; per-map packs only if first-load times call for them |
| 2026-11-30 | Players anonymous by default, or signed in with a name and password, as in Quake II |
| 2026-11-30 | The release is 1.0.0, on a fresh public history |
| 2026-12-02 | A Metrics page and a connection log for the admin only, as Quake II's: counts only in a private store with fixed retention; the log on by default with a notice, kept 30 days or Off, with trusted proxies for `X-Forwarded-For`, which the lockouts use too. The play page sends its frame rate over the game's WebSocket, and each game server counts its stalls |
| 2026-12-02 | Game events as tags: matches only, off by default, no names unless the admin says so, in a provider of the module's own. Deaths seen where the engine enters QuakeC, since the game's rules aren't ours to patch |
| 2026-12-02 | A demo build, separate from the release, on its own branch: a plant run by the game, real alarms, a Perspective dashboard, no disclaimers on its screens. Its match is co-op on E1M1, as Quake has no bots to fight in a deathmatch |
| 2026-12-02 | A full loadout option for single player in 1.1.0, off by default on every level, given again after dying on that level, never on a loaded save |
