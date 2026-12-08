package com.tkisor.nekojs.wrapper.registry.gen;
//~ mc_legacy_api

import com.tkisor.nekojs.api.catalog.RegistryBuilderSurfaceEntry;
import com.tkisor.nekojs.api.catalog.TypeDocsRegister;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import com.tkisor.nekojs.api.annotation.HideFromJS;
import com.tkisor.nekojs.api.annotation.ScriptNullable;
import com.tkisor.nekojs.wrapper.registry.FoodBuilderJS;
import java.lang.reflect.ParameterizedType;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import net.minecraft.resources.Identifier;

/**
 * Derives the contract entries for typed builders. The builder classes registered in the
 * {@code registry_types} extension point output are the <b>only contract input</b>;
 * {@link RegistryBuilderContract} reflects their members into a catalogue of
 * {@link RegistryBuilderSurfaceEntry} entries, and the probe TS/Python backends render those.
 * Runtime members ({@link BuilderSurface}), definition fingerprints, TS/Python declarations and
 * contract/golden files all come from the same source, so there is no second member table written
 * by hand.
 *
 * <p>Addon factories without builder class metadata keep untyped event overloads.
 */
public final class RegistryBuilderSurfaces {

    private RegistryBuilderSurfaces() {}

    /** Derives the structured contract entries from the {@code registry_types} output (deterministic
     * order: registry key, then type name). */
    public static List<RegistryBuilderSurfaceEntry> derive(RegistryTypesPoint.RegistryTypes types) {
        List<RegistryBuilderSurfaceEntry> entries = new ArrayList<>();
        var classes = types.builderClasses().values().stream().flatMap(named -> named.values().stream())
                .distinct().sorted(Comparator.comparing(Class::getName)).toList();
        var names = new HashMap<Class<?>, String>();
        var used = new HashSet<String>();
        classes.forEach(type -> used.add(type.getSimpleName()));
        used.add("FoodBuilder");
        for (var type : classes) {
            String name = type.getSimpleName();
            if (name.equals("FoodBuilder") || classes.stream().anyMatch(other -> other != type
                    && other.getSimpleName().equals(type.getSimpleName()))) {
                name = "RegistryBuilder_" + HexFormat.of().formatHex(
                        type.getName().getBytes(StandardCharsets.UTF_8));
                while (!used.add(name)) name += "_";
            }
            names.put(type, name);
        }
        types.builderClasses().keySet().stream()
                .sorted(Comparator.comparing(key -> key.identifier().toString()))
                .forEach(registry -> types.builderClassesOf(registry).forEach((typeName, builderClass) -> {
                    String defaultTypeName = types.defaults().get(registry);
                    entries.add(entryOf(registry, typeName, builderClass, names,
                            typeName.equals(defaultTypeName) ? sugarOf(registry) : null));
                }));
        return List.copyOf(entries);
    }

    /** Registers the derived entries into type_docs; NekoRegistryPointsPlugin.registerTypeDocs calls it. */
    public static void register(TypeDocsRegister registry, RegistryTypesPoint.RegistryTypes types) {
        derive(types).forEach(registry::registerRegistryBuilderSurface);
    }

    /** Associates the actual STARTUP proxy methods with contract-derived builders in an isolated TS namespace. */
    public static void register(TypeDocsRegister registry, RegistryInfosPoint.RegistryInfos infos,
                                RegistryTypesPoint.RegistryTypes types) {
        var startupKeys = infos.startupRegistries().stream().map(key -> key.identifier().toString())
                .collect(Collectors.toSet());
        List<RegistryBuilderSurfaceEntry> entries = derive(types).stream()
                .filter(entry -> startupKeys.contains(entry.registryKey()))
                .toList();
        var payload = StartupRegistryEventSurface.derive(infos, types, entries);
        if (entries.isEmpty()) {
            registry.registerRegistryBuilderSurface(RegistryBuilderSurfaceEntry.eventOnly(payload));
            return;
        }
        entries.stream().map(entry -> new RegistryBuilderSurfaceEntry(entry.builderName(), entry.registryKey(),
                entry.typeName(), entry.sugarName(), entry.members(), entry.description(), payload, entry.nestedBuilders()))
                .forEach(registry::registerRegistryBuilderSurface);
    }

