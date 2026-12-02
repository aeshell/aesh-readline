/*
 * JBoss, Home of Professional Open Source
 * Copyright 2017 Red Hat Inc. and/or its affiliates and other contributors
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
package org.aesh.terminal;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.Writer;
import java.nio.charset.Charset;
import java.util.EnumSet;
import java.util.function.Consumer;

import org.aesh.terminal.detect.TerminalTheme;
import org.aesh.terminal.io.Encoder;
import org.aesh.terminal.tty.Capability;
import org.aesh.terminal.tty.Signal;
import org.aesh.terminal.tty.Size;
import org.aesh.terminal.utils.Parser;

/**
 * Represent a connection to either a local/direct/remote Terminal.
 * <p>
 * This interface provides core I/O operations: input/output handlers,
 * encoding, lifecycle (open/close), and terminal state (attributes, size).
 * <p>
 * Advanced terminal features (queries, capability detection, semantic output,
 * mode toggles) are accessible via {@link #terminal()}, which returns a
 * {@link TerminalFeatures} object.
 * <p>
 * Ownership and cancellation contract. Every transport honors these
 * rules; per-transport notes name the mechanism:
 * <ul>
 * <li><b>Owner.</b> Borrowed streams (standard in/out, caller-owned
 * pipes and sockets) are never closed by the connection; owned
 * resources (opened fds, arenas, pump threads, executors) are
 * released by {@code close()}.</li>
 * <li><b>Close/cancel.</b> {@code close()} is idempotent, bounded, and
 * safe on any thread including reader/pump threads (no self-join).
 * Cancellation wakes readers through flags, interrupts, stream
 * closure (owned streams only), or bounded waits — never by closing
 * a borrowed stream.</li>
 * <li><b>EOF/error.</b> End-of-stream is observed where the transport
 * can see it ({@code read()} returning -1, closed slave pipes,
 * {@code POLLNVAL}); polling transports cannot observe EOF on an
 * empty pipe and rely on explicit {@code close()} instead.</li>
 * <li><b>Repeat open.</b> Reopening a closed connection is a
 * transport-defined no-op or a fresh start; a close never
 * resurrects a stopped reader.</li>
 * <li><b>Callbacks.</b> Input, signal, size, and close handlers run
 * on reader or event threads (never documented as the caller
 * thread); handlers must be thread-safe and non-blocking.</li>
 * <li><b>Output.</b> Concurrent writes serialize to complete
 * messages; renderer escapes bypass application routing where the
 * transport offers a raw sink.</li>
 * </ul>
 *
 * @author <a href="mailto:spederse@redhat.com">Ståle W. Pedersen</a>
 */
public interface Connection extends Appendable, AutoCloseable {

    // ==================== Identity ====================

    /**
     * Get the device associated with this connection.
     *
     * @return type of terminal
     */
    Device device();

    /**
     * Get the current terminal size.
     *
     * @return terminal size
     */
    Size size();

    /**
     * Read the current creator-supplied endpoint facts without probing.
     * <p>
     * The default preserves unknown origin for custom connections. Metadata
     * does not grant input ownership or replace concrete transport validation.
     * Delegating connections should forward this method to their endpoint.
     * Context-aware transports invalidate live metadata on close. Previously
     * captured snapshots remain historical values, not permission to reuse the
     * endpoint.
     *
     * @return the current immutable context, never null
     * @since 3.18.8
     */
    default EndpointContext endpointContext() {
        return EndpointContext.unknown();
    }

    // ==================== Input ====================

    /**
     * Get the standard input handler.
     *
     * @return the stdin handler that processes input as code point arrays
     */
    Consumer<int[]> stdinHandler();

    /**
     * Set the standard input handler.
     *
     * @param handler the handler to process input as code point arrays
     */
    void setStdinHandler(Consumer<int[]> handler);

