package com.tkisor.nekojs.core.mixin;

import graal.graalvm.polyglot.Context;
import graal.graalvm.polyglot.Value;
import graal.graalvm.polyglot.proxy.ProxyArray;
import graal.graalvm.polyglot.proxy.ProxyExecutable;
import graal.graalvm.polyglot.proxy.ProxyObject;
import java.lang.reflect.Array;
import java.util.List;
import java.util.Set;

/** Callback-scoped control. Expired views release every native reference. */
final class MixinInvocation implements ProxyObject {
    private static final Set<String> INJECT_KEYS = Set.of("self", "args", "returnValue", "cancel");
    private static final Set<String> VALUE_KEYS = Set.of("self", "value");
    private static final Set<String> REDIRECT_KEYS = Set.of("self", "target", "args", "returnValue", "cancel");
    private final MixinPlan.Hook hook;
    private final ClassLoader loader;
    private Object self;
    private Object callTarget;
    private Object[] args;
    private Object value;
    private Value bigIntCtor;
    private boolean live = true;
    private boolean valid;
    private boolean changed;
    private boolean poisoned;
    MixinInvocation(MixinPlan.Hook hook, ClassLoader loader, Object self, Object[] args, Object original) {
        this.hook = hook; this.loader = loader; this.self = self; this.args = args;
        this.callTarget = isRedirect() ? original : null;
        this.value = isRedirect() ? null : original;
    }
    private boolean isValueModify() { return "MODIFY_ARG".equals(hook.kind()) || "MODIFY_CONSTANT".equals(hook.kind()); }
    private boolean isRedirect() { return "REDIRECT".equals(hook.kind()); }
    private Set<String> keys() { return isValueModify() ? VALUE_KEYS : (isRedirect() ? REDIRECT_KEYS : INJECT_KEYS); }
    private ProxyArray argsProxy(List<String> argDescriptors) {
        return new ProxyArray() {
            public Object get(long index) {
                checkLive();
                int idx = Math.toIntExact(index);
                Object raw = args[idx];
                return idx < argDescriptors.size() ? exposeRead(raw, argDescriptors.get(idx)) : raw;
            }
            public void set(long index, Value value) { throw reject("Arguments are read-only"); }
            public long getSize() { checkLive(); return args.length; }
        };
    }
    private Object exposeRead(Object raw, String descriptor) {
        if (raw == null || descriptor == null || descriptor.isEmpty()) return raw;
        if ("J".equals(descriptor)) {
            return raw instanceof Number number ? toGuestBigInt(number.longValue()) : raw;
        }
        if ("[J".equals(descriptor) && raw instanceof long[] longs) {
            return new ProxyArray() {
                @Override public Object get(long index) {
                    checkLive();
                    return toGuestBigInt(longs[Math.toIntExact(index)]);
                }
                @Override public void set(long index, Value value) {
                    throw reject("Array view is read-only");
                }
                @Override public long getSize() {
                    checkLive();
                    return longs.length;
                }
            };
        }
        if (descriptor.startsWith("[[") && containsLongLeaf(descriptor) && raw instanceof Object[] nested) {
            String elementDescriptor = descriptor.substring(1);
            return new ProxyArray() {
                @Override public Object get(long index) {
                    checkLive();
                    return exposeRead(nested[Math.toIntExact(index)], elementDescriptor);
                }
                @Override public void set(long index, Value value) {
                    throw reject("Array view is read-only");
                }
                @Override public long getSize() {
                    checkLive();
                    return nested.length;
                }
            };
        }
        return raw;
    }
    private static boolean containsLongLeaf(String descriptor) {
        int i = 0;
        while (i < descriptor.length() && descriptor.charAt(i) == '[') i++;
        return i < descriptor.length() && descriptor.charAt(i) == 'J';
    }
    private Object toGuestBigInt(long v) {
        Context context;
        try {
            context = Context.getCurrent();
        } catch (IllegalStateException noContext) {
            return v;
        }
        Value ctor = bigIntCtor;
        if (ctor == null || ctor.getContext() != context) {
            ctor = context.eval("js", "BigInt");
            bigIntCtor = ctor;
        }
        return ctor.execute(Long.toString(v));
    }
    @Override public Object getMember(String key) {
        checkLive();
        if (isValueModify()) {
            return switch (key) {
                case "self" -> self;
                case "value" -> exposeRead(value, hook.targetArgumentDescriptor());
                default -> null;
            };
        }
        if (isRedirect()) {
            return switch (key) {
                case "self" -> self;
                case "target" -> callTarget;
                case "args" -> argsProxy(hook.parsedInvokeTarget().descriptor().arguments());
                case "returnValue" -> exposeRead(value, hook.parsedInvokeTarget().descriptor().result());
                case "cancel" -> (ProxyExecutable) values -> {
                    checkLive();
                    String invokeResult = hook.parsedInvokeTarget().descriptor().result();
                    if (values.length != 0 || !"V".equals(invokeResult)) {
                        throw reject("Only a void REDIRECT hook supports cancel()");
                    }
                    changed = true;
                    return null;
                };
                default -> null;
            };
        }
        return switch (key) {
            case "self" -> self;
            case "args" -> argsProxy(MixinPlan.Descriptor.parse(hook.descriptor()).arguments());
            case "returnValue" -> exposeRead(value, MixinPlan.Descriptor.parse(hook.descriptor()).result());
            case "cancel" -> (ProxyExecutable) values -> {
                checkLive();
                String result = MixinPlan.Descriptor.parse(hook.descriptor()).result();
                if (values.length != 0 || !hook.cancellable() || hook.at().equals("RETURN") || hook.at().equals("TAIL")
                        || !result.equals("V")) {
                    throw reject("Only a cancellable void HEAD, INVOKE, or FIELD hook supports cancel()");
                }
                changed = true;
                return null;
            };
            default -> null;
        };
    }
    @Override public Object getMemberKeys() { return keys().toArray(String[]::new); }
    @Override public boolean hasMember(String key) { return keys().contains(key); }
    @Override public void putMember(String key, Value input) {
        checkLive();
        if (isValueModify()) {
            if (!"value".equals(key)) throw reject("Only value can be modified on a " + hook.kind() + " hook");
            try { value = convert(input, hook.targetArgumentDescriptor(), loader); }
            catch (RuntimeException failure) { poisoned = true; throw failure; }
            changed = true;
            return;
        }
        if (isRedirect()) {
            String invokeResult = hook.parsedInvokeTarget().descriptor().result();
            if (!"returnValue".equals(key) || "V".equals(invokeResult)) {
                throw reject("This redirect hook cannot replace its return value");
            }
            try { value = convert(input, invokeResult, loader); }
            catch (RuntimeException failure) { poisoned = true; throw failure; }
            changed = true;
            return;
        }
        String result = MixinPlan.Descriptor.parse(hook.descriptor()).result();
        if (!"returnValue".equals(key) || !hook.cancellable() || result.equals("V")) throw reject("This hook cannot replace its return value");
        try { value = convert(input, result, loader); }
        catch (RuntimeException failure) { poisoned = true; throw failure; }
        changed = true;
    }
    void accepted() { valid = true; }
    MixinNativeBridge.Decision finish() {
        return valid && !poisoned && changed ? new MixinNativeBridge.Decision(true, value) : MixinNativeBridge.Decision.PASS;
    }
    void expire() { live = false; self = null; callTarget = null; args = null; value = null; bigIntCtor = null; }
    private void checkLive() { if (!live) throw invalid("Mixin event has expired"); }
    private IllegalArgumentException reject(String message) { poisoned = true; return invalid(message); }
    private static IllegalArgumentException invalid(String message) { return new IllegalArgumentException("[NEKO-4092] " + message); }
    static Object convert(Value input, String descriptor, ClassLoader loader) {
        char kind = descriptor.charAt(0);
        if (kind == '[') {
            if (input.isNull()) return null;
            Class<?> target;
            try {
                target = Class.forName(descriptor.replace('/', '.'), false, loader);
            } catch (ClassNotFoundException failure) {
                throw invalid("Return class is unavailable");
            }
            if (input.isHostObject()) {
                Object host = input.asHostObject();
                if (target.isInstance(host)) return host;
            }
            if (!input.hasArrayElements()) {
                throw invalid("Array value requires an assignable array or null");
            }
            long rawSize = input.getArraySize();
            if (rawSize < 0 || rawSize > Integer.MAX_VALUE) {
                throw invalid("Array length is out of range");
            }
            int length = (int) rawSize;
            String elementDescriptor = descriptor.substring(1);
            Object array = Array.newInstance(target.getComponentType(), length);
            for (int i = 0; i < length; i++) {
                Array.set(array, i, convert(input.getArrayElement(i), elementDescriptor, loader));
            }
            return array;
        }
        if (kind == 'L') {
            if (input.isNull()) return null;
            if (descriptor.equals("Ljava/lang/String;") && input.isString()) return input.asString();
            if (!input.isHostObject()) throw invalid("Reference returns require an assignable host value or null");
            Object host = input.asHostObject();
            try {
                String name = descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
                if (!Class.forName(name, false, loader).isInstance(host)) throw invalid("Reference return is not assignable");
                return host;
            } catch (ClassNotFoundException failure) { throw invalid("Return class is unavailable"); }
        }
        if (kind == 'Z') { if (!input.isBoolean()) throw invalid("Boolean return required"); return input.asBoolean(); }
        if (kind == 'C') {
            if (!input.isString() || input.asString().length() != 1) throw invalid("Char requires one UTF-16 code unit");
            return input.asString().charAt(0);
        }
        if (kind == 'J') {
            if (!input.fitsInLong()) throw invalid("Long (BigInt or exact 64-bit integer) required");
            return input.asLong();
        }
        if (!input.isNumber() || !input.fitsInDouble()) throw invalid("Numeric return required");
        double number = input.asDouble();
        if (!Double.isFinite(number)) throw invalid("Finite numeric return required");
        return switch (kind) {
            case 'B' -> { integer(number, Byte.MIN_VALUE, Byte.MAX_VALUE); yield (byte) number; }
            case 'S' -> { integer(number, Short.MIN_VALUE, Short.MAX_VALUE); yield (short) number; }
            case 'I' -> { integer(number, Integer.MIN_VALUE, Integer.MAX_VALUE); yield (int) number; }
            case 'F' -> { if (!Float.isFinite((float) number)) throw invalid("Float overflow"); yield (float) number; }
            case 'D' -> number;
            default -> throw invalid("Unsupported return descriptor");
        };
    }
    private static void integer(double value, double min, double max) {
        if (value < min || value > max || value != Math.rint(value)) throw invalid("Integral return is out of range");
    }
}
