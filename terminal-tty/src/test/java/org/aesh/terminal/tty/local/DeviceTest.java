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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

import org.aesh.terminal.Device;
import org.aesh.terminal.Device.TerminalType;
import org.aesh.terminal.detect.ImageProtocol;
import org.aesh.terminal.tty.Capability;
import org.aesh.terminal.utils.ColorDepth;
import org.aesh.terminal.utils.TerminalEnvironment;
import org.junit.Test;

/**
 * Tests for Device and DeviceBuilder functionality.
 * Tests that require readline dependencies are in the readline module.
 *
 * @author <a href="mailto:spederse@redhat.com">Ståle W. Pedersen</a>
 */
public class DeviceTest {

    @Test
    public void testAnsiCapabilities() {
        Device device = DeviceBuilder.builder().name("ansi").build();

        assertNotNull(device.getStringCapability(Capability.enter_alt_charset_mode));

        assertTrue(device.getBooleanCapability(Capability.auto_right_margin));
        assertFalse(device.getBooleanCapability(Capability.auto_left_margin));

        assertEquals(8, device.getNumericCapability(Capability.max_colors).intValue());
        assertEquals(24, device.getNumericCapability(Capability.lines).intValue());

        // Text form varies by source: the bundled fallback records ^M
        // while an installed database entry records \r. Both expand to
        // carriage return, which the puts check below pins byte-exact.
        assertNotNull(device.getStringCapability(Capability.carriage_return));

        ArrayList<int[]> out = new ArrayList<>();
        Consumer<int[]> capabilityConsumer = out::add;
        device.puts(capabilityConsumer, Capability.carriage_return);
        assertArrayEquals(new int[] { 13 }, out.get(0));

        //home
        assertArrayEquals(new int[] { 27, 91, 72 }, device.getStringCapabilityAsInts(Capability.key_home));
    }

    @Test
    public void testWindowsCapabilities() {
        Device device = DeviceBuilder.builder().name("windows").build();
        assertTrue(device.getBooleanCapability(Capability.move_standout_mode));
        assertEquals(8, device.getNumericCapability(Capability.max_colors).intValue());
        assertEquals(64, device.getNumericCapability(Capability.max_pairs).intValue());

        assertArrayEquals(new int[] { 10 }, device.getStringCapabilityAsInts(Capability.scroll_forward));
    }

    @Test
    public void testWindowsAlternateScreen() {
        Device device = DeviceBuilder.builder().name("windows").build();
        String enterCap = device.getStringCapability(Capability.enter_ca_mode);
        assertNotNull(enterCap);
        String exitCap = device.getStringCapability(Capability.exit_ca_mode);
        assertNotNull(exitCap);
        // Translate the device capabilities like ANSI does
        ArrayList<int[]> out = new ArrayList<>();
        Consumer<int[]> capabilityConsumer = out::add;
        device.puts(capabilityConsumer, Capability.enter_ca_mode);
        // Also check the out variable against a hardcoded value \u001B[?1049h
        assertArrayEquals(new int[] { 27, 91, 63, 49, 48, 52, 57, 104 }, out.get(0));
        device.puts(capabilityConsumer, Capability.exit_ca_mode);
        // And \u001B[?1049l for the return to main buffer
        assertArrayEquals(new int[] { 27, 91, 63, 49, 48, 52, 57, 108 }, out.get(1));
    }

    @Test
    public void testXTermCapabilities() {
        Device device = DeviceBuilder.builder().name("xterm-256color").build();
        String deviceCap = device.getStringCapability(Capability.enter_ca_mode);
        assertNotNull(deviceCap);
        // Translate the device capability like ANSI does
        ArrayList<int[]> out = new ArrayList<>();
        Consumer<int[]> capabilityConsumer = out::add;
        device.puts(capabilityConsumer, Capability.enter_ca_mode);
        // Also check the out variable against a hardcoded value \u001B[?1049h
        assertArrayEquals(new int[] { 27, 91, 63, 49, 48, 52, 57, 104 }, out.get(0));
    }

    @Test
    public void testScreen256Capabilities() {
        Device device = DeviceBuilder.builder().name("screen-256color").build();
        String deviceCap = device.getStringCapability(Capability.enter_ca_mode);
        assertNotNull(deviceCap);
        // Translate the device capability like ANSI does
        ArrayList<int[]> out = new ArrayList<>();
        Consumer<int[]> capabilityConsumer = out::add;
        device.puts(capabilityConsumer, Capability.enter_ca_mode);
        // Also check the out variable against a hardcoded value \u001B[?1049h
        assertArrayEquals(new int[] { 27, 91, 63, 49, 48, 52, 57, 104 }, out.get(0));
    }

