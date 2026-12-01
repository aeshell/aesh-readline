/*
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
 * Canonical environment-driven terminal heuristics shared by every module.
 * <p>
 * Before this class existed, {@code terminal-api} carried parallel copies of
 * the identity, multiplexer, image-protocol, color-hint, and FFM-ABI rules
 * ({@code TerminalEnvironment}, {@code ImageProtocolDetector},
 * {@code TerminalFeatures.isInMultiplexer}, {@code OSUtils.isFfmPosixSupported}),
 * and the copies drifted (missing recognizers, diverging fallbacks). This
 * zero-dependency module is below all of them, so it owns the single
 * implementation; those callers now delegate here.
 * <p>
 * Every method is a pure function of its arguments: no process environment
 * reads, no I/O, no static state, so the class is safe on cold-start paths
 * and inside closed-world native images.
 * <p>
 * Canonical terminal names are lowercase, dash-separated identifiers
 * ({@code "windows-terminal"}, {@code "linux-console"}, {@code "unknown"}).
 * {@code terminal-api} maps them onto {@code Device.TerminalType} through its
 * name-form lookup ({@code type.name().toLowerCase().replace('_', '-')}),
 * which covers every name these heuristics can return.
 *
 * @since 3.19.2
 */
public final class TerminalHeuristics {

    private TerminalHeuristics() {
    }

    // ==================== Multiplexer ====================

    /**
     * Whether the session runs inside tmux or GNU screen.
     *
     * @param tmux the TMUX environment value, may be null
     * @param term the TERM environment value, may be null
     * @return true inside tmux or screen
     */
    public static boolean isInMultiplexer(String tmux, String term) {
        if (tmux != null && !tmux.isEmpty()) {
            return true;
        }
        if (term == null) {
            return false;
        }
        String lower = term.toLowerCase(Locale.ROOT);
        return lower.startsWith("tmux") || lower.startsWith("screen");
    }

    // ==================== Terminal identity ====================

    /**
     * Detect the canonical terminal name from an environment map.
     * <p>
     * Priority: explicit IDE markers, terminal session markers,
     * {@code TERM_PROGRAM}, then the {@code TERM} type string.
     *
     * @param env the environment variable map
     * @return the canonical terminal name, never null
     */
    public static String detectTerminalName(Map<String, String> env) {
        String fromMarkers = terminalNameFromMarkers(env);
        if (fromMarkers != null) {
            return fromMarkers;
        }
        String fromProgram = terminalNameFromTermProgram(env.get("TERM_PROGRAM"));
        if (fromProgram != null) {
            return fromProgram;
        }
        return terminalNameFromTermType(env.get("TERM"));
    }

    /**
     * Session-marker identity: explicit IDE and terminal markers outrank
     * everything else. IDE terminals can inherit session markers from
     * their launcher, so TERM_PROGRAM/TERM only decide when no marker
     * matched.
     *
     * @param env the environment variable map
     * @return the canonical terminal name, or null when no marker matched
     */
    private static String terminalNameFromMarkers(Map<String, String> env) {
        if (isJetBrains(env.get("TERMINAL_EMULATOR"))) {
            return "jetbrains";
        }
        String termProgram = env.get("TERM_PROGRAM");
        if (termProgram != null && termProgram.toLowerCase(Locale.ROOT).contains("vscode")) {
            return "vscode";
        }
        if (env.get("KITTY_WINDOW_ID") != null) {
            return "kitty";
        }
        if (env.get("GHOSTTY_RESOURCES_DIR") != null) {
            return "ghostty";
        }
        if (env.get("WEZTERM_PANE") != null) {
            return "wezterm";
        }
        if (env.get("ITERM_SESSION_ID") != null) {
            return "iterm2";
        }
        if (sessionMarker(env.get("WT_SESSION")) != null || sessionMarker(env.get("WT_PROFILE_ID")) != null) {
            return "windows-terminal";
        }
        if (env.get("ConEmuPID") != null || env.get("ConEmuANSI") != null) {
            return "conemu";
        }
        if (env.get("ALACRITTY_SOCKET") != null) {
            return "alacritty";
        }
        return null;
    }

    /**
     * TERM_PROGRAM identity, consulted after session markers.
     *
     * @param termProgram the TERM_PROGRAM value, may be null
     * @return the canonical terminal name, or null when unmatched
     */
    private static String terminalNameFromTermProgram(String termProgram) {
        if (termProgram == null) {
            return null;
        }
        String lower = termProgram.toLowerCase(Locale.ROOT);
        if (lower.contains("iterm")) {
            return "iterm2";
        }
        if (lower.contains("apple_terminal") || lower.contains("terminal.app")) {
            return "apple-terminal";
        }
        if (lower.contains("wezterm")) {
            return "wezterm";
        }
        if (lower.contains("alacritty")) {
            return "alacritty";
        }
        if (lower.contains("kitty")) {
            return "kitty";
        }
        if (lower.contains("ghostty")) {
            return "ghostty";
        }
        if (lower.contains("hyper")) {
            return "hyper";
        }
        if (lower.contains("tabby") || lower.contains("terminus")) {
            return "tabby";
        }
        if (lower.contains("mintty")) {
            return "mintty";
        }
        if (lower.equals("tmux")) {
            return "tmux";
        }
        if (lower.equals("screen")) {
            return "screen";
        }
        return null;
    }

