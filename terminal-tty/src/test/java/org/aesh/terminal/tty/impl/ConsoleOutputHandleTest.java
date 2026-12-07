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
 * http://www.apache.org/licenses/LICENSE-2.0
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.aesh.terminal.tty.impl;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ConsoleOutputHandleTest {

    private static final long STD = 10L;
    private static final long CONOUT = 20L;
    private static final long INVALID = WinConsoleNative.INVALID_HANDLE;

    @Test
    public void usesStdOutputWhenItIsAConsole() {
        assertEquals(STD, ConsoleOutputHandle.resolve(() -> STD, () -> {
            throw new AssertionError("CONOUT$ must not be opened");
        }, h -> 7));
    }

    @Test
    public void opensConsoleWhenStdOutputIsRedirected() {
        // stdout is a file (GetConsoleMode fails), CONOUT$ is the console
        assertEquals(CONOUT, ConsoleOutputHandle.resolve(() -> STD, () -> CONOUT, h -> h == CONOUT ? 7 : -1));
    }

    @Test
    public void keepsStdOutputWithoutAConsole() {
        assertEquals(STD, ConsoleOutputHandle.resolve(() -> STD, () -> INVALID, h -> -1));
        assertEquals(INVALID, ConsoleOutputHandle.resolve(() -> INVALID, () -> INVALID, h -> -1));
    }
}
