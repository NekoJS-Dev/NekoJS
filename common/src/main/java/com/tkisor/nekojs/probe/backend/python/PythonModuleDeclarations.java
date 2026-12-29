package com.tkisor.nekojs.probe.backend.python;

import com.tkisor.nekojs.api.module.ModuleApi;
import com.tkisor.nekojs.api.module.ModuleContract;
import com.tkisor.nekojs.api.module.ModuleIndex;
import com.tkisor.nekojs.api.module.ModuleNames;
import com.tkisor.nekojs.api.module.ModuleType;
import com.tkisor.nekojs.api.module.ScriptModule;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/// Stub packages use the same reversible module names as Python import lowering.
/// An alias imports the canonical declarations so its classes have the same identity.
public final class PythonModuleDeclarations {
    private static final String MARKER = "# NekoJS script module namespace.\n";

    private PythonModuleDeclarations() {}

    public static Map<String, String> render(List<ModuleContract> modules) {
        var index = ModuleIndex.of(modules);
        var files = new TreeMap<String, String>();
        for (var module : modules) {
            String path = ModuleNames.pythonPath(module.id());
            String override = module.declarations().get("python");
            List<ModuleApi.Value> values = module.api().values();
            var links = index.reexports(module.id());
            boolean implicitDefault = module.format() == ScriptModule.Format.COMMON_JS
                    && values.stream().noneMatch(value -> value.name().equals("default"))
                    && links.stream().noneMatch(link -> !link.typeOnly() && link.exported().equals("default"));
            var names = names(module.api(), links, implicitDefault);
            String source = override != null ? override.stripTrailing() + "\n"
                    : render(module.api(), links, implicitDefault, names);
            publish(files, path, source);
            for (String alias : module.aliases()) {
                String exports = override == null ? aliases(names, path) : "from " + path + " import *\n";
                publish(files, ModuleNames.pythonPath(alias), exports);
            }
        }
        return Collections.unmodifiableMap(files);
    }

    private static void publish(Map<String, String> files, String packageName, String content) {
        String path = packageName.replace('.', '/');
        for (int i = path.indexOf('/', "nekojs/".length()); i >= 0; i = path.indexOf('/', i + 1)) {
            files.putIfAbsent(path.substring(0, i) + "/__init__.pyi", MARKER);
        }
        String previous = files.put(path + "/__init__.pyi", content);
        if (previous != null && !previous.equals(MARKER)) {
            throw new IllegalArgumentException("Two module declarations map to " + packageName);
        }
    }

    private static Set<String> names(ModuleApi api, List<ModuleApi.Reexport> links, boolean implicitDefault) {
        Set<String> names = new LinkedHashSet<>();
        api.types().forEach(type -> names.add(type.name()));
        api.values().forEach(value -> names.add(value.name()));
        links.forEach(item -> names.add(item.exported()));
        if (implicitDefault) names.add("default");
        names.removeIf(name -> !PythonModuleTypes.identifier(name));
        return names;
    }

    private static String aliases(Set<String> names, String path) {
        var alias = new StringBuilder("# Re-export the same module API.\n");
        for (String name : names) {
            alias.append("from ").append(path).append(" import ").append(name).append(" as ").append(name).append('\n');
        }
        return alias.toString();
    }

    private static String render(ModuleApi api, List<ModuleApi.Reexport> links,
                                 boolean implicitDefault, Set<String> names) {
        var types = new PythonModuleTypes(api, names);
        var out = new StringBuilder();
        for (var link : links) {
            if (!PythonModuleTypes.identifier(link.exported())) continue;
            String owner = ModuleNames.pythonPath(link.specifier());
            if (link.imported().equals("*")) {
                out.append("import ").append(owner);
            } else if (PythonModuleTypes.identifier(link.imported())) {
                out.append("from ").append(owner).append(" import ").append(link.imported());
            } else {
                types.value(out, new ModuleApi.Value(link.exported(), ModuleType.Primitive.UNKNOWN));
                continue;
            }
            out.append(" as ").append(link.exported()).append('\n');
        }
        for (var definition : api.types()) {
            if (PythonModuleTypes.identifier(definition.name())) types.definition(out, definition);
        }
        for (var value : api.values()) {
            if (PythonModuleTypes.identifier(value.name())) types.value(out, value);
        }
        if (implicitDefault) {
            var members = api.values().stream().map(value -> new ModuleType.Member(value.name(), value.type())).toList();
            types.value(out, new ModuleApi.Value("default", new ModuleType.Shape(members)));
        }
        if (!links.isEmpty() && !names.contains("__all__")) {
            // Stub imports with a different local name are private unless listed explicitly.
            out.append("\n__all__ = [");
            for (String name : names) out.append("'").append(name).append("', ");
            out.append("]\n");
        }
        return types.finish(out);
    }
}