    private static RegistryBuilderSurfaceEntry entryOf(
            ResourceKey<? extends Registry<?>> registryKey, String typeName,
            Class<? extends RegistryObjectBuilder<?>> builderClass, Map<Class<?>, String> exportedNames, String sugarName) {
        RegistryBuilderContract contract = RegistryBuilderContract.of(builderClass);
        List<RegistryBuilderSurfaceEntry.Member> members = new ArrayList<>();
        for (RegistryBuilderContract.Member member : contract.members()) {
            switch (member.kind()) {
                case WRITABLE_PROPERTY -> members.add(new RegistryBuilderSurfaceEntry.Member(
                        member.name(), RegistryBuilderSurfaceEntry.MemberKind.WRITABLE_PROPERTY,
                        member.tsType(exportedNames), member.pyType(exportedNames)));
                case READ_ONLY_PROPERTY -> members.add(new RegistryBuilderSurfaceEntry.Member(
                        member.name(), RegistryBuilderSurfaceEntry.MemberKind.READ_ONLY_PROPERTY,
                        member.tsType(exportedNames), member.pyType(exportedNames)));
                case METHOD -> member.overloads().stream()
                        .sorted(Comparator.comparingInt(Method::getParameterCount)
                                .thenComparing(method -> Arrays.toString(method.getParameterTypes())))
                        .map(method -> new RegistryBuilderSurfaceEntry.Member(
                                member.name(), RegistryBuilderSurfaceEntry.MemberKind.METHOD,
                                tsSignature(method), pySignature(method)))
                        .distinct()
                        .forEach(members::add);
            }
        }
        return new RegistryBuilderSurfaceEntry(
                exportedNames.get(builderClass),
                registryKey.identifier().toString(),
                typeName,
                sugarName,
                members,
                "Startup registry builder for '" + registryKey.identifier() + "' (type '" + typeName
                        + "'); derived from contract reflection, property writes and explicit setters hit the same setter.",
                null, nestedBuilders(builderClass));
    }

    private static List<RegistryBuilderSurfaceEntry> nestedBuilders(Class<?> builderClass) {
        boolean hasFoodCallback = Arrays.stream(builderClass.getMethods())
                .flatMap(method -> Arrays.stream(method.getGenericParameterTypes()))
                .anyMatch(parameter -> parameter instanceof ParameterizedType callback
                        && callback.getRawType() == Consumer.class
                        && callback.getActualTypeArguments()[0] == FoodBuilderJS.class);
        if (!hasFoodCallback) {
            return List.of();
        }
        Class<?> food = FoodBuilderJS.class;
        var members = Arrays.stream(food.getMethods())
                .filter(method -> method.getDeclaringClass() == food
                        && !method.isAnnotationPresent(HideFromJS.class))
                .sorted(Comparator.comparing(Method::getName).thenComparing(Method::toGenericString))
                .map(method -> new RegistryBuilderSurfaceEntry.Member(method.getName(),
                        RegistryBuilderSurfaceEntry.MemberKind.METHOD, tsSignature(method), pySignature(method)))
                .distinct()
                .toList();
        return List.of(new RegistryBuilderSurfaceEntry("FoodBuilder", "", food.getName(), null, members,
                "Nested food configuration derived from the callback's public host methods."));
    }

