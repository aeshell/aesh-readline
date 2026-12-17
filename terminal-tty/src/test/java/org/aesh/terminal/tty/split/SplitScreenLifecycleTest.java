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
package org.aesh.terminal.tty.split;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.nio.charset.Charset;
import java.util.List;

import org.aesh.terminal.tty.SplitScreen;
import org.aesh.terminal.tty.local.TerminalConnection;
import org.junit.Test;

/**
 * Split-screen lifecycle, truncation, and line semantics (#417).
 * <p>
 * Closing a split must release the owning connection (re-split possible,
 * size restored, region routing cleared), top-region rendering must
 * truncate to the terminal width with ANSI/wide-char awareness, partial
 * writes join into one line, and suspend/resume/close transitions must
 * not render onto a closed or suspended layout.
 * <p>
 * Raw ESC bytes never appear in this source: built from (char) 27, and
 * CJK fixtures from code points (unicode escapes do not survive the
 * authoring toolchain).
 */
public class SplitScreenLifecycleTest {

    private static final String ESC = String.valueOf((char) 27);

    private static String cjk(int count) {
        StringBuilder sb = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            sb.appendCodePoint(0x4E00);
        }
        return sb.toString();
    }

    private static List<String> topLines(SplitScreen split) {
        return ((SplitScreenImpl.ScreenRegionImpl) split.topRegion()).scrollback.getLastLines(1000);
    }

    @Test
    public void testClosedSplitReleasesConnection() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            assertTrue("active split must constrain the connection size",
                    conn.size().getHeight() < stub.height);

            split.close();

            assertNull("splitScreen() must return null after close", conn.splitScreen());
            assertEquals("size() must report the full terminal after close",
                    stub.height, conn.size().getHeight());

            SplitScreen second = conn.splitScreen(0.5);
            assertNotNull("re-splitting after close must work", second);
            assertNotSame(split, second);
            assertTrue("the new split must constrain the size again",
                    conn.size().getHeight() < stub.height);
            second.close();
        } finally {
            conn.close();
        }
    }

    @Test
    public void testCurrentRegionClearedOnSplitClose() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            conn.setCurrentRegion(split.topRegion());
            int mark = stub.captured.size();
            split.close();
            mark = stub.captured.size();
            conn.write("x");
            assertEquals("writes must bypass the closed region and reach the sink",
                    "x", stub.delta(mark));
        } finally {
            conn.close();
        }
    }

    @Test
    public void testSplitScreenRejectsInvalidRatio() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            for (double bad : new double[] { Double.NaN, 0.0, 1.0, -0.5, 1.5 }) {
                try {
                    conn.splitScreen(bad);
                    fail("ratio " + bad + " must be rejected");
                } catch (IllegalArgumentException expected) {
                    assertTrue("rejection must name the ratio, got: " + expected.getMessage(),
                            expected.getMessage().contains("ratio"));
                }
            }
        } finally {
            conn.close();
        }
    }

    @Test
    public void testSplitImplementsAutoCloseable() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            assertTrue("SplitScreen must be AutoCloseable for try-with-resources",
                    split instanceof AutoCloseable);
            assertTrue("ScreenRegion must be AutoCloseable for try-with-resources",
                    split.topRegion() instanceof AutoCloseable);
            split.close();
            // Idempotent.
            split.close();
        } finally {
            conn.close();
        }
    }

    @Test
    public void testTopRegionTruncatesWideLinesToWidth() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        stub.width = 10;
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            int mark = stub.captured.size();
            split.topRegion().writeln("abcdefghijklmnopqrst");
            String out = stub.delta(mark);
            assertTrue("the visible prefix must render", out.contains("abcdefghij"));
            assertFalse("content beyond the region width must be dropped: " + out,
                    out.contains("klmnopqrst"));
        } finally {
            conn.close();
        }
    }

    @Test
    public void testTopRegionTruncationKeepsEscapesAndResetsStyle() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        stub.width = 10;
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            int mark = stub.captured.size();
            split.topRegion().writeln(ESC + "[31mabcdefghijklmnopqrst" + ESC + "[0m");
            String out = stub.delta(mark);
            assertTrue("escape sequences must not count as columns",
                    out.contains(ESC + "[31mabcdefghij"));
            assertFalse(out.contains("klmnopqrst"));
            assertTrue("a truncated styled row must end with a style reset",
                    out.contains(ESC + "[0m"));
        } finally {
            conn.close();
        }
    }

    @Test
    public void testTopRegionTruncationCountsWideCharColumns() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        stub.width = 10;
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            int mark = stub.captured.size();
            // Six CJK code points occupy 12 display columns; only five fit.
            split.topRegion().writeln(cjk(6));
            String out = stub.delta(mark);
            // The connection encodes with the JVM default charset when the
            // caller specified none (the windows-1252 CI leg), and the
            // Encoder replaces unmappable characters - CJK becomes '?'
            // there. Truncation counts display columns either way, so
            // expect whatever one wide character renders to, five times.
            Charset encoding = Charset.defaultCharset();
            String renderedGlyph = new String(cjk(1).getBytes(encoding), encoding);
            assertEquals("exactly five wide characters fit the width",
                    5, countOccurrences(out, renderedGlyph));
        } finally {
            conn.close();
        }
    }

    @Test
    public void testPartialTopWritesJoinIntoOneLine() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            split.topRegion().write("a");
            split.topRegion().write("b\n");
            List<String> lines = topLines(split);
            assertEquals("split writes must join into one scrollback line",
                    1, lines.size());
            assertEquals("ab", lines.get(0));
        } finally {
            conn.close();
        }
    }

    @Test
    public void testBlankTopLinesArePreserved() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            split.topRegion().writeln("x");
            split.topRegion().write("\n");
            List<String> lines = topLines(split);
            assertEquals(2, lines.size());
            assertEquals("x", lines.get(0));
            assertEquals("blank lines must be kept for vertical spacing",
                    "", lines.get(1));
        } finally {
            conn.close();
        }
    }

    @Test
    public void testResumeAfterCloseEmitsNothing() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            split.suspend();
            split.close();
            int mark = stub.captured.size();
            split.resume();
            assertEquals("resume must not render onto a closed split",
                    "", stub.delta(mark));
        } finally {
            conn.close();
        }
    }

    @Test
    public void testResumeResetsScrollRegion() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            split.suspend();
            int mark = stub.captured.size();
            split.resume();
            String out = stub.delta(mark);
            assertTrue("resume must reset the scroll region before programming it",
                    out.contains(ESC + "[r"));
            assertTrue(out.contains(ESC + "[2J"));
        } finally {
            conn.close();
        }
    }

    @Test
    public void testBottomClearErasesBottomRowsOnly() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            int mark = stub.captured.size();
            split.bottomRegion().clear();
            String out = stub.delta(mark);
            // 24 rows, ratio 0.5: separator row 12, bottom starts at row 13.
            assertTrue("bottom clear must position at the bottom region start",
                    out.contains(ESC + "[13;1H"));
            assertTrue("bottom clear must erase the bottom rows", out.contains(ESC + "[J"));
            assertFalse("bottom clear must not clear the whole screen",
                    out.contains(ESC + "[2J"));
        } finally {
            conn.close();
        }
    }

    @Test
    public void testBottomWriteAfterCloseIsSuppressed() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            split.close();
            int mark = stub.captured.size();
            split.bottomRegion().write("x");
            assertEquals("bottom writes after close must be suppressed",
                    "", stub.delta(mark));
        } finally {
            conn.close();
        }
    }

    @Test
    public void testSetSeparatorNullClearsSeparatorRow() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            int mark = stub.captured.size();
            split.setSeparator(null);
            assertTrue("clearing the separator must erase its row",
                    stub.delta(mark).contains(ESC + "[K"));

            split.close();
            mark = stub.captured.size();
            split.setSeparator("=");
            assertEquals("setSeparator after close must emit nothing",
                    "", stub.delta(mark));
        } finally {
            conn.close();
        }
    }

    @Test
    public void testStaleCloseDoesNotClearReplacementSplit() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen first = conn.splitScreen(0.5);
            first.close();
            SplitScreen second = conn.splitScreen(0.5);
            // A late close of the replaced split must not clear the live
            // one: the release callback is identity-guarded and runs once.
            first.close();
            assertEquals("the replacement split must survive a stale close",
                    second, conn.splitScreen());
            assertTrue("the replacement split must stay active",
                    conn.size().getHeight() < stub.height);
            second.close();
        } finally {
            conn.close();
        }
    }

    @Test
    public void testPartialTopWritesDoNotRepaint() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            int mark = stub.captured.size();
            split.topRegion().write("a");
            split.topRegion().write("b");
            assertEquals("partial writes must not repaint the region",
                    "", stub.delta(mark));
            split.topRegion().write("c\n");
            String out = stub.delta(mark);
            assertTrue("the completed line must paint once",
                    out.contains("abc"));
            assertEquals("exactly one repaint for the completed line",
                    1, countOccurrences(out, ESC + "7"));
        } finally {
            conn.close();
        }
    }

    @Test
    public void testTopWritesWithCarriageReturnNewlineStripCR() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            split.topRegion().write("x\r\n");
            List<String> lines = topLines(split);
            assertEquals(1, lines.size());
            assertEquals("Windows CRLF must not leave \\r on the line",
                    "x", lines.get(0));
        } finally {
            conn.close();
        }
    }

    @Test
    public void testAnsiStyledSeparatorTilesByVisibleColumns() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            int mark = stub.captured.size();
            // One visible column: the escape sequences must not count.
            split.setSeparator(ESC + "[36m=" + ESC + "[0m");
            String out = stub.delta(mark);
            assertEquals("a styled separator must tile the full width",
                    stub.width, countOccurrences(out, "="));
        } finally {
            conn.close();
        }
    }

    @Test
    public void testSeparatorStoredWhileSuspendedAppliesOnResume() {
        SplitScreenRoutingTest.StubTerminal stub = new SplitScreenRoutingTest.StubTerminal();
        TerminalConnection conn = new TerminalConnection(stub);
        try {
            SplitScreen split = conn.splitScreen(0.5);
            split.suspend();
            int mark = stub.captured.size();
            split.setSeparator("=");
            assertEquals("setSeparator while suspended must not render",
                    "", stub.delta(mark));
            split.resume();
            String out = stub.delta(mark);
            assertTrue("resume must draw the stored separator",
                    countOccurrences(out, "=") >= stub.width - 1);
        } finally {
            conn.close();
        }
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int from = 0;
        while (true) {
            int at = haystack.indexOf(needle, from);
            if (at < 0) {
                return count;
            }
            count++;
            from = at + needle.length();
        }
    }
}
