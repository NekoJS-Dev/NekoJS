package com.tkisor.nekojs.core.api;

import com.tkisor.nekojs.api.ScriptType;
import com.tkisor.nekojs.api.annotation.ContractReceiver;
import com.tkisor.nekojs.api.annotation.Remap;
import com.tkisor.nekojs.api.data.JsonValue;
import com.tkisor.nekojs.api.data.NbtEntry;
import com.tkisor.nekojs.api.data.NbtValue;
import com.tkisor.nekojs.api.data.NekoId;
import com.tkisor.nekojs.api.data.TextValue;
import com.tkisor.nekojs.api.event.ScriptEventRegistrationEvent;
import com.tkisor.nekojs.api.facade.ModInfoValue;
import com.tkisor.nekojs.api.facade.RegistryView;
import com.tkisor.nekojs.api.data.PerfTimerValue;
import com.tkisor.nekojs.api.surface.ApiParameter;
import com.tkisor.nekojs.api.surface.ApiSignature;
import com.tkisor.nekojs.api.surface.ApiSymbol;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.ApiTypeRef;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.lang.reflect.Parameter;
import java.util.LinkedHashMap;

/// Derives API symbols and signatures from Java facades and data types. Compile with
/// `-parameters` to preserve parameter names; otherwise arguments are named `arg0`, `arg1`, etc.
public final class ContractReflector {

    private ContractReflector() {
    }

    /// Includes the facade global as well as its members and receiver methods.
    ///
    /// @param facadeName global name exposed to scripts
    /// @param facadeType Java facade interface
    /// @return the global and member symbols, with overloads grouped by symbol ID
    public static List<ApiSymbol> extractSymbols(String facadeName, Class<?> facadeType) {
        return extractSymbols(facadeName, facadeType, true);
    }

    /// Groups overloads by symbol ID. A method whose first parameter has [ContractReceiver]
    /// also appears on that type, with the receiver omitted from the script arguments.
    ///
    /// @param includeGlobal whether to emit `global:<facadeName>` alongside the members
    public static List<ApiSymbol> extractSymbols(String facadeName, Class<?> facadeType, boolean includeGlobal) {
        List<ApiSymbol> symbols = new ArrayList<>();

        if (includeGlobal) {
            symbols.add(new ApiSymbol(
                ApiSymbolId.parse("global:" + facadeName),
                List.of(new ApiSignature(
                        List.of(),
                        ApiTypeRef.primitive("object"),
                        false))));
        }

        Map<String, List<ApiSignature>> signaturesByName = new LinkedHashMap<>();
        for (Method method : facadeType.getDeclaredMethods()) {
            if (method.isSynthetic() || method.isBridge()) continue;
            if (method.getName().startsWith("neko$")) continue;
            String jsName = jsNameOf(method);

            String staticId = "member:" + facadeName + "." + jsName;
            signaturesByName
                    .computeIfAbsent(staticId, k -> new ArrayList<>())
                    .add(methodToSignature(method, 0));

            Class<?>[] paramTypes = method.getParameterTypes();
            if (paramTypes.length > 0 && isReceiverType(paramTypes[0])) {
                String receiverContractName = contractNameOf(paramTypes[0]);
                String receiverId = "member:" + receiverContractName + "." + jsName;
                signaturesByName
                        .computeIfAbsent(receiverId, k -> new ArrayList<>())
                        .add(methodToSignature(method, 1));
            }
        }

        for (var entry : signaturesByName.entrySet()) {
            symbols.add(new ApiSymbol(ApiSymbolId.parse(entry.getKey()), entry.getValue()));
        }
        return symbols;
    }

    /// Exposes record components as zero-argument accessors. For other data types, reflects
    /// declared public instance methods, excluding synthetic, bridge, `neko$` and `Object` methods.
    ///
    /// @param contractName type name exposed to scripts
    /// @param dataType Java class or interface to inspect
    /// @return member symbols with overloads grouped by script name
    public static List<ApiSymbol> reflectDataType(String contractName, Class<?> dataType) {
        Map<String, List<ApiSignature>> signaturesByName = new LinkedHashMap<>();

        if (dataType.isRecord()) {
            for (RecordComponent component : dataType.getRecordComponents()) {
                String id = "member:" + contractName + "." + component.getName();
                ApiTypeRef returnType = toReturnType(component.getGenericType());
                signaturesByName
                        .computeIfAbsent(id, k -> new ArrayList<>())
                        .add(new ApiSignature(List.of(), returnType, false));
            }
            return toSymbols(signaturesByName);
        }

        for (Method method : dataType.getDeclaredMethods()) {
            if (method.isSynthetic() || method.isBridge()) continue;
            if (Modifier.isStatic(method.getModifiers())) continue;
            if (!Modifier.isPublic(method.getModifiers())) continue;
            if (method.getName().startsWith("neko$")) continue;
            if (isObjectMethod(method)) continue;

            String id = "member:" + contractName + "." + jsNameOf(method);
            signaturesByName
                    .computeIfAbsent(id, k -> new ArrayList<>())
                    .add(methodToSignature(method, 0));
        }
        return toSymbols(signaturesByName);
    }

    /// Reflects the script event registration API, grouping the object and positional
    /// forms of `register` under a single symbol.
    public static List<ApiSymbol> reflectEventRegistrationSymbols() {
        return reflectDataType("ScriptEventRegistrationEvent", ScriptEventRegistrationEvent.class);
    }

    private static boolean isReceiverType(Class<?> cls) {
        return cls.isAnnotationPresent(ContractReceiver.class);
    }

