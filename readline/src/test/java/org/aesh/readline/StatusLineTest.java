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
package org.aesh.readline;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.Charset;
import java.util.function.Consumer;

import org.aesh.terminal.AbstractConnection;
import org.aesh.terminal.Attributes;
import org.aesh.terminal.Device;
import org.aesh.terminal.EventDecoder;
import org.aesh.terminal.Key;
import org.aesh.terminal.tty.Capability;
import org.aesh.terminal.tty.Size;
import org.aesh.terminal.tty.StatusLine;
import org.aesh.terminal.tty.local.DeviceBuilder;
import org.aesh.terminal.utils.Parser;
import org.junit.Test;

/**
 * Status line rendering above the readline prompt (#416).
 * <p>
 * The row accounting in {@code Readline.printAboveImpl} must track the rows
 * that were previously rendered, status lines must be erased when the last
 * one goes away, and wide characters must count display columns — not
 * UTF-16 units.
 * <p>
 * All fixtures avoid raw non-ASCII literals: CJK code points are built
 * programmatically because unicode escapes do not survive the authoring
 * toolchain.
 */
public class StatusLineTest {

    private static final String ESC = "\033";

    /** Connection capturing raw (unstripped) output, with a settable size. */
    private static final class StatusConnection extends AbstractConnection {
        private volatile Size size;
        private final StringBuilder out = new StringBuilder();

        StatusConnection(int width, int height) {
            this.size = new Size(width, height);
            attributes = new Attributes();
            eventDecoder = new EventDecoder(attributes);
            reading = true;
        }

        void setSize(int width, int height) {
            this.size = new Size(width, height);
        }

        String output() {
            return out.toString();
        }

        void clearOutput() {
            out.delete(0, out.length());
        }

        void read(Key key) {
            eventDecoder.accept(key.getKeyValues());
        }

        @Override
        public Device device() {
            return DeviceBuilder.builder().name("xterm-256color").build();
        }

        @Override
        public Size size() {
            return size;
        }

        @Override
        public Consumer<int[]> stdoutHandler() {
            return ints -> {
                for (int cp : ints) {
                    out.appendCodePoint(cp);
                }
            };
        }

        @Override
        public org.aesh.terminal.Connection write(String s) {
            stdoutHandler().accept(Parser.toCodePoints(s));
            return this;
        }

        @Override
        public void close() {
            if (closeHandler() != null) {
                closeHandler().accept(null);
            }
        }

        @Override
        public void openBlocking() {
        }

        @Override
        public void openNonBlocking() {
        }

        @Override
        public boolean put(Capability capability, Object... params) {
            return false;
        }

        @Override
        public Charset inputEncoding() {
            return Charset.defaultCharset();
        }

        @Override
        public Charset outputEncoding() {
            return Charset.defaultCharset();
        }

        @Override
        public boolean supportsAnsi() {
            return true;
        }
    }

