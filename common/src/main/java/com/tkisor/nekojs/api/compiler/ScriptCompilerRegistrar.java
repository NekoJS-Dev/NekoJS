package com.tkisor.nekojs.api.compiler;

import java.util.Set;

/// Plugin-facing contract for registering script compilers, language frontends, and extra script
/// file extensions during `NekoJSPlugin#registerScriptCompilers`.
public interface ScriptCompilerRegistrar {

    /// Registers a named compiler frontend once in both the selectable frontend catalog and
    /// automatic extension lookup. Both lookups use only the declared extensions.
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

    /// Binds an unnamed compiler to exactly one extension for discovery and automatic lookup.
    void register(String extension, IScriptCompiler compiler);

    /// Registers a language for automatic lookup. A nonempty set limits matching to those
    /// extensions. With an empty set, [IScriptCompiler#canCompile(String)] decides each match.
    void registerLanguage(String id, Set<String> extensions, IScriptCompiler compiler);

    /// Replaces any existing automatic-lookup entries with the given language `id` without removing
    /// explicitly registered named frontends. Uses the same matching rules as
    /// [#registerLanguage(String, Set, IScriptCompiler)].
    void replaceLanguage(String id, Set<String> extensions, IScriptCompiler compiler);

    /// Marks an additional file extension as a recognized script extension.
    void registerExtension(String extension);
}