    /**
     * Temporarily replace the stdin handler, restoring the previous one on
     * {@link StdinLease#close()}. Prefer this over hand-rolled
     * save/set/restore, which must each get exception-safety, nesting
     * order, and staleness right by hand.
     * <p>
     * Ownership rule: the readline session owns the steady-state handler
     * (installed when a read cycle arms, replaced by a buffering fallback
     * in {@code AeshInputProcessor.finish()}); every other consumer leases.
     * Leases are last-in-first-out — closing overlapping leases out of
     * order restores a stale handler (logged best-effort, not prevented).
     * <p>
     * Restoring re-arms queue delivery: input queued while the lease was
     * held is delivered to the restored handler.
     * <p>
     * Acquisition is rolled back: if installing the handler throws (e.g.
     * queued input fails in the new handler during the synchronous drain),
     * the saved handler is restored before the original failure
     * propagates, so no lease-less throwing handler is left installed. A
     * rollback failure is suppressed into the original failure.
     *
     * @param handler the temporary handler to process input as code point arrays
     * @return a lease restoring the previous handler on close
     * @since 3.18.2
     */
    default StdinLease captureStdin(Consumer<int[]> handler) {
        Consumer<int[]> saved = stdinHandler();
        try {
            setStdinHandler(handler);
        } catch (RuntimeException | Error e) {
            try {
                setStdinHandler(saved);
            } catch (RuntimeException | Error rollbackFailure) {
                // A shared failure instance cannot suppress itself; the
                // propagating original already carries that failure.
                if (rollbackFailure != e) {
                    e.addSuppressed(rollbackFailure);
                }
            }
            throw e;
        }
        return new StdinLeaseImpl(this, saved, handler);
    }

    /**
     * Whether this connection supports non-blocking read operations with timeouts.
     * <p>
     * When this returns {@code true}, {@link #peek(long)} provides timeout-based
     * peek using platform-native mechanisms. When {@code false}, peek is not
     * available and callers should use the event-driven
     * {@link #setStdinHandler(Consumer)} API instead.
     *
     * @return true if non-blocking reads are supported
     */
    default boolean supportsNonBlockingRead() {
        return false;
    }

    /**
     * Peeks at the next byte from the terminal input without consuming it.
     * <p>
     * Returns the byte value (0-255), -1 for EOF, or {@link Terminal#READ_EXPIRED}
     * (-2) if the timeout expires. The byte remains available for subsequent
     * reads. Only available when {@link #supportsNonBlockingRead()} returns
     * {@code true}.
     * <p>
     * This is used by the ActionDecoder for escape sequence timeout
     * disambiguation: after seeing ESC, peek with a short timeout to
     * determine if more bytes are coming (escape sequence) or not (bare ESC).
     *
     * @param timeoutMs timeout in milliseconds; 0 for non-blocking
     * @return the byte peeked (0-255), -1 for EOF, or -2 for timeout
     * @throws IOException if an I/O error occurs
     * @throws UnsupportedOperationException if non-blocking reads are not supported
     */
    default int peek(long timeoutMs) throws IOException {
        throw new UnsupportedOperationException("Non-blocking peek not supported");
    }

    // ==================== Output ====================

    /**
     * Handler that's called for all output.
     *
     * @return output handler
     */
    Consumer<int[]> stdoutHandler();

    /**
     * Write a string to the output handler.
     * When the stdout handler is an Encoder, this uses a fast path that
     * encodes the String directly to bytes without an intermediate int[] allocation.
     *
     * @param s string
     * @return this connection
     */
    default Connection write(String s) {
        Consumer<int[]> handler = stdoutHandler();
        if (handler instanceof Encoder) {
            ((Encoder) handler).accept(s);
        } else {
            handler.accept(Parser.toCodePoints(s));
        }
        return this;
    }

    /**
     * Specify terminal settings.
     *
     * @param capability capability
     * @param params parameters
     * @return true if the terminal accepted the settings
     */
    boolean put(Capability capability, Object... params);

    // ==================== Handlers ====================

    /**
     * Get the signal handler.
     *
     * @return handler that's called when a Signal is sent to the terminal
     */
    Consumer<Signal> signalHandler();

