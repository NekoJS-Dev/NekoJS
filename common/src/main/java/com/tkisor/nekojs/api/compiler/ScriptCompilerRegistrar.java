package com.tkisor.nekojs.api.compiler;

import java.util.Set;

/// Plugin-facing contract for registering script compilers, language frontends, and extra script
/// file extensions during `NekoJSPlugin#registerScriptCompilers`.
public interface ScriptCompilerRegistrar {

    /// Registers a named compiler frontend once in both the selectable frontend catalog and
    /// automatic extension lookup.
    ///
    /// @param id                     unique lowercase namespaced frontend ID (e.g. `"example:py"`)
    /// @param implementationRevision nonempty revision string bumped when output semantics change
    /// @param languageId             language identifier (e.g. `"python"`)
    /// @param extensions             file extensions handled by this frontend (e.g. `Set.of(".py")`)
    /// @param compiler               compiler implementation translating source to JavaScript
    /// @param semantics              declared source, output, and authoring capabilities
    void registerFrontend(String id, String implementationRevision, String languageId,
                          Set<String> extensions, IScriptCompiler compiler, FrontendSemantics semantics);

    /// Registers an unnamed script compiler matched via [IScriptCompiler#canCompile(String)].
    void register(IScriptCompiler compiler);

    /// Registers an extra script extension together with an unnamed compiler.
    void register(String extension, IScriptCompiler compiler);

    /// Registers a language entry for `id` mapping `extensions` to `compiler` (automatic lookup
    /// only, without adding a named frontend catalog entry).
    void registerLanguage(String id, Set<String> extensions, IScriptCompiler compiler);

    /// Replaces any existing automatic-lookup entries with the given language `id` without removing
    /// explicitly registered named frontends.
    void replaceLanguage(String id, Set<String> extensions, IScriptCompiler compiler);

    /// Marks an additional file extension as a recognized script extension.
    void registerExtension(String extension);
}
