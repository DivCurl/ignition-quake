# Copyright (C) 2026 Mike Dillmann (DivCurl)
# GNU General Public License v3 or later; see LICENSE.
#
# TIC-101's process and PI for Quake: the Lead Smelter (two first-order lags after a transport
# delay, heated by damage-weighted fire) with the player in MANUAL and a PI twin in AUTO, as
# DemoLoop.java runs them, sized for co-op on E1M1 with the shotgun. Quake has no reload: the
# actuator saturates when the player runs out of ammo (the axe fires no lead), so the human model
# carries a shell budget with pickups. It fires blasts toward a guessed rate with a reaction delay,
# gets into fights that empty the shotgun at its full rate whatever the setpoint, and dies now and
# then; the setpoint steps every 45 s. Prints each candidate's numbers: a blast's bump, a dry spell's
# dip, a rocket's overshoot, the ammo a minute of holding costs, and the player's and the twin's IAE
# and time in tolerance over 2 minutes.
#
#   python spike/demo/loop-tune.py
import random

DT = 0.05
T0, BAND, HI = 60.0, 2.0, 76.0
SHOT = 20.0          # %.s of heat per reference round: 100 % is 5 rounds a second
TICK = 0.2           # the plant's tick (the reports come 5 times a second): heat arrives in its steps
K, TAU1, TAU2, THETA0 = 0.6, 2.0, 8.0, 0.5
SG_DAMAGE, SG_COOLDOWN = 24.0, 0.5    # the shotgun: 6 pellets of 4 a shell, a blast every 0.5 s


def simc(k, tau1, tau2, theta0):
    """Skogestad's half rule to a first-order-plus-dead-time model, then SIMC with tau_c = theta."""
    tau = tau2 + tau1 / 2.0
    theta = theta0 + tau1 / 2.0 + TICK / 2.0
    kc = tau / (k * 2 * theta)
    ti = min(tau, 8 * theta)
    return kc, ti, tau, theta


class Plant:
    def __init__(self, sp):
        self.x1 = self.x2 = (sp - T0) / K
        self.queue, self.pending = [], 0.0

    def pv(self):
        return T0 + K * self.x2

    def step(self, t, heat):
        self.pending += heat
        if abs(t / TICK - round(t / TICK)) < 1e-6:   # the plant's tick takes what came in
            if self.pending:
                self.queue.append((t + THETA0, self.pending))
            self.pending = 0.0
        due = sum(h for (td, h) in self.queue if td <= t + 1e-9)
        self.queue = [(td, h) for (td, h) in self.queue if td > t + 1e-9]
        self.x1 += -self.x1 * DT / TAU1 + due / TAU1
        self.x2 += (self.x1 - self.x2) * DT / TAU2


def run(round_dmg, seed=3, secs=600.0, shells0=25, pickup=(20, 25.0, 45.0)):
    """The player with the shotgun and a shell budget (a box of pickup[0] every pickup[1..2] s)."""
    kc, ti, _, _ = simc(K, TAU1, TAU2, THETA0)
    per_blast = SG_DAMAGE / round_dmg * SHOT
    rnd = random.Random(seed)
    sp = 72.0
    pl, tw = Plant(sp), Plant(sp)
    integ = (sp - T0) / K
    seen, fight_left = [], 0
    fight_at = rnd.uniform(15, 30)
    dead_until, next_death = -1.0, rnd.uniform(100, 200)
    shells, next_box = shells0, rnd.uniform(*pickup[1:])
    cool, acc, tacc = 0.0, 0.0, 0.0
    rows, dry = [], 0.0
    t = 0.0
    while t < secs:
        if t >= 45 and abs(t % 45) < DT / 2:
            sp = rnd.choice([v for v in (70.0, 71.0, 72.0, 73.0, 74.0) if abs(v - sp) >= 2])
        if t >= next_box:
            shells = min(100, shells + pickup[0])
            next_box = t + rnd.uniform(*pickup[1:])
        alive = t >= dead_until
        if t >= next_death:
            dead_until = t + 6.0   # killed: a few seconds to respawn and walk back
            next_death = t + rnd.uniform(100, 200)
            shells = max(shells, 25)
        can = alive and shells > 0
        dry += DT if alive and shells == 0 else 0
        # the player: a reaction delay of 0.4 s, blasts toward a guessed rate
        seen.append(pl.pv())
        pv_seen = seen[-9] if len(seen) > 9 else seen[0]
        if t >= fight_at:   # a fight: the shotgun at its full rate for 3 to 6 blasts, whatever the setpoint
            fight_left = rnd.randint(3, 6)
            fight_at = t + rnd.uniform(20, 45)
        if fight_left > 0:
            bps = 1.0 / SG_COOLDOWN
        else:
            bps = (sp - T0) / K / per_blast * (1 + rnd.gauss(0, 0.05)) + 0.35 * (sp - pv_seen)
            bps = min(1.0 / SG_COOLDOWN, max(0.0, bps))
        cool -= DT
        n = 0
        if can:
            acc += bps * DT
            if acc >= 1.0 and cool <= 0:
                acc -= 1.0
                acc = min(acc, 1.0)
                cool = SG_COOLDOWN
                shells -= 1
                n = 1
                fight_left = max(0, fight_left - 1)
        else:
            acc = 0.0
        pl.step(t, n * per_blast)
        # the twin: PI on its own furnace, held while the player can't fire
        e = sp - tw.pv()
        u = kc * e + integ
        uc = min(100.0, max(0.0, u))
        nt = 0
        if can:
            if 0 < u < 100:
                integ += kc * e * DT / ti
            tacc += uc / SHOT * DT
            while tacc >= 1.0:
                tacc -= 1.0
                nt += 1
        else:
            tacc = 0.0
        tw.step(t, nt * SHOT)
        rows.append((t, sp, pl.pv(), tw.pv()))
        t += DT
    return rows, dry