    /// Uses the receiver's contract name if specified, or the simple class name otherwise.
    private static String contractNameOf(Class<?> cls) {
        ContractReceiver receiver = cls.getAnnotation(ContractReceiver.class);
        if (receiver != null && !receiver.value().isEmpty()) {
            return receiver.value();
        }
        return cls.getSimpleName();
    }

    /// Uses the same [Remap] name as Graal host access, falling back to the Java method name.
    private static String jsNameOf(Method method) {
        Remap remap = method.getAnnotation(Remap.class);
        return remap != null ? remap.value() : method.getName();
    }

    private static boolean isObjectMethod(Method method) {
        try {
            Object.class.getMethod(method.getName(), method.getParameterTypes());
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    private static List<ApiSymbol> toSymbols(Map<String, List<ApiSignature>> signaturesByName) {
        List<ApiSymbol> symbols = new ArrayList<>();
        for (var entry : signaturesByName.entrySet()) {
            symbols.add(new ApiSymbol(ApiSymbolId.parse(entry.getKey()), entry.getValue()));
        }
        return symbols;
    }

    private static ApiSignature methodToSignature(Method method, int paramOffset) {
        List<ApiParameter> params = new ArrayList<>();
        Parameter[] javaParams = method.getParameters();
        Type[] genericTypes = method.getGenericParameterTypes();

        for (int i = paramOffset; i < javaParams.length; i++) {
            String name = javaParams[i].isNamePresent()
                    ? javaParams[i].getName()
                    : "arg" + (i - paramOffset);
            ApiTypeRef type = toTypeRef(genericTypes[i]);
            // Treat a trailing List<Object> as variadic even without Java varargs syntax.
            boolean varargs = i == javaParams.length - 1
                    && (method.isVarArgs() || isVarargsList(genericTypes[i]));
            params.add(new ApiParameter(name, type, false, varargs));
        }

        ApiTypeRef returnType = toReturnType(method.getGenericReturnType());
        return new ApiSignature(params, returnType, false);
    }

    private static boolean isVarargsList(Type type) {
        return type instanceof ParameterizedType pt && pt.getRawType() == List.class
                && pt.getActualTypeArguments()[0] == Object.class;
    }

    /// Maps Java parameter types to the script contract. `JsonValue` and `NbtValue` accept
    /// primitive `json` and `nbt` inputs; other receiver types use symbols. `List<Object>`
    /// represents a union of strings, numbers, booleans and `TextValue`. A plain `Object`
    /// or an unknown type maps to `object`.
    public static ApiTypeRef toTypeRef(Type type) {
        if (type == null) return ApiTypeRef.primitive("object");

        if (type == String.class || type == char.class || type == Character.class) {
            return ApiTypeRef.primitive("string");
        }
        if (type == boolean.class || type == Boolean.class) {
            return ApiTypeRef.primitive("boolean");
        }
        if (type == void.class || type == Void.class) {
            return ApiTypeRef.voidType();
        }
        if (type == byte.class || type == short.class || type == int.class
                || type == long.class || type == float.class || type == double.class
                || type instanceof Class<?> c && Number.class.isAssignableFrom(c)) {
            return ApiTypeRef.primitive("number");
        }

        if (type == JsonValue.class) return ApiTypeRef.primitive("json");
        if (type == NbtValue.class) return ApiTypeRef.primitive("nbt");
        if (type instanceof Class<?> cls && isReceiverType(cls)) {
            return symbolRef(cls);
        }

        if (type == Object.class) {
            return ApiTypeRef.primitive("object");
        }

        if (type instanceof ParameterizedType pt && pt.getRawType() == List.class) {
            Type elem = pt.getActualTypeArguments()[0];
            if (elem == Object.class) {
                return ApiTypeRef.union(List.of(
                        ApiTypeRef.primitive("string"),
                        ApiTypeRef.primitive("number"),
                        ApiTypeRef.primitive("boolean"),
                        symbolRef(TextValue.class)));
            }
            return ApiTypeRef.array(toTypeRef(elem));
        }

        if (type instanceof Class<?> cls && cls.isArray()) {
            return ApiTypeRef.array(toTypeRef(cls.componentType()));
        }

        if (type instanceof ParameterizedType pt && pt.getRawType() instanceof Class<?> rawCls) {
            if (List.class.isAssignableFrom(rawCls) && pt.getActualTypeArguments().length > 0) {
                return ApiTypeRef.array(toTypeRef(pt.getActualTypeArguments()[0]));
            }
        }

        return ApiTypeRef.primitive("object");
    }

    private static ApiTypeRef symbolRef(Class<?> type) {
        return ApiTypeRef.symbol(ApiSymbolId.parse("type:" + contractNameOf(type)));
    }

    /// Allows `null` for every non-void result. JSON and NBT values, including subtypes,
    /// use their base type's symbol so scripts can call methods on the returned value.
    private static ApiTypeRef toReturnType(Type type) {
        if (type == void.class || type == Void.class) {
            return ApiTypeRef.voidType();
        }
        if (type instanceof Class<?> cls && JsonValue.class.isAssignableFrom(cls)) {
            return nullableSymbol(JsonValue.class);
        }
        if (type instanceof Class<?> cls && NbtValue.class.isAssignableFrom(cls)) {
            return nullableSymbol(NbtValue.class);
        }
        return nullable(toTypeRef(type));
    }

    private static ApiTypeRef nullable(ApiTypeRef base) {
        return ApiTypeRef.union(List.of(base, ApiTypeRef.primitive("null")));
    }

    private static ApiTypeRef nullableSymbol(Class<?> type) {
        return nullable(symbolRef(type));
    }
}