    @Test
    public void testMovementCapabilities() {
        Device device = DeviceBuilder.builder().name("xterm-256color").build();

        String cup = device.getStringCapability(Capability.cursor_address);
        assertNotNull(cup);

        ArrayList<int[]> out = new ArrayList<>();

        Consumer<int[]> capabilityConsumer = out::add;
        device.puts(capabilityConsumer, Capability.cursor_address, 10, 20);

        // ESC [ 11 ; 21 H (parameters are 1-based, %i increments them)
        assertArrayEquals(new int[] { 27, 91, 49, 49, 59, 50, 49, 72 }, out.get(0));
    }

    private static TerminalEnvironment environment(String... pairs) {
        Map<String, String> env = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            env.put(pairs[i], pairs[i + 1]);
        }
        return new TerminalEnvironment(env);
    }

    @Test
    public void testTypedDevicesDoNotBorrowLocalHostFacts() {
        Device linux = DeviceBuilder.builder().name("linux").build();
        Device kitty = DeviceBuilder.builder().name("kitty").build();
        assertEquals(TerminalType.LINUX_CONSOLE, linux.detectTerminalType());
        assertFalse(linux.supportsOscQueries());
        assertFalse(linux.supportsSynchronizedOutput());
        assertEquals(ImageProtocol.NONE, linux.getImageProtocol());
        assertEquals(TerminalType.KITTY, kitty.detectTerminalType());
        assertTrue(kitty.supportsThemeQuery());
        assertTrue(kitty.supportsSynchronizedOutput());
        assertEquals(ImageProtocol.KITTY, kitty.getImageProtocol());
    }

    @Test
    public void testWindowsTerminalHostIsSeparateFromGitBashTerminfo() {
        TerminalEnvironment env = environment("WT_SESSION", "fixture-session", "MSYSTEM", "MINGW64",
                "TERM", "xterm-256color");
        Device device = DeviceBuilder.builder().name("xterm-256color").environment(env).build();
        assertEquals("xterm-256color", device.type());
        assertEquals(TerminalType.WINDOWS_TERMINAL, device.detectTerminalType());
        assertEquals(Integer.valueOf(256), device.getNumericCapability(Capability.max_colors));
        assertEquals(ColorDepth.TRUE_COLOR, device.getColorDepth());
        assertTrue(device.supportsOscQueries());
        assertTrue(device.supportsShellIntegration());
        assertFalse(device.isMultiplexer());
        assertEquals(ImageProtocol.SIXEL, device.getImageProtocol());
    }

    @Test
    public void testNativeWindowsDeviceUsesCapturedHostWithoutChangingTerminfo() {
        Device device = DeviceBuilder.builder().name("windows")
                .environment(environment("WT_SESSION", "fixture-session")).build();
        assertEquals("windows", device.type());
        assertEquals(Integer.valueOf(8), device.getNumericCapability(Capability.max_colors));
        assertEquals(TerminalType.WINDOWS_TERMINAL, device.detectTerminalType());
        assertEquals(ColorDepth.TRUE_COLOR, device.getColorDepth());
        assertTrue(device.supportsHyperlinks());
        assertFalse(device.supportsOscCode(Device.OscCode.CLIPBOARD));
    }

    @Test
    public void testCapturedIdeHostOverridesLauncherMarkers() {
        Device device = DeviceBuilder.builder().name("windows")
                .environment(environment("TERM_PROGRAM", "vscode", "WT_SESSION", "launcher-session")).build();
        assertEquals(TerminalType.VSCODE, device.detectTerminalType());
        assertTrue(device.supportsOscCode(Device.OscCode.CLIPBOARD));
        assertFalse(device.supportsThemeQuery());
    }

    @Test
    public void testCapturedMultiplexerPermissionsStayDeviceLocal() {
        Device blocked = DeviceBuilder.builder().name("screen-256color")
                .environment(environment("TERM_PROGRAM", "kitty", "TMUX", "fixture")).build();
        Device allowed = DeviceBuilder.builder().name("screen-256color")
                .environment(environment("TERM_PROGRAM", "kitty", "TMUX", "fixture", "TMUX_PASSTHROUGH", "1")).build();
        assertTrue(blocked.isMultiplexer());
        assertFalse(blocked.isTmuxPassthroughEnabled());
        assertFalse(blocked.supportsOscQueries());
        assertEquals(ImageProtocol.NONE, blocked.getImageProtocol());
        assertTrue(allowed.isTmuxPassthroughEnabled());
        assertTrue(allowed.supportsOscQueries());
        assertFalse(DeviceBuilder.builder().name("kitty").build().isMultiplexer());
    }

    @Test
    public void testBuiltDevicesHaveIsolatedCapabilityMaps() {
        TerminalDevice first = DeviceBuilder.builder().name("xterm-256color").build();
        TerminalDevice second = DeviceBuilder.builder().name("xterm-256color").build();
        first.addCapability(Capability.max_colors, 16);
        assertEquals(Integer.valueOf(16), first.getNumericCapability(Capability.max_colors));
        assertEquals(Integer.valueOf(256), second.getNumericCapability(Capability.max_colors));
    }
}