    /**
     * Specify the signal handler.
     *
     * @param handler signal handler
     */
    void setSignalHandler(Consumer<Signal> handler);

    /**
     * Get the size handler.
     *
     * @return handler that's called when the terminal changes size
     */
    Consumer<Size> sizeHandler();

    /**
     * Specify size handler that's called when the terminal changes size.
     *
     * @param handler the size change handler
     */
    void setSizeHandler(Consumer<Size> handler);

    /**
     * Get the close handler.
     *
     * @return handler that's called when the input stream is closed
     */
    Consumer<Void> closeHandler();

    /**
     * Specify handler that's called when the input stream is closed.
     *
     * @param closeHandler handler
     */
    void setCloseHandler(Consumer<Void> closeHandler);

    /**
     * Set a handler to be called when the terminal's theme changes.
     *
     * @param handler the handler to invoke with the new theme, or null to remove
     */
    default void setThemeChangeHandler(Consumer<TerminalTheme> handler) {
        // Default no-op; AbstractConnection delegates to EventDecoder
    }

    /**
     * Get the current theme change handler.
     *
     * @return the theme change handler, or null if not set
     */
    default Consumer<TerminalTheme> themeChangeHandler() {
        return null;
    }

    /**
     * Set a handler to be called when mouse events are received.
     * <p>
     * Mouse tracking must be explicitly enabled via {@link org.aesh.terminal.tty.MouseTracking}
     * for the terminal to send mouse events.
     *
     * @param handler the handler to invoke with mouse events, or null to remove
     * @see org.aesh.terminal.tty.MouseTracking
     * @see org.aesh.terminal.tty.MouseEvent
     */
    default void setMouseHandler(Consumer<org.aesh.terminal.tty.MouseEvent> handler) {
        // Default no-op; AbstractConnection delegates to EventDecoder
    }

    /**
     * Get the current mouse event handler.
     *
     * @return the mouse handler, or null if not set
     */
    default Consumer<org.aesh.terminal.tty.MouseEvent> mouseHandler() {
        return null;
    }

    /**
     * Set the handler for terminal focus events.
     * <p>
     * When set, the terminal will report focus gained ({@code true}) and
     * focus lost ({@code false}) events. Focus tracking must be enabled
     * by sending {@code ESC [ ? 1004 h} to the terminal.
     *
     * @param handler the focus handler, or null to disable
     */
    default void setFocusHandler(Consumer<Boolean> handler) {
        // Default no-op; AbstractConnection delegates to EventDecoder
    }

    /**
     * Get the current focus event handler.
     *
     * @return the focus handler, or null if not set
     */
    default Consumer<Boolean> focusHandler() {
        return null;
    }

    /**
     * Record whether progressive keyboard enhancements were pushed
     * for this connection. The terminal then sends disambiguated
     * {@code CSI u} sequences instead of legacy bytes for ambiguous
     * keys; slice 2 gates signal translation on this flag.
     *
     * @param enabled true after pushing, false after popping
     * @since 3.18.9
     */
    default void setKeyboardEnhancements(boolean enabled) {
        // Default no-op; AbstractConnection delegates to EventDecoder
    }

    /**
     * Whether progressive keyboard enhancements were pushed for
     * this connection.
     *
     * @return true after pushing, false after popping or never pushed
     * @since 3.18.9
     */
    default boolean keyboardEnhancements() {
        return false;
    }

    // ==================== Print Above ====================

    /**
     * Print text above the current prompt without disrupting the user's input.
     * <p>
     * When a readline session is active, the prompt and buffer are erased,
     * the text is printed, and the prompt and buffer are redrawn with the
     * cursor restored to its original position. This is thread-safe and can
     * be called from any thread.
     * <p>
     * When no readline session is active, the text is simply written to the
     * terminal output followed by a newline.
     *
     * @param text the text to print above the prompt
     */
    default void printAbove(String text) {
        Consumer<String> handler = printAboveHandler();
        if (handler != null) {
            handler.accept(text);
        } else if (text != null && !text.isEmpty()) {
            // No readline active — just write directly. Null and empty are
            // no-ops, matching the active-session behavior instead of
            // printing "null" or a blank line (#416).
            write(text + "\n");
        }
    }

