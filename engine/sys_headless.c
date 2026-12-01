/*
Copyright (C) 1996-1997 Id Software, Inc.
Copyright (C) 2026 Mike Dillmann (DivCurl)
Headless WASI system driver for Ignition Quake, based on id's sys_null.c.

This program is free software; you can redistribute it and/or
modify it under the terms of the GNU General Public License
as published by the Free Software Foundation; either version 2
of the License, or (at your option) any later version.
*/
// sys_headless.c -- system driver for running WinQuake as a WASI reactor module.
// The host (Java/Chicory) drives the engine through the qk_* exports.

#include "quakedef.h"
#include <errno.h>
#include <time.h>
#include <sys/stat.h>
#include <dirent.h>
#include <wasi/api.h>

#define QK_EXPORT(name) __attribute__((export_name(name)))

qboolean isDedicated;	// a client with a local server, never a dedicated server

/*
===============================================================================

FILE IO

===============================================================================
*/

#define MAX_HANDLES 32
static FILE *sys_handles[MAX_HANDLES];

static int findhandle (void)
{
	int i;

	for (i = 1; i < MAX_HANDLES; i++)
		if (!sys_handles[i])
			return i;
	Sys_Error ("out of handles");
	return -1;
}

static int filelength (FILE *f)
{
	int pos, end;

	pos = ftell (f);
	fseek (f, 0, SEEK_END);
	end = ftell (f);
	fseek (f, pos, SEEK_SET);
	return end;
}

// Finds path with each component matched in any case (as on Windows), so an install with
// Id1/PAK0.PAK works on a case-sensitive host. The first component is the WASI mount point
// (/quake, /user) and must match exactly. Writes "path as found" into out; false if missing.
static qboolean HL_FindAnyCase (const char *path, char *out, int size)
{
	char			comp[MAX_OSPATH];
	const char		*p = path;
	int				n, len = 0;
	DIR				*dir;
	struct dirent	*e;
	qboolean		first = true, found;

	out[0] = 0;
	while (*p)
	{
		while (*p == '/')
			p++;
		if (!*p)
			break;
		for (n = 0; p[n] && p[n] != '/' && n < MAX_OSPATH - 1; n++)
			comp[n] = p[n];
		comp[n] = 0;
		p += n;

		found = false;
		if (first)
			found = true;	// the mount point
		else if ((dir = opendir (out)) != NULL)
		{
			while ((e = readdir (dir)) != NULL)
			{
				if (!Q_strcasecmp (e->d_name, comp))
				{
					Q_strcpy (comp, e->d_name);
					found = true;
					break;
				}
			}
			closedir (dir);
		}
		if (!found || len + 1 + (int)strlen (comp) >= size)
			return false;
		out[len++] = '/';
		Q_strcpy (out + len, comp);
		len += strlen (comp);
		first = false;
	}
	return len > 0;
}

// Every fopen in the engine comes here (linked with --wrap=fopen, see build-engine.sh): id's
// code also opens files directly, such as COM_FindFile re-opening a pak by name. A read that
// fails is retried with the name matched in any case.
FILE *__real_fopen (const char *path, const char *mode);

FILE *__wrap_fopen (const char *path, const char *mode)
{
	char	fixed[MAX_OSPATH];
	FILE	*f = __real_fopen (path, mode);

	if (!f && mode[0] == 'r' && HL_FindAnyCase (path, fixed, sizeof (fixed)))
		f = __real_fopen (fixed, mode);
	return f;
}

static FILE *HL_OpenRead (char *path)
{
	return fopen (path, "rb");
}

int Sys_FileOpenRead (char *path, int *hndl)
{
	FILE *f;
	int i;

	i = findhandle ();
	f = HL_OpenRead (path);
	if (!f)
	{
		*hndl = -1;
		return -1;
	}
	sys_handles[i] = f;
	*hndl = i;
	return filelength (f);
}

int Sys_FileOpenWrite (char *path)
{
	FILE *f;
	int i;

	i = findhandle ();
	f = fopen (path, "wb");
	if (!f)
		Sys_Error ("Error opening %s: %s", path, strerror (errno));
	sys_handles[i] = f;
	return i;
}

