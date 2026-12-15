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
package org.aesh.terminal.tty.impl;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.aesh.terminal.Attributes;
import org.aesh.terminal.Device;
import org.aesh.terminal.Terminal;
import org.aesh.terminal.tty.Signal;
import org.aesh.terminal.tty.local.DeviceBuilder;
import org.aesh.terminal.utils.LoggerUtil;
import org.aesh.terminal.utils.TerminalEnvironment;

/**
 * Abstract base class providing common functionality for terminal implementations.
 *
 * @author <a href="mailto:spederse@redhat.com">Stale W. Pedersen</a>
 */
public abstract class AbstractTerminal implements Terminal {

    private volatile Logger logger;

    /** The terminal name. */
    protected final String name;
    /** The terminal type (e.g., "xterm", "vt100"). */
    protected final String type;
    /** Map of signal types to their handlers. */
    protected final Map<Signal, SignalHandler> handlers = new ConcurrentHashMap<>();
    /** The device capabilities for this terminal. */
    protected final Device device;

    /**
     * Creates a new terminal with the specified name and type using default signal handling.
     *
     * @param name the terminal name
     * @param type the terminal type
     */
    public AbstractTerminal(String name, String type) {
        this(name, type, SignalHandlers.SIG_DFL);
    }

    /**
     * Creates a new terminal with the specified name, type, and signal handler.
     *
     * @param name the terminal name
     * @param type the terminal type
     * @param signalHandler the default handler for all signals
     */
    public AbstractTerminal(String name, String type, SignalHandler signalHandler) {
        this(name, type, signalHandler, null);
    }

    /**
     * Create a terminal whose device uses explicitly captured host facts.
     * Other constructors create type-only devices, suitable for external
     * streams that may belong to a remote terminal.
     *
     * @param name the terminal name
     * @param type the terminfo type
     * @param signalHandler the default signal handler
     * @param environment captured host facts, or null
     */
    protected AbstractTerminal(String name, String type, SignalHandler signalHandler,
            TerminalEnvironment environment) {
        this.name = name;
        this.type = type;
        for (Signal signal : Signal.values()) {
            handlers.put(signal, signalHandler);
        }
        device = DeviceBuilder.builder().name(type).environment(environment).build();
    }

    /**
     * Returns the logger for this terminal, initialized lazily so constructing
     * a terminal does not initialize {@code java.util.logging} until a log
     * message is emitted.
     *
     * @return the logger for this terminal class
     */
    protected Logger logger() {
        Logger l = logger;
        if (l == null) {
            l = LoggerUtil.getLogger(getClass().getName());
            logger = l;
        }
        return l;
    }

    public SignalHandler handle(Signal signal, SignalHandler handler) {
        assert signal != null;
        assert handler != null;
        return handlers.put(signal, handler);
    }

    public void raise(Signal signal) {
        assert signal != null;
        SignalHandler handler = handlers.get(signal);
        if (handler == SignalHandlers.SIG_DFL) {
            handleDefaultSignal(signal);
        } else if (handler != SignalHandlers.SIG_IGN) {
            handler.handle(signal);
        }
    }

    /**
     * Handles the default behavior for a signal when no custom handler is registered.
     * Subclasses can override this method to provide default signal handling behavior.
     *
     * @param signal the signal to handle
     */
    protected void handleDefaultSignal(Signal signal) {
    }

    /**
     * Echoes the control character representation of a signal to the terminal output.
     * For example, SIGINT is echoed as "^C".
     *
     * @param signal the signal whose control character should be echoed
     */
    protected void echoSignal(Signal signal) {
        Attributes.ControlChar cc = null;
        switch (signal) {
            case INT:
                cc = Attributes.ControlChar.VINTR;
                break;
            case QUIT:
                cc = Attributes.ControlChar.VQUIT;
                break;
            case SUSP:
                cc = Attributes.ControlChar.VSUSP;
                break;
        }
        if (cc != null) {
            int vcc = getAttributes().getControlChar(cc);
            if (vcc > 0 && vcc < 32) {
                try {
                    output().write(new byte[] { '^', (byte) (vcc + '@') });
                } catch (IOException e) {
                    logger().log(Level.WARNING, "Failed to write out ^(C) - or other signals", e);
                }
            }
        }
    }

    public boolean echo() {
        return getAttributes().getLocalFlag(Attributes.LocalFlag.ECHO);
    }

    public boolean echo(boolean echo) {
        Attributes attr = getAttributes();
        boolean prev = attr.getLocalFlag(Attributes.LocalFlag.ECHO);
        if (prev != echo) {
            attr.setLocalFlag(Attributes.LocalFlag.ECHO, echo);
            setAttributes(attr);
        }
        return prev;
    }

    public String getName() {
        return name;
    }

    /**
     * Returns the terminal type identifier.
     *
     * @return the terminal type (e.g., "xterm", "vt100")
     */
    public String getType() {
        return type;
    }

    public Device device() {
        return device;
    }
}