    /**
     * Set the handler for {@link #printAbove(String)} calls.
     * <p>
     * This is typically set by the readline implementation during an active
     * readline session, and cleared when the session ends.
     *
     * @param handler the handler, or null to disable
     */
    default void setPrintAboveHandler(Consumer<String> handler) {
        // Default no-op
    }

    /**
     * Get the current printAbove handler.
     *
     * @return the handler, or null if not set
     */
    default Consumer<String> printAboveHandler() {
        return null;
    }

    // ==================== Status Lines ====================

    /**
     * Register a persistent status line displayed between scrolling output
     * and the prompt.
     * <p>
     * Status lines are rendered in priority order: lowest priority at top,
     * highest priority at bottom (closest to the prompt). They persist
     * across {@link #printAbove(String)} calls and are redrawn automatically.
     * <p>
     * If multiple status lines share the same priority, they are ordered
     * by registration time.
     *
     * @param priority the display priority (higher = closer to prompt)
     * @return a new StatusLine that can be updated or closed
     */
    default org.aesh.terminal.tty.StatusLine registerStatusLine(int priority) {
        throw new UnsupportedOperationException("Status lines not supported");
    }

    // ==================== Split Screen ====================

    /**
     * Split the terminal screen into two independently scrolling regions.
     * <p>
     * The top region (created by the split) occupies the specified fraction
     * of the screen. The bottom region (the original/main area) is where
     * readline continues to operate.
     * <p>
     * The returned {@link org.aesh.terminal.tty.SplitScreen} exposes the new top
     * region via {@link org.aesh.terminal.tty.SplitScreen#topRegion()}. Write to it
     * to display output (logs, monitoring data, etc.) that scrolls
     * independently from the readline prompt.
     * <p>
     * <b>Experimental API</b> — this feature is under active development
     * and the API may change.
     *
     * @param ratio fraction of the screen for the top region (0.0-1.0),
     *        e.g. 0.67 for top 2/3
     * @return the SplitScreen managing the new layout
     * @throws IllegalArgumentException if the ratio is not between 0 and 1
     *         (exclusive) or the terminal is too small for regions of
     *         {@link org.aesh.terminal.tty.SplitScreen#MIN_REGION_HEIGHT}
     * @throws UnsupportedOperationException if split screen is not supported
     */
    default org.aesh.terminal.tty.SplitScreen splitScreen(double ratio) {
        throw new UnsupportedOperationException("Split screen not supported");
    }

    /**
     * Returns the current split screen manager, or null if not split.
     *
     * @return the SplitScreen, or null
     */
    default org.aesh.terminal.tty.SplitScreen splitScreen() {
        return null;
    }

    /**
     * Set the current/active screen region for output routing.
     * <p>
     * When set, {@link #write(String)} routes output to this region.
     * When null or when no split is active, write goes to the terminal
     * directly (default behavior).
     *
     * @param region the region to route output to, or null for default
     */
    default void setCurrentRegion(org.aesh.terminal.tty.ScreenRegion region) {
        // Default no-op
    }

    /**
     * Get the current/active screen region.
     *
     * @return the current region, or null if not split
     */
    default org.aesh.terminal.tty.ScreenRegion currentRegion() {
        return null;
    }

    // ==================== Lifecycle ====================

    /**
     * Start reading from the input stream using the current thread.
     * The current thread will be blocked while reading/waiting to read from the stream.
     */
    void openBlocking();

    /**
     * Start reading from the input stream in a separate thread.
     * The current thread will continue.
     */
    void openNonBlocking();

    /**
     * Check if the connection is actively reading from the input stream.
     *
     * @return true if the connection is actively reading input
     */
    default boolean reading() {
        return false;
    }

