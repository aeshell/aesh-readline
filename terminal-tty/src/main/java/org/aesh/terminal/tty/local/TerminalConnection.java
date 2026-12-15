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
package org.aesh.terminal.tty.local;

import static org.aesh.terminal.Terminal.READ_EXPIRED;

import java.io.IOError;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.aesh.terminal.AbstractConnection;
import org.aesh.terminal.Attributes;
import org.aesh.terminal.Connection;
import org.aesh.terminal.Device;
import org.aesh.terminal.EndpointContext;
import org.aesh.terminal.EventDecoder;
import org.aesh.terminal.Terminal;
import org.aesh.terminal.TerminalFeatures;
import org.aesh.terminal.detect.TerminalCapabilities;
import org.aesh.terminal.detect.TerminalDetection;
import org.aesh.terminal.detect.TerminalTheme;
import org.aesh.terminal.io.Decoder;
import org.aesh.terminal.io.Encoder;
import org.aesh.terminal.io.InputPeeker;
import org.aesh.terminal.tty.Capability;
import org.aesh.terminal.tty.MouseEvent;
import org.aesh.terminal.tty.Signal;
import org.aesh.terminal.tty.Size;
import org.aesh.terminal.tty.SplitScreen;
import org.aesh.terminal.tty.impl.ExternalTerminal;
import org.aesh.terminal.tty.impl.PosixSysTerminal;
import org.aesh.terminal.tty.impl.WinSysTerminal;
import org.aesh.terminal.utils.ANSI;
import org.aesh.terminal.utils.ColorDepth;
import org.aesh.terminal.utils.LoggerUtil;
import org.aesh.terminal.utils.OSUtils;

/**
 * Implementation of Connection meant for local terminal connections.
 *
 * @author <a href="mailto:spederse@redhat.com">Stale W. Pedersen</a>
 */
public class TerminalConnection extends AbstractConnection {

    private final Charset inputCharset;
    private final Charset outputCharset;
    private Terminal terminal;

    private static final class Log {
        static final Logger LOGGER = LoggerUtil.getLogger(TerminalConnection.class.getName());
    }

    private Decoder decoder;
    private Consumer<Connection> handler;
    private volatile boolean waiting = false;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    /**
     * Guards reader lifecycle transitions only (flag/executor/future);
     * never held across terminal I/O or close() handling.
     */
    private final Object readerLock = new Object();
    private ExecutorService readerExecutor;
    private Future<?> readerFuture;
    private Terminal.SignalHandler prevIntrHandler;
    private Terminal.SignalHandler prevWincHandler;
    private Terminal.SignalHandler prevContHandler;
    private boolean ansi = true;

    /**
     * Creates a new TerminalConnection with the specified charsets, streams, and handler.
     *
     * @param inputCharset the charset for input encoding, or null to use the default charset
     * @param outputCharset the charset for output encoding, or null to use the default charset
     * @param inputStream the input stream for the terminal
     * @param outputStream the output stream for the terminal
     * @param handler the connection handler to be called when the connection is initialized
     * @throws IOException if an I/O error occurs
     */
    public TerminalConnection(Charset inputCharset, Charset outputCharset, InputStream inputStream,
            OutputStream outputStream, Consumer<Connection> handler) throws IOException {
        this(inputCharset, outputCharset, inputStream, outputStream, handler, false, null);
    }

    /**
     * Creates a new TerminalConnection with the specified charsets, streams,
     * handler, and creator-supplied endpoint facts.
     * <p>
     * The supplied facts are applied before the handler runs, unlike a later
     * {@code setEndpointContext} call. A null context leaves the endpoint
     * unknown.
     *
     * @param inputCharset the charset for input encoding, or null to use the default charset
     * @param outputCharset the charset for output encoding, or null to use the default charset
     * @param inputStream the input stream for the terminal
     * @param outputStream the output stream for the terminal
     * @param handler the connection handler to be called when the connection is initialized
     * @param endpointContext the creator-supplied endpoint facts, or null for unknown
     * @throws IOException if an I/O error occurs
     */
    public TerminalConnection(Charset inputCharset, Charset outputCharset, InputStream inputStream,
            OutputStream outputStream, Consumer<Connection> handler, EndpointContext endpointContext)
            throws IOException {
        this(inputCharset, outputCharset, inputStream, outputStream, handler, false, endpointContext);
    }

