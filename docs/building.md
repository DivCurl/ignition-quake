# Building Ignition Quake

[← Back to the README](../README.md)

How to build the engine (the game's servers, run in the gateway JVM), the browser client and the
Ignition module, package and sign it, make a release, and test and benchmark it.

- [Prerequisites](#prerequisites)
- [Get the toolchain](#get-the-toolchain)
- [Build the engine](#build-the-engine)
- [Build the browser client](#build-the-browser-client)
- [The play page](#the-play-page)
- [Ignition SDK (one-time setup)](#ignition-sdk-one-time-setup)
- [Game data](#game-data)
- [Build and package the module](#build-and-package-the-module)
- [Releases](#releases)
- [The demo build](#the-demo-build)
- [Games on the gateway](#games-on-the-gateway)
- [Browser tests](#browser-tests)
- [Network latency](#network-latency)
- [Benchmark](#benchmark)
- [Engine patches](#engine-patches)
- [Platform layer](#platform-layer)
- [Client patches](#client-patches)

---

## Prerequisites

- Java 11+ and Maven 3.8+ *(the code compiles to Java 11 bytecode; Ignition brings its own
  runtime: Java 17 for 8.3)*
- bash, `curl`, `tar`, `git` and `patch`. On Windows, Git Bash has all of them
- Docker, for the Ignition SDK jars and the test gateway; `zip` to package the module on Linux or
  Mac (Windows packages with PowerShell)
- About 3 GB of disk for the toolchains (wasi-sdk alone is 1.5 GB)
- A copy of Quake's game data (see [Game data](#game-data))
- Optional: Google Chrome (or Edge) and Firefox, for the headless browser tests
  (`scripts/lib/BrowserCheck.java`, `FirefoxCheck.java`)

---

## Get the toolchain

Run once:

```bash
scripts/get-toolchain.sh
```

Downloads into `vendor/` (gitignored):

| What | Version | Source |
|---|---|---|
| wasi-sdk (clang for WebAssembly/WASI): the gateway's engine | 34 (clang 23.1.0-rc3); about 600 MB download | [WebAssembly/wasi-sdk](https://github.com/WebAssembly/wasi-sdk/releases/tag/wasi-sdk-34) |
| Emscripten SDK: the browser client | 7.0.1; about 700 MB download | [emscripten-core/emsdk](https://github.com/emscripten-core/emsdk) |
| id Software's Quake source (GPL) | commit `bf4ac424ce754894ac8f1dae6a3981954bc9852d` | [id-Software/Quake](https://github.com/id-Software/Quake) |
| Qwasm, WinQuake and GLQuake for the browser (GPL) | commit `f56b5e71e4be8effede29bae1785a5306dcc0249` | [GMH-Code/Quake-WASM](https://github.com/GMH-Code/Quake-WASM) |
| GL4ES, OpenGL on OpenGL ES (MIT) | commit `8b1a3da5d2331d0f88b70be25963182d46eed857` | [ptitSeb/gl4es](https://github.com/ptitSeb/gl4es) |

The script picks the wasi-sdk build for the current OS and CPU, and skips anything already
present. Chicory comes from Maven Central during the Maven build.

---

## Build the engine

```bash
scripts/build-engine.sh          # engine/build/quake.wasm (Git Bash on Windows)
```

`build-engine.sh` copies id's WinQuake source from `vendor/` to `engine/build/src/` (with LF line
endings), applies [the patches](#engine-patches), and compiles it with the headless platform layer
in `engine/` into `engine/build/quake.wasm` (about 820 KB). The file list is the software build
from id's `Makefile.linuxi386`, with headless video, input, sound and CD drivers and the gateway
network driver (`net_headless.c`) in place of id's own. Flags: `-O2 -std=gnu89
-fno-strict-aliasing -fwrapv`, plus clang's setjmp/longjmp support (`-mllvm -wasm-enable-sjlj
-mllvm -wasm-use-legacy-eh=false`, `-lsetjmp`). Set `OPT` to change the optimization flags
(default `-O2`).

On the gateway the engine runs only as a dedicated server, but the module is still the whole
engine: client, server, QuakeC, software renderer and the headless drivers. `QuakeBenchmark` uses
the renderer. A server-only build is on the [roadmap](roadmap.md).

Maven packages `quake.wasm` into `headless-renderer`'s jar (see
[Build and package the module](#build-and-package-the-module)).

---

## Build the browser client

```bash
scripts/build-gl4es.sh           # vendor/gl4es-build/ (once; Git Bash on Windows)
scripts/build-client.sh          # client/build/web/ (both builds; or: soft, gl)
```

The browser runs Quake's own client: Qwasm, which is id's WinQuake tree with an SDL 2 layer
(`sys_sdl.c`, `vid_sdl.c`, `snd_sdl.c`, `cd_sdl.c`) for Emscripten. The game's server runs on the
gateway (the engine above), and the two talk Quake's network protocol over one WebSocket.

**GL4ES.** GLQuake draws with OpenGL 1.x. GL4ES turns that into OpenGL ES 2, which the browser
offers as WebGL. `build-gl4es.sh` compiles it with `emcc` as a static library
(`vendor/gl4es-build/lib/libGL.a`), with the settings of GL4ES's documented Emscripten build
(`NOX11`, `NOEGL`, `NO_GBM`, `STATICLIB`, `DEFAULT_ES=2`) and the source list from its own
`src/CMakeLists.txt`, plus `glx/hardext.c`. No CMake needed.

**The client.** `build-client.sh` copies Qwasm's source from `vendor/` to `client/build/src/` (LF
line endings), applies the engine's patch 06 and [the client patches](#client-patches), and adds
the gateway's network driver (`engine/net_headless.c`, whose Emscripten branch talks to
`client/web/qnet.js`) and the client's own files (`client/page.c`, `client/cd_web.c`). It compiles
id's code and Qwasm's SDL layer once per build and links two builds into `client/build/web/`:

| Build | Renderer | Files |
|---|---|---|
| `quake-gl` | GLQuake through GL4ES on WebGL (the default) | `quake-gl.js`, `quake-gl.wasm` (1.26 MB) |
| `quake-soft` | WinQuake's software renderer, drawn into the canvas | `quake-soft.js`, `quake-soft.wasm` (1.04 MB) |

Without GL4ES built, only the software build is made. Options and flags:

- `OPT` changes the optimization flags (default `-O3`, plus `-ffast-math`). `LDEXTRA` adds link
  flags (`-sASSERTIONS` for debugging).
- id's 1996 C relies on implicit declarations, which newer clang makes errors, so the build passes
  `-Wno-implicit-function-declaration`, `-Wno-int-conversion` and
  `-Wno-incompatible-pointer-types`.
- Link: SDL 2 (`-sUSE_SDL=2`), a 64 MB starting heap that can grow, a 2 MB stack, IndexedDB file
  storage (`-lidbfs.js`), and `-sEXIT_RUNTIME` so a quit from the menu ends the page's game.
- **Asyncify only on the connect path.** The page has one thread, and id's connect code waits for
  the server's reply in two loops (connect, and the server search before it). Client patch 01
  yields there (`emscripten_sleep`), and `-sASYNCIFY_ONLY` lists just the functions from the main
  loop down to those loops (`main_loop`, `Host_Frame`, `_Host_Frame`, `Cbuf_Execute`,
  `Cmd_ExecuteString`, `Host_Connect_f`, `CL_EstablishConnection`, `NET_Connect`,
  `Datagram_Connect`, `_Datagram_Connect`, and `dynCall_v`, as `_Host_Frame`'s calls inside its
  setjmp go through it). Full Asyncify grew the GL build to 1.86 MB. Client patch 02 stops SDL's own
  yield on every buffer swap, which broke the short list.

The pages and scripts the module serves (`client/web/play.js`, `qnet.js`) aren't built: Maven
copies them into the module with the builds. `client/web/spike.html` is the route C spike's test
page and isn't packaged.

---

## The play page

`Pages.play` writes the page: the bar, the canvas, the overlay, and `window.QUAKE_GAME` (the game's
id, mode, game folder, label, its server's address, the CD tracks' URLs, and the signed-in player's
name). `client/web/play.js` does the rest:

- **Renderer**: `?renderer=gl` or `soft` in the address, or the Player bar's choice
  (`quake.renderer` in local storage), GLQuake by default. It loads `quake-gl.js` or
  `quake-soft.js`.
- **Game data**: for each of the game's folders (`id1`, then a mission pack's or a mod's), `pak0.pak`
  up to `pak9.pak` from `/system/quake/data/GAME/pakN.pak`, stopping at the first missing one. A
  `HEAD` request gives each pak's date and size; a pak with the same date and size in IndexedDB
  (database `ignition-quake`) is taken from there, otherwise downloaded and stored. The paks are
  written into the client's file system before it starts (`preRun`).
- **Connecting**: the page opens the WebSocket to `/system/quake-net?game=ID` and waits for its
  address, then starts the client with `-winsize W H`, `-hipnotic`, `-rogue` or `-game NAME` for
  a mission pack or mod, `+name`, and `+connect` with the server's address. Client patch 04 skips
  id's 1.5 s server search for a numeric address.
- **Size**: GLQuake renders at the game area's size in CSS pixels, the software renderer at half
  that, each pixel shown 2x2. Both are kept between 320x200 and 1920x1200, keeping the area's
  shape, and set as the page loads. GLQuake draws its status bar, console and menus at half its
  size, shown 2x2 (`-conwidth`, client patch 07), as big as the software renderer's.
- **Frame rate**: the game runs a frame on every Nth display refresh (`qk_pace`), N whole, so every
  frame stays on screen equally long. N brings the display's rate nearest the Player bar's
  **Frame Rate** (`quake.fps`): **Up to 120** (the default: 120 frames a second on a 240 Hz display,
  144 on a 144 Hz one), **Up to 60**, or **Display Rate** (every refresh, up to 250 a second). The
  page measures the display's rate from its animation frames every 5 s.
- **Status**: the bar shows the renderer, the render size, the frame rate and the round trip to the
  gateway (`qnet.js` pings every 2 s), and the level on the left.
- **Fullscreen**: the game area fills the screen, takes the mouse, and locks the keyboard where the
  browser can (Chrome and Edge, over HTTPS or localhost), so Esc and shortcuts such as Ctrl+W reach
  the game; holding Esc leaves full screen.
- **Controls**: after `quake.rc` (which runs the player's `config.cfg` and the connect), the page
  binds WASD, jump on Space and the right mouse button, fire on the left, swim up and down on E and
  C, run on Shift and weapons on the wheel, runs the player's `config.cfg` again so their own binds
  win, turns on mouse look (`+mlook`), and sets the name from the start page. A click on the game
  captures the mouse (pointer lock).
- **Settings kept**: Qwasm keeps the game's writable folder (`/qwasm/GAME/`) in IndexedDB and
  restores it before the first frame, but id's code writes `config.cfg` only as the game quits,
  which a closing tab never reaches. So every 15 s, and when the tab hides or closes, the page has
  the client write its settings to a scratch file (`qk_write_config`), compares it with the kept
  `config.cfg` (`qk_config_path`), and writes and syncs it when it changed.
- **Saves**: in a single-player game, every 5 s the page fetches `saves.json?game=ID` (the game's
  saves, for its own browser only) and writes a stub of each of the menus' slots (`s0` to `s11`)
  into the client's game folder: the version and title lines Quake's Load and Save menus read.
  Quick Save runs `save quick`, like F6.
- **CD music**: `client/cd_web.c` hands the client's CD calls (play, stop, pause, resume, and
  `bgmvolume`) to the page, which plays the track's file from the gateway in an audio element. A
  track with no file plays nothing.
- **Sound**: browsers start sound only after a click or a key, so the first one resumes SDL's audio
  context and the music. **Sound: Off** suspends both; the game's own volume settings stay as they
  are.
- **A hidden tab** gets no animation frames, which would stop the client and let the server time the
  player out. While hidden, the client's main loop runs on a timer (`qk_background`; browsers slow
  it to about once a second, but keep it going). A single-player game is paused (`pause`) while
  hidden and resumed when shown, unless the player had paused it.
- **Leaving**: on `pagehide` the page keeps the settings and sends Quake's disconnect at once
  (`qk_disconnect`), so a match frees the player's slot without waiting for the server's timeout.
- **Overlays**: when play can't go on, an overlay says why, with **Reload** where reloading helps
  and a link back to the start page:
  - "Game data missing": a pak couldn't be downloaded;
  - "Connection lost": the WebSocket was refused (a game that ended, another browser's game, or
    the play password) or closed;
  - "Game closed": a quit from the game's menu. A single-player game ends on the gateway at once,
    and the page tries to close its tab;
  - "Game ended": **End Game** or **Leave Match**;
  - "Game stopped": the client stopped on an error.

  Each of these closes the WebSocket, so the gateway sees the page go.
- **For tests**: `Module.quakeStats` holds the renderer, the megabytes of paks (and how many were
  downloaded), the seconds to the game data and to the level, and the current map; `Module.qnet`
  counts bytes each way.

---

## Ignition SDK (one-time setup)

The module compiles against two Ignition 8.3.1 SDK jars, `ignition-common` and `gateway-api`, under
the Maven coordinates `com.inductiveautomation.ignitionsdk:<name>:8.3.1`. Inductive Automation's
public Maven repository publishes only a POM for those coordinates, so copy the jars out of an
8.3.1 gateway container once and install them into your local Maven repository:

```bash
docker run -d --name ign-sdk inductiveautomation/ignition:8.3.1
mkdir -p sdk
docker cp ign-sdk:/usr/local/bin/ignition/lib/core/common/common.jar sdk/ignition-common.jar
docker cp ign-sdk:/usr/local/bin/ignition/lib/core/gateway/gateway-api-8.3.1.jar sdk/gateway-api.jar
docker rm -f ign-sdk

mvn install:install-file -Dfile=sdk/ignition-common.jar -DgroupId=com.inductiveautomation.ignitionsdk \
    -DartifactId=ignition-common -Dversion=8.3.1 -Dpackaging=jar
mvn install:install-file -Dfile=sdk/gateway-api.jar -DgroupId=com.inductiveautomation.ignitionsdk \
    -DartifactId=gateway-api -Dversion=8.3.1 -Dpackaging=jar
```

On Windows, run these from Git Bash with `MSYS_NO_PATHCONV=1` set, so the container paths aren't
rewritten.

---

## Game data

Quake's game data can't be redistributed, so it's not in the repository. Import it from your own
Quake install into the standard layout, once:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\import-game-data.ps1 "C:\path\to\your\Quake"   # Windows
```
```bash
scripts/import-game-data.sh /path/to/your/Quake                                         # Linux/Mac
```

Point it at the folder that holds `id1/`. A second argument writes somewhere else, such as a
gateway's `user-lib/quake/`.

This writes `assets/quake-data/` (gitignored): exactly what a gateway's `user-lib/quake/` folder
holds, with lower-case names, whatever the source install's layout.

```
assets/quake-data/
├── id1/            pak0.pak, pak1.pak (registered)
│   └── music/      track02.ogg … track11.ogg: CD music (optional)
├── hipnotic/       Mission Pack 1: pak0.pak, music/ (optional)
└── rogue/          Mission Pack 2: pak0.pak, music/ (optional)
```

The script copies only the paks and the music tracks, and names the version it found. Supported
data:

| File | MD5 | What it is |
|---|---|---|
| `id1/pak0.pak` | `5906e5998fc3d896ddaf5e6a62e03abb` | Quake 1.06 pak0 (identical in the shareware release) |
| `id1/pak1.pak` | `d76b3e5678f0b64ac74ce5e340e6a685` | Quake 1.06 pak1 (registered episodes) |

- **Source layouts**: folder and file names may be in any case (some releases ship `Id1/PAK0.PAK`).
  The CD music is taken from `<game>/music/`, or from `rerelease/<game>/music/` where the 2021
  re-release keeps it.
- **2021 re-release**: its own paks (in `rerelease/`) use a newer data format that WinQuake can't
  load. The original `id1` paks ship next to them in the same install, and those are used.
- **What the browser gets**: every pak of the game it plays (`pak0.pak` to `pak9.pak` of `id1`, and
  of the mission pack or mod), about 50 MB for Quake, once per browser. Nothing else in the game
  folders is sent.
- Run the script again after changing your install; it overwrites the copies.

---

## Build and package the module

```bash
scripts/build-engine.sh          # engine/build/quake.wasm (Git Bash on Windows)
scripts/build-client.sh          # client/build/web/ (after build-gl4es.sh once)
cd ignition-module
mvn clean package
```

`clean` matters with an IDE open. VS Code's Java extension compiles into the same `target/classes`,
and when it can't resolve `headless-renderer` its classes are broken but newer than the sources. A
plain `mvn package` keeps them, and the module fails at start with "Unresolved compilation
problems". After a version change, run `mvn install` in `headless-renderer/`, then reload the Java
projects (VS Code: **Java: Reload Projects**).

Maven builds `headless-renderer` and `gateway` into one shaded `gateway/target/gateway.jar`. It
holds the gateway code, `quake.wasm`, the browser client (both builds from `client/build/web/`, and
`play.js` and `qnet.js` from `client/web/`), Chicory, and ASM relocated to `com.quake.shaded.asm`.
The relocation matters: Ignition 8.3 has its own, older ASM (9.7.1) on the gateway classpath, which
module code would otherwise pick up, and Chicory's compiler needs 9.9. Maven doesn't make the
`.modl`: package it:

```powershell
powershell -ExecutionPolicy Bypass -File ignition-module\package-quake-modl.ps1   # Windows
```
```bash
bash ignition-module/package-quake-modl.sh                                       # Linux/Mac (needs zip)
```

Output goes to `ignition-module/build/quake-perspective-vX.Y.Z.BUILD.modl`, plus `-signed.modl`
when a keystore exists. Create one once with `ignition-module/signing/new-signing-cert.ps1` (or
`.sh`). It makes a self-signed RSA code-signing certificate, `quake-signing.p12` and
`quake-signing.p7b`, both gitignored. The password comes from `QUAKE_SIGNING_PASSWORD` or a prompt.
`QUAKE_SIGNING_KEYSTORE`, `QUAKE_SIGNING_CHAIN` and `QUAKE_SIGNING_ALIAS` point at another
certificate. `-NoSign` / `--no-sign` skips signing. A signed module installs on a gateway with its
default security settings; an unsigned one needs `-Dignition.allowunsignedmodules=true`.

**Ignition 2027.x.** A 2027 gateway refuses a module that declares 8.3 as its minimum, so it needs
its own package: `-Target 2027` / `--target 2027` writes `quake-perspective-vX.Y.Z.BUILD-ign2027.modl`
(and `-ign2027-signed.modl`). The code is the same; only the declared minimum version (2027.2.0)
differs. It's compiled against the 8.3 SDK.

**Both at once.** `-Target all` / `--target all` writes both packages in one run and asks for the
signing password just once. `-Demo` / `--demo` packages the demo build instead
([The demo build](#the-demo-build)), and `-All` / `--all` everything: both targets, release and
demo. Each jar is checked first (`scripts/lib/check-jar-demo.py`): a release jar with any of the
demo's code fails, as does a demo jar without it. Each run ends with a short list of the files it
wrote.

**In the gateway** (`ignition-module/gateway/`):

| Class | What it does |
|---|---|
| `GatewayHook` | Creates the `SessionManager` for `user-lib/quake/`, the games' reports and their tags (`GameReports`, `GameTags`: [The demo build](#the-demo-build)) and a demo build's extension; registers `/system/quake` (`QuakeServlet`) and the WebSocket `/system/quake-net` (`QuakeNetServlet`) |
| `SessionManager` | Compiles the engine to JVM bytecode once, in the background; starts single-player games (`startSingle`) and matches (`createMatch`) under their caps; lists the games on the gateway (Quake, the mission packs when their `pak0.pak` is there, and any other folder with paks or a `progs.dat` as a mod) and each game's maps (`PakIndex` reads the paks' directories, and each level's name from its worldspawn `message`); owns the `NetHub`, `AccessControl` and `Players`; sweeps old saves hourly; clears anonymous games' folders left from before a restart |
| `MatchSession` | One game's dedicated server on its own thread at 72 frames a second: its command line, its folder, its pages and their addresses, its CPU, memory and traffic, and when it ends ([Games on the gateway](#games-on-the-gateway)) |
| `QuakeServlet` | The pages; `start`, `join` and `end`; `player/signin`, `signout` and `deletesave`; `auth` (the play password) and `admin/*` (setup, login, logout, password, settings, generate, end); `saves.json`; the browser client (`client/`), the paks (`data/`), the music (`music/`, via `MusicFiles`, with HTTP range requests), the licenses and the branding logos; `health`. POSTs must come from the gateway's own pages (the `Origin` must match the `Host`) |
| `QuakeNetServlet` | One WebSocket per play page (Ignition's Jetty 12 WebSockets): the page becomes a `NetHub` host and reaches only its game's server. Packets over 1400 bytes are dropped, as are packets to a page with 256 still unsent. Idle for 2 minutes, closed |
| `AccessControl` | The master password (salted PBKDF2, set with a setup code from the gateway log), the optional play password and its passes, admin sessions, lockouts after 5 failures, at most two player sign-in hashes at once, and the settings and the players' key, in `user-lib/quake-settings.properties` |
| `Players` | Signed-in players: a name and password give the player's id (PBKDF2 salted with the gateway's key and the name), and a hash of the id names their folder in `user-lib/quake-players/`, which holds `player.properties` and the saves; lists a folder's saves (title and map read from each `.sav`) and deletes one; the sweep deletes the saves of players past the admin's Saves Kept days |
| `Pages`, `ControlsPage` | The start page, the play page, the match link page, the licenses page and Controls Help, in the family's layout with Quake's rust accent and emblem; `static/start.js` runs the start page, `static/admin.js` Admin Settings, `static/join.js` the match link page |

**Licenses in the module**: `gateway.jar` carries `LICENSE` and `CREDITS.md` (copied by Maven),
plus the license texts of everything the module includes, in `src/main/resources/licenses/`:
Quake, Qwasm, GL4ES, Emscripten with its musl, SDL 2, wasi-libc with its musl, Chicory and ASM.
They're served at `/system/quake/licenses`. When a pinned version changes (`get-toolchain.sh`, the
poms), replace its text from that release.

**A test gateway in Docker** (Git Bash or the `.ps1` versions; see
[Testing in Docker](deployment.md#testing-in-docker)):

```bash
scripts/import-game-data.sh "C:/Program Files (x86)/Steam/steamapps/common/Quake"   # into assets/quake-data/
scripts/setup-ignition-container.sh quake-test --port 18190   # Ignition 8.3.1 with the module and the data
scripts/deploy-module.sh quake-test                           # a new build of the module
scripts/deploy-assets.sh quake-test                           # new game data
```

Then open `http://localhost:18190/system/quake`.

---

## Releases

A release's downloads go on a GitHub release of its version tag, never into Git.
`scripts/package-release.ps1` (or `.sh`) gathers them into `release/vX.Y.Z/` (gitignored), using
the version in `module.xml`:

| File | What it is |
|---|---|
| `quake-perspective-vX.Y.Z.BUILD-signed.modl`, `...-ign2027-signed.modl` | The modules for Ignition 8.3 and 2027.x |
| `ignition-quake-X.Y.Z-setup.zip` | For gateway admins: `INSTALL.md` (`docs/install.md`, its links pointing at the tag on GitHub), `import-game-data`, `LICENSE`, `CREDITS.md` |
| `ignition-quake-X.Y.Z-source.zip` | The complete source: the repository at HEAD and, under `upstream/`, the Quake, Qwasm and GL4ES trees at the commits `get-toolchain.sh` pins, with `SOURCES.md`. GPL v2 asks for the source to accompany the modules, and GitHub's own archive of the tag lacks the upstream code |
| `SHA256SUMS.txt` | The checksums of the files above |
| `release-notes.md` | The draft notes, not attached: the downloads, the install guide, the modules' certificate and its fingerprint |

A release, in order:

1. Bump the version: `module.xml` (with the day's build number), `GatewayHook`, the poms.
2. Build, then package and sign both targets (`package-quake-modl.ps1 -Target all`).
3. Run the version test on every Ignition version with `-Signed`, and update the README's
   compatibility table.
4. Commit, tag (`git tag vX.Y.Z`), and push both.
5. `scripts\package-release.ps1 -Publish` (`--publish` in bash) creates a draft GitHub release
   with the files. It needs the GitHub CLI (`gh`, signed in with `gh auth login`). Versions below
   1.0.0 are marked pre-releases (`-Prerelease` marks any).
6. On GitHub, review the draft, write what's new, and press **Publish**.

The script refuses to publish with uncommitted changes, without the tag at HEAD, or with unsigned
modules. Without `-Publish` those are only warnings and unsigned modules stand in, so the files can
be tried at any time. `-Repo OWNER/NAME` names the repository when there's no `origin` remote.
There's no CI: the build needs the signing key and a few gigabytes of toolchains.

---

## The demo build

The live-data demo ([Deployment](deployment.md#the-demo)) is a separate build, kept out of the
release jar entirely:

```bash
cd ignition-module
mvn clean package          # the release: gateway/target/gateway.jar
mvn -Pdemo clean package   # the demo: gateway/target-demo/gateway.jar, with src/demo/ on top
powershell -ExecutionPolicy Bypass -File package-quake-modl.ps1 -Demo   # ...-showcase.modl
python demo/make-project.py   # (from the repository root) the Perspective project, demo/project/QuakeShowcase
```

The Maven profile `demo` adds `gateway/src/demo/java` and `src/demo/resources` and builds into
`target-demo/`, so the two jars never mix. The release looks for the demo by class name at start
(`Extension`, `com.quake.gateway.DemoExtension`) and finds none.

| Class | What it does |
|---|---|
| `GameReports` (release) | Takes each game's report 5 times a second while anyone needs it (the game event tags, or the demo): `qk_sv_report` from `engine/sv_report.c` (the level, each player's state, the monsters near them, the deaths since the last one). Matches' events go to `GameTags` |
| `GameTags` (release) | The `[GameQuake]` provider: a bounded queue, a flush once a second, the tags only it writes |
| `DemoExtension` | Demo mode and its guard, the co-op demo match, the alarms saved on the plant's tags, the routes under `/system/quake/demo/` (`play.js`, `state`, `report`, `featured`, `mode`) |
| `DemoFeatured` | `Featured/` from the presenter's game, 5 times a second (compass and radar) and once a second (the rest) |
| `DemoDrive` | Every binding from the game to the plant, and the tooltips' words (`DemoPlant/Drivers/`). Change a mapping here and nowhere else |
| `DemoPlant` | The plant's physics: values easing toward what they're told, the Windup Furnace's heat and cooling, the fans' spin-down, the manual trip, the line's log |
| `DemoLoop` | TIC-101, with the player as the final control element. The process: each shot's heat (20 %·s for 16 damage, so 100 % OUT is 80 damage a second, 200 shotgun blasts a minute) arrives 0.5 s late at a heater (a first-order lag of 2 s) feeding the zone (8 s), and PV is 60 + 0.6 × the zone's heat in %. The PI is SIMC on the half rule's fit (K 0.6 °C/%, τ 9 s, θ 1.6 s with the plant's tick): Kc 4.6 %/°C, Ti 9 s. It runs on a twin of the furnace that can fire only while the player can, its integral held meanwhile, and gives the PID's suggestion on the player's error. IAE and time in tolerance over a rolling 2 minutes, an automatic SP step every 45 s after 2 minutes without a write, and AUTO (the twin is the loop) with nobody playing. `spike/demo/loop-tune.py` sized it |
| `DemoLink` | `DemoLink/`'s write handlers: the demo-mode check, one command per 2 s, the chat filter, TIC-101's setpoint (64 to 74 °C) |

The engine side is in the release too. The game's rules are id's QuakeC, not ours to change, so
`engine/sv_report.c` reads the players straight from their entities, and sees a death where the
engine enters QuakeC's `Killed` or `ClientKill` (patch 12). Its `ign_say` puts a line in every
player's chat area.

`demo/make-project.py` writes the project as Ignition 8.3 file resources: stock Perspective views,
the Man Down toast's gateway tag change script, and a project stylesheet for the fans' rotors.
`spike/demo/walk.sh` runs the demo's script in three headless Chromes and puts each step's two
windows side by side.

---

## Games on the gateway

`SessionManager` and `MatchSession` run the games: one dedicated WinQuake server per game, each on
its own thread, with the engine compiled once for all of them. Every server is on the gateway's
network (`NetHub`, addresses from 10.0.0.1 up), and each play page joins it over its WebSocket
with an address of its own.

- **Starting**: a server starts with `-dedicated N` (its player slots), `-hipnotic`, `-rogue` or
  `-game NAME` for a mission pack or mod, its settings on the command line (`+coop 1` or
  `+deathmatch 1`, `+skill`, `+fraglimit`, `+timelimit`, `+hostname Ignition`) and `+map`, or
  `+load` for a save. `quake.rc` runs them before `startdemos`. The map must be one of the game's
  (`maps/*.bsp` in its paks or its `maps/` folder, and Quake's own for a mission pack or mod; the
  ammo and health box models, `maps/b_*.bsp`, aren't levels). The request waits up to 30 s for the
  map to load, so the page can connect straight away. Each server runs at its smallest video mode
  (320x200), with no one watching.
- **Single player** (mode `SINGLE`): one slot, the chosen skill, on the `start` map, owned by the
  browser that started it (its `quake_player` cookie). Only that browser or the admin may open it
  (`/play?game=ID`), join its network, or end it. Starting another single-player game ends that
  browser's other one, and any game in the same signed-in player's folder, since two would share
  the saves. Up to the admin's **Max Games** at once (8 by default).
- **Matches** (deathmatch or co-op): 2 to 16 slots, the frag and time limits (deathmatch) or the
  skill (co-op). Anyone allowed to play can join (`POST join`, or a `join?match=ID` link). Up to 8
  matches at once, a fixed number. A match's server drops a player whose page vanished without a
  disconnect after 60 s (`net_messagetimeout 60`; a hidden tab still sends about once a second). It
  ends after the admin's idle timeout with no players, counted from its first page (10 minutes if no
  page ever comes), unless the admin started it with `persistent`. Nobody can pause it
  (`pausable 0`). Match servers share a folder of their own (`user-lib/quake-players/.match-server/`;
  no player's folder starts with a dot).
- **Pages**: each game counts its connected pages. A single-player game ends 60 s after its last
  page goes (time for a reload), or 10 minutes after it started if no page ever came (time for a
  slow first download). Quake's own server would hold a silent client for five minutes.
- **Coming back**: each game remembers the address each browser had in it (up to 64 browsers). A
  page that comes back gets the same address when it's free (`NetHub.rejoin`), and id's server
  takes a connect from a connected address as the player returning, replacing the old connection.
  In single player, engine patch 08 keeps what the player carried (the game's own `SetChangeParms`,
  with the items and health from before it), so a reload mid-level keeps weapons, ammo, armor and
  keys, and the player starts again at the level's start.
- **The game's folder**: the engine's `-userdir` (engine patch 04), mounted at `/user`, where every
  write goes; the game data folder is only read. For a signed-in player it's their folder
  (`user-lib/quake-players/ID/`), which is kept. For an anonymous player it's a folder of the
  game's own (`user-lib/quake-players/.anonymous/GAME-ID/`), deleted when the game ends. If the
  anonymous player signed in as a new player and kept the saves, they're copied to the new player's
  folder first.
- **Saves**: the browser client has no server, so client patch 03 forwards `save` and `load` to the
  gateway's server when connected. Engine patch 07 takes them from the client in single player
  only, with a plain name (letters, digits, `-` and `_`, up to 32), and runs them on the next frame
  from the command buffer, never while the client's packet is being read. A load keeps the remote
  player connected and reconnects them as a level change does. Engine patch 09 titles the saves from
  the server's own state. The saves are `GAME/SLOT.sav` in the game's folder.
- **Ending**: the server runs `quit`, so every player is sent a disconnect at once, and the page
  shows why. An ended game stays in the Games table for 5 minutes with its reason.
- **Logs**: each server's console goes to the gateway log at debug level (`Quake.Engine`), its
  errors as warnings. `-Dquake.net.trace=true` prints every packet on the gateway's network.

---

## Browser tests

`scripts/lib/BrowserCheck.java` drives headless Chrome (or Edge) over the DevTools protocol, with
nothing but a JDK. It opens a page, lets it run in real time, holds keys at set times, runs
JavaScript at set times, and prints the page's console and an expression's value, with a
screenshot:

```bash
java scripts/lib/BrowserCheck.java "C:/Program Files/Google/Chrome/Application/chrome.exe" \
  http://localhost:18190/system/quake 30 out/shot.png \
  --run "1|document.getElementById('spStart').click()" \
  --keys "10:w:2000,13:Control:300" --eval "JSON.stringify(Module.quakeStats)"
```

Options: `--eval EXPRESSION` (printed at the end), `--keys "AT:KEY:HOLD,..."` (keys by their DOM
names, held for HOLD ms at AT seconds), `--run "AT|EXPRESSION;;..."` (JavaScript at set times),
`--init SCRIPT` (at the start of every page the run opens), `--gpu` (the machine's GPU instead of
SwiftShader), `--window W,H` and `--quiet`. It takes a free DevTools port in 9250 to 9269 and a
throwaway profile per run, so every run is a first visit. Without a real click, the start page
can't open a new tab, so it plays the game in its own tab.

`scripts/lib/FirefoxCheck.java` does the same in headless Firefox, over WebDriver BiDi (Firefox
doesn't speak the DevTools protocol), with `--eval`, `--run`, `--window`, `--quiet`, `--pref
NAME=VALUE` (a Firefox preference for the run) and `--log FILE` (Firefox's own output). Firefox
lets the start page open the game's tab, so `--eval` and the screenshot go to the newest tab.
Pass `--quiet` for GLQuake: Firefox 161's remote agent crashes the browser passing on the
client's long `GL_EXTENSIONS` console line (Firefox without the remote agent runs it).

```bash
java scripts/lib/FirefoxCheck.java "C:/Program Files/Mozilla Firefox/firefox.exe" \
  http://localhost:18190/system/quake 25 out/shot.png --quiet \
  --run "1|document.getElementById('spStart').click()" --eval "JSON.stringify(Module.quakeStats)"
```

### Mouse test

`scripts/lib/mouse-lag.js` measures how mouse movement reaches the screen. It's an `--init` script:
headless Chrome has no real display, so it stands in for one (animation frames at `window.LAG_HZ`
a second, 240 if unset) and moves the mouse as Chrome does, one event a refresh before the frame.
`mouseLag()`, run once the player is in a level, leaves its result in `window.mouseLagResult`:
the game's frame rate and the gaps between frames, the time from a single movement to the end of
the first frame drawn with it, and how much of 2 s of steady movement turned the view.

```bash
INIT="window.LAG_HZ=240;$(cat scripts/lib/mouse-lag.js)"
java scripts/lib/BrowserCheck.java "C:/Program Files/Google/Chrome/Application/chrome.exe" \
  http://localhost:18190/system/quake 34 out/lag.png --gpu --window 1600,1000 --init "$INIT" \
  --run "1|document.getElementById('spStart').click();;14|mouseLag()" \
  --eval "JSON.stringify(window.mouseLagResult).replace(/[{}]/g,' ')"
```

On a 240 Hz display (GLQuake; the software renderer is within a millisecond):

| | Frames a second | Event to drawn frame, mean (worst) | Movement that turned the view |
|---|---|---|---|
| Before client patch 07 | 60 | 7.7 ms (13.8) | 26% |
| Up to 120 | 120 | 2.8 ms (7.3) | 100% |
| Display Rate | 237 | 0.6 ms (0.9) | 100% |

The display shows a frame one refresh after it's drawn, whatever the build.

The smoke test and the load test run it ([Testing in Docker](deployment.md#testing-in-docker)).

---

## Network latency

`scripts/lib/LagProxy.java` stands in for an internet link. It's a TCP proxy in front of the test
gateway that holds every chunk of data, each way, for half a round trip, with jitter. Now and then
it holds one for a stall, as TCP's resend of a lost packet would, and later chunks wait behind it.
The page, its downloads and its WebSocket all go through it:

```bash
java scripts/lib/LagProxy.java 18193 127.0.0.1:18190 200            # +200 ms
java scripts/lib/LagProxy.java 18196 127.0.0.1:18190 100 40 2 250   # lossy Wi-Fi
#                              port  gateway          round trip, jitter ms,
#                                                     % of chunks stalled, stall ms
```

Then open the gateway at the proxy's port (`http://localhost:18193/system/quake`).

**The latency check** before a release: a fresh browser plays single player (the smoke test's
start, then walking and firing) at +100, +200 and +500 ms, then at +100 ms with jitter and stalls
(`100 50 2 250`), and in a match beside a direct player; the time to the level from `Module.quakeStats`
and the server's `ping` for each. The results are in
[Resource Requirements](deployment.md#resource-requirements).

---

## Benchmark

`QuakeBenchmark` plays `timedemo demo1` (970 frames of E1M3) in one or more engines, one thread
each, and reports milliseconds per frame. The first pass warms up the JIT; later passes are the
steady state. It measures the engine as Chicory runs it, renderer included; the gateway's servers
draw nothing, so it's a check of the engine and the runtime rather than of a game's cost. From
`headless-renderer/`, after building (the Maven build above, or `mvn package` there):

```bash
java -cp "target/classes;target/lib/*" com.quake.headless.QuakeBenchmark                  # Windows
java -cp "target/classes:target/lib/*" com.quake.headless.QuakeBenchmark                  # Linux/Mac

... QuakeBenchmark --size 320x200                 # another resolution (default 640x480)
... QuakeBenchmark --instances 8                  # 8 engines in parallel
... QuakeBenchmark --interpreter --repeat 1       # Chicory's interpreter (very slow)
... QuakeBenchmark --basedir /path/to/data         # game data elsewhere (default ../assets/quake-data)
```

Sample frames are written as PNG to `target/frames/` (`--png 100,300` picks the frames, `--png ""`
turns it off). Results (2026-11-27, a 24-core, 32-thread x86-64 laptop CPU; steady state):

| Runtime | Size | Engines in parallel | Mean ms/frame | fps per engine |
|---|---|---|---|---|
| Java 17.0.16 (Ignition 8.3.1 JRE, Linux, Docker) | 640x480 | 1 | 5.1 | 195 |
| Java 17.0.16 (Ignition 8.3.1 JRE, Linux, Docker) | 640x480 | 8 | 5.6–5.9 | 169–179 |
| Java 25.0.2 (Windows 11) | 320x200 | 1 | 1.5 | 651 |
| Java 25.0.2, Chicory's interpreter | 320x200 | 1 | 56 | 18 |

- **Memory**: 21 MB of WebAssembly memory per engine at 320x200, 22 MB at 640x480 (a 16 MB hunk,
  a 4 MB C stack, the frame buffers and surface cache).
- **Start-up**: compiling the module takes about 0.5 s, once per JVM. Every engine shares the result.
- **Compiled, not interpreted**: Chicory's interpreter is about 35 times slower, useful for
  debugging only.

---

## Engine patches

`engine/patches/` holds the engine's only changes to id's source. They're applied to a copy during
the build, and `vendor/` stays unmodified.

| Patch | Why |
|---|---|
| `01-wasm-link-globals.patch` | `d_local.h` defines three globals in a header, and `d_edge.c` repeats one from `r_main.c`. Old linkers merged these as "common symbols"; WebAssembly has none, so they're made `extern` |
| `02-chase-prototype.patch` | `chase.c` calls `SV_RecursiveHullCheck` without a prototype, so its float arguments are passed as ints (an original bug in the chase camera). WebAssembly traps on the mismatched call, so the prototype is added |
| `03-scaled-2d.patch` | Hooks in `draw.c`, `screen.c` and `r_misc.c` so the status bar, console and menus are drawn in a virtual 2D screen scaled by a whole number (`engine/draw_scaled.c`), as GLQuake's `-conwidth` does. Only the benchmark's frames show it |
| `04-userdir.patch` | QuakeSpasm-style `-userdir` in `common.c`: a per-game copy of each game folder is searched first and receives every write (saves, `config.cfg`), so the shared game folder is only read |
| `05-net-poll-procedures.patch` | `net_main.c` calls its poll procedures (the server list search) with an argument none of them takes. WebAssembly traps on the mismatched call, so the call passes none |
| `06-connect-clear-message.patch` | A demo that has just started leaves its handshake replies ("prespawn", "spawn") waiting to be sent. `connect` in that moment sent them to the server, which spawned the player before the map was loaded. `CL_EstablishConnection` clears them first. The browser client gets this patch too |
| `07-client-save-load.patch` | A single-player server takes `save NAME` and `load NAME` from its client (plain names only, as the line runs as a server command), from the command buffer on the next frame; a load on a dedicated server keeps the remote player connected instead of shutting the server down first |
| `08-single-player-return.patch` | When a single-player server's one client drops, it keeps what they carried (the game's own `SetChangeParms`, for each mod's layout, with the items and health from before it, timed powerups left off), and the returning client gets it. A new map or a load clears it |
| `09-dedicated-save-title.patch` | A dedicated server has no client state, so a save's title (the level's name and kills of total) comes from the server's own |
| `10-gateway-server-rules.patch` | `kick` and `ban` aren't taken from players' clients (id's let any co-op player kick and ban the others). Once a single player has spawned in a loaded game, the server leaves its load state, so a reload brings them back as a player (patch 08), not into their body's state after the disconnect |
| `11-give-armor.patch` | `give a N` gives armor, as QuakeSpasm's does: over 150 red, over 100 yellow, else green (in Rogue's `items2`, where its status bar looks). The start page's full loadout gives red armor at 200 |
| `12-report-hooks.patch` | `PR_EnterFunction` tells `engine/sv_report.c` which QuakeC function starts (a death is `Killed` or `ClientKill`), and `Host_Init` registers its console command (`ign_say`) before the hunk's mark every map goes back to |

The engine is also linked with `--wrap=fopen` (see [Platform layer](#platform-layer)).

---

## Platform layer

`engine/` replaces id's system, video, input, sound, CD and network drivers for the gateway's
engine:

| File | In place of | What it does |
|---|---|---|
| `sys_headless.c` | `sys_null.c` | Files, clock, errors, and the `qk_*` host interface; `__wrap_fopen` retries a failed read with the name matched in any case |
| `vid_headless.c` | `vid_null.c`, `vid_win.c` conventions | An 8-bit frame buffer, palette, z-buffer and surface cache of the host's size; a server uses 320x200 |
| `in_headless.c` | `in_null.c` | Mouse movement from the host, applied as `in_win.c` does (the benchmark) |
| `snd_headless.c`, `cd_headless.c` | `snd_null.c`, `cd_null.c` | id's mixer into a buffer the host can read; the CD track's state. A server plays neither |
| `draw_scaled.c` | | The status bar, console and menus scaled to the screen (patch 03) |
| `net_headless.c` | `net_bsd.c`, `net_udp.c` | Loopback, and Quake's Datagram driver over a LAN driver that hands packets to the host: `NetHub` on the gateway (`quake_net` imports), `client/web/qnet.js` in the browser |
| `sv_report.c` | | The server's game as text for the gateway (`qk_sv_report`): the level, the players, monsters near them, deaths since the last report (patch 12); `ign_say` ([The demo build](#the-demo-build)) |

**Files on Windows hosts** — Chicory's WASI `stat` reads Unix file attributes, which Windows doesn't
have, and fails. `Sys_FileTime` falls back to opening the file, as id's `sys_null.c` does. Linux
gateways aren't affected.

**Errors** — `Sys_Error` calls WASI `proc_exit`, which Chicory raises as `WasiExitException` on that
engine's thread only: the game ends, the gateway carries on.

---

## Client patches

`client/patches/` holds the browser client's changes to Qwasm's source, applied after the engine's
`06-connect-clear-message.patch` (Qwasm already fixes what engine patches 02 and 05 do).

| Patch | Why |
|---|---|
| `01-connect-yields.patch` | id's two waits for the network (connect, and the server search before it) spin in a loop. The page has one thread, so the WebSocket can't deliver the reply while they spin. Each loop yields to the browser (`emscripten_sleep`, through Asyncify) |
| `02-no-swap-yield.patch` | SDL yields on every buffer swap in an Asyncify build, which broke the short Asyncify list (an "invalid state" abort). The main loop already paces frames, so that yield is turned off (`SDL_HINT_EMSCRIPTEN_ASYNCIFY` 0) |
| `03-save-on-server.patch` | `save` and `load`, typed or from the menus, F6 and F9, go to the gateway's server when connected (`Cmd_ForwardToServer`), as the browser client has no server of its own. A load tells the page (`qk_loading_save`), which gives no full loadout on the level it brings back |
| `04-direct-connect.patch` | A numeric address (the gateway gives the page its server's) connects without id's server search first, which would only cost 1.5 s and find nothing |
| `05-tab-title.patch` | The window's title, which SDL makes the browser tab's, is "Ignition Quake", as the family's pages |
| `06-menus-on-the-gateway.patch` | Quake's menus with a server on the gateway: the Save menu opens in a single-player game there; New Game asks the page (`qk_new_game`), which sends the player to the start page; a load from the Load menu shows no loading plaque, which would stay up a minute if the server refused it |
| `07-mouse-pacing-hud.patch` | Every mouse movement since the last frame counts, not only the last one (the browser sends one a display refresh). id's cap of 72 frames a second holds only while the client runs a server of its own: on a 240 Hz display it ran a frame on every 4th refresh, and the movement of the other three was lost (a measured 74% of it, `scripts/lib/mouse-lag.js`); the page paces frames instead. GLQuake takes `-conwidth`, as id's Windows GLQuake does, for its 2D layer's size |
| `08-gl-quakespasm-look.patch` | GLQuake looks as QuakeSpasm does by default. id's GLQuake brightened every texture (Qwasm by a gamma of 0.6, so even black came out gray) and capped lightmaps at the texture's own brightness: the picture was washed out, 1.4 to 2.3 times as bright as the software renderer. Now the palette stays as it is (`-gamma` still works), lightmaps reach twice the texture's brightness (`gl_overbright 1`), fullbright pixels such as lamps glow whatever the light (`gl_fullbrights 1`, read as a map loads), dynamic lights light the walls (`gl_flashblend 0`), and textures are filtered trilinear (`gl_texturemode GL_LINEAR_MIPMAP_LINEAR`) |
