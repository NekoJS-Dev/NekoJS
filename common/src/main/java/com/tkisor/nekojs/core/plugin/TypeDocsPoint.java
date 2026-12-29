package com.tkisor.nekojs.core.plugin;

import com.tkisor.nekojs.api.NekoJSPlugin;
import com.tkisor.nekojs.api.catalog.ManualDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.ClassDeclarationCatalogEntry;
import com.tkisor.nekojs.api.catalog.BeanAliasExclusionCatalogEntry;
import com.tkisor.nekojs.api.catalog.BeanMethodProjectionCatalogEntry;
import com.tkisor.nekojs.api.catalog.RegistryBuilderSurfaceEntry;
import com.tkisor.nekojs.api.catalog.TypeDocCatalogEntry;
import com.tkisor.nekojs.api.catalog.TypeDocsRegister;
import com.tkisor.nekojs.api.plugin.NekoExtensionPoint;
import com.tkisor.nekojs.api.plugin.Sealable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/// Built-in extension point `nekojs:type_docs`. Collects lists of documentation and declaration
/// entries without keyed conflicts.
public final class TypeDocsPoint {

    /** Extension point id. */
    public static final String ID = "nekojs:type_docs";

    private TypeDocsPoint() {
    }

    /** Explicit declaration form: the plugin is collected by the {@code nekojs:type_docs} extension point, the
     * same result as overriding the matching NekoJSPlugin hook directly. */
    public interface Contributor extends NekoJSPlugin {

        /** Registers type documentation: descriptions and examples for script-side types. It feeds probe
         * output and completion. */
        default void registerTypeDocs(TypeDocsRegister registry) {
        }
    }

    /// Resolved contributions in stable plugin order, grouped by declaration category.
    record TypeDocsSnapshot(
            List<TypeDocCatalogEntry> docs,
            List<ManualDeclarationCatalogEntry> manualDeclarations,
            List<ClassDeclarationCatalogEntry> classDeclarations,
            List<BeanAliasExclusionCatalogEntry> beanAliasExclusions,
            List<BeanMethodProjectionCatalogEntry> beanMethodProjections,
            List<RegistryBuilderSurfaceEntry> registryBuilderSurfaces) {
        TypeDocsSnapshot {
            docs = docs.stream().sorted(Comparator.comparingInt(TypeDocCatalogEntry::priority)).toList();
            manualDeclarations = manualDeclarations.stream()
                    .sorted(Comparator.comparingInt(ManualDeclarationCatalogEntry::priority)).toList();
            classDeclarations = ClassDeclarationCatalogEntry.resolve(classDeclarations);
            beanAliasExclusions = beanAliasExclusions.stream().distinct().toList();
            beanMethodProjections = beanMethodProjections.stream().distinct().toList();
            registryBuilderSurfaces = registryBuilderSurfaces.stream()
                    .sorted(Comparator.comparing(RegistryBuilderSurfaceEntry::builderName)
                            .thenComparing(RegistryBuilderSurfaceEntry::typeName))
                    .toList();
        }
    }

    /** Collects documentation and declaration channels, then seals them when a snapshot is taken. */
    static final class Bucket implements TypeDocsRegister, Sealable {
        private final List<TypeDocCatalogEntry> docs = new ArrayList<>();
        private final List<ManualDeclarationCatalogEntry> manualDeclarations = new ArrayList<>();
        private final List<ClassDeclarationCatalogEntry> classDeclarations = new ArrayList<>();
        private final List<BeanAliasExclusionCatalogEntry> beanAliasExclusions = new ArrayList<>();
        private final List<BeanMethodProjectionCatalogEntry> beanMethodProjections = new ArrayList<>();
        private final List<RegistryBuilderSurfaceEntry> registryBuilderSurfaces = new ArrayList<>();
        private boolean sealed;

        private void checkSealed() {
            if (sealed) {
                throw new IllegalStateException("扩展点已 finish，累积器密封，不可再收集");
            }
        }

        @Override
        public void register(TypeDocCatalogEntry entry) {
            checkSealed();
            docs.add(Objects.requireNonNull(entry, "entry"));
        }

        @Override
        public void registerManualDeclaration(ManualDeclarationCatalogEntry entry) {
            checkSealed();
            manualDeclarations.add(Objects.requireNonNull(entry, "entry"));
        }

        @Override
        public void registerClassDeclaration(ClassDeclarationCatalogEntry entry) {
            checkSealed();
            classDeclarations.add(Objects.requireNonNull(entry, "entry"));
        }

        @Override
        public void registerBeanAliasExclusion(BeanAliasExclusionCatalogEntry entry) {
            checkSealed();
            beanAliasExclusions.add(Objects.requireNonNull(entry, "entry"));
        }

        @Override
        public void registerBeanMethodProjection(BeanMethodProjectionCatalogEntry entry) {
            checkSealed();
            beanMethodProjections.add(Objects.requireNonNull(entry, "entry"));
        }

        @Override
        public void registerRegistryBuilderSurface(RegistryBuilderSurfaceEntry entry) {
            checkSealed();
            registryBuilderSurfaces.add(Objects.requireNonNull(entry, "entry"));
        }

        TypeDocsSnapshot snapshot() {
            sealed = true;
            return new TypeDocsSnapshot(List.copyOf(docs), List.copyOf(manualDeclarations),
                    List.copyOf(classDeclarations), List.copyOf(beanAliasExclusions), List.copyOf(beanMethodProjections), List.copyOf(registryBuilderSurfaces));
        }

        @Override
        public void seal() {
            this.sealed = true;
        }
    }

    /// The extension point definition, registered from the [NekoBuiltinPointsPlugin] list.
    public static final NekoExtensionPoint<TypeDocsSnapshot> POINT =
            NekoExtensionPoint.builder(ID)
                    // Builder docs need registry_types to finish first when present.
                    // Use its ID because common cannot depend on version-specific classes.
                    .dependsOnOptional("nekojs:registry_types")
                    .initializer(context -> new Bucket())
                    .collector(NekoJSPlugin::registerTypeDocs)
                    .finisher(Bucket::snapshot)
                    .build();
}
