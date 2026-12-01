# Credits and Licenses

## Ignition Quake

Copyright (C) 2026 Mike Dillmann (DivCurl)

This project is licensed under the GNU General Public License v3 or later.
See [LICENSE](LICENSE) for the full text.

This project is not affiliated with or endorsed by Inductive Automation, id Software,
or Bethesda Softworks. "Ignition" is a trademark of Inductive Automation, Inc.
"Quake" is a trademark of id Software LLC.

---

## Quake Source Code (id Software)

Copyright (C) 1996-1997 id Software, Inc.
https://github.com/id-Software/Quake

The Quake source code was released by id Software in 1999.
Licensed under the GNU General Public License v2 or later.

The game's servers on the gateway are WinQuake compiled from this source, unmodified apart
from the small patches in `engine/patches/`. The headless platform drivers in `engine/` are
based on id's `sys_null.c`, `vid_null.c` and `vid_win.c`, and the network driver on
`net_bsd.c` and `net_udp.c`; the same network driver serves the browser client. The source
itself is not included in this repository; `scripts/get-toolchain.sh` fetches it into
`vendor/`.

---

## Qwasm (Quake-WASM)

Copyright (C) 1996-1997 id Software, Inc.; SDL2 and WebAssembly port by Gregory Maynard-Hoare
https://github.com/GMH-Code/Quake-WASM (commit `f56b5e7`)

WinQuake and GLQuake ported to SDL2 and the browser with Emscripten. The browser client is
built from it, with the patches in `client/patches/` and the files in `client/` (the page's
calls, CD music). Licensed under the GNU General Public License v2 or later.

---

## GL4ES

Copyright (C) 2016-2018 Sebastien Chevalier; Copyright (C) 2013-2016 Ryan Hileman
https://github.com/ptitSeb/gl4es (commit `8b1a3da`)

OpenGL 1.x on OpenGL ES 2, which the browser offers as WebGL: GLQuake draws through it in the
browser client. Licensed under the MIT License.

---

## Emscripten and SDL

https://github.com/emscripten-core/emscripten (7.0.1)
https://github.com/libsdl-org/SDL (2.32.10, Emscripten's port)

The browser client is compiled with Emscripten, whose runtime and C library (musl) it
includes: Emscripten is licensed under the MIT License or the University of Illinois/NCSA
Open Source License, musl under the MIT License. SDL is licensed under the zlib License.

---

## Quake Game Data

Copyright (C) 1996 id Software, Inc.

Quake's game data (`id1/pak0.pak`, `id1/pak1.pak`, the mission packs) is **not**
covered by the GPL and is **not** included in this repository or in the module. The
user supplies their own copy.

---

## Quake Emblem (Start Page Header)

Copyright (C) id Software LLC. All rights reserved.

`ignition-module/gateway/src/main/resources/static/quake-emblem.jpg` is a crop of the rusted
"Q" from id Software's official Quake key art, used as the start page logo. It is id Software's
artwork, **not covered by this project's GPLv3 license**, and included without a license from id
Software. It will be removed on request from the rights holder.

---

## Quake Emblem Icon

Copyright (C) 2011 Simon McVittie
https://sources.debian.org/src/quake/8/quake1+2.svg

`ignition-module/gateway/src/main/resources/static/quake-logo.svg` is the
"quake-256" layer of `quake1+2.svg` from Debian's `quake` package, with the
Quake II and small icon-size layers removed. License: "Redistribution and use in
source and compiled forms, with or without modification, are permitted under any
circumstances. No warranty." It is a drawing of the Quake emblem, which remains
a trademark of id Software.

---

## Chicory

Copyright (C) Dylibso, Inc. and contributors
https://github.com/dylibso/chicory (1.7.5)

Pure-Java WebAssembly runtime: runs the engine inside the JVM.
Licensed under the Apache License 2.0.

Chicory's compiler uses the [ASM](https://asm.ow2.io/) bytecode library (9.9.1)
(Copyright (C) INRIA, France Telecom; BSD 3-Clause License).

---

## wasi-sdk and wasi-libc

https://github.com/WebAssembly/wasi-sdk (34)
https://github.com/WebAssembly/wasi-libc (from wasi-sdk 34)

The engine is compiled with wasi-sdk (clang/LLVM, Apache License 2.0 with LLVM
Exceptions), and `quake.wasm` links wasi-libc, which is licensed under the Apache
License 2.0 with LLVM Exceptions, the Apache License 2.0, or the MIT License, and
includes code from musl libc (MIT License).
