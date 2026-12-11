package com.tkisor.nekojs.core.mixin.tool;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.tkisor.nekojs.core.mixin.MixinPlan;
import org.objectweb.asm.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.nio.charset.StandardCharsets;

import static org.objectweb.asm.Opcodes.*;

/** Writes internal game libraries or dependency-bearing carrier mods from exact target bytes. */
final class MixinCarrierWriter {
    static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String BRIDGE = "com/tkisor/nekojs/core/mixin/MixinNativeBridge";
    private static final String DECISION = BRIDGE + "$Decision";
    private static final String CI = "org/spongepowered/asm/mixin/injection/callback/CallbackInfo";
    private static final String CIR = CI + "Returnable";
    private MixinCarrierWriter() {}

    private record InvokeMatch(int insnIndex, int opcode, boolean isInterface) {}

    static void validate(MixinPlan.Hook hook, byte[] bytes) {
        validate(hook, bytes, null);
    }

    static Set<Integer> validate(MixinPlan.Hook hook, byte[] bytes, MixinCompiler.TargetBytes targets) {
        var reader = new ClassReader(bytes);
        if (!reader.getClassName().equals(hook.target().replace('.', '/'))) throw MixinPlan.invalid("Target class entry mismatch");
        if ((reader.getAccess() & ACC_INTERFACE) != 0) {
            throw MixinPlan.invalid("Interface targets are not supported: " + hook.target() + " (" + hook.id() + ")");
        }
        boolean invoke = hook.at().equals("INVOKE");
        boolean field = hook.at().equals("FIELD");
        boolean returnPoint = hook.at().equals("RETURN");
        boolean tailPoint = hook.at().equals("TAIL");
        boolean constant = hook.at().equals("CONSTANT");
        boolean scanCode = invoke || field || returnPoint || tailPoint || constant;
        MixinPlan.InvokeTarget invokeTarget = invoke ? hook.parsedInvokeTarget() : null;
        String expectedDesc = invokeTarget != null ? invokeTarget.rawDescriptor() : null;
        MixinPlan.FieldTarget fieldTarget = field ? hook.parsedFieldTarget() : null;
        int expectedFieldOpcode = field ? fieldOpcode(hook.fieldOpcode()) : -1;
        int expectedReturnOpcode = (returnPoint || tailPoint) ? Type.getReturnType(hook.descriptor()).getOpcode(IRETURN) : -1;
        Object expectedConstant = constant ? hook.parsedConstantValue() : null;
        boolean[] found = {false};
        boolean[] hasCode = {false};
        int[] totalInsns = {0};
        int[] returnMatches = {0};
        var invokeMatches = new ArrayList<InvokeMatch>();
        var fieldMatches = new ArrayList<Integer>();
        var constantMatches = new ArrayList<Integer>();
        reader.accept(new ClassVisitor(ASM9) {
            @Override public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                if (name.equals(hook.method()) && descriptor.equals(hook.descriptor())) {
                    if (found[0] || (access & (ACC_ABSTRACT | ACC_NATIVE | ACC_SYNTHETIC | ACC_BRIDGE)) != 0
                            || ((access & ACC_STATIC) != 0) != hook.staticMethod()) throw MixinPlan.invalid("Unsupported target method: " + hook.id());
                    found[0] = true;
                    if (scanCode) {
                        return new MethodVisitor(ASM9) {
                            @Override public void visitCode() {
                                hasCode[0] = true;
                            }
                            @Override public void visitMethodInsn(int opcode, String owner, String insnName, String insnDescriptor, boolean isInterface) {
                                int idx = totalInsns[0]++;
                                if (invoke && owner.equals(invokeTarget.owner()) && insnName.equals(invokeTarget.name()) && insnDescriptor.equals(expectedDesc)) {
                                    invokeMatches.add(new InvokeMatch(idx, opcode, isInterface));
                                }
                            }
                            @Override public void visitFieldInsn(int opcode, String owner, String insnName, String insnDescriptor) {
                                int idx = totalInsns[0]++;
                                if (field && opcode == expectedFieldOpcode && owner.equals(fieldTarget.owner())
                                        && insnName.equals(fieldTarget.name()) && insnDescriptor.equals(fieldTarget.descriptor())) {
                                    fieldMatches.add(idx);
                                }
                            }
                            @Override public void visitInsn(int opcode) {
                                int idx = totalInsns[0]++;
                                if ((returnPoint || tailPoint) && opcode == expectedReturnOpcode) {
                                    returnMatches[0]++;
                                }
                                if (constant) {
                                    Object value = switch (opcode) {
                                        case ICONST_M1 -> -1;
                                        case ICONST_0 -> 0;
                                        case ICONST_1 -> 1;
                                        case ICONST_2 -> 2;
                                        case ICONST_3 -> 3;
                                        case ICONST_4 -> 4;
                                        case ICONST_5 -> 5;
                                        case LCONST_0 -> 0L;
                                        case LCONST_1 -> 1L;
                                        case FCONST_0 -> 0.0f;
                                        case FCONST_1 -> 1.0f;
                                        case FCONST_2 -> 2.0f;
                                        case DCONST_0 -> 0.0d;
                                        case DCONST_1 -> 1.0d;
                                        default -> null;
                                    };
                                    if (value != null && constantMatches(expectedConstant, value)) {
                                        constantMatches.add(idx);
                                    }
                                }
                            }
                            @Override public void visitIntInsn(int opcode, int operand) {
                                int idx = totalInsns[0]++;
                                if (constant && (opcode == BIPUSH || opcode == SIPUSH) && constantMatches(expectedConstant, operand)) {
                                    constantMatches.add(idx);
                                }
                            }
                            @Override public void visitLdcInsn(Object value) {
                                int idx = totalInsns[0]++;
                                if (constant && constantMatches(expectedConstant, value)) {
                                    constantMatches.add(idx);
                                }
                            }
                            @Override public void visitVarInsn(int opcode, int varIndex) { totalInsns[0]++; }
                            @Override public void visitTypeInsn(int opcode, String type) { totalInsns[0]++; }
                            @Override public void visitInvokeDynamicInsn(String n, String d, Handle bsm, Object... args) { totalInsns[0]++; }
                            @Override public void visitJumpInsn(int opcode, Label label) { totalInsns[0]++; }
                            @Override public void visitIincInsn(int varIndex, int increment) { totalInsns[0]++; }
                            @Override public void visitTableSwitchInsn(int min, int max, Label dflt, Label... labels) { totalInsns[0]++; }
                            @Override public void visitLookupSwitchInsn(Label dflt, int[] keys, Label[] labels) { totalInsns[0]++; }
                            @Override public void visitMultiANewArrayInsn(String d, int numDimensions) { totalInsns[0]++; }
                        };
                    }
                }
                return null;
            }
        }, (scanCode ? 0 : ClassReader.SKIP_CODE) | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        if (!found[0]) throw MixinPlan.invalid("Exact target method not found: " + hook.target() + "." + hook.method() + hook.descriptor());
        if (invoke) {
            if (invokeMatches.isEmpty()) {
                throw MixinPlan.invalid("Exact INVOKE target not found in " + hook.target() + "." + hook.selector() + ": " + hook.invokeTarget());
            }
            if (hook.ordinal() >= 0 && hook.ordinal() >= invokeMatches.size()) {
                throw MixinPlan.invalid("INVOKE ordinal " + hook.ordinal() + " out of range (" + invokeMatches.size() + " matches) for " + hook.id());
            }
            List<InvokeMatch> selected = hook.ordinal() >= 0 ? List.of(invokeMatches.get(hook.ordinal())) : invokeMatches;
            if ("REDIRECT".equals(hook.kind())) {
                for (InvokeMatch match : selected) {
                    if (match.opcode() == INVOKESPECIAL) {
                        throw MixinPlan.invalid("REDIRECT does not support INVOKESPECIAL calls in " + hook.target() + "." + hook.selector() + ": " + hook.invokeTarget());
                    }
                    boolean actualStatic = match.opcode() == INVOKESTATIC;
                    if (actualStatic != hook.invokeStatic()) {
                        throw MixinPlan.invalid("REDIRECT invokeStatic mismatch for " + hook.id() + ": target call is "
                                + (actualStatic ? "static (set invokeStatic = true)" : "instance (set invokeStatic = false)"));
                    }
                    if (match.isInterface() != hook.invokeInterface()) {
                        throw MixinPlan.invalid("REDIRECT invokeInterface mismatch for " + hook.id() + ": target call is "
                                + (match.isInterface() ? "an interface call (set invokeInterface = true)" : "a class call (set invokeInterface = false)"));
                    }
                }
                if (!hook.invokeStatic() && !hook.invokeInterface()) {
                    validateRedirectProtectedAccess(hook, invokeTarget, targets);
                }
                var replaced = new LinkedHashSet<Integer>();
                for (InvokeMatch match : selected) replaced.add(match.insnIndex());
                return Set.copyOf(replaced);
            }
            if (countValidShiftedPoints(selected.stream().map(InvokeMatch::insnIndex).toList(), hook.shift(), totalInsns[0]) == 0) {
                throw MixinPlan.invalid("INVOKE shift " + hook.shift() + " leaves no valid injection point in "
                        + hook.target() + "." + hook.selector() + " for " + hook.id());
            }
        } else if (field) {
            if (fieldMatches.isEmpty()) {
                throw MixinPlan.invalid("Exact FIELD target (" + hook.fieldOpcode() + ") not found in " + hook.target() + "." + hook.selector() + ": " + hook.invokeTarget());
            }
            if (hook.ordinal() >= 0 && hook.ordinal() >= fieldMatches.size()) {
                throw MixinPlan.invalid("FIELD ordinal " + hook.ordinal() + " out of range (" + fieldMatches.size() + " matches) for " + hook.id());
            }
            List<Integer> selected = hook.ordinal() >= 0 ? List.of(fieldMatches.get(hook.ordinal())) : fieldMatches;
            if (countValidShiftedPoints(selected, hook.shift(), totalInsns[0]) == 0) {
                throw MixinPlan.invalid("FIELD shift " + hook.shift() + " leaves no valid injection point in "
                        + hook.target() + "." + hook.selector() + " for " + hook.id());
            }
        } else if (returnPoint) {
            if (hook.ordinal() >= 0) {
                if (returnMatches[0] == 0 || hook.ordinal() >= returnMatches[0]) {
                    throw MixinPlan.invalid("RETURN ordinal " + hook.ordinal() + " out of range (" + returnMatches[0] + " matches) for " + hook.id());
                }
            } else if (hasCode[0] && returnMatches[0] == 0) {
                throw MixinPlan.invalid("No matching return instruction found in " + hook.target() + "." + hook.selector() + " for RETURN hook " + hook.id());
            }
        } else if (tailPoint) {
            if (hasCode[0] && returnMatches[0] == 0) {
                throw MixinPlan.invalid("No matching return instruction found in " + hook.target() + "." + hook.selector() + " for TAIL hook " + hook.id());
            }
        } else if (constant) {
            if (constantMatches.isEmpty()) {
                throw MixinPlan.invalid("Exact CONSTANT (" + hook.constantType() + " = " + hook.constantValue() + ") not found in " + hook.target() + "." + hook.selector());
            }
            if (hook.ordinal() >= 0 && hook.ordinal() >= constantMatches.size()) {
                throw MixinPlan.invalid("CONSTANT ordinal " + hook.ordinal() + " out of range (" + constantMatches.size() + " matches) for " + hook.id());
            }
            List<Integer> selected = hook.ordinal() >= 0 ? List.of(constantMatches.get(hook.ordinal())) : constantMatches;
            return Set.copyOf(selected);
        }
        return Set.of();
    }

