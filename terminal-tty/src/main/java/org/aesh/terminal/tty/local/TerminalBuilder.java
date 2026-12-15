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

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.ServiceLoader;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.aesh.terminal.Terminal;
import org.aesh.terminal.provider.TerminalProvider;
import org.aesh.terminal.tty.impl.ExternalTerminal;
import org.aesh.terminal.tty.impl.WinExternalTerminal;
import org.aesh.terminal.utils.LoggerUtil;
import org.aesh.terminal.utils.OSUtils;
import org.aesh.terminal.utils.PlatformContext;

/**
 * Builder for creating Terminal instances with configurable input/output streams and settings.
 *
 * @author <a href="mailto:spederse@redhat.com">Stale W. Pedersen</a>
 */
public final class TerminalBuilder {

    private static final class Log {
        static final Logger LOGGER = LoggerUtil.getLogger(TerminalBuilder.class.getName());
    }

    private static boolean isFineLogEnabled() {
        return (System.getProperty("java.util.logging.config.file") != null
                || System.getProperty("java.util.logging.config.class") != null
                || System.getProperty("java.util.logging.manager") != null
                || Boolean.getBoolean("org.aesh.terminal.debug"))
                && Log.LOGGER.isLoggable(Level.FINE);
    }

    private static void logFine(boolean fine, String msg) {
        if (fine) {
            Log.LOGGER.log(Level.FINE, msg);
        }
    }

    private static void logFine(boolean fine, String msg, Object param) {
        if (fine) {
            Log.LOGGER.log(Level.FINE, msg, param);
        }
    }

    private static void logFine(boolean fine, String msg, Throwable thrown) {
        if (fine) {
            Log.LOGGER.log(Level.FINE, msg, thrown);
        }
    }

    private static void logFine(boolean fine, String msg, Object p1, Object p2) {
        if (fine) {
            Log.LOGGER.log(Level.FINE, msg, new Object[] { p1, p2 });
        }
    }

    private static void logFine(boolean fine, String msg, Object p1, Object p2, Object p3) {
        if (fine) {
            Log.LOGGER.log(Level.FINE, msg, new Object[] { p1, p2, p3 });
        }
    }

    /**
     * Creates and returns a default system Terminal.
     *
     * @return a new Terminal instance
     * @throws IOException if an I/O error occurs while creating the terminal
     */
    public static Terminal console() throws IOException {
        return builder().build();
    }

    /**
     * Creates a new TerminalBuilder instance.
     *
     * @return a new TerminalBuilder
     */
    public static TerminalBuilder builder() {
        return new TerminalBuilder();
    }

    private String name;
    private InputStream in;
    private OutputStream out;
    private String type;
    private Boolean system;
    private boolean nativeSignals = true;

    private TerminalBuilder() {
    }

    /**
     * Sets the terminal name.
     *
     * @param name the terminal name
     * @return this builder for method chaining
     */
    public TerminalBuilder name(String name) {
        this.name = name;
        return this;
    }

    /**
     * Sets the input stream for the terminal.
     *
     * @param in the input stream
     * @return this builder for method chaining
     */
    public TerminalBuilder input(InputStream in) {
        this.in = in;
        return this;
    }

    /**
     * Sets the output stream for the terminal.
     *
     * @param out the output stream
     * @return this builder for method chaining
     */
    public TerminalBuilder output(OutputStream out) {
        this.out = out;
        return this;
    }

    /**
     * Sets whether to use the system terminal.
     *
     * @param system true to use system terminal, false otherwise
     * @return this builder for method chaining
     */
    public TerminalBuilder system(boolean system) {
        this.system = system;
        return this;
    }

    /**
     * Sets whether to use native signal handling.
     *
     * @param nativeSignals true to enable native signals, false otherwise
     * @return this builder for method chaining
     */
    public TerminalBuilder nativeSignals(boolean nativeSignals) {
        this.nativeSignals = nativeSignals;
        return this;
    }

    /**
     * Sets the terminal type (e.g., "xterm", "ansi", "dumb").
     *
     * @param type the terminal type
     * @return this builder for method chaining
     */
    public TerminalBuilder type(String type) {
        this.type = type;
        return this;
    }

    /**
     * Builds and returns a Terminal instance with the configured settings.
     * <p>
     * For system terminals (stdin/stdout), discovers providers via
     * {@link ServiceLoader} and tries them in priority order. Falls back
     * to {@link ExternalTerminal} if no provider succeeds.
     *
     * @return a new Terminal instance
     * @throws IOException if an I/O error occurs while creating the terminal
     */
    public Terminal build() throws IOException {
        String name = this.name;
        if (name == null) {
            name = "Aesh console";
        }
        if (isSystemTerminal()) {
            return buildSystemTerminal(name);
        } else {
            return buildExternalTerminal(name);
        }
    }

