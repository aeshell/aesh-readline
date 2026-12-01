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
package org.aesh.terminal.image;

import java.util.Locale;

import org.aesh.terminal.Device;
import org.aesh.terminal.DeviceAttributes;
import org.aesh.terminal.detect.ImageProtocol;
import org.aesh.terminal.detect.TerminalHeuristics;
import org.aesh.terminal.utils.TerminalEnvironment;

/**
 * Utility class for detecting terminal image protocol support.
 * <p>
 * Detection can be done in two ways:
 * <ul>
 * <li><b>Heuristic</b>: Based on TERM type and environment variables (fast, always available)</li>
 * <li><b>Authoritative</b>: Based on DA1 device attributes query (accurate, requires terminal query)</li>
 * </ul>
 * <p>
 * For best results, use {@link #detect(DeviceAttributes, String)} which combines both methods.
 * <p>
 * All heuristic rules (marker priority, per-terminal protocols, multiplexer
 * fallback, and TERM-string matching) delegate to the canonical
 * {@link TerminalHeuristics} shared with terminal-detect, so the two
 * modules cannot drift apart.
 */
public final class ImageProtocolDetector {

    private ImageProtocolDetector() {
    }

    /**
     * Detect the image protocol using both device attributes and terminal type.
     * <p>
     * This method provides the most accurate detection by:
     * <ol>
     * <li>Checking DA1 attributes for Sixel support (authoritative)</li>
     * <li>Falling back to heuristic detection based on terminal type</li>
     * </ol>
     *
     * @param attrs the device attributes from DA1 query (may be null)
     * @param termType the terminal type string (may be null)
     * @return the detected protocol, or NONE if unknown
     */
    public static ImageProtocol detect(DeviceAttributes attrs, String termType) {
        ImageProtocol envProtocol = checkEnvironment();

        if (envProtocol == ImageProtocol.KITTY || envProtocol == ImageProtocol.ITERM2) {
            return envProtocol;
        }

        if (termType != null) {
            ImageProtocol typeProtocol = getProtocolForTermType(termType);
            if (typeProtocol != ImageProtocol.NONE) {
                return typeProtocol;
            }
        }

        if (attrs != null && attrs.supportsSixel()) {
            return ImageProtocol.SIXEL;
        }

        return envProtocol;
    }

    /**
     * Detect the image protocol based on the terminal type string.
     * <p>
     * This is a heuristic method that does not query the terminal.
     * For more accurate detection, use {@link #detect(DeviceAttributes, String)}.
     *
     * @param termType the terminal type (e.g., from TERM environment variable)
     * @return the detected protocol, or NONE if unknown
     */
    public static ImageProtocol detectFromTermType(String termType) {
        if (termType == null) {
            return checkEnvironment();
        }

        ImageProtocol typeProtocol = getProtocolForTermType(termType);
        if (typeProtocol != ImageProtocol.NONE) {
            return typeProtocol;
        }

        return checkEnvironment();
    }

    /**
     * Detect image protocol from the current terminal environment.
     * <p>
     * This method uses {@link TerminalEnvironment} to detect the terminal type
     * and determine image protocol support.
     *
     * @return the detected protocol, or NONE if unknown
     */
    public static ImageProtocol detectFromEnvironment() {
        return detectFromEnvironment(TerminalEnvironment.getInstance());
    }

    /**
     * Detect an image protocol from explicitly captured terminal facts.
     * No process-global environment is consulted.
     *
     * @param env the captured terminal environment
     * @return the detected protocol, or NONE
     */
    public static ImageProtocol detectFromEnvironment(TerminalEnvironment env) {
        return TerminalHeuristics.detectImageProtocol(canonicalName(env.getTerminalType()),
                env.isInMultiplexer(), env.getTerm(),
                env.isGhostty(), env.isKitty(), env.isITerm2() || env.isWezTerm());
    }

    /**
     * Get the image protocol supported by a given terminal type.
     *
     * @param terminalType the detected terminal type
     * @return the image protocol supported by this terminal
     */
    public static ImageProtocol getProtocolForTerminalType(Device.TerminalType terminalType) {
        if (terminalType == null) {
            return ImageProtocol.NONE;
        }
        return TerminalHeuristics.imageProtocolForTerminalName(canonicalName(terminalType));
    }

    /**
     * Check environment variables to detect image protocol support.
     * <p>
     * When running inside a terminal multiplexer (tmux/screen), the Kitty
     * graphics protocol (APC-based) cannot pass through. In that case,
     * terminals that also support Sixel (DCS-based, which multiplexers
     * can forward) are detected as SIXEL instead.
     *
     * @return the detected protocol based on environment, or NONE
     */
    public static ImageProtocol checkEnvironment() {
        return detectFromEnvironment(TerminalEnvironment.getInstance());
    }

    /**
     * Get the image protocol based on a terminal type string.
     *
     * No process-global environment is consulted.
     *
     * @param termType the terminal type string (e.g., from TERM), or null
     * @return the detected protocol, or NONE
     */
    public static ImageProtocol getProtocolForTermType(String termType) {
        return TerminalHeuristics.imageProtocolFromTermType(termType);
    }

    /**
     * The canonical heuristics name for a terminal type: the enum constant
     * name in lowercase with underscores as dashes, which the shared
     * name-keyed rules understand.
     *
     * @param terminalType the terminal type, never null
     * @return the canonical terminal name
     */
    private static String canonicalName(Device.TerminalType terminalType) {
        return terminalType.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