    /**
     * Stop reading from the input stream and release owned resources.
     * Borrowed streams are left open; owned resources are released and
     * cleanup methods are called. Eg for terminals they will be
     * restored to their original settings.
     */
    @Override
    void close();

    /**
     * Close the connection with an exit code.
     *
     * @param exit the exit code
     */
    default void close(int exit) {
        close();
    }

    // ==================== Terminal State ====================

    /**
     * Get the current terminal attributes.
     *
     * @return the terminal attributes
     */
    Attributes attributes();

    /**
     * Set the terminal attributes.
     *
     * @param attr the attributes to set
     */
    void setAttributes(Attributes attr);

    /**
     * Enter raw mode for the terminal.
     * <p>
     * In raw mode, input is not line-buffered, echo is disabled, and special
     * character processing is turned off.
     *
     * @return the previous terminal attributes (to restore later)
     */
    default Attributes enterRawMode() {
        Attributes prvAttr = attributes();
        Attributes newAttr = new Attributes(prvAttr);
        newAttr.setLocalFlags(
                EnumSet.of(Attributes.LocalFlag.ICANON, Attributes.LocalFlag.ECHO, Attributes.LocalFlag.IEXTEN,
                        Attributes.LocalFlag.ISIG),
                false);
        newAttr.setInputFlags(EnumSet.of(Attributes.InputFlag.IXON, Attributes.InputFlag.ICRNL, Attributes.InputFlag.INLCR),
                false);
        newAttr.setControlChar(Attributes.ControlChar.VMIN, 1);
        newAttr.setControlChar(Attributes.ControlChar.VTIME, 0);
        newAttr.setControlChar(Attributes.ControlChar.VINTR, 0);
        setAttributes(newAttr);
        return prvAttr;
    }

    /**
     * Check if this terminal supports ANSI escape sequences.
     *
     * @return true if ANSI is supported, false otherwise
     */
    boolean supportsAnsi();

    /**
     * Check if this connection is interactive (connected to a real terminal).
     * <p>
     * For local terminal connections, this checks if stdin is connected to a TTY
     * (not piped or redirected). For SSH and HTTP connections, this always returns
     * true since those are inherently interactive.
     * <p>
     * Use this to decide whether to enable interactive features like prompts,
     * completion, colors, and history navigation.
     *
     * @return true if the connection is interactive, false if piped/redirected
     */
    default boolean isInteractive() {
        return true;
    }

    /**
     * Get the input character encoding.
     *
     * @return the charset used for input encoding
     */
    Charset inputEncoding();

    /**
     * Get the output character encoding.
     *
     * @return the charset used for output encoding
     */
    Charset outputEncoding();

    // ==================== Appendable ====================

    @Override
    default Appendable append(char c) {
        return write(String.valueOf(c));
    }

    @Override
    default Appendable append(CharSequence csq) {
        return write(csq.toString());
    }

    @Override
    default Appendable append(CharSequence csq, int start, int end) {
        return write(csq.subSequence(start, end).toString());
    }

    // ==================== Advanced Features ====================

    /**
     * Access advanced terminal features: queries, capability detection,
     * semantic output, and mode management.
     *
     * @return the terminal features for this connection
     */
    default TerminalFeatures terminal() {
        return new TerminalFeatures(this);
    }

    // ==================== Standard I/O Adapters ====================

    /**
     * Return a {@link java.io.Writer} view of this connection.
     * Writes to the returned Writer are forwarded to this connection's output.
     *
     * @return a Writer that delegates to this connection
     */
    default Writer asWriter() {
        return new ConnectionWriter(this);
    }

    /**
     * Return a {@link java.io.PrintWriter} view of this connection.
     * Useful for formatted output (printf, println, etc.).
     *
     * @return a PrintWriter that delegates to this connection
     */
    default PrintWriter asPrintWriter() {
        return new PrintWriter(asWriter(), true);
    }
}
