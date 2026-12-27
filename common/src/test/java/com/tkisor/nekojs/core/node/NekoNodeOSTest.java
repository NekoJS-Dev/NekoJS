package com.tkisor.nekojs.core.node;

import com.sun.management.OperatingSystemMXBean;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NekoNodeOSTest {

    @Test
    void reportsSystemMemoryArchitectureAndKernelInformation() throws IOException {
        NekoNodeOS os = new NekoNodeOS();
        if (ManagementFactory.getOperatingSystemMXBean() instanceof OperatingSystemMXBean bean) {
            assertEquals(bean.getTotalMemorySize(), os.totalmem());
            long free = os.freemem();
            assertTrue(free >= 0 && free <= os.totalmem());
        }
        if ("amd64".equals(System.getProperty("os.arch"))) assertEquals("x64", os.arch());
        assertEquals(System.getProperty("os.version"), os.release());
        boolean linux = "Linux".equals(System.getProperty("os.name"));
        if (linux && Files.isReadable(Path.of("/proc/uptime"))) {
            double observed = os.uptime();
            double expected = Double.parseDouble(Files.readString(Path.of("/proc/uptime")).split(" ", 2)[0]);
            assertEquals(expected, observed, 5.0);
        }
        Path version = Path.of("/proc/sys/kernel/version");
        if (linux && Files.isReadable(version)) {
            assertEquals(Files.readString(version).strip(), os.version());
        } else {
            assertTrue(os.version().contains(System.getProperty("os.name")));
        }
    }

    @Test
    void ipVersionDetectsIpv6ByColon() {
        assertEquals("IPv6", NekoNodeOS.ipVersion("::1"));
        assertEquals("IPv6", NekoNodeOS.ipVersion("fe80::1%lo0"));
        assertEquals("IPv4", NekoNodeOS.ipVersion("127.0.0.1"));
        assertEquals("IPv4", NekoNodeOS.ipVersion("192.168.1.1"));
    }

    @Test
    void networkInterfacesExposeAddressAndMatchingFamilyForEveryEntry() {
        NekoNodeOS os = new NekoNodeOS();
        Map<String, List<NekoNodeOS.NetworkAddress>> interfaces = os.networkInterfaces();

        assertFalse(interfaces.isEmpty(), "test environment should expose at least one network interface");
        for (Map.Entry<String, List<NekoNodeOS.NetworkAddress>> entry : interfaces.entrySet()) {
            for (NekoNodeOS.NetworkAddress address : entry.getValue()) {
                assertFalse(address.address().isBlank(), "address must be non-blank on " + entry.getKey());
                assertEquals(NekoNodeOS.ipVersion(address.address()), address.family(),
                        "family must match ipVersion for " + address.address() + " on " + entry.getKey());
            }
        }
    }
}
