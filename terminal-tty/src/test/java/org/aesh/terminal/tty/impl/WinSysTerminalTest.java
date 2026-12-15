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
package org.aesh.terminal.tty.impl;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.function.Function;

import org.aesh.terminal.detect.win.WinConsoleNative;
import org.aesh.terminal.tty.Capability;
import org.aesh.terminal.tty.local.TerminalConnection;
import org.junit.Test;

/**
 * Tests for WinSysTerminal key event processing logic.
 * <p>
 * These tests exercise the static {@code processKeyEvent()} method directly,
 * so they run on all platforms (no Windows console required).
 * <p>
 * Note: ENABLE_VIRTUAL_TERMINAL_INPUT is deliberately not enabled on the
 * console input handle. That flag causes Windows to generate duplicate
 * KEY_EVENT records per keypress, leading to double character input (#276).
 * Input is handled via traditional ReadConsoleInput KEY_EVENT records with
 * manual virtual key code to ANSI escape sequence translation.
 */
public class WinSysTerminalTest {

    // KEY_EVENT type constant (matches WinConsoleNative.KEY_EVENT)
    private static final int KEY_EVENT = 1;

    // Control key state constants (match WinSysTerminal fields)
    private static final int LEFT_ALT_PRESSED = 0x0002;
    private static final int LEFT_CTRL_PRESSED = 0x0008;
    private static final int SHIFT_PRESSED = 0x0010;

    // Stub lookups — return null for most keys (no terminfo database needed)
    private static final Function<Short, String> NO_ESCAPE = vk -> null;
    private static final Function<Capability, String> NO_CAPABILITY = cap -> null;

    // Simple arrow key lookup for virtual key tests
    private static final Function<Short, String> ARROW_ESCAPE = vk -> {
        switch (vk) {
            case 0x25:
                return "\033[D"; // VK_LEFT
            case 0x26:
                return "\033[A"; // VK_UP
            case 0x27:
                return "\033[C"; // VK_RIGHT
            case 0x28:
                return "\033[B"; // VK_DOWN
            default:
                return null;
        }
    };

    /**
     * Build a KEY_EVENT array matching the Windows INPUT_RECORD format.
     * Format: {KEY_EVENT, keyDown, repeatCount, vKeyCode, unicodeChar, controlKeyState}
     */
    private static int[] keyEvent(boolean keyDown, int repeatCount, int vKeyCode,
            char unicodeChar, int controlKeyState) {
        return new int[] { KEY_EVENT, keyDown ? 1 : 0, repeatCount, vKeyCode,
                unicodeChar, controlKeyState };
    }

    // ==================== Basic key-down / key-up ====================

    @Test
    public void testKeyDownProducesCharacter() {
        int[] event = keyEvent(true, 1, 0x41, 'a', 0); // VK_A
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertArrayEquals("Key-down should produce 'a'", new byte[] { 'a' }, result);
    }

    @Test
    public void testKeyUpFiltered() {
        int[] event = keyEvent(false, 1, 0x41, 'a', 0);
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertEquals("Key-up should be filtered", 0, result.length);
    }

