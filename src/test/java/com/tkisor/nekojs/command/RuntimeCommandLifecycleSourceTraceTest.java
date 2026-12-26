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
        Path supportFile = root.resolve("src/main/java/com/tkisor/nekojs/command/NekoJSCommandSupport.java");
        List<Path> commandFiles = List.of(
                root.resolve("src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java"),
                root.resolve("versions/1.21.1/src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java"),
                root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricNekoJSCommands.java"));

        String modernNeoForge = read(commandFiles.get(0));
        String legacyNeoForge = read(commandFiles.get(1));
        String fabric = read(commandFiles.get(2));
        String support = read(supportFile);
        assertTrue(modernNeoForge.contains("source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)"));
        assertTrue(legacyNeoForge.contains("source.hasPermission(2)"));
        assertTrue(fabric.contains("source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)"));
        for (Path path : commandFiles) {
            String source = read(path);
            assertTrue(source.contains("NekoJSCommandSupport.register("),
                    path + " must delegate shared command logic to NekoJSCommandSupport");
            assertFalse(source.contains("root.scriptManager"), path + " must not bypass NekoRuntimeRoot");
            assertFalse(source.contains("createScriptManager(ScriptType.TEST)"),
                    path + " must not create TEST managers from a command");
        }

        assertFalse(support.contains("net.neoforged"), "shared command support must stay loader-neutral");
        assertFalse(support.contains("net.fabricmc"), "shared command support must stay loader-neutral");
        assertFalse(support.contains("net.minecraft.client.Minecraft"),
                "shared command support must stay dedicated-server safe");
        assertTrue(support.contains("NekoErrorUIHelper.getErrorComponent"));
        assertTrue(support.contains("PlayPacketDispatchers.get().sendToPlayer"));
        assertTrue(support.contains("new ShowErrorListPacket"),
                "shared command support must send ShowErrorListPacket to open and refresh the error dashboard");
        assertFalse(support.contains("getPlayerOrException()"),
                "view_all_errors must degrade cleanly for console/non-player sources instead of throwing");
        assertFalse(support.contains("root.scriptManager"), supportFile + " must not bypass NekoRuntimeRoot");
        assertFalse(support.contains("createScriptManager(ScriptType.TEST)"),
                supportFile + " must not create TEST managers from a command");
        assertTrue(support.contains("root.reload(type)"), supportFile + " must use the root reload result");
        assertTrue(support.contains("root.reloadFile(type"), supportFile + " must use root single-file reload");
        assertTrue(support.contains("root.runTests()"), supportFile + " must use root TEST results");
        assertTrue(support.contains("RuntimeCommandResultFormatter"),
                supportFile + " must share lifecycle result formatting");
    }

    @Test
    void fabricKeepsLazyRootAndClientThreadBoundaries() {
        Path root = repoRoot();
        String commands = read(root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricNekoJSCommands.java"));
        String support = read(root.resolve("src/main/java/com/tkisor/nekojs/command/NekoJSCommandSupport.java"));
        String entry = read(root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/NekoJSFabricMod.java"));
        String clientExecutor = read(root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricClientReloadExecutor.java"));

        assertTrue(commands.contains("registerCallback(Supplier<NekoRuntimeRoot> rootProvider)"));
        assertTrue(commands.contains("register(dispatcher, rootProvider)"));
        int callbackStart = commands.indexOf("public static void registerCallback");
        int registerStart = commands.indexOf("private static void register(");
        assertFalse(commands.substring(callbackStart, registerStart).contains("rootProvider.get()"),
                "callback registration must preserve the lazy root provider");
        assertFalse(commands.contains("rootProvider.get()"),
                "Fabric entrypoint must pass rootProvider lazily to shared command support");
        assertTrue(support.contains("rootProvider.get()"), "shared leaf executors resolve the current root lazily");
        assertFalse(commands.contains("NekoJSFabricMod.runtimeRootOrNull()"));
        assertTrue(entry.contains("FabricNekoJSCommands.registerCallback(NekoJSFabricMod::runtimeRootOrNull)"));
        assertFalse(commands.contains("net.minecraft.client.Minecraft"));
        assertFalse(support.contains("net.minecraft.client.Minecraft"));
        assertTrue(commands.contains("FabricClientReloadExecutor.execute"));
        assertTrue(clientExecutor.contains("net.minecraft.client.Minecraft.getInstance().execute(task)"));

        String runtimeRoot = read(root.resolve("common/src/main/java/com/tkisor/nekojs/core/lifecycle/NekoRuntimeRoot.java"));
        assertTrue(runtimeRoot.contains("if (manager.isActiveFailed())"),
                "single-file reload must not recover an isolated active runtime");
        assertTrue(runtimeRoot.contains("ReloadResult.failure(type, manager.generationId(), ReloadPhase.PREPARATION"),
                "isolated single-file reload must return a stable lifecycle failure result");
        assertTrue(support.contains("source.getServer() == null"),
                "shared command support must reject lifecycle commands without a server command source");
    }

    @Test
    void startupCommandsAreRejectedAndPostCommitFailuresKeepCommitEvidence() {
        Path root = repoRoot();
        Path supportFile = root.resolve("src/main/java/com/tkisor/nekojs/command/NekoJSCommandSupport.java");
        String source = read(supportFile);
        for (Path path : List.of(root.resolve("src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java"),
                root.resolve("versions/1.21.1/src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java"),
                root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricNekoJSCommands.java"))) {
            assertTrue(read(path).contains("NekoJSCommandSupport.register("),
                    path + " must share lifecycle reload handling via NekoJSCommandSupport");
        }

        assertTrue(source.contains("if (type == ScriptType.STARTUP)"),
                supportFile + " must refuse STARTUP reload outside its initialization owner");
        assertTrue(source.contains("restart the game/loader"),
                supportFile + " must tell the operator why STARTUP reload was rejected");
        int reloadCommit = source.indexOf("root.reload(type)");
        assertTrue(reloadCommit >= 0, supportFile + " must reload through the runtime root");
        int packActivation = source.indexOf("ScriptPackDataManager.activateForServerChecked(server, packs)", reloadCommit);
        int packReload = source.indexOf("postReloadSucceeded = ScriptPackDataManager.reloadServerResources(server)", packActivation);
        int observeResourceReplay = source.indexOf("RecipeReplayMonitor.observe(server::getRecipeManager)", packActivation);
        int checkResourceReplay = source.indexOf("!resourceReplay.succeeded()", packReload);
        assertTrue(packActivation > reloadCommit && observeResourceReplay > packActivation
                        && packReload > observeResourceReplay && checkResourceReplay > packReload,
                supportFile + " must independently observe the resource replay after a committed SERVER reload");
        int postFailureCatch = source.indexOf("catch (Exception postReloadFailure)", reloadCommit);
        int catchReport = source.indexOf(
                "return reportPostReloadFailure(source, root, reloadResult,", postFailureCatch);
        assertTrue(postFailureCatch > reloadCommit && catchReport > postFailureCatch,
                supportFile + " must catch recipe or pack exceptions and report the committed reload result");
        int replayFailure = source.indexOf("if (!recipeBroadcast)", postFailureCatch);
        int replayReport = source.indexOf(
                "return reportPostReloadFailure(source, root, reloadResult, PostReloadStage.RECIPE_REPLAY, null);", replayFailure);
        assertTrue(checkResourceReplay < postFailureCatch && replayFailure > postFailureCatch && replayReport > replayFailure,
                supportFile + " must report a failed recipe replay with the committed SERVER result");
        int postFailureReporter = source.indexOf("private static int reportPostReloadFailure");
        int committedResult = source.indexOf("ReloadChatFeedback.postFailure(result, stage)", postFailureReporter);
        int followUpFailure = source.indexOf("RuntimeCommandResultFormatter.postReloadFailure(", postFailureReporter);
        assertTrue(postFailureReporter >= 0 && committedResult > postFailureReporter && followUpFailure > committedResult,
                supportFile + " must include the commit in both player and console failure messages");
        assertFalse(source.substring(postFailureReporter, followUpFailure).contains("reportReloadResult("),
                "A failed follow-up must not send a success message before the failure.");
        assertTrue(source.contains("STARTUP scripts cannot be reloaded from a runtime command"),
                supportFile + " must explicitly refuse command-thread STARTUP reload");

        String formatter = read(root.resolve(
                "common/src/main/java/com/tkisor/nekojs/core/lifecycle/RuntimeCommandResultFormatter.java"));
        assertTrue(formatter.contains("public static String postReloadFailure"));
        assertTrue(formatter.contains("reload committed (generation="));
    }

    /// The shared command support enforces the trust address argument (`AddressArgument`, so unquoted
    /// `host:port` parses) and bare `/nekojs` usage fallback for all three platform entrypoints.
    @Test
    void commandTwinsShareTrustAddressArgumentAndBareRootUsage() {
        Path root = repoRoot();
        for (Path path : List.of(root.resolve("src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java"),
                root.resolve("versions/1.21.1/src/main/java/com/tkisor/nekojs/command/NekoJSCommands.java"),
                root.resolve("src/fabric/java/com/tkisor/nekojs/fabric/FabricNekoJSCommands.java"))) {
            assertTrue(read(path).contains("NekoJSCommandSupport.register("),
                    path + " must delegate root tree wiring to NekoJSCommandSupport");
        }
        Path supportFile = root.resolve("src/main/java/com/tkisor/nekojs/command/NekoJSCommandSupport.java");
        String source = read(supportFile);
        assertTrue(source.contains("AddressArgument.address()"),
                supportFile + " must accept unquoted host:port trust addresses (F1)");
        assertFalse(source.contains("argument(\"address\", StringArgumentType.string())"),
                supportFile + " must not parse the trust address as a word-only string (F1)");
        assertTrue(source.contains("sendRootUsage(context.getSource(), dispatcher)"),
                supportFile + " must execute a usage fallback on the bare root literal (F3)");
        assertTrue(source.contains("nekojs.command.usage"),
                supportFile + " must render the usage fallback through the lang key (F3)");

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

    @Test
    void legacyAndModernServerListenersPostInstalledCommandsOnStartup() {
        Path root = repoRoot();
        for (String relative : List.of(
                "src/main/java/com/tkisor/nekojs/listener/ServerEventListener.java",
                "versions/1.21.1/src/main/java/com/tkisor/nekojs/listener/ServerEventListener.java")) {
            String source = read(root.resolve(relative));
            int aboutToStart = source.indexOf("onServerAboutToStart(ServerAboutToStartEvent");
            assertTrue(aboutToStart >= 0, relative + " must define onServerAboutToStart");
            int nextMethod = source.indexOf("onServerStopping(", aboutToStart);
            String body = source.substring(aboutToStart, nextMethod);
            int activatePacks = body.indexOf("activateWorldPacks(server)");
            int initial = body.indexOf("ScriptPackDataManager.recordInitialSelection(");
            assertTrue(initial >= 0 && initial < activatePacks,
                    relative + " must acknowledge global data before discovering world packs");
            assertFalse(body.contains("mountScriptPackData("),
                    relative + " must not sync data until the overworld exists");
            int started = source.indexOf("onServerStarted(ServerStartedEvent");
            int mount = source.indexOf("mountScriptPackData(event.getServer())", started);
            assertTrue(started >= 0 && mount > started && mount < source.indexOf("\n    }", started),
                    relative + " must apply deferred world data after server startup");
            int postInstalled = body.indexOf("NeoForgeCommandRegistration.postInstalled(server)");
            assertTrue(activatePacks >= 0 && postInstalled > activatePacks,
                    relative + " must invoke NeoForgeCommandRegistration.postInstalled(server) during onServerAboutToStart");
        }
    }
}
