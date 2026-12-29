package com.tkisor.nekojs.api.module;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/// One plugin-contributed source unit. Registration declares the import surface and its
/// dependencies. The filename supplies the source extension. A module may pin a named frontend
/// independently of the engine's user-script settings.
public record ScriptModule(String id, List<String> aliases, String filename, String source,
                           String frontend, List<String> requires, Format format, ModuleApi api,
                           Map<String, String> declarations) {
    /// Public modules are importable. Bootstrap scripts initialize a context, and private
    /// resources are evaluated only by their owner, such as the built-in error dashboard.
    public enum Format {
        ES_MODULE, COMMON_JS, BOOTSTRAP, RESOURCE;

        public boolean isPublic() {
            return this == ES_MODULE || this == COMMON_JS;
        }
    }

    public ScriptModule {
        ModuleNames.requireSpecifier(id);
        aliases = ModuleNames.aliases(id, aliases);
        if (filename == null || filename.isBlank() || filename.indexOf('\0') >= 0
                || filename.lastIndexOf('.') <= Math.max(filename.lastIndexOf('/'), filename.lastIndexOf('\\'))
                || filename.endsWith(".")) {
            throw new IllegalArgumentException("Module " + id + " needs a source filename with an extension");
        }
        Objects.requireNonNull(source, "source");
        if (frontend != null && frontend.isBlank()) {
            throw new IllegalArgumentException("Empty frontend ID for module " + id);
        }
        requires = List.copyOf(requires);
        requires.forEach(ModuleNames::requireSpecifier);
        Objects.requireNonNull(format, "format");
        Objects.requireNonNull(api, "api");
        declarations = Map.copyOf(declarations);
        declarations.forEach((key, content) -> {
            if (key.isBlank() || content.isBlank()) {
                throw new IllegalArgumentException("Empty target declaration for module " + id);
            }
        });
        if (format == Format.RESOURCE && !requires.isEmpty()) {
            throw new IllegalArgumentException("A private resource has no installation dependencies: " + id);
        }
        if (!format.isPublic() && (!aliases.isEmpty() || !api.isEmpty() || !declarations.isEmpty())) {
            throw new IllegalArgumentException("Private module " + id + " cannot publish aliases or declarations");
        }
    }

    public boolean isPublic() {
        return format.isPublic();
    }

    public List<String> specifiers() {
        return ModuleNames.specifiers(id, aliases);
    }

    public static Builder builder(String id) {
        return new Builder(id);
    }

    public static final class Builder {
        private final String id;
        private final List<String> aliases = new ArrayList<>();
        private final List<String> dependencies = new ArrayList<>();
        private final Map<String, String> declarations = new LinkedHashMap<>();
        private String filename;
        private String source;
        private String frontend;
        private Format format = Format.ES_MODULE;
        private ModuleApi api = ModuleApi.empty();

        private Builder(String id) {
            this.id = ModuleNames.requireSpecifier(id);
        }

        public Builder alias(String alias) {
            aliases.add(alias);
            return this;
        }

        public Builder source(String filename, String source) {
            this.filename = filename;
            this.source = Objects.requireNonNull(source, "source");
            return this;
        }

        /// Loads a UTF-8 classpath resource using the contributing plugin's class loader.
        public Builder resource(Class<?> owner, String resource) {
            try (var in = owner.getResourceAsStream(resource)) {
                if (in == null) throw new IllegalArgumentException("Missing source for module " + id + ": " + resource);
                return source(resource.startsWith("/") ? resource.substring(1) : resource,
                        new String(in.readAllBytes(), StandardCharsets.UTF_8));
            } catch (IOException failure) {
                throw new UncheckedIOException("Could not read source for module " + id + ": " + resource, failure);
            }
        }

        public Builder frontend(String frontend) {
            this.frontend = Objects.requireNonNull(frontend, "frontend");
            return this;
        }

        public Builder requires(String id) {
            dependencies.add(id);
            return this;
        }

        public Builder format(Format format) {
            this.format = format;
            return this;
        }

        /// Refines inferred declarations by name. Use this for dynamic exports.
        public Builder api(ModuleApi overrides) {
            this.api = overrides;
            return this;
        }

        /// Provides a complete target-specific declaration for syntax beyond the portable model.
        /// The backend owns alias projection. Other languages still receive the extracted API.
        public Builder declaration(String language, String content) {
            if (declarations.putIfAbsent(language, Objects.requireNonNull(content, "content")) != null) {
                throw new IllegalArgumentException("Duplicate " + language + " declaration for module " + id);
            }
            return this;
        }

        public ScriptModule build() {
            return new ScriptModule(id, aliases, filename, source, frontend, dependencies, format, api, declarations);
        }
    }
}
