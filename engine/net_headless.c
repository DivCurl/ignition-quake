/*
 * Copyright (C) 1996-1997 Id Software, Inc.
 * Copyright (C) 2026 Mike Dillmann (DivCurl)
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * as published by the Free Software Foundation; either version 2
 * of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 *
 * See the GNU General Public License for more details.
 */

// net_headless.c -- network drivers for the gateway's network: engines inside the gateway JVM,
// and browser clients that join them over a WebSocket.
//
// Replaces net_bsd.c. As there, the drivers are Loopback (a local game) and Datagram (net_dgrm.c:
// connections, reliable and unreliable messages), which runs over one LAN driver. Instead of UDP
// (net_udp.c), that LAN driver hands packets to the host: on the gateway, Java routes them between
// engines in the same JVM; in a browser, the page sends them to the gateway over its WebSocket.
// Each engine or page has its own address 10.x.y.z. Addresses and ports work as UDP's do, so
// connect, status, kick and ban work unchanged.

#include "quakedef.h"
#include "net_loop.h"
#include "net_dgrm.h"

// ── Host imports (headless-renderer NetHub) ─────────────────────────────────

#ifdef __EMSCRIPTEN__

// In the browser the page's WebSocket to the gateway stands in for the host: client/web/qnet.js
// keeps the sockets and their packets, and the gateway makes the page a host on its network.
#include <emscripten.h>

EM_JS(int, hn_myaddr, (void), { return Module.qnet.myaddr(); });
EM_JS(int, hn_open, (int port), { return Module.qnet.open(port); });
EM_JS(void, hn_close, (int sock), { Module.qnet.close(sock); });
EM_JS(int, hn_port, (int sock), { return Module.qnet.port(sock); });
EM_JS(int, hn_send, (int sock, int addr, int port, unsigned char *buf, int len), {
	return Module.qnet.send(sock, addr, port, HEAPU8.slice(buf, buf + len));
});
EM_JS(int, hn_recv, (int sock, unsigned char *buf, int len, int *from), {
	var p = Module.qnet.recv(sock);
	if (!p) return 0;
	var n = Math.min(p.data.length, len);
	HEAPU8.set(p.data.subarray(0, n), buf);
	HEAP32[from >> 2] = p.addr;
	HEAP32[(from >> 2) + 1] = p.port;
	return n;
});
EM_JS(int, hn_pending, (int sock), { return Module.qnet.pending(sock); });

#else

#define HN_IMPORT(n) __attribute__((import_module("quake_net"), import_name(n)))

HN_IMPORT("myaddr")  int  hn_myaddr (void);                        // this engine's address
HN_IMPORT("open")    int  hn_open (int port);                      // 0 = any free port; -1 if taken
HN_IMPORT("close")   void hn_close (int sock);
HN_IMPORT("port")    int  hn_port (int sock);                      // the port a socket is bound to
HN_IMPORT("send")    int  hn_send (int sock, int addr, int port, byte *buf, int len);   // addr -1 = broadcast
HN_IMPORT("recv")    int  hn_recv (int sock, byte *buf, int len, int *from);           // from[0] addr, from[1] port; 0 = none
HN_IMPORT("pending") int  hn_pending (int sock);                   // packets waiting

#endif

// ── LAN driver ──────────────────────────────────────────────────────────────

extern cvar_t hostname;

static int net_acceptsocket = -1;	// socket for fielding new connections
static int net_controlsocket = -1;
static int myAddr;

// A qsockaddr laid out like a sockaddr_in: family, port and address in network byte order
#define HN_AF 2

static int HN_GetPort (struct qsockaddr *a) { return (a->sa_data[0] << 8) | a->sa_data[1]; }

static int HN_GetHost (struct qsockaddr *a)
{
	return (a->sa_data[2] << 24) | (a->sa_data[3] << 16) | (a->sa_data[4] << 8) | a->sa_data[5];
}