    @Test
    public void testFullKeypressCycle() {
        // Simulate key-down + key-up for 'a' — only key-down produces output
        int[] down = keyEvent(true, 1, 0x41, 'a', 0);
        int[] up = keyEvent(false, 1, 0x41, 'a', 0);

        byte[] r1 = WinSysTerminal.processKeyEvent(down, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        byte[] r2 = WinSysTerminal.processKeyEvent(up, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());

        assertArrayEquals("Key-down should produce 'a'", new byte[] { 'a' }, r1);
        assertEquals("Key-up should be filtered", 0, r2.length);
    }

    // ==================== Virtual keys (arrows, F-keys) ====================

    @Test
    public void testArrowKeyProducesEscapeSequence() {
        int[] event = keyEvent(true, 1, 0x25, '\0', 0); // VK_LEFT
        byte[] result = WinSysTerminal.processKeyEvent(event, ARROW_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertArrayEquals("Left arrow should produce ESC[D",
                "\033[D".getBytes(), result);
    }

    @Test
    public void testVirtualKeyRepeatCount() {
        int[] event = keyEvent(true, 3, 0x27, '\0', 0); // VK_RIGHT x3
        byte[] result = WinSysTerminal.processKeyEvent(event, ARROW_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertArrayEquals("Right arrow x3 should produce ESC[C three times",
                "\033[C\033[C\033[C".getBytes(), result);
    }

    // ==================== Printable repeat counts ====================

    private static final Function<Capability, String> BTAB_CAPABILITY = cap -> "\033[Z";

    @Test
    public void testPrintableRepeatCount() {
        int[] event = keyEvent(true, 3, 0x41, 'A', 0); // A x3, coalesced hold
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertArrayEquals("Held A x3 should produce AAA",
                new byte[] { 'A', 'A', 'A' }, result);
    }

    @Test
    public void testPrintableSinglePressUnchanged() {
        int[] event = keyEvent(true, 1, 0x41, 'A', 0);
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertArrayEquals(new byte[] { 'A' }, result);
    }

    @Test
    public void testAltPrintableRepeatCount() {
        int[] event = keyEvent(true, 2, 0x41, 'A', LEFT_ALT_PRESSED);
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertArrayEquals("Alt-A x2 should repeat the ESC-prefixed unit",
                "\033A\033A".getBytes(), result);
    }

    @Test
    public void testControlPrintableRepeatCount() {
        int[] event = keyEvent(true, 2, 0x41, (char) 0x01, LEFT_CTRL_PRESSED); // Ctrl+A x2
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertArrayEquals(new byte[] { 0x01, 0x01 }, result);
    }

    @Test
    public void testShiftTabRepeatCount() {
        int[] event = keyEvent(true, 2, 0x09, '\t', SHIFT_PRESSED);
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, BTAB_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertArrayEquals("\033[Z\033[Z".getBytes(), result);
    }

    @Test
    public void testShiftTabWithoutCapabilityProducesNothing() {
        int[] event = keyEvent(true, 2, 0x09, '\t', SHIFT_PRESSED);
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertEquals(0, result.length);
    }

    @Test
    public void testAltNumpadKeyUpEmitsOnce() {
        // ALT+NumPad input method: character delivered on Alt key-up.
        int[] event = keyEvent(false, 1, 0x12, 'A', 0);
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertArrayEquals(new byte[] { 'A' }, result);
    }

    @Test
    public void testPlainKeyUpFiltered() {
        int[] event = keyEvent(false, 1, 0x41, 'A', 0);
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertEquals(0, result.length);
    }

    // ==================== Surrogate pairing across records ====================

    /**
     * Feed records through one shared pairing state, concatenating output.
     */
    private static byte[] processSequence(int[][] events, Charset charset) {
        return processSequence(events, NO_ESCAPE, charset);
    }

    private static byte[] processSequence(int[][] events,
            Function<Short, String> escapeLookup, Charset charset) {
        WinSysTerminal.PendingSurrogate pending = new WinSysTerminal.PendingSurrogate();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int[] event : events) {
            byte[] bytes = WinSysTerminal.processKeyEvent(
                    event, escapeLookup, NO_CAPABILITY, charset, pending);
            out.write(bytes, 0, bytes.length);
        }
        return out.toByteArray();
    }

    private static int[] keyDown(int vKeyCode, char unicodeChar, int controlKeyState) {
        return keyEvent(true, 1, vKeyCode, unicodeChar, controlKeyState);
    }

    @Test
    public void testSurrogatePairAcrossRecords() {
        byte[] result = processSequence(new int[][] {
                keyEvent(true, 1, 0, (char) 0xD83D, 0),
                keyEvent(true, 1, 0, (char) 0xDE00, 0),
        }, StandardCharsets.UTF_8);
        assertArrayEquals(new String(new int[] { 0x1F600 }, 0, 1)
                .getBytes(StandardCharsets.UTF_8), result);
    }

    @Test
    public void testHighThenOrdinaryKeepsBoth() {
        byte[] result = processSequence(new int[][] {
                keyEvent(true, 1, 0, (char) 0xD83D, 0),
                keyDown(0, 'X', 0),
        }, StandardCharsets.UTF_8);
        assertArrayEquals(new byte[] { '?', 'X' }, result);
    }

    @Test
    public void testLoneLowSurrogate() {
        byte[] result = processSequence(new int[][] {
                keyDown(0, (char) 0xDC00, 0),
        }, StandardCharsets.UTF_8);
        assertArrayEquals(new byte[] { '?' }, result);
    }

    @Test
    public void testFlushedHighBeforeVirtualKey() {
        byte[] result = processSequence(new int[][] {
                keyEvent(true, 1, 0, (char) 0xD83D, 0),
                keyEvent(true, 1, 0x25, '\0', 0),
        }, ARROW_ESCAPE, StandardCharsets.UTF_8);
        assertArrayEquals(("?" + (char) 27 + "[D").getBytes(), result);
    }

    @Test
    public void testPairRepeatCount() {
        byte[] result = processSequence(new int[][] {
                keyEvent(true, 1, 0, (char) 0xD83D, 0),
                keyEvent(true, 3, 0, (char) 0xDE00, 0),
        }, StandardCharsets.UTF_8);
        byte[] pair = new String(new int[] { 0x1F600 }, 0, 1).getBytes(StandardCharsets.UTF_8);
        assertEquals(3 * pair.length, result.length);
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < pair.length; j++) {
                assertEquals(pair[j], result[i * pair.length + j]);
            }
        }
    }

