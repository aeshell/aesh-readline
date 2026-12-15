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
package org.aesh.terminal.tty.example;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;
import java.util.logging.ConsoleHandler;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.aesh.terminal.Device;
import org.aesh.terminal.detect.ModeSupport;
import org.aesh.terminal.detect.TerminalCapabilities;
import org.aesh.terminal.tty.local.TerminalConnection;
import org.aesh.terminal.utils.ANSI;
import org.aesh.terminal.utils.ANSIBuilder;
import org.aesh.terminal.utils.TerminalEnvironment;

/**
 * Example program demonstrating the terminal color detection API.
 * <p>
 * This program detects and displays:
 * <ul>
 * <li>Terminal color depth (8, 16, 256, or true color)</li>
 * <li>Terminal theme (light or dark background)</li>
 * <li>Actual foreground and background RGB colors (if detectable)</li>
 * <li>Suggested color codes for various message types</li>
 * <li>Detection self-check: probe paths and instance caching</li>
 * </ul>
 * <p>
 * Run with {@code -v} or {@code --verbose} flag to enable debug logging.
 *
 * @author <a href="mailto:spederse@redhat.com">Ståle W. Pedersen</a>
 */
public class TerminalColorExample {

    public TerminalColorExample() {
    }

    /**
     * Main entry point for the terminal color example.
     *
     * @param args command line arguments; use {@code -v} or {@code --verbose} to enable debug logging
     */
    public static void main(String[] args) {
        boolean verbose = false;
        for (String arg : args) {
            if ("-v".equals(arg) || "--verbose".equals(arg)) {
                verbose = true;
                break;
            }
        }

        if (verbose) {
            enableDebugLogging();
        }

        try {
            // Standalone probing first: once a TerminalConnection exists
            // its input pump competes for the same probe replies.
            Detection detection = detectAll();
            SelfCheck selfCheck = runSelfCheck();
            TerminalConnection connection = new TerminalConnection();
            runExample(connection, detection, selfCheck);
            connection.close();
        } catch (IOException e) {
            System.err.println("Error creating terminal connection: " + e.getMessage());
            System.exit(1);
        }
    }

    /** Detection results collected before any terminal reader exists. */
    private static final class Detection {
        TerminalCapabilities envCaps;
        long envTime;
        TerminalCapabilities asyncCaps;
        long asyncTime;
        boolean colorsReady;
        TerminalCapabilities fullCaps;
        long fullTime;
    }

