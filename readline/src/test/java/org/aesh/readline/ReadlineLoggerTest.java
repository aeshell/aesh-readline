/*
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
package org.aesh.readline;

import static org.junit.Assert.assertFalse;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.logging.Logger;

import org.junit.Test;

/**
 * Structural pin: no readline class may hold an eager static Logger.
 * <p>
 * Creating a JUL logger runs the JDK's {@code LoggerFinder} ServiceLoader
 * scan over the whole class path (~15 ms cold), so an eager static logger
 * puts that cost on every interactive CLI startup (#410 follow-up).
 * Loggers must live in lazy {@code Log} holder classes whose
 * initialization only an already-failing error path triggers. The unused
 * loggers were deleted outright.
 */
public class ReadlineLoggerTest {

    private static final String[] CLASSES_WITH_LAZY_LOGGERS = {
            "org.aesh.readline.Readline",
            "org.aesh.readline.action.ActionDecoder",
            "org.aesh.readline.history.FileHistory",
            "org.aesh.readline.editing.InputrcParser",
            "org.aesh.readline.cursor.Line",
            "org.aesh.readline.alias.AliasManager",
            // Loggers deleted outright, pinned so they stay deleted:
            "org.aesh.readline.Buffer",
            "org.aesh.readline.AeshConsoleBuffer",
            "org.aesh.readline.action.mappings.SearchHistory",
    };

    @Test
    public void testNoEagerStaticLoggers() throws Exception {
        for (String name : CLASSES_WITH_LAZY_LOGGERS) {
            Class<?> clazz = Class.forName(name, false, ReadlineLoggerTest.class.getClassLoader());
            for (Field field : clazz.getDeclaredFields()) {
                assertFalse("eager static Logger field on " + name + ": " + field
                        + " — keep it in a lazy Log holder (#410)",
                        Logger.class.isAssignableFrom(field.getType())
                                && Modifier.isStatic(field.getModifiers()));
            }
        }
    }
}