    @Test
    public void testBmpCharsetHonored() {
        int[][] events = { keyDown(0, (char) 0xE9, 0) };
        assertArrayEquals(new byte[] { (byte) 0xC3, (byte) 0xA9 },
                processSequence(events, StandardCharsets.UTF_8));
        // ISO-8859-1 stands in for windows-1252 (same single-byte 0xE9):
        // extended charsets are not registered in native images.
        assertArrayEquals(new byte[] { (byte) 0xE9 },
                processSequence(events, StandardCharsets.ISO_8859_1));
    }

    @Test
    public void testAltNumpadWithPendingFlushes() {
        byte[] result = processSequence(new int[][] {
                keyEvent(true, 1, 0, (char) 0xD83D, 0),
                keyEvent(false, 1, 0x12, 'A', 0),
        }, StandardCharsets.UTF_8);
        assertArrayEquals(new byte[] { '?', 'A' }, result);
    }

    @Test
    public void testConnectionPushesInputCharset() throws IOException {
        TestableWinSysTerminal term = new TestableWinSysTerminal();
        TerminalConnection conn = new TerminalConnection(term);
        try {
            assertEquals(conn.inputEncoding(), term.getInputCharset());
        } finally {
            conn.close();
        }
    }

    @Test
    public void testUnmappedVirtualKeyProducesNothing() {
        int[] event = keyEvent(true, 1, 0xFF, '\0', 0); // unmapped vk
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertEquals("Unmapped virtual key should produce nothing", 0, result.length);
    }

    // ==================== Alt key combinations ====================

    @Test
    public void testAltKeyProducesEscPrefix() {
        int[] event = keyEvent(true, 1, 0x46, 'f', LEFT_ALT_PRESSED); // Alt+F
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertArrayEquals("Alt+F should produce ESC f", new byte[] { 0x1b, 'f' }, result);
    }