    /**
     * Runs all standalone detection phases. Must complete before a
     * TerminalConnection is created: the connection's input pump reads
     * the same reply stream the probes listen on.
     *
     * @return the detection results with timings
     */
    private static Detection detectAll() {
        Detection detection = new Detection();
        // First, do environment-based detection (fast, no terminal queries)
        long envStart = System.currentTimeMillis();
        detection.envCaps = TerminalCapabilities.detect();
        detection.envTime = System.currentTimeMillis() - envStart;

        // Async detect: heuristics now, real colors in the background
        long asyncStart = System.currentTimeMillis();
        detection.asyncCaps = TerminalCapabilities.detectAsync();
        detection.colorsReady = false;
        try {
            detection.colorsReady = detection.asyncCaps.awaitColors(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        detection.asyncTime = System.currentTimeMillis() - asyncStart;

        // Full detect (env + platform theme + live terminal queries)
        long fullStart = System.currentTimeMillis();
        detection.fullCaps = TerminalCapabilities.detectFull();
        detection.fullTime = System.currentTimeMillis() - fullStart;
        return detection;
    }

    /**
     * Runs the terminal color detection example.
     *
     * @param connection the terminal connection to use for output
     * @param detection the pre-probed detection results
     * @param selfCheck the pre-probed self-check results
     */
    private static void runExample(TerminalConnection connection, Detection detection,
            SelfCheck selfCheck) {
        TerminalCapabilities envCaps = detection.envCaps;
        long envTime = detection.envTime;
        TerminalCapabilities asyncCaps = detection.asyncCaps;
        long asyncTime = detection.asyncTime;
        boolean colorsReady = detection.colorsReady;
        TerminalCapabilities fullCaps = detection.fullCaps;
        long fullTime = detection.fullTime;

        // Plain ANSI builder for the demo output itself
        ANSIBuilder builder = ANSIBuilder.builder();

        connection.write("\n");
        connection.write(builder.bold("=== Terminal Color Detection Example ===").toLine());
        connection.write("\n");

        // First, show environment-based detection (fast, no terminal query)
        builder.reset();
        connection.write(builder.bold("1. Environment-Based Detection").toLine());
        connection.write("   This uses environment variables only, no terminal queries.\n");
        connection.write("   Detection time: " + envTime + "ms\n");
        connection.write("\n");

        printCapability(connection, "   ", envCaps);

        connection.write("\n");
        builder.reset();
        connection.write(builder.bold("2. Async Detection (background color query)").toLine());
        connection.write("   Returns heuristics immediately, queries colors in the background.\n");
        connection.write("   Detection time: " + asyncTime + "ms (colors ready: " + colorsReady + ")\n");
        connection.write("\n");

        printCapability(connection, "   ", asyncCaps);

        connection.write("\n");
        builder.reset();
        connection.write(builder.bold("3. Full Detection (env + platform + live queries)").toLine());
        connection.write("   Queries platform theme, colors and palette.\n");
        connection.write("   Detection time: " + fullTime + "ms\n");
        connection.write("\n");

        printCapability(connection, "   ", fullCaps);

        connection.write("\n");
        builder.reset();
        connection.write(builder.bold("4. Color Demonstration").toLine());
        connection.write("   Using suggested colors based on detected theme:\n");
        connection.write("\n");

        demonstrateColors(connection, builder);

        connection.write("\n");
        builder.reset();
        connection.write(builder.bold("5. Color Depth Capabilities").toLine());
        connection.write("\n");

        demonstrateColorDepth(connection, builder, fullCaps);

        connection.write("\n");
        builder.reset();
        connection.write(builder.bold("6. Environment Variables").toLine());
        connection.write("\n");
        printEnvironmentVariables(connection, builder);

        connection.write("\n");
        builder.reset();
        connection.write(builder.bold("7. Detection Self-Check").toLine());
        connection.write("   Verifies probe paths and instance caching.\n");
        connection.write("\n");
        printSelfCheck(connection, builder, selfCheck);

        connection.write("\n");
    }

    /** Self-check outcomes collected before any terminal reader exists. */
    private static final class SelfCheck {
        boolean asyncShared;
        boolean colorsReady;
        boolean fullReusesAsync;
        boolean freshReprobes;
        boolean fullCached;
        long probeTime;
        Boolean grapheme;
        boolean measuredTheme;
    }

    /**
     * Verifies the detection probe paths and shared-instance caching.
     * <p>
     * Exercises the async background probe (single-session color plus
     * grapheme query), the async-to-full upgrade without re-probing, a
     * fresh full probe after invalidation, and repeat-call caching. Must
     * complete before a TerminalConnection is created, like all
     * standalone probing.
     *
     * @return the self-check outcomes for display
     */
    private static SelfCheck runSelfCheck() {
        SelfCheck check = new SelfCheck();

        // Async detections share one background query.
        TerminalCapabilities.invalidate();
        TerminalCapabilities firstAsync = TerminalCapabilities.detectAsync();
        TerminalCapabilities secondAsync = TerminalCapabilities.detectAsync();
        check.asyncShared = firstAsync == secondAsync;
        check.colorsReady = false;
        try {
            check.colorsReady = firstAsync.awaitColors(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        // Full detection upgrades the completed async instance instead
        // of probing a second time.
        TerminalCapabilities upgraded = TerminalCapabilities.detectFull();
        check.fullReusesAsync = upgraded == firstAsync;

        // A fresh full probe after invalidation re-probes, then caches.
        TerminalCapabilities.invalidate();
        long probeStart = System.currentTimeMillis();
        TerminalCapabilities fresh = TerminalCapabilities.detectFull();
        check.probeTime = System.currentTimeMillis() - probeStart;
        check.freshReprobes = fresh != upgraded;
        check.fullCached = TerminalCapabilities.detectFull() == fresh;

        // The grapheme answer is only set when the cursor-position probe
        // runs (DA1 received, Mode 2027 unsupported).
        check.grapheme = fresh.nativeGraphemeClustering();
        check.measuredTheme = fresh.backgroundRGB() != null;
        return check;
    }

    /**
     * Prints self-check outcomes as PASS/FAIL lines so a terminal run
     * shows which path regressed; a failure never aborts the demo itself.
     *
     * @param connection the terminal connection to use for output
     * @param builder the reusable ANSIBuilder instance
     * @param selfCheck the pre-probed self-check outcomes
     */
    private static void printSelfCheck(TerminalConnection connection, ANSIBuilder builder,
            SelfCheck selfCheck) {
        String indent = "   ";
        builder.reset();

        check(connection, indent, "Repeat async shares one query", selfCheck.asyncShared);
        check(connection, indent, "Async background probe finished", selfCheck.colorsReady);
        check(connection, indent, "Full reuses the async result", selfCheck.fullReusesAsync);
        check(connection, indent, "Fresh full re-probes after invalidate", selfCheck.freshReprobes);
        check(connection, indent, "Repeat full is cached", selfCheck.fullCached);
        connection.write(indent + "Fresh full probe time: " + selfCheck.probeTime + "ms\n");

        String clustering;
        if (selfCheck.grapheme == null) {
            clustering = "not probed";
        } else if (selfCheck.grapheme) {
            clustering = "yes";
        } else {
            clustering = "no";
        }
        connection.write(indent + "Native grapheme clustering: " + clustering + "\n");
        connection.write(indent + "Theme source: "
                + (selfCheck.measuredTheme ? "measured RGB" : "environment/platform hints") + "\n");
        connection.write("\n");
    }

    private static void check(TerminalConnection connection, String indent, String label, boolean ok) {
        connection.write(indent + (ok ? "PASS: " : "FAIL: ") + label + "\n");
    }

    /**
     * Describes a probed mode support value for display.
     *
     * @param mode the probed mode support, or null when never queried
     * @return a human-readable description
     */
    private static String describeMode(ModeSupport mode) {
        if (mode == null) {
            return "Not queried";
        }
        switch (mode) {
            case SUPPORTED:
                return "Yes";
            case NOT_SUPPORTED:
                return "No";
            default:
                return "No response";
        }
    }

    /**
     * Prints the terminal color capability information.
     *
     * @param connection the terminal connection to use for output
     * @param indent the indentation string to prefix each line
     * @param caps the detected terminal capabilities to print
     */
    private static void printCapability(TerminalConnection connection, String indent,
            TerminalCapabilities caps) {
        connection.write(indent + "True color:  " + (caps.supportsTrueColor() ? "Yes" : "No") + "\n");
        connection.write(indent + "256 colors:  " + (caps.supports256Colors() ? "Yes" : "No") + "\n");
        connection.write(indent + "Theme:       " + caps.theme() +
                (caps.theme().isDark() ? " (using light text colors)" : " (using dark text colors)") + "\n");
        connection.write(indent + "Mode 2026:   " + describeMode(caps.synchronizedOutputSupport()) + "\n");
        connection.write(indent + "Mode 2027:   " + describeMode(caps.graphemeClusterSupport()) + "\n");

        int[] bg = caps.backgroundRGB();
        if (bg != null) {
            connection.write(indent + "Background:  " + rgbToHex(bg) +
                    " RGB(" + bg[0] + ", " + bg[1] + ", " + bg[2] + ") " +
                    formatColorSwatch(bg) + "\n");
        } else {
            connection.write(indent + "Background:  Not detected\n");
        }

        int[] fg = caps.foregroundRGB();
        if (fg != null) {
            connection.write(indent + "Foreground:  " + rgbToHex(fg) +
                    " RGB(" + fg[0] + ", " + fg[1] + ", " + fg[2] + ") " +
                    formatColorSwatch(fg) + "\n");
        } else {
            connection.write(indent + "Foreground:  Not detected\n");
        }

        java.util.Map<Integer, int[]> palette = caps.paletteColors();
        if (!palette.isEmpty()) {
            connection.write(indent + "Palette:     " + palette.size() + " colors detected\n");
            // Show the 8 standard colors in a compact format
            StringBuilder swatches = new StringBuilder(indent + "             ");
            String[] names = { "Blk", "Red", "Grn", "Yel", "Blu", "Mag", "Cyn", "Wht" };
            for (int i = 0; i < 8; i++) {
                int[] color = palette.get(i);
                if (color != null) {
                    swatches.append(formatColorSwatch(color));
                }
            }
            connection.write(swatches + "\n");
            connection.write(indent + "             ");
            for (String name : names) {
                connection.write(name + " ");
            }
            connection.write("\n");
        } else {
            connection.write(indent + "Palette:     Not detected (OSC 4 not supported)\n");
        }
    }

    /**
     * Formats an RGB triple as a hex color string.
     *
     * @param rgb the RGB color values as an array of three integers
     * @return the hex string (e.g. "#FF8040")
     */
    private static String rgbToHex(int[] rgb) {
        return String.format("#%02X%02X%02X", rgb[0], rgb[1], rgb[2]);
    }

    /**
     * Formats a color swatch using 24-bit color escape sequences.
     *
     * @param rgb the RGB color values as an array of three integers
     * @return an ANSI escape sequence that displays a colored block
     */
    private static String formatColorSwatch(int[] rgb) {
        // Create a colored block using 24-bit color if available
        return "\u001B[48;2;" + rgb[0] + ";" + rgb[1] + ";" + rgb[2] + "m    " + ANSI.RESET;
    }

    /**
     * Demonstrates suggested colors for various message types based on terminal theme.
     *
     * @param connection the terminal connection to use for output
     * @param builder the reusable ANSIBuilder instance
     */
    private static void demonstrateColors(TerminalConnection connection, ANSIBuilder builder) {
        String indent = "   ";

        // Normal text - use textCode for suggested foreground
        builder.reset();
        connection.write(builder.append(indent).textCode(37).append("Normal text (code 37)").toLine());

        // Error - uses bright red for dark themes, dark red for light themes
        builder.reset();
        connection.write(builder.append(indent).error("Error message").toLine());

        // Success - uses bright green for dark themes, dark green for light themes
        builder.reset();
        connection.write(builder.append(indent).success("Success message").toLine());

        // Warning - uses bright yellow for dark themes, dark yellow for light themes
        builder.reset();
        connection.write(builder.append(indent).warning("Warning message").toLine());

        // Info - uses bright blue for dark themes, dark blue for light themes
        builder.reset();
        connection.write(builder.append(indent).info("Info message").toLine());

        // Debug - uses white for dark themes, gray for light themes (subdued)
        builder.reset();
        connection.write(builder.append(indent).debug("Debug message").toLine());

        // Trace - uses gray for both themes (least prominent)
        builder.reset();
        connection.write(builder.append(indent).trace("Trace message").toLine());

        // Timestamp - uses bright cyan for dark themes, dark cyan for light themes
        builder.reset();
        connection.write(builder.append(indent).timestamp("Timestamp").toLine());

        // Message - uses bright magenta for dark themes, dark magenta for light themes
        builder.reset();
        connection.write(builder.append(indent).message("Highlighted message").toLine());

        // Combined log line examples using ANSIBuilder chaining
        connection.write("\n");
        builder.reset();
        connection.write(builder.append(indent).append("Example log output (all levels):\n").toString());

        // ERROR level
        builder.reset();
        connection.write(builder.append(indent)
                .timestamp("2024-01-15 10:30:45").append(" ")
                .error("[ERROR]").append(" ")
                .append("Connection to database failed")
                .toLine());

        // WARN level
        builder.reset();
        connection.write(builder.append(indent)
                .timestamp("2024-01-15 10:30:46").append(" ")
                .warning("[WARN]").append(" ")
                .append("Low memory condition detected")
                .toLine());

        // INFO level
        builder.reset();
        connection.write(builder.append(indent)
                .timestamp("2024-01-15 10:30:47").append(" ")
                .info("[INFO]").append(" ")
                .message("Application started successfully")
                .toLine());

        // DEBUG level
        builder.reset();
        connection.write(builder.append(indent)
                .timestamp("2024-01-15 10:30:48").append(" ")
                .debug("[DEBUG]").append(" ")
                .append("Configuration loaded from /etc/app.conf")
                .toLine());

        // TRACE level
        builder.reset();
        connection.write(builder.append(indent)
                .timestamp("2024-01-15 10:30:49").append(" ")
                .trace("[TRACE]").append(" ")
                .append("Entering method processRequest()")
                .toLine());
    }

    /**
     * Demonstrates the color depth capabilities of the terminal.
     *
     * @param connection the terminal connection to use for output
     * @param builder the reusable ANSIBuilder instance
     * @param caps the detected terminal capabilities
     */
    private static void demonstrateColorDepth(TerminalConnection connection, ANSIBuilder builder,
            TerminalCapabilities caps) {
        String indent = "   ";

        builder.reset();
        connection.write(builder.append(indent).append("Supports any color:  ")
                .append(caps.supportsColor() ? "Yes" : "No").toLine());
        builder.reset();
        connection.write(builder.append(indent).append("Supports 256 colors: ")
                .append(caps.supports256Colors() ? "Yes" : "No").toLine());
        builder.reset();
        connection.write(builder.append(indent).append("Supports true color: ")
                .append(caps.supportsTrueColor() ? "Yes" : "No").toLine());

        if (caps.supports256Colors()) {
            connection.write("\n");
            builder.reset();
            connection.write(builder.append(indent).append("256-color palette sample:").toLine());
            // Build palette using bg256 for each color
            builder.reset();
            builder.append(indent);
            for (int i = 16; i < 52; i++) {
                builder.bg256(i).append("  ");
            }
            connection.write(builder.toLine());
        }

        if (caps.supportsTrueColor()) {
            connection.write("\n");
            builder.reset();
            connection.write(builder.append(indent).append("True color gradient sample:").toLine());
            // Build gradient using bgRgb for each color
            builder.reset();
            builder.append(indent);
            for (int i = 0; i < 36; i++) {
                int r = (int) (Math.sin(0.1 * i + 0) * 127 + 128);
                int g = (int) (Math.sin(0.1 * i + 2) * 127 + 128);
                int b = (int) (Math.sin(0.1 * i + 4) * 127 + 128);
                builder.bgRgb(r, g, b).append(" ");
            }
            connection.write(builder.toLine());
        }
    }

    /**
     * Prints relevant environment variables used for terminal detection.
     *
     * @param connection the terminal connection to use for output
     * @param builder the reusable ANSIBuilder instance
     */
    private static void printEnvironmentVariables(TerminalConnection connection, ANSIBuilder builder) {
        String indent = "   ";

        // First, show detected terminal type
        String detectedTerminal = detectTerminalType();
        builder.reset();
        connection.write(builder.append(indent).bold("Detected Terminal: " + detectedTerminal).toLine());
        connection.write("\n");

        String[] vars = { "TERM", "COLORTERM", "COLORFGBG", "TERM_PROGRAM",
                "TERMINAL_EMULATOR", "GHOSTTY_RESOURCES_DIR",
                "KITTY_WINDOW_ID", "WEZTERM_PANE", "ITERM_SESSION_ID",
                "APPLE_INTERFACE_STYLE", "TMUX", "ALACRITTY_SOCKET",
                "ConEmuPID", "WT_SESSION", "COMSPEC", "PROMPT",
                "MSYSTEM", "PSModulePath", "POWERSHELL_DISTRIBUTION_CHANNEL" };

        for (String var : vars) {
            String value = System.getenv(var);
            if (value != null) {
                // Truncate long values
                if (value.length() > 50) {
                    value = value.substring(0, 47) + "...";
                }
                builder.reset();
                connection.write(builder.append(indent).append(var).append(" = ").append(value).toLine());
            }
        }

        TerminalEnvironment env = TerminalEnvironment.getInstance();

        connection.write("\n");
        builder.reset();
        connection.write(builder.append(indent).append("OSC query supported: ")
                .append(env.supportsOscQueries() ? "Yes" : "No").toLine());
        builder.reset();
        connection.write(builder.append(indent).append("Running in multiplexer: ")
                .append(env.isInMultiplexer() ? "Yes" : "No").toLine());
        builder.reset();
        connection.write(builder.append(indent).append("Tmux passthrough: ")
                .append(env.isTmuxPassthroughEnabled() ? "Yes" : "No").toLine());

        Device.TerminalType termType = env.getTerminalType();
        builder.reset();
        connection.write(builder.append(indent).append("Theme mode query (CSI ? 996 n): ")
                .append(termType.supportsThemeDsr() ? "Yes" : "No").toLine());

        // Additional info for JetBrains
        if (env.isJetBrains()) {
            connection.write("\n");
            builder.reset();
            connection.write(builder.append(indent)
                    .faint("JetBrains IDE detected - theme read from config files").toLine());
        }

        // Additional info if in tmux
        if (env.isInTmux()) {
            connection.write("\n");
            builder.reset();
            connection.write(builder.append(indent)
                    .faint("Tip: If colors are not detected in tmux, try:").toLine());
            builder.reset();
            connection.write(builder.append(indent)
                    .faint("  1. tmux set -g allow-passthrough on").toLine());
            builder.reset();
            connection.write(builder.append(indent)
                    .faint("  2. export TMUX_PASSTHROUGH=1").toLine());
        }

        // Additional info for Windows cmd.exe
        String osName = System.getProperty("os.name", "").toLowerCase();
        if (osName.contains("win") && !env.isWindowsTerminal() && !env.isConEmu()) {
            connection.write("\n");
            builder.reset();
            connection.write(builder.append(indent)
                    .faint("Windows Build: " + getWindowsBuildInfo()).toLine());
            builder.reset();
            connection.write(builder.append(indent)
                    .faint("Note: Windows cmd.exe does not support OSC color queries.").toLine());
            builder.reset();
            connection.write(builder.append(indent)
                    .faint("Theme detection uses Windows registry settings.").toLine());
            builder.reset();
            connection.write(builder.append(indent)
                    .faint("For better color support, consider using Windows Terminal.").toLine());
        }
    }

    /**
     * Get Windows build information for display.
     *
     * @return a string with Windows build info
     */
    private static String getWindowsBuildInfo() {
        String osName = System.getProperty("os.name", "Unknown");
        String osVersion = System.getProperty("os.version", "Unknown");

        int build = getWindowsBuildNumber();
        if (build > 0) {
            String vtSupport = build >= 14931 ? " (VT sequences supported)" : " (VT sequences NOT supported)";
            return osName + " " + osVersion + " Build " + build + vtSupport;
        }

        return osName + " " + osVersion;
    }

    /**
     * Reads the Windows build number from the registry.
     * <p>
     * Local to this example: it is only display trivia for the demo
     * output, not terminal detection.
     *
     * @return the build number, or 0 if it cannot be determined
     */
    private static int getWindowsBuildNumber() {
        try {
            Process process = new ProcessBuilder("reg", "query",
                    "HKLM\\SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion",
                    "/v", "CurrentBuildNumber").start();
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                }
            }
            process.waitFor();
            Matcher matcher = Pattern.compile(
                    "CurrentBuildNumber\\s+REG_SZ\\s+(\\d+)").matcher(output);
            if (matcher.find()) {
                return Integer.parseInt(matcher.group(1));
            }
        } catch (Exception ignored) {
        }

        // Fallback: try to parse from os.version
        String[] parts = System.getProperty("os.version", "").split("\\.");
        if (parts.length >= 3) {
            try {
                return Integer.parseInt(parts[2]);
            } catch (NumberFormatException ignored) {
            }
        }

        return 0;
    }

    /**
     * Detect the terminal emulator type based on environment variables.
     * <p>
     * Uses {@link TerminalEnvironment} for centralized detection and provides
     * human-readable names for display.
     *
     * @return a human-readable terminal name
     */
    private static String detectTerminalType() {
        TerminalEnvironment env = TerminalEnvironment.getInstance();
        Device.TerminalType type = env.getTerminalType();

        // Map terminal types to human-readable names
        switch (type) {
            case JETBRAINS:
                return "JetBrains IDE (JediTerm)";
            case VSCODE:
                return "Visual Studio Code";
            case ITERM2:
                return "iTerm2";
            case KITTY:
                return "Kitty";
            case WEZTERM:
                return "WezTerm";
            case GHOSTTY:
                return "Ghostty";
            case ALACRITTY:
                return "Alacritty";
            case WINDOWS_TERMINAL:
                return "Windows Terminal";
            case CONEMU:
                return "ConEmu";
            case MINTTY:
                return "MinTTY / Git Bash";
            case TMUX:
                return "tmux";
            case SCREEN:
                return "GNU Screen";
            case APPLE_TERMINAL:
                return "Apple Terminal";
            case GNOME_TERMINAL:
                return "GNOME Terminal";
            case KONSOLE:
                return "Konsole";
            case FOOT:
                return "Foot";
            case CONTOUR:
                return "Contour";
            case RIO:
                return "Rio";
            case WARP:
                return "Warp";
            case WAVE:
                return "Wave";
            case HYPER:
                return "Hyper";
            case TABBY:
                return "Tabby";
            case EXTRATERM:
                return "Extraterm";
            case RXVT:
                return "rxvt/urxvt";
            case XTERM:
                return "xterm-compatible";
            case LINUX_CONSOLE:
                return "Linux Console";
            case UNKNOWN:
            default:
                // Fall back to TERM_PROGRAM or TERM if available
                String termProgram = env.getTermProgram();
                if (termProgram != null) {
                    return termProgram;
                }
                String term = env.getTerm();
                if (term != null) {
                    return term;
                }
                return "Unknown";
        }
    }

    /**
     * Enable debug logging for the terminal-detect classes.
     */
    private static void enableDebugLogging() {
        // Configure java.util.logging to show FINE level messages
        Logger logger = Logger.getLogger("org.aesh.terminal.detect");
        logger.setLevel(Level.FINE);

        // Also need a handler that will output FINE messages
        ConsoleHandler handler = new ConsoleHandler();
        handler.setLevel(Level.FINE);
        logger.addHandler(handler);

        // Don't pass to parent handlers to avoid duplicate output
        logger.setUseParentHandlers(false);

        System.out.println(ANSIBuilder.builder().faint("[Debug logging enabled for terminal-detect]").toString());
        System.out.println();
    }
}