def scores(rows, last=120.0):
    w = [r for r in rows if r[0] >= rows[-1][0] - last]
    iae_p = sum(abs(r[1] - r[2]) for r in w) * DT
    iae_t = sum(abs(r[1] - r[3]) for r in w) * DT
    tol_p = 100.0 * sum(1 for r in w if abs(r[1] - r[2]) <= BAND) / len(w)
    tol_t = 100.0 * sum(1 for r in w if abs(r[1] - r[3]) <= BAND) / len(w)
    return iae_p, iae_t, tol_p, tol_t


def impulse(heat, hold_rate, extra_at=5.0, gap=None):
    """PV from SP 72 held at hold_rate blasts a second: peak after one extra heat, or the low over a gap of no fire."""
    p = Plant(72.0)
    t, peak, low = 0.0, 0.0, 99.0
    per = (72 - T0) / K / hold_rate
    nxt = 0.0
    while t < 30:
        h = 0.0
        if t >= nxt and not (gap and extra_at <= t < extra_at + gap):
            h += per
            nxt += 1.0 / hold_rate
        elif gap and extra_at <= t < extra_at + gap and t >= nxt:
            nxt += 1.0 / hold_rate
        if not gap and abs(t - extra_at) < DT / 2:
            h += heat
        p.step(t, h)
        if t > extra_at:
            peak, low = max(peak, p.pv()), min(low, p.pv())
        t += DT
    return peak - 72, 72 - low


if __name__ == "__main__":
    kc, ti, tau, theta = simc(K, TAU1, TAU2, THETA0)
    print("K %.2f tau1 %.1f tau2 %.1f theta0 %.1f tick %.2f -> FOPDT tau %.2f theta %.2f; PI Kc %.2f %%/C Ti %.2f s" % (K, TAU1, TAU2, THETA0, TICK, tau, theta, kc, ti))
    for round_dmg in (24.0, 16.0, 12.0):
        per_blast = SG_DAMAGE / round_dmg * SHOT
        hold = (72 - T0) / K / per_blast
        sg_max = 100.0 / SHOT * per_blast / SG_COOLDOWN / (100.0 / SHOT) * 100.0 / 5 / per_blast * per_blast   # % at the shotgun's full rate
        sg_max = per_blast / SG_COOLDOWN
        bump, _ = impulse(per_blast, hold)
        rocket, _ = impulse(120.0 / round_dmg * SHOT, hold)
        _, dip = impulse(0, hold, gap=4.0)
        print("round %4.0f dmg: hold 72 at %.2f blasts/s (%.0f shells a minute); the shotgun's full rate %.0f %% (steady %.0f C);"
              " a blast +%.1f C, a rocket +%.1f C, 4 s dry -%.1f C" % (round_dmg, hold, hold * 60, sg_max, T0 + K * sg_max, bump, rocket, dip))
        for label, kw in (("E1M1's shells", {}), ("plenty of shells", {"shells0": 100, "pickup": (100, 5.0, 6.0)})):
            res = [run(round_dmg, seed=s, **kw) for s in range(1, 9)]
            sc = [scores(r[0]) for r in res]
            avg = [sum(r[i] for r in sc) / len(sc) for i in range(4)]
            dry = sum(r[1] for r in res) / len(res) / 600.0 * 100
            print("    %-16s 2 min, 8 runs: IAE player %.0f vs PID %.0f; in tolerance %.0f %% vs %.0f %%; dry %.0f %% of the time" % ((label,) + tuple(avg) + (dry,)))
