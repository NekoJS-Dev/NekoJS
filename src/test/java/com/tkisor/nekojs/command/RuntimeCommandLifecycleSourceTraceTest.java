package com.tkisor.nekojs.command;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeCommandLifecycleSourceTraceTest {

    private static Path repoRoot() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve("stonecutter.gradle.kts"))
                    && Files.isDirectory(dir.resolve("src"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("cannot locate repo root from " + Path.of("").toAbsolutePath());
    }

    private static String read(Path path) {
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + path, e);
        }
    }

    @Test
    void loaderCommandTreesKeepGamemasterPermissionAndUseRootLifecycleEntries() {
        Path root = repoRoot();
        List<Path> commandFiles = List.of(
                root.resolve("src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java"),
                root.resolve("versions/1.21.1/src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java"),
                root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricNekoJSCommands.java"));

        String modernNeoForge = read(commandFiles.get(0));
        String legacyNeoForge = read(commandFiles.get(1));
        String fabric = read(commandFiles.get(2));
        assertTrue(modernNeoForge.contains("Commands.LEVEL_GAMEMASTERS.check(source.permissions())"));
        assertTrue(legacyNeoForge.contains("source.hasPermission(2)"));
        assertTrue(fabric.contains("Commands.LEVEL_GAMEMASTERS.check(source.permissions())"));
        assertTrue(modernNeoForge.contains("new ShowErrorListPacket"));
        assertTrue(fabric.contains("NekoErrorUIHelper.getErrorComponent"));
        assertTrue(fabric.contains("new ShowErrorListPacket"),
                "Fabric must send ShowErrorListPacket to open and refresh the error dashboard");

        for (Path path : commandFiles) {
            String source = read(path);
            assertFalse(source.contains("root.scriptManager"), path + " must not bypass NekoRuntimeRoot");
            assertFalse(source.contains("createScriptManager(ScriptType.TEST)"),
                    path + " must not create TEST managers from a command");
            assertTrue(source.contains("root.reload(type)"), path + " must use the root reload result");
            assertTrue(source.contains("root.reloadFile(type"), path + " must use root single-file reload");
            assertTrue(source.contains("root.runTests()"), path + " must use root TEST results");
            assertTrue(source.contains("RuntimeCommandResultFormatter"),
                    path + " must share lifecycle result formatting");
        }
    }

    @Test
    void fabricKeepsLazyRootAndClientThreadBoundaries() {
        Path root = repoRoot();
        String commands = read(root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricNekoJSCommands.java"));
        String entry = read(root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/NekoJSFabricMod.java"));
        String clientExecutor = read(root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricClientReloadExecutor.java"));

        assertTrue(commands.contains("registerCallback(Supplier<NekoRuntimeRoot> rootProvider)"));
        assertTrue(commands.contains("register(dispatcher, rootProvider)"));
        int callbackStart = commands.indexOf("public static void registerCallback");
        int registerStart = commands.indexOf("private static void register(");
        assertFalse(commands.substring(callbackStart, registerStart).contains("rootProvider.get()"),
                "callback registration must preserve the lazy root provider");
        assertTrue(commands.contains("rootProvider.get()"), "leaf executors resolve the current root");
        assertFalse(commands.contains("NekoJSFabricMod.runtimeRootOrNull()"));
        assertTrue(entry.contains("FabricNekoJSCommands.registerCallback(NekoJSFabricMod::runtimeRootOrNull)"));
        assertFalse(commands.contains("net.minecraft.client.Minecraft"));
        assertTrue(commands.contains("FabricClientReloadExecutor.execute"));
        assertTrue(clientExecutor.contains("net.minecraft.client.Minecraft.getInstance().execute(task)"));

        String runtimeRoot = read(root.resolve("common/src/main/java/com/tkisor/nekojs/core/lifecycle/NekoRuntimeRoot.java"));
        assertTrue(runtimeRoot.contains("if (manager.isActiveFailed())"),
                "single-file reload must not recover an isolated active runtime");
        assertTrue(runtimeRoot.contains("ReloadResult.failure(type, manager.generationId(), ReloadPhase.PREPARATION"),
                "isolated single-file reload must return a stable lifecycle failure result");
        for (Path path : List.of(root.resolve("src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java"),
                root.resolve("versions/1.21.1/src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java"),
                root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricNekoJSCommands.java"))) {
            assertTrue(read(path).contains("source.getServer() == null"),
                    path + " must reject lifecycle commands without a server command source");
        }
    }

    @Test
    void startupCommandsAreRejectedAndPostCommitFailuresKeepCommitEvidence() {
        Path root = repoRoot();
        Path fabricCommands = root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricNekoJSCommands.java");
        for (Path path : List.of(root.resolve("src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java"),
                root.resolve("versions/1.21.1/src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java"),
                fabricCommands)) {
            String source = read(path);
            assertTrue(source.contains("if (type == ScriptType.STARTUP)"),
                    path + " must refuse STARTUP reload outside its initialization owner");
            assertTrue(source.contains("restart the game/loader"),
                    path + " must tell the operator why STARTUP reload was rejected");
            int reloadCommit = source.indexOf("root.reload(type)");
            assertTrue(reloadCommit >= 0, path + " must reload through the runtime root");
            if (path.equals(fabricCommands)) {
                int replayFailure = source.indexOf(
                        "if (result.success() && type == ScriptType.SERVER && !replay.succeeded())", reloadCommit);
                int replayReport = source.indexOf(
                        "return reportPostReloadFailure(source, root, result, \"recipe replay\", null);", replayFailure);
                assertTrue(replayFailure > reloadCommit && replayReport > replayFailure,
                        path + " must report a failed recipe replay with the committed SERVER result");
            } else {
                int postFailureCatch = source.indexOf("catch (Exception postReloadFailure)", reloadCommit);
                int catchReport = source.indexOf(
                        "return reportPostReloadFailure(source, root, reloadResult,", postFailureCatch);
                assertTrue(postFailureCatch > reloadCommit && catchReport > postFailureCatch,
                        path + " must catch recipe or pack exceptions and report the committed reload result");
            }
            int postFailureReporter = source.indexOf("private static int reportPostReloadFailure");
            int committedResult = source.indexOf("reportReloadResult(source, root, result)", postFailureReporter);
            int followUpFailure = source.indexOf("RuntimeCommandResultFormatter.postReloadFailure(", postFailureReporter);
            assertTrue(postFailureReporter >= 0 && committedResult > postFailureReporter && followUpFailure > committedResult,
                    path + " must report the committed reload result before its follow-up failure");
            assertTrue(source.contains("STARTUP scripts cannot be reloaded from a runtime command"),
                    path + " must explicitly refuse command-thread STARTUP reload");
        }

        String formatter = read(root.resolve(
                "common/src/main/java/com/tkisor/nekojs/core/lifecycle/RuntimeCommandResultFormatter.java"));
        assertTrue(formatter.contains("public static String postReloadFailure"));
        assertTrue(formatter.contains("reload committed (generation="));
    }

    /**
     * The same command tree rules mirrored across all three command twins: the trust address
     * argument must use AddressArgument (an unquoted host:port parses), and the bare /nekojs root
     * must run a usage fallback. The source trace also covers the fabric twin, whose tree cannot be
     * built in a null-fixture register test.
     */
    @Test
    void commandTwinsShareTrustAddressArgumentAndBareRootUsage() {
        Path root = repoRoot();
        for (Path path : List.of(root.resolve("src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java"),
                root.resolve("versions/1.21.1/src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java"),
                root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricNekoJSCommands.java"))) {
            String source = read(path);
            assertTrue(source.contains("AddressArgument.address()"),
                    path + " must accept unquoted host:port trust addresses (F1)");
            assertFalse(source.contains("argument(\"address\", StringArgumentType.string())"),
                    path + " must not parse the trust address as a word-only string (F1)");
            assertTrue(source.contains("sendRootUsage(context.getSource(), dispatcher)"),
                    path + " must execute a usage fallback on the bare root literal (F3)");
            assertTrue(source.contains("nekojs.command.usage"),
                    path + " must render the usage fallback through the lang key (F3)");
        }

        String argument = read(root.resolve("src/main/java/com/tkisor/nekojs/command/AddressArgument.java"));
        assertTrue(argument.contains("implements ArgumentType<String>"),
                "the shared AddressArgument must stay brigadier-only so every node compiles it");
    }

    @Test
    void fabricClientBrowseRootDoesNotShadowServerCommands() {
        Path root = repoRoot();
        String client = read(root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/NekoJSFabricClient.java"));

        assertTrue(client.contains("ClientCommands.literal(\"nekojs-browse\")"));
        assertFalse(client.contains("ClientCommands.literal(\"nekojs\")"),
                "client-only commands must not claim the server command root");
    }
}
