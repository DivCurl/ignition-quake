/*
Copyright (C) 1996-1997 Id Software, Inc.
Copyright (C) 2026 Mike Dillmann (DivCurl)
Headless CD audio driver for Ignition Quake, based on id's cd_linux.c.

This program is free software; you can redistribute it and/or
modify it under the terms of the GNU General Public License
as published by the Free Software Foundation; either version 2
of the License, or (at your option) any later version.
*/
// cd_headless.c -- the "CD" is a set of music files (<game>/music/trackNN.ogg, as source ports
// such as QuakeSpasm use). The engine decides which track plays, loops, pauses or stops, as it
// did with a real CD; the host reads that state (qk_cd_*) and the browser plays the file itself.

#include "quakedef.h"

#define QK_EXPORT(name) __attribute__((export_name(name)))

static qboolean	enabled = true;
static int		track;			// 0 = none
static qboolean	looping;
static qboolean	paused;
static int		serial;			// bumped on every change, so the host can tell
static byte		remap[100];

static void CD_Changed (void)
{
	serial++;
}

void CDAudio_Play (byte t, qboolean loop)
{
	if (!enabled)
		return;
	t = remap[t];
	if (t < 1 || t > 99)
	{
		Con_DPrintf ("CDAudio: Bad track number %u.\n", t);
		return;
	}
	if (track == t && looping == loop && !paused)
		return;
	track = t;
	looping = loop;
	paused = false;
	CD_Changed ();
}

void CDAudio_Stop (void)
{
	if (!track)
		return;
	track = 0;
	paused = false;
	CD_Changed ();
}

void CDAudio_Pause (void)
{
	if (!track || paused)
		return;
	paused = true;
	CD_Changed ();
}

void CDAudio_Resume (void)
{
	if (!track || !paused)
		return;
	paused = false;
	CD_Changed ();
}

void CDAudio_Update (void)
{
}

// The "cd" console command, as cd_linux.c has it (no eject or close for files).
static void CD_f (void)
{
	char	*command;
	int		n, ret;

	if (Cmd_Argc () < 2)
		return;
	command = Cmd_Argv (1);

	if (Q_strcasecmp (command, "on") == 0)
	{
		enabled = true;
		return;
	}
	if (Q_strcasecmp (command, "off") == 0)
	{
		CDAudio_Stop ();
		enabled = false;
		return;
	}
	if (Q_strcasecmp (command, "reset") == 0)
	{
		enabled = true;
		CDAudio_Stop ();
		for (n = 0; n < 100; n++)
			remap[n] = n;
		return;
	}
	if (Q_strcasecmp (command, "remap") == 0)
	{
		ret = Cmd_Argc () - 2;
		if (ret <= 0)
		{
			for (n = 1; n < 100; n++)
				if (remap[n] != n)
					Con_Printf ("  %u -> %u\n", n, remap[n]);
			return;
		}
		for (n = 1; n <= ret && n < 100; n++)
			remap[n] = Q_atoi (Cmd_Argv (n + 1));
		return;
	}
	if (Q_strcasecmp (command, "play") == 0)
	{
		CDAudio_Play ((byte)Q_atoi (Cmd_Argv (2)), false);
		return;
	}
	if (Q_strcasecmp (command, "loop") == 0)
	{
		CDAudio_Play ((byte)Q_atoi (Cmd_Argv (2)), true);
		return;
	}
	if (Q_strcasecmp (command, "stop") == 0)
	{
		CDAudio_Stop ();
		return;
	}
	if (Q_strcasecmp (command, "pause") == 0)
	{
		CDAudio_Pause ();
		return;
	}
	if (Q_strcasecmp (command, "resume") == 0)
	{
		CDAudio_Resume ();
		return;
	}
	if (Q_strcasecmp (command, "info") == 0)
	{
		if (track)
			Con_Printf ("%s track %u\n", paused ? "Paused" : looping ? "Looping" : "Playing", track);
		else
			Con_Printf ("No track playing\n");
		Con_Printf ("Volume is %f\n", bgmvolume.value);
		return;
	}
}

int CDAudio_Init (void)
{
	int n;

	for (n = 0; n < 100; n++)
		remap[n] = n;
	if (COM_CheckParm ("-nocdaudio"))
		enabled = false;
	Cmd_AddCommand ("cd", CD_f);
	Con_Printf ("CD Audio Initialized (music files)\n");
	return 0;
}

void CDAudio_Shutdown (void)
{
	CDAudio_Stop ();
}

// Host interface. qk_cd_state: track (bits 0-7), looping (bit 8), paused (bit 9); 0 = no music.
QK_EXPORT("qk_cd_serial") int qk_cd_serial (void) { return serial; }
QK_EXPORT("qk_cd_state") int qk_cd_state (void) { return track ? (track | (looping ? 256 : 0) | (paused ? 512 : 0)) : 0; }
// bgmvolume (the options menu's CD music volume) in hundredths.
QK_EXPORT("qk_cd_volume") int qk_cd_volume (void) { return (int)(bgmvolume.value * 100 + 0.5); }
