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
module org.aesh.readline.api {
    requires transitive org.aesh.terminal.api;

    exports org.aesh.readline.completion;
    exports org.aesh.readline.fuzzy;
    exports org.aesh.readline.prompt;
    exports org.aesh.readline.suggestion;
}