    private static int countValidShiftedPoints(List<Integer> indices, String shift, int totalInsns) {
        int delta = switch (shift) {
            case "BEFORE" -> -1;
            case "AFTER" -> 1;
            default -> 0;
        };
        int valid = 0;
        for (int idx : indices) {
            int effective = idx + delta;
            if (effective >= 0 && effective < totalInsns) {
                valid++;
            }
        }
        return valid;
    }

    /**
     * Rejects instance REDIRECT calls whose resolved target method is {@code protected} in a
     * superclass from a different package when the invocation owner is not assignable to the
     * target class (JVMS §4.10.1.8 would reject the merged handler's fallback call with VerifyError).
     * Fails closed if the invocation owner or a required superclass cannot be resolved before
     * proving safety.
     */
    private static void validateRedirectProtectedAccess(MixinPlan.Hook hook, MixinPlan.InvokeTarget inv,
                                                        MixinCompiler.TargetBytes targets) {
        String targetInternal = hook.target().replace('.', '/');
        if (inv.owner().equals(targetInternal)) return;
        String targetPkg = packageOf(targetInternal);
        String current = inv.owner();
        var visited = new HashSet<String>();
        while (current != null && visited.add(current)) {
            if (current.equals(targetInternal)) {
                return;
            }
            byte[] classBytes = readClassBytes(current, targets);
            if (classBytes == null) {
                throw MixinPlan.invalid("REDIRECT cannot verify protected access in "
                        + hook.target() + "." + hook.selector() + ": unable to resolve class '"
                        + current.replace('/', '.') + "' in invocation hierarchy of " + hook.invokeTarget());
            }
            var reader = new ClassReader(classBytes);
            int[] methodAccess = {-1};
            reader.accept(new ClassVisitor(ASM9) {
                @Override public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                    if (name.equals(inv.name()) && descriptor.equals(inv.rawDescriptor())) {
                        methodAccess[0] = access;
                    }
                    return null;
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            if (methodAccess[0] != -1) {
                if ((methodAccess[0] & ACC_PROTECTED) != 0 && !packageOf(current).equals(targetPkg)) {
                    throw MixinPlan.invalid("REDIRECT does not support cross-package protected method calls on a superclass receiver in "
                            + hook.target() + "." + hook.selector() + ": " + hook.invokeTarget());
                }
                return;
            }
            current = reader.getSuperName();
        }
    }

    private static byte[] readClassBytes(String internalName, MixinCompiler.TargetBytes targets) {
        if (targets != null) {
            try {
                byte[] bytes = targets.read(internalName.replace('/', '.'));
                if (bytes != null) return bytes;
            } catch (Exception ignored) {
                // Fall through to classpath lookup for JDK/runtime classes such as java/lang/Object.
            }
        }
        try (var stream = MixinCarrierWriter.class.getClassLoader().getResourceAsStream(internalName + ".class")) {
            return stream != null ? stream.readAllBytes() : null;
        } catch (IOException ignored) {
            return null;
        }
    }

    private static String packageOf(String internalName) {
        int slash = internalName.lastIndexOf('/');
        return slash < 0 ? "" : internalName.substring(0, slash);
    }

    private static int fieldOpcode(String opcode) {
        return switch (opcode) {
            case "GETFIELD" -> GETFIELD;
            case "PUTFIELD" -> PUTFIELD;
            case "GETSTATIC" -> GETSTATIC;
            case "PUTSTATIC" -> PUTSTATIC;
            default -> throw MixinPlan.invalid("Unsupported field opcode: " + opcode);
        };
    }

    private static boolean constantMatches(Object expected, Object actual) {
        if (expected instanceof Integer e && actual instanceof Integer a) return e.intValue() == a.intValue();
        if (expected instanceof Long e && actual instanceof Long a) return e.longValue() == a.longValue();
        if (expected instanceof Float e && actual instanceof Float a) return Float.compare(e, a) == 0;
        if (expected instanceof Double e && actual instanceof Double a) return Double.compare(e, a) == 0;
        if (expected instanceof String e && actual instanceof String a) return e.equals(a);
        return false;
    }

    static byte[] mixin(MixinPlan plan, MixinPlan.Hook hook, String name) {
        // Runtime-namespace inputs are mandatory. No development-name remapping is promised.
        var writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(V21, ACC_PUBLIC | ACC_ABSTRACT, name, null, "java/lang/Object", null);
        var mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        var targets = mixin.visitArray("targets"); targets.visit(null, hook.target()); targets.visitEnd();
        if (hook.priority() != MixinPlan.DEFAULT_PRIORITY) mixin.visit("priority", hook.priority());
        mixin.visit("remap", false); mixin.visitEnd();
        switch (hook.kind()) {
            case "MODIFY_ARG" -> writeModifyArg(writer, plan, hook);
            case "MODIFY_CONSTANT" -> writeModifyConstant(writer, plan, hook);
            case "REDIRECT" -> writeRedirect(writer, plan, hook);
            default -> writeInject(writer, plan, hook);
        }
        writer.visitEnd(); return writer.toByteArray();
    }

    private static void visitAt(AnnotationVisitor at, MixinPlan.Hook hook) {
        at.visit("value", hook.at());
        if (hook.at().equals("INVOKE") || hook.at().equals("FIELD")) at.visit("target", hook.invokeTarget());
        if (hook.at().equals("FIELD")) at.visit("opcode", fieldOpcode(hook.fieldOpcode()));
        if (!hook.shift().isEmpty()) at.visitEnum("shift", "Lorg/spongepowered/asm/mixin/injection/At$Shift;", hook.shift());
        if (hook.ordinal() >= 0) at.visit("ordinal", hook.ordinal());
        at.visitEnd();
    }

    private static void writeInject(ClassWriter writer, MixinPlan plan, MixinPlan.Hook hook) {
        Type[] arguments = Type.getArgumentTypes(hook.descriptor());
        Type result = Type.getReturnType(hook.descriptor());
        String callback = result.getSort() == Type.VOID ? CI : CIR;
        Type[] handlerArgs = Arrays.copyOf(arguments, arguments.length + 1);
        handlerArgs[arguments.length] = Type.getObjectType(callback);
        var method = writer.visitMethod(ACC_PRIVATE | (hook.staticMethod() ? ACC_STATIC : 0),
                "nekojs$hook", Type.getMethodDescriptor(Type.VOID_TYPE, handlerArgs), null, null);
        var inject = method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        var selectors = inject.visitArray("method"); selectors.visit(null, hook.selector()); selectors.visitEnd();
        var points = inject.visitArray("at");
        visitAt(points.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;"), hook);
        points.visitEnd();
        inject.visit("cancellable", hook.cancellable()); inject.visit("require", hook.require()); inject.visit("remap", false); inject.visitEnd();
        method.visitCode();
        var done = new Label();
        method.visitLdcInsn(plan.hash()); method.visitLdcInsn(hook.id());
        method.visitMethodInsn(INVOKESTATIC, BRIDGE, "enabled", "(Ljava/lang/String;Ljava/lang/String;)Z", false);
        method.visitJumpInsn(IFEQ, done);
        method.visitLdcInsn(plan.hash()); method.visitLdcInsn(hook.id());
        if (hook.staticMethod()) method.visitInsn(ACONST_NULL); else method.visitVarInsn(ALOAD, 0);
        method.visitLdcInsn(arguments.length); method.visitTypeInsn(ANEWARRAY, "java/lang/Object");
        int local = hook.staticMethod() ? 0 : 1;
        for (int index = 0; index < arguments.length; index++) {
            Type argument = arguments[index];
            method.visitInsn(DUP); method.visitLdcInsn(index); method.visitVarInsn(argument.getOpcode(ILOAD), local);
            box(method, argument); method.visitInsn(AASTORE); local += argument.getSize();
        }
        int callbackLocal = local;
        if ((hook.at().equals("RETURN") || hook.at().equals("TAIL")) && result.getSort() != Type.VOID) {
            method.visitVarInsn(ALOAD, callbackLocal);
            method.visitMethodInsn(INVOKEVIRTUAL, CIR, "getReturnValue", "()Ljava/lang/Object;", false);
        } else method.visitInsn(ACONST_NULL);
        method.visitMethodInsn(INVOKESTATIC, BRIDGE, "invoke", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Object;[Ljava/lang/Object;Ljava/lang/Object;)L" + DECISION + ";", false);
        int decisionLocal = callbackLocal + 1;
        method.visitVarInsn(ASTORE, decisionLocal);
        if (hook.cancellable()) {
            method.visitVarInsn(ALOAD, decisionLocal);
            method.visitMethodInsn(INVOKEVIRTUAL, DECISION, "changed", "()Z", false);
            method.visitJumpInsn(IFEQ, done);
            method.visitVarInsn(ALOAD, callbackLocal);
            if (result.getSort() == Type.VOID) method.visitMethodInsn(INVOKEVIRTUAL, CI, "cancel", "()V", false);
            else {
                method.visitVarInsn(ALOAD, decisionLocal);
                method.visitMethodInsn(INVOKEVIRTUAL, DECISION, "value", "()Ljava/lang/Object;", false);
                method.visitMethodInsn(INVOKEVIRTUAL, CIR, "setReturnValue", "(Ljava/lang/Object;)V", false);
            }
        }
        method.visitLabel(done); method.visitInsn(RETURN); method.visitMaxs(0, 0); method.visitEnd();
    }

    private static void writeModifyArg(ClassWriter writer, MixinPlan plan, MixinPlan.Hook hook) {
        Type argType = Type.getType(hook.targetArgumentDescriptor());
        var method = writer.visitMethod(ACC_PRIVATE | (hook.staticMethod() ? ACC_STATIC : 0),
                "nekojs$modifyArg", Type.getMethodDescriptor(argType, argType), null, null);
        if (hook.at().equals("INVOKE")) {
            var modifyArg = method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/ModifyArg;", true);
            var selectors = modifyArg.visitArray("method"); selectors.visit(null, hook.selector()); selectors.visitEnd();
            visitAt(modifyArg.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;"), hook);
            modifyArg.visit("index", hook.argIndex());
            modifyArg.visit("require", hook.require());
            modifyArg.visit("remap", false);
            modifyArg.visitEnd();
        } else {
            Type[] arguments = Type.getArgumentTypes(hook.descriptor());
            int jvmLocalSlot = hook.staticMethod() ? 0 : 1;
            for (int i = 0; i < hook.argIndex(); i++) jvmLocalSlot += arguments[i].getSize();
            var modifyVar = method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/ModifyVariable;", true);
            var selectors = modifyVar.visitArray("method"); selectors.visit(null, hook.selector()); selectors.visitEnd();
            visitAt(modifyVar.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;"), hook);
            modifyVar.visit("argsOnly", true);
            modifyVar.visit("index", jvmLocalSlot);
            modifyVar.visit("require", hook.require());
            modifyVar.visit("remap", false);
            modifyVar.visitEnd();
        }
        method.visitCode();
        var unchanged = new Label();
        method.visitLdcInsn(plan.hash()); method.visitLdcInsn(hook.id());
        method.visitMethodInsn(INVOKESTATIC, BRIDGE, "enabled", "(Ljava/lang/String;Ljava/lang/String;)Z", false);
        method.visitJumpInsn(IFEQ, unchanged);
        int argLocal = hook.staticMethod() ? 0 : 1;
        int boxedLocal = argLocal + argType.getSize();
        int decisionLocal = boxedLocal + 1;
        method.visitVarInsn(argType.getOpcode(ILOAD), argLocal);
        box(method, argType);
        method.visitVarInsn(ASTORE, boxedLocal);
        method.visitLdcInsn(plan.hash()); method.visitLdcInsn(hook.id());
        if (hook.staticMethod()) method.visitInsn(ACONST_NULL); else method.visitVarInsn(ALOAD, 0);
        method.visitInsn(ICONST_1); method.visitTypeInsn(ANEWARRAY, "java/lang/Object");
        method.visitInsn(DUP); method.visitInsn(ICONST_0); method.visitVarInsn(ALOAD, boxedLocal); method.visitInsn(AASTORE);
        method.visitVarInsn(ALOAD, boxedLocal);
        method.visitMethodInsn(INVOKESTATIC, BRIDGE, "invoke", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Object;[Ljava/lang/Object;Ljava/lang/Object;)L" + DECISION + ";", false);
        method.visitVarInsn(ASTORE, decisionLocal);
        method.visitVarInsn(ALOAD, decisionLocal);
        method.visitMethodInsn(INVOKEVIRTUAL, DECISION, "changed", "()Z", false);
        method.visitJumpInsn(IFEQ, unchanged);
        method.visitVarInsn(ALOAD, decisionLocal);
        method.visitMethodInsn(INVOKEVIRTUAL, DECISION, "value", "()Ljava/lang/Object;", false);
        unbox(method, argType);
        method.visitInsn(argType.getOpcode(IRETURN));
        method.visitLabel(unchanged);
        method.visitVarInsn(argType.getOpcode(ILOAD), argLocal);
        method.visitInsn(argType.getOpcode(IRETURN));
        method.visitMaxs(0, 0); method.visitEnd();
    }

    private static void writeModifyConstant(ClassWriter writer, MixinPlan plan, MixinPlan.Hook hook) {
        Type constType = Type.getType(hook.constantType());
        var method = writer.visitMethod(ACC_PRIVATE | (hook.staticMethod() ? ACC_STATIC : 0),
                "nekojs$modifyConstant", Type.getMethodDescriptor(constType, constType), null, null);
        var modifyConst = method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/ModifyConstant;", true);
        var selectors = modifyConst.visitArray("method"); selectors.visit(null, hook.selector()); selectors.visitEnd();
        var constants = modifyConst.visitArray("constant");
        var constantAnn = constants.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/Constant;");
        String constantKey = switch (hook.constantType()) {
            case "I" -> "intValue";
            case "J" -> "longValue";
            case "F" -> "floatValue";
            case "D" -> "doubleValue";
            case "Ljava/lang/String;" -> "stringValue";
            default -> throw MixinPlan.invalid("Unsupported constant type: " + hook.constantType());
        };
        constantAnn.visit(constantKey, hook.parsedConstantValue());
        if (hook.ordinal() >= 0) constantAnn.visit("ordinal", hook.ordinal());
        constantAnn.visitEnd();
        constants.visitEnd();
        modifyConst.visit("require", hook.require());
        modifyConst.visit("remap", false);
        modifyConst.visitEnd();
        method.visitCode();
        var unchanged = new Label();
        method.visitLdcInsn(plan.hash()); method.visitLdcInsn(hook.id());
        method.visitMethodInsn(INVOKESTATIC, BRIDGE, "enabled", "(Ljava/lang/String;Ljava/lang/String;)Z", false);
        method.visitJumpInsn(IFEQ, unchanged);
        int argLocal = hook.staticMethod() ? 0 : 1;
        int boxedLocal = argLocal + constType.getSize();
        int decisionLocal = boxedLocal + 1;
        method.visitVarInsn(constType.getOpcode(ILOAD), argLocal);
        box(method, constType);
        method.visitVarInsn(ASTORE, boxedLocal);
        method.visitLdcInsn(plan.hash()); method.visitLdcInsn(hook.id());
        if (hook.staticMethod()) method.visitInsn(ACONST_NULL); else method.visitVarInsn(ALOAD, 0);
        method.visitInsn(ICONST_1); method.visitTypeInsn(ANEWARRAY, "java/lang/Object");
        method.visitInsn(DUP); method.visitInsn(ICONST_0); method.visitVarInsn(ALOAD, boxedLocal); method.visitInsn(AASTORE);
        method.visitVarInsn(ALOAD, boxedLocal);
        method.visitMethodInsn(INVOKESTATIC, BRIDGE, "invoke", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Object;[Ljava/lang/Object;Ljava/lang/Object;)L" + DECISION + ";", false);
        method.visitVarInsn(ASTORE, decisionLocal);
        method.visitVarInsn(ALOAD, decisionLocal);
        method.visitMethodInsn(INVOKEVIRTUAL, DECISION, "changed", "()Z", false);
        method.visitJumpInsn(IFEQ, unchanged);
        method.visitVarInsn(ALOAD, decisionLocal);
        method.visitMethodInsn(INVOKEVIRTUAL, DECISION, "value", "()Ljava/lang/Object;", false);
        unbox(method, constType);
        method.visitInsn(constType.getOpcode(IRETURN));
        method.visitLabel(unchanged);
        method.visitVarInsn(constType.getOpcode(ILOAD), argLocal);
        method.visitInsn(constType.getOpcode(IRETURN));
        method.visitMaxs(0, 0); method.visitEnd();
    }

    private static void writeRedirect(ClassWriter writer, MixinPlan plan, MixinPlan.Hook hook) {
        MixinPlan.InvokeTarget inv = hook.parsedInvokeTarget();
        Type[] callArgs = Type.getArgumentTypes(inv.rawDescriptor());
        Type callRet = Type.getReturnType(inv.rawDescriptor());
        Type[] handlerParams;
        if (!hook.invokeStatic()) {
            handlerParams = new Type[callArgs.length + 1];
            handlerParams[0] = Type.getObjectType(inv.owner());
            System.arraycopy(callArgs, 0, handlerParams, 1, callArgs.length);
        } else {
            handlerParams = callArgs;
        }
        var method = writer.visitMethod(ACC_PRIVATE | (hook.staticMethod() ? ACC_STATIC : 0),
                "nekojs$redirect", Type.getMethodDescriptor(callRet, handlerParams), null, null);
        var redirect = method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Redirect;", true);
        var selectors = redirect.visitArray("method"); selectors.visit(null, hook.selector()); selectors.visitEnd();
        visitAt(redirect.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;"), hook);
        redirect.visit("require", hook.require());
        redirect.visit("remap", false);
        redirect.visitEnd();
        method.visitCode();
        var originalCall = new Label();
        method.visitLdcInsn(plan.hash()); method.visitLdcInsn(hook.id());
        method.visitMethodInsn(INVOKESTATIC, BRIDGE, "enabled", "(Ljava/lang/String;Ljava/lang/String;)Z", false);
        method.visitJumpInsn(IFEQ, originalCall);
        int receiverSlot = hook.staticMethod() ? 0 : 1;
        int callArgsStart = receiverSlot + (hook.invokeStatic() ? 0 : 1);
        method.visitLdcInsn(plan.hash()); method.visitLdcInsn(hook.id());
        if (hook.staticMethod()) method.visitInsn(ACONST_NULL); else method.visitVarInsn(ALOAD, 0);
        method.visitLdcInsn(callArgs.length); method.visitTypeInsn(ANEWARRAY, "java/lang/Object");
        int local = callArgsStart;
        for (int index = 0; index < callArgs.length; index++) {
            Type arg = callArgs[index];
            method.visitInsn(DUP); method.visitLdcInsn(index);
            method.visitVarInsn(arg.getOpcode(ILOAD), local);
            box(method, arg);
            method.visitInsn(AASTORE);
            local += arg.getSize();
        }
        if (hook.invokeStatic()) method.visitInsn(ACONST_NULL); else method.visitVarInsn(ALOAD, receiverSlot);
        method.visitMethodInsn(INVOKESTATIC, BRIDGE, "invoke", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Object;[Ljava/lang/Object;Ljava/lang/Object;)L" + DECISION + ";", false);
        int decisionLocal = local;
        method.visitVarInsn(ASTORE, decisionLocal);
        method.visitVarInsn(ALOAD, decisionLocal);
        method.visitMethodInsn(INVOKEVIRTUAL, DECISION, "changed", "()Z", false);
        method.visitJumpInsn(IFEQ, originalCall);
        if (callRet.getSort() == Type.VOID) {
            method.visitInsn(RETURN);
        } else {
            method.visitVarInsn(ALOAD, decisionLocal);
            method.visitMethodInsn(INVOKEVIRTUAL, DECISION, "value", "()Ljava/lang/Object;", false);
            unbox(method, callRet);
            method.visitInsn(callRet.getOpcode(IRETURN));
        }
        method.visitLabel(originalCall);
        if (!hook.invokeStatic()) method.visitVarInsn(ALOAD, receiverSlot);
        int reloadLocal = callArgsStart;
        for (Type arg : callArgs) {
            method.visitVarInsn(arg.getOpcode(ILOAD), reloadLocal);
            reloadLocal += arg.getSize();
        }
        int invokeOpcode = hook.invokeStatic() ? INVOKESTATIC : (hook.invokeInterface() ? INVOKEINTERFACE : INVOKEVIRTUAL);
        method.visitMethodInsn(invokeOpcode, inv.owner(), inv.name(), inv.rawDescriptor(), hook.invokeInterface());
        method.visitInsn(callRet.getOpcode(IRETURN));
        method.visitMaxs(0, 0); method.visitEnd();
    }

    private static void box(MethodVisitor method, Type type) {
        String owner = switch (type.getSort()) {
            case Type.BOOLEAN -> "java/lang/Boolean"; case Type.BYTE -> "java/lang/Byte";
            case Type.CHAR -> "java/lang/Character"; case Type.SHORT -> "java/lang/Short";
            case Type.INT -> "java/lang/Integer"; case Type.LONG -> "java/lang/Long";
            case Type.FLOAT -> "java/lang/Float"; case Type.DOUBLE -> "java/lang/Double"; default -> null;
        };
        if (owner != null) method.visitMethodInsn(INVOKESTATIC, owner, "valueOf", "(" + type.getDescriptor() + ")L" + owner + ";", false);
    }

    private static void unbox(MethodVisitor method, Type type) {
        switch (type.getSort()) {
            case Type.BOOLEAN -> { method.visitTypeInsn(CHECKCAST, "java/lang/Boolean"); method.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Boolean", "booleanValue", "()Z", false); }
            case Type.BYTE -> { method.visitTypeInsn(CHECKCAST, "java/lang/Byte"); method.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Byte", "byteValue", "()B", false); }
            case Type.CHAR -> { method.visitTypeInsn(CHECKCAST, "java/lang/Character"); method.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Character", "charValue", "()C", false); }
            case Type.SHORT -> { method.visitTypeInsn(CHECKCAST, "java/lang/Short"); method.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Short", "shortValue", "()S", false); }
            case Type.INT -> { method.visitTypeInsn(CHECKCAST, "java/lang/Integer"); method.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Integer", "intValue", "()I", false); }
            case Type.LONG -> { method.visitTypeInsn(CHECKCAST, "java/lang/Long"); method.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Long", "longValue", "()J", false); }
            case Type.FLOAT -> { method.visitTypeInsn(CHECKCAST, "java/lang/Float"); method.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Float", "floatValue", "()F", false); }
            case Type.DOUBLE -> { method.visitTypeInsn(CHECKCAST, "java/lang/Double"); method.visitMethodInsn(INVOKEVIRTUAL, "java/lang/Double", "doubleValue", "()D", false); }
            case Type.OBJECT, Type.ARRAY -> {
                if (!type.getInternalName().equals("java/lang/Object")) {
                    method.visitTypeInsn(CHECKCAST, type.getInternalName());
                }
            }
            default -> throw MixinPlan.invalid("Unsupported argument descriptor: " + type.getDescriptor());
        }
    }

    static final String FORMAT = "5";
    private static final Set<String> MODERN_MINECRAFT_VERSIONS = Set.of("26.1.2", "26.2", "26.2.0", "26.3", "26.3.0", "26.4", "26.4.0");

    static boolean gameLibrary(MixinPlan.Profile profile) {
        return profile.loader().equals("neoforge") && MODERN_MINECRAFT_VERSIONS.contains(profile.minecraft());
    }

    /// Returns `true` for modern NeoForge and Fabric profiles that support automatic workspace
    /// preparation (`nekojs-mixins-auto-<hash>.jar`).
    static boolean supportsAutoPreparation(MixinPlan.Profile profile) {
        return (profile.loader().equals("neoforge") || profile.loader().equals("fabric"))
                && MODERN_MINECRAFT_VERSIONS.contains(profile.minecraft());
    }

    static Path write(Path output, MixinPlan plan, Map<String, byte[]> sources) throws IOException {
        return write(output, plan, sources, false);
    }

    static Path write(Path output, MixinPlan plan, Map<String, byte[]> sources, boolean managed) throws IOException {
        String id = "nekojs_mixins_" + plan.hash().substring(0, 16);
        String pkg = "nekojs.generated.mixins.p" + plan.hash();
        var files = new TreeMap<String, byte[]>();
        var classes = new ArrayList<String>();
        int index = 0;
        for (var hook : plan.hooks()) {
            String simple = "Hook" + index++;
            classes.add(simple);
            files.put(pkg.replace('.', '/') + "/" + simple + ".class", mixin(plan, hook, pkg.replace('.', '/') + "/" + simple));
        }
        String config = id + ".mixins.json";
        var configData = new LinkedHashMap<String, Object>();
        String plugin = pkg + ".BootstrapPlugin";
        files.put(plugin.replace('.', '/') + ".class", MixinPluginWriter.write(plugin.replace('.', '/'), plan, managed));
        configData.put("plugin", plugin);
        configData.put("required", true); configData.put("minVersion", "0.8"); configData.put("package", pkg);
        configData.put("compatibilityLevel", "JAVA_21"); configData.put("injectors", Map.of("defaultRequire", 1));
        configData.put(plan.profile().side().equals("client") ? "client" : "mixins", classes);
        put(files, config, JSON.toJson(configData));
        put(files, "META-INF/nekojs/mixin-plan.json", JSON.toJson(plan));
        sources.forEach((name, data) -> files.put("META-INF/nekojs/sources/" + name, data));
        var manifest = new Manifest();
        var attributes = manifest.getMainAttributes();
        attributes.putValue("Manifest-Version", "1.0");
        attributes.putValue("NekoJS-Mixin-Format", FORMAT);
        attributes.putValue("NekoJS-Mixin-Owner", id);
        if (managed) attributes.putValue("NekoJS-Mixin-Managed", plan.hash());
        if (gameLibrary(plan.profile())) {
            attributes.putValue("FMLModType", "GAMELIBRARY");
            attributes.putValue("MixinConfigs", config);
            attributes.putValue("Automatic-Module-Name", "nekojs.generated.mixins.p" + plan.hash());
        } else if (plan.profile().loader().equals("neoforge")) {
            put(files, "META-INF/neoforge.mods.toml", """
                    modLoader="javafml"
                    loaderVersion="[1,)"
                    license="All Rights Reserved"
                    [[mods]]
                    modId="%s"
                    version="1.0.0"
                    displayName="NekoJS experimental mixin carrier"
                    [[mixins]]
                    config="%s"
                    [[dependencies.%s]]
                    modId="nekojs"
                    type="required"
                    versionRange="[0,)"
                    ordering="AFTER"
                    side="BOTH"
                    [[dependencies.%s]]
                    modId="minecraft"
                    type="required"
                    versionRange="[%s]"
                    [[dependencies.%s]]
                    modId="neoforge"
                    type="required"
                    versionRange="[%s]"
                    """.formatted(id, config, id, id, plan.profile().minecraft(), id, plan.profile().loaderVersion()));
        } else {
            var metadata = new LinkedHashMap<String, Object>();
            metadata.put("schemaVersion", 1);
            metadata.put("id", id);
            metadata.put("version", "1.0.0");
            metadata.put("environment", plan.profile().side().equals("server") ? "server" : "client");
            metadata.put("mixins", List.of(config));
            // Managed auto-jars intentionally remain inert in mods/ across upgrades (Windows file
            // locks). Omitting `depends` prevents stale auto-jars from blocking Fabric Loader mod
            // resolution when Minecraft, Fabric Loader, or NekoJS changes; MixinBootstrapGuard
            // enforces exact version and selection matching fail-closed.
            if (!managed) {
                metadata.put("depends", Map.of(
                        "nekojs", "*",
                        "minecraft", plan.profile().minecraft(),
                        "fabricloader", plan.profile().loaderVersion()));
            }
            put(files, "fabric.mod.json", JSON.toJson(metadata));
        }
        Path target = output.toAbsolutePath().normalize(); Files.createDirectories(target.getParent());
        // Never silently replace an installed carrier; structural changes require explicit removal and restart.
        try (var stream = new JarOutputStream(Files.newOutputStream(target, StandardOpenOption.CREATE_NEW), manifest)) {
            for (var entry : files.entrySet()) { var item = new JarEntry(entry.getKey()); item.setTime(0); stream.putNextEntry(item); stream.write(entry.getValue()); stream.closeEntry(); }
        }
        return target;
    }
    private static void put(Map<String, byte[]> files, String name, String value) { files.put(name, value.getBytes(StandardCharsets.UTF_8)); }
}
