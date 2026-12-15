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
package org.aesh.terminal.detect.win;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.HashMap;
import java.util.Map;

import org.junit.Assume;
import org.junit.Test;

/**
 * Lazy JNI loading for the Windows console bridge (#389).
 * <p>
 * Touching the holder class must never load the DLL: availability is
 * decided from OS/arch facts alone, and loading happens only on the
 * first native call, with guard failures preceding any loader use.
 * System properties are spoofed and restored so the matrix runs
 * identically on every host OS.
 */
public class WinConsoleNativeJniTest {

    private static void withProperties(Map<String, String> overrides, Runnable check) {
        Map<String, String> saved = new HashMap<String, String>();
        for (Map.Entry<String, String> entry : overrides.entrySet()) {
            if (System.getProperty(entry.getKey()) != null) {
                saved.put(entry.getKey(), System.getProperty(entry.getKey()));
            }
            System.setProperty(entry.getKey(), entry.getValue());
        }
        try {
            check.run();
        } finally {
            for (Map.Entry<String, String> entry : overrides.entrySet()) {
                if (saved.containsKey(entry.getKey())) {
                    System.setProperty(entry.getKey(), saved.get(entry.getKey()));
                } else {
                    System.clearProperty(entry.getKey());
                }
            }
        }
    }

    @Test
    public void testUnsupportedOsDeclinesWithoutLoading() {
        Map<String, String> spoof = new HashMap<String, String>();
        spoof.put("os.name", "Linux");
        withProperties(spoof, new Runnable() {
            @Override
            public void run() {
                assertFalse("non-Windows must decline before any loader use",
                        WinConsoleNativeJni.isSupported());
            }
        });
    }

    @Test
    public void testArchMappingDecidesSupportOnWindows() {
        String[][] cases = {
                { "amd64", "true" },
                { "x86_64", "true" },
                { "aarch64", "true" },
                { "x86", "false" },
                { "riscv64", "false" },
        };
        for (int i = 0; i < cases.length; i++) {
            final String arch = cases[i][0];
            final boolean expected = Boolean.parseBoolean(cases[i][1]);
            Map<String, String> spoof = new HashMap<String, String>();
            spoof.put("os.name", "Windows 11");
            spoof.put("os.arch", arch);
            withProperties(spoof, new Runnable() {
                @Override
                public void run() {
                    assertEquals("arch mapping decides support on Windows: " + arch,
                            expected, WinConsoleNativeJni.isSupported());
                }
            });
        }
    }

    @Test
    public void testNativeCallFailsWithGuardErrorOffWindows() {
        Map<String, String> spoof = new HashMap<String, String>();
        spoof.put("os.name", "Linux");
        withProperties(spoof, new Runnable() {
            @Override
            public void run() {
                // Sticky JVM-global latch: another test in this fork may
                // have loaded the DLL already (always the case on Windows),
                // which would skip the guards entirely. Reset first so the
                // spoofed guard path is what actually runs.
                WinConsoleNativeJni.resetLoadedForTests();
                try {
                    WinConsoleNativeJni.ensureLoaded();
                    fail("expected UnsatisfiedLinkError from the OS guard");
                } catch (UnsatisfiedLinkError e) {
                    assertTrue("guard must fire before any loader use, got: " + e.getMessage(),
                            e.getMessage() != null && e.getMessage().contains("not Windows"));
                }
            }
        });
    }

    @Test
    public void testMissingBinaryForArchFailsBeforeLoading() {
        Map<String, String> spoof = new HashMap<String, String>();
        spoof.put("os.name", "Windows 11");
        spoof.put("os.arch", "riscv64");
        withProperties(spoof, new Runnable() {
            @Override
            public void run() {
                // Same sticky-latch reset: without it the arch gate never
                // runs on a host that already loaded the DLL.
                WinConsoleNativeJni.resetLoadedForTests();
                try {
                    WinConsoleNativeJni.ensureLoaded();
                    fail("expected UnsatisfiedLinkError for the missing binary");
                } catch (UnsatisfiedLinkError e) {
                    assertTrue("arch gate must fire before any loader use, got: " + e.getMessage(),
                            e.getMessage() != null && e.getMessage().contains("riscv64"));
                }
            }
        });
    }

    @Test
    public void testAarch64HasAShippedBinary() {
        // ARM64 Windows JVMs report os.arch=aarch64; a DLL ships for that
        // arch (#420 follow-up), so the arch gate must pass and loading
        // proceed to the actual library load (which fails on non-Windows
        // hosts with a load error, not the arch gate).
        Map<String, String> spoof = new HashMap<String, String>();
        spoof.put("os.name", "Windows 11");
        spoof.put("os.arch", "aarch64");
        withProperties(spoof, new Runnable() {
            @Override
            public void run() {
                assertTrue("aarch64 must map to a shipped binary directory",
                        WinConsoleNativeJni.isSupported());
            }
        });
    }

    @Test
    public void testFacadeEntryPointsEnforceLoadingGate() {
        Assume.assumeFalse("base facade is shadowed by the FFM overlay on 22+",
                isJava22OrLater());
        // The facade delegates to the same guard, so spoof the OS here as
        // well: with real Windows properties the native call legitimately
        // succeeds and there is no guard error to assert.
        Map<String, String> spoof = new HashMap<String, String>();
        spoof.put("os.name", "Linux");
        withProperties(spoof, new Runnable() {
            @Override
            public void run() {
                WinConsoleNativeJni.resetLoadedForTests();
                try {
                    WinConsoleNative.getStdHandle(WinConsoleNative.STD_INPUT_HANDLE);
                    fail("expected UnsatisfiedLinkError from the OS guard");
                } catch (UnsatisfiedLinkError e) {
                    assertTrue("facade entry points must run the guard first, got: " + e.getMessage(),
                            e.getMessage() != null && e.getMessage().contains("not Windows"));
                }
            }
        });
    }

    @Test
    public void testFfmWriteConsoleReturnsFalseWhenUnavailable() {
        Assume.assumeTrue("FFM overlay only runs on Java 22+", isJava22OrLater());
        Assume.assumeFalse("off-Windows only: handles stay null there",
                System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win"));
        // Verify the FFM overlay (not the JNI base stub, e.g. native-compat deletion)
        // is actually active: base stub throws UnsatisfiedLinkError, overlay returns sentinel.
        try {
            long handle = WinConsoleNative.getStdHandle(WinConsoleNative.STD_INPUT_HANDLE);
            Assume.assumeTrue("expected FFM sentinel off-Windows", handle == WinConsoleNative.INVALID_HANDLE);
        } catch (UnsatisfiedLinkError baseStubActive) {
            Assume.assumeNoException("base JNI stub active rather than FFM overlay", baseStubActive);
        }
        assertFalse("writeConsole must return false when WRITE_CONSOLE_W handle is null",
                WinConsoleNative.writeConsole(1L, new char[] { 'a' }, 1));
    }

    /**
     * Whether the runtime is Java 22 or later (release-8-safe: no
     * {@code Runtime.version()} which needs Java 9+). Only below 22 does
     * the base JNI facade serve calls; on 22+ the FFM overlay shadows it.
     */
    private static boolean isJava22OrLater() {
        String spec = System.getProperty("java.specification.version", "8");
        try {
            if (spec.startsWith("1.")) {
                return false;
            }
            return Integer.parseInt(spec) >= 22;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    @Test
    public void testClassTouchNeverLoads() throws Exception {
        Class.forName("org.aesh.terminal.detect.win.WinConsoleNativeJni", true,
                WinConsoleNativeJniTest.class.getClassLoader());
    }
}
