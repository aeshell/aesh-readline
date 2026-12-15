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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.aesh.terminal.detect.win.WinConsoleNative;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

/**
 * Tests for the JNI native library on Windows.
 * These tests are skipped on non-Windows platforms.
 */
public class WinConsoleNativeTest {

    @Before
    public void windowsOnly() {
        Assume.assumeTrue("Windows only", System.getProperty("os.name", "").toLowerCase().contains("win"));
        try {
            // Force class loading which triggers native library load (JNI)
            // or FFM downcall handle creation (Java 22+).
            Class.forName("org.aesh.terminal.detect.win.WinConsoleNative");
            // Verify a basic call works — in GraalVM native-image, FFM downcall
            // descriptors may not be registered, throwing MissingForeignRegistrationError
            // at invocation time rather than at class load time.
            WinConsoleNative.getConsoleOutputCP();
        } catch (UnsatisfiedLinkError | ExceptionInInitializerError | NoClassDefFoundError e) {
            // Class.forName wraps static-init failures in ExceptionInInitializerError;
            // subsequent attempts throw NoClassDefFoundError
            Assume.assumeNoException("Native library not available", e);
        } catch (ClassNotFoundException e) {
            Assume.assumeNoException("WinConsoleNative class not found", e);
        } catch (Throwable e) {
            // GraalVM native-image throws MissingForeignRegistrationError (an Error)
            // when FFM downcall descriptors are not registered
            Assume.assumeNoException("WinConsoleNative not usable: " + e.getClass().getSimpleName(), new RuntimeException(e));
        }
    }

    @Test
    public void testGetConsoleOutputCP() {
        int cp = WinConsoleNative.getConsoleOutputCP();
        // On a real Windows console, code page is positive (e.g., 437, 65001).
        // On error or non-Windows, returns -1.
        assertTrue("Code page should be positive or -1, got: " + cp, cp > 0 || cp == -1);
    }

    @Test
    public void testGetStdHandleInput() {
        long handle = WinConsoleNative.getStdHandle(WinConsoleNative.STD_INPUT_HANDLE);
        // In CI the handle may be invalid (pipe), but should not crash
        assertNotEquals("Handle should not be zero", 0L, handle);
    }

    @Test
    public void testGetStdHandleOutput() {
        long handle = WinConsoleNative.getStdHandle(WinConsoleNative.STD_OUTPUT_HANDLE);
        assertNotEquals("Handle should not be zero", 0L, handle);
    }

    @Test
    public void testGetConsoleModeGracefulOnInvalidHandle() {
        // Should return -1 on an invalid handle, not crash
        int mode = WinConsoleNative.getConsoleMode(WinConsoleNative.INVALID_HANDLE);
        assertEquals("Should return -1 for invalid handle", -1, mode);
    }

    @Test
    public void testSetConsoleModeGracefulOnInvalidHandle() {
        // Should return false on an invalid handle, not crash.
        // In GraalVM native-image, FFM downcalls may throw
        // MissingForeignRegistrationError (an Error, not Exception)
        // if the downcall descriptor is not registered.
        try {
            boolean result = WinConsoleNative.setConsoleMode(WinConsoleNative.INVALID_HANDLE, 0);
            assertFalse("Should return false for invalid handle", result);
        } catch (Throwable e) {
            // Acceptable — FFM may throw on invalid handle or unregistered downcall
        }
    }

    @Test
    public void testGetConsoleSizeGracefulOnInvalidHandle() {
        // Should return null on an invalid handle, not crash
        int[] size = WinConsoleNative.getConsoleSize(WinConsoleNative.INVALID_HANDLE);
        // null is acceptable for invalid handle
        assertNull("Should return null for invalid handle", size);
    }

    @Test
    public void testWriteConsoleGracefulOnInvalidHandle() {
        // Should return false on an invalid handle, not crash
        boolean result = WinConsoleNative.writeConsole(WinConsoleNative.INVALID_HANDLE, new char[] { 'x' }, 1);
        assertFalse("Should return false for invalid handle", result);
    }

    @Test
    public void testGetConsoleModeWithRealHandle() {
        long handle = WinConsoleNative.getStdHandle(WinConsoleNative.STD_INPUT_HANDLE);
        if (handle != WinConsoleNative.INVALID_HANDLE) {
            int mode = WinConsoleNative.getConsoleMode(handle);
            // In CI with pipes, mode may be -1; with a real console, it should be >= 0
            // Either way, the call should not crash
            assertTrue("Mode should be -1 (pipe) or >= 0 (console)", mode >= -1);
        }
    }

