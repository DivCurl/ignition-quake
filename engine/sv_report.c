/*
Copyright (C) 2026 Mike Dillmann (DivCurl)

This program is free software; you can redistribute it and/or
modify it under the terms of the GNU General Public License
as published by the Free Software Foundation; either version 2
of the License, or (at your option) any later version. (Compiled with
id's WinQuake, which is GPL v2 or later: see CREDITS.md.)
*/
// sv_report.c -- the server's game as a short text report for the gateway (qk_sv_report): the
// level, each player in it, the monsters near them, and the deaths since the last report. The
// game's rules are id's QuakeC (progs.dat), not ours to change, so the deaths are seen where the
// engine enters a QuakeC function (engine patch 12 calls SVR_Enter): Killed (a player or a
// monster died) and ClientKill (the kill command). Nothing here changes the game's state.
// Also the console command ign_say: a line from the gateway in every player's chat area.
//
// The report: one line per item, fields separated by tabs, numbers in the game's units (map
// units, degrees, seconds):
//   L  time  killed_monsters  total_monsters  found_secrets  total_secrets  maxclients  intermission  map  level_name
//   P  slot  address  alive  health  armor  armor_name  weapon  ammo  ammo_name  frags
//      x  y  z  yaw  pitch  speed  shells  nails  rockets  cells  firing
//   M  x  y  class                           (a live monster within RADAR_RANGE of a player)
//   K  slot  class                           (a player killed a monster; slot -1: something else did)
//   O  victim  attacker  weapon  class  watertype   (a player died; attacker -1: not a player, class
//                                             says what; weapon: the attacking player's; the kill
//                                             command: attacker = victim, class "suicide")
//   D  dropped                               (events lost since the last report: the queue was full)

#include "quakedef.h"

ddef_t *ED_FindGlobal (char *name);			// pr_edict.c
dfunction_t *ED_FindFunction (char *name);

#define EVENTS 64
#define EVENT_LEN 96
#define RADAR_RANGE 2048
#define RADAR_MAX 32
#define REPORT_SIZE 16384

static char events[EVENTS][EVENT_LEN];
static int event_head, event_count, events_dropped;
static char report[REPORT_SIZE];

// The QuakeC functions watched and the globals read, found again for each progs loaded
static dprograms_t *svr_progs;
static dfunction_t *svr_killed, *svr_clientkill;
static int svr_intermission = -1;

static void SVR_Resolve (void)
{
	ddef_t *d;

	svr_progs = progs;
	svr_killed = ED_FindFunction ("Killed");
	svr_clientkill = ED_FindFunction ("ClientKill");
	d = ED_FindGlobal ("intermission_running");
	svr_intermission = d ? d->ofs : -1;
}

static void SVR_Event (const char *text)
{
	int i;

	if (event_count == EVENTS)
	{
		// full: the oldest goes
		event_head = (event_head + 1) % EVENTS;
		event_count--;
		events_dropped++;
	}
	i = (event_head + event_count) % EVENTS;
	Q_strncpy (events[i], (char *) text, EVENT_LEN - 1);
	events[i][EVENT_LEN - 1] = 0;
	event_count++;
}

// A player's slot, or -1 for anything else
static int SVR_Slot (edict_t *ent)
{
	int n;

	if (!ent || !sv.edicts)
		return -1;
	n = NUM_FOR_EDICT (ent);
	return n >= 1 && n <= svs.maxclients ? n - 1 : -1;
}

// A class name for the report: letters, digits and _ only
static const char *SVR_Class (edict_t *ent)
{
	static char buf[40];
	const char *s = ent && ent->v.classname ? pr_strings + ent->v.classname : "";
	int n = 0;

	for (; *s && n < (int) sizeof (buf) - 1; s++)
		if ((*s >= 'a' && *s <= 'z') || (*s >= 'A' && *s <= 'Z') || (*s >= '0' && *s <= '9') || *s == '_')
			buf[n++] = *s;
	buf[n] = 0;
	return n ? buf : "unknown";
}

// Engine patch 12: the engine enters a QuakeC function (its parameters are in OFS_PARM0...)
void SVR_Enter (dfunction_t *f)
{
	char text[EVENT_LEN];

	if (progs != svr_progs)
		SVR_Resolve ();
	if (!f || !sv.active)
		return;
	if (f == svr_killed)
	{
		// Killed (entity targ, entity attacker)
		edict_t *targ = G_EDICT (OFS_PARM0), *attacker = G_EDICT (OFS_PARM1);
		int victim = SVR_Slot (targ), slot = SVR_Slot (attacker);

		if (victim >= 0)
		{
			snprintf (text, sizeof (text), "O\t%d\t%d\t%d\t%s\t%d", victim, slot,
				slot >= 0 ? (int) attacker->v.weapon : 0, SVR_Class (attacker), (int) targ->v.watertype);
			SVR_Event (text);
		}
		else if ((int) targ->v.flags & FL_MONSTER)
		{
			snprintf (text, sizeof (text), "K\t%d\t%s", slot, SVR_Class (targ));
			SVR_Event (text);
		}
	}
	else if (f == svr_clientkill)
	{
		// the kill command: self is the player
		int victim = SVR_Slot (PROG_TO_EDICT (pr_global_struct->self));

		if (victim >= 0)
		{
			snprintf (text, sizeof (text), "O\t%d\t%d\t0\tsuicide\t0", victim, victim);
			SVR_Event (text);
		}
	}
}

