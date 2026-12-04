# Quake for Ignition Perspective

Quake, running inside an Inductive Automation Ignition gateway. The game's servers live in the
gateway's JVM, and each player's browser runs Quake's own client: GLQuake on WebGL, or the original
software renderer.

On the gateway, id's own WinQuake C source is compiled to WebAssembly and run by
[Chicory](https://github.com/dylibso/chicory), a pure-Java WebAssembly runtime, so there's no
native code and every game is its own sealed-off engine. In the browser, the same id source (from
the [Qwasm](https://github.com/GMH-Code/Quake-WASM) browser port) is built with Emscripten. The two
talk Quake's own network protocol over a WebSocket, so the gateway sends each player a few
kilobytes a second, not video.

After getting [DOOM](https://github.com/DivCurl/ignition-doom) to run inside an Ignition Gateway, the
obvious next temptation was to see whether the gateway could follow id Software's own next step:
true 3D, a software renderer hand-tuned to the last cycle by John Carmack and Michael Abrash, and
real client-server multiplayer. It turns out it can. One WebAssembly compiler and a number of late
nights later, the same server that runs a plant's MES and SCADA can now host a Quake deathmatch on
DM1, which is either a triumph of industrial software or a strong argument for touching grass more
often. Again, here's to the id Software team of 1996, whose code still runs thirty years on, with
eleven small patches on the server and seven in the browser.

Provided as-is. Please read the [Disclaimer](#disclaimer) before installing.

---

## Contents

- [Features](#features) · [Roadmap](#roadmap) · [Quick Start](#quick-start) ·
  [Compatibility](#compatibility)
- [Documentation](#documentation): [Install](docs/install.md) · [Building](docs/building.md) ·
  [Deployment](docs/deployment.md) · [Architecture](docs/architecture.md) ·
  [Roadmap](docs/roadmap.md)
- [References](#references) · [Disclaimer](#disclaimer) · [License](#license) · [Credits](#credits)

---

## Features

- **Quake's own client, in your browser.** GLQuake on WebGL, drawn at the size of the page, or
  WinQuake's software renderer for the original look. Both come from id's source, with a handful of small
  patches.
- **Light on the gateway.** About 1.2 to 1.6% of a core and 2 to 3 KB/s per player. Each game is its own
  WebAssembly instance on its own thread, so if one falls over, it takes only itself down.
- **Quick to start.** The first visit downloads the game's paks (about 50 MB for Quake) and keeps
  them in the browser; on a LAN you're in the level in a couple of seconds.
- **Pick up where you left off.** A reload drops you back in, with your weapons and keys. A
  single-player game pauses while its tab is hidden.
- **Any level, fully armed if you like.** Start on any level, and tick Start with Full Health,
  Armor and Weapons for every weapon, full ammo and red armor as it begins.
- **Keyboard and mouse.** Quake's controls with WASD and mouse look. Fullscreen keeps Esc in the
  game (Chrome and Edge). There's a Controls Help page for the rest.
- **Sound and music.** Quake's own mixer in the browser, and the CD soundtrack from your copy.
- **The mission packs.** Scourge of Armagon and Dissolution of Eternity, if you have them.
- **Multiplayer.** Deathmatch and co-op. Host from the start page; friends join from the list or a
  shared link, and can come and go mid-game.
- **Your saves, kept on the gateway.** Play anonymously, or sign in with a name and password to keep
  your saves and reach them from any browser.
- **Admin controls.** A master password, an optional play password, a cap on games, an idle
  timeout for matches, and how long saves are kept. Up to three logos of your own on the start
  page, if you like.
- **Bring your own data.** You'll need Quake's original `id1` paks (the Steam release ships them
  alongside the re-release). `scripts/import-game-data` puts them where they go. No game data is
  included.

## Roadmap

The browser client, the games on the gateway and signed-in players are done and came out as
1.0.0. 1.1.0 adds a Metrics page and a connection log for the admin. Next up, game events as
Ignition tags, and a demo build where the game runs a make-believe plant. What's left is a list of
ideas, and screenshots for this README. Details in [docs/roadmap.md](docs/roadmap.md).

---

## Quick Start

Installing a release download? Follow [docs/install.md](docs/install.md). To build from source:

1. **Get the toolchain** (wasi-sdk, Emscripten, and the Quake, Qwasm and GL4ES sources into
   `vendor/`): `scripts/get-toolchain.sh`. See [Get the toolchain](docs/building.md#get-the-toolchain).
2. **Install the Ignition SDK jars** into your local Maven repository, once. See
   [Ignition SDK](docs/building.md#ignition-sdk-one-time-setup).
3. **Import your game data**: `scripts\import-game-data.ps1` (or `.sh`) with your Quake folder. See
   [Game data](docs/building.md#game-data).
4. **Build**: `scripts/build-engine.sh`, `scripts/build-gl4es.sh` (once), `scripts/build-client.sh`,
   `mvn clean package` in `ignition-module/`, then the packaging script. See
   [Build and package the module](docs/building.md#build-and-package-the-module).
5. **Install and play**: install the `.modl` (the `-ign2027` one for Ignition 2027), copy
   `assets/quake-data/` to `<gateway>/user-lib/quake/`, and open
   `http://<gateway>:8088/system/quake`. See
   [Install on a gateway](docs/deployment.md#install-on-a-gateway).

Rather not touch a real gateway? `scripts/setup-ignition-container.sh` builds a throwaway one in
Docker with the module and your data. See [Testing in Docker](docs/deployment.md#testing-in-docker).

On Windows, the build scripts run in Git Bash (it comes with Git for Windows); the rest have
PowerShell versions.

---

## Compatibility


### Ignition versions

`scripts/test-ignition-versions` installs the module on each version in Docker, plays a
single-player game in headless Chrome with each renderer, and hosts and joins a deathmatch (see
[Testing Ignition versions](docs/deployment.md#testing-ignition-versions)):

| Gateway | Status | Notes |
|---|---|---|
| Ignition 8.3.0 gateway (Docker, Linux, Java 17.0.16) | Tested | Single player with each renderer, a deathmatch joined by link |
| Ignition 8.3.1 gateway (Docker, Linux, Java 17.0.16) | Tested | The development gateway: also the load and latency tests |
| Ignition 8.3.10 gateway (Docker, Linux, Java 17.0.20.1) | Tested | Single player with each renderer, a deathmatch joined by link |
| Ignition 8.3.11-rc1 gateway (Docker, Linux, Java 17.0.21.0.3) | Tested | Single player with each renderer, a deathmatch joined by link |
| Ignition 2027.2.0-beta2 gateway (Docker, Linux, Java 25.0.4.1) | Tested | `-ign2027` build. Single player with each renderer, a deathmatch joined by link |

### Browsers

| Browser | Status | Notes |
|---|---|---|
| Chrome (Windows) | Tested | Headless (the smoke, load and latency tests), GLQuake on SwiftShader and the software renderer; Fullscreen locks the keyboard so Esc and shortcuts reach the game |
| Edge (Windows) | Tested | Headless (the smoke test), as Chrome |
| Firefox (Windows) | Tested | Headless: GLQuake on the GPU and the software renderer, single player and a deathmatch joined by link. No keyboard lock: Esc always leaves full screen |
| Safari | Untested | |

GLQuake needs WebGL; the software renderer doesn't.

**Windows HDR displays:** with HDR on, Windows shows browser content with brighter dark tones, so
the game looks washed out. Turn HDR off while playing (Win+Alt+B), or install a
[profile](https://github.com/ledoge/win11hdr-srgb-to-gamma2.2-icm) that keeps the usual gamma 2.2 for SDR content.

### Game data

| Data | Status | Notes |
|---|---|---|
| Quake 1.06 registered (`id1/pak0.pak` + `pak1.pak`) | Tested | MD5s in [Game data](docs/building.md#game-data) |
| Quake 1.06 shareware (`id1/pak0.pak` only) | Expected to work | Same `pak0.pak` as the registered release |
| Mission packs (`hipnotic`, `rogue`) | Tested | Chosen on the start page when their `pak0.pak` is present |
| 2021 re-release (`rerelease/` folder) | Not supported | Newer data format that WinQuake can't load. Use the original `id1` paks that ship alongside it. Its `music/` folders do work for CD music |

---

## Documentation

| Document | What's in it |
|---|---|
| [Install](docs/install.md) | Installing a release download |
| [Deployment](docs/deployment.md) | Running it on a gateway: playing, settings, URLs, access, resources, testing |
| [Building](docs/building.md) | Building from source, and how the pieces work inside |
| [Architecture](docs/architecture.md) | How the game splits between the gateway and the browser |
| [Roadmap](docs/roadmap.md) | What's done, what's next |

---

## References

- [id Software Quake source](https://github.com/id-Software/Quake): the WinQuake engine (GPL)
- [Qwasm (Quake-WASM)](https://github.com/GMH-Code/Quake-WASM): WinQuake and GLQuake in the browser (GPL)
- [GL4ES](https://github.com/ptitSeb/gl4es): OpenGL on OpenGL ES, for GLQuake on WebGL (MIT)
- [Chicory](https://github.com/dylibso/chicory): pure-Java WebAssembly runtime
- [Emscripten](https://emscripten.org): the browser client's compiler
- [wasi-sdk](https://github.com/WebAssembly/wasi-sdk): the clang toolchain for the gateway's engine
- [QuakeSpasm](https://sourceforge.net/projects/quakespasm/): reference for source-port conventions
- [Ignition SDK documentation](https://www.sdk-docs.inductiveautomation.com/)

---

## Disclaimer

Ignition Quake is a hobby project, provided "as is", without warranty of any kind, as set out in
sections 15 and 16 of the GNU GPL. Its game servers run inside the gateway's own Java process and
share its CPU and memory with everything else the gateway does. Install and use it at your own
risk, and not on a gateway that runs production processes or safety systems. The author is not
liable for downtime, data loss or any other damage arising from its use.

---

## License

GNU General Public License v3 or later. See [LICENSE](LICENSE) for the full text.

This project builds on the [Quake source code](https://github.com/id-Software/Quake) by id Software
and on [Qwasm](https://github.com/GMH-Code/Quake-WASM) (both GPL v2 or later). The browser client
also includes GL4ES (MIT), Emscripten's runtime and musl (MIT or University of Illinois/NCSA) and
SDL 2 (zlib). The gateway's engine includes wasi-libc, and runs on Chicory and ASM. Quake's game
data is not covered by the GPL and is not included: users supply their own copy. The start page
emblem (`quake-emblem.jpg`) is a crop of id Software's Quake key art, not covered by the GPL. The
module carries the license of every component it includes, shown at `/system/quake/licenses`. See
[CREDITS.md](CREDITS.md) for full attribution.

This project is not affiliated with or endorsed by Inductive Automation or id Software.
"Ignition" is a trademark of Inductive Automation, Inc. "Quake" is a trademark of id Software LLC.

## Credits

See [CREDITS.md](CREDITS.md) for full third-party licenses and attribution.

**Development**: Mike Dillmann ([DivCurl](https://github.com/DivCurl))
