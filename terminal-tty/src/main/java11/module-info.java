/*
 * JBoss, Home of Professional Open Source
 * Copyright 2026 Red Hat Inc. and/or its affiliates and other contributors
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
/**
 * Compiled with {@code --release 11} into {@code META-INF/versions/11} of a
 * Multi-Release JAR; the library itself still targets Java 8.
 */
module org.aesh.terminal.tty {
    requires transitive org.aesh.terminal.api;
    requires transitive org.aesh.terminal.detect;
    requires java.logging;
    // sun.misc.Signal, looked up reflectively for SIGWINCH/SIGINT handling.
    requires jdk.unsupported;

    uses org.aesh.terminal.provider.TerminalProvider;
    provides org.aesh.terminal.provider.TerminalProvider with
            org.aesh.terminal.tty.provider.FfmTerminalProvider,
            org.aesh.terminal.tty.provider.WinSysTerminalProvider,
            org.aesh.terminal.tty.provider.CygwinTerminalProvider,
            org.aesh.terminal.tty.provider.ExecPtyTerminalProvider;

    exports org.aesh.terminal.tty.impl;
    exports org.aesh.terminal.tty.local;
    exports org.aesh.terminal.tty.provider;
    exports org.aesh.terminal.tty.split;
    exports org.aesh.terminal.tty.utils;
}