// Text without tabs, line breaks or anything past 7-bit ASCII (Quake's own colored letters too)
static void SVR_Clean (char *out, int size, const char *in)
{
	int n = 0;

	for (; in && *in && n < size - 1; in++)
	{
		unsigned char c = (unsigned char) *in & 0x7f;
		out[n++] = (c < ' ' || c == 0x7f) ? ' ' : (char) c;
	}
	out[n] = 0;
}

static int SVR_Append (int used, const char *fmt, ...)
{
	va_list ap;
	int n;

	if (used >= REPORT_SIZE - 1)
		return used;
	va_start (ap, fmt);
	n = vsnprintf (report + used, REPORT_SIZE - used, fmt, ap);
	va_end (ap);
	if (n < 0 || used + n >= REPORT_SIZE)
	{
		report[used] = 0;	// a line that doesn't fit is left out whole
		return REPORT_SIZE;
	}
	return used + n;
}

// The weapon in hand by the game's item bits (the mission packs number their own)
static const char *SVR_Weapon (int w, int ammo_bits)
{
	if (rogue)
	{
		switch (w)
		{
		case RIT_LAVA_NAILGUN: return "Lava Nailgun";
		case RIT_LAVA_SUPER_NAILGUN: return "Lava Super Nailgun";
		case RIT_MULTI_GRENADE: return "Multi-Grenade Launcher";
		case RIT_MULTI_ROCKET: return "Multi-Rocket Launcher";
		case RIT_PLASMA_GUN: return "Plasma Gun";
		}
		if (!ammo_bits)
			return "Axe";
	}
	if (hipnotic)
	{
		switch (w)
		{
		case HIT_PROXIMITY_GUN: return "Proximity Gun";
		case HIT_MJOLNIR: return "Mjolnir";
		case HIT_LASER_CANNON: return "Laser Cannon";
		}
	}
	switch (w)
	{
	case IT_AXE: return "Axe";
	case IT_SHOTGUN: return "Shotgun";
	case IT_SUPER_SHOTGUN: return "Super Shotgun";
	case IT_NAILGUN: return "Nailgun";
	case IT_SUPER_NAILGUN: return "Super Nailgun";
	case IT_GRENADE_LAUNCHER: return "Grenade Launcher";
	case IT_ROCKET_LAUNCHER: return "Rocket Launcher";
	case IT_LIGHTNING: return "Thunderbolt";
	}
	return w ? "Weapon" : "";
}

// The ammo the weapon in hand uses (the game marks it in the player's items), "" for none
static const char *SVR_AmmoName (int items)
{
	if (rogue)
	{
		if (items & RIT_LAVA_NAILS) return "Lava Nails";
		if (items & RIT_PLASMA_AMMO) return "Plasma";
		if (items & RIT_MULTI_ROCKETS) return "Multi-Rockets";
		if (items & RIT_SHELLS) return "Shells";
		if (items & RIT_NAILS) return "Nails";
		if (items & RIT_ROCKETS) return "Rockets";
		if (items & RIT_CELLS) return "Cells";
		return "";
	}
	if (items & IT_SHELLS) return "Shells";
	if (items & IT_NAILS) return "Nails";
	if (items & IT_ROCKETS) return "Rockets";
	if (items & IT_CELLS) return "Cells";
	return "";
}

static int SVR_AmmoBits (int items)
{
	return rogue ? items & (RIT_SHELLS | RIT_NAILS | RIT_ROCKETS | RIT_CELLS | RIT_LAVA_NAILS | RIT_PLASMA_AMMO | RIT_MULTI_ROCKETS)
		: items & (IT_SHELLS | IT_NAILS | IT_ROCKETS | IT_CELLS);
}

// The address a client connected from ("10.0.0.5"), without its port
static const char *SVR_Address (client_t *cl)
{
	static char buf[NET_NAMELEN];
	char *colon;

	if (!cl->netconnection)
		return "0.0.0.0";
	Q_strncpy (buf, cl->netconnection->address, NET_NAMELEN - 1);
	buf[NET_NAMELEN - 1] = 0;
	colon = Q_strrchr (buf, ':');
	if (colon)
		*colon = 0;
	return buf[0] ? buf : "0.0.0.0";
}