    /** Sugar method name, derived by the same rule as RegistryEventJS' bySugar keys: the path in
     * snake_case becomes lowerCamelCase. */
    private static String sugarOf(ResourceKey<? extends Registry<?>> key) {
        String[] parts = key.identifier().getPath().split("_");
        StringBuilder name = new StringBuilder(parts[0]);
        for (int i = 1; i < parts.length; i++) {
            if (parts[i].isEmpty()) {
                continue;
            }
            name.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1));
        }
        return name.toString();
    }

    /** Renders the TypeScript signature of one reflected overload without changing its arity. */
    private static String tsSignature(Method method) {
        StringBuilder sb = new StringBuilder(method.getName()).append('(');
        Parameter[] parameters = method.getParameters();
        for (int parameterIndex = 0; parameterIndex < parameters.length; parameterIndex++) {
            if (parameterIndex > 0) {
                sb.append(", ");
            }
            if (method.isVarArgs() && parameterIndex == parameters.length - 1) {
                sb.append("...").append(paramName(parameters[parameterIndex], parameterIndex))
                        .append(tsParamShape(parameters[parameterIndex]));
            } else {
                sb.append(paramName(parameters[parameterIndex], parameterIndex))
                        .append(tsParamShape(parameters[parameterIndex]));
            }
        }
        sb.append("): ").append(method.getReturnType() == void.class || method.getReturnType() == Void.class
                ? "void"
                : RegistryBuilderContract.tsTypeOf(method.getReturnType()));
        return sb.toString();
    }

    private static String tsParamShape(Parameter param) {
        Class<?> type = param.getType();
        if (type == Identifier.class) {
            return ": string";
        }
        if (Consumer.class.isAssignableFrom(type)) {
            if (param.getParameterizedType() instanceof ParameterizedType callback
                    && callback.getActualTypeArguments()[0] == FoodBuilderJS.class) {
                return ": (build: FoodBuilder) => void";
            }
            return ": (b: any) => void";
        }
        if (type.isArray()) {
            return ": " + RegistryBuilderContract.tsTypeOf(type.getComponentType()) + "[]";
        }
        return ": " + RegistryBuilderContract.tsTypeOf(param.getParameterizedType())
                + (param.isAnnotationPresent(ScriptNullable.class) ? " | null" : "");
    }

    /** Renders the Python signature from the same reflected overload as TypeScript. */
    private static String pySignature(Method method) {
        StringBuilder sb = new StringBuilder("def ").append(method.getName()).append("(self");
        Parameter[] parameters = method.getParameters();
        for (int parameterIndex = 0; parameterIndex < parameters.length; parameterIndex++) {
            sb.append(", ");
            if (method.isVarArgs() && parameterIndex == parameters.length - 1) {
                sb.append("*").append(paramName(parameters[parameterIndex], parameterIndex)).append(": ")
                        .append(RegistryBuilderContract.pyTypeOf(parameters[parameterIndex].getType().getComponentType()));
            } else {
                sb.append(paramName(parameters[parameterIndex], parameterIndex))
                        .append(pyParamShape(parameters[parameterIndex]));
            }
        }
        sb.append(") -> ").append(method.getReturnType() == void.class || method.getReturnType() == Void.class
                ? "None"
                : RegistryBuilderContract.pyTypeOf(method.getReturnType()));
        return sb.append(": ...").toString();
    }

    private static String pyParamShape(Parameter param) {
        Class<?> type = param.getType();
        if (type == Identifier.class) {
            return ": str";
        }
        if (Consumer.class.isAssignableFrom(type)) {
            if (param.getParameterizedType() instanceof ParameterizedType callback
                    && callback.getActualTypeArguments()[0] == FoodBuilderJS.class) {
                return ": Callable[[FoodBuilder], None]";
            }
            return ": Callable[[Any], None]";
        }
        if (type.isArray()) {
            return ": list[" + RegistryBuilderContract.pyTypeOf(type.getComponentType()) + "]";
        }
        return ": " + RegistryBuilderContract.pyTypeOf(param.getParameterizedType())
                + (param.isAnnotationPresent(ScriptNullable.class) ? " | None" : "");
    }

    private static String paramName(Parameter param, int index) {
        return param.isNamePresent() && !param.getName().startsWith("arg")
                ? param.getName()
                : "arg" + index;
    }
}
