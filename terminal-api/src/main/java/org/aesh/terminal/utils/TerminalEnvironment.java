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
package org.aesh.terminal.utils;

import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import org.aesh.terminal.Device;
import org.aesh.terminal.detect.TerminalCapabilities;
import org.aesh.terminal.detect.TerminalHeuristics;

/**
 * Centralized utility for detecting terminal environment.
 * <p>
 * This class parses terminal-related environment variables and provides
 * a single source of truth for terminal detection. All terminal detection
 * logic should use this class rather than directly checking environment
 * variables.
 * <p>
 * The environment is parsed lazily on first access and cached for the
 * lifetime of the JVM. Use {@link #refresh()} to force re-parsing if
 * environment variables change (rare in practice).
 * <p>
 * Thread-safe: all methods are safe to call from multiple threads.
 *
 * @author Ståle Pedersen
 */
public final class TerminalEnvironment {

    /**
     * Lazy terminal-type lookup map: avoids loading {@link Device.TerminalType}
     * and its 27 {@code EnumSet}s during {@code TerminalEnvironment.<clinit>}
     * when callers only inspect environment flags.
     */
    private static final class TerminalTypeLookup {
        static final Map<String, Device.TerminalType> BY_NAME = terminalTypes();
    }

    // Cached environment values (parsed lazily)
    private static volatile TerminalEnvironment instance;

    // Terminal identification environment variables
    private final String term;
    private final String termProgram;
    private final String terminalEmulator;
    private final String colorterm;
    private final String tmux;

    // Terminal-specific environment variables
    private final String kittyWindowId;
    private final String ghosttyResourcesDir;
    private final String weztermPane;
    private final String itermSessionId;
    private final String wtSession;
    private final String wtProfileId;
    private final String conEmuPid;
    private final String conEmuAnsi;
    private final String alacrittySocket;
    private final String tmuxPassthrough;

    // Theme/color environment variables
    private final String colorFgBg;
    private final String appleInterfaceStyle;

    // Cached derived values
    private final Device.TerminalType terminalType;
    private final ColorDepth defaultColorDepth;
    private final boolean inTmux;
    private final boolean inScreen;
    private final boolean tmuxPassthroughEnabled;

    /**
     * Private constructor - use {@link #getInstance()} or static methods.
     * Reads environment variables from {@code System.getenv()}.
     */
    private TerminalEnvironment() {
        this(System.getenv(), startupColorDepth());
    }

    /**
     * Capture terminal facts from the supplied environment instead of
     * {@code System.getenv()}. No process-global detection results are
     * consulted. Values are captured at construction; later map changes
     * do not affect this instance.
     *
     * @param env the environment variable map (keys are variable names)
     */
    public TerminalEnvironment(Map<String, String> env) {
        this(env, null);
    }

    private TerminalEnvironment(Map<String, String> env, ColorDepth startupDepth) {
        this.term = env.get("TERM");
        this.termProgram = env.get("TERM_PROGRAM");
        this.terminalEmulator = env.get("TERMINAL_EMULATOR");
        this.colorterm = env.get("COLORTERM");

        this.kittyWindowId = env.get("KITTY_WINDOW_ID");
        this.ghosttyResourcesDir = env.get("GHOSTTY_RESOURCES_DIR");
        this.weztermPane = env.get("WEZTERM_PANE");
        this.itermSessionId = env.get("ITERM_SESSION_ID");
        this.wtSession = sessionMarker(env.get("WT_SESSION"));
        this.wtProfileId = sessionMarker(env.get("WT_PROFILE_ID"));
        this.conEmuPid = env.get("ConEmuPID");
        this.conEmuAnsi = env.get("ConEmuANSI");
        this.alacrittySocket = env.get("ALACRITTY_SOCKET");
        this.tmux = env.get("TMUX");
        this.tmuxPassthrough = env.get("TMUX_PASSTHROUGH");

        this.colorFgBg = env.get("COLORFGBG");
        this.appleInterfaceStyle = env.get("APPLE_INTERFACE_STYLE");

        // Compute derived values. Identity, multiplexer, and color hints
        // delegate to the canonical heuristics shared with terminal-detect
        // (#416); this class keeps the TerminalType mapping and the
        // terminal-api predicates built on top of it.
        this.inTmux = tmux != null && !tmux.isEmpty();
        this.inScreen = term != null && term.toLowerCase(Locale.ROOT).startsWith("screen");
        this.tmuxPassthroughEnabled = computeTmuxPassthrough();
        this.terminalType = computeTerminalType(env);
        this.defaultColorDepth = startupDepth != null ? startupDepth : computeColorDepth();
    }

