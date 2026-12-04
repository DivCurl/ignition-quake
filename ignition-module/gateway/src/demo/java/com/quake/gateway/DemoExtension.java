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

import com.inductiveautomation.ignition.common.alarming.AlarmEvent;
import com.inductiveautomation.ignition.common.alarming.AlarmFilter;
import com.inductiveautomation.ignition.common.alarming.AlarmPriority;
import com.inductiveautomation.ignition.common.config.BoundPropertySet;
import com.inductiveautomation.ignition.common.gson.Gson;
import com.inductiveautomation.ignition.common.gson.JsonParser;
import com.inductiveautomation.ignition.common.model.values.QualityCode;
import com.inductiveautomation.ignition.common.tags.config.BasicTagConfiguration;
import com.inductiveautomation.ignition.common.tags.config.CollisionPolicy;
import com.inductiveautomation.ignition.common.tags.config.TagConfiguration;
import com.inductiveautomation.ignition.common.tags.config.TagGson;
import com.inductiveautomation.ignition.common.tags.paths.parser.TagPathParser;
import com.inductiveautomation.ignition.gateway.model.GatewayContext;
import com.inductiveautomation.ignition.gateway.tags.managed.ManagedTagProvider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The demo build's extension (compiled only into -showcase.modl: Maven profile "demo"). With demo
 * mode on it adds three folders to the module's own tag provider [GameQuake]: DemoPlant/ (a
 * demo plant run by the featured player, {@link DemoPlant} and {@link DemoDrive}, with TIC-101's
 * loop in it ({@link DemoLoop}) and real Ignition alarms on it), DemoLink/ (commands Perspective may write, {@link DemoLink}) and Featured/
 * (the presenter's player, {@link DemoFeatured}); turns the game event tags on; keeps a co-op demo
 * match on e1m1 running (co-op: Quake has no bots, so its monsters are what the presenter fights,
 * and what hurts them; its level exit idles the line); and gives the play page its script (the
 * plant mirror with TIC-101's bar, the alarm banner and pulse).
 * <p>
 * <b>The guard.</b> Demo mode starts on only on a gateway that looks like a demo gateway: no
 * project but the demo's own (QuakeShowcase) and no tag provider but default, System and this module's.
 * Otherwise it stays off and says why; the admin can turn it on (Admin Settings, or POST demo/mode).
 * The setting is kept in user-lib/quake/demo.properties.
 */
final class DemoExtension implements Extension {

    private static final Logger logger = LoggerFactory.getLogger("Quake.Demo");
    static final String PROJECT = "QuakeShowcase";
    /** The demo match's "player" on the start page's Matches table */
    static final String DEMO_HOST = "Demo";
    static final String DEMO_MAP = "e1m1";
    static final Set<String> OWN_PROVIDERS = Set.of("default", "System", GameTags.PROVIDER);

    private GatewayContext context;
    private SessionManager sessions;
    private GameReports reports;
    private GameTags tags;
    private File settingsFile;
    private volatile String mode = "auto";   // auto (the guard decides), on, off
    private volatile boolean on;
    private volatile String reason = "";
    private final DemoPlant plant = new DemoPlant();
    private final DemoDrive drive = new DemoDrive();
    private final DemoFeatured featured = new DemoFeatured();
    private DemoLink link;
    private ScheduledExecutorService timer;
    private volatile boolean configured, alarmsApplied;
    private volatile String demoMatch, followed;
    private long nextKeeper, lastFastError;
    private volatile String alarmJson = "{\"active\":false}";

    public DemoExtension() {
    }

    @Override
    public void start(GatewayContext context, SessionManager sessions, GameReports reports, GameTags tags) {
        this.context = context;
        this.sessions = sessions;
        this.reports = reports;
        this.tags = tags;
        this.settingsFile = new File(sessions.getQuakeDir(), "demo.properties");
        load();
        decide();
        link = new DemoLink(plant, this::game, () -> on);
        timer = Executors.newScheduledThreadPool(1, r -> {
            Thread t = new Thread(r, "Quake-demo");
            t.setDaemon(true);
            return t;
        });
        timer.scheduleWithFixedDelay(this::second, 2, 1, TimeUnit.SECONDS);
        // The featured player and the plant they drive: 5 times a second, as the reports come
        timer.scheduleAtFixedRate(this::fast, 3000, 200, TimeUnit.MILLISECONDS);
        logger.info("Quake demo build: demo mode {}{}", on ? "on" : "off", reason.isEmpty() ? "" : " (" + reason + ")");
    }

    @Override
    public void stop() {
        if (timer != null) {
            timer.shutdownNow();
        }
    }

    @Override
    public boolean wantsReports() {
        return on;
    }

    /** Demo mode from the setting and the guard. */
    private void decide() {
        if (mode.equals("on")) {
            on = true;
            reason = "turned on by the admin";
            return;
        }
        if (mode.equals("off")) {
            on = false;
            reason = "turned off by the admin";
            return;
        }
        List<String> others = new ArrayList<>();
        try {
            for (String p : context.getProjectManager().getNames()) {
                if (!p.equals(PROJECT)) {
                    others.add("project " + p);
                }
            }
            for (String p : context.getTagManager().getTagProviderNames()) {
                if (!OWN_PROVIDERS.contains(p)) {
                    others.add("tag provider " + p);
                }
            }
        } catch (RuntimeException e) {
            others.add("the gateway's projects couldn't be read (" + e + ")");
        }
        on = others.isEmpty();
        reason = on ? "a gateway with nothing but the demo"
                : "This gateway has other projects or tag providers (" + String.join(", ", others.subList(0, Math.min(4, others.size())))
                        + "); demo mode stays off. Turn it on if this gateway is only for demos.";
    }

    private List<MatchSession> running() {
        List<MatchSession> l = new ArrayList<>();
        for (MatchSession s : sessions.listMatches()) {
            if (!s.isEnded() && !s.isStopping()) {
                l.add(s);
            }
        }
        return l;
    }

    /** The game the demo follows: the featured browser's, else the demo match, else the first running. */
    MatchSession game() {
        String id = followed;
        for (MatchSession g : running()) {
            if (g.getId().equals(id)) {
                return g;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- once a second

    private void second() {
        try {
            if (!on) {
                return;
            }
            ManagedTagProvider p = tags == null ? null : tags.provider();
            if (tags != null && (p == null || !tags.enabled())) {
                tags.update(true, tags.names());   // the dashboard needs the game event tags
                p = tags.provider();
            }
            if (p == null) {
                return;
            }
            if (!configured) {
                plant.configure(p);
                link.configure(p);
                featured.configure(p);
                configured = true;
                logger.info("Quake demo: DemoPlant/, DemoLink/ and Featured/ made in [{}]", GameTags.PROVIDER);
            }
            if (!alarmsApplied) {
                alarmsApplied = applyAlarms();
            }
            alarmJson = alarmState();
            long now = System.currentTimeMillis();
            if (now >= nextKeeper) {
                nextKeeper = now + 5000;
                keepDemoMatch();
            }
            List<String> ids = new ArrayList<>();
            for (MatchSession g : running()) {
                ids.add(g.getId());
            }
            featured.retain(ids);
        } catch (Throwable e) {   // a scheduled task that throws stops for good
            logger.warn("Quake demo: tick failed: {}", e.toString(), e);
        }
    }

    /** 5 times a second: the featured player's tags, and the plant they drive. */
    private void fast() {
        try {
            if (!on || !configured) {
                return;
            }
            String id = featured.gameToFollow(demoMatch, running());
            followed = id;
            DemoFeatured.Snapshot s = featured.publish(id);
            drive.drive(s, plant, System.currentTimeMillis());
            plant.tick();
        } catch (Throwable e) {
            long now = System.currentTimeMillis();
            if (now - lastFastError > 60_000) {
                lastFastError = now;
                logger.warn("Quake demo: featured tick failed: {}", e.toString(), e);
            }
        }
    }

    /**
     * The demo match: co-op on e1m1, kept running without players, started once the engine and the
     * data are ready, and again if it ends. Co-op lets its players use Quake's give command (give 8
     * for the thunderbolt), so the presenter can show the Lead Smelter heating.
     */
    private void keepDemoMatch() {
        if (!"ready".equals(sessions.engineStatus()) || sessions.checkGameData() != null) {
            return;
        }
        for (MatchSession g : running()) {
            if (DEMO_HOST.equals(g.getSettings().hostName) && g.getSettings().mode == MatchSession.Mode.COOP) {
                demoMatch = g.getId();
                return;
            }
        }
        MatchSession.Settings o = new MatchSession.Settings();
        o.mode = MatchSession.Mode.COOP;
        o.game = "id1";
        o.gameLabel = "Quake";
        o.map = DEMO_MAP;
        o.maxPlayers = 4;
        o.skill = 1;
        o.fragLimit = 0;
        o.timeLimit = 0;
        o.persistent = true;   // a demo match stays without players
        o.hostName = DEMO_HOST;
        o.owner = null;   // anyone may join; only the admin may end it
        try {
            MatchSession g = sessions.createMatch(o);
            demoMatch = g.getId();
            logger.info("Quake demo: demo match {} started (co-op on {})", g.shortId(), o.map);
        } catch (RuntimeException e) {
            logger.info("Quake demo: demo match not started yet: {}", e.getMessage());
        }
    }

    // ---------------------------------------------------------------- alarms

    /**
     * The alarms on the demo plant (and the game's own example alarm), saved on the tags as the
     * Designer's tag editor saves them, each start: a demo gateway can't drift.
     */
    private boolean applyAlarms() {
        String[][] alarms = {
                // tag, name, mode, setpoint, deadband, priority, ack, display path
                {"DemoPlant/TIC101/PV", "Lead Smelter Overheat", "AboveValue", "76.0", "0.5", "High", "Manual", "Lead Smelter Overheat"},
                {"DemoPlant/WindupFurnace/Zone3/Temp", "Integral Windup", "AboveValue", "76.0", "0.5", "High", "Manual", "Integral Windup"},
                {"DemoPlant/Line/ManDown", "Man Down", "Equality", "1.0", "0", "Medium", "Manual", "Man Down"},
                {"DemoPlant/BloodBank/Low", "Blood Bank Low", "Equality", "1.0", "0", "Low", "Auto", "Blood Bank Low"},
                {"Totals/KillsLast10s", "Kill Streak", "AboveValue", "5.0", "0", "Diagnostic", "Auto", "Kill Streak"},
        };
        try {
            Gson gson = TagGson.create();
            List<TagConfiguration> edits = new ArrayList<>();
            for (String[] a : alarms) {
                String name = a[0].substring(a[0].lastIndexOf('/') + 1);
                String json = "{\"name\":" + Pages.jsonString(name) + ",\"tagType\":\"AtomicTag\",\"alarms\":[{\"name\":" + Pages.jsonString(a[1])
                        + ",\"mode\":\"" + a[2] + "\",\"setpointA\":" + a[3] + ",\"deadband\":" + a[4] + ",\"priority\":\"" + a[5]
                        + "\",\"ackMode\":\"" + a[6] + "\",\"displayPath\":" + Pages.jsonString(a[7]) + "}]}";
                BoundPropertySet props = gson.fromJson(JsonParser.parseString(json), BoundPropertySet.class);
                edits.add(BasicTagConfiguration.createEdit(TagPathParser.parse("[" + GameTags.PROVIDER + "]" + a[0]), props));
            }
            List<QualityCode> r = context.getTagManager().getTagProvider(GameTags.PROVIDER)
                    .saveTagConfigsAsync(edits, CollisionPolicy.MergeOverwrite).get(30, TimeUnit.SECONDS);
            logger.info("Quake demo: alarms applied to [{}] DemoPlant/ and Totals/: {}", GameTags.PROVIDER, r);
            return true;
        } catch (Exception e) {
            logger.warn("Quake demo: alarms not applied yet: {}", e.toString());
            return false;
        }
    }

    /** The plant's alarms as the play page shows them: the worst active one, and whether Man Down is active. */
    private String alarmState() {
        AlarmEvent worst = null;
        int count = 0;
        boolean down = false;
        StringBuilder paths = new StringBuilder();   // every active one: its display path, acknowledged or not
        try {
            for (AlarmEvent a : context.getAlarmManager().queryStatus(new AlarmFilter())) {
                String src = String.valueOf(a.getSource());
                if (!src.contains("prov:" + GameTags.PROVIDER + ":") || !src.contains("DemoPlant") || a.isCleared()) {
                    continue;
                }
                count++;
                down |= src.contains("ManDown");
                paths.append(paths.length() == 0 ? "" : ",").append("{\"path\":").append(Pages.jsonString(String.valueOf(a.getDisplayPath())))
                        .append(",\"acked\":").append(a.isAcked()).append('}');
                int p = a.getPriority().ordinal(), w = worst == null ? -1 : worst.getPriority().ordinal();
                if (worst == null || p > w || (p == w && worst.isAcked() && !a.isAcked())) {   // an unacknowledged one first
                    worst = a;
                }
            }
        } catch (RuntimeException e) {
            return "{\"active\":false}";
        }
        if (worst == null) {
            return "{\"active\":false,\"count\":0}";
        }
        return "{\"active\":true,\"count\":" + count + ",\"high\":" + (worst.getPriority().ordinal() >= AlarmPriority.High.ordinal())
                + ",\"down\":" + down + ",\"acked\":" + worst.isAcked() + ",\"priority\":" + Pages.jsonString(String.valueOf(worst.getPriority()))
                + ",\"displayPath\":" + Pages.jsonString(String.valueOf(worst.getDisplayPath())) + ",\"alarms\":[" + paths + "]}";
    }

    // ---------------------------------------------------------------- hooks

    @Override
    public void report(MatchSession game, GameReports.Report report) {
        if (on) {
            featured.report(game, report);
        }
    }

    @Override
    public void linked(String game, String browser, String address) {
        featured.linked(game, browser, address);
    }

    @Override
    public String playPageExtra() {
        return "<script src=\"/system/quake/demo/play.js\"></script>";
    }

    @Override
    public void handle(String path, boolean post, String browser, boolean admin, HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        switch (path) {
            case "play.js":
                if (post) {
                    break;
                }
                try (InputStream in = DemoExtension.class.getResourceAsStream("/demo/play.js")) {
                    if (in == null) {
                        resp.sendError(404);
                        return;
                    }
                    resp.setContentType("text/javascript; charset=UTF-8");
                    resp.setHeader("Cache-Control", "no-cache");
                    try (OutputStream out = resp.getOutputStream()) {
                        in.transferTo(out);
                    }
                }
                return;
            case "state":   // the play page's mirror, banner and pulse, once a second
                json(resp, 200, "{\"demo\":true,\"on\":" + on + ",\"mirror\":" + plant.mirrorJson() + ",\"alarm\":" + alarmJson + "}");
                return;
            case "report": {   // the followed game's last report, as the engine wrote it (for testing; no names in it)
                if (post) {
                    break;
                }
                GameReports.Report r = reports == null || followed == null ? null : reports.last(followed);
                resp.setContentType("text/plain; charset=UTF-8");
                resp.setHeader("Cache-Control", "no-store");
                resp.getOutputStream().write((r == null ? "" : r.text).getBytes(StandardCharsets.UTF_8));
                return;
            }
            case "featured":   // a play page says its browser is the one on the presenter's screen
                if (!post || browser == null) {
                    break;
                }
                featured.claim(browser);
                json(resp, 200, "{\"ok\":true}");
                return;
            case "mode":
                if (post) {
                    if (!admin) {
                        json(resp, 403, "{\"error\":\"Log in to Admin Settings first.\"}");
                        return;
                    }
                    String m = String.valueOf(req.getParameter("mode")).toLowerCase(Locale.ROOT);
                    if (!m.equals("on") && !m.equals("off") && !m.equals("auto")) {
                        json(resp, 400, "{\"error\":\"mode is on, off or auto\"}");
                        return;
                    }
                    mode = m;
                    save();
                    decide();
                    logger.info("Quake demo: demo mode set to {}: {}", m, on ? "on" : "off");
                }
                json(resp, 200, "{\"on\":" + on + ",\"mode\":" + Pages.jsonString(mode) + ",\"reason\":" + Pages.jsonString(reason) + "}");
                return;
            default:
                break;
        }
        resp.sendError(404);
    }

    private static void json(HttpServletResponse resp, int status, String body) throws IOException {
        resp.setStatus(status);
        resp.setContentType("application/json; charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store");
        resp.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
    }

    // ---------------------------------------------------------------- settings

    private void load() {
        Properties p = new Properties();
        if (settingsFile.isFile()) {
            try (InputStream in = Files.newInputStream(settingsFile.toPath())) {
                p.load(in);
            } catch (IOException | IllegalArgumentException e) {
                logger.warn("Quake demo: could not read {}: {}", settingsFile, e.getMessage());
            }
        }
        String m = p.getProperty("mode", "auto");
        mode = m.equals("on") || m.equals("off") ? m : "auto";
    }

    private void save() {
        Properties p = new Properties();
        p.setProperty("mode", mode);
        try {
            File tmp = new File(settingsFile.getPath() + ".tmp");
            try (OutputStream out = Files.newOutputStream(tmp.toPath())) {
                p.store(out, "Ignition Quake demo build: demo mode (auto: on only on a gateway with nothing but the demo)");
            }
            Files.move(tmp.toPath(), settingsFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            logger.warn("Quake demo: could not save {}: {}", settingsFile, e.getMessage());
        }
    }
}
