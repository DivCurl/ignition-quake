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

package com.quake.gateway;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Demo build only: how the featured player runs the demo plant. Every binding between the game and
 * the plant is here and nowhere else, with the words the dashboard's tooltips show ({@link
 * #DRIVERS}, written to DemoPlant/Drivers/): change a mapping in this class and the plant and its
 * tooltips follow. {@link DemoPlant} is only the plant's physics. Each device is named for what it
 * follows:
 * <ul>
 * <li>Stride Pump: runs while the player moves; stops at once when they stop.</li>
 * <li>Cardio Fans: start with the pump and spin; run down 3 s after the player stops.</li>
 * <li>Footwork Flow: the player's speed, in map units a second (running is 320).</li>
 * <li>Ammo Vat: the ammo left for the weapon in hand, of what the player can carry (the axe needs none: full, unless
 *     every gun is empty).</li>
 * <li>Blood Bank: health, in percent (Blood Bank Low below 25).</li>
 * <li>Lead Smelter: TIC-101's process ({@link DemoLoop}), the player its final control element. Each shot heats it by
 *     the weapon's damage ({@link #DAMAGE}: the super nailgun, the grenade and rocket launchers and the thunderbolt far
 *     faster than the shotgun); the axe fires no lead. Out of ammo (Quake has no reload, so this is the actuator's
 *     saturation): WINDUP. Windup Furnace: integrates the damage the player takes (Quake has no teams for a furnace
 *     a side), cooling back.</li>
 * <li>Trigger Valve TV-101: open while the player fires. Pain Valve: open while they take damage.</li>
 * <li>The line: the player's death trips it (Man Down until the respawn); a respawn or a new level is a start-up
 *     (pump, then fans after 2 s, then the furnaces); the level's end (its exit, or a deathmatch's frag or time
 *     limit: the intermission) idles the line until the next map (Quake has no rounds). Nobody featured: "Waiting
 *     for a player".</li>
 * <li>Tiles: TIC-101's scores (DemoLoop), Frags Shipped (kills), Man Downs (deaths). Quake's server doesn't count
 *     hits, so no accuracy tiles.</li>
 * </ul>
 */
final class DemoDrive {

    /** What each part follows, as the dashboard's tooltips say it after the reading (DemoPlant/Drivers/NAME) */
    static final Map<String, String> DRIVERS = new LinkedHashMap<>();

    static {
        DRIVERS.put("StridePump", "runs while the player moves");
        DRIVERS.put("CardioFans", "run while the player moves");
        DRIVERS.put("FootworkFlow", "the speed of the player, in map units a second");
        DRIVERS.put("AmmoVat", "the ammo for the weapon in hand");
        DRIVERS.put("BloodBank", "the health of the player");
        DRIVERS.put("LeadSmelter", "heated by each shot the player fires, by its damage");
        DRIVERS.put("WindupFurnace", "Damage taken, integrated. Mind the windup.");
        DRIVERS.put("TriggerValve", "opens while the player fires");
        DRIVERS.put("PainValve", "opens while the player takes damage");
        DRIVERS.put("Line", "A death trips the line until the respawn");
        DRIVERS.put("FragsShipped", "Kills");
        DRIVERS.put("ManDowns", "Deaths");
    }

    /**
     * Damage of one unit of ammo, by weapon (id's QuakeC: the shotgun's 6 pellets of 4 for a shell,
     * the super shotgun's 14 for two, a nail 9 (the super nailgun fires two at once), a grenade or a
     * rocket about 120 with its blast, the thunderbolt 30 a cell). Fired as fast as they go, the
     * thunderbolt heats at 300 a second, the grenade launcher 200, the super nailgun 180, the rocket
     * launcher 150, the nailgun 90, the super shotgun 80, the shotgun 48. The axe fires no lead: no
     * heat. The mission packs' weapons by their ammo's nearest kin.
     */
    static final Map<String, Double> DAMAGE = new HashMap<>();
    static final double OTHER = 20;

    static {
        DAMAGE.put("Shotgun", 24.0);
        DAMAGE.put("Super Shotgun", 28.0);
        DAMAGE.put("Nailgun", 9.0);
        DAMAGE.put("Super Nailgun", 9.0);
        DAMAGE.put("Grenade Launcher", 120.0);
        DAMAGE.put("Rocket Launcher", 120.0);
        DAMAGE.put("Thunderbolt", 30.0);
        // The mission packs
        DAMAGE.put("Proximity Gun", 95.0);
        DAMAGE.put("Laser Cannon", 18.0);
        DAMAGE.put("Lava Nailgun", 9.0);
        DAMAGE.put("Lava Super Nailgun", 9.0);
        DAMAGE.put("Multi-Grenade Launcher", 120.0);
        DAMAGE.put("Multi-Rocket Launcher", 120.0);
        DAMAGE.put("Plasma Gun", 30.0);
    }

    /** Moving: faster than this (map units a second; walking is about 160, running 320) */
    static final double MOVING = 20;
    static final double FULL_SPEED = 320;
    static final long FANS_AFTER_MS = 2000, FURNACES_AFTER_MS = 4000, RUNNING_AFTER_MS = 6000;
    /** The Windup Furnace's rise for each point of damage taken, in °C */
    static final double HURT_HEAT = 0.06;
    /** The most ammo a weapon uses between two snapshots (the super nailgun's 20 nails a second, with room); more is no shot */
    static final double MAX_USE = 8, MAX_USE_PER_S = 25;
    /** A valve stays open this long after the last shot or hit */
    static final long VALVE_HOLD_MS = 700;

