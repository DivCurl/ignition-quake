/*
Copyright (C) 1996-1997 Id Software, Inc.
Copyright (C) 2026 Mike Dillmann (DivCurl)
Headless video driver for Ignition Quake, based on id's vid_null.c and vid_win.c.

This program is free software; you can redistribute it and/or
modify it under the terms of the GNU General Public License
as published by the Free Software Foundation; either version 2
of the License, or (at your option) any later version.
*/
// vid_headless.c -- 8-bit framebuffer in linear memory; the host reads it after
// each frame together with the current 768-byte palette.

#include "quakedef.h"
#include "d_local.h"

// viddef_t vid is defined in screen.c.

unsigned short d_8to16table[256];
unsigned d_8to24table[256];

byte vid_curpal[768];

static int hl_width = 320, hl_height = 200;

// Scaled 2D (engine/draw_scaled.c): the status bar, console and menus are drawn in a virtual
// screen of about 320x200 or more, scaled by a whole number, as GLQuake's -conwidth does.
extern int vid_2dscale, vid_realwidth, vid_realheight;

static int VID_Choose2DScale (int width, int height)
{
	int s, t;

	if ((t = COM_CheckParm ("-conwidth")) != 0 && t + 1 < com_argc && Q_atoi (com_argv[t + 1]) > 0)
		s = width / Q_atoi (com_argv[t + 1]);	// GLQuake's -conwidth: the 2D screen's width
	else
	{
		s = width / 320;			// largest scale that keeps at least 320x200
		if (height / 200 < s)
			s = height / 200;
	}
	return s < 1 ? 1 : s;
}
static byte *vid_buf;
static short *vid_zbuf;
static byte *vid_surfcache;

void VID_HeadlessSetSize (int width, int height)
{
	if (width < 320) width = 320;
	if (height < 200) height = 200;
	if (width > MAXWIDTH) width = MAXWIDTH;
	if (height > MAXHEIGHT) height = MAXHEIGHT;
	hl_width = width & ~7;
	hl_height = height;
}

void VID_SetPalette (unsigned char *palette)
{
	int i;
	byte *p = palette;

	memcpy (vid_curpal, palette, 768);
	for (i = 0; i < 256; i++, p += 3)
		d_8to24table[i] = p[0] | (p[1] << 8) | (p[2] << 16) | 0xff000000u;
}

void VID_ShiftPalette (unsigned char *palette)
{
	VID_SetPalette (palette);
}

void VID_Init (unsigned char *palette)
{
	int cachesize;

	vid_realwidth = hl_width;
	vid_realheight = hl_height;
	vid_2dscale = VID_Choose2DScale (hl_width, hl_height);

	vid.maxwarpwidth = WARP_WIDTH;
	vid.maxwarpheight = WARP_HEIGHT;
	vid.width = vid.conwidth = hl_width;
	vid.height = vid.conheight = hl_height;
	vid.aspect = ((float)vid.height / (float)vid.width) * (320.0 / 240.0);
	vid.numpages = 1;
	vid.colormap = host_colormap;
	vid.fullbright = 256 - LittleLong (*((int *)vid.colormap + 2048));

	vid_buf = malloc (hl_width * hl_height);
	vid_zbuf = malloc (hl_width * hl_height * sizeof (short));
	if (!vid_buf || !vid_zbuf)
		Sys_Error ("VID_Init: out of memory");
	memset (vid_buf, 0, hl_width * hl_height);

	vid.buffer = vid.conbuffer = vid_buf;
	vid.rowbytes = vid.conrowbytes = hl_width;
	vid.direct = NULL;

	d_pzbuffer = vid_zbuf;
	cachesize = D_SurfaceCacheForRes (hl_width, hl_height);
	vid_surfcache = malloc (cachesize);
	if (!vid_surfcache)
		Sys_Error ("VID_Init: out of memory for surface cache");
	D_InitCaches (vid_surfcache, cachesize);

	VID_SetPalette (palette);
}

void VID_Shutdown (void)
{
}

void VID_Update (vrect_t *rects)
{
}

void D_BeginDirectRect (int x, int y, byte *pbitmap, int width, int height)
{
}

void D_EndDirectRect (int x, int y, int width, int height)
{
}