    @Test
    public void testAltGrNotTreatedAsAlt() {
        // AltGr = Alt+Ctrl — should NOT produce ESC prefix (needed for non-US keyboards)
        int[] event = keyEvent(true, 1, 0x32, '@', LEFT_ALT_PRESSED | LEFT_CTRL_PRESSED);
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertArrayEquals("AltGr+@ should produce @ without ESC prefix",
                new byte[] { '@' }, result);
    }

    @Test
    public void testAltWithVirtualKey() {
        int[] event = keyEvent(true, 1, 0x25, '\0', LEFT_ALT_PRESSED); // Alt+Left
        byte[] result = WinSysTerminal.processKeyEvent(event, ARROW_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertArrayEquals("Alt+Left should produce ESC + ESC[D",
                "\033\033[D".getBytes(), result);
    }

    // ==================== Control characters ====================

    @Test
    public void testCtrlDProducesEof() {
        // Ctrl+D: vk=0x44, unicodeChar=0x04 (EOT)
        int[] event = keyEvent(true, 1, 0x44, '\u0004', LEFT_CTRL_PRESSED);
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertArrayEquals("Ctrl+D should produce 0x04", new byte[] { 0x04 }, result);
    }

    @Test
    public void testCtrlCProducesInterrupt() {
        // Ctrl+C: vk=0x43, unicodeChar=0x03 (ETX)
        int[] event = keyEvent(true, 1, 0x43, '\u0003', LEFT_CTRL_PRESSED);
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertArrayEquals("Ctrl+C should produce 0x03", new byte[] { 0x03 }, result);
    }

    // ==================== ALT+NumPad input method ====================

    @Test
    public void testAltNumPadOnKeyUp() {
        // ALT+NumPad: character is produced on ALT key-UP (vk=0x12, VK_MENU)
        int[] event = keyEvent(false, 1, 0x12, '\u00e9', 0); // key-up of ALT, char='é'
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertEquals("ALT+NumPad should produce the character on key-up",
                "\u00e9", new String(result, StandardCharsets.UTF_8));
    }

    @Test
    public void testNonAltKeyUpProducesNothing() {
        int[] event = keyEvent(false, 1, 0x41, 'a', 0); // key-up of 'A'
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertEquals("Non-ALT key-up should produce nothing", 0, result.length);
    }

    // ==================== Shift+Tab ====================

    @Test
    public void testShiftTabWithCapability() {
        Function<Capability, String> btabLookup = cap -> cap == Capability.key_btab ? "\033[Z" : null;

        int[] event = keyEvent(true, 1, 0x09, '\t', SHIFT_PRESSED); // Shift+Tab
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, btabLookup, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertArrayEquals("Shift+Tab should produce key_btab sequence",
                "\033[Z".getBytes(), result);
    }

    @Test
    public void testTabWithoutShift() {
        int[] event = keyEvent(true, 1, 0x09, '\t', 0); // Tab (no shift)
        byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                new WinSysTerminal.PendingSurrogate());
        assertArrayEquals("Tab should produce tab character",
                new byte[] { '\t' }, result);
    }

    // ==================== Special characters requiring Shift ====================

    @Test
    public void testSpecialCharsWithShift() {
        // Characters like @#$% require Shift on most keyboards
        char[] specials = { '@', '#', '$', '%', '!', '&' };
        for (char c : specials) {
            int[] event = keyEvent(true, 1, 0x32, c, SHIFT_PRESSED); // vk varies, but unicodeChar is set
            byte[] result = WinSysTerminal.processKeyEvent(event, NO_ESCAPE, NO_CAPABILITY, StandardCharsets.UTF_8,
                    new WinSysTerminal.PendingSurrogate());
            assertEquals("Shift+key for '" + c + "' should produce the character",
                    String.valueOf(c), new String(result, StandardCharsets.UTF_8));
        }
    }

    // ==================== Output transport selection ====================