    private long startup, lastAt;
    private boolean wasAlive, wasFeatured, levelOver;
    private String map = "";
    private int lastHealth = -1, lastAmmo = -1, kills0, deaths0;
    private String lastWeapon = "";
    /** Seconds into the level at the last snapshot */
    private double levelTime;
    private double speedSmooth;
    private long lastShot, lastHurt;

    /** 5 times a second: the featured player's snapshot onto the plant. */
    void drive(DemoFeatured.Snapshot s, DemoPlant plant, long now) {
        double dt = lastAt == 0 ? 0.2 : Math.min(1.0, (now - lastAt) / 1000.0);
        lastAt = now;
        if (!s.featured || !s.inLevel) {
            if (wasFeatured) {
                reset();
            }
            plant.line(DemoPlant.WAITING, "Waiting for a player", "");
            stop(plant);
            plant.levels(plant.ammoLevel(), 100, false, false, 100);
            plant.fire(0, false, false, false);
            plant.kpis(0, 0);
            return;
        }
        if (!wasFeatured) {   // a player to follow: their kills and deaths count from here
            wasFeatured = true;
            kills0 = s.kills;
            deaths0 = s.deaths;
        }
        // A new level, the first, or the same one restarted (its clock went back): start-up
        boolean restarted = s.levelTime + 1 < levelTime;
        levelTime = s.levelTime;
        if (!s.map.equals(map) || restarted) {
            map = s.map;
            startup = now;
            levelOver = false;
            lastHealth = s.health;
            lastAmmo = s.ammo;
            lastWeapon = s.weapon;
            wasAlive = s.alive;
        }
        // Shots and their damage: ammo used by the weapon in hand, by its damage (the axe fires no
        // lead). A change of weapon changes the ammo shown, and so does a cheat's give: no shot
        double damageFired = 0;
        boolean sameWeapon = s.weapon.equals(lastWeapon);
        if (s.alive && sameWeapon && !s.noAmmo && lastAmmo >= 0 && s.ammo < lastAmmo && lastAmmo - s.ammo <= Math.max(MAX_USE, MAX_USE_PER_S * dt)) {
            damageFired = (lastAmmo - s.ammo) * DAMAGE.getOrDefault(s.weapon, OTHER);
            lastShot = now;
        }
        int hurt = s.alive && lastHealth > 0 && s.health < lastHealth ? lastHealth - s.health : 0;
        if (hurt > 0) {
            lastHurt = now;
        }
        // Out of ammo: the weapon in hand is empty (Quake hands over another in a moment), or only
        // the axe is left. The actuator is saturated: TIC-101's WINDUP
        boolean empty = s.alive && (s.noAmmo ? s.ammoTotal == 0 : s.ammo == 0);
        lastAmmo = s.ammo;
        lastHealth = s.health;
        lastWeapon = s.weapon;
        int frags = s.kills - kills0, downs = s.deaths - deaths0;
        double ammo = empty ? 0 : s.noAmmo ? 100 : Math.max(0, Math.min(100, s.ammo * 100.0 / Math.max(1, s.ammoMax)));

        if (!s.alive) {   // man down: the line trips until the respawn
            wasAlive = false;
            plant.line(DemoPlant.TRIPPED, "Line tripped: man down" + (s.lastDeath.isEmpty() ? "" : " (" + s.lastDeath + ")"), s.lastDeath);
            stop(plant);
            plant.levels(plant.ammoLevel(), 0, true, false, 0);
            plant.fire(0, true, false, false);
            plant.kpis(Math.max(0, frags), Math.max(0, downs));
            return;
        }
        if (!wasAlive) {   // respawned: a start-up
            wasAlive = true;
            startup = now;
        }
        levelOver |= s.levelOver;
        plant.levels(ammo, Math.max(0, Math.min(100, s.health)), true, true, s.health);
        if (levelOver) {   // the intermission: idle until the next map
            plant.line(DemoPlant.IDLE, s.deathmatch ? "Idle: frag limit reached" : "Idle: level complete", "");
            stop(plant);
            plant.fire(0, true, false, false);
            plant.kpis(Math.max(0, frags), Math.max(0, downs));
            return;
        }
        long t = now - startup;
        boolean moving = s.speed > MOVING;
        boolean starting = t < RUNNING_AFTER_MS;
        plant.line(starting ? DemoPlant.STARTING : DemoPlant.RUNNING, !starting ? "Running"
                : t < FANS_AFTER_MS ? "Starting up: Stride Pump" : t < FURNACES_AFTER_MS ? "Starting up: Cardio Fans" : "Starting up: furnaces firing", "");
        boolean pump = moving || starting;
        boolean fans = moving && !starting || starting && t >= FANS_AFTER_MS;
        speedSmooth += (Math.min(s.speed, FULL_SPEED * 1.2) - speedSmooth) * Math.min(1, dt * 2.5);
        plant.equipment(pump, fans, speedSmooth, lastShot > 0 && now - lastShot < VALVE_HOLD_MS, lastHurt > 0 && now - lastHurt < VALVE_HOLD_MS);
        if (t >= FURNACES_AFTER_MS) {
            plant.addHeat(hurt * HURT_HEAT);
        }
        // TIC-101: the player's fire is its output whatever the line does
        plant.fire(damageFired, true, !empty, empty);
        plant.kpis(Math.max(0, frags), Math.max(0, downs));
    }

    /** Everything stopped (death, idle, nobody featured): the fans run down on their own. */
    private void stop(DemoPlant plant) {
        plant.equipment(false, false, 0, false, false);
        speedSmooth = 0;
    }

    private void reset() {
        wasFeatured = false;
        map = "";
        lastHealth = lastAmmo = -1;
        lastWeapon = "";
        levelTime = 0;
        wasAlive = false;
        levelOver = false;
        speedSmooth = 0;
        lastShot = lastHurt = 0;
    }
}