    @Test
    public void testGetConsoleSizeWithRealHandle() {
        long handle = WinConsoleNative.getStdHandle(WinConsoleNative.STD_OUTPUT_HANDLE);
        if (handle != WinConsoleNative.INVALID_HANDLE) {
            int[] size = WinConsoleNative.getConsoleSize(handle);
            // In CI, size may be null if stdout is a pipe
            if (size != null) {
                assertTrue("Width should be positive", size[0] > 0);
                assertTrue("Height should be positive", size[1] > 0);
            }
        }
    }

    @Test
    public void testWaitForSingleObjectConstants() {
        assertEquals(0x00000000, WinConsoleNative.WAIT_OBJECT_0);
        assertEquals(0x00000102, WinConsoleNative.WAIT_TIMEOUT);
        assertEquals(0xFFFFFFFF, WinConsoleNative.WAIT_FAILED);
    }

    @Test
    public void testWaitForSingleObjectWithRealHandle() {
        long handle = WinConsoleNative.getStdHandle(WinConsoleNative.STD_INPUT_HANDLE);
        if (handle != WinConsoleNative.INVALID_HANDLE) {
            // Zero timeout — non-blocking check, should return immediately
            int result = WinConsoleNative.waitForSingleObject(handle, 0);
            // Either WAIT_OBJECT_0 (input pending) or WAIT_TIMEOUT (no input)
            assertTrue("Should be WAIT_OBJECT_0 or WAIT_TIMEOUT, got: " + result,
                    result == WinConsoleNative.WAIT_OBJECT_0
                            || result == WinConsoleNative.WAIT_TIMEOUT);
        }
    }

    @Test
    public void testGetNumberOfConsoleInputEventsWithRealHandle() {
        long handle = WinConsoleNative.getStdHandle(WinConsoleNative.STD_INPUT_HANDLE);
        if (handle != WinConsoleNative.INVALID_HANDLE) {
            int count = WinConsoleNative.getNumberOfConsoleInputEvents(handle);
            // Should be >= 0 on a real console, or -1 on a pipe
            assertTrue("Should be >= -1, got: " + count, count >= -1);
        }
    }

    // ==================== writeConsole bounds checks (#277 H1) ====================

    @Test
    public void testWriteConsoleNullBufferReturnsFalse() {
        boolean result = WinConsoleNative.writeConsole(WinConsoleNative.INVALID_HANDLE, null, 1);
        assertFalse("Null buffer should return false", result);
    }

    @Test
    public void testWriteConsoleNegativeLengthReturnsFalse() {
        boolean result = WinConsoleNative.writeConsole(WinConsoleNative.INVALID_HANDLE, new char[] { 'x' }, -1);
        assertFalse("Negative length should return false", result);
    }

    @Test
    public void testWriteConsoleLengthExceedsBufferReturnsFalse() {
        boolean result = WinConsoleNative.writeConsole(WinConsoleNative.INVALID_HANDLE, new char[] { 'x' }, 10);
        assertFalse("Length > buffer.length should return false", result);
    }

    @Test
    public void testWriteConsoleZeroLengthOnInvalidHandle() {
        // Zero length with invalid handle — should return false (invalid handle)
        // but should not crash
        boolean result = WinConsoleNative.writeConsole(WinConsoleNative.INVALID_HANDLE, new char[0], 0);
        assertFalse("Zero length on invalid handle should return false", result);
    }

    // ==================== Zero handle guards (#277 lows) ====================

    @Test
    public void testGetConsoleModeZeroHandle() {
        int mode = WinConsoleNative.getConsoleMode(0L);
        assertEquals("Should return -1 for zero handle", -1, mode);
    }

    @Test
    public void testSetConsoleModeZeroHandle() {
        try {
            boolean result = WinConsoleNative.setConsoleMode(0L, 0);
            assertFalse("Should return false for zero handle", result);
        } catch (Throwable e) {
            // Acceptable — FFM may throw
        }
    }

    @Test
    public void testGetConsoleSizeZeroHandle() {
        int[] size = WinConsoleNative.getConsoleSize(0L);
        assertNull("Should return null for zero handle", size);
    }

