/*
Copyright (C) 1996-1997 Id Software, Inc.
Copyright (C) 2026 Mike Dillmann (DivCurl)
Scaled 2D drawing for Ignition Quake, based on id's draw.c.

This program is free software; you can redistribute it and/or
modify it under the terms of the GNU General Public License
as published by the Free Software Foundation; either version 2
of the License, or (at your option) any later version.
*/
// draw_scaled.c -- the status bar, console, menus and messages at a whole-number scale.
//
// Software WinQuake draws 2D graphics 1:1 into the framebuffer, so at 640x480 and up they are
// small. GLQuake instead draws them in a smaller "virtual" 2D screen (-conwidth) scaled to the
// window. This does the same for the software renderer: while SCR_UpdateScreen draws 2D (between
// VID_Begin2D and VID_End2D), vid.width/height are the virtual size and the Draw_* routines in
// draw.c hand over to the scaled versions here, which write each virtual pixel as a
// draw_scale x draw_scale block. The 3D view keeps the full resolution.

#include "quakedef.h"

#define TRANSPARENT_PIXEL	255

int		draw_scale = 1;		// > 1 only while 2D drawing is scaled
int		vid_2dscale = 1;	// chosen at VID_Init (vid_headless.c)
int		vid_realwidth, vid_realheight;

static qboolean	in2d;

extern byte		*draw_chars;
extern qpic_t	*draw_backtile;

void VID_Begin2D (void)
{
	if (vid_2dscale <= 1 || in2d)
		return;
	in2d = true;
	draw_scale = vid_2dscale;
	vid.width = vid.conwidth = vid_realwidth / vid_2dscale;
	vid.height = vid.conheight = vid_realheight / vid_2dscale;
}

void VID_End2D (void)
{
	if (!in2d)
		return;
	in2d = false;
	draw_scale = 1;
	vid.width = vid.conwidth = vid_realwidth;
	vid.height = vid.conheight = vid_realheight;
}

// One virtual pixel as a draw_scale x draw_scale block.
static void PutBlock (int vx, int vy, byte c)
{
	int		s = draw_scale, j;
	byte	*dest = vid.buffer + vy * s * vid.rowbytes + vx * s;

	for (j = 0 ; j < s ; j++, dest += vid.rowbytes)
		memset (dest, c, s);
}

// Copies a w x h block of palette indexes to virtual (x, y), clipped to the virtual screen.
static void ScaledBlit (int x, int y, int w, int h, byte *src, int stride, int transparent, byte *translate)
{
	int		i, j, vx, vy, c;

	for (j = 0 ; j < h ; j++)
	{
		vy = y + j;
		if (vy < 0 || vy >= (int)vid.height)
			continue;
		for (i = 0 ; i < w ; i++)
		{
			vx = x + i;
			if (vx < 0 || vx >= (int)vid.width)
				continue;
			c = src[j * stride + i];
			if (c == transparent)
				continue;
			PutBlock (vx, vy, (byte)(translate ? translate[c] : c));
		}
	}
}

void Draw_ScaledCharacter (int x, int y, int num)
{
	num &= 255;
	if (num == 32)
		return;		// space
	ScaledBlit (x, y, 8, 8, draw_chars + ((num >> 4) << 10) + ((num & 15) << 3), 128, 0, NULL);
}

void Draw_ScaledPic (int x, int y, qpic_t *pic)
{
	ScaledBlit (x, y, pic->width, pic->height, pic->data, pic->width, -1, NULL);
}

void Draw_ScaledTransPic (int x, int y, qpic_t *pic)
{
	ScaledBlit (x, y, pic->width, pic->height, pic->data, pic->width, TRANSPARENT_PIXEL, NULL);
}

void Draw_ScaledTransPicTranslate (int x, int y, qpic_t *pic, byte *translation)
{
	ScaledBlit (x, y, pic->width, pic->height, pic->data, pic->width, TRANSPARENT_PIXEL, translation);
}

// conback is 320x200, stretched to the virtual screen as Draw_ConsoleBackground does.
void Draw_ScaledConsoleBackground (qpic_t *conback, int lines)
{
	int		x, y, v;
	byte	*src;

	for (y = 0 ; y < lines && y < (int)vid.height ; y++)
	{
		v = (vid.conheight - lines + y) * 200 / vid.conheight;
		src = conback->data + v * 320;
		for (x = 0 ; x < (int)vid.width ; x++)
			PutBlock (x, y, src[x * 320 / vid.width]);
	}
}

void Draw_ScaledTileClear (int x, int y, int w, int h)
{
	int		vx, vy;
	byte	*tile = draw_backtile->data;

	for (vy = y ; vy < y + h ; vy++)
	{
		if (vy < 0 || vy >= (int)vid.height)
			continue;
		for (vx = x ; vx < x + w ; vx++)
		{
			if (vx < 0 || vx >= (int)vid.width)
				continue;
			PutBlock (vx, vy, tile[((vy & 63) << 6) + (vx & 63)]);
		}
	}
}

void Draw_ScaledFill (int x, int y, int w, int h, int c)
{
	int		vx, vy;

	for (vy = y ; vy < y + h ; vy++)
	{
		if (vy < 0 || vy >= (int)vid.height)
			continue;
		for (vx = x ; vx < x + w ; vx++)
		{
			if (vx >= 0 && vx < (int)vid.width)
				PutBlock (vx, vy, (byte)c);
		}
	}
}

// Darkens the whole real screen with the same dither as Draw_FadeScreen, in virtual pixels.
void Draw_ScaledFadeScreen (void)
{
	int		x, y, t;
	byte	*pbuf;

	for (y = 0 ; y < vid_realheight ; y++)
	{
		pbuf = vid.buffer + vid.rowbytes * y;
		t = ((y / draw_scale) & 1) << 1;
		for (x = 0 ; x < vid_realwidth ; x++)
		{
			if (((x / draw_scale) & 3) != t)
				pbuf[x] = 0;
		}
	}
}
