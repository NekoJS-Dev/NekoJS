package com.tkisor.nekojs.core.mixin.tool;

import com.tkisor.nekojs.core.mixin.MixinPlan;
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
    @TempDir Path root;
    private static final String VALID = "import {Mixin} from 'nekojs/mixin'; Mixin.target('demo.Target', target => { target.inject('health()F', 'demo:health', build => { build.at = 'RETURN'; build.cancellable = true; }); });";
    @Test void restrictedDeclarationsRejectTyposHostAccessAndAsyncBuilders() throws Exception {
        Path source = root.resolve("demo.mixin.js"); Files.writeString(source, VALID);
        try (var declarations = new MixinDeclarations(root)) {
            declarations.loadAll(); assertEquals(1, declarations.hooks.size()); assertEquals("()F", declarations.hooks.getFirst().descriptor());
        }
        for (String code : List.of(VALID.replace("build.at", "build.typo"), VALID.replace("'RETURN'", "'INVOKE'"),
                "Java.type('java.lang.System');", "import 'https://example.invalid/module.js';", "while (true) {}",
                VALID.replace("build =>", "async build =>"), VALID.replace("build.cancellable = true;", "build.cancellable = true; return null;"))) {
            Files.writeString(source, code);
            try (var declarations = new MixinDeclarations(root)) { assertThrows(Exception.class, declarations::loadAll, code); }
        }
        Path outside = root.getParent().resolve(root.getFileName() + "-outside.js");
        try { Files.writeString(outside, VALID); Files.writeString(source, "import '../" + outside.getFileName() + "';");
            try (var declarations = new MixinDeclarations(root)) { assertThrows(Exception.class, declarations::loadAll); }
        } finally { Files.deleteIfExists(outside); }
    }
    @Test void carrierBytecodeIsExactLazyAndModernArtifactIsAGameLibrary() throws Exception {
        var profile = new MixinPlan.Profile("26.1.2", "neoforge", "26.1.2.71", "runtime", "client");
        var hook = new MixinPlan.Hook("demo:health", "demo.Target", "health", "()F", "INJECT", "RETURN", "", -1, -1, true, "SERVER", "SERVER_MAIN", 1, false);
        var plan = new MixinPlan(MixinPlan.ABI, profile, "b".repeat(64), List.of(hook));
        var target = new ClassWriter(0); target.visit(V21, ACC_PUBLIC, "demo/Target", null, "java/lang/Object", null);
        target.visitMethod(ACC_PUBLIC, "health", "()F", null, null).visitEnd(); target.visitEnd();
        MixinCarrierWriter.validate(hook, target.toByteArray());
        Path classes = root.resolve("classes/demo"); Files.createDirectories(classes);
        Files.write(classes.resolve("Target.class"), target.toByteArray());
        Path declarations = root.resolve("declarations"); Files.createDirectories(declarations);
        Files.writeString(declarations.resolve("health.mixin.js"), VALID);
        MixinToolMain.main(new String[] {"build", "--source", declarations.toString(), "--classes", root.resolve("classes").toString(),
                "--minecraft", "26.1.2", "--loader", "neoforge", "--loader-version", "26.1.2.71", "--side", "client", "--output", root.resolve("cli-carrier.jar").toString()});
        assertTrue(Files.isRegularFile(root.resolve("cli-carrier.jar")));
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(new MixinPlan.Hook("demo:missing", "demo.Target", "missing", "()F", "INJECT", "HEAD", "", -1, -1, false, "SERVER", "SERVER_MAIN", 1, false), target.toByteArray()));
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
        try (var declarations = new MixinDeclarations(root)) {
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
                "INJECT", "INVOKE", "Ldemo/Helper;step(I)I", -1, -1, false, "SERVER", "SERVER_MAIN", 1, false);
        MixinCarrierWriter.validate(allOrdinals, targetBytes);
        var badOrdinal = new MixinPlan.Hook("demo:invoke-oob", "demo.Target", "compute", "(I)I",
                "INJECT", "INVOKE", "Ldemo/Helper;step(I)I", 2, -1, false, "SERVER", "SERVER_MAIN", 1, false);
        assertThrows(IllegalArgumentException.class, () -> MixinCarrierWriter.validate(badOrdinal, targetBytes));
        var missingInvoke = new MixinPlan.Hook("demo:invoke-missing", "demo.Target", "compute", "(I)I",
                "INJECT", "INVOKE", "Ldemo/Helper;other(I)I", -1, -1, false, "SERVER", "SERVER_MAIN", 1, false);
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
        try (var declarations = new MixinDeclarations(root)) {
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
        try (var declarations = new MixinDeclarations(root)) { assertThrows(Exception.class, declarations::loadAll); }
        Files.writeString(source, "import {Mixin} from 'nekojs/mixin'; Mixin.target('demo.Target', t => { t.inject('compute(I)I', 'demo:bad', b => { b.index = 0; }); });");
        try (var declarations = new MixinDeclarations(root)) { assertThrows(Exception.class, declarations::loadAll); }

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
                "INJECT", "HEAD", "", -1, -1, false, "SERVER", "SERVER_MAIN", 1, false);
        var modLong = new MixinPlan.Hook("demo:mod-long", "demo.Target", "accept", "(J[J)V",
                "MODIFY_ARG", "HEAD", "", -1, 0, false, "SERVER", "SERVER_MAIN", 1, false);
        var modLongArray = new MixinPlan.Hook("demo:mod-long-arr", "demo.Target", "accept", "(J[J)V",
                "MODIFY_ARG", "HEAD", "", -1, 1, false, "SERVER", "SERVER_MAIN", 1, false);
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
        final Map<String, Object> annValues = new LinkedHashMap<>();
        final Map<String, Object> atValues = new LinkedHashMap<>();
        final List<String> calls = new ArrayList<>();
        final List<String> casts = new ArrayList<>();
    }

    private static InspectedMethod inspectBytecode(byte[] classBytes) {
        var info = new InspectedMethod();
        new ClassReader(classBytes).accept(new ClassVisitor(ASM9) {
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
