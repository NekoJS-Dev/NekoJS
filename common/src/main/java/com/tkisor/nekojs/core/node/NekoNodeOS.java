package com.tkisor.nekojs.core.node;

import com.sun.management.OperatingSystemMXBean;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/// Host bridge backing the Node.js `os` built-in module.
public final class NekoNodeOS {
    public String arch() {
        return switch (System.getProperty("os.arch", "unknown").toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64" -> "x64";
            case "x86", "i386", "i486", "i586", "i686" -> "ia32";
            case "aarch64" -> "arm64";
            case "ppc64le" -> "ppc64";
            default -> System.getProperty("os.arch", "unknown");
        };
    }

    static String currentPlatform() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac") || os.contains("darwin")) return "darwin";
        if (os.contains("win")) return "win32";
        return "linux";
    }

    public String platform() {
        return currentPlatform();
    }

    public List<CpuInfo> cpus() {
        int processors = Runtime.getRuntime().availableProcessors();
        String model = System.getProperty("os.arch", "unknown");
        List<CpuInfo> list = new ArrayList<>();
        for (int i = 0; i < processors; i++) {
            long speed = 0;
            try {
                var osBean = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
                speed = osBean.getProcessCpuLoad() > 0 ? 1000 : 2000; // Placeholder, not a measured clock speed.
            } catch (Exception ignored) {} // Leave speed at zero if the load query fails.
            var times = new CpuTimes(0, 0, 0, 0);
            list.add(new CpuInfo(model, speed, times));
        }
        return list;
    }

    public long freemem() {
        return ManagementFactory.getOperatingSystemMXBean() instanceof OperatingSystemMXBean os
                ? os.getFreeMemorySize() : -1L;
    }

    public long totalmem() {
        return ManagementFactory.getOperatingSystemMXBean() instanceof OperatingSystemMXBean os
                ? os.getTotalMemorySize() : -1L;
    }

    public String homedir() {
        return System.getProperty("user.home", ".");
    }

    public String hostname() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "localhost";
        }
    }

    public String tmpdir() {
        return System.getProperty("java.io.tmpdir", "/tmp");
    }

    public double uptime() {
        if (isLinux()) {
            try {
                String uptime = Files.readString(Path.of("/proc/uptime")).strip();
                return Double.parseDouble(uptime.split(" ", 2)[0]);
            } catch (IOException | SecurityException | NumberFormatException ignored) {
                // A container may not expose procfs.
            }
        }
        // HotSpot uses a system monotonic clock on Windows, macOS and Linux. Its estimate
        // can exclude suspend time. Other JVMs may choose a process-relative origin.
        String vm = System.getProperty("java.vm.name", "");
        if (vm.contains("HotSpot") || vm.contains("OpenJDK")) {
            long nanos = System.nanoTime();
            if (nanos >= 0) return nanos / 1_000_000_000.0;
        }
        return -1;
    }

    public String release() {
        return System.getProperty("os.version", "unknown");
    }

    public String version() {
        if (isLinux()) {
            try {
                String version = Files.readString(Path.of("/proc/sys/kernel/version")).strip();
                if (!version.isEmpty()) return version;
            } catch (IOException | SecurityException ignored) {
                // Use the OS description if the kernel build information is unavailable.
            }
        }
        return System.getProperty("os.name", "unknown") + " " + release();
    }

    private static boolean isLinux() {
        return "Linux".equalsIgnoreCase(System.getProperty("os.name", ""));
    }

    public UserInfo userInfo() {
        return new UserInfo(
                System.getProperty("user.name", "unknown"),
                homedir(),
                System.getProperty("user.name", "unknown")
        );
    }

    static String ipVersion(String hostAddress) {
        return hostAddress != null && hostAddress.contains(":") ? "IPv6" : "IPv4";
    }

    public Map<String, List<NetworkAddress>> networkInterfaces() {
        Map<String, List<NetworkAddress>> result = new LinkedHashMap<>();
        try {
            var interfaces = NetworkInterface.getNetworkInterfaces();
            if (interfaces != null) {
                while (interfaces.hasMoreElements()) {
                var ni = interfaces.nextElement();
                List<NetworkAddress> addresses = new ArrayList<>();
                var inetAddresses = ni.getInetAddresses();
                while (inetAddresses.hasMoreElements()) {
                    var addr = inetAddresses.nextElement();
                    String hostAddress = addr.getHostAddress();
                    addresses.add(new NetworkAddress(hostAddress, ipVersion(hostAddress)));
                }
                if (!addresses.isEmpty()) {
                    result.put(ni.getName(), addresses);
                }
                }
            }
        } catch (SocketException ignored) {}
        return result;
    }

    public String endianness() {
        return "LE";
    }

    public double loadavg1() { return -1; }
    public double loadavg5() { return -1; }
    public double loadavg15() { return -1; }

    /** Logical CPU core description returned by {@code os.cpus()}. */
    public record CpuInfo(String model, long speed, CpuTimes times) {}
    /** CPU time breakdown in milliseconds for a single core. */
    public record CpuTimes(long user, long nice, long sys, long idle) {}
    /** Current user account details returned by {@code os.userInfo()}. */
    public record UserInfo(String username, String homedir, String shell) {}
    /// Network interface address entry returned by `os.networkInterfaces()`.
    public record NetworkAddress(String address, String family) {}
}