void Sys_FileClose (int handle)
{
	fclose (sys_handles[handle]);
	sys_handles[handle] = NULL;
}

void Sys_FileSeek (int handle, int position)
{
	fseek (sys_handles[handle], position, SEEK_SET);
}

int Sys_FileRead (int handle, void *dest, int count)
{
	return fread (dest, 1, count, sys_handles[handle]);
}

int Sys_FileWrite (int handle, void *data, int count)
{
	return fwrite (data, 1, count, sys_handles[handle]);
}

int Sys_FileTime (char *path)
{
	struct stat st;
	FILE *f;

	if (stat (path, &st) == 0)
		return (int)st.st_mtime;

	// Chicory's WASI stat reads "unix:*" attributes, which Windows hosts don't have
	// (ENOTSUP), and the name may differ in case. The engine only checks for -1, so fall back
	// to sys_null.c's open test.
	f = HL_OpenRead (path);
	if (!f)
		return -1;
	fclose (f);
	return 1;
}

void Sys_mkdir (char *path)
{
	mkdir (path, 0777);
}

/*
===============================================================================

SYSTEM IO

===============================================================================
*/

void Sys_MakeCodeWriteable (unsigned long startaddr, unsigned long length)
{
}

void Sys_DebugLog (char *file, char *fmt, ...)
{
}

void Sys_Error (char *error, ...)
{
	va_list argptr;

	fprintf (stderr, "Sys_Error: ");
	va_start (argptr, error);
	vfprintf (stderr, error, argptr);
	va_end (argptr);
	fprintf (stderr, "\n");
	fflush (stdout);
	fflush (stderr);
	exit (1);	// WASI proc_exit: the host sees an exit exception, not a JVM exit
}

void Sys_Printf (char *fmt, ...)
{
	va_list argptr;

	va_start (argptr, fmt);
	vprintf (fmt, argptr);
	va_end (argptr);
}

void Sys_Quit (void)
{
	Host_Shutdown ();	// as sys_win.c: writes config.cfg (to the user dir with -userdir)
	fflush (stdout);
	exit (0);
}

double Sys_FloatTime (void)
{
	static double start = -1;
	struct timespec ts;
	double t;

	clock_gettime (CLOCK_MONOTONIC, &ts);
	t = ts.tv_sec + ts.tv_nsec * 1e-9;
	if (start < 0)
		start = t - 1.0;	// start at 1.0 like the other drivers do in practice
	return t - start;
}

char *Sys_ConsoleInput (void)
{
	return NULL;
}

void Sys_Sleep (void)
{
}

void Sys_SendKeyEvents (void)
{
}

void Sys_HighFPPrecision (void)
{
}

void Sys_LowFPPrecision (void)
{
}

void Sys_SetFPCW (void)
{
}

/*
===============================================================================

HOST INTERFACE (exports)

===============================================================================
*/

extern void VID_HeadlessSetSize (int width, int height);
extern byte vid_curpal[768];

static quakeparms_t parms;
static double oldtime;
static int initialized;

#define MAX_ARGS 64
static char *argv_ptrs[MAX_ARGS + 1];
static char *argv_buf;

// Read the WASI command-line arguments (a reactor has no main to receive them).
static int read_args (void)
{
	__wasi_size_t argc, bufsize;

	if (__wasi_args_sizes_get (&argc, &bufsize) != 0 || argc == 0)
	{
		argv_ptrs[0] = "quake";
		return 1;
	}
	if (argc > MAX_ARGS)
		argc = MAX_ARGS;
	{
		char **tmp = malloc ((argc + 1) * sizeof (char *));
		argv_buf = malloc (bufsize);
		__wasi_args_get ((uint8_t **)tmp, (uint8_t *)argv_buf);
		memcpy (argv_ptrs, tmp, argc * sizeof (char *));
		free (tmp);
	}
	return (int)argc;
}

