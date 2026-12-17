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
package org.aesh.terminal.tty.split;

import java.util.List;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.aesh.terminal.Connection;
import org.aesh.terminal.tty.ScreenRegion;
import org.aesh.terminal.tty.Size;
import org.aesh.terminal.tty.SplitScreen;
import org.aesh.terminal.tty.utils.ShutdownHooks;
import org.aesh.terminal.utils.LoggerUtil;
import org.aesh.terminal.utils.Parser;
import org.aesh.terminal.utils.WcWidth;

/**
 * Implementation of split-screen using cursor addressing.
 * <p>
 * The terminal is divided into a top region (for output/logs) and a
 * bottom region (for readline). A separator line is drawn between them.
 * Each region has its own scrollback buffer. Rendering uses cursor
 * save/restore and absolute cursor positioning (ESC [row;colH).
 * <p>
 * <b>Experimental</b> — this feature is under active development.
 */
public class SplitScreenImpl implements SplitScreen {

    private static final class Log {
        static final Logger LOGGER = LoggerUtil.getLogger(SplitScreenImpl.class.getName());
    }

    private static final int DEFAULT_SCROLLBACK = 1000;

    private final Connection connection;
    private final ScreenRegionImpl topRegion;
    private final ScreenRegionImpl bottomRegion;
    /**
     * Invoked after {@link #close()} so the owning connection can drop its
     * split reference and restore output routing. Set before the instance
     * is published to the connection field.
     */
    private volatile Runnable onClose;
    private volatile double ratio;
    private volatile String separator = "─";
    private volatile boolean suspended = false;
    private volatile boolean autoSuspended = false;
    private volatile boolean closed = false;
    private ShutdownHooks.Task shutdownTask;

    // Layout positions (1-based row numbers); written under renderLock.
    private volatile int topStartRow;
    private volatile int topHeight;
    private volatile int separatorRow;
    private volatile int bottomStartRow;
    private volatile int bottomHeight;
    private volatile int termWidth;
    private volatile int termHeight;

    /**
     * Create a split screen.
     *
     * @param connection the terminal connection
     * @param ratio fraction of screen for the top region (0.0-1.0)
     */
    public SplitScreenImpl(Connection connection, double ratio) {
        this(connection, ratio, null);
    }

    /**
     * Create a split screen with a close callback.
     *
     * @param connection the terminal connection
     * @param ratio fraction of screen for the top region (0.0-1.0)
     * @param onClose invoked once after close, outside the render lock
     */
    public SplitScreenImpl(Connection connection, double ratio, Runnable onClose) {
        this.connection = connection;
        this.ratio = ratio;
        this.onClose = onClose;
        this.topRegion = new ScreenRegionImpl(this, true, DEFAULT_SCROLLBACK);
        this.bottomRegion = new ScreenRegionImpl(this, false, DEFAULT_SCROLLBACK);

        calculateLayout();
        initialRender();

        // Shutdown task to reset terminal state on abnormal exit.
        shutdownTask = ShutdownHooks.add(new ShutdownHooks.Task() {
            @Override
            public void run() {
                if (!closed) {
                    try {
                        render("\033[r\033[2J\033[1;1H");
                    } catch (Exception ignored) {
                    }
                }
            }
        });
    }

    /**
     * Set the callback invoked after {@link #close()} (#417): the owning
     * connection clears its split reference and region routing. Must be
     * called before the instance is published to other threads.
     *
     * @param onClose the close callback, or null for none
     */
    public void setOnClose(Runnable onClose) {
        this.onClose = onClose;
    }

