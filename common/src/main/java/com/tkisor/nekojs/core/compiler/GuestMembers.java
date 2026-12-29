package com.tkisor.nekojs.core.compiler;

import graal.graalvm.polyglot.proxy.ProxyObject;

import java.util.Set;

/// GraalJS exposes Java strings as JavaScript strings. Dynamic objects returned
/// by host calls can supply additional keys at runtime.
final class GuestMembers {
    private GuestMembers() {}

    private static final Set<String> STRINGS = Set.of(
            "at", "charAt", "charCodeAt", "codePointAt", "concat", "endsWith", "includes", "indexOf",
            "isWellFormed", "lastIndexOf", "localeCompare", "match", "matchAll", "normalize", "padEnd",
            "padStart", "repeat", "replace", "replaceAll", "search", "slice", "split", "startsWith",
            "substr", "substring", "toLocaleLowerCase", "toLocaleUpperCase", "toLowerCase", "toString",
            "toUpperCase", "toWellFormed", "trim", "trimEnd", "trimLeft", "trimRight", "trimStart", "valueOf");

    static boolean stringMember(Class<?> type, String name) {
        return type == String.class && ("length".equals(name) || STRINGS.contains(name));
    }

    static boolean dynamic(Set<Class<?>> types) {
        return types.stream().anyMatch(ProxyObject.class::isAssignableFrom);
    }
}
