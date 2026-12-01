# Installing Ignition Quake

[← Back to the README](../README.md)

Installing a release download takes a few minutes, most of it copying game data. Building from
source instead? See [building.md](building.md). Once it's running, [deployment.md](deployment.md)
has the rest.

- [What you need](#what-you-need)
- [1. Choose the module](#1-choose-the-module)
- [2. Copy your game data](#2-copy-your-game-data)
- [3. Install the module](#3-install-the-module)
- [4. Finish setup](#4-finish-setup)
- [More](#more)

---

## What you need

- An Ignition gateway, 8.3.0 or later or 2027.2 or later, and access to its Gateway Config pages
  (the tested versions are under Compatibility in the README)
- **Your own copy of Quake.** No game data is included. You need the original `id1` paks (Quake
  1.06); the 2021 re-release on Steam ships them alongside its own. The mission packs (Scourge of
  Armagon, Dissolution of Eternity) and the CD music are optional
- Browsers with WebGL for GLQuake (the software renderer needs none) and about 55 MB of room for the
  game data

---

## 1. Choose the module

| Gateway | File |
|---|---|
| Ignition 8.3 | `quake-perspective-vX.Y.Z.BUILD-signed.modl` |
| Ignition 2027.2 or later | `quake-perspective-vX.Y.Z.BUILD-ign2027-signed.modl` |

To check a download against the release's `SHA256SUMS.txt`:

```powershell
Get-FileHash quake-perspective-*.modl -Algorithm SHA256      # Windows
```
```bash
sha256sum -c SHA256SUMS.txt --ignore-missing                  # Linux, macOS (shasum -a 256)
```

---

## 2. Copy your game data

The setup zip's `import-game-data` script copies what the module needs from your Quake folder into
the gateway's `user-lib/quake/`: the paks and the CD music, with lower-case names, whatever the
install's layout. Unzip the setup zip on the gateway machine and run it from there (on Windows, in
a PowerShell run as administrator, since it writes under `C:\Program Files`):

```powershell
powershell -ExecutionPolicy Bypass -File scripts\import-game-data.ps1 "C:\Games\Quake" "C:\Program Files\Inductive Automation\Ignition\user-lib\quake"
```
```bash
bash scripts/import-game-data.sh ~/quake /usr/local/bin/ignition/user-lib/quake
```

Swap in your own Quake and Ignition folders; point the first argument at the folder that holds
`id1`. Gateway on another machine? Leave out the second argument; the data lands in
`assets/quake-data/` next to the scripts, and you copy that folder's contents to the gateway's
`user-lib/quake/`.

Steps 2 and 3 can go in either order, and data added later (a mission pack you found, the music)
shows up without a restart.

---

## 3. Install the module

1. **Gateway Config → Modules → Install or Upgrade Module**, and choose the `.modl`.
2. The module is signed with a self-signed certificate (I'm one person, not a certificate
   authority), so the gateway asks you to review and accept it. The release notes have its SHA-256
   fingerprint to compare.

Upgrading is the same: install the newer `.modl`. Settings, signed-in players' saves and the game
data are kept. Running games end with the restart, and an anonymous player's saves go with them.

---

## 4. Finish setup

1. Open `http://<gateway>:8088/system/quake`.
2. The first visit asks you to set a master password, using a **setup code** from the gateway log
   (the gateway's web interface, or `logs/wrapper.log` in the Ignition folder; search for "setup
   code"). The master password opens Admin Settings: an optional play password, how many games at
   once, the idle timeout for matches, and how long signed-in players' saves are kept (7 days by
   default).
3. Pick a game and press **Start Game**. The first visit downloads the game's paks (about 50 MB for
   Quake) and keeps them in the browser, so later visits don't download them again.

---

## More

- [deployment.md](deployment.md): access and passwords, file locations, resource requirements,
  playing, multiplayer
- [Compatibility](../README.md#compatibility): the Ignition versions and browsers tested
- `/system/quake/licenses` on the gateway: the licenses of the module and what it includes
