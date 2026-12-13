package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.probe.backend.typescript.AdapterAliasGenerator;
import com.tkisor.nekojs.probe.backend.typescript.IndexFileGenerator;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.ApiTypeRef;
import com.tkisor.nekojs.probe.ir.MethodDecl;
import com.tkisor.nekojs.probe.ir.TypeDecl;
import com.tkisor.nekojs.probe.ir.TypeReflector;
import com.tkisor.nekojs.probe.ir.TypeScriptClassRenderer;
import com.tkisor.nekojs.probe.ir.TypeSlot;
import com.tkisor.nekojs.probe.types.TypeAliasRegistry;
import com.tkisor.nekojs.probe.testfixture.ClassDeclarationFixtures;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.util.concurrent.Executor;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/// Checks TypeScript declarations and imports for scalar, callback and enum inputs.
/// Enum parameters accept literal aliases while return values keep the host type.
class IndexFileGeneratorTest {

    public static class ExecutorUser {
        public void schedule(Executor executor) {}
    }

    public static class ScalarUser {
        public void accept(String label, Integer count) {}
    }

    @Test
    void scalarInputsDoNotImportJavaWrappers() {
        IndexFileGenerator gen = generator(new TypeAliasRegistry());
        gen.predeclareClass(ScalarUser.class.getName(), new TypeReflector().reflect(ScalarUser.class), Set.of());
        String output = gen.generate(ScalarUser.class.getPackageName(),
                List.of("IndexFileGeneratorTest$ScalarUser"), List.of(), Set.of(ScalarUser.class.getName()));
        assertTrue(output.contains("accept(label: string, count: number)"), output);
        assertFalse(output.contains("java:java/lang"), output);
    }

    @Test
    void contextualCallbackArgumentsImportTheirHostTypes() throws IOException {
        TypeAliasRegistry registry = new TypeAliasRegistry();
        IndexFileGenerator gen = generator(registry);
        Set<String> classes = Set.of(ExecutorUser.class.getName(),
                Executor.class.getName(), Runnable.class.getName());
        gen.prepareFunctionalInterfaceAliases(classes, Set.of());
        for (Class<?> type : List.of(ExecutorUser.class, Executor.class, Runnable.class)) {
            gen.predeclareClass(type.getName(), new TypeReflector().reflect(type), Set.of());
        }
        String output = gen.generate(ExecutorUser.class.getPackageName(),
                List.of("IndexFileGeneratorTest$ExecutorUser"), List.of(), classes);
        assertTrue(output.contains("schedule(executor: $Executor_<$Runnable>)"), output);
        assertTrue(output.contains("from \"java:java/lang\";"), output);
        assertTrue(output.contains("import { $Runnable"), output);
        String capture = System.getenv("NEKO_SAM_MODULE_CAPTURE");
        if (capture != null) {
            for (Class<?> type : List.of(ExecutorUser.class, Executor.class, Runnable.class)) {
                String packageName = type.getPackageName();
                String className = type.getName().substring(packageName.length() + 1);
                Path path = Path.of(capture, "@package",
                        packageName.replace('.', '/'), "index.d.ts");
                Files.createDirectories(path.getParent());
                Files.writeString(path,
                        gen.generate(packageName, List.of(className), List.of(), classes));
            }
        }
    }

    public static class SignatureOnly<T extends ClassDeclarationFixtures.Imported> {
        public SignatureOnly(ClassDeclarationFixtures.Adapted input) {}
    }

    @Test
    void classBoundsAndConstructorInputsRetainTheirImports() {
        var declaration = new TypeReflector().reflect(SignatureOnly.class);
        var imports = generator(new TypeAliasRegistry()).collectImportsFromIr(declaration,
                SignatureOnly.class.getPackageName());
        assertTrue(imports.contains(ClassDeclarationFixtures.Imported.class.getName()),
                imports.toString());
        assertTrue(imports.contains(ClassDeclarationFixtures.Adapted.class.getName()),
                imports.toString());
    }

    private static IndexFileGenerator generator(TypeAliasRegistry registry) {
        return new IndexFileGenerator(new TypeScriptClassRenderer(registry),
                new AdapterAliasGenerator(registry));
    }

    @Test
    void enumAliasDeclarationEmittedAfterEnumClass() {
        IndexFileGenerator gen = generator(new TypeAliasRegistry());
        TypeDecl color = new TypeReflector().reflect(ProbeTestColor.class);
        gen.predeclareClass(color.fqn, color, Set.of());

        String out = gen.generate("com.tkisor.nekojs.probe", List.of("ProbeTestColor"),
                List.of(), Set.of(color.fqn));
        assertTrue(out.contains("export class $ProbeTestColor {"), out);
        assertTrue(out.contains("export type $ProbeTestColor_ = $ProbeTestColor | \"BLUE\" | \"GREEN\" | \"RED\";"),
                "enum literal alias declaration missing: " + out);
    }