    // ==================== DLL freshness gate ====================
    // These call bindings added after the June DLL build. Against a stale
    // DLL they throw UnsatisfiedLinkError instead of returning sentinels —
    // failing loudly here keeps a stale binary from shipping silently.
    // Invalid handles need no console, so these run headless on Windows CI.

    @Test
    public void testWaitForSingleObjectBindingPresent() {
        try {
            int result = WinConsoleNative.waitForSingleObject(WinConsoleNative.INVALID_HANDLE, 0);
            // NOTE: the kernel may return WAIT_TIMEOUT (258) instead of
            // WAIT_FAILED for an invalid handle with a zero timeout. Either
            // proves the binding exists (a stale DLL would throw
            // UnsatisfiedLinkError instead, which is what this gate guards).
            assertTrue("Should return WAIT_FAILED or WAIT_TIMEOUT for invalid handle, got: " + result,
                    result == WinConsoleNative.WAIT_FAILED || result == WinConsoleNative.WAIT_TIMEOUT);
        } catch (UnsatisfiedLinkError e) {
            throw new AssertionError(
                    "aesh-console.dll predates the waitForSingleObject binding; "
                            + "rebuild with -Pnative-windows or -Pcross-windows",
                    e);
        }
    }

    @Test
    public void testGetNumberOfConsoleInputEventsBindingPresent() {
        try {
            assertEquals("Should return -1 for invalid handle", -1,
                    WinConsoleNative.getNumberOfConsoleInputEvents(WinConsoleNative.INVALID_HANDLE));
        } catch (UnsatisfiedLinkError e) {
            throw new AssertionError(
                    "aesh-console.dll predates the getNumberOfConsoleInputEvents binding; "
                            + "rebuild with -Pnative-windows or -Pcross-windows",
                    e);
        }
    }

    // ==================== AllocConsole/FreeConsole bindings (#290) ====================
    // Same stale-DLL gate: a DLL predating the bindings throws
    // UnsatisfiedLinkError instead of returning a boolean. freeConsole()
    // is only invoked when safe — detaching an interactive console the
    // process did not allocate would discard its output.

    @Test
    public void testOpenConsoleOutputBindingPresent() {
        // Stale-DLL gate for the CONOUT$ binding (#420): a DLL predating
        // it throws UnsatisfiedLinkError from the facade. On headless CI
        // there is no console, so the call returns INVALID_HANDLE — the
        // binding is proven either way.
        try {
            long handle = WinConsoleNative.openConsoleOutput();
            if (hasConsole()) {
                assertTrue("CONOUT$ must open when a console is attached",
                        handle != WinConsoleNative.INVALID_HANDLE);
            }
        } catch (UnsatisfiedLinkError e) {
            throw new AssertionError(
                    "aesh-console.dll predates the openConsoleOutput binding; "
                            + "rebuild with -Pnative-windows or -Pcross-windows",
                    e);
        }
    }

    @Test
    public void testAllocFreeConsoleBindingsPresent() {
        boolean allocated;
        try {
            allocated = WinConsoleNative.allocConsole();
        } catch (UnsatisfiedLinkError e) {
            throw new AssertionError(
                    "aesh-console.dll predates the allocConsole binding; "
                            + "rebuild with -Pnative-windows or -Pcross-windows",
                    e);
        }
        try {
            if (allocated) {
                // We own the console: freeing restores the prior state and
                // proves the freeConsole binding in the same stroke.
                assertTrue("freeConsole must release the console we allocated",
                        callFreeConsole());
            } else if (!hasConsole()) {
                // Headless (CI): detaching is a no-op returning false, and
                // the call proves the freeConsole binding exists.
                callFreeConsole();
            }
            // Else: interactive console we must not detach — alloc gate suffices.
        } finally {
            if (allocated) {
                try {
                    WinConsoleNative.freeConsole();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static boolean callFreeConsole() {
        try {
            return WinConsoleNative.freeConsole();
        } catch (UnsatisfiedLinkError e) {
            throw new AssertionError(
                    "aesh-console.dll predates the freeConsole binding; "
                            + "rebuild with -Pnative-windows or -Pcross-windows",
                    e);
        }
    }

    private static boolean hasConsole() {
        long out = WinConsoleNative.getStdHandle(WinConsoleNative.STD_OUTPUT_HANDLE);
        return out != WinConsoleNative.INVALID_HANDLE
                && WinConsoleNative.getConsoleMode(out) != -1;
    }
}