    /**
     * WinSysTerminal with stubbed console access for headless testing.
     * Overrides every native touchpoint so no console, DLL, or FFM is needed.
     */
    private static class TestableWinSysTerminal extends WinSysTerminal {
        static boolean consoleValid = true;
        static boolean vtEnableResult = true;
        boolean vtOutputEnabled;

        TestableWinSysTerminal() throws IOException {
            super("test", false, SignalHandlers.SIG_DFL);
        }

        @Override
        protected boolean enableVTOutput() {
            vtOutputEnabled = true;
            return vtEnableResult;
        }

        @Override
        protected boolean isOutputConsoleValid() {
            return consoleValid;
        }

        @Override
        protected int getConsoleMode() {
            return 0;
        }

        @Override
        protected void setConsoleMode(int mode) {
        }

        @Override
        protected int getOutputConsoleMode() {
            return 0;
        }

        @Override
        protected void setOutputConsoleMode(int mode) {
        }

        @Override
        protected int getConsoleOutputCP() {
            return 65001;
        }

        @Override
        protected byte[] readConsoleInput() {
            return new byte[0];
        }

        @Override
        protected void pump() {
        }

        @Override
        public org.aesh.terminal.tty.Size getSize() {
            return new org.aesh.terminal.tty.Size(80, 24);
        }
    }

    @Test
    public void testValidConsoleSelectsWriteConsolePath() throws IOException {
        TestableWinSysTerminal.consoleValid = true;
        TestableWinSysTerminal.vtEnableResult = true;
        TestableWinSysTerminal term = new TestableWinSysTerminal();
        try {
            assertNotNull("Valid console should use the WriteConsoleW codepoint consumer",
                    term.getCodePointConsumer());
            assertTrue("VT output should still be enabled", term.vtOutputEnabled);
        } finally {
            term.close();
        }
    }

    @Test
    public void testInvalidConsoleFallsBackToEncoderPath() throws IOException {
        TestableWinSysTerminal.consoleValid = false;
        TestableWinSysTerminal.vtEnableResult = true;
        TestableWinSysTerminal term = new TestableWinSysTerminal();
        try {
            assertNull("Pipes should fall back to the Encoder byte stream (null consumer)",
                    term.getCodePointConsumer());
        } finally {
            TestableWinSysTerminal.consoleValid = true;
            term.close();
        }
    }

    @Test
    public void testVtFailureStillSelectsWriteConsolePath() throws IOException {
        TestableWinSysTerminal.consoleValid = true;
        TestableWinSysTerminal.vtEnableResult = false;
        TestableWinSysTerminal term = new TestableWinSysTerminal();
        try {
            // Transport depends only on having a real console: WriteConsoleW
            // renders text correctly with or without VT interpretation,
            // while the Encoder byte path depends on codepage agreement.
            assertNotNull("WriteConsoleW path must not depend on VTP success",
                    term.getCodePointConsumer());
        } finally {
            TestableWinSysTerminal.vtEnableResult = true;
            term.close();
        }
    }

    @Test
    public void testFailedConsoleModeMeansRedirect() {
        assertFalse("GetConsoleMode failure (-1) means file, pipe, or dead handle",
                WinSysTerminal.isConsoleModeValid(-1));
    }

    @Test
    public void testZeroModeStillMeansConsole() {
        assertTrue("mode 0 is a console with all flags off, not a redirect",
                WinSysTerminal.isConsoleModeValid(0));
    }

    @Test
    public void testTypicalModeMeansConsole() {
        assertTrue(WinSysTerminal.isConsoleModeValid(0x0007));
    }

    @Test
    public void testRedirectedOutputSelectsBytePath() throws IOException {
        // A pipe handle answers GetConsoleMode with -1: the stub reports
        // the redirect verdict the same way production now derives it.
        TestableWinSysTerminal.consoleValid = WinSysTerminal.isConsoleModeValid(-1);
        TestableWinSysTerminal term = new TestableWinSysTerminal();
        try {
            assertNull("redirected stdout must use the Encoder byte stream",
                    term.getCodePointConsumer());
        } finally {
            TestableWinSysTerminal.consoleValid = true;
            term.close();
        }
    }

