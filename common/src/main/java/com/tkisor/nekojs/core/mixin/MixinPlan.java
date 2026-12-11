package com.tkisor.nekojs.core.mixin;

import java.util.List;
import java.util.Set;
import java.util.ArrayList;
import java.util.HashSet;

/** Immutable, versioned carrier ABI. Class names use the selected runtime namespace. */
public record MixinPlan(int abi, Profile profile, String hash, List<Hook> hooks) {
    public static final int ABI = 3;
    public static final int DEFAULT_PRIORITY = 1000;
    public static final Set<String> FIELD_OPCODES = Set.of("GETFIELD", "PUTFIELD", "GETSTATIC", "PUTSTATIC");
    public static final Set<String> SHIFTS = Set.of("", "BEFORE", "AFTER");
    public static final Set<String> CONSTANT_TYPES = Set.of("I", "J", "F", "D", "Ljava/lang/String;");

    public record Profile(String minecraft, String loader, String loaderVersion, String namespace, String side) {
        public Profile {
            if (minecraft == null || minecraft.isBlank() || loaderVersion == null || loaderVersion.isBlank()
                    || !Set.of("neoforge", "fabric").contains(loader)
                    || !"runtime".equals(namespace) || !Set.of("client", "server").contains(side)) {
                throw invalid("An exact runtime-namespace loader profile and physical side are required");
            }
        }
    }

    public record Hook(String id, String target, String method, String descriptor, String kind, String at,
                       String invokeTarget, String shift, String fieldOpcode, int ordinal, int argIndex,
                       String constantType, String constantValue,
                       boolean invokeStatic, boolean invokeInterface,
                       boolean cancellable, String scriptType, String thread, int require, boolean staticMethod,
                       int priority) {
        public Hook {
            if (id == null || !id.matches("[a-z0-9_.-]+:[a-z0-9/._-]+")
                    || target == null || !target.matches("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)*")
                    || method == null || !method.matches("[A-Za-z_$][A-Za-z0-9_$]*|<init>")
                    || !Set.of("INJECT", "MODIFY_ARG", "MODIFY_CONSTANT", "REDIRECT").contains(kind)
                    || shift == null || !SHIFTS.contains(shift)
                    || fieldOpcode == null
                    || constantType == null || constantValue == null
                    || require != 1
                    || priority < 0
                    || !Set.of("SERVER", "CLIENT").contains(scriptType)
                    || !(scriptType + "_MAIN").equals(thread)) throw invalid("Invalid hook declaration: " + id);
            Descriptor parsed = Descriptor.parse(descriptor);
            if ("<init>".equals(method)) {
                if (staticMethod || !"V".equals(parsed.result())) {
                    throw invalid("Constructor hook must be non-static void: " + id);
                }
                if (cancellable) {
                    throw invalid("Constructor hooks cannot be cancellable: " + id);
                }
                if ("MODIFY_CONSTANT".equals(kind)) {
                    throw invalid("Constructor hooks do not support MODIFY_CONSTANT: " + id);
                }
                if ("HEAD".equals(at) || "INVOKE".equals(at) || "FIELD".equals(at)) {
                    throw invalid("Constructor hooks only support TAIL or RETURN: " + id);
                }
            }
            if (!"REDIRECT".equals(kind) && (invokeStatic || invokeInterface)) {
                throw invalid("invokeStatic/invokeInterface are only valid on REDIRECT hooks: " + id);
            }
            if ("REDIRECT".equals(kind) && invokeStatic && invokeInterface) {
                // Static interface methods are allowed in Java 8+; keep valid.
            }
            if (!"MODIFY_CONSTANT".equals(kind) && (!constantType.isEmpty() || !constantValue.isEmpty())) {
                throw invalid("Constant fields are only valid on MODIFY_CONSTANT hooks: " + id);
            }
            switch (kind) {
                case "INJECT" -> {
                    if (!Set.of("HEAD", "TAIL", "RETURN", "INVOKE", "FIELD").contains(at) || argIndex != -1) {
                        throw invalid("Invalid inject hook declaration: " + id);
                    }
                }
                case "MODIFY_ARG" -> {
                    if (!Set.of("HEAD", "INVOKE").contains(at) || cancellable || !shift.isEmpty()) {
                        throw invalid("Invalid modifyArg hook declaration: " + id);
                    }
                }
                case "MODIFY_CONSTANT" -> {
                    if (!"CONSTANT".equals(at) || cancellable || !shift.isEmpty() || !fieldOpcode.isEmpty()
                            || !invokeTarget.isEmpty() || argIndex != -1 || ordinal < -1
                            || !CONSTANT_TYPES.contains(constantType)) {
                        throw invalid("Invalid modifyConstant hook declaration: " + id);
                    }
                    parseConstantValue(constantType, constantValue);
                }
                case "REDIRECT" -> {
                    if (!"INVOKE".equals(at) || !shift.isEmpty() || !fieldOpcode.isEmpty() || argIndex != -1 || cancellable) {
                        throw invalid("Invalid redirect hook declaration: " + id);
                    }
                }
            }
            switch (at) {
                case "INVOKE" -> {
                    if (invokeTarget == null || ordinal < -1 || !fieldOpcode.isEmpty()) {
                        throw invalid("Invalid INVOKE target or ordinal: " + id);
                    }
                    InvokeTarget parsedInvoke = parseInvokeTarget(invokeTarget);
                    if ("REDIRECT".equals(kind) && "<init>".equals(parsedInvoke.name())) {
                        throw invalid("REDIRECT does not support constructor <init> calls: " + id);
                    }
                    if ("MODIFY_ARG".equals(kind) && (argIndex < 0 || argIndex >= parsedInvoke.descriptor().arguments().size())) {
                        throw invalid("modifyArg index out of bounds for INVOKE target: " + id);
                    }
                }
                case "FIELD" -> {
                    if (invokeTarget == null || ordinal < -1 || !FIELD_OPCODES.contains(fieldOpcode)) {
                        throw invalid("Invalid FIELD target, opcode, or ordinal: " + id);
                    }
                    parseFieldTarget(invokeTarget);
                }
                case "RETURN" -> {
                    if (invokeTarget == null || !invokeTarget.isEmpty() || !shift.isEmpty() || !fieldOpcode.isEmpty() || ordinal < -1) {
                        throw invalid("Invalid RETURN hook options: " + id);
                    }
                }
                case "CONSTANT" -> {
                    // Validated in MODIFY_CONSTANT branch above.
                }
                default -> { // HEAD, TAIL
                    if (invokeTarget == null || !invokeTarget.isEmpty() || !shift.isEmpty() || !fieldOpcode.isEmpty() || ordinal != -1) {
                        throw invalid("HEAD/TAIL hook must not specify target, shift, opcode, or ordinal: " + id);
                    }
                    if ("MODIFY_ARG".equals(kind) && (argIndex < 0 || argIndex >= parsed.arguments().size())) {
                        throw invalid("modifyArg index out of bounds for method descriptor: " + id);
                    }
                }
            }
        }
        public String selector() { return method + descriptor; }
        public InvokeTarget parsedInvokeTarget() {
            if (!"INVOKE".equals(at)) throw invalid("Hook is not an INVOKE hook: " + id);
            return parseInvokeTarget(invokeTarget);
        }
        public FieldTarget parsedFieldTarget() {
            if (!"FIELD".equals(at)) throw invalid("Hook is not a FIELD hook: " + id);
            return parseFieldTarget(invokeTarget);
        }
        public Object parsedConstantValue() {
            if (!"MODIFY_CONSTANT".equals(kind)) throw invalid("Hook is not a MODIFY_CONSTANT hook: " + id);
            return parseConstantValue(constantType, constantValue);
        }
        public String targetArgumentDescriptor() {
            if ("MODIFY_CONSTANT".equals(kind)) return constantType;
            if (!"MODIFY_ARG".equals(kind)) throw invalid("Hook is not a MODIFY_ARG hook: " + id);
            return "INVOKE".equals(at)
                    ? parsedInvokeTarget().descriptor().arguments().get(argIndex)
                    : Descriptor.parse(descriptor).arguments().get(argIndex);
        }
    }