static const char *SVR_Report (void)
{
	char name[64], map[64];
	int used = 0, i, j, radar = 0;
	edict_t *ent;

	report[0] = 0;
	if (!sv.active || !sv.edicts || !pr_global_struct)
		return report;
	if (progs != svr_progs)
		SVR_Resolve ();

	SVR_Clean (name, sizeof (name), sv.edicts->v.message ? pr_strings + sv.edicts->v.message : "");
	SVR_Clean (map, sizeof (map), sv.name);
	used = SVR_Append (used, "L\t%.1f\t%d\t%d\t%d\t%d\t%d\t%d\t%s\t%s\n", sv.time,
		(int) pr_global_struct->killed_monsters, (int) pr_global_struct->total_monsters,
		(int) pr_global_struct->found_secrets, (int) pr_global_struct->total_secrets, svs.maxclients,
		svr_intermission >= 0 && ((float *) pr_globals)[svr_intermission] != 0, map, name);

	for (i = 0; i < svs.maxclients; i++)
	{
		client_t *cl = svs.clients + i;
		int items, alive;
		float armortype;
		const char *armor_name;

		if (!cl->active || !cl->spawned || !cl->edict)
			continue;
		ent = cl->edict;
		items = (int) ent->v.items;
		alive = ent->v.deadflag == DEAD_NO && ent->v.health > 0;
		armortype = ent->v.armortype;
		armor_name = ent->v.armorvalue <= 0 ? "" : armortype >= 0.75f ? "Red Armor"
			: armortype >= 0.55f ? "Yellow Armor" : "Green Armor";
		used = SVR_Append (used,
			"P\t%d\t%s\t%d\t%d\t%d\t%s\t%s\t%d\t%s\t%d\t%.0f\t%.0f\t%.0f\t%.1f\t%.1f\t%.0f"
			"\t%d\t%d\t%d\t%d\t%d\n",
			i, SVR_Address (cl), alive, (int) ent->v.health, (int) ent->v.armorvalue, armor_name,
			SVR_Weapon ((int) ent->v.weapon, SVR_AmmoBits (items)), (int) ent->v.currentammo,
			SVR_AmmoName (items), (int) ent->v.frags, ent->v.origin[0], ent->v.origin[1], ent->v.origin[2],
			ent->v.v_angle[YAW], ent->v.v_angle[PITCH],
			sqrt (ent->v.velocity[0] * ent->v.velocity[0] + ent->v.velocity[1] * ent->v.velocity[1]),
			(int) ent->v.ammo_shells, (int) ent->v.ammo_nails, (int) ent->v.ammo_rockets, (int) ent->v.ammo_cells,
			alive && ent->v.button0 != 0);
	}

	// Live monsters near any player, for the radar
	ent = NEXT_EDICT (sv.edicts);
	for (j = 1; j < sv.num_edicts && radar < RADAR_MAX; j++, ent = NEXT_EDICT (ent))
	{
		if (ent->free || !((int) ent->v.flags & FL_MONSTER) || ent->v.health <= 0 || ent->v.deadflag != DEAD_NO)
			continue;
		for (i = 0; i < svs.maxclients; i++)
		{
			client_t *cl = svs.clients + i;
			float dx, dy;

			if (!cl->active || !cl->spawned || !cl->edict)
				continue;
			dx = ent->v.origin[0] - cl->edict->v.origin[0];
			dy = ent->v.origin[1] - cl->edict->v.origin[1];
			if (dx * dx + dy * dy <= (float) RADAR_RANGE * RADAR_RANGE)
			{
				used = SVR_Append (used, "M\t%.0f\t%.0f\t%s\n", ent->v.origin[0], ent->v.origin[1], SVR_Class (ent));
				radar++;
				break;
			}
		}
	}

	for (; event_count > 0; event_count--)
	{
		used = SVR_Append (used, "%s\n", events[event_head]);
		event_head = (event_head + 1) % EVENTS;
	}
	if (events_dropped)
	{
		used = SVR_Append (used, "D\t%d\n", events_dropped);
		events_dropped = 0;
	}
	return report;
}

// The report (see the top of this file); "" while no level runs. Takes the events in it.
__attribute__((export_name("qk_sv_report")))
const char *qk_sv_report (void)
{
	return SVR_Report ();
}

// ign_say TEXT: a line in every player's chat area, as written, with the chat's sound (the
// gateway sends it already cleaned: no quotes, separators or line breaks)
static void SVR_Say_f (void)
{
	int i;
	client_t *cl;
	char *text;

	if (!sv.active || Cmd_Argc () < 2)
		return;
	text = Cmd_Args ();
	for (i = 0, cl = svs.clients; i < svs.maxclients; i++, cl++)
	{
		if (!cl->active || !cl->spawned)
			continue;
		MSG_WriteByte (&cl->message, svc_print);
		MSG_WriteString (&cl->message, va ("%c%s\n", 1, text));
	}
}

// In Host_Init, before the hunk's mark that every map goes back to (engine patch 12): a command
// added later would be lost with the hunk at the next map
void SVR_Init (void)
{
	Cmd_AddCommand ("ign_say", SVR_Say_f);
}