    /**
     * Get the singleton instance.
     *
     * @return the terminal environment instance
     */
    public static TerminalEnvironment getInstance() {
        if (instance == null) {
            synchronized (TerminalEnvironment.class) {
                if (instance == null) {
                    instance = new TerminalEnvironment();
                }
            }
        }
        return instance;
    }

    /**
     * Force re-parsing of environment variables.
     * <p>
     * This is rarely needed since environment variables typically don't
     * change during JVM lifetime. Useful for testing or when environment
     * is modified programmatically.
     */
    public static void refresh() {
        synchronized (TerminalEnvironment.class) {
            instance = new TerminalEnvironment();
        }
    }

    // ==================== Raw Environment Variable Accessors ====================

    /**
     * Get the TERM environment variable.
     *
     * @return TERM value, or null if not set
     */
    public String getTerm() {
        return term;
    }

    /**
     * Get the TERM_PROGRAM environment variable.
     *
     * @return TERM_PROGRAM value, or null if not set
     */
    public String getTermProgram() {
        return termProgram;
    }

    /**
     * Get the TERMINAL_EMULATOR environment variable (used by JetBrains IDEs).
     *
     * @return TERMINAL_EMULATOR value, or null if not set
     */
    public String getTerminalEmulator() {
        return terminalEmulator;
    }

    /**
     * Get the COLORTERM environment variable.
     *
     * @return COLORTERM value, or null if not set
     */
    public String getColorterm() {
        return colorterm;
    }

    /**
     * Get the COLORFGBG environment variable (foreground/background colors).
     *
     * @return COLORFGBG value, or null if not set
     */
    public String getColorFgBg() {
        return colorFgBg;
    }

    /**
     * Get the APPLE_INTERFACE_STYLE environment variable (macOS dark mode).
     *
     * @return APPLE_INTERFACE_STYLE value, or null if not set
     */
    public String getAppleInterfaceStyle() {
        return appleInterfaceStyle;
    }

    // ==================== Terminal-Specific Checks ====================

    /**
     * Check if running in Kitty terminal.
     *
     * @return true if KITTY_WINDOW_ID is set
     */
    public boolean isKitty() {
        return kittyWindowId != null;
    }

    /**
     * Check if running in Ghostty terminal.
     *
     * @return true if GHOSTTY_RESOURCES_DIR is set
     */
    public boolean isGhostty() {
        return ghosttyResourcesDir != null;
    }

    /**
     * Check if running in WezTerm.
     *
     * @return true if WEZTERM_PANE is set
     */
    public boolean isWezTerm() {
        return weztermPane != null;
    }

    /**
     * Check if running in iTerm2.
     *
     * @return true if ITERM_SESSION_ID is set
     */
    public boolean isITerm2() {
        return itermSessionId != null;
    }

    /**
     * Check if running in Windows Terminal.
     * <p>
     * Uses the identity derived from this instance's environment. Explicit
     * IDE-host facts take precedence over inherited launcher markers.
     * Process-global defaults and installed applications are not evidence.
     *
     * @return true if running inside Windows Terminal
     */
    public boolean isWindowsTerminal() {
        return terminalType == Device.TerminalType.WINDOWS_TERMINAL;
    }

    /**
     * Check if running in ConEmu or Cmder.
     *
     * @return true if ConEmuPID or ConEmuANSI is set
     */
    public boolean isConEmu() {
        return conEmuPid != null || conEmuAnsi != null;
    }

    /**
     * Check if running in Alacritty.
     *
     * @return true if ALACRITTY_SOCKET is set
     */
    public boolean isAlacritty() {
        return alacrittySocket != null;
    }

    /**
     * Check if running in a JetBrains IDE terminal (IntelliJ, PyCharm, etc.).
     *
     * @return true if TERMINAL_EMULATOR contains "JetBrains" or "JediTerm"
     */
    public boolean isJetBrains() {
        if (terminalEmulator == null) {
            return false;
        }
        return terminalEmulator.contains("JetBrains") || terminalEmulator.contains("JediTerm");
    }

    /**
     * Check if running inside tmux.
     *
     * @return true if TMUX is set
     */
    public boolean isInTmux() {
        return inTmux;
    }

    /**
     * Check if running inside GNU Screen.
     *
     * @return true if TERM starts with "screen"
     */
    public boolean isInScreen() {
        return inScreen;
    }

    /**
     * Check if running inside a terminal multiplexer (tmux or screen).
     * <p>
     * Delegates to the canonical heuristics shared with terminal-detect.
     *
     * @return true if in tmux or screen
     */
    public boolean isInMultiplexer() {
        return TerminalHeuristics.isInMultiplexer(tmux, term);
    }

