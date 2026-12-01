/*
 * JBoss, Home of Professional Open Source
 * Copyright 2014 Red Hat Inc. and/or its affiliates and other contributors
 * as indicated by the @authors tag. All rights reserved.
 * See the copyright.txt in the distribution for a
 * full listing of individual contributors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.aesh.terminal.detect;

import java.util.Locale;
import java.util.Map;

/**
 * All terminal detection logic in a single class.
 * Reads environment variables once and caches the results.
 */
final class TerminalDetector {

    // Retained only for active discovery paths (detectIdeOrPlatformTheme).
    // Passive environment-only detection passes retainIdeContext=false so
    // instances do not keep a reference to the environment map or OS name.
    private final Map<String, String> env;
    private final String osName;

    // Computed results
    final String terminalName;
    final boolean trueColor;
    final boolean colors256;
    final boolean supportsColor;
    final ImageProtocol imageProtocol;
    final TerminalTheme theme;
    private final boolean inMultiplexer;

    TerminalDetector() {
        this(System.getenv());
    }

    TerminalDetector(Map<String, String> env) {
        this(env, System.getProperty("os.name", ""));
    }

    TerminalDetector(Map<String, String> env, String osName) {
        this(env, osName, true);
    }

    /** Passive environment-only snapshot: retains no env map or OS property. */
    static TerminalDetector passive(Map<String, String> env) {
        return new TerminalDetector(env, null, false);
    }

    private TerminalDetector(Map<String, String> env, String osName, boolean retainIdeContext) {
        this.env = retainIdeContext ? env : null;
        this.osName = retainIdeContext ? osName : null;

        // Identity, multiplexer, color hints, and image protocol delegate to
        // the canonical heuristics shared with terminal-api (#416): this
        // constructor only wires them into the captured fields.
        this.inMultiplexer = TerminalHeuristics.isInMultiplexer(env.get("TMUX"), env.get("TERM"));
        this.terminalName = TerminalHeuristics.detectTerminalName(env);
        this.trueColor = TerminalHeuristics.isTrueColorIndicated(env.get("COLORTERM"))
                || TerminalHeuristics.termIndicatesTrueColor(env.get("TERM"))
                || TerminalHeuristics.isKnownTrueColorTerminal(terminalName);
        this.colors256 = trueColor
                || TerminalHeuristics.termIndicates256Colors(env.get("TERM"))
                || TerminalHeuristics.isKnown256ColorTerminal(terminalName);
        // Every recognized terminal supports at least basic 8-color
        // output; unknown ones fail safe to false.
        this.supportsColor = colors256 || !"unknown".equals(terminalName);
        this.imageProtocol = TerminalHeuristics.detectImageProtocol(terminalName, inMultiplexer,
                env.get("TERM"),
                env.get("GHOSTTY_RESOURCES_DIR") != null,
                env.get("KITTY_WINDOW_ID") != null,
                env.get("ITERM_SESSION_ID") != null || env.get("WEZTERM_PANE") != null);
        this.theme = detectTheme(env.get("COLORFGBG"), env.get("APPLE_INTERFACE_STYLE"));
    }

    boolean isInMultiplexer() {
        return inMultiplexer;
    }

    // ==================== Theme Detection ====================

