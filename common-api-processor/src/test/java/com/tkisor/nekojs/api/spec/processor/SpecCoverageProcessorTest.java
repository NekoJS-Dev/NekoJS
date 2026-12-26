package com.tkisor.nekojs.api.spec.processor;

import org.junit.jupiter.api.Test;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import java.io.File;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Tests [SpecCoverageProcessor] with isolated source fixtures. The compiler sees
/// only the fixture specs; the processor path still supplies the real annotation
/// and matcher from `:common`.
class SpecCoverageProcessorTest {

    /// Same FQCN as the real annotation; prepended to every inner compilation.
    private static final String PLATFORM_AVAILABILITY = """
            package com.tkisor.nekojs.api.spec;

            import java.lang.annotation.ElementType;
            import java.lang.annotation.Retention;
            import java.lang.annotation.RetentionPolicy;
            import java.lang.annotation.Target;

            @Retention(RetentionPolicy.RUNTIME)
            @Target({ElementType.TYPE, ElementType.METHOD})
            public @interface PlatformAvailability {
                String[] loaders() default {};

                String minMc() default "";

                String maxMc() default "";
            }
            """;

    private static final String ALL_SPEC = """
            package demo;

            import com.tkisor.nekojs.api.spec.PlatformAvailability;

            @PlatformAvailability
            public interface AllSpec {
                default boolean neko$ping() { throw new UnsupportedOperationException(); }

                default boolean neko$pong(int count) { throw new UnsupportedOperationException(); }
            }
            """;

    private static final String NEOFORGE_ONLY_SPEC = """
            package demo;

            import com.tkisor.nekojs.api.spec.PlatformAvailability;

            @PlatformAvailability(loaders = {"neoforge"})
            public interface NeoForgeOnlySpec {
                default String neko$name() { throw new UnsupportedOperationException(); }
            }
            """;

    private static final String MODERN_LOADERS_SPEC = """
            package demo;

            import com.tkisor.nekojs.api.spec.PlatformAvailability;

            @PlatformAvailability(loaders = {"neoforge", "fabric"})
            public interface ModernLoadersSpec {
                default String neko$name() { throw new UnsupportedOperationException(); }
            }
            """;

    private static final String MIN_MC_261_SPEC = """
            package demo;

            import com.tkisor.nekojs.api.spec.PlatformAvailability;

            @PlatformAvailability(minMc = "26.1")
            public interface MinMc261Spec {
                default String neko$name() { throw new UnsupportedOperationException(); }
            }
            """;

    private static final String MAX_MC_1211_SPEC = """
            package demo;

            import com.tkisor.nekojs.api.spec.PlatformAvailability;

            @PlatformAvailability(maxMc = "1.21.1")
            public interface MaxMc1211Spec {
                default String neko$name() { throw new UnsupportedOperationException(); }
            }
            """;

    private static final String NEOFORGE_261_SPEC = """
            package demo;

            import com.tkisor.nekojs.api.spec.PlatformAvailability;

            @PlatformAvailability(loaders = {"neoforge"}, minMc = "26.1")
            public interface NeoForge261Spec {
                default String neko$name() { throw new UnsupportedOperationException(); }
            }
            """;

    private static final String INVALID_BOUNDS_SPEC = """
            package demo;

            import com.tkisor.nekojs.api.spec.PlatformAvailability;

            @PlatformAvailability(minMc = "26.2", maxMc = "26.1")
            public interface InvalidBoundsSpec {
                default String neko$name() { throw new UnsupportedOperationException(); }
            }
            """;

    /// Covers `neko$ping` but not `neko$pong(int)`.
    private static final String PARTIAL_IMPL = """
            package demo;

            public interface PartialImpl extends AllSpec {
                @Override
                default boolean neko$ping() { return true; }
            }
            """;

    private static final String FULL_IMPL = """
            package demo;

            public interface FullImpl extends AllSpec {
                @Override
                default boolean neko$ping() { return true; }

                @Override
                default boolean neko$pong(int count) { return count > 0; }
            }
            """;

    private static final String NEOFORGE_ONLY_IMPL = """
            package demo;

            public interface NeoForgeOnlyImpl extends NeoForgeOnlySpec {
                @Override
                default String neko$name() { return "demo"; }
            }
            """;

    private static final String MODERN_LOADERS_IMPL = """
            package demo;

            public interface ModernLoadersImpl extends ModernLoadersSpec {
                @Override
                default String neko$name() { return "demo"; }
            }
            """;

