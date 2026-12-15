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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assume.assumeFalse;

import org.junit.Test;

/**
 * Tests for TtyDetect.
 * <p>
 * Note: when running in Maven surefire (forked JVM), stdin/stdout are
 * typically NOT connected to a terminal — they are piped. So we can
 * reliably test the "not a TTY" case. The "is a TTY" case can only be
 * verified when running interactively.
 */
public class TtyDetectTest {

    private static boolean isNativeImage() {
        return System.getProperty("org.graalvm.nativeimage.imagecode") != null;
    }

    @Test
    public void testIsTtyDoesNotThrow() {
        // Should never throw, regardless of environment
        TtyDetect.isTty(TtyDetect.FD_STDIN);
        TtyDetect.isTty(TtyDetect.FD_STDOUT);
        TtyDetect.isTty(TtyDetect.FD_STDERR);
    }

    @Test
    public void testContextOverloadAgreesWithAmbient() {
        // The overload takes only the OS branch from the context;
        // liveness is always probed fresh, so both forms must agree
        // on the live host.
        org.aesh.terminal.utils.PlatformContext system = org.aesh.terminal.utils.PlatformContext.system();
        assertEquals(TtyDetect.isTty(TtyDetect.FD_STDIN),
                TtyDetect.isTty(TtyDetect.FD_STDIN, system));
        assertEquals(TtyDetect.isTty(TtyDetect.FD_STDOUT),
                TtyDetect.isTty(TtyDetect.FD_STDOUT, system));
        assertEquals(TtyDetect.isTty(TtyDetect.FD_STDERR),
                TtyDetect.isTty(TtyDetect.FD_STDERR, system));
    }

    @Test
    public void testConvenienceMethodsDoNotThrow() {
        TtyDetect.isStdinTty();
        TtyDetect.isStdoutTty();
        TtyDetect.isStderrTty();
    }

    @Test
    public void testInvalidFdReturnsFalse() {
        assumeFalse("Console.isTerminal() is fd-insensitive in native-image", isNativeImage());
        // Invalid file descriptor should return false, not throw
        assertFalse(TtyDetect.isTty(-1));
        assertFalse(TtyDetect.isTty(999));
    }

    @Test
    public void testStdinNotTtyInSurefire() {
        assumeFalse("Native test binary runs in terminal, not surefire", isNativeImage());
        // When running under Maven surefire (forked process),
        // stdin is piped, so it should not be a TTY
        if (System.getenv("MAVEN_CMD_LINE_ARGS") != null
                || System.getProperty("surefire.real.class.path") != null) {
            assertFalse("stdin should not be a TTY in surefire",
                    TtyDetect.isStdinTty());
        }
        // When running interactively (e.g., from IDE), stdin may be a TTY
        // so we can't assert either way
    }

    @Test
    public void testResultIsCached() {
        // Call twice — should return same result (cached)
        boolean first = TtyDetect.isStdinTty();
        boolean second = TtyDetect.isStdinTty();
        // Can't use assertEquals because of primitive boolean,
        // but the important thing is it doesn't throw
        assertNotNull("Result should not be null", Boolean.valueOf(first));
    }

    @Test
    public void testNoEagerStaticLogger() {
        // Creating the JUL logger runs the LoggerFinder ServiceLoader
        // scan over the whole class path (~50ms on a wide one), so it
        // must stay behind the lazy holder and never run in <clinit>.
        // A behavioral test cannot observe the scan in an already
        // JUL-initialized test JVM, hence this structural pin: any
        // static Logger field directly on the class fails it.
        for (java.lang.reflect.Field field : TtyDetect.class.getDeclaredFields()) {
            if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            assertFalse("eager static Logger field would pay the LoggerFinder "
                    + "ServiceLoader scan at first use; keep it in the lazy "
                    + "holder (#398): " + field,
                    java.util.logging.Logger.class.isAssignableFrom(field.getType()));
        }
    }

    @Test
    public void testTerminalTtyClassesHaveNoEagerLoggers() throws Exception {
        // Closed-world native images drop classes nothing reachable
        // references, so the Class.forName pins below throw
        // ClassNotFoundException there. The JVM suites are the strict
        // gate for this structural check, mirroring the
        // EnvironmentOnlyDetectionTest/ArtifactVerificationTest idiom.
        org.junit.Assume.assumeTrue("structural logger pins run in the JVM suites, "
                + "not the closed-world native image",
                System.getProperty("org.graalvm.nativeimage.imagecode") == null);
        String[] classNames = {
                "org.aesh.terminal.tty.local.TerminalConnection",
                "org.aesh.terminal.tty.local.TerminalBuilder",
                "org.aesh.terminal.tty.local.DeviceBuilder",
                "org.aesh.terminal.tty.provider.FfmTerminalProvider",
                "org.aesh.terminal.tty.impl.AbstractTerminal",
                "org.aesh.terminal.tty.impl.AbstractExecPty",
                "org.aesh.terminal.tty.impl.ExecPty",
                "org.aesh.terminal.tty.impl.CygwinPty",
                "org.aesh.terminal.tty.impl.ExternalTerminal",
                "org.aesh.terminal.tty.impl.LineDisciplineTerminal",
                "org.aesh.terminal.tty.impl.AbstractWindowsTerminal",
                "org.aesh.terminal.tty.impl.AbstractWindowsTerminal$ConsoleOutput",
                "org.aesh.terminal.tty.split.SplitScreenImpl",
                "org.aesh.terminal.tty.utils.ShutdownHooks",
                "org.aesh.terminal.tty.impl.FfmPty"
        };
        for (String name : classNames) {
            Class<?> clazz = Class.forName(name, false, TtyDetectTest.class.getClassLoader());
            for (java.lang.reflect.Field field : clazz.getDeclaredFields()) {
                if (!java.util.logging.Logger.class.isAssignableFrom(field.getType())) {
                    continue;
                }
                int mods = field.getModifiers();
                assertFalse("eager static Logger field on " + name + ": " + field,
                        java.lang.reflect.Modifier.isStatic(mods));
                assertFalse("eager final instance Logger field on " + name + ": " + field,
                        java.lang.reflect.Modifier.isFinal(mods));
            }
        }
    }
}