    public record InvokeTarget(String owner, String name, Descriptor descriptor) {
        public String rawDescriptor() {
            return "(" + String.join("", descriptor.arguments()) + ")" + descriptor.result();
        }
    }

    public record FieldTarget(String owner, String name, String descriptor) {}

    public static InvokeTarget parseInvokeTarget(String target) {
        if (target == null || !target.startsWith("L")) throw invalid("Expected JVM invoke target Lowner;name(args)ret");
        int semi = target.indexOf(';');
        int paren = target.indexOf('(', semi + 1);
        if (semi <= 1 || paren <= semi + 1) throw invalid("Expected JVM invoke target Lowner;name(args)ret");
        String owner = target.substring(1, semi);
        if (!owner.matches("[A-Za-z0-9_$/]+")) throw invalid("Invalid invoke target owner: " + owner);
        String name = target.substring(semi + 1, paren);
        if (!name.matches("[A-Za-z_$][A-Za-z0-9_$]*|<init>")) throw invalid("Invalid invoke target method: " + name);
        Descriptor desc = Descriptor.parse(target.substring(paren));
        return new InvokeTarget(owner, name, desc);
    }

    public static FieldTarget parseFieldTarget(String target) {
        if (target == null || !target.startsWith("L")) throw invalid("Expected JVM field target Lowner;field:desc");
        int semi = target.indexOf(';');
        int colon = target.indexOf(':', semi + 1);
        if (semi <= 1 || colon <= semi + 1 || colon + 1 >= target.length()) {
            throw invalid("Expected JVM field target Lowner;field:desc");
        }
        String owner = target.substring(1, semi);
        if (!owner.matches("[A-Za-z0-9_$/]+")) throw invalid("Invalid field target owner: " + owner);
        String name = target.substring(semi + 1, colon);
        if (!name.matches("[A-Za-z_$][A-Za-z0-9_$]*")) throw invalid("Invalid field target name: " + name);
        String desc = target.substring(colon + 1);
        Descriptor.parse("(" + desc + ")V");
        return new FieldTarget(owner, name, desc);
    }

