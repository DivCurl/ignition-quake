/*
Copyright (C) 1996-1997 Id Software, Inc.
Copyright (C) 2026 Mike Dillmann (DivCurl)
Headless input driver for Ignition Quake, based on id's in_null.c and in_win.c.

This program is free software; you can redistribute it and/or
modify it under the terms of the GNU General Public License
as published by the Free Software Foundation; either version 2
of the License, or (at your option) any later version.
*/
// in_headless.c -- mouse movement from the host (pointer lock in the browser),
// applied the way in_win.c's IN_MouseMove does. Buttons and the wheel arrive as
// key events (K_MOUSE1..3, K_MWHEELUP/DOWN) through qk_key.

#include "quakedef.h"

#define QK_EXPORT(name) __attribute__((export_name(name)))

static cvar_t m_filter = {"m_filter", "0"};

static int mx_accum, my_accum;
static int old_mouse_x, old_mouse_y;

// Mouse movement in pixels since the last call; added up until the next IN_Move.
QK_EXPORT("qk_mouse")
void qk_mouse (int dx, int dy)
{
	mx_accum += dx;
	my_accum += dy;
}

void IN_Init (void)
{
	Cvar_RegisterVariable (&m_filter);
}

void IN_Shutdown (void)
{
}

void IN_Commands (void)
{
}

static void IN_MouseMove (usercmd_t *cmd)
{
	int mx, my;
	float mouse_x, mouse_y;

	mx = mx_accum;
	my = my_accum;
	mx_accum = 0;
	my_accum = 0;

	if (m_filter.value)
	{
		mouse_x = (mx + old_mouse_x) * 0.5;
		mouse_y = (my + old_mouse_y) * 0.5;
	}
	else
	{
		mouse_x = mx;
		mouse_y = my;
	}
	old_mouse_x = mx;
	old_mouse_y = my;

	mouse_x *= sensitivity.value;
	mouse_y *= sensitivity.value;

// add mouse X/Y movement to cmd
	if ( (in_strafe.state & 1) || (lookstrafe.value && (in_mlook.state & 1) ))
		cmd->sidemove += m_side.value * mouse_x;
	else
		cl.viewangles[YAW] -= m_yaw.value * mouse_x;

	if (in_mlook.state & 1)
		V_StopPitchDrift ();

	if ( (in_mlook.state & 1) && !(in_strafe.state & 1))
	{
		cl.viewangles[PITCH] += m_pitch.value * mouse_y;
		if (cl.viewangles[PITCH] > 80)
			cl.viewangles[PITCH] = 80;
		if (cl.viewangles[PITCH] < -70)
			cl.viewangles[PITCH] = -70;
	}
	else
	{
		if ((in_strafe.state & 1) && noclip_anglehack)
			cmd->upmove -= m_forward.value * mouse_y;
		else
			cmd->forwardmove -= m_forward.value * mouse_y;
	}
}

void IN_Move (usercmd_t *cmd)
{
	IN_MouseMove (cmd);
}