// Initialize the engine at the given resolution with mem_mb of hunk memory.
// Engine options (+map, -basedir, timedemo ...) come from the WASI arguments.
QK_EXPORT("qk_init")
int qk_init (int width, int height, int mem_mb)
{
	int argc, t;

	if (initialized)
		return -1;

	argc = read_args ();
	COM_InitArgv (argc, argv_ptrs);

	parms.memsize = (mem_mb > 0 ? mem_mb : 16) * 1024 * 1024;
	if ((t = COM_CheckParm ("-mem")) != 0 && t + 1 < com_argc)
		parms.memsize = Q_atoi (com_argv[t + 1]) * 1024 * 1024;
	parms.membase = malloc (parms.memsize);
	if (!parms.membase)
		Sys_Error ("Not enough memory for %d byte hunk", parms.memsize);
	parms.basedir = "/quake";
	parms.argc = com_argc;
	parms.argv = com_argv;

	VID_HeadlessSetSize (width, height);

	Host_Init (&parms);
	oldtime = Sys_FloatTime () - 0.1;
	initialized = 1;
	return 0;
}

// Run one host frame using real elapsed time (as sys_linux.c's main loop does).
// Returns host_framecount; it only advances when the engine actually ran a frame
// (Host_FilterTime caps the rate at 72 Hz outside of timedemo).
QK_EXPORT("qk_frame")
int qk_frame (void)
{
	double newtime = Sys_FloatTime ();
	Host_Frame (newtime - oldtime);
	oldtime = newtime;
	return host_framecount;
}

QK_EXPORT("qk_framebuffer") byte *qk_framebuffer (void) { return vid.buffer; }
QK_EXPORT("qk_width") int qk_width (void) { return vid.width; }
QK_EXPORT("qk_height") int qk_height (void) { return vid.height; }
QK_EXPORT("qk_rowbytes") int qk_rowbytes (void) { return vid.rowbytes; }
QK_EXPORT("qk_palette") byte *qk_palette (void) { return vid_curpal; }

// 1 while a timedemo is running, so the host can tell when the benchmark ends.
QK_EXPORT("qk_timedemo") int qk_timedemo (void) { return cls.timedemo; }
QK_EXPORT("qk_demoplayback") int qk_demoplayback (void) { return cls.demoplayback; }

// True while a map loads (the loading plaque is up and nothing is drawn)
QK_EXPORT("qk_loading") int qk_loading (void) { return scr_disabled_for_loading; }

// Multiplayer: a match server's state, for the start page
QK_EXPORT("qk_sv_map") char *qk_sv_map (void) { return sv.active ? sv.name : ""; }
QK_EXPORT("qk_sv_maxplayers") int qk_sv_maxplayers (void) { return svs.maxclients; }

// Player slot i: its name, or 0 when the slot is empty or still connecting
QK_EXPORT("qk_sv_player_name")
char *qk_sv_player_name (int i)
{
	if (!sv.active || i < 0 || i >= svs.maxclients || !svs.clients[i].active || !svs.clients[i].spawned)
		return 0;
	return svs.clients[i].name;
}

QK_EXPORT("qk_sv_player_frags")
int qk_sv_player_frags (int i)
{
	if (!sv.active || i < 0 || i >= svs.maxclients || !svs.clients[i].active || !svs.clients[i].edict)
		return 0;
	return (int) svs.clients[i].edict->v.frags;
}

// A client: true while connected to a server (not playing a demo)
QK_EXPORT("qk_cl_connected")
int qk_cl_connected (void)
{
	return cls.state == ca_connected && !cls.demoplayback && cls.netcon != NULL;
}

QK_EXPORT("qk_key")
void qk_key (int key, int down)
{
	Key_Event (key, down ? true : false);
}

// Append console text (must end with a newline to execute).
QK_EXPORT("qk_cmd")
void qk_cmd (char *text)
{
	Cbuf_AddText (text);
}

// The host ends a game that is still running (End Game, idle cleanup): shut down as Quit would,
// which writes config.cfg. Safe to call more than once (Host_Shutdown guards itself).
QK_EXPORT("qk_shutdown")
void qk_shutdown (void)
{
	if (initialized)
		Host_Shutdown ();
}

QK_EXPORT("qk_alloc") void *qk_alloc (int size) { return malloc (size); }
QK_EXPORT("qk_free") void qk_free (void *p) { free (p); }
