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

import com.inductiveautomation.ignition.common.licensing.LicenseState;
import com.inductiveautomation.ignition.gateway.model.AbstractGatewayModuleHook;
import com.inductiveautomation.ignition.gateway.model.GatewayContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;

/**
 * Module entry point: creates the {@link SessionManager} (which compiles the engine once, in the
 * background) and registers the page servlet at /system/quake and the browser client's network at
 * /system/quake-net.
 */
public class GatewayHook extends AbstractGatewayModuleHook {

    private static final Logger logger = LoggerFactory.getLogger("Quake.GatewayHook");

    static final String MODULE_ID = "com.quake.perspective";

    /** Fallback when the gateway's module list can't be read. Keep in step with module.xml. */
    private static final String MODULE_VERSION = "1.0.0";

    private GatewayContext gatewayContext;
    private static volatile GatewayContext staticContext;
    private static volatile SessionManager sessionManager;  // static for servlet access
    private static volatile String ignitionVersion, moduleVersion;

    @Override
    public void setup(GatewayContext context) {
        this.gatewayContext = context;
        staticContext = context;
    }

    /** The gateway's Ignition version without the build stamp, e.g. "8.3.1". */
    public static String getIgnitionVersion() {
        String v = ignitionVersion;
        if (v == null) {
            try {
                v = withoutBuild(com.inductiveautomation.ignition.common.BundleUtil.get().getPlatformVersion().toString());
            } catch (Throwable t) {
                v = "unknown";
            }
            ignitionVersion = v;
        }
        return v;
    }

    /** This module's installed version without the build stamp, from the gateway's module list. */
    public static String getModuleVersion() {
        String v = moduleVersion;
        if (v == null) {
            v = MODULE_VERSION;
            try {
                GatewayContext ctx = staticContext;
                if (ctx != null) {
                    for (com.inductiveautomation.ignition.common.modules.ModuleInfo mi : ctx.getModuleManager().getActiveModules()) {
                        if (MODULE_ID.equals(mi.getId())) {
                            v = withoutBuild(mi.getVersion().toString());
                            moduleVersion = v;
                            break;
                        }
                    }
                }
            } catch (Throwable t) {
                // keep the compiled-in version
            }
        }
        return v;
    }

    /** "8.3.1 (b2025102109)" becomes "8.3.1"; qualifiers such as "-rc1" are kept. */
    private static String withoutBuild(String version) {
        int i = version.indexOf(" (");
        return i > 0 ? version.substring(0, i) : version;
    }

    @Override
    public void startup(LicenseState activationState) {
        logger.info("── Ignition Quake | Mike Dillmann (DivCurl) ──");
        logger.info("Quake module startup BEGIN");

        try {
            // Game data and per-module files live in <gateway user-lib>/quake/, wherever the
            // gateway is installed (Docker, Linux, Windows, macOS).
            File quakeDir = new File(gatewayContext.getSystemManager().getUserLibDir(), "quake");
            sessionManager = new SessionManager(quakeDir);
            logger.info("Quake: SessionManager ready, game data folder {}", quakeDir);
        } catch (Exception e) {
            // Log but don't rethrow: the gateway stays up; /system/quake/health shows the error.
            logger.error("Quake: SessionManager init failed, games unavailable: {}", e.getMessage(), e);
        }

        try {
            gatewayContext.getWebResourceManager().addServlet("quake", QuakeServlet.class);
            logger.info("Quake: servlet registered at /system/quake");
        } catch (Exception e) {
            logger.error("Quake: failed to register the quake servlet", e);
        }

        try {
            gatewayContext.getWebResourceManager().addServlet("quake-net", QuakeNetServlet.class);
            logger.info("Quake: browser client network registered at /system/quake-net");
        } catch (Exception e) {
            logger.error("Quake: failed to register the browser client network", e);
        }

        logger.info("Quake module startup COMPLETE");
    }

    @Override
    public void shutdown() {
        logger.info("Quake module shutdown BEGIN");
        SessionManager sm = sessionManager;
        sessionManager = null;
        if (sm != null) {
            try {
                sm.shutdown();
            } catch (Exception e) {
                logger.warn("Quake: error shutting down SessionManager", e);
            }
        }
        for (String name : new String[] {"quake", "quake-net"}) {
            try {
                gatewayContext.getWebResourceManager().removeServlet(name);
            } catch (Exception e) {
                logger.warn("Quake: error removing servlet {}", name, e);
            }
        }
        logger.info("Quake module shutdown COMPLETE");
    }

    @Override
    public boolean isFreeModule() {
        return true;
    }

    /** The SessionManager, or null if startup failed or the module isn't running. */
    public static SessionManager getSessionManager() {
        return sessionManager;
    }
}