    /**
     * Whether we should try to create a system terminal (connected to
     * the local console) vs an external terminal (explicit streams).
     * <p>
     * When {@code system} is not explicitly set, this checks that the
     * streams are System.in/System.out AND that stdin is a real TTY
     * (not redirected or piped). This follows standard POSIX convention:
     * programs check {@code isatty(STDIN_FILENO)} to decide whether to
     * run interactively.
     * <p>
     * On Cygwin/MSYS2 the stdin check alone cannot decide: standalone
     * mintty has no Win32 console, so GetConsoleMode(stdin) fails even
     * though a working POSIX PTY exists. There the system-stream check
     * admits the provider chain, whose per-transport ground truths
     * arbitrate (WinSys declines by GetConsoleMode throw, Cygwin
     * succeeds by tty exit status, genuine pipes fall to external).
     */
    private boolean isSystemTerminal() {
        if (system != null) {
            return system;
        }
        return isSystemTerminal((in == null || in == System.in)
                && (out == null || out == System.out),
                TtyDetect.isStdinTty(), OSUtils.IS_CYGWIN);
    }

    /**
     * The provider-chain admission decision, extracted for headless tests.
     *
     * @param systemStreams whether in/out are the JVM standard streams
     * @param stdinTty whether stdin answers as a terminal
     * @param cygwin whether running under Cygwin/MSYS2 on Windows
     * @return true when the provider chain (not the external fallback)
     *         should pick the terminal
     */
    static boolean isSystemTerminal(boolean systemStreams, boolean stdinTty, boolean cygwin) {
        if (!systemStreams) {
            return false;
        }
        if (stdinTty) {
            return true;
        }
        // Standalone mintty has no Win32 console for GetConsoleMode, but
        // its POSIX PTY answers the Cygwin provider's tty probe. Admit
        // the chain and let each provider's ground truth decide; genuine
        // pipes decline everywhere and still reach external.
        return cygwin;
    }

    /**
     * Builds a system terminal using the SPI provider discovery.
     * Discovers all {@link TerminalProvider} implementations via ServiceLoader,
     * filters by {@link TerminalProvider#isSupported()}, sorts by priority
     * (highest first), and tries each until one succeeds.
     */
    private Terminal buildSystemTerminal(String name) throws IOException {
        // Discover and sort providers.
        // Catch ServiceConfigurationError for providers that may not be available
        // in the current environment (e.g., FFM provider excluded in GraalVM native-image).
        boolean fine = isFineLogEnabled();
        List<TerminalProvider> providers = new ArrayList<>();
        try {
            java.util.Iterator<TerminalProvider> it = ServiceLoader.load(TerminalProvider.class).iterator();
            while (it.hasNext()) {
                try {
                    TerminalProvider provider = it.next();
                    if (provider.isSupported(PlatformContext.system())) {
                        providers.add(provider);
                        logFine(fine, "Found supported terminal provider: {0} (priority={1})",
                                provider.name(), provider.priority());
                    } else {
                        logFine(fine, "Terminal provider not supported: {0}", provider.name());
                    }
                } catch (java.util.ServiceConfigurationError e) {
                    logFine(fine, "Skipping unavailable terminal provider", e);
                }
            }
        } catch (java.util.ServiceConfigurationError e) {
            logFine(fine, "Error discovering terminal providers", e);
        }
        providers.sort(Comparator.comparingInt(TerminalProvider::priority).reversed());

        // Try each provider in priority order
        IOException lastException = null;
        for (TerminalProvider provider : providers) {
            try {
                Terminal terminal = provider.createTerminal(name, type, nativeSignals);
                logFine(fine, "Created terminal using provider: {0}", provider.name());
                return terminal;
            } catch (IOException e) {
                logFine(fine, "Provider {0} failed: {1}", provider.name(), e.getMessage());
                lastException = e;
            } catch (Throwable e) {
                // Safety net for non-IOException failures such as GraalVM native-image
                // MissingForeignRegistrationError when FFM downcalls are not registered.
                logFine(fine, "Provider {0} failed with {1}: {2}",
                        provider.name(), e.getClass().getSimpleName(), e.getMessage());
            }
        }

        // No SPI provider succeeded — fall back to external terminal
        logFine(fine, "No terminal provider succeeded, falling back to external terminal");
        return buildExternalTerminal(name);
    }

    /**
     * Builds an external terminal with explicit input/output streams.
     * Used when stdin/stdout are redirected or no system terminal is available.
     */
    private Terminal buildExternalTerminal(String name) throws IOException {
        InputStream inputStream = (in == null) ? System.in : in;
        OutputStream outputStream = (out == null) ? System.out : out;
        if (OSUtils.IS_WINDOWS) {
            return new WinExternalTerminal(name, type, inputStream, outputStream);
        }
        return new ExternalTerminal(name, type, inputStream, outputStream);
    }
}