static void HN_SetAddr (struct qsockaddr *a, int host, int port)
{
	Q_memset (a, 0, sizeof(struct qsockaddr));
	a->sa_family = HN_AF;
	a->sa_data[0] = (port >> 8) & 0xff;
	a->sa_data[1] = port & 0xff;
	a->sa_data[2] = (host >> 24) & 0xff;
	a->sa_data[3] = (host >> 16) & 0xff;
	a->sa_data[4] = (host >> 8) & 0xff;
	a->sa_data[5] = host & 0xff;
}

int HN_OpenSocket (int port)
{
	return hn_open (port);
}

int HN_CloseSocket (int socket)
{
	hn_close (socket);
	return 0;
}

char *HN_AddrToString (struct qsockaddr *addr)
{
	static char buffer[22];
	int h = HN_GetHost (addr);

	sprintf (buffer, "%d.%d.%d.%d:%d", (h >> 24) & 0xff, (h >> 16) & 0xff, (h >> 8) & 0xff, h & 0xff, HN_GetPort (addr));
	return buffer;
}

int HN_GetSocketAddr (int socket, struct qsockaddr *addr)
{
	HN_SetAddr (addr, myAddr, hn_port (socket));
	return 0;
}

int HN_Init (void)
{
	struct qsockaddr addr;
	char *colon;

	if (COM_CheckParm ("-nolan"))
		return -1;

	myAddr = hn_myaddr ();
	if (Q_strcmp (hostname.string, "UNNAMED") == 0)
		Cvar_Set ("hostname", "Ignition");

	if ((net_controlsocket = HN_OpenSocket (0)) == -1)
		Sys_Error ("HN_Init: Unable to open control socket\n");

	HN_GetSocketAddr (net_controlsocket, &addr);
	Q_strcpy (my_tcpip_address, HN_AddrToString (&addr));
	colon = Q_strrchr (my_tcpip_address, ':');
	if (colon)
		*colon = 0;

	Con_Printf ("Gateway network initialized (%s)\n", my_tcpip_address);
	tcpipAvailable = true;
	return net_controlsocket;
}

void HN_Listen (qboolean state)
{
	if (state)
	{
		if (net_acceptsocket != -1)
			return;
		if ((net_acceptsocket = HN_OpenSocket (net_hostport)) == -1)
			Sys_Error ("HN_Listen: Unable to open accept socket\n");
		return;
	}
	if (net_acceptsocket == -1)
		return;
	HN_CloseSocket (net_acceptsocket);
	net_acceptsocket = -1;
}

void HN_Shutdown (void)
{
	HN_Listen (false);
	if (net_controlsocket != -1)
		HN_CloseSocket (net_controlsocket);
	net_controlsocket = -1;
}

int HN_Connect (int socket, struct qsockaddr *addr)
{
	return 0;
}

int HN_CheckNewConnections (void)
{
	if (net_acceptsocket == -1)
		return -1;
	return hn_pending (net_acceptsocket) > 0 ? net_acceptsocket : -1;
}

int HN_Read (int socket, byte *buf, int len, struct qsockaddr *addr)
{
	int from[2];
	int n = hn_recv (socket, buf, len, from);

	if (n > 0)
		HN_SetAddr (addr, from[0], from[1]);
	return n;
}

int HN_Write (int socket, byte *buf, int len, struct qsockaddr *addr)
{
	return hn_send (socket, HN_GetHost (addr), HN_GetPort (addr), buf, len);
}

int HN_Broadcast (int socket, byte *buf, int len)
{
	return hn_send (socket, -1, net_hostport, buf, len);
}

int HN_StringToAddr (char *string, struct qsockaddr *addr)
{
	int ha1 = 0, ha2 = 0, ha3 = 0, ha4 = 0, hp = 0;

	sscanf (string, "%d.%d.%d.%d:%d", &ha1, &ha2, &ha3, &ha4, &hp);
	HN_SetAddr (addr, (ha1 << 24) | (ha2 << 16) | (ha3 << 8) | ha4, hp);
	return 0;
}