    /**
     * Shared stream-backed setup. Only the standard-stdio constructors pass
     * {@code true}: arbitrary caller streams and externally supplied
     * terminals cannot be claimed as the local process endpoint.
     * An explicitly supplied context wins over the local flag.
     */
    private TerminalConnection(Charset inputCharset, Charset outputCharset, InputStream inputStream,
            OutputStream outputStream, Consumer<Connection> handler, boolean localEndpoint,
            EndpointContext endpointContext) throws IOException {
        this.handler = handler;
        Terminal terminal = TerminalBuilder.builder()
                .input(inputStream)
                .output(outputStream)
                .nativeSignals(true)
                .name("Aesh console")
                .build();
        this.inputCharset = resolveCharset(inputCharset, terminal, OSUtils.IS_CYGWIN);
        this.outputCharset = resolveCharset(outputCharset, terminal, OSUtils.IS_CYGWIN);
        init(terminal, localEndpoint, endpointContext);
    }

    /**
     * Creates a new TerminalConnection with the specified charset, streams, and handler.
     *
     * @param charset the charset for both input and output encoding
     * @param inputStream the input stream for the terminal
     * @param outputStream the output stream for the terminal
     * @param handler the connection handler to be called when the connection is initialized
     * @throws IOException if an I/O error occurs
     */
    public TerminalConnection(Charset charset, InputStream inputStream,
            OutputStream outputStream, Consumer<Connection> handler) throws IOException {
        this(charset, charset, inputStream, outputStream, handler);
    }

    /**
     * Creates a new TerminalConnection with the specified charset and streams.
     *
     * @param charset the charset for both input and output encoding
     * @param inputStream the input stream for the terminal
     * @param outputStream the output stream for the terminal
     * @throws IOException if an I/O error occurs
     */
    public TerminalConnection(Charset charset, InputStream inputStream, OutputStream outputStream) throws IOException {
        this(charset, charset, inputStream, outputStream, null);
    }

    /**
     * Creates a new TerminalConnection with standard I/O streams and
     * unspecified charsets, resolved by the default-selection policy.
     *
     * @throws IOException if an I/O error occurs
     */
    public TerminalConnection() throws IOException {
        this(null, null, System.in, System.out, null, true, null);
    }

    /**
     * Creates a new TerminalConnection with a connection handler, standard
     * I/O streams, and unspecified charsets, resolved by the
     * default-selection policy.
     *
     * @param handler the connection handler to be called when the connection is initialized
     * @throws IOException if an I/O error occurs
     */
    public TerminalConnection(Consumer<Connection> handler) throws IOException {
        this(null, null, System.in, System.out, handler, true, null);
    }

    /**
     * Creates a new TerminalConnection wrapping an existing Terminal.
     *
     * @param terminal the terminal to wrap
     */
    public TerminalConnection(Terminal terminal) {
        this.inputCharset = resolveCharset(null, terminal, OSUtils.IS_CYGWIN);
        this.outputCharset = resolveCharset(null, terminal, OSUtils.IS_CYGWIN);
        init(terminal, false, null);
    }

    private void init(Terminal term, boolean localEndpoint, EndpointContext supplied) {
        this.terminal = term;
        attributes = this.terminal.getAttributes();
        //interrupt signal
        prevIntrHandler = this.terminal.handle(Signal.INT, s -> {
            if (signalHandler() != null) {
                signalHandler().accept(s);
            } else {
                Log.LOGGER.log(Level.FINE, "No signal handler is registered, lets stop");
                close();
            }
        });
        prevContHandler = this.terminal.handle(Signal.CONT, s -> {
            if (signalHandler() != null)
                signalHandler().accept(s);
        });
        //window resize signal
        prevWincHandler = this.terminal.handle(Signal.WINCH, s -> {
            Size newSize = terminal.getSize();
            updateEndpointDimensions(newSize, EndpointContext.Source.OBSERVED);
            // Resize split screen first (recalculates layout, redraws separator)
            org.aesh.terminal.tty.split.SplitScreenImpl split = splitScreenImpl;
            if (split != null && !split.isClosed()) {
                split.handleResize(newSize);
            }
            if (sizeHandler() != null) {
                sizeHandler().accept(size());
            }
        });

        eventDecoder = new EventDecoder(attributes);
        // Lone-ESC disambiguation while sequence filters are active: peek
        // for imminent input, otherwise a standalone Escape stalls until
        // an unrelated later keystroke. Peek failures deliver rather
        // than stall (see EventDecoder.setInputPeeker).
        eventDecoder.setInputPeeker(new InputPeeker() {
            @Override
            public int peek(long timeoutMs) throws IOException {
                return TerminalConnection.this.peek(timeoutMs);
            }
        });
        decoder = new Decoder(512, inputEncoding(), eventDecoder);

        if (terminal.getCodePointConsumer() == null) {
            stdout = new Encoder(outputEncoding(), this::writeBytes);
        } else {
            stdout = terminal.getCodePointConsumer();
        }
        // WinSysTerminal translates UTF-16 console records itself: push the
        // resolved input charset so both sides of the boundary agree.
        if (terminal instanceof WinSysTerminal) {
            ((WinSysTerminal) terminal).setInputCharset(inputCharset);
        }
        if (terminal instanceof ExternalTerminal)
            ansi = false;
        // Suppress ANSI output when stdout is not a TTY (redirected to file/pipe).
        // Standard POSIX behavior: programs check isatty(STDOUT_FILENO) to decide
        // whether to emit escape sequences.
        if (!TtyDetect.isStdoutTty())
            ansi = false;

        declareSetupEndpoint(localEndpoint, supplied);
        if (handler != null)
            handler.accept(this);
    }

