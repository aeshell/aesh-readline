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
package org.aesh.terminal.tty.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import org.aesh.terminal.Attributes;
import org.aesh.terminal.tty.Size;
import org.aesh.terminal.tty.impl.ExternalTerminal;
import org.aesh.terminal.tty.impl.PosixSysTerminal;
import org.aesh.terminal.tty.impl.Pty;
import org.aesh.terminal.utils.OSUtils;
import org.aesh.terminal.utils.TerminalEnvironment;
import org.junit.Test;

/**
 * Tests for TerminalConnection default charset selection (#280).
 * <p>
 * Cygwin/MSYS2 consoles speak UTF-8 while the JVM default on Windows
 * without beta-UTF-8 is a legacy codepage. Uses a fake Pty so a real
 * PosixSysTerminal constructs headless on all platforms.
 */
public class TerminalConnectionCharsetTest {

    /**
     * Fake PTY with canned attributes and memory streams — no subprocesses,
     * no native calls.
     */
    private static class FakePty implements Pty {
        @Override
        public InputStream getMasterInput() {
            return new ByteArrayInputStream(new byte[0]);
        }

        @Override
        public OutputStream getMasterOutput() {
            return new ByteArrayOutputStream();
        }

        @Override
        public InputStream getSlaveInput() {
            return new ByteArrayInputStream(new byte[0]);
        }

        @Override
        public OutputStream getSlaveOutput() {
            return new ByteArrayOutputStream();
        }

        @Override
        public Attributes getAttr() {
            return new Attributes();
        }

        @Override
        public void setAttr(Attributes attr) {
        }

        @Override
        public Size getSize() {
            return new Size(80, 24);
        }

        @Override
        public void close() {
        }
    }

    @Test
    public void testCygwinPosixDefaultsToUtf8() throws IOException {
        PosixSysTerminal term = new PosixSysTerminal("test", "ansi", new FakePty(), false);
        try {
            assertEquals(StandardCharsets.UTF_8,
                    TerminalConnection.defaultConnectionCharset(term, true));
        } finally {
            term.close();
        }
    }

    @Test
    public void testNonCygwinPosixKeepsJvmDefault() throws IOException {
        PosixSysTerminal term = new PosixSysTerminal("test", "ansi", new FakePty(), false);
        try {
            assertEquals(Charset.defaultCharset(),
                    TerminalConnection.defaultConnectionCharset(term, false));
        } finally {
            term.close();
        }
    }

    @Test
    public void testCygwinExternalKeepsJvmDefault() throws IOException {
        ExternalTerminal term = new ExternalTerminal("test", "ansi",
                new ByteArrayInputStream(new byte[0]), new ByteArrayOutputStream());
        try {
            assertEquals(Charset.defaultCharset(),
                    TerminalConnection.defaultConnectionCharset(term, true));
        } finally {
            term.close();
        }
    }

    @Test
    public void testConnectionWiringUsesHelper() throws IOException {
        // End-to-end through the public constructor: unspecified charsets
        // follow the helper's decision for the real environment. On
        // Cygwin-like Windows CI runners (Git for Windows sets MSYSTEM,
        // so IS_CYGWIN is genuinely true) that is UTF-8, elsewhere the
        // JVM default.
        PosixSysTerminal term = new PosixSysTerminal("test", "ansi", new FakePty(), false);
        Charset expected = TerminalConnection.defaultConnectionCharset(term, OSUtils.IS_CYGWIN);
        TerminalConnection conn = new TerminalConnection(term);
        try {
            assertEquals(expected, conn.inputEncoding());
            assertEquals(expected, conn.outputEncoding());
        } finally {
            conn.close();
        }
    }

    @Test
    public void testSystemTerminalCapturesItsLocalHostFacts() throws IOException {
        TerminalEnvironment environment = TerminalEnvironment.getInstance();
        PosixSysTerminal term = new PosixSysTerminal("test", "xterm-256color", new FakePty(), false);
        try {
            if (environment.getTerminalType() != org.aesh.terminal.Device.TerminalType.UNKNOWN) {
                assertEquals(environment.getTerminalType(), term.device().detectTerminalType());
            }
            assertEquals(environment.supportsOscQueries(), term.device().supportsOscQueries());
            assertEquals(environment.isInMultiplexer(), term.device().isMultiplexer());
            assertEquals(environment.isTmuxPassthroughEnabled(), term.device().isTmuxPassthroughEnabled());
        } finally {
            term.close();
        }
    }

    @Test
    public void testResolveCharsetExplicitWins() throws IOException {
        PosixSysTerminal term = new PosixSysTerminal("test", "ansi", new FakePty(), false);
        try {
            assertEquals(StandardCharsets.ISO_8859_1,
                    TerminalConnection.resolveCharset(StandardCharsets.ISO_8859_1, term, true));
            assertEquals(StandardCharsets.UTF_16,
                    TerminalConnection.resolveCharset(StandardCharsets.UTF_16, term, false));
        } finally {
            term.close();
        }
    }

    @Test
    public void testResolveCharsetNullFollowsPolicy() throws IOException {
        PosixSysTerminal term = new PosixSysTerminal("test", "ansi", new FakePty(), false);
        try {
            assertEquals(StandardCharsets.UTF_8,
                    TerminalConnection.resolveCharset(null, term, true));
            assertEquals(Charset.defaultCharset(),
                    TerminalConnection.resolveCharset(null, term, false));
        } finally {
            term.close();
        }
        ExternalTerminal external = new ExternalTerminal("test", "ansi",
                new ByteArrayInputStream(new byte[0]), new ByteArrayOutputStream());
        try {
            assertEquals(Charset.defaultCharset(),
                    TerminalConnection.resolveCharset(null, external, true));
        } finally {
            external.close();
        }
    }

    @Test
    public void testStreamConstructorsRouteThroughPolicy() throws IOException {
        // Explicit pair survives end to end through public construction.
        TerminalConnection explicit = new TerminalConnection(StandardCharsets.UTF_16,
                StandardCharsets.UTF_16, new ByteArrayInputStream(new byte[0]),
                new ByteArrayOutputStream(), null);
        try {
            assertEquals(StandardCharsets.UTF_16, explicit.inputEncoding());
            assertEquals(StandardCharsets.UTF_16, explicit.outputEncoding());
        } finally {
            explicit.close();
        }
        // Unspecified pair follows the policy: explicit streams build an
        // external terminal, so the JVM default wins whatever the flag.
        TerminalConnection unspecified = new TerminalConnection(null, null,
                new ByteArrayInputStream(new byte[0]), new ByteArrayOutputStream(), null);
        try {
            assertEquals(Charset.defaultCharset(), unspecified.inputEncoding());
            assertEquals(Charset.defaultCharset(), unspecified.outputEncoding());
        } finally {
            unspecified.close();
        }
    }

    @Test
    public void testUtf8RoundTripVsLegacyDefault() {
        // What the Cygwin policy selects away from: mintty UTF-8 bytes
        // decode correctly under UTF-8 and garble under a legacy single-byte
        // charset. ISO-8859-1 stands in for windows-1252 (identical behavior
        // here): extended charsets are not registered in native images.
        // Env-independent: fixed charsets on both sides.
        String text = "h" + (char) 0xE9 + "llo "
                + new String(new int[] { 0x1F600 }, 0, 1);
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        assertEquals(text, new String(utf8, StandardCharsets.UTF_8));
        assertFalse("legacy decoding must garble",
                text.equals(new String(utf8, StandardCharsets.ISO_8859_1)));
    }
}