    /**
     * Identify a terminal from its own type string (the {@code TERM} value
     * or an explicitly configured device type) without consulting the
     * process environment.
     *
     * @param termType the terminal type string, or null
     * @return the canonical terminal name, never null
     */
    public static String terminalNameFromTermType(String termType) {
        if (termType == null) {
            return "unknown";
        }
        String lower = termType.toLowerCase(Locale.ROOT);
        // Multiplexers precede embedded emulator names such as screen.xterm.
        if (lower.startsWith("tmux")) {
            return "tmux";
        }
        if (lower.startsWith("screen")) {
            return "screen";
        }
        if (lower.contains("kitty")) {
            return "kitty";
        }
        if (lower.contains("ghostty")) {
            return "ghostty";
        }
        if (lower.contains("alacritty")) {
            return "alacritty";
        }
        if (lower.contains("wezterm")) {
            return "wezterm";
        }
        if (lower.contains("foot")) {
            return "foot";
        }
        if (lower.contains("contour")) {
            return "contour";
        }
        if (lower.contains("rio")) {
            return "rio";
        }
        if (lower.contains("konsole")) {
            return "konsole";
        }
        if (lower.contains("vte") || lower.contains("gnome")) {
            return "gnome-terminal";
        }
        if (lower.contains("rxvt")) {
            return "rxvt";
        }
        if (lower.contains("xterm")) {
            return "xterm";
        }
        if (lower.equals("linux")) {
            return "linux-console";
        }
        return "unknown";
    }

    /**
     * Whether the TERMINAL_EMULATOR value identifies a JetBrains IDE.
     *
     * @param terminalEmulator the TERMINAL_EMULATOR value, may be null
     * @return true for JetBrains/JediTerm consoles
     */
    public static boolean isJetBrains(String terminalEmulator) {
        return terminalEmulator != null &&
                (terminalEmulator.contains("JetBrains") || terminalEmulator.contains("JediTerm"));
    }

    private static String sessionMarker(String value) {
        return value == null || value.trim().isEmpty() ? null : value;
    }

    // ==================== Color hints ====================

    /**
     * Whether COLORTERM explicitly indicates 24-bit color.
     *
     * @param colorterm the COLORTERM value, may be null
     * @return true for "truecolor" or "24bit" (case-insensitive)
     */
    public static boolean isTrueColorIndicated(String colorterm) {
        if (colorterm == null) {
            return false;
        }
        String lower = colorterm.toLowerCase(Locale.ROOT);
        return "truecolor".equals(lower) || "24bit".equals(lower);
    }

    /**
     * Whether a TERM type string indicates 24-bit color.
     *
     * @param term the TERM value, may be null
     * @return true when the type contains a truecolor marker
     */
    public static boolean termIndicatesTrueColor(String term) {
        if (term == null) {
            return false;
        }
        String lower = term.toLowerCase(Locale.ROOT);
        return lower.contains("truecolor") || lower.contains("24bit") || lower.contains("direct");
    }

    /**
     * Whether a TERM type string indicates the 256-color palette.
     *
     * @param term the TERM value, may be null
     * @return true when the type contains a 256color marker
     */
    public static boolean termIndicates256Colors(String term) {
        if (term == null) {
            return false;
        }
        String lower = term.toLowerCase(Locale.ROOT);
        return lower.contains("256color") || lower.contains("256-color");
    }

    /**
     * Whether a canonical terminal name is known to support 24-bit color
     * even without a COLORTERM marker.
     *
     * @param terminalName the canonical terminal name
     * @return true for terminals with reliable true-color support
     */
    public static boolean isKnownTrueColorTerminal(String terminalName) {
        switch (terminalName) {
            case "kitty":
            case "ghostty":
            case "wezterm":
            case "iterm2":
            case "alacritty":
            case "vscode":
            case "windows-terminal":
            case "foot":
            case "contour":
            case "konsole":
            case "hyper":
            case "tabby":
            case "mintty":
                return true;
            default:
                return false;
        }
    }

    /**
     * Whether a canonical terminal name is known to support the 256-color
     * palette even without a TERM marker.
     *
     * @param terminalName the canonical terminal name
     * @return true for terminals with reliable 256-color support
     */
    public static boolean isKnown256ColorTerminal(String terminalName) {
        switch (terminalName) {
            case "xterm":
            case "apple-terminal":
            case "jetbrains":
                return true;
            default:
                return false;
        }
    }

    // ==================== Image protocol ====================