    private static TerminalTheme detectTheme(String colorFgBg, String appleInterfaceStyle) {
        if (colorFgBg != null) {
            String[] parts = colorFgBg.split(";");
            if (parts.length >= 2) {
                try {
                    int bg = Integer.parseInt(parts[parts.length - 1].trim());
                    boolean isDark = bg < 7 || bg == 8;
                    return isDark ? TerminalTheme.DARK : TerminalTheme.LIGHT;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (appleInterfaceStyle != null) {
            return "Dark".equalsIgnoreCase(appleInterfaceStyle)
                    ? TerminalTheme.DARK
                    : TerminalTheme.LIGHT;
        }
        return TerminalTheme.UNKNOWN;
    }

    /**
     * Detect theme using platform-specific checks (subprocess/file I/O).
     * Called by detectFull() when fast env-var detection returns UNKNOWN.
     * <p>
     * IDE settings files are consulted first (JetBrains, VSCode, Windows
     * Terminal); the OS-level checks below apply when no IDE terminal
     * is detected or its settings yield nothing.
     * <p>
     * Runs on this detector's captured environment: callers reuse the
     * detector they already scanned instead of constructing a second one
     * (which would repeat registry identity subprocesses on Windows).
     */
    TerminalTheme detectIdeOrPlatformTheme() {
        if (env != null) {
            TerminalTheme ide = IdeThemeDetector.detect(terminalName, env, osName);
            if (ide != TerminalTheme.UNKNOWN) {
                return ide;
            }
        }
        return detectOsPlatformTheme(osName);
    }

    /**
     * Bounded platform fallback for one enrichment round.
     * Suppressed sources perform no I/O: without IDE permission no
     * settings files are read, without subprocess permission no command
     * runs, and an expired deadline skips everything. Subprocess waits
     * share the remaining budget instead of restarting a timeout.
     *
     * @param deadline the round deadline
     * @param permissions what this round may touch
     * @return the detected theme, or UNKNOWN when declined or undetermined
     */
    TerminalTheme detectIdeOrPlatformTheme(ProbeDeadline deadline, ProbePermissions permissions) {
        if (deadline == null || permissions == null) {
            return TerminalTheme.UNKNOWN;
        }
        if (deadline.isExpired()) {
            return TerminalTheme.UNKNOWN;
        }
        if (permissions.allowIdeFiles() && !deadline.isExpired() && env != null) {
            TerminalTheme ide = IdeThemeDetector.detect(terminalName, env, osName);
            if (ide != TerminalTheme.UNKNOWN) {
                return ide;
            }
        }
        if (deadline.isExpired() || !permissions.allowPlatformSubprocess()) {
            return TerminalTheme.UNKNOWN;
        }
        return detectOsPlatformTheme(osName, deadline);
    }

    /**
     * OS-level theme checks dispatched on the captured OS name.
     *
     * @param osName the operating system name
     * @return the detected theme, or UNKNOWN if not determinable
     */
    private static TerminalTheme detectOsPlatformTheme(String osName) {
        String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
        try {
            if (os.contains("mac")) {
                return detectMacOsTheme();
            } else if (os.contains("windows")) {
                return detectWindowsTheme();
            } else {
                return detectLinuxDesktopTheme();
            }
        } catch (Exception ignored) {
            return TerminalTheme.UNKNOWN;
        }
    }

    private static TerminalTheme detectOsPlatformTheme(String osName, ProbeDeadline deadline) {
        String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
        try {
            if (os.contains("mac")) {
                return detectMacOsTheme(deadline);
            } else if (os.contains("windows")) {
                return detectWindowsTheme(deadline);
            } else {
                return detectLinuxDesktopTheme(deadline);
            }
        } catch (Exception ignored) {
            return TerminalTheme.UNKNOWN;
        }
    }

    private static TerminalTheme detectMacOsTheme() {
        String result = execCommand("defaults", "read", "-g", "AppleInterfaceStyle");
        if (result != null && result.trim().toLowerCase(Locale.ROOT).contains("dark")) {
            return TerminalTheme.DARK;
        }
        if (result != null) {
            return TerminalTheme.LIGHT;
        }
        // "defaults read" exits non-zero when key doesn't exist (light mode)
        return TerminalTheme.LIGHT;
    }

    private static TerminalTheme detectMacOsTheme(ProbeDeadline deadline) {
        String result = execCommand(deadline, "defaults", "read", "-g", "AppleInterfaceStyle");
        if (result != null && result.trim().toLowerCase(Locale.ROOT).contains("dark")) {
            return TerminalTheme.DARK;
        }
        if (result != null) {
            return TerminalTheme.LIGHT;
        }
        if (deadline.isExpired()) {
            return TerminalTheme.UNKNOWN;
        }
        return TerminalTheme.LIGHT;
    }

    private static TerminalTheme detectWindowsTheme() {
        Integer value = regQueryDword(
                "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
                "AppsUseLightTheme");
        return themeFromDword(value);
    }

    private static TerminalTheme detectWindowsTheme(ProbeDeadline deadline) {
        Integer value = regQueryDword(
                "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
                "AppsUseLightTheme", deadline);
        return themeFromDword(value);
    }

    /**
     * Map a registry DWORD theme value to a theme. {@code AppsUseLightTheme}
     * reports {@code 0} for dark mode and nonzero for light mode; a missing
     * or malformed value resolves to UNKNOWN rather than a guessed theme.
     *
     * @param value the parsed DWORD value, or null if unavailable
     * @return the theme, or UNKNOWN if the value is missing
     */
    static TerminalTheme themeFromDword(Integer value) {
        if (value == null) {
            return TerminalTheme.UNKNOWN;
        }
        return value == 0 ? TerminalTheme.DARK : TerminalTheme.LIGHT;
    }

    private static TerminalTheme detectLinuxDesktopTheme() {
        // GNOME / freedesktop color-scheme
        String result = execCommand("gsettings", "get",
                "org.gnome.desktop.interface", "color-scheme");
        if (result != null) {
            String lower = result.trim().toLowerCase(Locale.ROOT);
            if (lower.contains("dark"))
                return TerminalTheme.DARK;
            if (lower.contains("light") || lower.contains("default"))
                return TerminalTheme.LIGHT;
        }
        // KDE Plasma
        result = execCommand("kreadconfig5", "--group", "General",
                "--key", "ColorScheme");
        if (result != null) {
            String lower = result.trim().toLowerCase(Locale.ROOT);
            if (lower.contains("dark"))
                return TerminalTheme.DARK;
            if (lower.contains("light") || !lower.isEmpty())
                return TerminalTheme.LIGHT;
        }
        return TerminalTheme.UNKNOWN;
    }

    private static TerminalTheme detectLinuxDesktopTheme(ProbeDeadline deadline) {
        String result = execCommand(deadline, "gsettings", "get",
                "org.gnome.desktop.interface", "color-scheme");
        if (result != null) {
            String lower = result.trim().toLowerCase(Locale.ROOT);
            if (lower.contains("dark"))
                return TerminalTheme.DARK;
            if (lower.contains("light") || lower.contains("default"))
                return TerminalTheme.LIGHT;
        }
        if (deadline.isExpired()) {
            return TerminalTheme.UNKNOWN;
        }
        result = execCommand(deadline, "kreadconfig5", "--group", "General",
                "--key", "ColorScheme");
        if (result != null) {
            String lower = result.trim().toLowerCase(Locale.ROOT);
            if (lower.contains("dark"))
                return TerminalTheme.DARK;
            if (lower.contains("light") || !lower.isEmpty())
                return TerminalTheme.LIGHT;
        }
        return TerminalTheme.UNKNOWN;
    }

    /**
     * Run a command through the shared runner, capturing merged
     * stdout/stderr output.
     * <p>
     * Shared by the platform probes; lifecycle handling (deadline,
     * drain, destroy, reap) lives in {@code ProcessRunner}. Text is
     * decoded with the platform default charset, matching the previous
     * per-call behavior.
     *
     * @param cmd the command and arguments
     * @return the captured output, or null on failure or nonzero exit
     */
    private static String execCommand(String... cmd) {
        try {
            ProcessRunner.Result result = ProcessRunner.execute(cmd);
            if (result.timedOut() || result.exitCode() != 0) {
                return null;
            }
            return result.text(java.nio.charset.Charset.defaultCharset());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String execCommand(ProbeDeadline deadline, String... cmd) {
        if (deadline == null || deadline.isExpired()) {
            return null;
        }
        try {
            long timeoutMs = deadline.remainingMillis();
            if (timeoutMs <= 0) {
                return null;
            }
            ProcessRunner.Result result = ProcessRunner.execute(timeoutMs, cmd);
            if (result.timedOut() || result.exitCode() != 0) {
                return null;
            }
            return result.text(java.nio.charset.Charset.defaultCharset());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * Query a REG_DWORD registry value.
     *
     * @param key the registry key
     * @param valueName the value name
     * @return the parsed value, or null if missing or malformed
     */
    private static Integer regQueryDword(String key, String valueName) {
        String output = execCommand("reg", "query", key, "/v", valueName);
        return parseRegDword(output, valueName);
    }

    private static Integer regQueryDword(String key, String valueName, ProbeDeadline deadline) {
        String output = execCommand(deadline, "reg", "query", key, "/v", valueName);
        return parseRegDword(output, valueName);
    }

    /**
     * Parse a REG_DWORD value from {@code reg query} output. Only DWORD
     * lines match; string values for the same name are ignored. Package
     * visible for headless tests with fixture output.
     *
     * @param output the command output, or null if the command failed
     * @param valueName the value name to find
     * @return the parsed value, or null if missing or malformed
     */
    static Integer parseRegDword(String output, String valueName) {
        if (output == null || valueName == null) {
            return null;
        }
        for (String line : output.split("\\r?\\n")) {
            if (!line.contains(valueName)) {
                continue;
            }
            int idx = line.indexOf("REG_DWORD");
            if (idx < 0) {
                continue;
            }
            String[] tokens = line.substring(idx + 9).trim().split("\\s+");
            if (tokens.length == 0 || tokens[0].isEmpty()) {
                return null;
            }
            try {
                return Integer.decode(tokens[0]);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }
}
