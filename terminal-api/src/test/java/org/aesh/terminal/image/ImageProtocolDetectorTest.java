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

import static org.junit.Assert.assertEquals;

import java.util.HashMap;
import java.util.Map;

import org.aesh.terminal.Device;
import org.aesh.terminal.detect.ImageProtocol;
import org.aesh.terminal.detect.TerminalHeuristics;
import org.aesh.terminal.utils.TerminalEnvironment;
import org.junit.Test;

/**
 * Pins the delegation of image protocol heuristics to the shared
 * {@link TerminalHeuristics} (#416): terminal-api must answer exactly
 * what terminal-detect answers for the same environment, including
 * the TERM-string fallback the typed-device path already used.
 */
public class ImageProtocolDetectorTest {

    private static Map<String, String> env(String... pairs) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }

    @Test
    public void testTermStringFallbackMatchesTerminalDetect() {
        // TERM=mlterm has no TerminalType rule; both modules must answer
        // Sixel through the shared TERM-string table.
        assertEquals(ImageProtocol.SIXEL,
                ImageProtocolDetector.detectFromEnvironment(new TerminalEnvironment(env("TERM", "mlterm"))));
        assertEquals(ImageProtocol.SIXEL,
                TerminalHeuristics.detectImageProtocol(
                        TerminalHeuristics.detectTerminalName(env("TERM", "mlterm")),
                        false, "mlterm", false, false, false));
    }

    @Test
    public void testWindowsTerminalTypeAnswersSixel() {
        assertEquals(ImageProtocol.SIXEL,
                ImageProtocolDetector.detectFromEnvironment(
                        new TerminalEnvironment(env("WT_SESSION", "fixture-session"))));
    }

    @Test
    public void testMultiplexerKittyFallsBackToNone() {
        // kitty behind tmux: APC-based Kitty graphics cannot pass through
        // and kitty has no Sixel support.
        assertEquals(ImageProtocol.NONE,
                ImageProtocolDetector.detectFromEnvironment(
                        new TerminalEnvironment(env("KITTY_WINDOW_ID", "1", "TMUX", "/tmp/tmux-0",
                                "TERM", "tmux-256color"))));
    }

    @Test
    public void testMultiplexerGhosttyFallsBackToSixel() {
        assertEquals(ImageProtocol.SIXEL,
                ImageProtocolDetector.detectFromEnvironment(
                        new TerminalEnvironment(env("GHOSTTY_RESOURCES_DIR", "/usr/share/ghostty",
                                "TMUX", "/tmp/tmux-0", "TERM", "tmux-256color"))));
    }

    @Test
    public void testEveryTerminalTypeHasACanonicalName() {
        // The delegation maps TerminalType -> canonical name via the enum
        // constant name; every type must resolve through the shared
        // name-keyed rules without throwing or silently missing.
        for (Device.TerminalType type : Device.TerminalType.values()) {
            String canonical = type.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
            ImageProtocol protocol = ImageProtocolDetector.getProtocolForTerminalType(type);
            assertEquals(ImageProtocol.class.cast(
                    TerminalHeuristics.imageProtocolForTerminalName(canonical)), protocol);
        }
    }
}