    /**
     * Detect the inline image protocol from environment-derived facts.
     * <p>
     * Priority: explicit terminal markers, the canonical terminal name,
     * then the TERM type string. Behind a multiplexer, Kitty graphics
     * (APC-based) cannot pass through, so terminals that also support
     * Sixel (DCS-based, which multiplexers forward) fall back to Sixel.
     *
     * @param terminalName the canonical terminal name, or "unknown"
     * @param inMultiplexer whether inside tmux or screen
     * @param termType the TERM value, may be null
     * @param ghosttyMarker whether GHOSTTY_RESOURCES_DIR is set
     * @param kittyMarker whether KITTY_WINDOW_ID is set
     * @param iterm2OrWezTermMarker whether ITERM_SESSION_ID or WEZTERM_PANE is set
     * @return the detected protocol, or NONE
     */
    public static ImageProtocol detectImageProtocol(String terminalName, boolean inMultiplexer,
            String termType, boolean ghosttyMarker, boolean kittyMarker, boolean iterm2OrWezTermMarker) {
        if (ghosttyMarker) {
            // Ghostty supports both Kitty graphics and Sixel
            return inMultiplexer ? ImageProtocol.SIXEL : ImageProtocol.KITTY;
        }
        if (kittyMarker) {
            // Kitty does not support Sixel
            return inMultiplexer ? ImageProtocol.NONE : ImageProtocol.KITTY;
        }
        if (iterm2OrWezTermMarker) {
            return ImageProtocol.ITERM2;
        }

        ImageProtocol fromName = imageProtocolForTerminalName(terminalName);
        if (fromName != ImageProtocol.NONE) {
            if (inMultiplexer && fromName == ImageProtocol.KITTY) {
                return multiplexerImageProtocolFallback(terminalName);
            }
            return fromName;
        }

        if (termType != null) {
            return imageProtocolFromTermType(termType);
        }

        return ImageProtocol.NONE;
    }

    /**
     * Get the image protocol supported by a canonical terminal name.
     *
     * @param terminalName the canonical terminal name
     * @return the protocol, or NONE
     */
    public static ImageProtocol imageProtocolForTerminalName(String terminalName) {
        switch (terminalName) {
            case "kitty":
            case "ghostty":
            case "konsole":
                return ImageProtocol.KITTY;
            case "iterm2":
            case "wezterm":
            case "mintty":
            case "vscode":
            case "tabby":
            case "hyper":
                return ImageProtocol.ITERM2;
            case "foot":
            case "contour":
            case "windows-terminal":
                return ImageProtocol.SIXEL;
            default:
                // xterm can support Sixel depending on compile options and
                // GNOME Terminal does not support images: both stay NONE.
                return ImageProtocol.NONE;
        }
    }

    /**
     * Get the image protocol from a terminal type string (e.g. TERM).
     *
     * @param termType the terminal type string, or null
     * @return the protocol, or NONE
     */
    public static ImageProtocol imageProtocolFromTermType(String termType) {
        if (termType == null) {
            return ImageProtocol.NONE;
        }
        String lower = termType.toLowerCase(Locale.ROOT);

        if (lower.contains("kitty") || lower.contains("ghostty") || lower.contains("konsole")) {
            return ImageProtocol.KITTY;
        }

        if (lower.contains("iterm") || lower.contains("wezterm") || lower.contains("mintty") ||
                lower.contains("vscode") || lower.contains("tabby") || lower.contains("hyper")) {
            return ImageProtocol.ITERM2;
        }

        if (lower.contains("mlterm") || lower.contains("foot") || lower.contains("contour") ||
                lower.contains("yaft") || lower.contains("ctx") || lower.contains("darktile")) {
            return ImageProtocol.SIXEL;
        }

        return ImageProtocol.NONE;
    }

    /**
     * Best image protocol for a terminal behind a multiplexer.
     *
     * @param terminalName the canonical terminal name
     * @return Sixel for terminals that also support it, else NONE
     */
    public static ImageProtocol multiplexerImageProtocolFallback(String terminalName) {
        switch (terminalName) {
            case "ghostty":
            case "konsole":
                return ImageProtocol.SIXEL;
            default:
                return ImageProtocol.NONE;
        }
    }

    // ==================== Platform ABI ====================

    /**
     * Whether the FFM-based POSIX backends support the given platform.
     * <p>
     * The versioned FFM layouts only implement two families — Linux and
     * macOS — on 64-bit x86 and ARM. Every other POSIX system would take
     * the Linux branch of a two-way OS check and read foreign structs with
     * the wrong layout, so those platforms must decline to the portable
     * subprocess fallback instead.
     *
     * @param osName the os.name value, any case
     * @param osArch the os.arch value, any case
     * @return true only for Linux/macOS on x86_64/aarch64
     */
    public static boolean isFfmPosixSupported(String osName, String osArch) {
        String os = osName.toLowerCase(Locale.ROOT);
        boolean supportedOs = os.contains("linux") || os.startsWith("mac") || os.contains("darwin");
        if (!supportedOs) {
            return false;
        }
        String arch = osArch.toLowerCase(Locale.ROOT);
        // Layouts are documented for 64-bit x86/ARM only, and the poll()
        // descriptor maps nfds_t as 8 bytes on Linux but 4 on 32-bit
        // kernels — unknown or 32-bit arches decline to stty.
        return arch.equals("amd64") || arch.equals("x86_64")
                || arch.equals("aarch64") || arch.equals("arm64");
    }
}
