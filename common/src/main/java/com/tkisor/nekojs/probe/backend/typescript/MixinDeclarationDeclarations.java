package com.tkisor.nekojs.probe.backend.typescript;

import com.tkisor.nekojs.core.mixin.MixinPlan;
import java.lang.invoke.MethodType;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.TreeMap;
import java.util.TreeSet;

/** Declaration-only completion in the exact runtime namespace; never a runtime module. */
final class MixinDeclarationDeclarations {
    private MixinDeclarationDeclarations() {}

    static String render(Collection<Class<?>> classes, Collection<String> warnings) {
        var targets = new TreeMap<String, TreeSet<String>>();
        for (Class<?> target : classes) {
            if (target.isArray() || target.isPrimitive() || isExcludedJdkTarget(target)) continue;
            var selectors = new TreeSet<String>();
            try {
                // Declared methods only: inherited selectors cannot be injected into this class.
                for (var method : target.getDeclaredMethods()) {
                    if (Modifier.isAbstract(method.getModifiers()) || Modifier.isNative(method.getModifiers())
                            || method.isSynthetic() || method.isBridge()) continue;
                    String descriptor = MethodType.methodType(method.getReturnType(), method.getParameterTypes())
                            .toMethodDescriptorString();
                    try {
                        MixinPlan.Descriptor.parse(descriptor);
                        selectors.add(method.getName() + descriptor);
                    } catch (IllegalArgumentException unsupportedAbi) {
                        // Skip descriptors rejected by the MixinPlan ABI parser.
                    }
                }
                targets.put(target.getName(), selectors);
            } catch (LinkageError | RuntimeException unavailable) {
                warnings.add("MixinJS declaration completion unavailable for " + target.getName() + ": " + unavailable);
            }
        }
        var out = new StringBuilder("""
                // Generated for the isolated mixins editor project, not ordinary script execution.
                declare module "nekojs/mixin" {
                  interface Targets {
                """);
        targets.forEach((name, selectors) -> out.append("    ").append('"').append(name).append('"').append(": ")
                .append(selectors.isEmpty() ? "never" : String.join(" | ", selectors.stream()
                        .map(selector -> '"' + selector + '"').toList())).append(";\n"));
        return out.append("""
                  }
                  /** Unscanned classes remain possible; the compiler validates their exact target bytes. */
                  type ClassName = keyof Targets | (string & {});
                  type Selector<T extends string> = T extends keyof Targets ? Targets[T] : `${string}(${string})${string}`;
                  interface HookBuilder {
                    /** HEAD by default. Supports HEAD, RETURN, and INVOKE. */
                    at: "HEAD" | "RETURN" | "INVOKE";
                    /** JVM invoke target (Lowner;name(args)ret); required when at is INVOKE. */
                    target: string;
                    /** 0-based invocation ordinal for INVOKE, or -1 for all matches. */
                    ordinal: number;
                    cancellable: boolean;
                    /** SERVER by default; thread must match the selected script type. */
                    scriptType: "SERVER" | "CLIENT";
                    thread: "SERVER_MAIN" | "CLIENT_MAIN";
                    require: 1;
                    /** Set true for a static target method; false by default. */
                    staticMethod: boolean;
                  }
                  interface ModifyArgBuilder {
                    /** HEAD by default. Supports HEAD and INVOKE. */
                    at: "HEAD" | "INVOKE";
                    /** JVM invoke target (Lowner;name(args)ret); required when at is INVOKE. */
                    target: string;
                    /** 0-based invocation ordinal for INVOKE, or -1 for all matches. */
                    ordinal: number;
                    /** 0-based argument index to modify. */
                    index: number;
                    /** SERVER by default; thread must match the selected script type. */
                    scriptType: "SERVER" | "CLIENT";
                    thread: "SERVER_MAIN" | "CLIENT_MAIN";
                    require: 1;
                    /** Set true for a static target method; false by default. */
                    staticMethod: boolean;
                  }
                  interface Target<T extends string> {
                    inject(selector: Selector<T>, id: `${string}:${string}`, build: (builder: HookBuilder) => undefined): void;
                    modifyArg(selector: Selector<T>, id: `${string}:${string}`, build: (builder: ModifyArgBuilder) => undefined): void;
                  }
                  export const Mixin: {
                    /** Names and descriptors belong to this Probe runtime, not a portable mapping namespace. */
                    target<T extends ClassName>(className: T, configure: (target: Target<T>) => undefined): void;
                  };
                }
                """).toString();
    }

    /**
     * Mixin runtimes cannot transform JDK bootstrap or platform classes, and reflecting their
     * private or package-private declared methods couples declarations to JDK patch releases.
     */
    private static boolean isExcludedJdkTarget(Class<?> target) {
        String name = target.getName();
        return name.startsWith("java.")
                || name.startsWith("javax.")
                || name.startsWith("jdk.")
                || name.startsWith("sun.")
                || name.startsWith("com.sun.");
    }
}
