//? if neoforge {
package com.tkisor.nekojs.client;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.platform.compat.McClientCompat;
import net.neoforged.fml.loading.FMLPaths;

import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

public class NekoHostIdentifier {

    private static final Path HOST_CODE_FILE = FMLPaths.GAMEDIR.get().resolve("nekojs_host_code.dat");

    /**
     * Builds a hardware fingerprint and turns it into a SHA-256 host code.
     */
    public static String generateHostCode() {
        StringBuilder hwInfo = new StringBuilder();

        hwInfo.append(System.getProperty("os.name")).append(" | ");

        String cpuId = System.getenv("PROCESSOR_IDENTIFIER");
        if (cpuId == null) {
            cpuId = System.getProperty("os.arch") + " - " + Runtime.getRuntime().availableProcessors() + " Cores";
        }
        hwInfo.append(cpuId).append(" | ");

        try {
            OperatingSystemMXBean osBean = ManagementFactory.getOperatingSystemMXBean();
            if (osBean instanceof com.sun.management.OperatingSystemMXBean sunOsBean) {
                long ramMb = sunOsBean.getTotalMemorySize() / (1024 * 1024);
                hwInfo.append(ramMb).append("MB RAM | ");
            } else {
                hwInfo.append(Runtime.getRuntime().maxMemory() / (1024 * 1024)).append("MB JVM | ");
            }
        } catch (Exception e) {
            hwInfo.append("UnknownRAM | ");
        }

        try {
            hwInfo.append(McClientCompat.get().renderBackendDescription()).append(" | ");
        } catch (Exception e) {
            hwInfo.append("UnknownGPU | ");
        }

        return sha256(hwInfo.toString());
    }

    /**
     * Hashes the input with SHA-256 and returns the lowercase hex digest.
     */
    private static String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            NekoJS.LOGGER.debug("SHA-256 generation failed", e);
            // Fallback when SHA-256 itself is unavailable
            return String.valueOf(input.hashCode());
        }
    }

    /**
     * Checks whether this machine has already accepted the warning.
     */
    public static boolean isHostAcknowledged() {
        return isHostAcknowledged(generateHostCode());
    }

    /**
     * Checks whether the given host code matches the saved acknowledgement on disk.
     */
    public static boolean isHostAcknowledged(String hostCode) {
        try {
            if (Files.exists(HOST_CODE_FILE)) {
                String savedCode = Files.readString(HOST_CODE_FILE).trim();
                return savedCode.equals(hostCode);
            }
        } catch (Exception e) {
            NekoJS.LOGGER.debug("Failed to read host code file", e);
        }
        return false;
    }

    /**
     * Saves the host code of this machine.
     */
    public static void saveHostCode() {
        saveHostCode(generateHostCode());
    }

    /**
     * Saves the given host code to disk.
     */
    public static void saveHostCode(String hostCode) {
        try {
            Files.writeString(HOST_CODE_FILE, hostCode);
            NekoJS.LOGGER.debug("Host code saved to: {}", HOST_CODE_FILE.toAbsolutePath());
        } catch (Exception e) {
            NekoJS.LOGGER.debug("Failed to save host code file", e);
        }
    }
}
//?}
