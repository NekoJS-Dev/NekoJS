package com.tkisor.nekojs.core.mixin.tool;

import com.tkisor.nekojs.core.config.SandboxConfig;
import com.tkisor.nekojs.core.mixin.MixinPlan;
import com.tkisor.nekojs.core.module.LanguagePipelineSelection;
import com.tkisor.nekojs.core.module.LanguagePipelineSelection;
import com.tkisor.nekojs.core.plugin.ScriptCompilersPoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.JarFile;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
import static org.objectweb.asm.Opcodes.*;

class MixinToolTest {
    private static final LanguagePipelineSelection PIPELINES = LanguagePipelineSelection.standalone(
            ScriptCompilersPoint.bundled(), SandboxConfig.defaultConfig());
    @TempDir Path root;
    private static final String VALID = "import {Mixin} from 'nekojs/mixin'; Mixin.target('demo.Target', target => { target.inject('health()F', 'demo:health', build => { build.at = 'RETURN'; build.cancellable = true; }); });";
    @Test void restrictedDeclarationsRejectTyposHostAccessAndAsyncBuilders() throws Exception {
        Path source = root.resolve("demo.mixin.js"); Files.writeString(source, VALID);
        try (var declarations = new MixinDeclarations(root, PIPELINES)) {
            declarations.loadAll(); assertEquals(1, declarations.hooks.size()); assertEquals("()F", declarations.hooks.getFirst().descriptor());
        }
        for (String code : List.of(VALID.replace("build.at", "build.typo"), VALID.replace("'RETURN'", "'INVOKE'"),
                "Java.type('java.lang.System');", "import 'https://example.invalid/module.js';", "while (true) {}",
                VALID.replace("build =>", "async build =>"), VALID.replace("build.cancellable = true;", "build.cancellable = true; return null;"))) {
            Files.writeString(source, code);
            try (var declarations = new MixinDeclarations(root, PIPELINES)) { assertThrows(Exception.class, declarations::loadAll, code); }
        }
        Path outside = root.getParent().resolve(root.getFileName() + "-outside.js");
        try { Files.writeString(outside, VALID); Files.writeString(source, "import '../" + outside.getFileName() + "';");
            try (var declarations = new MixinDeclarations(root, PIPELINES)) { assertThrows(Exception.class, declarations::loadAll); }
        } finally { Files.deleteIfExists(outside); }
    }
    @Test void carrierBytecodeIsExactLazyAndModernArtifactIsAGameLibrary() throws Exception {
        var profile = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
        var hook = new MixinPlan.Hook("demo:health", "demo.Target", "health", "()F", "INJECT", "RETURN", "", "", "", -1, -1, "", "", false, false, true, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var plan = new MixinPlan(MixinPlan.ABI, profile, "b".repeat(64), List.of(hook));
        var target = new ClassWriter(ClassWriter.COMPUTE_MAXS); target.visit(V21, ACC_PUBLIC, "demo/Target", null, "java/lang/Object", null);
        var healthMv = target.visitMethod(ACC_PUBLIC, "health", "()F", null, null);
        healthMv.visitCode(); healthMv.visitInsn(FCONST_1); healthMv.visitInsn(FRETURN); healthMv.visitMaxs(0, 0); healthMv.visitEnd();
        target.visitEnd();
        MixinCarrierWriter.validate(hook, target.toByteArray());
        Path classes = root.resolve("classes/demo"); Files.createDirectories(classes);
        Files.write(classes.resolve("Target.class"), target.toByteArray());
        Path declarations = root.resolve("declarations"); Files.createDirectories(declarations);
        Files.writeString(declarations.resolve("health.mixin.js"), VALID);
        MixinToolMain.main(new String[] {"build", "--source", declarations.toString(), "--classes", root.resolve("classes").toString(),
                "--minecraft", "26.1.2", "--loader", "neoforge", "--loader-version", "26.1.2.71", "--side", "client", "--output", root.resolve("cli-carrier.jar").toString()});
        assertTrue(Files.isRegularFile(root.resolve("cli-carrier.jar")));
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(new MixinPlan.Hook("demo:missing", "demo.Target", "missing", "()F", "INJECT", "HEAD", "", "", "", -1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY), target.toByteArray()));
        var instructions = new ArrayList<String>();
        new ClassReader(MixinCarrierWriter.mixin(plan, hook, "demo/generated/Hook")).accept(new ClassVisitor(ASM9) {
            @Override public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                return new MethodVisitor(ASM9) {
                    public void visitMethodInsn(int opcode, String owner, String method, String descriptor, boolean itf) { instructions.add(method); }
                    public void visitTypeInsn(int opcode, String type) { if (opcode == ANEWARRAY) instructions.add("allocate-args"); }
                };
            }
        }, 0);
        assertTrue(instructions.indexOf("enabled") < instructions.indexOf("allocate-args"));
        assertTrue(instructions.contains("getReturnValue")); assertTrue(instructions.contains("setReturnValue"));
        Path output = root.resolve("carrier.jar"); MixinCarrierWriter.write(output, plan, Map.of("demo.mixin.js", VALID.getBytes(StandardCharsets.UTF_8)));
        try (var jar = new JarFile(output.toFile())) {
            assertNull(jar.getEntry("META-INF/neoforge.mods.toml"));
            assertNull(jar.getEntry("fabric.mod.json"));
            assertNotNull(jar.getEntry("META-INF/nekojs/mixin-plan.json"));
            assertEquals("5", jar.getManifest().getMainAttributes().getValue("NekoJS-Mixin-Format"));
            assertEquals("GAMELIBRARY", jar.getManifest().getMainAttributes().getValue("FMLModType"));
            String config = jar.getManifest().getMainAttributes().getValue("MixinConfigs");
            assertNotNull(jar.getEntry(config));
            assertNotNull(jar.getEntry("nekojs/generated/mixins/p" + plan.hash() + "/BootstrapPlugin.class"));
        }
        assertThrows(FileAlreadyExistsException.class, () -> MixinCarrierWriter.write(output, plan, Map.of()));
    }

    @Test void invokeValidationAndInjectBytecodeRespectTargetAndOrdinal() throws Exception {
        Path source = root.resolve("invoke.mixin.js");
        Files.writeString(source, """
                import {Mixin} from 'nekojs/mixin';
                Mixin.target('demo.Target', target => {
                    target.inject('compute(I)I', 'demo:invoke', build => {
                        build.at = 'INVOKE';
                        build.target = 'Ldemo/Helper;step(I)I';
                        build.ordinal = 1;
                        build.cancellable = true;
                    });
                });
                """);
        MixinPlan.Hook hook;
        try (var declarations = new MixinDeclarations(root, PIPELINES)) {
            declarations.loadAll();
            assertEquals(1, declarations.hooks.size());
            hook = declarations.hooks.getFirst();
        }
        assertEquals("INJECT", hook.kind());
        assertEquals("INVOKE", hook.at());
        assertEquals("Ldemo/Helper;step(I)I", hook.invokeTarget());
        assertEquals(1, hook.ordinal());
        assertEquals(-1, hook.argIndex());

        byte[] targetBytes = targetWithTwoSteps();
        MixinCarrierWriter.validate(hook, targetBytes);
        var allOrdinals = new MixinPlan.Hook("demo:invoke-all", "demo.Target", "compute", "(I)I",
                "INJECT", "INVOKE", "Ldemo/Helper;step(I)I", "", "", -1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        MixinCarrierWriter.validate(allOrdinals, targetBytes);
        var badOrdinal = new MixinPlan.Hook("demo:invoke-oob", "demo.Target", "compute", "(I)I",
                "INJECT", "INVOKE", "Ldemo/Helper;step(I)I", "", "", 2, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(badOrdinal, targetBytes));
        var missingInvoke = new MixinPlan.Hook("demo:invoke-missing", "demo.Target", "compute", "(I)I",
                "INJECT", "INVOKE", "Ldemo/Helper;other(I)I", "", "", -1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(missingInvoke, targetBytes));

        var profile = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
        var plan = new MixinPlan(MixinPlan.ABI, profile, "b".repeat(64), List.of(hook));
        var inspected = inspectBytecode(MixinCarrierWriter.mixin(plan, hook, "demo/generated/InvokeHook"));
        assertEquals("Lorg/spongepowered/asm/mixin/injection/Inject;", inspected.annotationDesc);
        assertTrue(inspected.atIsArray);
        assertEquals("INVOKE", inspected.atValues.get("value"));
        assertEquals("Ldemo/Helper;step(I)I", inspected.atValues.get("target"));
        assertEquals(1, inspected.atValues.get("ordinal"));
        assertEquals(Boolean.TRUE, inspected.annValues.get("cancellable"));
        assertTrue(inspected.calls.contains("setReturnValue"));
        assertFalse(inspected.calls.contains("getReturnValue"));

        var planAll = new MixinPlan(MixinPlan.ABI, profile, "b".repeat(64), List.of(allOrdinals));
        var inspectedAll = inspectBytecode(MixinCarrierWriter.mixin(planAll, allOrdinals, "demo/generated/InvokeAllHook"));
        assertFalse(inspectedAll.atValues.containsKey("ordinal"));
    }

    @Test void modifyArgDeclarationsAndBytecodeHandleHeadAndInvoke() throws Exception {
        Path source = root.resolve("modify.mixin.js");
        Files.writeString(source, """
                import {Mixin} from 'nekojs/mixin';
                Mixin.target('demo.Target', target => {
                    target.modifyArg('compute(I)I', 'demo:mod-invoke', build => {
                        build.at = 'INVOKE';
                        build.target = 'Ldemo/Helper;step(I)I';
                        build.ordinal = 0;
                        build.index = 0;
                    });
                    target.modifyArg('mix(JID)V', 'demo:mod-head', build => {
                        build.at = 'HEAD';
                        build.index = 1;
                    });
                    target.modifyArg('mixStatic(JID)V', 'demo:mod-head-static', build => {
                        build.at = 'HEAD';
                        build.index = 1;
                        build.staticMethod = true;
                    });
                });
                """);
        List<MixinPlan.Hook> hooks;
        try (var declarations = new MixinDeclarations(root, PIPELINES)) {
            declarations.loadAll();
            hooks = List.copyOf(declarations.hooks);
        }
        assertEquals(3, hooks.size());
        var modInvoke = hooks.get(0);
        var modHead = hooks.get(1);
        var modHeadStatic = hooks.get(2);
        assertEquals("MODIFY_ARG", modInvoke.kind());
        assertFalse(modInvoke.cancellable());

        // Reject cancellable on modifyArg and index on inject
        Files.writeString(source, "import {Mixin} from 'nekojs/mixin'; Mixin.target('demo.Target', t => { t.modifyArg('compute(I)I', 'demo:bad', b => { b.cancellable = true; }); });");
        try (var declarations = new MixinDeclarations(root, PIPELINES)) { assertThrows(Exception.class, declarations::loadAll); }
        Files.writeString(source, "import {Mixin} from 'nekojs/mixin'; Mixin.target('demo.Target', t => { t.inject('compute(I)I', 'demo:bad', b => { b.index = 0; }); });");
        try (var declarations = new MixinDeclarations(root, PIPELINES)) { assertThrows(Exception.class, declarations::loadAll); }

        var profile = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
        var plan = new MixinPlan(MixinPlan.ABI, profile, "c".repeat(64), hooks);

        var invokeInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, modInvoke, "demo/generated/ModInvoke"));
        assertEquals("nekojs$modifyArg", invokeInfo.methodName);
        assertEquals("(I)I", invokeInfo.methodDesc);
        assertEquals("Lorg/spongepowered/asm/mixin/injection/ModifyArg;", invokeInfo.annotationDesc);
        assertFalse(invokeInfo.atIsArray);
        assertEquals("INVOKE", invokeInfo.atValues.get("value"));
        assertEquals("Ldemo/Helper;step(I)I", invokeInfo.atValues.get("target"));
        assertEquals(0, invokeInfo.atValues.get("ordinal"));
        assertEquals(0, invokeInfo.annValues.get("index"));
        assertTrue(invokeInfo.calls.contains("enabled"));
        assertTrue(invokeInfo.calls.contains("invoke"));
        assertTrue(invokeInfo.calls.contains("changed"));
        assertTrue(invokeInfo.calls.contains("value"));
        assertTrue(invokeInfo.calls.contains("java/lang/Integer.valueOf"));
        assertTrue(invokeInfo.calls.contains("java/lang/Integer.intValue"));

        var headInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, modHead, "demo/generated/ModHead"));
        assertEquals("nekojs$modifyArg", headInfo.methodName);
        assertEquals("(I)I", headInfo.methodDesc);
        assertEquals("Lorg/spongepowered/asm/mixin/injection/ModifyVariable;", headInfo.annotationDesc);
        assertFalse(headInfo.atIsArray);
        assertEquals("HEAD", headInfo.atValues.get("value"));
        assertFalse(headInfo.atValues.containsKey("target"));
        assertEquals(Boolean.TRUE, headInfo.annValues.get("argsOnly"));
        assertEquals(3, headInfo.annValues.get("index")); // slot 0=this, 1-2=long, 3=int

        var staticInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, modHeadStatic, "demo/generated/ModHeadStatic"));
        assertTrue((staticInfo.methodAccess & ACC_STATIC) != 0);
        assertEquals(2, staticInfo.annValues.get("index")); // slot 0-1=long, 2=int
    }

    @Test void longAndLongArrayBoxingAndUnboxingBytecodeIsValid() {
        var profile = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
        var injectLong = new MixinPlan.Hook("demo:inject-long", "demo.Target", "accept", "(J[J)V",
                "INJECT", "HEAD", "", "", "", -1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var modLong = new MixinPlan.Hook("demo:mod-long", "demo.Target", "accept", "(J[J)V",
                "MODIFY_ARG", "HEAD", "", "", "", -1, 0, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var modLongArray = new MixinPlan.Hook("demo:mod-long-arr", "demo.Target", "accept", "(J[J)V",
                "MODIFY_ARG", "HEAD", "", "", "", -1, 1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var plan = new MixinPlan(MixinPlan.ABI, profile, "d".repeat(64), List.of(injectLong, modLong, modLongArray));

        var injectInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, injectLong, "demo/generated/InjectLong"));
        assertTrue(injectInfo.calls.contains("java/lang/Long.valueOf"));

        var modLongInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, modLong, "demo/generated/ModLong"));
        assertEquals("(J)J", modLongInfo.methodDesc);
        assertTrue(modLongInfo.calls.contains("java/lang/Long.valueOf"));
        assertTrue(modLongInfo.calls.contains("java/lang/Long.longValue"));
        assertTrue(modLongInfo.casts.contains("java/lang/Long"));

        var modArrInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, modLongArray, "demo/generated/ModLongArr"));
        assertEquals("([J)[J", modArrInfo.methodDesc);
        assertFalse(modArrInfo.calls.contains("java/lang/Long.valueOf"));
        assertTrue(modArrInfo.casts.contains("[J"));
        assertEquals(3, modArrInfo.annValues.get("index")); // slot 0=this, 1-2=long, 3=long[]
    }

    @Test void tailFieldReturnOrdinalConstructorAndPriorityHooksWork() throws Exception {
        Path source = root.resolve("advanced.mixin.js");
        Files.writeString(source, """
                import {Mixin} from 'nekojs/mixin';
                Mixin.target('demo.Target', target => {
                    target.inject('health()F', 'demo:tail-ret', build => {
                        build.at = 'TAIL';
                        build.priority = 500;
                    });
                    target.inject('reset()V', 'demo:tail-void', build => {
                        build.at = 'TAIL';
                    });
                    target.inject('branch(Z)I', 'demo:ret-ord', build => {
                        build.at = 'RETURN';
                        build.ordinal = 1;
                        build.cancellable = true;
                    });
                    target.inject('touchField()V', 'demo:field-after', build => {
                        build.at = 'FIELD';
                        build.target = 'Ldemo/Target;hp:I';
                        build.opcode = 'PUTFIELD';
                        build.shift = 'AFTER';
                        build.ordinal = 0;
                    });
                    target.inject('<init>()V', 'demo:ctor-tail', build => {
                        build.at = 'TAIL';
                    });
                });
                """);
        List<MixinPlan.Hook> hooks;
        try (var declarations = new MixinDeclarations(root, PIPELINES)) {
            declarations.loadAll();
            hooks = List.copyOf(declarations.hooks);
        }
        assertEquals(5, hooks.size());
        var tailRet = hooks.get(0);
        var tailVoid = hooks.get(1);
        var retOrd = hooks.get(2);
        var fieldAfter = hooks.get(3);
        var ctorTail = hooks.get(4);
        assertEquals(500, tailRet.priority());
        assertEquals(MixinPlan.DEFAULT_PRIORITY, tailVoid.priority());
        assertEquals("PUTFIELD", fieldAfter.fieldOpcode());
        assertEquals("AFTER", fieldAfter.shift());

        byte[] targetBytes = targetWithFieldsReturnsAndCtor();
        for (var hook : hooks) MixinCarrierWriter.validate(hook, targetBytes);

        // RETURN ordinal out of range
        var badRetOrd = new MixinPlan.Hook("demo:ret-oob", "demo.Target", "branch", "(Z)I",
                "INJECT", "RETURN", "", "", "", 2, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(badRetOrd, targetBytes));

        // FIELD wrong opcode and ordinal out of range
        var wrongFieldOpcode = new MixinPlan.Hook("demo:field-wrong-op", "demo.Target", "touchField", "()V",
                "INJECT", "FIELD", "Ldemo/Target;hp:I", "", "GETFIELD", -1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(wrongFieldOpcode, targetBytes));
        var badFieldOrd = new MixinPlan.Hook("demo:field-oob", "demo.Target", "touchField", "()V",
                "INJECT", "FIELD", "Ldemo/Target;hp:I", "", "PUTFIELD", 1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(badFieldOrd, targetBytes));

        // Constructor rejects HEAD, staticMethod=true, non-void
        Files.writeString(source, "import {Mixin} from 'nekojs/mixin'; Mixin.target('demo.Target', t => { t.inject('<init>()V', 'demo:bad-ctor', b => { b.at = 'HEAD'; }); });");
        try (var declarations = new MixinDeclarations(root, PIPELINES)) { assertThrows(Exception.class, declarations::loadAll); }
        Files.writeString(source, "import {Mixin} from 'nekojs/mixin'; Mixin.target('demo.Target', t => { t.inject('<init>()V', 'demo:bad-ctor2', b => { b.at = 'TAIL'; b.staticMethod = true; }); });");
        try (var declarations = new MixinDeclarations(root, PIPELINES)) { assertThrows(Exception.class, declarations::loadAll); }
        Files.writeString(source, "import {Mixin} from 'nekojs/mixin'; Mixin.target('demo.Target', t => { t.inject('health()F', 'demo:bad-prio', b => { b.priority = -1; }); });");
        try (var declarations = new MixinDeclarations(root, PIPELINES)) { assertThrows(Exception.class, declarations::loadAll); }

        var profile = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
        var plan = new MixinPlan(MixinPlan.ABI, profile, "e".repeat(64), hooks);

        var tailRetInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, tailRet, "demo/generated/TailRet"));
        assertEquals(500, tailRetInfo.mixinValues.get("priority"));
        assertEquals("TAIL", tailRetInfo.atValues.get("value"));
        assertTrue(tailRetInfo.calls.contains("getReturnValue"));

        var tailVoidInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, tailVoid, "demo/generated/TailVoid"));
        assertFalse(tailVoidInfo.mixinValues.containsKey("priority"));
        assertFalse(tailVoidInfo.calls.contains("getReturnValue"));

        var retOrdInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, retOrd, "demo/generated/RetOrd"));
        assertEquals("RETURN", retOrdInfo.atValues.get("value"));
        assertEquals(1, retOrdInfo.atValues.get("ordinal"));
        assertTrue(retOrdInfo.calls.contains("getReturnValue"));
        assertTrue(retOrdInfo.calls.contains("setReturnValue"));

        var fieldInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, fieldAfter, "demo/generated/FieldAfter"));
        assertEquals("FIELD", fieldInfo.atValues.get("value"));
        assertEquals("Ldemo/Target;hp:I", fieldInfo.atValues.get("target"));
        assertEquals(PUTFIELD, fieldInfo.atValues.get("opcode"));
        assertEquals("Lorg/spongepowered/asm/mixin/injection/At$Shift;:AFTER", fieldInfo.atEnumValues.get("shift"));
        assertEquals(0, fieldInfo.atValues.get("ordinal"));
    }

    @Test void modifyConstantValidationAndBytecodeCoverAllFiveTypes() throws Exception {
        Path source = root.resolve("constants.mixin.js");
        Files.writeString(source, """
                import {Mixin} from 'nekojs/mixin';
                Mixin.target('demo.Target', target => {
                    target.modifyConstant('constants()V', 'demo:const-int', build => {
                        build.intValue = 42;
                    });
                    target.modifyConstant('constants()V', 'demo:const-long', build => {
                        build.longValue = 9999999999n;
                    });
                    target.modifyConstant('constants()V', 'demo:const-float', build => {
                        build.floatValue = 3.5;
                    });
                    target.modifyConstant('constants()V', 'demo:const-double', build => {
                        build.doubleValue = 2.75;
                    });
                    target.modifyConstant('constants()V', 'demo:const-string', build => {
                        build.stringValue = 'hello';
                        build.ordinal = 1;
                    });
                });
                """);
        List<MixinPlan.Hook> hooks;
        try (var declarations = new MixinDeclarations(root, PIPELINES)) {
            declarations.loadAll();
            hooks = List.copyOf(declarations.hooks);
        }
        assertEquals(5, hooks.size());
        byte[] targetBytes = targetWithConstants();
        for (var hook : hooks) MixinCarrierWriter.validate(hook, targetBytes);

        // Also validate iconst/lconst/fconst/dconst/sipush/ldc-int
        for (var extra : List.of(
                new MixinPlan.Hook("demo:c-iconst", "demo.Target", "constants", "()V", "MODIFY_CONSTANT", "CONSTANT", "", "", "", -1, -1, "I", "5", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY),
                new MixinPlan.Hook("demo:c-sipush", "demo.Target", "constants", "()V", "MODIFY_CONSTANT", "CONSTANT", "", "", "", -1, -1, "I", "1000", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY),
                new MixinPlan.Hook("demo:c-ldcint", "demo.Target", "constants", "()V", "MODIFY_CONSTANT", "CONSTANT", "", "", "", -1, -1, "I", "100000", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY),
                new MixinPlan.Hook("demo:c-lconst", "demo.Target", "constants", "()V", "MODIFY_CONSTANT", "CONSTANT", "", "", "", -1, -1, "J", "1", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY),
                new MixinPlan.Hook("demo:c-fconst", "demo.Target", "constants", "()V", "MODIFY_CONSTANT", "CONSTANT", "", "", "", -1, -1, "F", "2.0", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY),
                new MixinPlan.Hook("demo:c-dconst", "demo.Target", "constants", "()V", "MODIFY_CONSTANT", "CONSTANT", "", "", "", -1, -1, "D", "1.0", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY))) {
            MixinCarrierWriter.validate(extra, targetBytes);
        }

        // Missing constant and out-of-range ordinal rejected
        var missingConst = new MixinPlan.Hook("demo:c-missing", "demo.Target", "constants", "()V", "MODIFY_CONSTANT", "CONSTANT", "", "", "", -1, -1, "I", "999", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(missingConst, targetBytes));
        var badConstOrd = new MixinPlan.Hook("demo:c-oob", "demo.Target", "constants", "()V", "MODIFY_CONSTANT", "CONSTANT", "", "", "", 2, -1, "Ljava/lang/String;", "hello", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(badConstOrd, targetBytes));

        // Declaration rejections: none set, multiple set, non-finite float/double, wrong type
        for (String bad : List.of(
                "import {Mixin} from 'nekojs/mixin'; Mixin.target('demo.Target', t => { t.modifyConstant('constants()V', 'demo:none', b => {}); });",
                "import {Mixin} from 'nekojs/mixin'; Mixin.target('demo.Target', t => { t.modifyConstant('constants()V', 'demo:two', b => { b.intValue = 1; b.stringValue = 'a'; }); });",
                "import {Mixin} from 'nekojs/mixin'; Mixin.target('demo.Target', t => { t.modifyConstant('constants()V', 'demo:inf', b => { b.floatValue = Infinity; }); });",
                "import {Mixin} from 'nekojs/mixin'; Mixin.target('demo.Target', t => { t.modifyConstant('constants()V', 'demo:nan', b => { b.doubleValue = NaN; }); });",
                "import {Mixin} from 'nekojs/mixin'; Mixin.target('demo.Target', t => { t.modifyConstant('constants()V', 'demo:badtype', b => { b.intValue = '42'; }); });")) {
            Files.writeString(source, bad);
            try (var declarations = new MixinDeclarations(root, PIPELINES)) { assertThrows(Exception.class, declarations::loadAll, bad); }
        }

        var profile = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
        var plan = new MixinPlan(MixinPlan.ABI, profile, "f".repeat(64), hooks);

        var intInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, hooks.get(0), "demo/generated/ConstInt"));
        assertEquals("nekojs$modifyConstant", intInfo.methodName);
        assertEquals("(I)I", intInfo.methodDesc);
        assertEquals("Lorg/spongepowered/asm/mixin/injection/ModifyConstant;", intInfo.annotationDesc);
        assertEquals(42, intInfo.constantValues.get("intValue"));
        assertFalse(intInfo.constantValues.containsKey("ordinal"));
        assertTrue(intInfo.calls.contains("java/lang/Integer.valueOf"));
        assertTrue(intInfo.calls.contains("java/lang/Integer.intValue"));

        var longInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, hooks.get(1), "demo/generated/ConstLong"));
        assertEquals("(J)J", longInfo.methodDesc);
        assertEquals(9999999999L, longInfo.constantValues.get("longValue"));
        assertTrue(longInfo.calls.contains("java/lang/Long.longValue"));

        var floatInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, hooks.get(2), "demo/generated/ConstFloat"));
        assertEquals("(F)F", floatInfo.methodDesc);
        assertEquals(3.5f, floatInfo.constantValues.get("floatValue"));
        assertTrue(floatInfo.calls.contains("java/lang/Float.floatValue"));

        var doubleInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, hooks.get(3), "demo/generated/ConstDouble"));
        assertEquals("(D)D", doubleInfo.methodDesc);
        assertEquals(2.75d, doubleInfo.constantValues.get("doubleValue"));
        assertTrue(doubleInfo.calls.contains("java/lang/Double.doubleValue"));

        var strInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, hooks.get(4), "demo/generated/ConstString"));
        assertEquals("(Ljava/lang/String;)Ljava/lang/String;", strInfo.methodDesc);
        assertEquals("hello", strInfo.constantValues.get("stringValue"));
        assertEquals(1, strInfo.constantValues.get("ordinal"));
        assertTrue(strInfo.casts.contains("java/lang/String"));
    }

    @Test void redirectValidationAndBytecodeCoverVirtualStaticInterfaceVoidAndRejectInvokespecial() throws Exception {
        Path source = root.resolve("redirect.mixin.js");
        Files.writeString(source, """
                import {Mixin} from 'nekojs/mixin';
                Mixin.target('demo.Target', target => {
                    target.redirect('dispatch(Ldemo/Helper;Ldemo/IHelper;)I', 'demo:redir-virtual', build => {
                        build.target = 'Ldemo/Helper;calc(I)I';
                    });
                    target.redirect('dispatch(Ldemo/Helper;Ldemo/IHelper;)I', 'demo:redir-virtual-void', build => {
                        build.target = 'Ldemo/Helper;notify(Ljava/lang/String;)V';
                    });
                    target.redirect('dispatch(Ldemo/Helper;Ldemo/IHelper;)I', 'demo:redir-static', build => {
                        build.target = 'Ldemo/Helper;step(I)I';
                        build.invokeStatic = true;
                        build.ordinal = 1;
                    });
                    target.redirect('dispatch(Ldemo/Helper;Ldemo/IHelper;)I', 'demo:redir-iface', build => {
                        build.target = 'Ldemo/IHelper;ping(J)V';
                        build.invokeInterface = true;
                    });
                });
                """);
        List<MixinPlan.Hook> hooks;
        try (var declarations = new MixinDeclarations(root, PIPELINES)) {
            declarations.loadAll();
            hooks = List.copyOf(declarations.hooks);
        }
        assertEquals(4, hooks.size());
        byte[] targetBytes = targetWithRedirectCalls();
        byte[] helperBytes = classWithMethods("demo/Helper", "java/lang/Object", ACC_PUBLIC, cw -> {
            var calc = cw.visitMethod(ACC_PUBLIC, "calc", "(I)I", null, null);
            calc.visitCode(); calc.visitVarInsn(ILOAD, 1); calc.visitInsn(IRETURN); calc.visitMaxs(0, 0); calc.visitEnd();
            var notify = cw.visitMethod(ACC_PUBLIC, "notify", "(Ljava/lang/String;)V", null, null);
            notify.visitCode(); notify.visitInsn(RETURN); notify.visitMaxs(0, 0); notify.visitEnd();
        });
        MixinCompiler.TargetBytes helperResolver = name -> {
            if ("demo.Helper".equals(name)) return helperBytes;
            throw new IllegalArgumentException("Missing class: " + name);
        };
        for (var hook : hooks) MixinCarrierWriter.validate(hook, targetBytes, helperResolver);

        // INVOKESPECIAL rejection
        var specialHook = new MixinPlan.Hook("demo:redir-special", "demo.Target", "dispatch", "(Ldemo/Helper;Ldemo/IHelper;)I",
                "REDIRECT", "INVOKE", "Ldemo/Target;secret()V", "", "", -1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var specialErr = assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(specialHook, targetBytes));
        assertTrue(specialErr.getMessage().contains("INVOKESPECIAL"));

        // invokeStatic mismatch (both directions)
        var staticMismatch1 = new MixinPlan.Hook("demo:redir-sm1", "demo.Target", "dispatch", "(Ldemo/Helper;Ldemo/IHelper;)I",
                "REDIRECT", "INVOKE", "Ldemo/Helper;step(I)I", "", "", -1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(staticMismatch1, targetBytes));
        var staticMismatch2 = new MixinPlan.Hook("demo:redir-sm2", "demo.Target", "dispatch", "(Ldemo/Helper;Ldemo/IHelper;)I",
                "REDIRECT", "INVOKE", "Ldemo/Helper;calc(I)I", "", "", -1, -1, "", "", true, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(staticMismatch2, targetBytes));

        // invokeInterface mismatch (both directions)
        var ifaceMismatch1 = new MixinPlan.Hook("demo:redir-im1", "demo.Target", "dispatch", "(Ldemo/Helper;Ldemo/IHelper;)I",
                "REDIRECT", "INVOKE", "Ldemo/IHelper;ping(J)V", "", "", -1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(ifaceMismatch1, targetBytes));
        var ifaceMismatch2 = new MixinPlan.Hook("demo:redir-im2", "demo.Target", "dispatch", "(Ldemo/Helper;Ldemo/IHelper;)I",
                "REDIRECT", "INVOKE", "Ldemo/Helper;calc(I)I", "", "", -1, -1, "", "", false, true, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(ifaceMismatch2, targetBytes));

        var profile = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
        var plan = new MixinPlan(MixinPlan.ABI, profile, "1".repeat(64), hooks);

        var virtInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, hooks.get(0), "demo/generated/RedirVirt"));
        assertEquals("nekojs$redirect", virtInfo.methodName);
        assertEquals("(Ldemo/Helper;I)I", virtInfo.methodDesc);
        assertEquals("Lorg/spongepowered/asm/mixin/injection/Redirect;", virtInfo.annotationDesc);
        assertFalse(virtInfo.atIsArray);
        assertEquals("INVOKE", virtInfo.atValues.get("value"));
        assertEquals("Ldemo/Helper;calc(I)I", virtInfo.atValues.get("target"));
        assertTrue(virtInfo.calls.contains("value"));
        assertTrue(virtInfo.callOpcodes.contains(INVOKEVIRTUAL + ":demo/Helper.calc:false"));

        var virtVoidInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, hooks.get(1), "demo/generated/RedirVirtVoid"));
        assertEquals("(Ldemo/Helper;Ljava/lang/String;)V", virtVoidInfo.methodDesc);
        assertFalse(virtVoidInfo.calls.contains("value"));
        assertTrue(virtVoidInfo.callOpcodes.contains(INVOKEVIRTUAL + ":demo/Helper.notify:false"));

        var staticInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, hooks.get(2), "demo/generated/RedirStatic"));
        assertEquals("(I)I", staticInfo.methodDesc);
        assertEquals(1, staticInfo.atValues.get("ordinal"));
        assertTrue(staticInfo.calls.contains("value"));
        assertTrue(staticInfo.callOpcodes.contains(INVOKESTATIC + ":demo/Helper.step:false"));

        var ifaceInfo = inspectBytecode(MixinCarrierWriter.mixin(plan, hooks.get(3), "demo/generated/RedirIface"));
        assertEquals("(Ldemo/IHelper;J)V", ifaceInfo.methodDesc);
        assertFalse(ifaceInfo.calls.contains("value"));
        assertTrue(ifaceInfo.callOpcodes.contains(INVOKEINTERFACE + ":demo/IHelper.ping:true"));
    }

    @Test void redirectRejectsCrossPackageProtectedSuperclassCallsAndAllowsValidProtectedCalls() throws Exception {
        byte[] pkgABase = classWithMethods("pkga/Base", "java/lang/Object", ACC_PUBLIC, cw -> {
            var prot = cw.visitMethod(ACC_PROTECTED, "secret", "()V", null, null);
            prot.visitCode(); prot.visitInsn(RETURN); prot.visitMaxs(0, 0); prot.visitEnd();
            var pub = cw.visitMethod(ACC_PUBLIC, "open", "()V", null, null);
            pub.visitCode(); pub.visitInsn(RETURN); pub.visitMaxs(0, 0); pub.visitEnd();
        });
        byte[] pkgBMid = classWithMethods("pkgb/Mid", "pkga/Base", ACC_PUBLIC, cw -> {});
        byte[] pkgBBase = classWithMethods("pkgb/Base", "java/lang/Object", ACC_PUBLIC, cw -> {
            var prot = cw.visitMethod(ACC_PROTECTED, "localSecret", "()V", null, null);
            prot.visitCode(); prot.visitInsn(RETURN); prot.visitMaxs(0, 0); prot.visitEnd();
        });
        byte[] pkgCSubSub = classWithMethods("pkgc/SubSub", "pkgb/Sub", ACC_PUBLIC, cw -> {});
        byte[] pkgBSub = classWithMethods("pkgb/Sub", "pkgb/Mid", ACC_PUBLIC, cw -> {
            var mv = cw.visitMethod(ACC_PUBLIC, "run", "(Lpkgb/Base;Lpkgc/SubSub;)V", null, null);
            mv.visitCode();
            mv.visitVarInsn(ALOAD, 0);
            mv.visitMethodInsn(INVOKEVIRTUAL, "pkga/Base", "secret", "()V", false);
            mv.visitVarInsn(ALOAD, 0);
            mv.visitMethodInsn(INVOKEVIRTUAL, "pkgb/Mid", "secret", "()V", false);
            mv.visitVarInsn(ALOAD, 0);
            mv.visitMethodInsn(INVOKEVIRTUAL, "pkga/Base", "open", "()V", false);
            mv.visitVarInsn(ALOAD, 0);
            mv.visitMethodInsn(INVOKEVIRTUAL, "pkgb/Sub", "secret", "()V", false);
            mv.visitVarInsn(ALOAD, 1);
            mv.visitMethodInsn(INVOKEVIRTUAL, "pkgb/Base", "localSecret", "()V", false);
            mv.visitVarInsn(ALOAD, 2);
            mv.visitMethodInsn(INVOKEVIRTUAL, "pkgc/SubSub", "secret", "()V", false);
            mv.visitInsn(RETURN);
            mv.visitMaxs(0, 0); mv.visitEnd();
        });

        Map<String, byte[]> classes = Map.of(
                "pkga.Base", pkgABase,
                "pkgb.Mid", pkgBMid,
                "pkgb.Base", pkgBBase,
                "pkgb.Sub", pkgBSub,
                "pkgc.SubSub", pkgCSubSub);
        MixinCompiler.TargetBytes resolver = name -> {
            byte[] b = classes.get(name);
            if (b == null) throw new IllegalArgumentException("Missing class: " + name);
            return b;
        };

        // Direct cross-package protected superclass owner must be rejected
        var crossPkgDirect = new MixinPlan.Hook("demo:cross-direct", "pkgb.Sub", "run", "(Lpkgb/Base;Lpkgc/SubSub;)V",
                "REDIRECT", "INVOKE", "Lpkga/Base;secret()V", "", "", -1, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var err1 = assertThrows(IllegalArgumentException.class,
                () -> MixinCarrierWriter.validate(crossPkgDirect, pkgBSub, resolver));
        assertTrue(err1.getMessage().contains("protected"));

        // Same-package intermediate superclass inheriting cross-package protected method must be rejected
        var crossPkgInherited = new MixinPlan.Hook("demo:cross-inherited", "pkgb.Sub", "run", "(Lpkgb/Base;Lpkgc/SubSub;)V",
                "REDIRECT", "INVOKE", "Lpkgb/Mid;secret()V", "", "", -1, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var err2 = assertThrows(IllegalArgumentException.class,
                () -> MixinCarrierWriter.validate(crossPkgInherited, pkgBSub, resolver));
        assertTrue(err2.getMessage().contains("protected"));

        // Cross-package public superclass method is allowed
        var crossPkgPublic = new MixinPlan.Hook("demo:cross-public", "pkgb.Sub", "run", "(Lpkgb/Base;Lpkgc/SubSub;)V",
                "REDIRECT", "INVOKE", "Lpkga/Base;open()V", "", "", -1, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        MixinCarrierWriter.validate(crossPkgPublic, pkgBSub, resolver);

        // Self-typed invocation owner (pkgb/Sub) is assignable to CurrentClass and is allowed
        var selfOwner = new MixinPlan.Hook("demo:self-owner", "pkgb.Sub", "run", "(Lpkgb/Base;Lpkgc/SubSub;)V",
                "REDIRECT", "INVOKE", "Lpkgb/Sub;secret()V", "", "", -1, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        MixinCarrierWriter.validate(selfOwner, pkgBSub, resolver);

        // Same-package protected method is allowed
        var samePkgProtected = new MixinPlan.Hook("demo:same-pkg", "pkgb.Sub", "run", "(Lpkgb/Base;Lpkgc/SubSub;)V",
                "REDIRECT", "INVOKE", "Lpkgb/Base;localSecret()V", "", "", -1, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        MixinCarrierWriter.validate(samePkgProtected, pkgBSub, resolver);

        // Subclass receiver owner (pkgc/SubSub extends pkgb/Sub) is assignable to CurrentClass and is allowed
        var subtypeOwner = new MixinPlan.Hook("demo:subtype-owner", "pkgb.Sub", "run", "(Lpkgb/Base;Lpkgc/SubSub;)V",
                "REDIRECT", "INVOKE", "Lpkgc/SubSub;secret()V", "", "", -1, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        MixinCarrierWriter.validate(subtypeOwner, pkgBSub, resolver);
    }

    @Test void redirectRejectsUnresolvedOwnerOrAncestorHierarchyFailClosed() {
        byte[] pkgBMid = classWithMethods("pkgb/Mid", "pkga/MissingBase", ACC_PUBLIC, cw -> {});
        byte[] pkgCSubSub = classWithMethods("pkgc/SubSub", "pkgb/Sub", ACC_PUBLIC, cw -> {});
        byte[] pkgBSub = classWithMethods("pkgb/Sub", "pkgb/Mid", ACC_PUBLIC, cw -> {
            var mv = cw.visitMethod(ACC_PUBLIC, "run", "(Lpkga/MissingOwner;Lpkgc/SubSub;)V", null, null);
            mv.visitCode();
            mv.visitVarInsn(ALOAD, 1);
            mv.visitMethodInsn(INVOKEVIRTUAL, "pkga/MissingOwner", "secret", "()V", false);
            mv.visitVarInsn(ALOAD, 0);
            mv.visitMethodInsn(INVOKEVIRTUAL, "pkgb/Mid", "secret", "()V", false);
            mv.visitVarInsn(ALOAD, 0);
            mv.visitMethodInsn(INVOKEVIRTUAL, "pkgb/Sub", "secret", "()V", false);
            mv.visitVarInsn(ALOAD, 2);
            mv.visitMethodInsn(INVOKEVIRTUAL, "pkgc/SubSub", "secret", "()V", false);
            mv.visitInsn(RETURN);
            mv.visitMaxs(0, 0); mv.visitEnd();
        });

        Map<String, byte[]> partialClasses = Map.of(
                "pkgb.Mid", pkgBMid,
                "pkgb.Sub", pkgBSub,
                "pkgc.SubSub", pkgCSubSub);
        MixinCompiler.TargetBytes partialResolver = name -> {
            byte[] b = partialClasses.get(name);
            if (b == null) throw new IllegalArgumentException("Missing class: " + name);
            return b;
        };

        // Unresolved invocation owner (owner != target) must fail closed
        var missingOwner = new MixinPlan.Hook("demo:missing-owner", "pkgb.Sub", "run", "(Lpkga/MissingOwner;Lpkgc/SubSub;)V",
                "REDIRECT", "INVOKE", "Lpkga/MissingOwner;secret()V", "", "", -1, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var ownerErr = assertThrows(IllegalArgumentException.class,
                () -> MixinCarrierWriter.validate(missingOwner, pkgBSub, partialResolver));
        assertTrue(ownerErr.getMessage().contains("pkga.MissingOwner"));

        // Resolved owner whose superclass is missing before finding method must fail closed
        var missingAncestor = new MixinPlan.Hook("demo:missing-ancestor", "pkgb.Sub", "run", "(Lpkga/MissingOwner;Lpkgc/SubSub;)V",
                "REDIRECT", "INVOKE", "Lpkgb/Mid;secret()V", "", "", -1, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var ancestorErr = assertThrows(IllegalArgumentException.class,
                () -> MixinCarrierWriter.validate(missingAncestor, pkgBSub, partialResolver));
        assertTrue(ancestorErr.getMessage().contains("pkga.MissingBase"));

        // Same class (owner == target) remains valid without walking missing ancestors
        var selfOwner = new MixinPlan.Hook("demo:self-missing-ancestor", "pkgb.Sub", "run", "(Lpkga/MissingOwner;Lpkgc/SubSub;)V",
                "REDIRECT", "INVOKE", "Lpkgb/Sub;secret()V", "", "", -1, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        MixinCarrierWriter.validate(selfOwner, pkgBSub, partialResolver);

        // Provable subclass of target (pkgc/SubSub -> pkgb/Sub) remains valid even if target's ancestor is missing
        var subtypeOwner = new MixinPlan.Hook("demo:subtype-missing-ancestor", "pkgb.Sub", "run", "(Lpkga/MissingOwner;Lpkgc/SubSub;)V",
                "REDIRECT", "INVOKE", "Lpkgc/SubSub;secret()V", "", "", -1, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        MixinCarrierWriter.validate(subtypeOwner, pkgBSub, partialResolver);
    }

    @Test void constructorRejectsModifyConstantCancellableAndInvokeOrFieldPoints() throws Exception {
        // Constructor hooks cannot modify constants.
        assertThrows(IllegalArgumentException.class, () -> new MixinPlan.Hook(
                "demo:ctor-const", "demo.Target", "<init>", "()V",
                "MODIFY_CONSTANT", "CONSTANT", "", "", "", -1, -1, "I", "1",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY));

        // Even at TAIL and RETURN, constructor hooks must not be cancellable.
        assertThrows(IllegalArgumentException.class, () -> new MixinPlan.Hook(
                "demo:ctor-cancel-tail", "demo.Target", "<init>", "()V",
                "INJECT", "TAIL", "", "", "", -1, -1, "", "",
                false, false, true, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY));
        assertThrows(IllegalArgumentException.class, () -> new MixinPlan.Hook(
                "demo:ctor-cancel-return", "demo.Target", "<init>", "()V",
                "INJECT", "RETURN", "", "", "", -1, -1, "", "",
                false, false, true, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY));

        // Constructors reject INVOKE and FIELD targets, including MODIFY_ARG and REDIRECT hooks.
        assertThrows(IllegalArgumentException.class, () -> new MixinPlan.Hook(
                "demo:ctor-invoke", "demo.Target", "<init>", "()V",
                "INJECT", "INVOKE", "Ldemo/Helper;step(I)I", "", "", -1, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY));
        assertThrows(IllegalArgumentException.class, () -> new MixinPlan.Hook(
                "demo:ctor-field", "demo.Target", "<init>", "()V",
                "INJECT", "FIELD", "Ldemo/Target;hp:I", "", "PUTFIELD", -1, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY));
        assertThrows(IllegalArgumentException.class, () -> new MixinPlan.Hook(
                "demo:ctor-modarg", "demo.Target", "<init>", "()V",
                "MODIFY_ARG", "INVOKE", "Ldemo/Helper;step(I)I", "", "", -1, 0, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY));
        assertThrows(IllegalArgumentException.class, () -> new MixinPlan.Hook(
                "demo:ctor-redirect", "demo.Target", "<init>", "()V",
                "REDIRECT", "INVOKE", "Ldemo/Helper;step(I)I", "", "", -1, -1, "", "",
                true, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY));

        // Non-cancellable TAIL and RETURN on <init> remain valid
        byte[] targetBytes = targetWithFieldsReturnsAndCtor();
        var ctorTail = new MixinPlan.Hook(
                "demo:ctor-tail-ok", "demo.Target", "<init>", "()V",
                "INJECT", "TAIL", "", "", "", -1, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var ctorReturn = new MixinPlan.Hook(
                "demo:ctor-ret-ok", "demo.Target", "<init>", "()V",
                "INJECT", "RETURN", "", "", "", -1, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        MixinCarrierWriter.validate(ctorTail, targetBytes);
        MixinCarrierWriter.validate(ctorReturn, targetBytes);
    }

    @Test void preflightRejectsThrowOnlyReturnTailAndOutOfBoundsShiftedInvokeOrField() {
        byte[] targetBytes = classWithMethods("demo/EdgeTarget", "java/lang/Object", ACC_PUBLIC, cw -> {
            // Throw-only method: no FRETURN instruction
            var alwaysThrow = cw.visitMethod(ACC_PUBLIC, "alwaysThrow", "()F", null, null);
            alwaysThrow.visitCode();
            alwaysThrow.visitTypeInsn(NEW, "java/lang/UnsupportedOperationException");
            alwaysThrow.visitInsn(DUP);
            alwaysThrow.visitMethodInsn(INVOKESPECIAL, "java/lang/UnsupportedOperationException", "<init>", "()V", false);
            alwaysThrow.visitInsn(ATHROW);
            alwaysThrow.visitMaxs(0, 0); alwaysThrow.visitEnd();

            // INVOKESTATIC at instruction index 0 (single match)
            var invokeAtZero = cw.visitMethod(ACC_PUBLIC | ACC_STATIC, "invokeAtZero", "()I", null, null);
            invokeAtZero.visitCode();
            invokeAtZero.visitMethodInsn(INVOKESTATIC, "demo/Helper", "zero", "()I", false);
            invokeAtZero.visitInsn(IRETURN);
            invokeAtZero.visitMaxs(0, 0); invokeAtZero.visitEnd();

            // Two INVOKESTATIC matches: ordinal 0 at index 0, ordinal 1 at index 2
            var twoInvokes = cw.visitMethod(ACC_PUBLIC | ACC_STATIC, "twoInvokes", "()I", null, null);
            twoInvokes.visitCode();
            twoInvokes.visitMethodInsn(INVOKESTATIC, "demo/Helper", "zero", "()I", false);
            twoInvokes.visitInsn(POP);
            twoInvokes.visitMethodInsn(INVOKESTATIC, "demo/Helper", "zero", "()I", false);
            twoInvokes.visitInsn(IRETURN);
            twoInvokes.visitMaxs(0, 0); twoInvokes.visitEnd();

            // GETSTATIC at instruction index 0
            var fieldAtZero = cw.visitMethod(ACC_PUBLIC | ACC_STATIC, "fieldAtZero", "()I", null, null);
            fieldAtZero.visitCode();
            fieldAtZero.visitFieldInsn(GETSTATIC, "demo/Helper", "count", "I");
            fieldAtZero.visitInsn(IRETURN);
            fieldAtZero.visitMaxs(0, 0); fieldAtZero.visitEnd();
        });

        // Throw-only method fails both TAIL and unqualified RETURN
        var tailThrow = new MixinPlan.Hook("demo:tail-throw", "demo.EdgeTarget", "alwaysThrow", "()F",
                "INJECT", "TAIL", "", "", "", -1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var returnThrow = new MixinPlan.Hook("demo:ret-throw", "demo.EdgeTarget", "alwaysThrow", "()F",
                "INJECT", "RETURN", "", "", "", -1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(tailThrow, targetBytes));
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(returnThrow, targetBytes));

        // INVOKE at index 0 with BEFORE shift fails when it is the only match
        var invokeZeroBefore = new MixinPlan.Hook("demo:inv0-before", "demo.EdgeTarget", "invokeAtZero", "()I",
                "INJECT", "INVOKE", "Ldemo/Helper;zero()I", "BEFORE", "", -1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, true, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(invokeZeroBefore, targetBytes));

        // INVOKE with 2 matches: ordinal 0 + BEFORE fails, ordinal 1 + BEFORE passes, unqualified + BEFORE passes
        var twoOrd0Before = new MixinPlan.Hook("demo:two-ord0-before", "demo.EdgeTarget", "twoInvokes", "()I",
                "INJECT", "INVOKE", "Ldemo/Helper;zero()I", "BEFORE", "", 0, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, true, MixinPlan.DEFAULT_PRIORITY);
        var twoOrd1Before = new MixinPlan.Hook("demo:two-ord1-before", "demo.EdgeTarget", "twoInvokes", "()I",
                "INJECT", "INVOKE", "Ldemo/Helper;zero()I", "BEFORE", "", 1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, true, MixinPlan.DEFAULT_PRIORITY);
        var twoAllBefore = new MixinPlan.Hook("demo:two-all-before", "demo.EdgeTarget", "twoInvokes", "()I",
                "INJECT", "INVOKE", "Ldemo/Helper;zero()I", "BEFORE", "", -1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, true, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(twoOrd0Before, targetBytes));
        MixinCarrierWriter.validate(twoOrd1Before, targetBytes);
        MixinCarrierWriter.validate(twoAllBefore, targetBytes);

        // FIELD at index 0 with BEFORE fails, AFTER succeeds
        var fieldZeroBefore = new MixinPlan.Hook("demo:fld0-before", "demo.EdgeTarget", "fieldAtZero", "()I",
                "INJECT", "FIELD", "Ldemo/Helper;count:I", "BEFORE", "GETSTATIC", -1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, true, MixinPlan.DEFAULT_PRIORITY);
        var fieldZeroAfter = new MixinPlan.Hook("demo:fld0-after", "demo.EdgeTarget", "fieldAtZero", "()I",
                "INJECT", "FIELD", "Ldemo/Helper;count:I", "AFTER", "GETSTATIC", -1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, true, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(fieldZeroBefore, targetBytes));
        MixinCarrierWriter.validate(fieldZeroAfter, targetBytes);
    }

    @Test void interfaceTargetsAndOverlappingReplacementSitesAreRejected() throws Exception {
        byte[] ifaceBytes = classWithMethods("demo/IfaceTarget", "java/lang/Object", ACC_PUBLIC | ACC_INTERFACE | ACC_ABSTRACT, cw -> {
            var mv = cw.visitMethod(ACC_PUBLIC, "defaultMethod", "()I", null, null);
            mv.visitCode(); mv.visitInsn(ICONST_1); mv.visitInsn(IRETURN); mv.visitMaxs(0, 0); mv.visitEnd();
        });
        var ifaceHook = new MixinPlan.Hook("demo:iface", "demo.IfaceTarget", "defaultMethod", "()I",
                "INJECT", "HEAD", "", "", "", -1, -1, "", "", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var ifaceErr = assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(ifaceHook, ifaceBytes));
        assertTrue(ifaceErr.getMessage().contains("Interface targets"));

        // Static overlap detection in MixinPlan
        var profile = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
        var redirAll = new MixinPlan.Hook("demo:r-all", "demo.Target", "compute", "(I)I",
                "REDIRECT", "INVOKE", "Ldemo/Helper;step(I)I", "", "", -1, -1, "", "", true, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var redir0 = new MixinPlan.Hook("demo:r-0", "demo.Target", "compute", "(I)I",
                "REDIRECT", "INVOKE", "Ldemo/Helper;step(I)I", "", "", 0, -1, "", "", true, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var redir1 = new MixinPlan.Hook("demo:r-1", "demo.Target", "compute", "(I)I",
                "REDIRECT", "INVOKE", "Ldemo/Helper;step(I)I", "", "", 1, -1, "", "", true, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> new MixinPlan(MixinPlan.ABI, profile, "a".repeat(64), List.of(redirAll, redir0)));
        assertDoesNotThrow(() -> new MixinPlan(MixinPlan.ABI, profile, "a".repeat(64), List.of(redir0, redir1)));

        var constA = new MixinPlan.Hook("demo:c-a", "demo.Target", "constants", "()V",
                "MODIFY_CONSTANT", "CONSTANT", "", "", "", -1, -1, "F", "3.5", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var constB = new MixinPlan.Hook("demo:c-b", "demo.Target", "constants", "()V",
                "MODIFY_CONSTANT", "CONSTANT", "", "", "", 0, -1, "F", "3.50", false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> new MixinPlan(MixinPlan.ABI, profile, "a".repeat(64), List.of(constA, constB)));

        // Compiler-level overlap detection on exact bytecode instruction indices
        Path overlapDir = Files.createTempDirectory(root, "overlap-");
        Files.writeString(overlapDir.resolve("overlap.mixin.js"), """
                import {Mixin} from 'nekojs/mixin';
                Mixin.target('demo.Target', target => {
                    target.redirect('compute(I)I', 'demo:redir-a', build => {
                        build.target = 'Ldemo/Helper;step(I)I';
                        build.invokeStatic = true;
                        build.ordinal = 0;
                    });
                    target.redirect('compute(I)I', 'demo:redir-b', build => {
                        build.target = 'Ldemo/Helper;step(I)I';
                        build.invokeStatic = true;
                    });
                });
                """);
        var overlapErr = assertThrows(IllegalArgumentException.class,
                () -> MixinCompiler.compile(overlapDir, profile, name -> targetWithTwoSteps(), LanguagePipelineSelection.bundled()));
        assertTrue(overlapErr.getMessage().contains("Overlapping"));

        // Distinct ordinals compile cleanly
        Path distinctDir = Files.createTempDirectory(root, "distinct-");
        Files.writeString(distinctDir.resolve("distinct.mixin.js"), """
                import {Mixin} from 'nekojs/mixin';
                Mixin.target('demo.Target', target => {
                    target.redirect('compute(I)I', 'demo:redir-0', build => {
                        build.target = 'Ldemo/Helper;step(I)I';
                        build.invokeStatic = true;
                        build.ordinal = 0;
                    });
                    target.redirect('compute(I)I', 'demo:redir-1', build => {
                        build.target = 'Ldemo/Helper;step(I)I';
                        build.invokeStatic = true;
                        build.ordinal = 1;
                    });
                });
                """);
        var compiled = MixinCompiler.compile(distinctDir, profile, name -> targetWithTwoSteps(), LanguagePipelineSelection.bundled());
        assertEquals(2, compiled.plan().hooks().size());
    }

    @Test void redirectValidatesShapeOnlyOnSelectedOrdinal() {
        byte[] targetBytes = classWithMethods("demo/MixedTarget", "java/lang/Object", ACC_PUBLIC, cw -> {
            var mv = cw.visitMethod(ACC_PUBLIC, "mixed", "(Ldemo/Super;)V", null, null);
            mv.visitCode();
            // Match #0: INVOKESPECIAL (e.g. super.foo())
            mv.visitVarInsn(ALOAD, 0);
            mv.visitMethodInsn(INVOKESPECIAL, "demo/Super", "foo", "()V", false);
            // Match #1: INVOKEVIRTUAL (e.g. other.foo())
            mv.visitVarInsn(ALOAD, 1);
            mv.visitMethodInsn(INVOKEVIRTUAL, "demo/Super", "foo", "()V", false);
            mv.visitInsn(RETURN);
            mv.visitMaxs(0, 0); mv.visitEnd();
        });

        byte[] superBytes = classWithMethods("demo/Super", "java/lang/Object", ACC_PUBLIC, cw -> {
            var foo = cw.visitMethod(ACC_PUBLIC, "foo", "()V", null, null);
            foo.visitCode(); foo.visitInsn(RETURN); foo.visitMaxs(0, 0); foo.visitEnd();
        });
        MixinCompiler.TargetBytes superResolver = name -> {
            if ("demo.Super".equals(name)) return superBytes;
            throw new IllegalArgumentException("Missing class: " + name);
        };

        // Selecting ordinal 1 (INVOKEVIRTUAL) must succeed despite ordinal 0 being INVOKESPECIAL
        var selectVirtual = new MixinPlan.Hook("demo:ord1", "demo.MixedTarget", "mixed", "(Ldemo/Super;)V",
                "REDIRECT", "INVOKE", "Ldemo/Super;foo()V", "", "", 1, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        MixinCarrierWriter.validate(selectVirtual, targetBytes, superResolver);

        // Selecting ordinal 0 (INVOKESPECIAL) or all matches (-1) must fail
        var selectSpecial = new MixinPlan.Hook("demo:ord0", "demo.MixedTarget", "mixed", "(Ldemo/Super;)V",
                "REDIRECT", "INVOKE", "Ldemo/Super;foo()V", "", "", 0, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        var selectAll = new MixinPlan.Hook("demo:ord-all", "demo.MixedTarget", "mixed", "(Ldemo/Super;)V",
                "REDIRECT", "INVOKE", "Ldemo/Super;foo()V", "", "", -1, -1, "", "",
                false, false, false, "SERVER", "SERVER_MAIN", 1, false, MixinPlan.DEFAULT_PRIORITY);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(selectSpecial, targetBytes));
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(selectAll, targetBytes));
    }

    @Test void compilerHashIncorporatesAbiAndCarrierFormat() throws Exception {
        var profile = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
        Path declDir = Files.createTempDirectory(root, "hash-");
        Files.writeString(declDir.resolve("demo.mixin.js"), VALID);
        byte[] targetBytes = targetWithFieldsReturnsAndCtor();

        var compiled = MixinCompiler.compile(declDir, profile, name -> targetBytes, LanguagePipelineSelection.bundled());
        String expected = MixinCompiler.computeHash(MixinPlan.ABI, MixinCarrierWriter.FORMAT,
                profile, compiled.plan().hooks(), compiled.sources(), List.of(targetBytes));
        assertEquals(expected, compiled.plan().hash());

        String differentAbi = MixinCompiler.computeHash(MixinPlan.ABI + 1, MixinCarrierWriter.FORMAT,
                profile, compiled.plan().hooks(), compiled.sources(), List.of(targetBytes));
        String differentFormat = MixinCompiler.computeHash(MixinPlan.ABI, MixinCarrierWriter.FORMAT + "-next",
                profile, compiled.plan().hooks(), compiled.sources(), List.of(targetBytes));
        assertNotEquals(expected, differentAbi);
        assertNotEquals(expected, differentFormat);
        assertNotEquals(differentAbi, differentFormat);
    }

    private static byte[] classWithMethods(String internalName, String superName, int access,
                                           java.util.function.Consumer<ClassWriter> body) {
        var cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(V21, access, internalName, null, superName, null);
        body.accept(cw);
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] targetWithFieldsReturnsAndCtor() {
        var cw = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        cw.visit(V21, ACC_PUBLIC, "demo/Target", null, "java/lang/Object", null);
        cw.visitField(ACC_PUBLIC, "hp", "I", null, null).visitEnd();
        var ctor = cw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(ALOAD, 0);
        ctor.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(RETURN);
        ctor.visitMaxs(0, 0); ctor.visitEnd();
        var health = cw.visitMethod(ACC_PUBLIC, "health", "()F", null, null);
        health.visitCode(); health.visitInsn(FCONST_1); health.visitInsn(FRETURN);
        health.visitMaxs(0, 0); health.visitEnd();
        var reset = cw.visitMethod(ACC_PUBLIC, "reset", "()V", null, null);
        reset.visitCode(); reset.visitInsn(RETURN);
        reset.visitMaxs(0, 0); reset.visitEnd();
        var branch = cw.visitMethod(ACC_PUBLIC, "branch", "(Z)I", null, null);
        branch.visitCode();
        var elseLbl = new Label();
        branch.visitVarInsn(ILOAD, 1);
        branch.visitJumpInsn(IFEQ, elseLbl);
        branch.visitInsn(ICONST_1); branch.visitInsn(IRETURN);
        branch.visitLabel(elseLbl);
        branch.visitInsn(ICONST_0); branch.visitInsn(IRETURN);
        branch.visitMaxs(0, 0); branch.visitEnd();
        var fieldM = cw.visitMethod(ACC_PUBLIC, "touchField", "()V", null, null);
        fieldM.visitCode();
        fieldM.visitVarInsn(ALOAD, 0); fieldM.visitIntInsn(BIPUSH, 20);
        fieldM.visitFieldInsn(PUTFIELD, "demo/Target", "hp", "I");
        fieldM.visitInsn(RETURN);
        fieldM.visitMaxs(0, 0); fieldM.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] targetWithConstants() {
        var cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(V21, ACC_PUBLIC, "demo/Target", null, "java/lang/Object", null);
        var mv = cw.visitMethod(ACC_PUBLIC, "constants", "()V", null, null);
        mv.visitCode();
        mv.visitInsn(ICONST_5); mv.visitInsn(POP);
        mv.visitIntInsn(BIPUSH, 42); mv.visitInsn(POP);
        mv.visitIntInsn(SIPUSH, 1000); mv.visitInsn(POP);
        mv.visitLdcInsn(100000); mv.visitInsn(POP);
        mv.visitInsn(LCONST_1); mv.visitInsn(POP2);
        mv.visitLdcInsn(9999999999L); mv.visitInsn(POP2);
        mv.visitInsn(FCONST_2); mv.visitInsn(POP);
        mv.visitLdcInsn(3.5f); mv.visitInsn(POP);
        mv.visitInsn(DCONST_1); mv.visitInsn(POP2);
        mv.visitLdcInsn(2.75d); mv.visitInsn(POP2);
        mv.visitLdcInsn("hello"); mv.visitInsn(POP);
        mv.visitLdcInsn("hello"); mv.visitInsn(POP);
        mv.visitInsn(RETURN);
        mv.visitMaxs(0, 0); mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] targetWithRedirectCalls() {
        var cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(V21, ACC_PUBLIC, "demo/Target", null, "java/lang/Object", null);
        var mv = cw.visitMethod(ACC_PUBLIC, "dispatch", "(Ldemo/Helper;Ldemo/IHelper;)I", null, null);
        mv.visitCode();
        mv.visitVarInsn(ALOAD, 1); mv.visitInsn(ICONST_1);
        mv.visitMethodInsn(INVOKEVIRTUAL, "demo/Helper", "calc", "(I)I", false);
        mv.visitInsn(POP);
        mv.visitVarInsn(ALOAD, 1); mv.visitLdcInsn("hi");
        mv.visitMethodInsn(INVOKEVIRTUAL, "demo/Helper", "notify", "(Ljava/lang/String;)V", false);
        mv.visitInsn(ICONST_2);
        mv.visitMethodInsn(INVOKESTATIC, "demo/Helper", "step", "(I)I", false);
        mv.visitMethodInsn(INVOKESTATIC, "demo/Helper", "step", "(I)I", false);
        mv.visitVarInsn(ALOAD, 2); mv.visitInsn(LCONST_1);
        mv.visitMethodInsn(INVOKEINTERFACE, "demo/IHelper", "ping", "(J)V", true);
        mv.visitVarInsn(ALOAD, 0);
        mv.visitMethodInsn(INVOKESPECIAL, "demo/Target", "secret", "()V", false);
        mv.visitInsn(IRETURN);
        mv.visitMaxs(0, 0); mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] targetWithTwoSteps() {
        var cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(V21, ACC_PUBLIC, "demo/Target", null, "java/lang/Object", null);
        var mv = cw.visitMethod(ACC_PUBLIC, "compute", "(I)I", null, null);
        mv.visitCode();
        mv.visitVarInsn(ILOAD, 1);
        mv.visitMethodInsn(INVOKESTATIC, "demo/Helper", "step", "(I)I", false);
        mv.visitMethodInsn(INVOKESTATIC, "demo/Helper", "step", "(I)I", false);
        mv.visitInsn(IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static final class InspectedMethod {
        int methodAccess;
        String methodName;
        String methodDesc;
        String annotationDesc;
        boolean atIsArray;
        final Map<String, Object> mixinValues = new LinkedHashMap<>();
        final Map<String, Object> annValues = new LinkedHashMap<>();
        final Map<String, Object> atValues = new LinkedHashMap<>();
        final Map<String, String> atEnumValues = new LinkedHashMap<>();
        final Map<String, Object> constantValues = new LinkedHashMap<>();
        final List<String> calls = new ArrayList<>();
        final List<String> callOpcodes = new ArrayList<>();
        final List<String> casts = new ArrayList<>();
    }

    private static InspectedMethod inspectBytecode(byte[] classBytes) {
        var info = new InspectedMethod();
        new ClassReader(classBytes).accept(new ClassVisitor(ASM9) {
            @Override public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
                if ("Lorg/spongepowered/asm/mixin/Mixin;".equals(desc)) {
                    return new AnnotationVisitor(ASM9) {
                        @Override public void visit(String k, Object v) { info.mixinValues.put(k, v); }
                    };
                }
                return null;
            }
            @Override public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                info.methodAccess = access;
                info.methodName = name;
                info.methodDesc = descriptor;
                return new MethodVisitor(ASM9) {
                    @Override public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
                        info.annotationDesc = desc;
                        return new AnnotationVisitor(ASM9) {
                            @Override public void visit(String k, Object v) { info.annValues.put(k, v); }
                            @Override public AnnotationVisitor visitAnnotation(String k, String nestedDesc) {
                                if ("at".equals(k)) {
                                    info.atIsArray = false;
                                    return new AnnotationVisitor(ASM9) {
                                        @Override public void visit(String ak, Object av) { info.atValues.put(ak, av); }
                                        @Override public void visitEnum(String ak, String enumDesc, String enumVal) {
                                            info.atEnumValues.put(ak, enumDesc + ":" + enumVal);
                                        }
                                    };
                                }
                                return null;
                            }
                            @Override public AnnotationVisitor visitArray(String k) {
                                if ("at".equals(k)) {
                                    info.atIsArray = true;
                                    return new AnnotationVisitor(ASM9) {
                                        @Override public AnnotationVisitor visitAnnotation(String ak, String nestedDesc) {
                                            return new AnnotationVisitor(ASM9) {
                                                @Override public void visit(String iek, Object iev) { info.atValues.put(iek, iev); }
                                                @Override public void visitEnum(String iek, String enumDesc, String enumVal) {
                                                    info.atEnumValues.put(iek, enumDesc + ":" + enumVal);
                                                }
                                            };
                                        }
                                    };
                                }
                                if ("constant".equals(k)) {
                                    return new AnnotationVisitor(ASM9) {
                                        @Override public AnnotationVisitor visitAnnotation(String ck, String nestedDesc) {
                                            return new AnnotationVisitor(ASM9) {
                                                @Override public void visit(String iek, Object iev) { info.constantValues.put(iek, iev); }
                                            };
                                        }
                                    };
                                }
                                return null;
                            }
                        };
                    }
                    @Override public void visitMethodInsn(int opcode, String owner, String mName, String mDesc, boolean itf) {
                        info.calls.add(mName);
                        info.calls.add(owner + "." + mName);
                        info.callOpcodes.add(opcode + ":" + owner + "." + mName + ":" + itf);
                    }
                    @Override public void visitTypeInsn(int opcode, String type) {
                        if (opcode == CHECKCAST) info.casts.add(type);
                    }
                };
            }
        }, 0);
        return info;
    }
}
