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

import java.util.function.LongSupplier;
import java.util.function.LongUnaryOperator;

import org.aesh.terminal.detect.win.WinConsoleNative;

/**
 * The console output handle a Windows terminal draws on (#420).
 * <p>
 * Normally that is the standard output handle. When standard output is
 * redirected (a launcher script capturing it, {@code app > file}) but a
 * console is attached, the console screen buffer ({@code CONOUT$}) is
 * opened instead, so the terminal keeps drawing on the console. This is
 * the Windows counterpart of writing to the tty device behind stdin on
 * POSIX ({@code ExecPty.getSlaveOutput()}).
 * <p>
 * When no console is attached at all (CI, services), the standard output
 * handle is returned unchanged, so behavior there is identical to before.
 */
final class ConsoleOutputHandle {

    private ConsoleOutputHandle() {
    }

    // Lazy holder — avoids calling WinConsoleNative in static init,
    // which would fail in GraalVM native-image at build time (#218).
    private static final class Holder {
        static final long HANDLE = resolve(
                () -> WinConsoleNative.getStdHandle(WinConsoleNative.STD_OUTPUT_HANDLE),
                WinConsoleNative::openConsoleOutput,
                WinConsoleNative::getConsoleMode);
    }

    static long get() {
        return Holder.HANDLE;
    }

    /**
     * Picks the standard output handle when it is a console, else an opened
     * {@code CONOUT$} when that is a console, else the standard output
     * handle as before (no console attached at all).
     * <p>
     * Package-visible with injectable probes so the fallback ladder is
     * unit-testable without a console.
     *
     * @param stdOutput supplies the standard output handle
     * @param openConsole opens {@code CONOUT$}
     * @param consoleMode reads a handle's console mode, -1 when the handle
     *        is not a console
     * @return the handle to draw on
     */
    static long resolve(LongSupplier stdOutput, LongSupplier openConsole,
            LongUnaryOperator consoleMode) {
        long std = stdOutput.getAsLong();
        if (isConsole(std, consoleMode)) {
            return std;
        }
        long console = openConsole.getAsLong();
        if (isConsole(console, consoleMode)) {
            return console;
        }
        return std;
    }

    private static boolean isConsole(long handle, LongUnaryOperator consoleMode) {
        // A mode of 0 is still a console; only -1 (GetConsoleMode failed)
        // proves the handle is not one.
        return handle != WinConsoleNative.INVALID_HANDLE && consoleMode.applyAsLong(handle) != -1;
    }
}