    private static String cjk(int count) {
        StringBuilder sb = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            sb.appendCodePoint(0x4E00);
        }
        return sb.toString();
    }

    @Test
    public void testStatusLineRenderedAbovePromptAtSessionStart() {
        StatusConnection conn = new StatusConnection(80, 24);
        conn.registerStatusLine(100).setMessage("Building module...");
        Readline readline = ReadlineBuilder.builder().build();
        readline.readline(conn, ": ", submitted -> {
        });

        assertTrue("status message must render before the prompt",
                conn.output().indexOf("Building module...") >= 0);
        assertTrue("prompt must render after the status message",
                conn.output().indexOf("Building module...") < conn.output().indexOf(": "));
    }

    @Test
    public void testStatusLineImplementsAutoCloseable() {
        StatusConnection conn = new StatusConnection(80, 24);
        StatusLine line = conn.registerStatusLine(100);
        assertTrue("StatusLine must be AutoCloseable for try-with-resources",
                line instanceof AutoCloseable);
        line.close();
        // Idempotent close.
        line.close();
    }

    @Test
    public void testRegisteringFirstStatusLineKeepsRowsAbovePrompt() {
        // Buffer wraps to cursor row 1 (prompt 2 cols + 14 chars on width 10);
        // registering the first status line must move up over the rows that
        // were RENDERED (none), not the rows about to be rendered.
        StatusConnection conn = new StatusConnection(10, 24);
        Readline readline = ReadlineBuilder.builder().build();
        readline.readline(conn, ": ", submitted -> {
        });
        conn.read(Key.h);
        conn.read(Key.e);
        conn.read(Key.l);
        conn.read(Key.l);
        conn.read(Key.o);
        conn.read(Key.SPACE);
        conn.read(Key.w);
        conn.read(Key.o);
        conn.read(Key.r);
        conn.read(Key.l);
        conn.read(Key.d);
        conn.read(Key.SPACE);
        conn.read(Key.x);
        conn.read(Key.y);

        conn.clearOutput();
        conn.registerStatusLine(100).setMessage("status");

        String redraw = conn.output();
        assertTrue("redraw must move up exactly the rendered rows (cursor row only): "
                + Parser.stripAwayAnsiCodes(redraw),
                redraw.contains(ESC + "[1A"));
        assertFalse("redraw must not move up over not-yet-rendered status rows",
                redraw.contains(ESC + "[2A"));
        // The redraw must re-render the status message and the prompt.
        assertTrue(redraw.contains("status"));
        assertTrue(redraw.contains(": "));
    }

    @Test
    public void testClosingLastStatusLineErasesIt() {
        StatusConnection conn = new StatusConnection(10, 24);
        StatusLine line = conn.registerStatusLine(100);
        line.setMessage("abc");
        Readline readline = ReadlineBuilder.builder().build();
        readline.readline(conn, ": ", submitted -> {
        });
        conn.read(Key.a);
        conn.read(Key.b);

        conn.clearOutput();
        line.close();

        String redraw = conn.output();
        assertTrue("closing the last status line must erase it (move up + erase)",
                redraw.contains(ESC + "[1A"));
        assertTrue(redraw.contains(ESC + "[J"));
        assertFalse("erased status text must not be re-rendered: " + redraw,
                redraw.contains("abc"));
        assertTrue("prompt must be redrawn after the erase", redraw.contains(": "));
    }

    @Test
    public void testShrinkingStatusLinesMovesOverRenderedRows() {
        StatusConnection conn = new StatusConnection(10, 24);
        StatusLine first = conn.registerStatusLine(100);
        StatusLine second = conn.registerStatusLine(200);
        first.setMessage("one");
        second.setMessage("two");
        Readline readline = ReadlineBuilder.builder().build();
        readline.readline(conn, ": ", submitted -> {
        });
        conn.read(Key.a);
        conn.read(Key.b);

        // Two status rows were rendered; closing one must move up over BOTH
        // rendered rows, not just the one about to remain.
        conn.clearOutput();
        second.close();

        String redraw = conn.output();
        assertTrue("redraw must move up over the rendered (two) status rows",
                redraw.contains(ESC + "[2A"));
        assertFalse("redraw must not use the new (one) row count for moving up",
                redraw.contains(ESC + "[1A"));
        assertTrue("remaining status line must stay rendered", redraw.contains("one"));
        assertFalse("closed status line must be gone", redraw.contains("two"));
    }

    @Test
    public void testWideCharStatusMessageCountsDisplayColumns() {
        StatusConnection conn = new StatusConnection(10, 24);
        StatusLine line = conn.registerStatusLine(100);
        Readline readline = ReadlineBuilder.builder().build();
        readline.readline(conn, ": ", submitted -> {
        });
        conn.read(Key.a);
        conn.read(Key.b);

        // Six CJK code points occupy 12 display columns on width 10: two
        // wrapped rows, not one. First update renders them.
        line.setMessage(cjk(6));

        conn.clearOutput();
        // Second update must move up over the two RENDERED rows.
        line.setMessage(cjk(5));

        String redraw = conn.output();
        assertTrue("five CJK chars still wrap to two rows; redraw must move up two rows",
                redraw.contains(ESC + "[2A"));
        assertFalse("UTF-16 length (5 units) must not drive the row count",
                redraw.contains(ESC + "[1A"));
    }

    @Test
    public void testFinishErasesStatusLines() {
        StatusConnection conn = new StatusConnection(10, 24);
        conn.registerStatusLine(100).setMessage("abc");
        Readline readline = ReadlineBuilder.builder().build();
        readline.readline(conn, ": ", submitted -> {
        });
        conn.read(Key.h);
        conn.read(Key.i);

        conn.clearOutput();
        conn.read(Key.ENTER);

        String finishOutput = conn.output();
        assertTrue("finish must delete the rendered status row (move up)",
                finishOutput.contains(ESC + "[1A"));
        assertTrue("finish must delete the rendered status row (delete line)",
                finishOutput.contains(ESC + "[1M"));
        assertFalse("finish must not erase the submitted line with erase-down",
                finishOutput.contains(ESC + "[J"));
    }

    @Test
    public void testStatusLineNotDuplicatedAcrossSessions() {
        StatusConnection conn = new StatusConnection(10, 24);
        conn.registerStatusLine(100).setMessage("Building...");
        Readline readline = ReadlineBuilder.builder().build();
        readline.readline(conn, ": ", submitted -> {
        });
        conn.read(Key.h);
        conn.read(Key.i);
        conn.read(Key.ENTER);

        String afterFirst = conn.output();
        int firstRender = afterFirst.indexOf("Building...");
        assertTrue(firstRender >= 0);
        // finish() must delete the rendered status line before the session
        // ends, otherwise it stays frozen above the next session's copy.
        int erase = afterFirst.indexOf(ESC + "[2M", firstRender);
        assertTrue("finish must delete the rendered status lines after submit",
                erase > firstRender);

        conn.clearOutput();
        readline.readline(conn, ": ", submitted -> {
        });
        assertEquals("second session renders the status line once",
                1, countOccurrences(conn.output(), "Building..."));
    }

    @Test
    public void testResizeRerendersStatusLines() {
        StatusConnection conn = new StatusConnection(10, 24);
        // 20 display columns at width 10: the status message wraps to two
        // rendered rows.
        conn.registerStatusLine(100).setMessage("abcdefghijklmnopqrst");
        Readline readline = ReadlineBuilder.builder().build();
        readline.readline(conn, ": ", submitted -> {
        });
        conn.read(Key.a);

        // Widen to 40 columns: the status row re-wrap changes and the status
        // block must be re-rendered above the redrawn prompt, computed at
        // the NEW width while moving up over the rows RENDERED at the old
        // one (two rows).
        conn.clearOutput();
        Consumer<org.aesh.terminal.tty.Size> sizeHandler = conn.sizeHandler();
        conn.setSize(40, 24);
        sizeHandler.accept(new Size(40, 24));

        String redraw = conn.output();
        assertTrue("status text must be re-rendered on resize", redraw.contains("abcdefghijklmnopqrst"));
        assertEquals("prompt must be redrawn once (single pass, no double redraw)",
                1, countOccurrences(redraw, ": "));
        assertTrue("the status redraw must move up over the two rendered rows",
                redraw.contains(ESC + "[2A"));
    }

    @Test
    public void testPrintAboveNullAndEmptyWithoutReadlineWriteNothing() {
        StatusConnection conn = new StatusConnection(80, 24);
        conn.printAbove(null);
        conn.printAbove("");
        assertEquals("inactive-readline printAbove must not write anything",
                "", conn.output());
    }

    @Test
    public void testInterruptEchoesThenDeletesStatusAccountingForNewline() {
        StatusConnection conn = new StatusConnection(10, 24);
        conn.attributes().setLocalFlag(org.aesh.terminal.Attributes.LocalFlag.ECHOCTL, true);
        conn.registerStatusLine(100).setMessage("abc");
        Readline readline = ReadlineBuilder.builder().build();
        readline.readline(conn, ": ", submitted -> {
        });
        conn.read(Key.a);
        conn.read(Key.b);

        conn.clearOutput();
        conn.read(Key.CTRL_C);

        String out = conn.output();
        int echo = out.indexOf("^C");
        int newline = out.indexOf('\n');
        int up = out.indexOf(ESC + "[2A");
        int delete = out.indexOf(ESC + "[1M");
        int down = out.indexOf(ESC + "[1B");
        assertTrue("^C must be echoed with ECHOCTL", echo >= 0);
        assertTrue("newline must follow ^C", newline > echo);
        // CSI M resets the cursor to column 1, so ^C and newline must run
        // BEFORE the delete (otherwise ^C overwrites the prompt), and the
        // delete must move up 2 rows (newline row + rendered status row),
        // delete 1 row, and move back down 1 row below ": ab^C".
        assertTrue("status delete must follow ^C and newline: " + out,
                up > newline && delete > up && down > delete);
    }

    @Test
    public void testMultiRowSubmitRestoresCursorToLastRow() {
        StatusConnection conn = new StatusConnection(10, 24);
        conn.registerStatusLine(100).setMessage("abc");
        Readline readline = ReadlineBuilder.builder().build();
        readline.readline(conn, ": ", submitted -> {
        });
        // 14 chars + 2-col prompt on width 10: the line wraps to two rows,
        // so the cursor (and the line end) sit on row 1.
        conn.read(Key.h);
        conn.read(Key.e);
        conn.read(Key.l);
        conn.read(Key.l);
        conn.read(Key.o);
        conn.read(Key.SPACE);
        conn.read(Key.w);
        conn.read(Key.o);
        conn.read(Key.r);
        conn.read(Key.l);
        conn.read(Key.d);
        conn.read(Key.SPACE);
        conn.read(Key.x);
        conn.read(Key.y);

        conn.clearOutput();
        conn.read(Key.ENTER);

        String out = conn.output();
        // Delete moves up over the rendered status row plus the wrapped
        // line row (2), deletes the status row, then moves back DOWN to
        // the submitted line's last row so the newline lands where the
        // no-status path puts it.
        assertTrue("delete must move up over status + wrapped rows",
                out.contains(ESC + "[2A"));
        assertTrue("delete must remove the status row", out.contains(ESC + "[1M"));
        assertTrue("cursor must be restored to the submitted line's last row",
                out.contains(ESC + "[1B"));
        int down = out.indexOf(ESC + "[1B");
        int newline = out.indexOf('\n');
        assertTrue("the row restore must precede the submit newline",
                down >= 0 && newline > down);
    }

    @Test
    public void testBufferRowMathExactFillAndWidePrompt() {
        // Buffer.printInsertedData emits an explicit pad+CR when a row fills
        // to exact width, advancing the cursor onto row 1 (2-col prompt + 7
        // chars = 9 cols on row 0; + 8th char = 10 cols -> row 1).
        Buffer exact = new Buffer(new org.aesh.readline.prompt.Prompt(": "));
        for (int i = 0; i < 7; i++) {
            exact.insert(ints -> {
            }, 'a' + i, 10);
        }
        assertEquals("9 columns on width 10 stays on row 0", 0, exact.cursorDisplayRow(10));
        exact.insert(ints -> {
        }, 'h', 10);
        assertEquals("exact fill (10 cols on width 10) advances to row 1", 1, exact.cursorDisplayRow(10));
        exact.insert(ints -> {
        }, 'z', 10);
        assertEquals("the eleventh col remains on row 1", 1, exact.cursorDisplayRow(10));

        // A prompt wider than the terminal wraps onto extra rows beyond
        // the explicit newline rows.
        Buffer widePrompt = new Buffer(new org.aesh.readline.prompt.Prompt("012345678901"));
        assertEquals("12-column prompt on width 10 starts on row 1",
                1, widePrompt.cursorDisplayRow(10));

        // Masked input echoes one column per character.
        Buffer masked = new Buffer(new org.aesh.readline.prompt.Prompt(": ", '*'));
        for (int i = 0; i < 5; i++) {
            masked.insert(ints -> {
            }, 0x4E00, 10);
        }
        assertEquals("five masked CJK chars echo five columns, not ten",
                0, masked.cursorDisplayRow(10));
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }
}