    @Test
    void enumParamWidenedToEnumAlias() {
        IndexFileGenerator gen = generator(new TypeAliasRegistry());
        TypeDecl user = new TypeReflector().reflect(ProbeTestColorUser.class);
        gen.predeclareClass(user.fqn, user, Set.of());

        String out = gen.generate("com.tkisor.nekojs.probe", List.of("ProbeTestColorUser"),
                List.of(), Set.of(user.fqn));
        assertTrue(out.contains(": $ProbeTestColor_)"), "enum param should widen to alias: " + out);
        assertFalse(out.contains(": $ProbeTestColor)"), "unwidened enum param leaked: " + out);
    }

    @Test
    void crossPackageEnumAliasImportedAlongsideClass() {
        IndexFileGenerator gen = generator(new TypeAliasRegistry());
        TypeDecl color = new TypeReflector().reflect(ProbeTestColor.class);
        gen.predeclareClass(color.fqn, color, Set.of());

        // Place the caller in a different package so the alias requires an import.
        TypeDecl user = new TypeDecl(TypeDecl.Kind.CLASS, null, "other.pkg.ColorUser");
        MethodDecl paint = new MethodDecl("paint");
        paint.returnType = TypeSlot.of(void.class, ApiTypeRef.voidType());
        paint.params.add(new MethodDecl.MethodParam("color",
                TypeSlot.of(ProbeTestColor.class,
                        ApiTypeRef.symbol(new ApiSymbolId("java", ProbeTestColor.class.getName()))),
                false));
        user.methods.add(paint);
        gen.predeclareClass(user.fqn, user, Set.of());

        String out = gen.generate("other.pkg", List.of("ColorUser"), List.of(),
                Set.of(user.fqn, color.fqn));
        assertTrue(out.contains("paint(color: $ProbeTestColor_)"), out);
        assertTrue(out.contains("import { $ProbeTestColor, $ProbeTestColor_ } from \"java:com/tkisor/nekojs/probe\";"),
                "enum alias must be imported cross-package: " + out);
    }

    @Test
    void registryResolvesEnumAliasesLazilyInputOnly() {
        TypeAliasRegistry registry = new TypeAliasRegistry();
        assertTrue(registry.hasAlias("java.time.DayOfWeek"));
        assertEquals("$DayOfWeek_", registry.getAlias("java.time.DayOfWeek"));
        assertEquals("$Thread$State_", registry.getAlias("java.lang.Thread$State"));
        assertFalse(registry.hasAlias("java.util.ArrayList"));

        assertEquals("$DayOfWeek_", TypeScriptClassRenderer.renderTypeRef(
                TypeReflector.toRef(DayOfWeek.class), registry, true));
        assertEquals("$DayOfWeek", TypeScriptClassRenderer.renderTypeRef(
                TypeReflector.toRef(DayOfWeek.class), registry, false));

        // Explicit registrations override inferred enum aliases.
        registry.registerClassAlias("java.time.DayOfWeek", "string");
        assertEquals("string", registry.getAlias("java.time.DayOfWeek"));
    }

    @Test
    void functionalAliasRetainsHostInterfaceType() {
        TypeAliasRegistry registry = new TypeAliasRegistry();
        IndexFileGenerator gen = generator(registry);
        TypeDecl function = new TypeReflector().reflect(Function.class);
        gen.prepareFunctionalInterfaceAliases(Set.of(function.fqn), Set.of());
        gen.predeclareClass(function.fqn, function, Set.of());

        String out = gen.generate("java.util.function", List.of("Function"), List.of(), Set.of(function.fqn));

        assertTrue(out.contains("export type $Function_<Host0 = any, Host1 = any, CallbackArg0 = Host0, CallbackResult = Host1> ="), out);
        assertTrue(out.contains("=> CallbackResult"), out);
        assertTrue(out.contains("| ($Function<Host0, Host1> & { readonly [Symbol.hasInstance]?: never })"),
                "the callback alias must also accept the Java host interface instance: " + out);
    }
}

/// Declaration order differs from the expected alphabetical order.
enum ProbeTestColor {
    RED, GREEN, BLUE
}

class ProbeTestColorUser {
    public void paint(ProbeTestColor color) {}
}
