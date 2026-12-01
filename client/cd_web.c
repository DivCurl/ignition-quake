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

// cd_web.c -- CD music in the browser. The engine picks the track, as it would on a CD; the play
// page plays <game>/music/trackNN.ogg from the gateway in an audio element (Module.cd in
// client/web/play.js). Without a page that has Module.cd, there is no music.

#include "quakedef.h"
#include <emscripten.h>

extern cvar_t bgmvolume;

EM_JS(void, cd_call, (const char *what, int track, int looping), {
	if (Module.cd && Module.cd[UTF8ToString(what)]) Module.cd[UTF8ToString(what)](track, !!looping);
});

EM_JS(void, cd_volume, (float volume), {
	if (Module.cd && Module.cd.volume) Module.cd.volume(volume);
});

static float sent_volume = -1;

void CDAudio_Play (byte track, qboolean looping)
{
	cd_call ("play", track, looping);
}

void CDAudio_Stop (void)
{
	cd_call ("stop", 0, 0);
}

void CDAudio_Pause (void)
{
	cd_call ("pause", 0, 0);
}

void CDAudio_Resume (void)
{
	cd_call ("resume", 0, 0);
}

// Every frame: the music follows bgmvolume (the Options menu's CD Music Volume)
void CDAudio_Update (void)
{
	float v = bgmvolume.value;

	if (v < 0)
		v = 0;
	if (v > 1)
		v = 1;
	if (v != sent_volume)
	{
		sent_volume = v;
		cd_volume (v);
	}
}

int CDAudio_Init (void)
{
	return 0;
}

void CDAudio_Shutdown (void)
{
	cd_call ("stop", 0, 0);
}
