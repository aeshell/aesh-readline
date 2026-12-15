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
package org.aesh.terminal.tty.provider;

import java.io.IOException;

import org.aesh.terminal.Terminal;
import org.aesh.terminal.provider.TerminalProvider;
import org.aesh.terminal.tty.impl.WinSysTerminal;
import org.aesh.terminal.tty.local.TtyDetect;
import org.aesh.terminal.utils.PlatformContext;

/**
 * Terminal provider for Windows system console (JNI or FFM).
 * <p>
 * Only supported on Windows with a real console (not redirected).
 * The import of {@link WinSysTerminal} is safe on non-Windows platforms
 * because Java only loads the class on first active use (inside
 * {@link #createTerminal}), which is gated by {@link #isSupported()}.
 */
public class WinSysTerminalProvider implements TerminalProvider {

    /**
     * Creates a new {@code WinSysTerminalProvider}.
     */
    public WinSysTerminalProvider() {
    }

    @Override
    public String name() {
        return "windows";
    }

    @Override
    public boolean isSupported() {
        return isSupported(PlatformContext.system());
    }

    @Override
    public boolean isSupported(PlatformContext context) {
        if (!context.isWindows()) {
            return false;
        }
        // NOTE: no Cygwin exclusion. Under a Cygwin/MSYS shell with a real
        // console attached (ConPTY-hosted bash), the event-based WinSys
        // backend serves the console better than the Cygwin PTY path, whose
        // cooked console eats arrows (#360). Setups without a console
        // (mintty pipes, redirection) still decline via the fresh
        // GetConsoleMode probe in createTerminal().
        // Do NOT call System.console() here — on Windows it triggers the
        // JDK's internal JLine terminal (JnaWinSysTerminal + WindowsStreamPump)
        // which competes with our pump for ReadConsoleInputW events (#276).
        // The piped/redirected check lives in createTerminal() as a fresh
        // GetConsoleMode probe, keeping isSupported() a fast, side-effect-free
        // heuristic per the TerminalProvider contract.
        String term = context.term();
        if ("dumb".equals(term)) {
            return false;
        }
        return true;
    }

    @Override
    public int priority() {
        return 100;
    }

    @Override
    public Terminal createTerminal(String name, String type, boolean nativeSignals) throws IOException {
        // Ground-truth check, probed fresh on every call (not the cached
        // isStdinTty()): GetConsoleMode fails on pipes and redirected
        // handles. Throwing here lets TerminalBuilder fall through to the
        // next provider instead of driving a console that isn't there (#289).
        if (!TtyDetect.isWindowsConsole(TtyDetect.FD_STDIN)) {
            throw new IOException("No Windows console attached to stdin (GetConsoleMode failed)");
        }
        return new WinSysTerminal(name, nativeSignals);
    }
}
