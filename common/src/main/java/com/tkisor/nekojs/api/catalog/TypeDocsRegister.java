package com.tkisor.nekojs.api.catalog;

/// Registrar for type documentation, manual declarations, class declaration overrides, and
/// typed builder surfaces consumed by Probe backends.
public interface TypeDocsRegister {
    void register(TypeDocCatalogEntry entry);

    void registerManualDeclaration(ManualDeclarationCatalogEntry entry);

    /// Registers a global replacement for a generated Java class's TypeScript module body.
    default void registerClassDeclaration(ClassDeclarationCatalogEntry entry) {
        throw new UnsupportedOperationException("[NEKO-4031] Class declaration registration rejected: "
                + "this type-docs collector does not support replacements");
    }

    /// Registers one exact TypeScript Bean alias exclusion while retaining its real accessor.
    default void registerBeanAliasExclusion(BeanAliasExclusionCatalogEntry entry) {
        throw new UnsupportedOperationException("[NEKO-4047] Bean alias exclusion rejected: "
                + "this type-docs collector does not support exclusions");
    }

    /// Registers an exact TypeScript method projection onto its retained Bean getter.
    default void registerBeanMethodProjection(BeanMethodProjectionCatalogEntry entry) {
        throw new UnsupportedOperationException("[NEKO-4053] Bean method projection rejected: "
                + "this type-docs collector does not support projections");
    }

    /// Registers the builder contract shared by declaration backends.
    /// The default is a no-op for compatibility with existing implementations.
    default void registerRegistryBuilderSurface(RegistryBuilderSurfaceEntry entry) {
    }
}