    /**
     * Declare the endpoint this setup observed, before the handler runs.
     * An explicitly supplied context wins over the local flag; neither
     * branch probes or queries the terminal for more facts. Does nothing
     * when the endpoint stays unknown.
     *
     * @param localEndpoint true only for the standard-stdio constructors
     * @param supplied creator-supplied facts, or null for unknown
     */
    private void declareSetupEndpoint(boolean localEndpoint, EndpointContext supplied) {
        if (supplied != null) {
            // Creator-supplied facts are visible before the handler runs.
            setEndpointContext(supplied);
            return;
        }
        if (!localEndpoint) {
            return;
        }
        // The process opened its own terminal from its standard streams:
        // this is the local endpoint even inside an SSH login. Reuse the
        // cached fd observations; perform no size query here, the first
        // WINCH report fills dimensions. A console transport that won
        // provider admission demonstrably owns the native console.
        declareLocalEndpoint(TtyDetect.isStdinTty(), TtyDetect.isStdoutTty(),
                TtyDetect.isStderrTty(), terminal instanceof WinSysTerminal);
    }

    @Override
    public void openNonBlocking() {
        synchronized (readerLock) {
            if (closed.get()) {
                Log.LOGGER.log(Level.FINE, "openNonBlocking on a closed connection is a no-op");
                return;
            }
            if (readerFuture != null && !readerFuture.isDone()) {
                return;
            }
            readerExecutor = Executors.newSingleThreadExecutor(runnable -> {
                Thread inputThread = Executors.defaultThreadFactory().newThread(runnable);
                inputThread.setName("Aesh InputStream Reader");
                //need to be a daemon, if not it will block on shutdown
                inputThread.setDaemon(true);
                return inputThread;
            });
            readerFuture = readerExecutor.submit(new Runnable() {
                @Override
                public void run() {
                    try {
                        openBlocking();
                    } catch (Throwable t) {
                        Log.LOGGER.log(Level.WARNING, "Reader thread failed, closing connection", t);
                        close();
                    }
                }
            });
        }
    }

    @Override
    public boolean put(Capability capability, Object... params) {
        return terminal.device().puts(stdoutHandler(), capability, params);
    }

    @Override
    public Attributes attributes() {
        return terminal.getAttributes();
    }

    @Override
    public void setAttributes(Attributes attr) {
        terminal.setAttributes(attr);
    }

    @Override
    public Charset inputEncoding() {
        return inputCharset;
    }

    @Override
    public Charset outputEncoding() {
        return outputCharset;
    }

    @Override
    public boolean supportsAnsi() {
        return ansi;
    }

    @Override
    public boolean isInteractive() {
        return TtyDetect.isStdinTty();
    }

    @Override
    public void setMouseHandler(java.util.function.Consumer<MouseEvent> handler) {
        super.setMouseHandler(handler);
        // On Windows, enable/disable ENABLE_MOUSE_INPUT on the console
        if (terminal instanceof WinSysTerminal) {
            ((WinSysTerminal) terminal).setMouseHandler(handler);
        }
    }

    /**
     * Opens the Connection stream, this method will block and wait for input.
     */
    @Override
    public void openBlocking() {
        openBlocking(null);
    }

    /** Default poll timeout (ms) for the non-blocking read loop. */
    private static final int POLL_TIMEOUT_MS = 100;
    /**
     * Poll interval (ms) for the legacy read loop. Bounds the added input
     * latency (~half the interval on average) and the delay between close()
     * and reader-thread exit, while keeping idle CPU at one non-blocking
     * syscall per interval.
     */
    private static final int LEGACY_POLL_INTERVAL_MS = 10;