int HN_GetNameFromAddr (struct qsockaddr *addr, char *name)
{
	Q_strcpy (name, HN_AddrToString (addr));
	return 0;
}

// "10.0.0.5", "10.0.0.5:26001", or a partial address as net_udp.c's PartialIPAddress takes it:
// the missing leading parts come from this engine's own address ("5" is 10.0.0.5).
int HN_GetAddrFromName (char *name, struct qsockaddr *addr)
{
	int parts[4], n = 0, port = net_hostport, host, i;
	char *p = name;

	if (*p < '0' || *p > '9')
		return -1;
	while (n < 4)
	{
		if (*p < '0' || *p > '9')
			return -1;
		parts[n] = 0;
		while (*p >= '0' && *p <= '9')
			parts[n] = parts[n] * 10 + (*p++ - '0');
		if (parts[n] > 255)
			return -1;
		n++;
		if (*p != '.')
			break;
		p++;
	}
	if (*p == ':')
		port = Q_atoi (p + 1);
	else if (*p)
		return -1;

	host = myAddr;
	for (i = 0; i < n; i++)
	{
		int shift = 8 * (n - 1 - i);
		host = (host & ~(0xff << shift)) | (parts[i] << shift);
	}
	HN_SetAddr (addr, host, port);
	return 0;
}

int HN_AddrCompare (struct qsockaddr *addr1, struct qsockaddr *addr2)
{
	if (addr1->sa_family != addr2->sa_family)
		return -1;
	if (HN_GetHost (addr1) != HN_GetHost (addr2))
		return -1;
	if (HN_GetPort (addr1) != HN_GetPort (addr2))
		return 1;
	return 0;
}

int HN_GetSocketPort (struct qsockaddr *addr)
{
	return HN_GetPort (addr);
}

int HN_SetSocketPort (struct qsockaddr *addr, int port)
{
	addr->sa_data[0] = (port >> 8) & 0xff;
	addr->sa_data[1] = port & 0xff;
	return 0;
}

// ── Driver tables (as net_bsd.c) ────────────────────────────────────────────

net_driver_t net_drivers[MAX_NET_DRIVERS] =
{
	{
	"Loopback",
	false,
	Loop_Init,
	Loop_Listen,
	Loop_SearchForHosts,
	Loop_Connect,
	Loop_CheckNewConnections,
	Loop_GetMessage,
	Loop_SendMessage,
	Loop_SendUnreliableMessage,
	Loop_CanSendMessage,
	Loop_CanSendUnreliableMessage,
	Loop_Close,
	Loop_Shutdown
	}
	,
	{
	"Datagram",
	false,
	Datagram_Init,
	Datagram_Listen,
	Datagram_SearchForHosts,
	Datagram_Connect,
	Datagram_CheckNewConnections,
	Datagram_GetMessage,
	Datagram_SendMessage,
	Datagram_SendUnreliableMessage,
	Datagram_CanSendMessage,
	Datagram_CanSendUnreliableMessage,
	Datagram_Close,
	Datagram_Shutdown
	}
};

int net_numdrivers = 2;

net_landriver_t net_landrivers[MAX_NET_DRIVERS] =
{
	{
	"Gateway",
	false,
	0,
	HN_Init,
	HN_Shutdown,
	HN_Listen,
	HN_OpenSocket,
	HN_CloseSocket,
	HN_Connect,
	HN_CheckNewConnections,
	HN_Read,
	HN_Write,
	HN_Broadcast,
	HN_AddrToString,
	HN_StringToAddr,
	HN_GetSocketAddr,
	HN_GetNameFromAddr,
	HN_GetAddrFromName,
	HN_AddrCompare,
	HN_GetSocketPort,
	HN_SetSocketPort
	}
};

int net_numlandrivers = 1;
