# Architecture

[← Back to the README](../README.md)

How the game is split between the gateway and the browser, what it's built from, why it's built
that way, how fast it is, and where everything lives in the repository.

- [Architecture Overview](#architecture-overview)
- [Technology Stack](#technology-stack)
- [Key Design Decisions](#key-design-decisions)
- [Performance](#performance)
- [Repository Structure](#repository-structure)

---

## Architecture Overview

```mermaid
flowchart LR
    subgraph Browser["Browser: one for each player"]
        direction TB
        Start["Start page<br/>/system/quake"]
        Play["Play page<br/>play.js, qnet.js"]
        Client["Quake client<br/>Qwasm, by Emscripten<br/>GLQuake on WebGL, or software"]
        Store[("IndexedDB<br/>the paks, config.cfg")]
        Play --> Store
        Store --> Client
        Play --- Client
    end

    subgraph Gateway["Ignition gateway: the Quake module"]
        direction LR
        subgraph Web["Web side"]
            direction TB
            Servlet["QuakeServlet, Pages<br/>AccessControl, Players"]
            Net["QuakeNetServlet"]
            Data[("user-lib/quake/<br/>paks and music")]
            Servlet --- Data
        end
        subgraph Games["Games"]
            direction TB
            Manager["SessionManager<br/>caps, idle timeout"]
            Game["MatchSession, one for each game<br/>QuakeEngine on Chicory<br/>quake.wasm, a dedicated server"]
            Hub["NetHub<br/>the gateway's network"]
            Saves[("Saves<br/>a player's, or a game's own")]
            Manager --> Game --- Saves
            Game <--> Hub
        end
        Servlet --> Manager
        Net <==> Hub
    end

    Start -- "start, join, end<br/>sign in, admin" --> Servlet
    Play -- "paks, music, saves.json" --> Servlet
    Client <== "WebSocket<br/>Quake's own packets" ==> Net
```

| Part | Where | What it does |
|---|---|---|
| Start page | `GET /system/quake` (`Pages`, `static/start.js`, `static/admin.js`) | The Player bar, Single Player, Multiplayer, Saves, Matches, Games, Admin Settings |
| Play page | `GET /system/quake/play?game=ID` (`Pages.play`, `client/web/play.js`) | Quake's own client under one bar ([Controls Help], [Sound: On], [Fullscreen], [Quick Save], [End Game], [Back]) |
| Match link | `GET /system/quake/join?match=ID` (`static/join.js`) | Asks an anonymous player for a name, then becomes the play page |
| `play.js` | play page | Fetches the paks (kept in IndexedDB), starts the client, plays the CD music, runs the bar and the overlays |
| `qnet.js` + `net_headless.c` | client | The client's network: Quake's packets over the WebSocket |
| `page.c`, `cd_web.c` | client | What the page calls in the client (`qk_*`); the CD music handed to the page |
| WebSocket | `/system/quake-net?game=ID` | Binary messages: Quake's packets both ways, and socket opens and closes |
| Requests | `POST /system/quake/start`, `join`, `end`; `player/signin`, `signout`, `deletesave`; `admin/*`, `auth` | Start a game or host a match, join one, end one; sign in or out, delete a save (`Players`); the master password, Admin Settings, the play password (`AccessControl`) |
| `GatewayHook` | gateway | Registers `/system/quake` and `/system/quake-net`, creates the `SessionManager` |
| `QuakeServlet`, `Pages`, `ControlsPage` | gateway | Pages, the browser client and its game data, the music, health JSON |
| `QuakeNetServlet` | gateway | One WebSocket per play page, a host on the gateway's network that reaches only its own game's server |
| `Players` | gateway | Signed-in players' folders, the Saves card's list, the hourly saves sweep |
| `History`, `UsageSource` | gateway | The Metrics page's history: a reading every 10 seconds (pages in games, the servers' CPU and stalls, the play pages' frame rates), a row a minute, rolled up into quarter hours and days |
| `ConnectionLog`, `MetricsRoutes` | gateway | The admin's connection log (a file a day), and the Metrics and Connections pages (`static/metrics.js`, `static/connections.js`) |
| `SessionManager` | gateway | Compiles the engine once; the games and matches, their caps; the shared `NetHub` |
| `MatchSession` | gateway | One dedicated server on its own thread: a single-player game or a match |
| `QuakeEngine`, `NetHub` | gateway (`headless-renderer`) | One Chicory instance of `quake.wasm`; the network every server and page is on |
| `quake.wasm` | gateway | id's WinQuake compiled to WebAssembly, run as a dedicated server, with this port's platform layer in `engine/` |

**Starting a game.** What happens between **Start Game** and the first frame:

```mermaid
sequenceDiagram
    autonumber
    participant S as Start page
    participant P as Play page
    participant G as Gateway
    participant E as Game server (engine)
    S->>G: POST start with the game and skill
    G->>E: a dedicated server on its own thread, loading the start map
    G-->>S: the game's id
    S->>P: open the play page for that game, in a new tab
    P->>G: GET the paks (only if they changed)
    Note over P: the paks are kept in IndexedDB, so later visits skip the download
    P->>G: WebSocket quake-net with the game's id
    G-->>P: the page's address on the gateway's network
    P->>E: connect to the server's address
    loop every frame
        P->>E: Quake packets with the player's moves
        E->>P: Quake packets with the world
    end
    Note over P,E: save and load run on the server, and the saves stay on the gateway
```

**The split.** Quake was designed as a client and a server talking over the network, even in
single player. Here the server runs on the gateway and the client runs in the browser. The client
is Quake's own, from Qwasm (id's WinQuake and GLQuake with an SDL 2 layer, built with Emscripten),
so it draws with the player's GPU (GLQuake) or the browser's CPU (the software renderer). The
gateway only runs the game's rules and sends each player a few kilobytes a second, not video.

**The network.** The gateway has one virtual network, `NetHub`, with addresses from 10.0.0.1 up.
Every server joins it with an address of its own. Each play page opens a WebSocket to
`/system/quake-net?game=ID` (`QuakeNetServlet`), which makes the page a host on that network with
an address too. So the server sees ordinary Quake clients, and `connect`, `status` and `ping` work
as in Quake (`kick` and `ban` are the server's only, engine patch 10). A page opens up to 8 ports
and sends up to 400 packets a second (Quake's client sends one a frame), 5 to the server's connect
port, and a text ping every 2 s, which the servlet answers for the page's round trip; a browser has one page in a
game at a time (a newer one takes over its address). The client's network driver is the gateway engine's own,
`engine/net_headless.c`: on the gateway it hands packets to `NetHub`, and in the browser its
Emscripten branch hands them to `client/web/qnet.js`, which carries them over the WebSocket. The
binary framing is in `QuakeNetServlet`'s class comment.

A page reaches only its own game's server: packets to any other address are dropped. A
single-player game's page is only for the browser that started it, or the admin. Each game
remembers the address each browser had in it (up to 64 browsers), and a page that comes back gets
the same address when it's free. id's server takes a connect from a connected address as the
player returning, so a reload takes the player's place back at once instead of waiting out the old
connection.

**Games and matches.** Every game is a dedicated WinQuake server (`-dedicated`), one
`MatchSession` each, on its own thread at Quake's 72 frames a second:

- **Single player** (mode `SINGLE`): one player slot, the chosen skill, owned by the browser that
  started it. It ends 60 s after its page closes (time to reload), or 10 minutes after it started
  if no page ever came (time for a slow first download). Engine patch 08 keeps a returning single
  player's weapons, ammo, armor, keys and health. The game pauses while its tab is hidden.
- **Matches** (deathmatch or co-op): 2 to 16 slots, anyone allowed to play may join. A player whose
  page vanished is dropped after 60 s (`net_messagetimeout 60`, not Quake's 300), and nobody can
  pause it (`pausable 0`). An empty match ends after the admin's idle timeout, counted from its first
  page (a match nobody joins ends after 10 minutes), unless the admin started it with **Keep Running
  When Empty**.

**Saves.** The game's state lives in the server, so its saves do too. The browser client has no
server of its own: client patch 03 forwards `save` and `load` (the menus, F6 and F9 issue them) to
the gateway's server. Engine patch 07 has the server take them from a single-player client (plain
names only), run them on the next frame from the command buffer, and keep the remote player
connected through a load. Engine patch 09 titles a dedicated server's saves from its own state (the
level's name and kills). The saves go to the game's folder: a signed-in player's, or an anonymous
game's own, deleted when the game ends. Quake's Load and Save menus list the files in the
client's own game folder, so the play page writes a stub of each save there (the version and title
lines the menus read) from `saves.json`.

**Game data in the browser.** The client needs the game's files to draw anything. The play page
fetches the game's paks from `/system/quake/data/GAME/pakN.pak` (`id1` first, then a mission pack's
or a mod's), checks each one's date and size with a `HEAD` request, and keeps them in IndexedDB, so
a returning browser downloads nothing. The paks are written into the client's file system before
it starts. The client's own settings (`config.cfg`) live in Qwasm's IndexedDB folder
(`/qwasm/GAME/`), which the page writes every 15 s and when the tab hides or closes, since id's
code writes it only as the game quits.

**CD music.** The music was CD audio in 1996, never in the paks. The client picks the track as it
would on a CD (`client/cd_web.c`), and the page plays `GAME/music/trackNN.ogg` from the gateway in
an audio element, at the game's CD Music Volume (`bgmvolume`). A mission pack's tracks come from its
own `music/` folder first, then Quake's.

**Metrics and connections.** For the admin's two pages. `History` keeps usage over time in
`user-lib/quake/metrics/history/`: counts only, read every 10 seconds from what the module already
knows (`UsageSource`: the pages in each game, its map, CPU and stall counter), plus each play page's
frames per second, sent over its WebSocket while it shows a level. Peaks stay peaks and the frame
rate histograms are merged as minutes roll up into quarter hours and days, so a year's median is a
real median. `ConnectionLog` writes a line when a page's WebSocket opens and another when it closes
(or when a start page visit goes quiet), a file a day, with running totals and limits per day and
per address. It shares nothing with the history. The pages draw their charts as plain SVG, no
library.

**Game events and the demo.** A game's report is read on its server's thread and only queued there:
the `[GameQuake]` tags (matches' events, off by default) are written from a timer of their own, and
the demo build's plant from another. Details in [Building](building.md#the-demo-build).

**Host interface.** The Java side (`QuakeEngine`) drives the server engine through exports from
`engine/`. The ones a server uses:

| Export | Purpose |
|---|---|
| `qk_init(width, height, memMB)` | Set the video size and hunk, then `Host_Init`. The command line (`-dedicated`, the mode, `+map`) comes from the WASI arguments |
| `qk_frame()` | One `Host_Frame` with real elapsed time |
| `qk_cmd(text)` | Console text (`Cbuf_AddText`); the server's `quit` when the game ends |
| `qk_sv_map()`, `qk_sv_maxplayers()`, `qk_sv_player_name(i)`, `qk_sv_player_frags(i)` | The server's map and players, for the start page and health |
| `qk_sv_report()` | The game as text (`engine/sv_report.c`): the level, each player's state, monsters near them, the deaths since the last call. Taken 5 times a second only while the game event tags or the demo build need it |
| `qk_alloc(size)`, `qk_free(ptr)` | Memory for strings passed in |

The engine imports its network from the host (`quake_net`: `myaddr`, `open`, `close`, `port`,
`send`, `recv`, `pending`), which `NetHub` provides. The game data folder is mounted at `/quake`
(the engine's base directory, only read) and the game's folder at `/user` (QuakeSpasm-style
`-userdir`, engine patch 04, where the saves go). The module still has the renderer, sound and
input exports (`qk_framebuffer`, `qk_audio_*`, `qk_key`, ...) that `QuakeBenchmark` uses; a
server-only build without them is on the [roadmap](roadmap.md).

**Page calls.** The play page calls the client through these exports (`client/page.c`):

| Export | Purpose |
|---|---|
| `qk_cmd(text)` | Console text, run on the next frame: Quick Save, the page's binds |
| `qk_map()` | The map the player is in, once fully in it; empty while connecting or loading |
| `qk_items()` | The player's items (weapons, keys, armor, powerups), for tests |
| `qk_paused()` | Whether the game is paused |
| `qk_pace(every)` | The Player bar's Frame Rate: the main loop runs on every Nth display refresh |
| `qk_background(on)` | A hidden tab runs the main loop on a timer instead of animation frames |
| `qk_frames()` | Frames run so far, for the bar's frame rate |
| `qk_view_yaw()` | The yaw the last frame was drawn with, for the mouse test (`scripts/lib/mouse-lag.js`) |
| `qk_write_config()`, `qk_config_path()` | The settings as `config.cfg` would have them at that moment; where the client keeps it |
| `qk_disconnect()` | Quake's own disconnect at once, for a page that is closing |
| `qk_stop()` | Stops the main loop when the page shows the game has ended |
| `qk_new_game()` | Quake's New Game in the menu (client patch 06): the page asks, then goes to the start page |
| `qk_loading_save()` | A load sent to the gateway (client patch 03): the page gives no full loadout on the level it brings back |

---

## Technology Stack

| Component | Technology |
|---|---|
| Game engine | id Software's WinQuake (1999 GPL release), C |
| Server compiler | wasi-sdk 34 (clang 23), target `wasm32-wasip1`, WASI reactor module |
| Server runtime | Chicory 1.7.5: pure-Java WebAssembly runtime; its compiler turns the module into JVM bytecode once per gateway start |
| Browser client | Qwasm ([GMH-Code/Quake-WASM](https://github.com/GMH-Code/Quake-WASM) `f56b5e7`): WinQuake and GLQuake on SDL 2, compiled with Emscripten 7.0.1 |
| Client rendering | GLQuake through GL4ES (`8b1a3da`) on WebGL (the default), or WinQuake's software renderer in a second build |
| Sound and music | Quake's own mixer through Emscripten's SDL audio; the CD tracks as OGG files from the gateway, in an audio element |
| Networking | Quake's own protocol (NetQuake 15): `net_headless.c` on both sides, `NetHub` on the gateway, one WebSocket per play page |
| Game data | The original paks, fetched whole by the browser and kept in IndexedDB |
| Java | Compiled to Java 11 bytecode; runs on Ignition's Java 17 (8.3) and Java 25 (2027) |
| Platform | Ignition Gateway Module for Ignition 8.3 and 2027.2 (see [Compatibility](../README.md#compatibility)); one shaded `gateway.jar` |

---

## Key Design Decisions

**The client in the browser (route C)** — the alternative, the whole game on the gateway sending
JPEG frames to the browser (route A), was built and measured: 56 to 126% of a core and 15 to 33
Mbit/s per player. With Quake's own client in the browser, the gateway
runs only the game's rules: about 1.2 to 1.6% of a core and 2 to 3 KB/s per player. It also opens up
GLQuake. The cost is that each browser needs the game data, about 50 MB for Quake.

**Qwasm for the client** — Qwasm is id's own WinQuake tree with four SDL files and an Emscripten
build, by the author of the Qwasm2 port the Quake II module builds on. The client and the gateway's
servers both speak id's NetQuake protocol 15, so the servers talk to it as they are. Qwasm has no
WebSocket networking: the client gets the gateway engine's own network driver instead.

**GLQuake by default** — GLQuake draws with the GPU at the game area's full size, through GL4ES
(OpenGL 1.x on OpenGL ES 2, which the browser offers as WebGL). The software build is the second
choice on the Player bar, for a browser without WebGL or a player who prefers the original look. A
page's canvas holds one kind of context, so each renderer is its own build.

**A server per single-player game** — the whole single-player game could run in the browser, but a
server on the gateway gives one path for single player and matches, keeps the saves on the gateway
(so a signed-in player has them in any browser), and lets a reload rejoin the game.

**WebAssembly instead of a Java port** — the Java ports found are dormant (quake4j) or of Quake II
(Jake2). Compiling id's own C source to WebAssembly keeps the game code exactly as it is, and Chicory runs
it with no native code. An engine error ends one game, on its own thread, never the gateway. Each
server is a separate instance with its own memory, so games share no state and need no class-loader
tricks.

**setjmp/longjmp through WebAssembly exceptions** — Quake recovers from `Host_Error` and
`Host_EndGame` with `longjmp`. The engine is compiled with clang's setjmp/longjmp support on the
WebAssembly exception-handling proposal. Chicory supports its current encoding (`try_table`) but
not the legacy one, so the build passes `-wasm-use-legacy-eh=false`.

**Asyncify only where the client waits** — the page has one thread, and id's connect code spins in
two loops waiting for the server's reply, which the WebSocket can't deliver while they spin. Client
patch 01 yields in those loops (`emscripten_sleep`), and Asyncify instruments only the functions on
that call path (`ASYNCIFY_ONLY`), so the rest of the client runs unchanged and stays small. Full
Asyncify grew the GL build from 1.26 MB to 1.86 MB.

**Whole paks, kept in the browser** — the browser downloads the paks as they are and keeps them in
IndexedDB (not the Cache API, which needs HTTPS or localhost, and gateways are often plain HTTP on
a LAN). Quake's data is small enough that per-map packs aren't needed: a first visit on a LAN is in
the level within a few seconds.

**Files on Windows hosts** — Chicory's WASI `stat` reads Unix file attributes, which Windows doesn't
have, so `Sys_FileTime` falls back to opening the file (as id's `sys_null.c` does). Every `fopen`
goes through a wrapper (`--wrap=fopen`) that retries a failed read with the name matched in any
case, so an install with `Id1/PAK0.PAK` works on Linux. The game data folder is only read: each
game writes to its own folder (`-userdir`, engine patch 04).

**Players** — a signed-in player is a name and a password, kept on the gateway as nothing but a
folder. The sign-in id is a slow salted hash of both (PBKDF2 with a key of the gateway's own), so
the password is stored nowhere. The folder is named by a hash of that id, so its name signs no one
in. An anonymous player's game runs in a folder of its own, deleted when the game ends.

---

## Performance

Measured on one machine (a 24-core, 32-thread x86-64 laptop CPU), with the module on Ignition 8.3.1
in Docker and the players in headless Chrome. Details are in
[Resource Requirements](deployment.md#resource-requirements).

| | Measured |
|---|---|
| Gateway CPU per single-player game | about 1.2 to 1.6% of one core (the server's thread) |
| Gateway CPU per player in a match | 0.44% of one core per player, four players in a deathmatch |
| Traffic per player | about 2 to 3.3 KB/s to the browser, 2 KB/s from it |
| Page open to in the level | about 1 s with the gateway on the same machine, 50 MB of paks included; 2.8 s over a +100 ms link, 4.4 s over +200 ms |
| Browser client | 1.26 MB of WebAssembly (GLQuake), 1.04 MB (software) |
| Engine compile | once per gateway start, about 0.5 s, shared by every server |

For comparison, streaming the game's video from the gateway took 56 to 126% of a core and 15 to 33
Mbit/s per player.

---

## Repository Structure

```
ignition-quake/
├── README.md                        Overview, features, quick start, compatibility
├── CREDITS.md                       Third-party licenses and attribution
├── LICENSE                          GNU General Public License v3
├── docs/                            install, building, deployment, architecture (this file), roadmap
├── scripts/                         Setup, build and test scripts (.ps1 + .sh unless noted)
│   ├── get-toolchain.sh             wasi-sdk, Emscripten, and the Quake, Qwasm and GL4ES sources into vendor/ (bash)
│   ├── build-engine.sh              The gateway's engine: engine/build/quake.wasm (bash)
│   ├── build-gl4es.sh               GL4ES for Emscripten: vendor/gl4es-build/ (bash)
│   ├── build-client.sh              The browser client: client/build/web/ (bash)
│   ├── import-game-data             A Quake install into assets/quake-data, the gateway's layout
│   ├── setup-ignition-container     Throwaway Docker gateway with the module and game data
│   ├── deploy-module, deploy-assets A new build, or the game data again, into that gateway
│   ├── test-ignition-versions       Smoke test on each Ignition version in Docker
│   ├── package-release              A release's downloads into release/, and a draft GitHub release
│   └── lib/                         Shared script code; SmokeTest, BrowserCheck, FirefoxCheck, LoadTest,
│                                    LagProxy (.java)
├── engine/                          Headless platform layer for the gateway's engine (C)
│   ├── sys_, vid_, in_, snd_, cd_headless.c, draw_scaled.c
│   ├── net_headless.c               The network driver, on the gateway and in the browser client
│   ├── patches/                     The engine's changes to id's source (see docs/building.md)
│   └── build/                       Build output: patched source copy, objects, quake.wasm (gitignored)
├── client/                          The browser client: C additions, patches, page scripts
│   ├── page.c, cd_web.c             What the page calls in the client; CD music handed to the page
│   ├── patches/                     The client's changes to Qwasm's source (see docs/building.md)
│   ├── web/play.js, web/qnet.js     The play page's script; the client's network over the WebSocket
│   ├── web/spike.html               The route C spike's test page (not packaged)
│   └── build/                       Build output: client/build/web/ (gitignored)
├── headless-renderer/               The engine in Java (JAR, packages quake.wasm)
│   └── src/main/java/com/quake/headless/
│       ├── QuakeEngine.java         One engine: Chicory instance, frames, commands, server state, network
│       ├── NetHub.java              The gateway's network: addresses, ports, packet queues
│       └── QuakeBenchmark.java      timedemo benchmark, parallel engines, PNG frames
├── ignition-module/                 Ignition Gateway Module; its pom.xml builds ../headless-renderer too
│   ├── gateway/                     GatewayHook, SessionManager, MatchSession, QuakeServlet, QuakeNetServlet,
│   │                                Pages, ControlsPage, AccessControl, Players, MusicFiles, PakIndex
│   │   └── src/main/resources/      static/ (start.js, admin.js, join.js, emblem, icon), licenses/
│   ├── module.xml                   Module descriptor (one shaded gateway.jar)
│   ├── package-quake-modl.ps1/.sh   Package the .modl (8.3 or 2027 target; signed if a keystore exists)
│   ├── signing/                     Optional module signing (new-signing-cert / sign-modl)
│   └── build/                       Packaged .modl files (gitignored)
├── media/                           README.md; mockups/, local only (gitignored)
├── vendor/                          The toolchains and sources (gitignored, fetched by get-toolchain)
├── release/                         A release's downloads (gitignored, made by package-release)
└── assets/                          Local game data (gitignored)
    ├── quake-data/                  id1/, optional mission packs, in the gateway's layout (import-game-data)
    └── branding/                    Optional start page logos for the test gateway
```