    /**
     * Opens the Connection stream with an initial buffer. This method will block and wait for input.
     *
     * @param buffer initial data to process before reading from the terminal input
     */
    public void openBlocking(String buffer) {
        synchronized (readerLock) {
            if (closed.get()) {
                return;
            }
        }
        if (terminal.supportsNonBlockingRead()) {
            openBlockingWithPoll(buffer);
        } else {
            openBlockingLegacy(buffer);
        }
    }

    /**
     * Non-blocking read loop using poll() with timeout (Java 22+ with FFM).
     * <p>
     * Uses {@link Terminal#read(byte[], int, int, long)} with a poll timeout so the
     * loop naturally yields control on each timeout, enabling clean shutdown without
     * closing the file descriptor and supporting future features like printAbove().
     */
    private void openBlockingWithPoll(String buffer) {
        try {
            reading = true;
            byte[] bBuf = new byte[1024];
            if (buffer != null) {
                decoder.write(buffer.getBytes(inputCharset));
            }
            while (reading) {
                if (waiting) {
                    // When suspended, poll with short timeout instead of latch.await().
                    // This avoids blocking the thread while still being responsive.
                    try {
                        Thread.sleep(POLL_TIMEOUT_MS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        close();
                        break;
                    }
                    continue;
                }

                int read = terminal.read(bBuf, 0, bBuf.length, POLL_TIMEOUT_MS);
                if (read == READ_EXPIRED) {
                    // Timeout — loop back to check reading flag, handle timers, etc.
                    continue;
                } else if (read > 0) {
                    decoder.write(bBuf, 0, read);
                } else if (read < 0) {
                    // EOF
                    close();
                }
            }
        } catch (IOException ioe) {
            Log.LOGGER.log(Level.WARNING, "Failed while reading, exiting", ioe);
            close();
        }
    }

    /**
     * Legacy read loop for terminals without non-blocking read support
     * (Java 8-21, non-FFM terminals).
     * <p>
     * Polls {@link InputStream#available()} instead of blocking in
     * {@link InputStream#read(byte[])} so {@link #close()} — which only flips
     * the {@code reading} flag — stops the loop within one poll interval.
     * The underlying stream is never closed here: it may be JVM-global state
     * such as {@code System.in}, and on some platforms (macOS) closing a tty
     * fd while another thread reads from it blocks the closer indefinitely.
     * While suspended, bytes are left in the kernel buffer until awake().
     * <p>
     * Readiness contract (see {@link Terminal#input()}): this loop reads a
     * stream only when {@code available()} reports bytes, and observes EOF
     * only through a gated {@code read()}. Streams with the default
     * zero-returning {@code available()} are never read here — they need a
     * terminal with non-blocking read support instead.
     */
    private void openBlockingLegacy(String buffer) {
        try {
            reading = true;
            byte[] bBuf = new byte[1024];
            if (buffer != null) {
                decoder.write(buffer.getBytes(inputCharset));
            }
            while (reading) {
                if (waiting) {
                    // Suspended (stdin handler removed): don't consume; awake()
                    // clears the flag and the loop resumes consuming.
                    if (!sleepPollInterval()) {
                        close();
                        break;
                    }
                    continue;
                }
                int available;
                try {
                    available = terminal.input().available();
                } catch (IOException ioe) {
                    Log.LOGGER.log(Level.WARNING, "Failed while reading, exiting", ioe);
                    close();
                    break;
                }
                if (available <= 0) {
                    if (!sleepPollInterval()) {
                        close();
                        break;
                    }
                    continue;
                }
                int read = terminal.input().read(bBuf);
                if (read > 0) {
                    decoder.write(bBuf, 0, read);
                } else if (read < 0) {
                    close();
                }
            }
        } catch (IOException ioe) {
            Log.LOGGER.log(Level.WARNING, "Failed while reading, exiting", ioe);
            close();
        }
    }

    /**
     * Sleeps briefly between legacy poll iterations.
     *
     * @return false if the thread was interrupted (caller should close and exit)
     */
    private static boolean sleepPollInterval() {
        try {
            Thread.sleep(LEGACY_POLL_INTERVAL_MS);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * Suspends reading from the terminal input stream.
     * The reading thread will wait until {@link #awake()} is called.
     */
    public void suspend() {
        waiting = true;
    }

    /**
     * Resumes reading from the terminal input stream after a suspend.
     */
    public void awake() {
        waiting = false;
    }

    /**
     * Returns whether the connection is currently suspended.
     *
     * @return true if the connection is suspended, false otherwise
     */
    public boolean suspended() {
        return waiting;
    }

    /**
     * Returns whether the connection is currently reading from the input stream.
     *
     * @return true if actively reading, false otherwise
     */
    public boolean isReading() {
        return reading;
    }

    /**
     * Stops reading from the terminal input stream and wakes up any suspended threads.
     */
    public void stopReading() {
        reading = false;
        awake();
    }

    /**
     * Forwards local theme notifications to the shared startup cache.
     * Only a declared-local endpoint forwards: a report arriving on an
     * unknown or remote endpoint still reaches the application handler
     * but never rewrites the process default.
     * <p>
     * Installed around the application handler by
     * {@link #setThemeChangeHandler}: the decoder itself stays neutral
     * so remote connections sharing that code never pollute process
     * defaults — only this local connection forwards. Unwraps
     * transparently in {@link #themeChangeHandler()}, so marker
     * identity checks and save/restore wrappers behave exactly as
     * with a directly installed handler.
     */
    private static final class GlobalThemeForwarder implements Consumer<TerminalTheme> {
        private final TerminalConnection owner;
        private final Consumer<TerminalTheme> downstream;

        GlobalThemeForwarder(TerminalConnection owner, Consumer<TerminalTheme> downstream) {
            this.owner = owner;
            this.downstream = downstream;
        }

        @Override
        public void accept(TerminalTheme theme) {
            if (owner.endpointContext().locality() == EndpointContext.Locality.LOCAL) {
                TerminalCapabilities.onThemeChanged(theme);
            }
            if (downstream != null) {
                downstream.accept(theme);
            }
        }
    }

    @Override
    public void setThemeChangeHandler(Consumer<TerminalTheme> handler) {
        super.setThemeChangeHandler(handler == null ? null : new GlobalThemeForwarder(this, handler));
    }

    @Override
    public Consumer<TerminalTheme> themeChangeHandler() {
        Consumer<TerminalTheme> installed = super.themeChangeHandler();
        if (installed instanceof GlobalThemeForwarder) {
            return ((GlobalThemeForwarder) installed).downstream;
        }
        return installed;
    }

    /**
     * Choose the default owner from process stdin/stdout terminal facts.
     * Package-visible so tests can pin the mapping with literals instead
     * of depending on the developer machine's descriptors or fd caches.
     *
     * @param stdinTty true if file descriptor 0 is a terminal
     * @param stdoutTty true if file descriptor 1 is a terminal
     * @return a view of existing shared capabilities when either fd is a
     *         terminal, otherwise independent environment hints; neither
     *         branch starts discovery or establishes arbitrary-stream locality
     */
    static TerminalDetection autoAttachOwner(boolean stdinTty, boolean stdoutTty) {
        return autoAttachOwner(EndpointContext.unknown(), stdinTty, stdoutTty);
    }

    /**
     * Choose the default owner with the declared endpoint known.
     * A declared-local endpoint shares the startup default even when its
     * standard streams are redirected: locality and interactivity are
     * separate facts. A declared-remote endpoint never shares the local
     * default. Unknown origins fall back to the fd gate above.
     *
     * @param endpoint the connection's declared endpoint facts, never null
     * @param stdinTty true if file descriptor 0 is a terminal
     * @param stdoutTty true if file descriptor 1 is a terminal
     * @return the default owner for this endpoint; never starts discovery
     */
    static TerminalDetection autoAttachOwner(EndpointContext endpoint,
            boolean stdinTty, boolean stdoutTty) {
        if (endpoint.locality() == EndpointContext.Locality.LOCAL) {
            return TerminalDetection.managed(TerminalCapabilities.getInstance());
        }
        if (endpoint.locality() == EndpointContext.Locality.REMOTE) {
            return TerminalDetection.environmentOnly();
        }
        if (stdinTty || stdoutTty) {
            return TerminalDetection.managed(TerminalCapabilities.getInstance());
        }
        return TerminalDetection.environmentOnly();
    }

    @Override
    public TerminalFeatures terminal() {
        TerminalFeatures features = super.terminal();
        TerminalDetection attached = attachedDetection();
        if (attached == null) {
            // A declared endpoint outranks fd inference: local shares the
            // startup default even fully redirected, remote never does,
            // and unknown origins keep the stdin-or-stdout gate.
            // getInstance() itself is passive: neither branch starts probing.
            // Arbitrary streams still need creator-supplied endpoint metadata.
            attached = autoAttachOwner(endpointContext(),
                    TtyDetect.isStdinTty(), TtyDetect.isStdoutTty());
            attachDetection(attached);
        }
        // Seed once per access from the attached owner: the values
        // are a snapshot copy, so later global replacement cannot corrupt
        // this connection — and a completed late probe still flows in.
        TerminalCapabilities caps = attached.capabilities();
        features.seedProbedModes(caps.synchronizedOutputSupport(),
                caps.graphemeClusterSupport(), caps.nativeGraphemeClustering());
        features.seedColorDepth(caps.supportsTrueColor() ? ColorDepth.TRUE_COLOR
                : caps.supports256Colors() ? ColorDepth.COLORS_256
                        : caps.supportsColor() ? ColorDepth.COLORS_16 : ColorDepth.NO_COLOR);
        return features;
    }

    @Override
    public org.aesh.terminal.Connection write(String s) {
        // Fast path: no split screen — direct field check, no method dispatch
        org.aesh.terminal.tty.ScreenRegion region = currentRegion;
        if (region != null) {
            region.write(s);
            return this;
        }
        return writeRaw(s);
    }

    /**
     * Write text straight to the terminal output, bypassing split-screen
     * region routing.
     * <p>
     * Application writes go through {@link #write(String)} (region-routed);
     * split-screen renderer escape sequences and region implementations
     * use this sink so cursor addressing never re-enters routing (which
     * would recurse or land escapes in scrollback as text).
     *
     * @param s the string to encode and write
     * @return this connection
     */
    public org.aesh.terminal.Connection writeRaw(String s) {
        java.util.function.Consumer<int[]> handler = stdoutHandler();
        if (handler instanceof org.aesh.terminal.io.Encoder) {
            ((org.aesh.terminal.io.Encoder) handler).accept(s);
        } else {
            handler.accept(org.aesh.terminal.utils.Parser.toCodePoints(s));
        }
        return this;
    }

    @Override
    public void printAbove(String text) {
        // When split screen is active, route to top region
        org.aesh.terminal.tty.split.SplitScreenImpl split = splitScreenImpl;
        if (split != null && !split.isClosed() && !split.isSuspended()) {
            if (text != null && !text.isEmpty()) {
                split.topRegion().writeln(text);
            }
            return;
        }
        // Default behavior: use printAbove handler or write directly
        java.util.function.Consumer<String> handler = printAboveHandler();
        if (handler != null) {
            handler.accept(text);
        } else if (text != null && !text.isEmpty()) {
            // Match the active-session contract: null/empty print nothing.
            write(text + "\n");
        }
    }

    private void writeBytes(byte[] buf, int off, int len) {
        try {
            terminal.output().write(buf, off, len);
            terminal.output().flush();
        } catch (IOException e) {
            // During shutdown (closed=true), write/flush failures are expected
            // because the user's signal handler may have already closed the
            // connection before Readline.finish() writes cleanup sequences.
            // Log at FINE to avoid noisy WARNING messages during normal exit.
            if (closed.get()) {
                Log.LOGGER.log(Level.FINE, "Write after close (expected during shutdown)", e);
            } else {
                Log.LOGGER.log(Level.WARNING, "Failed to write out.", e);
            }
        }
    }

    /**
     * Returns the underlying Terminal instance.
     *
     * @return the terminal
     */
    public Terminal getTerminal() {
        return terminal;
    }

    @Override
    public Device device() {
        return terminal.device();
    }

    @Override
    public Size size() {
        // When split screen is active, return the bottom region size
        // so readline constrains itself to the bottom region bounds
        org.aesh.terminal.tty.split.SplitScreenImpl split = splitScreenImpl;
        if (split != null && !split.isClosed() && !split.isSuspended()) {
            return split.bottomRegion().size();
        }
        return terminal.getSize();
    }

    @Override
    public void setStdinHandler(Consumer<int[]> handler) {
        eventDecoder.setInputHandler(handler);
        if (handler == null)
            suspend();
        else
            awake();
    }

    @Override
    public boolean supportsNonBlockingRead() {
        return terminal.supportsNonBlockingRead();
    }

    @Override
    public int peek(long timeoutMs) throws IOException {
        return terminal.peek(timeoutMs);
    }

    // ==================== Split Screen ====================

    private volatile org.aesh.terminal.tty.split.SplitScreenImpl splitScreenImpl;
    private volatile org.aesh.terminal.tty.ScreenRegion currentRegion;

    @Override
    public org.aesh.terminal.tty.SplitScreen splitScreen(double ratio) {
        if (Double.isNaN(ratio) || ratio <= 0.0 || ratio >= 1.0) {
            throw new IllegalArgumentException(
                    "Split ratio must be between 0 and 1 (exclusive): " + ratio);
        }
        final org.aesh.terminal.tty.split.SplitScreenImpl split;
        synchronized (this) {
            org.aesh.terminal.tty.split.SplitScreenImpl existing = splitScreenImpl;
            if (existing != null && !existing.isClosed()) {
                throw new IllegalStateException("Screen is already split");
            }
            Size termSize = size();
            int availableRows = termSize.getHeight() - 1; // 1 for separator
            int topRows = (int) (availableRows * ratio);
            int bottomRows = availableRows - topRows;
            if (topRows < SplitScreen.MIN_REGION_HEIGHT || bottomRows < SplitScreen.MIN_REGION_HEIGHT) {
                throw new IllegalArgumentException(
                        "Terminal too small for split: " + termSize.getHeight() + " rows, need at least "
                                + (SplitScreen.MIN_REGION_HEIGHT * 2 + 1));
            }
            split = new org.aesh.terminal.tty.split.SplitScreenImpl(this, ratio);
            // Identity-guarded release: close() clears the split reference
            // and region routing so the connection can be split again, and
            // a stale close can never clear a replacement split (#417).
            // The check-and-clear runs under the connection monitor so it
            // is atomic against a concurrent splitScreen() installing a
            // replacement — close() invokes the callback outside its
            // render lock, so no lock-order cycle exists.
            split.setOnClose(new Runnable() {
                @Override
                public void run() {
                    synchronized (TerminalConnection.this) {
                        if (splitScreenImpl == split) {
                            splitScreenImpl = null;
                            currentRegion = null;
                        }
                    }
                }
            });
            splitScreenImpl = split;
        }
        return split;
    }

    @Override
    public org.aesh.terminal.tty.SplitScreen splitScreen() {
        org.aesh.terminal.tty.split.SplitScreenImpl split = splitScreenImpl;
        return split != null && !split.isClosed() ? split : null;
    }

    @Override
    public void setCurrentRegion(org.aesh.terminal.tty.ScreenRegion region) {
        this.currentRegion = region;
    }

    @Override
    public org.aesh.terminal.tty.ScreenRegion currentRegion() {
        return currentRegion;
    }

    /**
     * Resolve the charset for one connection direction: an explicitly
     * requested charset always wins, otherwise the default-selection
     * policy decides.
     * <p>
     * Package-visible for testing alongside {@link #defaultConnectionCharset}.
     *
     * @param requested the caller-specified charset, or null when unspecified
     * @param terminal the terminal being wrapped
     * @param cygwinEnvironment whether running in Cygwin/MSYS2 on Windows
     * @return the charset to use
     */
    static Charset resolveCharset(Charset requested, Terminal terminal, boolean cygwinEnvironment) {
        if (requested != null) {
            return requested;
        }
        return defaultConnectionCharset(terminal, cygwinEnvironment);
    }

    /**
     * Default charset for connection I/O when the caller did not specify one.
     * <p>
     * Cygwin/MSYS2 consoles (mintty) speak UTF-8, while the JVM default on
     * Windows without beta-UTF-8 is a legacy codepage — decoding/encoding
     * with the JVM default garbles non-ASCII text (#280). Explicitly passed
     * charsets always win; this only chooses the default.
     * <p>
     * Package-private for testing: the Cygwin environment flag is a parameter
     * because OSUtils.IS_CYGWIN is a static constant.
     *
     * @param terminal the terminal being wrapped
     * @param cygwinEnvironment whether running in Cygwin/MSYS2 on Windows
     * @return the charset to use for unspecified connection I/O
     */
    static Charset defaultConnectionCharset(Terminal terminal, boolean cygwinEnvironment) {
        if (cygwinEnvironment && terminal instanceof PosixSysTerminal) {
            return StandardCharsets.UTF_8;
        }
        return Charset.defaultCharset();
    }

    /**
     * Build the escape sequence written on close() to release terminal modes.
     * <p>
     * Package-private for testing: the byte content of the close cleanup is
     * verified headless, while the ansi/focus gates are exercised live.
     *
     * @param ansi whether ANSI output is enabled (false for external
     *        terminals and redirected stdout)
     * @param focusTracking whether focus tracking was enabled
     * @param keyboardEnhancements whether progressive keyboard
     *        enhancements were pushed
     * @return the cleanup sequence (possibly empty, never null)
     */
    static String closeCleanupSequences(boolean ansi, boolean focusTracking,
            boolean keyboardEnhancements) {
        StringBuilder cleanup = new StringBuilder();
        if (ansi) {
            cleanup.append(ANSI.MODE_2026_DISABLE);
            // Ensure the cursor is visible — showing an already-visible
            // cursor is a no-op everywhere, so this is universally safe.
            // Note: deliberately no rmcup (ESC[?1049l) here. Exiting the
            // alternate screen restores the cursor from the slot saved by
            // the last alt-screen entry; since this connection never enters
            // alt-screen itself, that slot is stale (whatever fullscreen
            // app ran before) and the restore visibly scrambles the screen
            // on some terminals (#273 follow-up, maxandersen report).
            // Exiting alt-screen remains the application's own job.
            cleanup.append(ANSI.CURSOR_SHOW);
        }
        if (focusTracking) {
            cleanup.append(ANSI.FOCUS_TRACKING_DISABLE);
        }
        if (keyboardEnhancements) {
            cleanup.append(ANSI.KEYBOARD_ENHANCE_POP);
        }
        return cleanup.toString();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        closeEndpointContext();
        reading = false;
        // Release the owned reader worker, if any. No await: close() runs
        // on the worker itself on the EOF path, so joining would self-join.
        // The poll loops observe reading == false within one interval, and
        // the thread stays a daemon backstop regardless. Refs are kept so
        // tests can observe termination; close() itself runs once.
        synchronized (readerLock) {
            if (readerExecutor != null) {
                readerExecutor.shutdownNow();
            }
        }
        // Close split screen if active
        org.aesh.terminal.tty.split.SplitScreenImpl split = splitScreenImpl;
        splitScreenImpl = null;
        currentRegion = null;
        if (split != null) {
            try {
                split.close();
            } catch (Exception e) {
                Log.LOGGER.log(Level.FINE, "Failed to close split screen", e);
            }
        }
        try {
            //call closeHandler before we close the terminal stream
            if (closeHandler() != null)
                closeHandler().accept(null);
        } catch (Exception e) {
            Log.LOGGER.log(Level.WARNING, "Close handler failed", e);
        }
        try {
            //reset signal/size handlers
            terminal.handle(Signal.INT, prevIntrHandler);
            terminal.handle(Signal.WINCH, prevWincHandler);
            terminal.handle(Signal.CONT, prevContHandler);
        } catch (Exception e) {
            Log.LOGGER.log(Level.WARNING, "Failed to reset signal handlers", e);
        }
        // End synchronized output and focus tracking if active.
        // Leaving BSU (Mode 2026) without ESU causes the terminal
        // to buffer all output indefinitely.
        try {
            String cleanup = closeCleanupSequences(supportsAnsi(), focusHandler() != null,
                    keyboardEnhancements());
            if (!cleanup.isEmpty()) {
                byte[] cleanupBytes = cleanup.getBytes(StandardCharsets.US_ASCII);
                writeBytes(cleanupBytes, 0, cleanupBytes.length);
            }
        } catch (Exception e) {
            Log.LOGGER.log(Level.WARNING, "Failed to disable terminal modes during close", e);
        }
        // NOTE: the input stream is deliberately never closed here.
        // openBlockingLegacy() polls available() instead of blocking in
        // read(), so setting reading = false above is sufficient to stop the
        // reader within one poll interval. Closing the stream is both
        // unnecessary and unsafe: it may be JVM-global state such as
        // System.in, and on some platforms (macOS) closing a tty fd while
        // another thread reads from it blocks the closer indefinitely (#288).
        Throwable closeFailure = restoreAndClose(terminal, attributes);
        if (closeFailure != null) {
            Log.LOGGER.log(Level.WARNING, "Failed to close the terminal correctly", closeFailure);
        }
    }

    /**
     * Restore saved attributes, then close the terminal, collecting rather
     * than short-circuiting failures: a restoration failure must not skip
     * the underlying close. The first failure is primary; a later one
     * suppresses into it (identity-guarded).
     * <p>
     * Package-visible so the failure shapes are unit-testable without a TTY.
     *
     * @param terminal the terminal to restore and close, may be null
     * @param attributes the saved attributes to restore, may be null
     * @return the primary failure, or null when both steps succeeded
     */
    static Throwable restoreAndClose(Terminal terminal, Attributes attributes) {
        if (terminal == null) {
            return null;
        }
        Throwable primary = null;
        if (attributes != null) {
            try {
                terminal.setAttributes(attributes);
            } catch (Exception | IOError e) {
                primary = e;
            }
        }
        try {
            terminal.close();
        } catch (Exception | IOError e) {
            if (primary == null) {
                primary = e;
            } else if (e != primary) {
                primary.addSuppressed(e);
            }
        }
        return primary;
    }

}
