package com.tkisor.nekojs.core.compiler.ecma;

import com.tkisor.nekojs.api.compiler.CompileOptions;
import com.tkisor.nekojs.api.module.ModuleApi;
import com.tkisor.nekojs.api.module.ModuleIndex;
import com.tkisor.nekojs.core.compiler.ecma.LocalTypes.Use;
import com.tkisor.nekojs.core.compiler.source.SourceText;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/// The same authored definitions feed Probe and JSX checks. Never evaluate a runtime or
/// look up files supplied by the script. Unknown factories carry no intrinsic contract.
record JsxIntrinsics(Map<String, Use> tags) {
    private static final JsxIntrinsics EMPTY = new JsxIntrinsics(Map.of());
    private static final String STANDARD = "nekojs/jsx-runtime";
    private static final String PRIMITIVES = "NekoUiPrimitivePropsByType";

    boolean available() { return !tags.isEmpty(); }
    Use get(String name) { return tags.get(name); }

    static JsxIntrinsics load(ModuleIndex modules, String name) {
        var runtime = modules.resolve(name);
        if (runtime.isEmpty()) return name.equals(STANDARD) ? Bundled.tags : EMPTY;
        boolean builtin = runtime.get().id().equals(STANDARD);
        String contract = builtin ? PRIMITIVES : "IntrinsicElements";
        var types = runtime.get().api().types();
        if (types.stream().noneMatch(t -> t.name().equals(contract) && t.authored() != null)) {
            return builtin ? Bundled.tags : EMPTY;
        }
        var source = new StringBuilder();
        for (ModuleApi.Definition type : types) {
            if (type.authored() != null && type.authored().language().equals("typescript")) {
                source.append(type.authored().source()).append('\n');
            }
        }
        return parse(source.toString(), contract);
    }

    private static JsxIntrinsics parse(String source, String contract) {
        var input = new SourceText(Path.of("jsx-runtime.ts"), source, false);
        var scope = new EcmaParser(input, EcmaDialect.TYPESCRIPT, CompileOptions.DEFAULT).typeScope();
        var binding = scope.type(contract);
        if (binding == null) return EMPTY;
        var types = new LocalTypes();
        var fields = types.fields(types.resolve(new Use(scope, binding.type())));
        if (fields == null) return EMPTY;
        var result = new HashMap<String, Use>();
        for (var field : fields) result.put(field.declaration().name(), field.type());
        return new JsxIntrinsics(Map.copyOf(result));
    }

    /// Standalone compilation has no published module index.
    private static final class Bundled {
        static final JsxIntrinsics tags = read();

        private static JsxIntrinsics read() {
            try (var source = JsxIntrinsics.class.getResourceAsStream("/nekojs/node/modules/jsx-runtime.ts")) {
                if (source == null) return EMPTY;
                return parse(new String(source.readAllBytes(), StandardCharsets.UTF_8), PRIMITIVES);
            } catch (IOException unavailable) {
                return EMPTY;
            }
        }
    }
}