    public static Object parseConstantValue(String type, String raw) {
        if (type == null || raw == null) throw invalid("Missing constant type or value");
        try {
            return switch (type) {
                case "I" -> Integer.parseInt(raw);
                case "J" -> Long.parseLong(raw);
                case "F" -> {
                    float v = Float.parseFloat(raw);
                    if (!Float.isFinite(v)) throw invalid("Constant float must be finite");
                    yield v;
                }
                case "D" -> {
                    double v = Double.parseDouble(raw);
                    if (!Double.isFinite(v)) throw invalid("Constant double must be finite");
                    yield v;
                }
                case "Ljava/lang/String;" -> raw;
                default -> throw invalid("Unsupported constant type: " + type);
            };
        } catch (NumberFormatException failure) {
            throw invalid("Invalid constant value for " + type + ": " + raw);
        }
    }
    public MixinPlan {
        if (abi != ABI || profile == null || hash == null || !hash.matches("[0-9a-f]{64}")) throw invalid("Invalid carrier ABI or hash");
        hooks = List.copyOf(hooks);
        Set<String> ids = new HashSet<>();
        List<Hook> replacementHooks = new ArrayList<>();
        for (Hook hook : hooks) {
            if (hook == null || !ids.add(hook.id())) throw invalid("Duplicate or null hook ID");
            if (profile.side().equals("server") && hook.scriptType().equals("CLIENT")) throw invalid("Client hook in a dedicated-server carrier");
            if ("REDIRECT".equals(hook.kind()) || "MODIFY_CONSTANT".equals(hook.kind())) {
                for (Hook existing : replacementHooks) {
                    if (overlapsReplacement(existing, hook)) {
                        throw invalid("Overlapping " + hook.kind() + " replacement site in "
                                + hook.target() + "." + hook.selector() + ": "
                                + existing.id() + " conflicts with " + hook.id());
                    }
                }
                replacementHooks.add(hook);
            }
        }
    }

    static boolean overlapsReplacement(Hook first, Hook second) {
        if ((!"REDIRECT".equals(first.kind()) && !"MODIFY_CONSTANT".equals(first.kind()))
                || !first.kind().equals(second.kind())
                || !first.target().equals(second.target())
                || !first.selector().equals(second.selector())) {
            return false;
        }
        if (first.ordinal() >= 0 && second.ordinal() >= 0 && first.ordinal() != second.ordinal()) {
            return false;
        }
        if ("REDIRECT".equals(first.kind())) {
            return first.invokeTarget().equals(second.invokeTarget());
        }
        if (!first.constantType().equals(second.constantType())) {
            return false;
        }
        Object left = first.parsedConstantValue();
        Object right = second.parsedConstantValue();
        if (left instanceof Float l && right instanceof Float r) return Float.compare(l, r) == 0;
        if (left instanceof Double l && right instanceof Double r) return Double.compare(l, r) == 0;
        return left.equals(right);
    }
    public static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException("[NEKO-4090] " + message);
    }

    /** Strict JVM descriptor parser supporting all primitive types (including long), arrays, and references. */
    public record Descriptor(List<String> arguments, String result) {
        public static Descriptor parse(String input) {
            if (input == null || !input.startsWith("(")) throw invalid("Expected an exact method descriptor");
            int[] cursor = {1};
            var args = new ArrayList<String>();
            while (cursor[0] < input.length() && input.charAt(cursor[0]) != ')') args.add(type(input, cursor, false));
            if (cursor[0] >= input.length() || input.charAt(cursor[0]++) != ')') throw invalid("Unclosed method descriptor");
            String result = type(input, cursor, true);
            if (cursor[0] != input.length()) throw invalid("Trailing descriptor content");
            return new Descriptor(List.copyOf(args), result);
        }
        private static String type(String input, int[] cursor, boolean allowVoid) {
            int start = cursor[0];
            if (start >= input.length()) throw invalid("Incomplete descriptor");
            char kind = input.charAt(cursor[0]++);
            if ("ZBCSIJFD".indexOf(kind) >= 0 || (kind == 'V' && allowVoid)) return input.substring(start, cursor[0]);
            if (kind == '[') { type(input, cursor, false); return input.substring(start, cursor[0]); }
            if (kind == 'L') {
                int end = input.indexOf(';', cursor[0]);
                if (end < 0 || !input.substring(cursor[0], end).matches("[A-Za-z0-9_$/]+")) throw invalid("Invalid reference descriptor");
                cursor[0] = end + 1;
                return input.substring(start, cursor[0]);
            }
            throw invalid("Unsupported descriptor type: " + kind);
        }
    }
}