    private void calculateLayout() {
        // Use getFullTerminalSize() to get the actual terminal size,
        // not the region-constrained size from connection.size()
        Size termSize = getFullTerminalSize();
        this.termWidth = termSize.getWidth();
        this.termHeight = termSize.getHeight();

        // Calculate split: top gets ratio, minus 1 for separator
        int availableRows = termHeight - 1; // 1 row for separator
        this.topHeight = Math.max(MIN_REGION_HEIGHT,
                (int) (availableRows * ratio));
        this.bottomHeight = Math.max(MIN_REGION_HEIGHT,
                availableRows - topHeight);

        // Adjust if we can't fit both minimums
        if (topHeight + bottomHeight + 1 > termHeight) {
            topHeight = MIN_REGION_HEIGHT;
            bottomHeight = termHeight - topHeight - 1;
            if (bottomHeight < MIN_REGION_HEIGHT) {
                bottomHeight = MIN_REGION_HEIGHT;
                topHeight = termHeight - bottomHeight - 1;
            }
        }

        this.topStartRow = 1;
        this.separatorRow = topHeight + 1;
        this.bottomStartRow = separatorRow + 1;

        topRegion.updateSize(termWidth, topHeight);
        bottomRegion.updateSize(termWidth, bottomHeight);
    }

    private void initialRender() {
        StringBuilder sb = new StringBuilder();

        // Clear screen
        sb.append("\033[2J");
        // Move to top
        sb.append("\033[1;1H");

        // Draw separator
        appendSeparator(sb);

        // Set scroll region to bottom area only — this prevents readline
        // output from scrolling past the separator into the top region
        sb.append("\033[").append(bottomStartRow).append(";").append(termHeight).append("r");

        // Position cursor in the bottom region for readline
        sb.append("\033[").append(bottomStartRow).append(";1H");

        render(sb.toString());
    }

    /**
     * Send renderer output to the terminal: serialized under the render
     * lock and routed past region dispatch straight to the output
     * boundary, so escape sequences never re-enter routing or land in
     * scrollback as text.
     *
     * @param text the escape sequences and text to emit
     */
    private void render(String text) {
        synchronized (renderLock) {
            if (connection instanceof org.aesh.terminal.tty.local.TerminalConnection) {
                ((org.aesh.terminal.tty.local.TerminalConnection) connection).writeRaw(text);
            } else {
                connection.write(text);
            }
        }
    }

    private void appendSeparator(StringBuilder sb) {
        sb.append("\033[").append(separatorRow).append(";1H");
        // Always clear the row first, so removing the separator (null or
        // empty) erases the previous one instead of leaving it visible.
        sb.append("\033[K");
        if (separator != null && !separator.isEmpty()) {
            // Dim style for separator
            sb.append("\033[2m");
            int sepCols = displayColumns(separator);
            if (sepCols > 0) {
                for (int cols = 0; cols + sepCols <= termWidth; cols += sepCols) {
                    sb.append(separator);
                }
            }
            sb.append("\033[0m");
        }
    }

    /**
     * Display columns occupied by a string's visible text, wide
     * characters included and ANSI escape sequences excluded.
     */
    private static int displayColumns(String s) {
        String plain = Parser.stripAwayAnsiCodes(s);
        int cols = 0;
        for (int i = 0, n = plain.length(); i < n;) {
            int cp = plain.codePointAt(i);
            i += Character.charCount(cp);
            int w = WcWidth.width(cp);
            if (w > 0) {
                cols += w;
            }
        }
        return cols;
    }

    /** Lock for synchronizing terminal writes between regions. */
    private final Object renderLock = new Object();

    /**
     * Write text to the top region using cursor addressing.
     * Called by ScreenRegionImpl. Thread-safe.
     */
    void writeToTopRegion(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        synchronized (renderLock) {
            if (closed || suspended)
                return;

            // Only repaint when at least one line completed: partial
            // writes accumulate in the pending buffer and repaint later,
            // so write("a"); write("b"); write("c\n") repaints once, not
            // three times (#417).
            if (topRegion.appendLines(text)) {
                // Redraw under the same lock so concurrent bottom-region
                // writes cannot interleave cursor save/restore sequences
                redrawTopRegion();
            }
        }
    }

    private void redrawTopRegion() {
        List<String> visibleLines = topRegion.scrollback.getLastLines(topHeight);

        StringBuilder sb = new StringBuilder();
        // Save cursor position
        sb.append("\0337");

        // Move to top region and clear it
        for (int i = 0; i < topHeight; i++) {
            int row = topStartRow + i;
            sb.append("\033[").append(row).append(";1H");
            sb.append("\033[K"); // clear line

            if (i < visibleLines.size()) {
                // Truncate to the region width, ANSI-aware, counting wide
                // characters as display columns; a styled or truncated row
                // ends with a reset so attributes cannot bleed into other
                // rows or the prompt (#417).
                sb.append(renderTruncated(visibleLines.get(i), termWidth));
            }
        }

        // Restore cursor position
        sb.append("\0338");

        render(sb.toString());
    }

