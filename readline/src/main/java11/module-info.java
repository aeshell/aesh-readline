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
module org.aesh.readline {
    requires transitive org.aesh.terminal.api;
    requires transitive org.aesh.readline.api;
    requires transitive org.aesh.terminal.tty;
    requires java.logging;

    exports org.aesh.readline;
    exports org.aesh.readline.action;
    exports org.aesh.readline.action.mappings;
    exports org.aesh.readline.alias;
    exports org.aesh.readline.completion.impl;
    exports org.aesh.readline.cursor;
    exports org.aesh.readline.editing;
    exports org.aesh.readline.history;
    exports org.aesh.readline.paste;
    exports org.aesh.readline.undo;
    exports org.aesh.readline.util;
}