    private static final String PLAIN = """
            package demo;

            public interface Plain {
                default boolean ping() { return true; }
            }
            """;

    // ==================== Method coverage checks ====================

    @Test
    void uncoveredNekoMethodFailsCompilation() throws Exception {
        CompileResult result = compile(List.of(),
                source("demo.AllSpec", ALL_SPEC),
                source("demo.PartialImpl", PARTIAL_IMPL));
        assertFalse(result.success());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("does not override") && e.contains("neko$pong")),
                () -> "expected coverage error for neko$pong, got: " + result.errors());
    }

    @Test
    void fullCoverageCompiles() throws Exception {
        CompileResult result = compile(List.of(),
                source("demo.AllSpec", ALL_SPEC),
                source("demo.FullImpl", FULL_IMPL));
        assertTrue(result.success(), () -> String.join("; ", result.errors()));
        assertEquals(List.of(), result.errors());
    }

    @Test
    void coverageVisitsNonSpecAncestorsThroughBothSidesOfAGenericDiamond() throws Exception {
        CompileResult result = compile(List.of(), source("demo.Inherited", """
                package demo;
                import com.tkisor.nekojs.api.spec.PlatformAvailability;
                interface Parent<T> { void neko$accept(T value); }
                @PlatformAvailability interface Spec extends Parent<String> {
                    @Override void neko$accept(String value);
                }
                @PlatformAvailability interface Left extends Spec {}
                @PlatformAvailability interface Right extends Spec {}
                interface Inherited extends Left, Right {}
                """));
        assertTrue(result.success(), () -> String.join("; ", result.errors()));
    }

    @Test
    void genericAncestorCannotCoverTheSpecDefaultThatOverridesIt() throws Exception {
        String hierarchy = """
                package demo;
                import com.tkisor.nekojs.api.spec.PlatformAvailability;
                interface Parent<T> { void neko$accept(T value); }
                @PlatformAvailability interface Spec extends Parent<String> {
                    @Override default void neko$accept(String value) { throw new UnsupportedOperationException(); }
                }
                @PlatformAvailability interface Left extends Spec {}
                @PlatformAvailability interface Right extends Spec {}
                """;
        CompileResult inherited = compile(List.of(), source("demo.Inherited", hierarchy + """
                interface Inherited extends Left, Right {}
                """));
        assertFalse(inherited.success());
        assertTrue(inherited.errors().stream().anyMatch(e ->
                e.contains("demo.Inherited does not override demo.Spec.neko$accept")),
                () -> String.join("; ", inherited.errors()));

        CompileResult covered = compile(List.of(), source("demo.Covered", hierarchy + """
                interface Impl extends Left, Right {
                    @Override default void neko$accept(String value) {}
                }
                interface Covered extends Impl {}
                """));
        assertTrue(covered.success(), () -> String.join("; ", covered.errors()));
    }

    @Test
    void unrelatedOverloadCannotCoverAGenericSentinel() throws Exception {
        CompileResult result = compile(List.of(), source("demo.WrongOverload", """
                package demo;
                import com.tkisor.nekojs.api.spec.PlatformAvailability;
                @PlatformAvailability interface Spec<T> {
                    default void neko$accept(T value) { throw new UnsupportedOperationException(); }
                }
                interface WrongOverload extends Spec<String> {
                    void neko$accept(Integer value);
                }
                """));
        assertFalse(result.success());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("does not override demo.Spec.neko$accept")));
    }

    // ==================== Dimension-based scope enforcement ====================

    @Test
    void defaultAvailabilityRequiredOnAnyFutureLoader() throws Exception {
        CompileResult result = compile(List.of("-Anekojs.loader=quilt", "-Anekojs.mc=27.0"),
                source("demo.AllSpec", ALL_SPEC));
        assertFalse(result.success());
        assertTrue(result.errors().stream().anyMatch(e ->
                        e.contains("AllSpec") && e.contains("@PlatformAvailability(all)")
                                && e.contains("[loader=quilt, mc=27.0]")),
                () -> "expected scope error for future loader quilt, got: " + result.errors());
    }

    @Test
    void defaultAvailabilityPassesWhenCovered() throws Exception {
        CompileResult result = compile(List.of("-Anekojs.loader=fabric", "-Anekojs.mc=26.2"),
                source("demo.AllSpec", ALL_SPEC),
                source("demo.FullImpl", FULL_IMPL));
        assertTrue(result.success(), () -> String.join("; ", result.errors()));
        assertEquals(List.of(), result.errors());
    }

    @Test
    void neoforgeOnlySpecRequiredOnNeoForgeAndSkippedElsewhere() throws Exception {
        CompileResult missingOnNeo = compile(List.of("-Anekojs.loader=neoforge", "-Anekojs.mc=26.1.2"),
                source("demo.NeoForgeOnlySpec", NEOFORGE_ONLY_SPEC));
        assertFalse(missingOnNeo.success());
        assertTrue(missingOnNeo.errors().stream().anyMatch(e ->
                        e.contains("NeoForgeOnlySpec") && e.contains("loaders=neoforge")
                                && e.contains("[loader=neoforge, mc=26.1.2]")),
                () -> "expected neoforge scope error, got: " + missingOnNeo.errors());

        CompileResult coveredOnNeo = compile(List.of("-Anekojs.loader=neoforge", "-Anekojs.mc=26.1.2"),
                source("demo.NeoForgeOnlySpec", NEOFORGE_ONLY_SPEC),
                source("demo.NeoForgeOnlyImpl", NEOFORGE_ONLY_IMPL));
        assertTrue(coveredOnNeo.success(), () -> String.join("; ", coveredOnNeo.errors()));

        CompileResult skippedOnFabric = compile(List.of("-Anekojs.loader=fabric", "-Anekojs.mc=26.1.2"),
                source("demo.NeoForgeOnlySpec", NEOFORGE_ONLY_SPEC));
        assertTrue(skippedOnFabric.success(), () -> String.join("; ", skippedOnFabric.errors()));

        CompileResult skippedOnCleanroom = compile(List.of("-Anekojs.loader=cleanroom", "-Anekojs.mc=1.12.2"),
                source("demo.NeoForgeOnlySpec", NEOFORGE_ONLY_SPEC));
        assertTrue(skippedOnCleanroom.success(), () -> String.join("; ", skippedOnCleanroom.errors()));
    }

    @Test
    void multiLoaderSpecRequiredOnBothNeoForgeAndFabricAndSkippedOnCleanroom() throws Exception {
        CompileResult missingOnNeo = compile(List.of("-Anekojs.loader=neoforge", "-Anekojs.mc=1.21.1"),
                source("demo.ModernLoadersSpec", MODERN_LOADERS_SPEC));
        assertFalse(missingOnNeo.success());
        assertTrue(missingOnNeo.errors().stream().anyMatch(e ->
                        e.contains("ModernLoadersSpec") && e.contains("loaders=fabric,neoforge")),
                () -> "expected neoforge scope error, got: " + missingOnNeo.errors());

        CompileResult missingOnFabric = compile(List.of("-Anekojs.loader=fabric", "-Anekojs.mc=26.1.2"),
                source("demo.ModernLoadersSpec", MODERN_LOADERS_SPEC));
        assertFalse(missingOnFabric.success());
        assertTrue(missingOnFabric.errors().stream().anyMatch(e ->
                        e.contains("ModernLoadersSpec") && e.contains("loaders=fabric,neoforge")
                                && e.contains("[loader=fabric, mc=26.1.2]")),
                () -> "expected fabric scope error, got: " + missingOnFabric.errors());

        CompileResult coveredOnFabric = compile(List.of("-Anekojs.loader=fabric", "-Anekojs.mc=26.1.2"),
                source("demo.ModernLoadersSpec", MODERN_LOADERS_SPEC),
                source("demo.ModernLoadersImpl", MODERN_LOADERS_IMPL));
        assertTrue(coveredOnFabric.success(), () -> String.join("; ", coveredOnFabric.errors()));

        CompileResult skippedOnCleanroom = compile(List.of("-Anekojs.loader=cleanroom", "-Anekojs.mc=1.12.2"),
                source("demo.ModernLoadersSpec", MODERN_LOADERS_SPEC));
        assertTrue(skippedOnCleanroom.success(), () -> String.join("; ", skippedOnCleanroom.errors()));
    }

    @Test
    void minMcEnforcedOnMatchingAndFutureVersionsOnly() throws Exception {
        for (String matchingMc : List.of("26.1.2", "26.2", "27.0")) {
            CompileResult result = compile(List.of("-Anekojs.loader=fabric", "-Anekojs.mc=" + matchingMc),
                    source("demo.MinMc261Spec", MIN_MC_261_SPEC));
            assertFalse(result.success(), "expected failure on mc=" + matchingMc);
            assertTrue(result.errors().stream().anyMatch(e ->
                            e.contains("MinMc261Spec") && e.contains("minMc=26.1")),
                    () -> "expected minMc scope error on " + matchingMc + ", got: " + result.errors());
        }

        CompileResult skippedOn1211 = compile(List.of("-Anekojs.loader=neoforge", "-Anekojs.mc=1.21.1"),
                source("demo.MinMc261Spec", MIN_MC_261_SPEC));
        assertTrue(skippedOn1211.success(), () -> String.join("; ", skippedOn1211.errors()));
    }

    @Test
    void maxMcEnforcedOnOlderAndExactVersionsOnly() throws Exception {
        CompileResult requiredOn1211 = compile(List.of("-Anekojs.loader=neoforge", "-Anekojs.mc=1.21.1"),
                source("demo.MaxMc1211Spec", MAX_MC_1211_SPEC));
        assertFalse(requiredOn1211.success());
        assertTrue(requiredOn1211.errors().stream().anyMatch(e ->
                        e.contains("MaxMc1211Spec") && e.contains("maxMc=1.21.1")),
                () -> "expected maxMc scope error on 1.21.1, got: " + requiredOn1211.errors());

        CompileResult skippedOn2612 = compile(List.of("-Anekojs.loader=neoforge", "-Anekojs.mc=26.1.2"),
                source("demo.MaxMc1211Spec", MAX_MC_1211_SPEC));
        assertTrue(skippedOn2612.success(), () -> String.join("; ", skippedOn2612.errors()));
    }

    @Test
    void combinedLoaderAndMinMcRequiresBothDimensionsToMatch() throws Exception {
        CompileResult match = compile(List.of("-Anekojs.loader=neoforge", "-Anekojs.mc=26.1.2"),
                source("demo.NeoForge261Spec", NEOFORGE_261_SPEC));
        assertFalse(match.success());
        assertTrue(match.errors().stream().anyMatch(e ->
                        e.contains("NeoForge261Spec") && e.contains("loaders=neoforge;minMc=26.1")),
                () -> "expected combined scope error, got: " + match.errors());

        CompileResult wrongLoader = compile(List.of("-Anekojs.loader=fabric", "-Anekojs.mc=26.1.2"),
                source("demo.NeoForge261Spec", NEOFORGE_261_SPEC));
        assertTrue(wrongLoader.success(), () -> String.join("; ", wrongLoader.errors()));

        CompileResult wrongMc = compile(List.of("-Anekojs.loader=neoforge", "-Anekojs.mc=1.21.1"),
                source("demo.NeoForge261Spec", NEOFORGE_261_SPEC));
        assertTrue(wrongMc.success(), () -> String.join("; ", wrongMc.errors()));
    }

    // ==================== Option and declaration validation ====================

    @Test
    void legacyPlatformOptionRejectedWithMigrationError() throws Exception {
        CompileResult result = compile(List.of("-Anekojs.platform=nf26"),
                source("demo.Plain", PLAIN));
        assertFalse(result.success());
        assertTrue(result.errors().stream().anyMatch(e ->
                        e.contains("-Anekojs.platform") && e.contains("-Anekojs.loader") && e.contains("-Anekojs.mc")),
                () -> "expected migration error for legacy option, got: " + result.errors());
    }

    @Test
    void blankLoaderOptionRejected() throws Exception {
        CompileResult result = compile(List.of("-Anekojs.loader="),
                source("demo.Plain", PLAIN));
        assertFalse(result.success());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("-Anekojs.loader")),
                () -> "expected blank loader error, got: " + result.errors());
    }

    @Test
    void mcOptionWithoutLoaderOptionRejected() throws Exception {
        CompileResult result = compile(List.of("-Anekojs.mc=26.1.2"),
                source("demo.Plain", PLAIN));
        assertFalse(result.success());
        assertTrue(result.errors().stream().anyMatch(e ->
                        e.contains("-Anekojs.mc") && e.contains("-Anekojs.loader")),
                () -> "expected missing loader error, got: " + result.errors());
    }

    @Test
    void invalidMcOptionRejected() throws Exception {
        CompileResult result = compile(List.of("-Anekojs.loader=neoforge", "-Anekojs.mc=not-a-version"),
                source("demo.Plain", PLAIN));
        assertFalse(result.success());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("Invalid -Anekojs.mc")),
                () -> "expected invalid mc option error, got: " + result.errors());
    }

    @Test
    void versionBoundedSpecWithoutMcOptionFailsWithClearError() throws Exception {
        CompileResult result = compile(List.of("-Anekojs.loader=neoforge"),
                source("demo.MinMc261Spec", MIN_MC_261_SPEC));
        assertFalse(result.success());
        assertTrue(result.errors().stream().anyMatch(e ->
                        e.contains("MinMc261Spec") && e.contains("-Anekojs.mc")),
                () -> "expected missing -Anekojs.mc error for version-bounded spec, got: " + result.errors());
    }

    @Test
    void invalidSpecVersionRangeReportsCompileError() throws Exception {
        CompileResult result = compile(List.of("-Anekojs.loader=neoforge", "-Anekojs.mc=26.1.2"),
                source("demo.InvalidBoundsSpec", INVALID_BOUNDS_SPEC));
        assertFalse(result.success());
        assertTrue(result.errors().stream().anyMatch(e ->
                        e.contains("InvalidBoundsSpec") && e.contains("greater than maxMc")),
                () -> "expected invalid spec range error, got: " + result.errors());
    }

    @Test
    void withoutOptionsScopeIsNotEnforced() throws Exception {
        CompileResult result = compile(List.of(),
                source("demo.NeoForgeOnlySpec", NEOFORGE_ONLY_SPEC));
        assertTrue(result.success(), () -> String.join("; ", result.errors()));
    }

    // ==================== Graceful fallback when there are no specs ====================

    @Test
    void noSpecsWithOptionWarnsAndSkips() throws Exception {
        CompileResult result = compile(List.of("-Anekojs.loader=neoforge", "-Anekojs.mc=26.1.2"),
                source("demo.Plain", PLAIN));
        assertTrue(result.success(), () -> String.join("; ", result.errors()));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("skipping scope check")),
                () -> "expected skip warning, got: " + result.warnings());
    }

    @Test
    void noSpecsWithoutOptionIsSilentNoOp() throws Exception {
        CompileResult result = compile(List.of(), source("demo.Plain", PLAIN));
        assertTrue(result.success(), () -> String.join("; ", result.errors()));
        assertEquals(List.of(), result.errors());
        assertEquals(List.of(), result.warnings());
    }

    // ==================== Compilation runner ====================

    private record CompileResult(boolean success, List<String> errors, List<String> warnings) {}

    /// Runs annotation processing only and captures the compiler diagnostics.
    private static CompileResult compile(List<String> extraOptions, JavaFileObject... units) throws Exception {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "system java compiler unavailable — run tests on a JDK, not a JRE");

        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        List<JavaFileObject> allUnits = new ArrayList<>();
        allUnits.add(source("com.tkisor.nekojs.api.spec.PlatformAvailability", PLATFORM_AVAILABILITY));
        allUnits.addAll(List.of(units));

        List<String> options = new ArrayList<>(List.of(
                "-proc:only",
                "-classpath", classpathEntryOf(SpecCoverageProcessorTest.class),
                "-processorpath", processorPath(),
                "-processor", SpecCoverageProcessor.class.getName()));
        options.addAll(extraOptions);

        try (StandardJavaFileManager fileManager =
                     compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            Boolean ok = compiler.getTask(null, fileManager, diagnostics, options, null, allUnits).call();
            assertNotNull(ok);
            return new CompileResult(ok, messages(diagnostics, Diagnostic.Kind.ERROR),
                    messages(diagnostics, Diagnostic.Kind.WARNING));
        }
    }

    private static JavaFileObject source(String fqn, String code) {
        return new SimpleJavaFileObject(
                URI.create("string:///" + fqn.replace('.', '/') + ".java"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return code;
            }
        };
    }

    private static String processorPath() throws URISyntaxException {
        return classpathEntryOf(SpecCoverageProcessor.class)
                + File.pathSeparator
                + classpathEntryOf(com.tkisor.nekojs.api.spec.PlatformAvailability.class);
    }

    /// Resolves a runtime code-source location without relying on `java.class.path` (pathing jars).
    private static String classpathEntryOf(Class<?> type) throws URISyntaxException {
        return new File(type.getProtectionDomain().getCodeSource().getLocation().toURI()).getAbsolutePath();
    }

    private static List<String> messages(DiagnosticCollector<JavaFileObject> diagnostics, Diagnostic.Kind kind) {
        List<String> out = new ArrayList<>();
        for (Diagnostic<? extends JavaFileObject> d : diagnostics.getDiagnostics()) {
            if (d.getKind() == kind) out.add(d.getMessage(Locale.ROOT));
        }
        return out;
    }
}