    /**
     * Render one scrollback line clipped to the region width: escape
     * sequences pass through uncounted, wide characters count their
     * display columns, and content beyond the width is dropped.
     *
     * @param line the scrollback line, may contain ANSI sequences
     * @param width the region width in display columns
     * @return the renderable prefix, with a style reset appended when the
     *         line was truncated or contained escape sequences
     */
    private static String renderTruncated(String line, int width) {
        if (line.isEmpty() || width <= 0) {
            return line;
        }
        StringBuilder out = new StringBuilder(line.length() + 4);
        int cols = 0;
        int i = 0;
        boolean truncated = false;
        boolean hasEscape = false;
        while (i < line.length()) {
            int cp = line.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == 27) {
                hasEscape = true;
                out.appendCodePoint(cp);
                i = copyEscapeSequence(line, out, i);
                continue;
            }
            int w = WcWidth.width(cp);
            if (w > 0 && cols + w > width) {
                truncated = true;
                break;
            }
            out.appendCodePoint(cp);
            if (w > 0) {
                cols += w;
            }
        }
        if (truncated || hasEscape) {
            out.append("\033[0m");
        }
        return out.toString();
    }

    /**
     * Copy one escape sequence into {@code out}, starting at the index
     * after the ESC byte, and return the index after the sequence.
     * CSI runs to its final byte, OSC to BEL or ST, and anything else
     * is a two-byte escape.
     */
    private static int copyEscapeSequence(String line, StringBuilder out, int i) {
        int n = line.length();
        if (i < n && line.charAt(i) == '[') {
            out.append('[');
            i++;
            while (i < n) {
                char c = line.charAt(i);
                out.append(c);
                i++;
                if (c >= 0x40 && c <= 0x7E) {
                    break;
                }
            }
            return i;
        }
        if (i < n && line.charAt(i) == ']') {
            out.append(']');
            i++;
            while (i < n) {
                char c = line.charAt(i);
                out.append(c);
                i++;
                if (c == '\007') {
                    break;
                }
                if (c == 27 && i < n && line.charAt(i) == '\\') {
                    out.append('\\');
                    i++;
                    break;
                }
            }
            return i;
        }
        if (i < n) {
            int next = line.codePointAt(i);
            out.appendCodePoint(next);
            return i + Character.charCount(next);
        }
        return i;
    }

    /**
     * Handle terminal resize.
     *
     * @param newSize the new terminal size
     */
    public void handleResize(Size newSize) {
        if (closed)
            return;

        synchronized (renderLock) {
            if (suspended && !autoSuspended) {
                // Explicitly suspended: a command owns the full screen.
                return;
            }
            // Check if terminal is too small for split
            int minRequired = MIN_REGION_HEIGHT * 2 + 1;
            Size fullSize = getFullTerminalSize();
            if (fullSize.getHeight() < minRequired) {
                if (!suspended) {
                    Log.LOGGER.log(Level.FINE, "Terminal too small for split ({0} rows, need {1}), auto-suspending",
                            new Object[] { fullSize.getHeight(), minRequired });
                    autoSuspended = true;
                    suspend();
                }
                return;
            }

            // Terminal is large enough — auto-resume if previously auto-suspended
            if (autoSuspended && suspended) {
                autoSuspended = false;
                suspended = false;
                // Fall through to recalculate and redraw
            }

            if (suspended)
                return;

            calculateLayout();
            renderLayout();
            redrawTopRegion();
        }

        notifyRegionResizes();
    }

    /**
     * Notify both regions' resize handlers, outside the render lock.
     */
    private void notifyRegionResizes() {
        Consumer<Size> top = topRegion.resizeHandler;
        if (top != null) {
            top.accept(topRegion.size());
        }
        Consumer<Size> bottom = bottomRegion.resizeHandler;
        if (bottom != null) {
            bottom.accept(bottomRegion.size());
        }
    }

    /**
     * Render the full split layout: reset the scroll region, clear the
     * screen, draw the separator, program the bottom-region scrolling
     * margins (DECSTBM), and park the cursor in the bottom region.
     * <p>
     * Callers must hold renderLock; render() re-enters it.
     */
    private void renderLayout() {
        StringBuilder sb = new StringBuilder();
        sb.append("\033[r"); // reset scroll region first
        sb.append("\033[2J"); // clear screen
        appendSeparator(sb);
        // Set scroll region to bottom area
        sb.append("\033[").append(bottomStartRow).append(";").append(termHeight).append("r");
        // Position cursor in bottom region
        sb.append("\033[").append(bottomStartRow).append(";1H");
        render(sb.toString());
    }

    // ===================== SplitScreen interface =====================

    @Override
    public ScreenRegion topRegion() {
        return topRegion;
    }

    @Override
    public ScreenRegion bottomRegion() {
        return bottomRegion;
    }

    @Override
    public void setSplitRatio(double ratio) {
        if (Double.isNaN(ratio) || ratio <= 0.0 || ratio >= 1.0) {
            throw new IllegalArgumentException(
                    "Split ratio must be between 0 and 1 (exclusive): " + ratio);
        }
        synchronized (renderLock) {
            if (closed) {
                return;
            }
            this.ratio = ratio;
            calculateLayout();
            if (suspended) {
                // Software sizes are updated; resume() redraws.
                return;
            }
            if (getFullTerminalSize().getHeight() < MIN_REGION_HEIGHT * 2 + 1) {
                // Mirror handleResize: too small for split.
                autoSuspended = true;
                suspend();
                return;
            }
            renderLayout();
            redrawTopRegion();
        }

        notifyRegionResizes();
    }

    @Override
    public double getSplitRatio() {
        return ratio;
    }

    @Override
    public void setSeparator(String separator) {
        synchronized (renderLock) {
            if (closed) {
                return;
            }
            // Always store the new separator so resume() picks it up,
            // mirroring setSplitRatio's store-while-suspended behavior.
            this.separator = separator;
            if (suspended) {
                // The layout is hidden; resume() redraws with the new
                // separator.
                return;
            }
            StringBuilder sb = new StringBuilder();
            sb.append("\0337"); // save cursor
            appendSeparator(sb);
            sb.append("\0338"); // restore cursor
            render(sb.toString());
        }
    }

    @Override
    public void suspend() {
        synchronized (renderLock) {
            if (!suspended && !closed) {
                suspended = true;
                // Reset scroll region and clear screen — the command takes over
                render("\033[r\033[2J\033[1;1H");
            }
        }
    }

    @Override
    public void resume() {
        synchronized (renderLock) {
            if (!suspended || closed) {
                return;
            }
            if (getFullTerminalSize().getHeight() < MIN_REGION_HEIGHT * 2 + 1) {
                // Still too small to show the split; stay suspended.
                return;
            }
            suspended = false;
            autoSuspended = false;
            calculateLayout();
            renderLayout();
            redrawTopRegion();
        }

        notifyRegionResizes();
    }

    @Override
    public void close() {
        boolean didClose = false;
        synchronized (renderLock) {
            if (!closed) {
                closed = true;
                didClose = true;
                // Reset scroll region, clear screen
                try {
                    render("\033[r\033[2J\033[1;1H");
                } catch (Exception e) {
                    Log.LOGGER.log(Level.FINE, "Failed to reset terminal on close", e);
                }
                // Remove shutdown task (no longer needed)
                if (shutdownTask != null) {
                    try {
                        ShutdownHooks.remove(shutdownTask);
                    } catch (IllegalStateException ignored) {
                        // JVM is already shutting down
                    }
                    shutdownTask = null;
                }
            }
        }
        if (didClose) {
            // Let the owning connection drop its split reference and restore
            // output routing; identity-guarded there so a stale close cannot
            // clear a replacement split. Runs once, outside the render lock.
            Runnable callback = onClose;
            if (callback != null) {
                callback.run();
            }
        }
    }

    // ===================== Accessors for ScreenRegionImpl =====================

    Connection getConnection() {
        return connection;
    }

    /**
     * Get the full terminal size (not constrained by split regions).
     * When split is active, connection.size() returns the bottom region size.
     * We need the actual terminal size for layout calculations.
     */
    private Size getFullTerminalSize() {
        if (connection instanceof org.aesh.terminal.tty.local.TerminalConnection) {
            return ((org.aesh.terminal.tty.local.TerminalConnection) connection).getTerminal().getSize();
        }
        return connection.size();
    }

    int getBottomStartRow() {
        return bottomStartRow;
    }

    int getTermWidth() {
        return termWidth;
    }

    /**
     * Check whether this split screen has been closed.
     *
     * @return {@code true} if closed
     */
    public boolean isClosed() {
        return closed;
    }

    /**
     * Check whether this split screen is currently suspended.
     *
     * @return {@code true} if suspended
     */
    public boolean isSuspended() {
        return suspended;
    }

    /**
     * Screen region implementation backed by a scrollback buffer.
     */
    static class ScreenRegionImpl implements ScreenRegion {

        private final SplitScreenImpl splitScreen;
        private final boolean isTop;
        /** Scrollback for the top region; the bottom region renders through readline and never buffers. */
        final ScrollbackBuffer scrollback;
        /** Top region only: partial line awaiting its newline. */
        private final StringBuilder pendingLine = new StringBuilder();
        volatile Consumer<Size> resizeHandler;
        private volatile int width;
        private volatile int height;

        ScreenRegionImpl(SplitScreenImpl splitScreen, boolean isTop, int scrollbackSize) {
            this.splitScreen = splitScreen;
            this.isTop = isTop;
            this.scrollback = isTop ? new ScrollbackBuffer(scrollbackSize) : null;
        }

        void updateSize(int width, int height) {
            this.width = width;
            this.height = height;
        }

        /**
         * Append text to the top region's line buffer: every completed
         * line (up to a newline) moves to scrollback; a trailing partial
         * line stays pending until its newline arrives, so split writes
         * join into one row and blank lines are preserved (#417). A
         * carriage return directly before the newline is dropped, so
         * Windows CRLF writes do not leave \r on the scrollback line.
         *
         * @return true when at least one line completed
         */
        boolean appendLines(String text) {
            pendingLine.append(text);
            boolean completed = false;
            int nl;
            while ((nl = pendingLine.indexOf("\n")) >= 0) {
                String line = pendingLine.substring(0, nl);
                if (line.endsWith("\r")) {
                    line = line.substring(0, line.length() - 1);
                }
                scrollback.addLine(line);
                completed = true;
                pendingLine.delete(0, nl + 1);
            }
            return completed;
        }

        @Override
        public void write(String text) {
            if (isTop) {
                splitScreen.writeToTopRegion(text);
            } else if (!splitScreen.closed && text != null) {
                // Bottom region — bypass region routing and go straight
                // to the output boundary (readline handles its own
                // rendering). Routing through Connection.write() would
                // re-enter the current region and recurse. Writes pass
                // through while suspended (the running command may own
                // the screen), but never after close (#417).
                splitScreen.render(text);
            }
        }

        @Override
        public Size size() {
            return new Size(width, height);
        }

        @Override
        public void setResizeHandler(Consumer<Size> handler) {
            this.resizeHandler = handler;
        }

        @Override
        public void clear() {
            synchronized (splitScreen.renderLock) {
                if (splitScreen.closed || splitScreen.suspended) {
                    return;
                }
                if (isTop) {
                    scrollback.clear();
                    pendingLine.delete(0, pendingLine.length());
                    splitScreen.redrawTopRegion();
                } else {
                    // Erase the bottom region's visible rows without
                    // touching the separator or the top region (#417).
                    StringBuilder sb = new StringBuilder();
                    sb.append("\0337"); // save cursor
                    sb.append("\033[").append(splitScreen.getBottomStartRow()).append(";1H");
                    sb.append("\033[J"); // erase to end of display
                    sb.append("\0338"); // restore cursor
                    splitScreen.render(sb.toString());
                }
            }
        }

        @Override
        public void close() {
            splitScreen.close();
        }
    }
}