    /**
     * Check if tmux passthrough is enabled.
     *
     * @return true if TMUX_PASSTHROUGH indicates passthrough is enabled
     */
    public boolean isTmuxPassthroughEnabled() {
        return tmuxPassthroughEnabled;
    }

    /**
     * Check if true color is explicitly indicated by COLORTERM.
     * <p>
     * Delegates to the canonical heuristics shared with terminal-detect.
     *
     * @return true if COLORTERM is "truecolor" or "24bit"
     */
    public boolean isTrueColorIndicated() {
        return TerminalHeuristics.isTrueColorIndicated(colorterm);
    }

    /**
     * Check if macOS dark mode is enabled.
     *
     * @return true if APPLE_INTERFACE_STYLE is "Dark"
     */
    public boolean isMacOsDarkMode() {
        return "Dark".equalsIgnoreCase(appleInterfaceStyle);
    }

    // ==================== Derived Values ====================

    /**
     * Get the detected terminal type.
     * <p>
     * This is computed once from environment variables and cached.
     *
     * @return the detected terminal type
     */
    public Device.TerminalType getTerminalType() {
        return terminalType;
    }

    /**
     * Get the default color depth for this terminal.
     * <p>
     * This is based on COLORTERM, TERM, and terminal type detection.
     *
     * @return the detected color depth
     */
    public ColorDepth getDefaultColorDepth() {
        return defaultColorDepth;
    }

    /**
     * Check if OSC queries are likely supported.
     * <p>
     * This considers JetBrains terminals (which don't support OSC),
     * multiplexers (which block OSC by default), and outer terminal
     * detection.
     *
     * @return true if OSC queries are likely supported
     */
    public boolean supportsOscQueries() {
        // JetBrains doesn't support OSC queries
        if (isJetBrains()) {
            return false;
        }

        // Check for outer terminal in nested sessions
        if (hasKnownOuterTerminal()) {
            return true;
        }

        // Multiplexers block OSC unless passthrough is enabled
        if (isInMultiplexer()) {
            return tmuxPassthroughEnabled;
        }

        // Check terminal type
        return terminalType.supports(Device.OscCode.FOREGROUND) &&
                terminalType.supports(Device.OscCode.BACKGROUND);
    }

    /**
     * Check if Mode 2027 (grapheme cluster segmentation) is likely supported.
     * <p>
     * This delegates to the detected terminal type's grapheme cluster mode support.
     *
     * @return true if Mode 2027 is likely supported
     */
    public boolean supportsGraphemeClusterMode() {
        return terminalType.supportsGraphemeClusterMode();
    }

    /**
     * Check if Mode 2026 (synchronized output) is likely supported.
     * <p>
     * This delegates to the detected terminal type's synchronized output support.
     *
     * @return true if Mode 2026 is likely supported
     */
    public boolean supportsSynchronizedOutput() {
        return terminalType.supportsSynchronizedOutput();
    }

    /**
     * Check if OSC 133 shell integration is likely supported.
     * <p>
     * This delegates to the detected terminal type's shell integration support.
     *
     * @return true if OSC 133 shell integration is likely supported
     */
    public boolean supportsShellIntegration() {
        return terminalType.supportsShellIntegration();
    }

    /**
     * Check if OSC 8 hyperlinks are likely supported.
     * <p>
     * This delegates to the detected terminal type's hyperlink support.
     *
     * @return true if OSC 8 hyperlinks are likely supported
     */
    public boolean supportsHyperlinks() {
        return terminalType.supportsHyperlinks();
    }

    /**
     * Check if a known OSC-capable outer terminal is detected.
     * <p>
     * This is useful for nested terminal sessions (e.g., tmux inside Kitty).
     *
     * @return true if a known outer terminal is detected
     */
    public boolean hasKnownOuterTerminal() {
        return isKitty() || isGhostty() || isWezTerm() ||
                isITerm2() || isAlacritty();
    }

    // ==================== Private Helper Methods ====================

    private static String sessionMarker(String value) {
        return value == null || value.trim().isEmpty() ? null : value;
    }

    private boolean computeTmuxPassthrough() {
        if (!inTmux) {
            return false;
        }
        if (tmuxPassthrough == null) {
            return false;
        }
        return "1".equals(tmuxPassthrough) ||
                "true".equalsIgnoreCase(tmuxPassthrough) ||
                "on".equalsIgnoreCase(tmuxPassthrough);
    }

