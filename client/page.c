/*
 * Copyright (C) 2026 Mike Dillmann (DivCurl)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

// page.c -- what the play page calls in the browser client (Module.ccall).

#include "quakedef.h"
#include <emscripten.h>

// Adds console text, run on the next frame: the page's [Quick Save], a disconnect as the page
// closes, and test scripts.
EMSCRIPTEN_KEEPALIVE void qk_cmd (const char *text)
{
	Cbuf_AddText ((char *) text);
}

// The map the player is in ("maps/e1m1.bsp"), once fully in it; "" while connecting or loading
EMSCRIPTEN_KEEPALIVE const char *qk_map (void)
{
	if (cls.state != ca_connected || cls.signon != SIGNONS || !cl.worldmodel)
		return "";
	return cl.worldmodel->name;
}

static int pace_every = 1, pace_background;

// The Player bar's Frame Rate (client/web/play.js): the game runs a frame on every Nth display
// refresh, N whole, so every frame stays on screen equally long (a cap by the clock would judder
// when it doesn't divide the refresh rate). The page sets it again from time to time, as the
// display's rate is measured (a window moved to another monitor), and as the main loop starts
// with every refresh.
EMSCRIPTEN_KEEPALIVE void qk_pace (int every)
{
	pace_every = every < 1 ? 1 : every;
	if (!pace_background)
		emscripten_set_main_loop_timing (EM_TIMING_RAF, pace_every);
}

// A hidden tab gets no animation frames, so the game would stop and the server time it out: in
// the background the main loop runs on a timer instead (browsers slow it, to once a second or
// so, but keep it going), and back on the display's refreshes when the tab shows again.
EMSCRIPTEN_KEEPALIVE void qk_background (int on)
{
	pace_background = on;
	if (on)
		emscripten_set_main_loop_timing (EM_TIMING_SETTIMEOUT, 14);
	else
		emscripten_set_main_loop_timing (EM_TIMING_RAF, pace_every);
}

// The player's items (IT_* bits: weapons, keys, armor, powerups), for tests
EMSCRIPTEN_KEEPALIVE int qk_items (void)
{
	return cl.items;
}

// Frames the game has run (id's host_framecount), for the play page's frame rate
EMSCRIPTEN_KEEPALIVE int qk_frames (void)
{
	return host_framecount;
}

// The yaw the last frame was drawn with (degrees), for the mouse test (scripts/lib/mouse-lag.js)
EMSCRIPTEN_KEEPALIVE float qk_view_yaw (void)
{
	return r_refdef.viewangles[YAW];
}

// Whether the game is paused (the pause key, or the page pausing a single-player game it hid)
EMSCRIPTEN_KEEPALIVE int qk_paused (void)
{
	return cl.paused != 0;
}

// The player's settings and binds, as config.cfg would have them now, in a scratch file; "" before
// the game is up. id's code writes config.cfg only as the game quits, which a closing page never
// does: the page compares this with the kept one (qk_config_path) and keeps it when it changed.
EMSCRIPTEN_KEEPALIVE const char *qk_write_config (void)
{
	FILE *f;

	if (!host_initialized || !(f = fopen ("/tmp/config.cfg", "w")))
		return "";
	Key_WriteBindings (f);
	Cvar_WriteVariables (f);
	fclose (f);
	return "/tmp/config.cfg";
}

// Where the game keeps config.cfg: the game's folder under /qwasm, which Qwasm keeps in the
// browser (IndexedDB) and restores before the first frame
EMSCRIPTEN_KEEPALIVE const char *qk_config_path (void)
{
	return va ("%s/config.cfg", com_gamedir);
}

// Quake's New Game in the menu (client patch 06): new games start on the start page, so the page
// asks and goes there (Module.newGame in client/web/play.js)
EMSCRIPTEN_KEEPALIVE void qk_new_game (void)
{
	EM_ASM(if (Module.newGame) Module.newGame(););
}

// A load sent to the gateway's server (client patch 03): the page gives no full loadout on the
// level it brings back, as the save has what the player had (Module.loadingSave in client/web/play.js)
void qk_loading_save (void)
{
	EM_ASM(if (Module.loadingSave) Module.loadingSave(););
}

// Stops the main loop: the game has ended on the page (it shows why), nothing more to draw or hear
EMSCRIPTEN_KEEPALIVE void qk_stop (void)
{
	emscripten_pause_main_loop ();
}

// Disconnects at once (Quake's own disconnect message to the server), for a page that is closing:
// there is no next frame to run a console command in.
EMSCRIPTEN_KEEPALIVE void qk_disconnect (void)
{
	if (cls.state == ca_connected && !cls.demoplayback)
		CL_Disconnect ();
}
