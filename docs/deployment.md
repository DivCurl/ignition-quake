# Deploying and Running Ignition Quake

[← Back to the README](../README.md)

How to install the module, where things go, who can get in, what it costs the gateway, and how to
test it in Docker. Building it yourself is in [Building](building.md).

- [Requirements](#requirements)
- [Install on a gateway](#install-on-a-gateway)
- [Play](#play)
- [Deployment File Locations](#deployment-file-locations)
- [Key URLs](#key-urls)
- [Access](#access)
- [Reverse proxies](#reverse-proxies)
- [Metrics and the connection log](#metrics-and-the-connection-log)
- [Resource Requirements](#resource-requirements)
- [Testing in Docker](#testing-in-docker)

---

## Requirements

- Ignition 8.3, or 2027.2 with the `-ign2027` build. See
  [Compatibility](../README.md#compatibility).
- The signed `.modl` (**recommended**, see
  [Build and package the module](building.md#build-and-package-the-module)). For development, a
  gateway that allows unsigned modules (`-Dignition.allowunsignedmodules=true`) works too.
- Your own Quake game data: `id1/pak0.pak`, and `id1/pak1.pak` for the full game. The mission packs
  (`hipnotic/`, `rogue/`) and the CD music are optional. `scripts/import-game-data` copies all of it
  (see [Game data](building.md#game-data)).
- Browsers with WebGL for GLQuake (the software renderer needs none), and about 55 MB of browser
  storage for Quake's paks, more with a mission pack.

---

## Install on a gateway

Got a release download? Follow [install.md](install.md) instead, since the setup zip has the
scripts it needs. From the source:

1. Use the `-signed.modl` build (**recommended**; `-ign2027-signed.modl` on Ignition 2027.x). For
   development only, you can allow unsigned modules instead: add
   `wrapper.java.additional.N=-Dignition.allowunsignedmodules=true` to
   `<ignition-install>/data/ignition.conf`, with `N` the next unused number, and restart the
   gateway.
2. Copy the game data. Run `scripts\import-game-data.ps1` (Windows) or
   `scripts/import-game-data.sh` with your Quake folder, then copy the contents of
   `assets/quake-data/` to `<ignition-install>/user-lib/quake/`. That gives `id1/pak0.pak`,
   `pak1.pak` and the CD music in `id1/music/`, plus the mission packs if you have them.
3. Install the module: **Gateway Config → Modules → Install or Upgrade Module**, pick the `.modl`.
   A self-signed module asks you to review and accept its certificate.
4. Open `http://<gateway>:8088/system/quake`. The first visit asks for a master password, set with
   a code from the gateway log (see [Access](#access)).

The module reads the game data as it's needed, so data copied in later (a mission pack, the music)
shows up without a restart.

---

## Play

Open `http://<gateway>:8088/system/quake`. The start page has the same layout as Quake II's. The
**Player** bar holds who you are (**Anonymous** with **Sign In**, or your name with **Sign Out**),
the **Renderer**: **GLQuake (OpenGL)**, the default, or **Software (WinQuake)**, and the **Frame Rate**: **Up to 120**, the default, **Up to 60** (for a slow computer), or **Display
Rate** (a frame on every refresh of a fast display, for the quickest aim). The browser remembers
them. While you play, the bar at the top shows the renderer, its size, the frame rate and the
round trip to the gateway.

### Single player

Pick the **Game** (the mission packs, and mods, show up when their data is there), the **Skill**
and the **Level**, then **Start Game**. The Level list has the game's levels in the order they're
played, each with its name ("e1m2 (Castle of the Damned)"), and starts on the start map. A level
starts, as in Quake, with the shotgun alone. **Start with Full Health, Armor and Weapons** (off
unless you turn it on; the browser remembers it) gives every weapon, full ammo, red armor at 200 and
100 health as the chosen level begins, and again if you die there, with Quake's `give` command.
No keys, runes or powerups, and nothing when a save is loaded: the save has what you had.

**Continue My Game** goes back to the game this browser has running; with none, it loads a
signed-in player's newest save. Only the browser that started a game, or the admin, can open it or
end it (**Open** and **End** in the **Games** list). Starting a new game ends that browser's other
one.

A single-player game ends 60 seconds after its page closes (a reload is quicker than that), when
you quit from the game's menu, when you press **End Game**, or when you start another. It pauses
while its tab is hidden. A game whose page never opened ends after 10 minutes.

### The play page

Each game opens in a tab of its own. If the browser blocks the tab, the game opens in the start
page's tab instead. The first visit downloads the game's paks (about 50 MB for Quake) and keeps
them in the browser, so later visits don't download them again.

| On the bar | What it does |
|---|---|
| **Controls Help** | Every key: Quake's own, with WASD and mouse look on top |
| **Sound: On** / **Sound: Off** | Sound and music on or off. The game's own volume settings stay as they are |
| **Fullscreen** | The game fills the screen. In Chrome and Edge over HTTPS or localhost, Esc and browser shortcuts stay in the game; hold Esc to leave |
| **Quick Save** | Same as F6 (single player only) |
| **End Game** | Ends the game. In a match it's **Leave Match**, and the match goes on |
| **Back** | Closes the game's tab (or goes back to the start page). A single-player game ends a minute later unless you open it again from the Games table |

A few things worth knowing:

- Click the game to capture the mouse. Mouse look is always on.
- A reload or a reopened page takes your place back at once. In single player you keep your
  weapons, ammo, armor and keys, and start again at the level's start.
- In a hidden tab the game keeps running slowly, so a match doesn't drop you while you answer an
  email. If the connection to the gateway closes, the page says "Connection lost".
- Settings and key bindings are kept in the browser.
- The CD music plays when the gateway has the tracks (`id1/music/`; a mission pack's own first). Its
  volume is the game's CD Music Volume.

### Multiplayer

**Name in Matches** is the name the other players see when you play anonymously (a signed-in
player plays under their own; an empty one is asked for as you host or join). Pick the **Mode**
(**Deathmatch** or **Co-op**), the **Game**, the **Map** (read from the game's paks, with the level
names: the deathmatch maps first, or for co-op the levels in the order they're played), **Max Players**, and the **Frag Limit** and **Time Limit (Minutes)** for deathmatch or the
**Skill** for co-op; limits of 0 mean none. **Host and Play** starts the match and joins it. **Start
Server Only** starts it for others, and it appears under **Matches**, ready to share.

The **Matches** list shows each match's map, players (with frags), and its server's CPU and memory. It
has **Join**, **End** (for the browser that hosted it, and the admin) and **Link**, which copies a shareable link
(`/system/quake/join?match=ID`). The link asks an anonymous player for the name the others will see
(the one that browser used last is filled in); a signed-in player joins under their own name. With
the play password on, a browser without it is asked for it first.

Players can join and leave at any time. **Leave Match** leaves (the page shows a link back to the
start page) and the match goes on. A player whose page closed without leaving frees their slot
after a minute. A match ends when nobody has been in it for the idle timeout (a match nobody joins,
after 10 minutes), or when its host or the admin ends it. Matches have no saves, and can't be paused.

### Players and saved games

In single player, save from the game's own menus, with F6 (quick save) and F9 (quick load), with
**Quick Save**, or with `save NAME` / `load NAME` at the console (letters, digits, `-` and `_`).
The saves are kept on the gateway, not in the browser, and the game's Load and Save menus list them.
The menu's **New Game** goes to the start page (after asking), where new games start.

| Player | Saves are kept | Until |
|---|---|---|
| **Anonymous** (the default) | With the game | The game ends: **End Game**, quitting, a new game, a minute after its page closes, or a gateway restart |
| **Signed in** | In the player's folder on the gateway, for any browser | **Saves Kept** days after the player's last game (7 by default), or forever. The player can still sign in after |

**Signing in.** **Sign In** takes a name (up to 15 letters, digits, spaces, dots, dashes or
underscores) and a password (6 characters or more). The same pair finds the same player from any
browser. A pair not seen before asks before making a new player (**Make Player**), so a typo
doesn't quietly start you over, and offers to keep the saves of the anonymous game you're playing.
Two players can share a name if their passwords differ. The browser stays signed in for a year, or
until **Sign Out**, which also ends this browser's game. A forgotten password can't be recovered;
it means a new player. A signed-in player runs one game at a time, across browsers.

**Saves card.** A signed-in player's saves, newest first, each with its slot, the level's name and
map, and when. **Load** starts a game from the save (ending the running game), and **Delete**
deletes it on a second click (**Sure?**). Anonymous players get a **Sign In** link there instead.

---

## Deployment File Locations

All under `<ignition-install>/`.

| Path | Contents |
|---|---|
| `user-lib/modules/` | Module files (a Docker gateway installs from here at first start) |
| `user-lib/quake/id1/` | The game data: `pak0.pak`, `pak1.pak` (names in any case). Only ever read |
| `user-lib/quake/id1/music/` | CD music (optional): `track02.ogg` … `track11.ogg` (or `.mp3`), any capitalization |
| `user-lib/quake/hipnotic/`, `rogue/` | Mission packs (optional): `pak0.pak`, `music/` |
| `user-lib/quake/<mod>/` | Mods (optional): any other folder with paks or a `progs.dat`, offered as "Mod: NAME". Browsers are sent only its paks. Untested with the browser client |
| `user-lib/quake/branding/` | Optional: up to three logos (`.png`, `.jpg`, `.jpeg` or `.svg`) under the start page header, first three by name. None included; `deploy-assets` copies `assets/branding/` there |
| `user-lib/quake/metrics/history/` | The Metrics page's history (4 MB at most, see [below](#metrics-and-the-connection-log)) |
| `user-lib/quake/connections/` | The connection log, a file a day |
| `user-lib/quake/connection-log.properties` | The connection log's settings |
| `user-lib/quake-players/` | A folder per signed-in player (see below) |
| `user-lib/quake-players/.anonymous/` | Anonymous games, a folder each, deleted when the game ends (leftovers at module start) |
| `user-lib/quake-players/.match-server/` | The match servers' folder |
| `user-lib/quake-settings.properties` | Admin settings and keys (see below). Readable by the gateway's user only, on Linux |

**Player folders** are named with 32 hex digits, a hash of the player's id, which is itself a hash
of the name and password. So the folder name signs no one in. Each holds `player.properties` (the
name, when the player was created and last played) and the saves (`id1/s0.sav`, `id1/quick.sav`,
or under `hipnotic/` and `rogue/` for the mission packs). Delete a folder to delete that player.

**The settings file** holds the master password (a salted hash), the play password (in plain text,
so the admin can see and share it), the settings, and the key player ids are derived with. Don't
lose it. Without it, names and passwords can't find the players' folders. If it can't be read
at start, the module keeps it aside (`quake-settings.properties.unreadable-TIME`) and starts with
new settings.

**In the browser:** the paks in IndexedDB (database `ignition-quake`), `config.cfg` in the client's
own IndexedDB folder, and the name and renderer in local storage (`quakePlayer`, `quake.renderer`).
Cookies: `quake_player` (a random id that tells this browser's games apart), `quake_signin` (the
signed-in player's id, a year), `quake_play` (the play pass when the play password is on, 30 days)
and `quake_admin` (the admin login, 12 hours).

---

## Key URLs

| URL | What it is |
|---|---|
| `/system/quake` | Start page |
| `/system/quake/play?game=ID` | Play page. A single-player game's only for the browser that started it, or the admin; `&renderer=gl` or `soft` overrides the Player bar |
| `/system/quake/join?match=ID` | Shared match link: asks for a name, then joins |
| `/system/quake?match=ID` | Start page with that match picked in Matches |
| `/system/quake/?settings=1` | Start page with Admin Settings open |
| `/system/quake/controls` | Controls Help |
| `/system/quake/licenses` | Licenses of the module and what it includes |
| `/system/quake/health` | JSON: engine status, game data check, games and matches (a single-player game's full id for the admin only), gateway CPU, memory and garbage collection, network totals |
| `/system/quake/data/GAME/pakN.pak` | A game's paks, for the browser client |
| `/system/quake/music/GAME/trackNN.ogg` | CD music (range requests) |
| `/system/quake/saves.json?game=ID` | A single-player game's saves, for its own page's menus |
| `/system/quake/admin/state` | JSON: master password set, admin or not, play password on (and the settings, for the admin) |
| `/system/quake/metrics` | The Metrics page (admin only); its data at `metrics/history?range=24h` (or `7d`, `30d`, `1y`) |
| `/system/quake/connections` | The connection log (admin only); `connections/csv` for the CSV |
| `/system/quake-net?game=ID` | The game's WebSocket |

---

## Access

**Master password.** The first visit asks for one. Setting it takes the setup code from the
gateway log, so only someone who can read the log can take charge:

```
docker logs <container> 2>&1 | grep "setup code"
```

On an installed gateway, search the logs (web interface, or `logs/wrapper.log`) for "setup code".
The code changes at every module start and once used. A forgotten master password is reset the
same way (**Forgot it? Reset with the setup code**), and that ends every admin login. The master
password needs 8 characters or more and is stored as a salted PBKDF2 hash. Five wrong passwords or
codes from one address lock it out for 5 minutes. Admin logins last 12 hours.

**Admin Settings** (on the start page, with the master password):

| Setting | Default | Notes |
|---|---|---|
| Play Password | Off | A shared password, entered once per browser and kept 30 days, or until it changes. Needed to start, join, open or end a game, and to sign in; running games keep going. Case, spaces and dashes are ignored; it needs 6 characters. **Generate** makes an easy-to-read one |
| Max Games | 8 | Single-player games at once, all players (1 to 64). Lowering it ends nothing. Matches are capped at 8 apart from this |
| Idle Timeout (Minutes) | 2 | A match with no players for this long ends (1 to 240) |
| Saves Kept (Days) | 7 | Signed-in players' saves are deleted this long after their last game (up to 3650); 0 keeps them. The player stays. Checked hourly |

Changes apply at once. A logged-in admin never needs the play password, can open or end any game
and end any match from the start page, and can start a match with **Keep Running When Empty**,
which stays up until the admin ends it (shown as Always On).

**Players.** A player's id is a slow salted hash (PBKDF2, with a key of the gateway's own) of their
name and password, so the password is stored nowhere. The folder is named by a hash of that id, so
neither the folder nor the log signs anyone in. Five failed sign-ins from one address lock it out
for 5 minutes, and an address can create at most five players every 5 minutes. Players should still
use a password just for this gateway.

**Who gets in.** The play password decides who can play. Ignition's own network settings, or a
reverse proxy, decide who can reach the gateway at all. With a play password on, the game data
(your copy of Quake) and the music go only to browsers that entered it, or the admin. POSTs are
accepted only from the gateway's own pages, and a single-player game opens only in the browser that
started it (by its `quake_player` cookie) or for the admin.

---

## Reverse proxies

What the module expects of a proxy:

| The proxy should | Why |
|---|---|
| Pass the WebSocket (`/system/quake-net`) with its `Upgrade` and `Connection` headers | Each play page holds one. The gateway closes a socket idle for 2 minutes; a game in play sends many packets a second, a hidden tab about one |
| Pass the host and port the browser asked for | The pages' POSTs (starting and ending games, sign-in, settings) and the WebSocket must come from the gateway's own pages: their `Origin` has to match, or they're refused (403) |
| Pass cookies on `/system` | The browser id, sign-in, play pass and admin login cookies cover `/system`, so they reach the WebSocket too |

This nginx setup works, with the proxy listed under Trusted Proxies or not (tested with nginx 1.27
in front of a gateway, a game played through it in Chrome):

```nginx
map $http_upgrade $connection_upgrade {
    default upgrade;
    ''      close;
}
server {
    listen 80;
    location / {
        proxy_pass http://gateway-host:8088;
        proxy_http_version 1.1;
        proxy_set_header Upgrade $http_upgrade;
        proxy_set_header Connection $connection_upgrade;
        proxy_set_header Host $http_host;
        proxy_set_header X-Forwarded-Host $http_host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_read_timeout 300s;
    }
}
```

| nginx's Host | Same-origin POSTs and the WebSocket |
|---|---|
| `$http_host` (above) | Work, listed or not |
| `$host` | `$host` drops the port: works only when the browser uses the default port (tested on 80). On any other port it's 403, listed or not, since a page on another port of the same name is another site |
| Left alone (nginx rewrites it to the gateway's address) | 403, unless the proxy is listed and sends `X-Forwarded-Host` |

`X-Forwarded-Host` is believed only from a listed proxy. Have the proxy set it itself, as above,
rather than pass on one a client sent.

The lockouts go by address, and behind a proxy everyone has the proxy's address. So one person
guessing locks everyone out for 5 minutes. List the proxy under **Trusted Proxies** (Admin
Settings, Connection Log) and the lockouts go by the address it forwards instead. Play passwords,
admin passwords and sign-ins are counted separately.

---

## Metrics and the connection log

Two admin-only pages. Both need the Admin Settings login; anyone else gets a 403 and the login
dialog, and their data won't load from another site's page. While you're logged in, the start
page's stats bar has a [Metrics] link, and Admin Settings links to both.

**Metrics** (`/system/quake/metrics`) shows usage over time: players and games at once (single
player and matches), the players' frame rates, stalls on the game servers, what the gateway
process and the game servers cost in CPU, heap and garbage collection, maps played and session
lengths, for the last 24 hours, 7 days, 30 days or year. It's on by default and has no settings.

| What | Details |
|---|---|
| Where | `user-lib/quake/metrics/history/`: `minutes.jsonl`, `quarters.jsonl`, `days.jsonl` and `today.json` |
| Kept | 48 hours by the minute, 30 days by the quarter hour, 2 years by the day. Never more than 4 MB (past it, the oldest rows go first) |
| What's in it | Counts only: how many players and games, frame rate histograms, CPU, heap, stalls, each map's games and minutes, session lengths in buckets. No names, no addresses, no per-player rows |
| Frame rates | Each play page sends its frames per second over the game's WebSocket while it shows a level, five seconds at a time |
| Stalls | A game server's loop waiting over 100 ms between two frames (a level change counts as one) |

A player is a play page connected to a game; a game counts once someone has played in it, when it
ends, once on each map it went through. A mission pack's or mod's maps carry its folder
(`hipnotic/start`), as they share names with Quake's. A session is one page in one game, start to
finish (a reload within a minute is the same session).

**The connection log** (`/system/quake/connections`) lists each game (a play page's connection to a
single-player game or a match, open to close) and each start page visit without a game, newest
first: the time and duration, the name (the sign-in name, or the one typed to host or join a match;
"Anonymous" otherwise), the address, the browser and OS (shortened from the User-Agent, "Chrome 142
· Windows"), the game and its first and last map. Filters by name, address and date (the last 7
days at first), and [Download CSV] with the same filters.

| Setting (Admin Settings, Connection Log) | Default | What it does |
|---|---|---|
| Keep Connections | 30 days | 7, 30, 90 or 365 days: older days are deleted (checked every 15 seconds). **Off** records nothing new and keeps what's there; the start page's notice goes away |
| [Delete All Now] | | Deletes every recorded connection at once (a second click within 4 seconds confirms) |
| Trusted Proxies | None | Reverse proxies in front of the gateway, by address or range (`10.20.0.5, 10.30.0.0/16`). Only from these is `X-Forwarded-For` believed (every line of it, read from the right past any other trusted proxy); the row then says "via proxy", and the password lockouts count by the forwarded address. Their `X-Forwarded-Host` also counts for the same-origin check, port and all (see [Reverse proxies](#reverse-proxies)). Anyone else's headers are ignored, since anyone can send them. Addresses only, never names. List only the proxies: see the warning below |

The files are JSON lines, one a day, in `user-lib/quake/connections/` (`2026-12-02.jsonl`, the
gateway's days), a line when a connection opens and another when it ends. A start page visit counts
as connected until 5 minutes pass without a request from that browser; a play page that reconnects
within a minute stays one connection. Nothing from the log goes into the metrics or the gateway's
log.

**List only the proxies themselves.** Anyone who reaches the gateway from a listed address or
range can say who they are in `X-Forwarded-For`, and the lockouts and the log believe it. So never
list a range that holds players (an office subnet with the proxy in it), and `0.0.0.0/0` and `::/0`
are refused.

The start page needs no password, so the log has limits a script can't push past: 10,000 game
connections and 10,000 start page visits a day (each their own, so visits can't crowd out games),
500 visits a day from one address (an IPv6 address by its /64), and 256 MB for the folder (the
oldest days go first). What's over isn't recorded; Admin Settings and the Connections page say how
many weren't.

**This is personal data.** Addresses with names and times identify people in many jurisdictions
(the GDPR and similar laws), and a workplace's log of who played when is the admin's to justify,
keep no longer than needed, and disclose. The module says so on the start page's footer while it
records ("This gateway records connections (address, time, name) for its admin."), but whether that
notice is enough where you are is your call. Turn it Off in Admin Settings, or delete the folder,
if you don't need it.

---

## Resource Requirements

Short version: the gateway runs the game's rules, not its graphics, so CPU and bandwidth are tiny.
Measured on Ignition 8.3.1 in Docker on a 32-thread laptop CPU, with the players in headless
Chrome walking, turning and firing ([load test](#load-test)).

| | CPU (one core = 100%) | Traffic to / from each browser |
|---|---|---|
| A single-player game | about 1.2–1.6% (its server's thread) | about 2.2–3 / 2 KB/s |
| A 4-player deathmatch | 0.44% per player | about 3.3 / 2 KB/s |

What that means for a gateway:

- **CPU and bandwidth** are about 1.2 to 1.6% of a core and a few KB/s per player. For comparison,
  streaming the game's video from the gateway took 56–126% of a core and 15–33 Mbit/s per player.
- **Each game is one server thread** running at Quake's 72 frames a second. The Games table on the
  start page shows each game's CPU, memory and traffic, and the gateway's CPU, memory and the game
  data it has served.
- **Memory** per game: the engine's WebAssembly memory, about 20 MB at its smallest video size,
  which is what a server runs at (the Games and Matches lists show it).
- **Max Games** is 8 by default, and matches are capped at 8.
- **One-time costs**: compiling the engine at each gateway start (about 0.5 s), shared by every
  game.

**Game data to each browser.** Every pak of the game, once: about 50 MB for Quake (`pak0.pak` and
`pak1.pak`), plus a mission pack's own. With the gateway on the same machine, a fresh browser is in
the level about 1 s after the play page opens, the paks' download included. Later visits use the browser's copy and download nothing, unless the paks on
the gateway change. On a slower link, the first visit takes as long as 50 MB takes: about 4 s on
100 Mbit/s.

**In the browser.** The browser draws the game: GLQuake on the GPU through WebGL, or the software
renderer on the CPU.

**Over the internet.** Measured with a simulated link in front of the gateway
([Network latency](building.md#network-latency)), a fresh browser, single player:

| Link (added round trip) | In the level after | The server's ping |
|---|---|---|
| Direct (same machine) | 1.0 s | about 17 ms |
| +100 ms | 2.8 s | 120 ms |
| +200 ms | 4.4 s | 218 ms |
| +500 ms | 9.7 s | 519 ms |
| +100 ms, 0–50 ms jitter, 2% of chunks held 250 ms | 5.0 s | 167 ms |

Every link stayed connected and played. Quake's client doesn't predict its own movement (Quake II's
does), so the player's moves and shots answer a round trip late: under about 100 ms it plays as on a
LAN, at 200 ms it feels sluggish, and at 500 ms it is hard to play. In a match, a slow player doesn't
slow the others: with one player direct and one over +200 ms, the server measured 17 ms and 220 ms.
Jitter and lost packets cost more than steady delay, as the page's connection is TCP (a WebSocket):
a lost packet holds back the ones behind it.

---

## Testing in Docker

A throwaway gateway for development and testing. You need Docker, and for the browser tests, Google
Chrome and a JDK (11 or later) on the PATH.

### Test gateway

Three scripts, each as `.ps1` and `.sh`, taking the container name first:

| Script | What it does |
|---|---|
| `setup-ignition-container` | Creates the gateway, installs the newest built module and your game data, commissions it, and waits until the engine is ready |
| `deploy-module` | Installs a new build into a running gateway, restarts it, and waits until the engine is ready |
| `deploy-assets` | Copies the game data in again, and the optional logos from `assets/branding/` (no restart needed) |

```powershell
powershell -ExecutionPolicy Bypass -File scripts\setup-ignition-container.ps1 quake-test -Port 18190           # Windows
powershell -ExecutionPolicy Bypass -File scripts\setup-ignition-container.ps1 quake-test -Port 18190 -Signed
powershell -ExecutionPolicy Bypass -File scripts\deploy-module.ps1 quake-test
powershell -ExecutionPolicy Bypass -File scripts\deploy-assets.ps1 quake-test
```

```bash
scripts/setup-ignition-container.sh quake-test --port 18190            # unsigned build; the gateway allows unsigned modules
scripts/setup-ignition-container.sh quake-test --port 18190 --signed   # signed build; the gateway keeps its default security
scripts/deploy-module.sh quake-test                                    # install a new build and restart
scripts/deploy-assets.sh quake-test                                    # copy the game data in again
```

> **Warning:** `setup-ignition-container` deletes and recreates an existing container of the same
> name, with all its gateway data. It asks you to type the name to confirm; `-Yes` / `-y` skips the
> prompt.

Defaults: port 18090, Ignition 8.3.1, a 3 GB heap, game data from `assets/quake-data`. Options are
`-Port`, `-Image`, `-Data`, `-Branding`, `-Modl` (a specific build), `-Signed` and `-Heap` (MB), or
the same in lowercase with `--` in bash. This repository's examples use port 18190. The gateway
login is `admin` with the password in `QUAKE_TEST_ADMIN_PASSWORD` (default `quake-test-pw`).
`deploy-module` keeps the module file name the gateway first installed, since under another name
the gateway reports the module missing. `docker rm -f <name>` removes the gateway.

### Browser tests

`scripts/lib/BrowserCheck.java` drives headless Chrome (or Edge) from a page into play, with
screenshots, held keys and JavaScript at set times; `FirefoxCheck.java` does the same in headless
Firefox. Options are in [Browser tests](building.md#browser-tests).

### Testing Ignition versions

`test-ignition-versions` sets up a gateway per version, one after another, and smoke-tests the
module like a player would. Over HTTP: the start page, health, Controls Help, the admin state, the
browser client's files and a pak, and a deathmatch hosted (server only) and listed. Then in headless
Chrome: a single-player game from **Start Game** with GLQuake and again with the software renderer,
each until the client is in the start map, and the deathmatch joined from its link until the client
is in dm1. It checks the log for module errors, prints a table for the README's
[Compatibility](../README.md#compatibility) section, and deletes each gateway after. A 2027.x
version needs the `-ign2027` package (build it with `-Target 2027` or `--target 2027`, and pass it
with `-Modl`).

```powershell
powershell -ExecutionPolicy Bypass -File scripts\test-ignition-versions.ps1 8.3.0 8.3.1   # Windows
```

```bash
scripts/test-ignition-versions.sh 8.3.0 8.3.1
scripts/test-ignition-versions.sh 2027.2.0-beta2 --modl ignition-module/build/quake-perspective-vX.Y.Z.BUILD-ign2027.modl
```

Options: `-Port` / `--port` (default 18100), `-Seconds` / `--seconds` (how long each browser plays,
default 15), `-Keep` / `--keep` (leave the gateways running, each on the next port), `-Modl` /
`--modl` and `-Signed` / `--signed`. `CHROME` names another browser. Containers are named
`quake-test-<version>`. Images not yet on the machine are downloaded, about 1.5 GB each. The smoke
test itself is `scripts/lib/SmokeTest.java`, which runs `BrowserCheck`.

### Load test

`scripts/lib/LoadTest.java` plays N players at once, each Quake's client in its own headless Chrome
walking, turning and firing, in single-player games of their own or all in one deathmatch. It
samples `/system/quake/health` and prints the game servers' CPU per player, the gateway's, and the
traffic per player, which is where the numbers in [Resource Requirements](#resource-requirements)
come from. The gateway must have no play password set:

```bash
java scripts/lib/LoadTest.java http://127.0.0.1:18190 --players 4 --mode deathmatch
```

Options: `--players` (1 to 20, default 2), `--mode single|deathmatch` (default single), `--renderer
gl|soft`, `--warmup` (seconds before measuring, default 15), `--seconds` (default 45),
`--browser-check PATH` and `--chrome PATH`. Each browser takes about a core on the testing machine.
With more than 8 single-player players, raise the gateway's Max Games first.
