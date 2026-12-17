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

import static org.junit.Assert.assertEquals;

import org.aesh.terminal.detect.win.WinConsoleNative;
import org.junit.Test;

/**
 * The console-output fallback ladder for Windows terminals (#420).
 * <p>
 * Injectable probes keep the ladder unit-testable without a console:
 * stdout-is-console wins, an opened CONOUT$ covers redirected stdout,
 * and no console at all keeps today's behavior.
 */
public class ConsoleOutputHandleTest {

    private static final long STD = 10L;
    private static final long CONOUT = 20L;
    private static final long INVALID = WinConsoleNative.INVALID_HANDLE;

    @Test
    public void usesStdOutputWhenItIsAConsole() {
        assertEquals(STD, ConsoleOutputHandle.resolve(() -> STD, () -> {
            throw new AssertionError("CONOUT$ must not be opened when stdout is a console");
        }, h -> 7));
        // A mode of 0 is still a console (all flags off), only -1 is not.
        assertEquals(STD, ConsoleOutputHandle.resolve(() -> STD, () -> {
            throw new AssertionError("CONOUT$ must not be opened when stdout is a console");
        }, h -> 0));
    }

    @Test
    public void opensConsoleWhenStdOutputIsRedirected() {
        // stdout is a file (GetConsoleMode fails), CONOUT$ is the console
        assertEquals(CONOUT, ConsoleOutputHandle.resolve(() -> STD, () -> CONOUT,
                h -> h == CONOUT ? 7 : -1));
    }

    @Test
    public void keepsStdOutputWithoutAConsole() {
        // No console attached at all: unchanged behavior for CI/services
        assertEquals(STD, ConsoleOutputHandle.resolve(() -> STD, () -> INVALID, h -> -1));
        assertEquals(INVALID, ConsoleOutputHandle.resolve(() -> INVALID, () -> INVALID, h -> -1));
    }

    @Test
    public void openedConsoleMustItselfBeAConsole() {
        // CONOUT$ opened but somehow not answering GetConsoleMode: fall
        // back to stdout rather than drawing into a dead handle
        assertEquals(STD, ConsoleOutputHandle.resolve(() -> STD, () -> CONOUT, h -> -1));
    }
}