    /**
     * Compute the terminal type from the captured environment by mapping
     * the canonical heuristics name onto {@link Device.TerminalType}.
     * <p>
     * Identity detection itself lives in the shared
     * {@link TerminalHeuristics} (#416); this side owns only the enum
     * mapping. Identifier-style TERM values with no heuristic rule
     * ("iTerm.app", "Windows Terminal", ...) fall back to the exact
     * name lookup so explicitly typed identifiers keep resolving.
     */
    private Device.TerminalType computeTerminalType(Map<String, String> env) {
        String canonicalName = TerminalHeuristics.detectTerminalName(env);
        Device.TerminalType type = TerminalTypeLookup.BY_NAME.get(canonicalName);
        if (type == null && term != null) {
            type = TerminalTypeLookup.BY_NAME.get(term.toLowerCase(Locale.ROOT));
        }
        return type != null ? type : Device.TerminalType.UNKNOWN;
    }

    private static Map<String, Device.TerminalType> terminalTypes() {
        Map<String, Device.TerminalType> types = new HashMap<>();
        for (Device.TerminalType type : Device.TerminalType.values()) {
            types.put(type.getIdentifier().toLowerCase(Locale.ROOT), type);
            types.put(type.name().toLowerCase(Locale.ROOT).replace('_', '-'), type);
        }
        return Collections.unmodifiableMap(types);
    }

    /**
     * Identify a terminal from its own type string without consulting the
     * process environment. Exact identifiers resolve first; everything
     * else goes through the shared heuristics chain.
     *
     * @param termType the device or TERM type, or null
     * @return the identified type, or UNKNOWN
     */
    public static Device.TerminalType detectTerminalType(String termType) {
        if (termType == null) {
            return Device.TerminalType.UNKNOWN;
        }
        String lower = termType.toLowerCase(Locale.ROOT);
        Device.TerminalType known = TerminalTypeLookup.BY_NAME.get(lower);
        if (known != null) {
            return known;
        }
        return terminalTypeForName(TerminalHeuristics.terminalNameFromTermType(lower));
    }

    /**
     * Map a canonical heuristics terminal name onto its type. The name-form
     * keys in {@link TerminalTypeLookup} cover every name the shared
     * heuristics can return.
     *
     * @param canonicalName the canonical terminal name
     * @return the matching type, or UNKNOWN
     */
    private static Device.TerminalType terminalTypeForName(String canonicalName) {
        Device.TerminalType type = TerminalTypeLookup.BY_NAME.get(canonicalName);
        return type != null ? type : Device.TerminalType.UNKNOWN;
    }

    private ColorDepth computeColorDepth() {
        if (isTrueColorIndicated() || terminalType.supportsTrueColor()) {
            return ColorDepth.TRUE_COLOR;
        }
        if (TerminalHeuristics.termIndicatesTrueColor(term)) {
            return ColorDepth.TRUE_COLOR;
        }
        if (TerminalHeuristics.termIndicates256Colors(term)) {
            return ColorDepth.COLORS_256;
        }
        return terminalType == Device.TerminalType.UNKNOWN
                ? ColorDepth.COLORS_8
                : terminalType.getDefaultColorDepth();
    }

    // Only the real process singleton is seeded from startup probe facts.
    // Explicit environments compute their own color depth instead.
    private static ColorDepth startupColorDepth() {
        TerminalCapabilities caps = TerminalCapabilities.getInstance();
        if (caps.supportsTrueColor()) {
            return ColorDepth.TRUE_COLOR;
        }
        if (caps.supports256Colors()) {
            return ColorDepth.COLORS_256;
        }
        return ColorDepth.COLORS_8;
    }

    // ==================== Static Convenience Methods ====================

    /**
     * Get the detected terminal type (convenience method).
     *
     * @return the detected terminal type
     */
    public static Device.TerminalType detectTerminalType() {
        return getInstance().getTerminalType();
    }

    /**
     * Get the detected color depth (convenience method).
     *
     * @return the detected color depth
     */
    public static ColorDepth detectColorDepth() {
        return getInstance().getDefaultColorDepth();
    }

    /**
     * Check if running in JetBrains IDE terminal (convenience method).
     *
     * @return true if in JetBrains terminal
     */
    public static boolean isJetBrainsTerminal() {
        return getInstance().isJetBrains();
    }

    /**
     * Check if OSC queries are supported (convenience method).
     *
     * @return true if OSC queries are likely supported
     */
    public static boolean isOscSupported() {
        return getInstance().supportsOscQueries();
    }

    @Override
    public String toString() {
        return "TerminalEnvironment{" +
                "terminalType=" + terminalType +
                ", colorDepth=" + defaultColorDepth +
                ", term='" + term + '\'' +
                ", termProgram='" + termProgram + '\'' +
                ", inTmux=" + inTmux +
                ", inScreen=" + inScreen +
                '}';
    }
}