    // ==================== pump start race (#424) ====================

    /**
     * Scriptable WinSysTerminal for the #424 pump race: every native
     * touchpoint is overridden, but the real {@code pump()} loop and the
     * real {@code readConsoleInput()} translation — including the
     * {@code inputCharset} and {@code pendingSurrogate} wiring — run as in
     * production, on the real pump thread.
     * <p>
     * The event queue is static because it must be populated BEFORE
     * construction: the whole point of the race is that a pre-queued key
     * event (typed while no terminal existed) may be read the moment the
     * pump starts. Same pattern as {@code StubWindowsTerminal}'s static
     * {@code INIT_MODE}.
     */
    private static class ScriptedWinSysTerminal extends WinSysTerminal {

        static final ConcurrentLinkedDeque<int[]> EVENTS = new ConcurrentLinkedDeque<>();
        static volatile boolean throwInVt;
        static volatile ScriptedWinSysTerminal lastFailed;
        /**
         * Sampled inside enableVTOutput() — after super() returned but
         * before startPump() — to prove the abstract constructor no longer
         * starts the pump (#424). No initializer on purpose: field
         * initializers run after the whole constructor chain, so one here
         * would overwrite the sampled value.
         */
        volatile boolean pumpAliveBeforeStartPump;

        ScriptedWinSysTerminal() throws IOException {
            super("pump-race", false, SignalHandlers.SIG_DFL);
        }

        @Override
        protected boolean enableVTOutput() {
            pumpAliveBeforeStartPump = pump.isAlive();
            if (throwInVt) {
                lastFailed = this;
                throw new IllegalStateException("vt setup failed");
            }
            return true;
        }

        @Override
        protected boolean isOutputConsoleValid() {
            return true;
        }

        @Override
        protected int getConsoleMode() {
            return 0;
        }

        @Override
        protected void setConsoleMode(int mode) {
        }

        @Override
        protected int getOutputConsoleMode() {
            return 0;
        }

        @Override
        protected void setOutputConsoleMode(int mode) {
        }

        @Override
        protected int getConsoleOutputCP() {
            return 65001;
        }

        @Override
        protected long inputHandle() {
            return 1L;
        }

        @Override
        protected int waitForInput(long handle, int timeoutMs) {
            return EVENTS.isEmpty() ? WinConsoleNative.WAIT_TIMEOUT : WinConsoleNative.WAIT_OBJECT_0;
        }

        @Override
        protected int pendingInputEvents(long handle) {
            return 0;
        }

        @Override
        protected int[] readRawConsoleInputEvent() {
            return EVENTS.poll();
        }

        @Override
        public org.aesh.terminal.tty.Size getSize() {
            return new org.aesh.terminal.tty.Size(80, 24);
        }
    }

    /** A KEY_EVENT record: {KEY_EVENT, keyDown, repeat, vKeyCode, unicodeChar, ctrlState}. */
    private static int[] keyDown(char unicodeChar) {
        return new int[] { KEY_EVENT, 1, 1, 0, unicodeChar, 0 };
    }

