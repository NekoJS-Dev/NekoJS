package com.tkisor.nekojs.testfixture;

import net.minecraft.gametest.framework.GameTestServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import org.junit.jupiter.engine.JupiterTestEngine;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.core.LauncherConfig;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ConcurrentSkipListSet;

/// Executes registry-dependent JUnit suites in a real NeoForge GameTest server.
@EventBusSubscriber(modid = "nekojs")
public final class RegistryChecks {
    private static final List<String> SUITES = List.of(
            "api.recipe.definition.MinecraftRecipeSchemaScannerTest",
            "api.recipe.RecipeFilterCompatibilityTest",
            "js.type_adapter.ItemStackAdapterComponentsTest",
            "js.type_adapter.RecipeFilterAdapterTest",
            "js.type_adapter.RecipeFilterItemMatchTest",
            "probe.RecipeFilterDeclarationTest",
            "wrapper.fluid.FluidResolverTest",
            "wrapper.item.IngredientAlternativesTest",
            "api.recipe.IngredientActionRegistryTest",
            "bindings.static_access.BindingHelpersTest",
            "js.type_adapter.RegistryAutoAdapterScannerTest",
            "wrapper.event.server.BlockModificationEventJSTest",
            "wrapper.event.server.ItemModificationComponentsTest",
            "wrapper.event.server.Ticket39ModificationExamplesTest",
            "wrapper.registry.BuilderSetterPropertyParityTest");

    @SubscribeEvent
    public static void verify(ServerStartedEvent event) throws IOException {
        if (!(event.getServer() instanceof GameTestServer)) return;
        var config = LauncherConfig.builder()
                .enableTestEngineAutoRegistration(false)
                .addTestEngines(new JupiterTestEngine())
                .build();
        var request = LauncherDiscoveryRequestBuilder.request()
                .selectors(SUITES.stream().map(name -> DiscoverySelectors.selectClass("com.tkisor.nekojs." + name)).toList())
                .build();
        var listener = new SummaryGeneratingListener();
        var results = new ConcurrentSkipListSet<String>();
        LauncherFactory.create(config).execute(request, listener, new TestExecutionListener() {
            @Override
            public void executionFinished(TestIdentifier id, TestExecutionResult result) {
                if (id.isTest() && id.getSource().orElse(null) instanceof MethodSource method) {
                    results.add(result.getStatus() + " " + method.getClassName() + "#" + method.getMethodName());
                }
            }
        });
        var summary = listener.getSummary();
        boolean passed = summary.getTestsFoundCount() > 0
                && summary.getTestsFoundCount() == summary.getTestsSucceededCount()
                && summary.getTotalFailureCount() == 0 && summary.getContainersAbortedCount() == 0
                && summary.getContainersSkippedCount() == 0;
        var text = new StringWriter();
        try (var report = new PrintWriter(text)) {
            report.println((passed ? "PASS " : "FAIL ") + summary.getTestsSucceededCount() + "/" + summary.getTestsFoundCount());
            summary.printTo(report);
            summary.printFailuresTo(report);
            results.forEach(report::println);
        }
        Path output = Path.of("junit-summary.txt").toAbsolutePath();
        Files.writeString(output, text.toString());
        if (!passed) throw new AssertionError("Registry-backed tests failed or skipped. See " + output);
    }
}
