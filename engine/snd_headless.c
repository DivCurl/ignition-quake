/*
Copyright (C) 1996-1997 Id Software, Inc.
Copyright (C) 2026 Mike Dillmann (DivCurl)
Headless sound driver for Ignition Quake, based on id's snd_linux.c.

This program is free software; you can redistribute it and/or
modify it under the terms of the GNU General Public License
as published by the Free Software Foundation; either version 2
of the License, or (at your option) any later version.
*/
// snd_headless.c -- Quake's own mixer (snd_dma.c, snd_mix.c) paints 16-bit stereo into a ring
// buffer in linear memory, as it would into a sound card's DMA buffer. The "play position"
// advances with the real clock, like a card playing at shm->speed. After each frame the host
// copies out the samples played since its last read (qk_audio_played) and streams them.

#include "quakedef.h"

#define QK_EXPORT(name) __attribute__((export_name(name)))

#define HL_FRAMES	16384		// ring size in stereo frames (power of two); 0.74 s at 22050 Hz

static short	hl_ring[HL_FRAMES * 2];
static double	hl_start;
static int		snd_inited;

qboolean SNDDMA_Init (void)
{
	int t;

	shm = &sn;
	shm->splitbuffer = 0;
	shm->channels = 2;
	shm->samplebits = 16;
	shm->speed = 22050;
	if ((t = COM_CheckParm ("-sndspeed")) != 0 && t + 1 < com_argc && Q_atoi (com_argv[t + 1]) > 0)
		shm->speed = Q_atoi (com_argv[t + 1]);
	shm->samples = HL_FRAMES * 2;		// mono samples in the buffer
	shm->samplepos = 0;
	shm->submission_chunk = 1;
	shm->buffer = (unsigned char *)hl_ring;
	memset (hl_ring, 0, sizeof (hl_ring));

	hl_start = Sys_FloatTime ();
	snd_inited = 1;
	return true;
}

// Stereo frames "played" since SNDDMA_Init, from the real clock.
static int HL_PlayedFrames (void)
{
	return (int)((Sys_FloatTime () - hl_start) * shm->speed);
}

int SNDDMA_GetDMAPos (void)
{
	if (!snd_inited)
		return 0;
	shm->samplepos = (HL_PlayedFrames () * shm->channels) & (shm->samples - 1);
	return shm->samplepos;
}

void SNDDMA_Shutdown (void)
{
	snd_inited = 0;
}

void SNDDMA_Submit (void)
{
}

// Host interface: 0 from qk_audio_rate means no sound (-nosound, or init failed).
QK_EXPORT("qk_audio_rate") int qk_audio_rate (void) { return snd_inited && shm ? shm->speed : 0; }
QK_EXPORT("qk_audio_buffer") short *qk_audio_buffer (void) { return hl_ring; }
QK_EXPORT("qk_audio_ring_frames") int qk_audio_ring_frames (void) { return HL_FRAMES; }
QK_EXPORT("qk_audio_played") int qk_audio_played (void) { return snd_inited ? HL_PlayedFrames () : 0; }