    @Test
    public void testPumpSurvivesPreQueuedInputAfterFullConstruction() throws Exception {
        // #424: keys typed before the terminal exists stay in the console
        // input buffer, so the pump can read one the moment it starts. The
        // pump must only observe the terminal after its field initializers
        // (inputCharset, pendingSurrogate) ran, or translation dies with an
        // NPE and all later input is lost.
        char high = Character.highSurrogate(0x1D11E);
        char low = Character.lowSurrogate(0x1D11E);
        ScriptedWinSysTerminal.EVENTS.clear();
        ScriptedWinSysTerminal.EVENTS.add(keyDown('a'));
        ScriptedWinSysTerminal.EVENTS.add(keyDown(high));
        ScriptedWinSysTerminal.EVENTS.add(keyDown(low));
        ScriptedWinSysTerminal.EVENTS.add(keyDown('q'));
        ScriptedWinSysTerminal term = new ScriptedWinSysTerminal();
        try {
            assertFalse("the pump must not be running before construction "
                    + "completes (#424)", term.pumpAliveBeforeStartPump);
            // Both NPE candidates are exercised: plain keys hit
            // getBytes(inputCharset), the pair hits pendingSurrogate.
            String expected = "a" + new String(Character.toChars(0x1D11E)) + "q";
            byte[] expectedBytes = expected.getBytes(Charset.defaultCharset());
            long deadline = System.currentTimeMillis() + 10_000;
            while (term.input().available() < expectedBytes.length
                    && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }
            assertTrue("pre-queued input must arrive (dead pump? #424), got "
                    + term.input().available() + " of " + expectedBytes.length + " bytes",
                    term.input().available() >= expectedBytes.length);
            byte[] actual = new byte[expectedBytes.length];
            for (int off = 0; off < actual.length;) {
                int read = term.input().read(actual, off, actual.length - off);
                assertTrue("read must not hit EOF", read >= 0);
                off += read;
            }
            assertArrayEquals("pre-queued keys must translate through the "
                    + "constructed terminal", expectedBytes, actual);
            assertTrue("pump must stay alive after consuming pre-queued input",
                    term.pump.isAlive());
        } finally {
            term.close();
            ScriptedWinSysTerminal.EVENTS.clear();
        }
    }

    @Test
    public void testFollowUpKeyArrivesAfterPreQueuedDrain() throws Exception {
        // The #424 symptom is input dying after the race: even when the
        // pre-queued keys drain, a key arriving later must still be read.
        ScriptedWinSysTerminal.EVENTS.clear();
        ScriptedWinSysTerminal.EVENTS.add(keyDown('a'));
        ScriptedWinSysTerminal term = new ScriptedWinSysTerminal();
        try {
            long deadline = System.currentTimeMillis() + 10_000;
            while (term.input().available() < 1 && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }
            // The queue is empty now: the pump idles in its wait. A key
            // arriving later must wake the same path.
            ScriptedWinSysTerminal.EVENTS.add(keyDown('z'));
            deadline = System.currentTimeMillis() + 10_000;
            boolean sawZ = false;
            while (!sawZ && System.currentTimeMillis() < deadline) {
                while (term.input().available() > 0) {
                    sawZ = sawZ || term.input().read() == 'z';
                }
                Thread.sleep(10);
            }
            assertTrue("a key typed after startup must reach the terminal", sawZ);
            assertTrue(term.pump.isAlive());
        } finally {
            term.close();
            ScriptedWinSysTerminal.EVENTS.clear();
        }
    }

    @Test
    public void testConstructorFailureReleasesSlotWithoutStartingPump() throws Exception {
        // When post-super() setup throws, the constructor must release the
        // live slot (and the shutdown hook) without ever starting the pump.
        ScriptedWinSysTerminal.EVENTS.clear();
        ScriptedWinSysTerminal.throwInVt = true;
        try {
            try {
                new ScriptedWinSysTerminal();
                fail("construction must fail when VT setup throws");
            } catch (IllegalStateException expected) {
            }
            assertTrue("failed construction must not start the pump",
                    !ScriptedWinSysTerminal.lastFailed.pump.isAlive());
        } finally {
            ScriptedWinSysTerminal.throwInVt = false;
            ScriptedWinSysTerminal.lastFailed = null;
        }
        // The single live slot is free again: a replacement constructs.
        ScriptedWinSysTerminal replacement = new ScriptedWinSysTerminal();
        try {
            assertTrue("replacement pump must run", replacement.pump.isAlive());
        } finally {
            replacement.close();
            ScriptedWinSysTerminal.EVENTS.clear();
        }
    }
}
