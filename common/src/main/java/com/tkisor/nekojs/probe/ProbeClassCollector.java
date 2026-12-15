package com.tkisor.nekojs.probe;

import com.tkisor.nekojs.NekoJS;
import com.tkisor.nekojs.api.catalog.BindingCatalogEntry;
import com.tkisor.nekojs.api.catalog.EventCatalogEntry;
import com.tkisor.nekojs.api.catalog.NekoScriptCatalogSnapshot;
import com.tkisor.nekojs.core.reflect.FunctionalInterfaceResolver;
import com.tkisor.nekojs.core.reflect.JavaGenericTypes;
import com.tkisor.nekojs.probe.ir.TypeReflector;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.api.ScriptTypeViews;
import com.tkisor.nekojs.api.catalog.ModuleBindingCatalogEntry;
import com.tkisor.nekojs.api.catalog.ModuleEventCatalogEntry;
import com.tkisor.nekojs.core.mixin.MixinCarriers;
import com.tkisor.nekojs.probe.backend.typescript.MixinHookDeclarations;
import java.util.stream.Stream;

/// Collects the classes reachable from probe inputs within the configured package and depth limits.
final class ProbeClassCollector {

    private ProbeClassCollector() {
    }

    /// Returns classes in fully qualified name order. Seeds start at depth zero;
    /// a nonpositive `scan.maxDepth` selects the default depth of five.
    static LinkedHashSet<Class<?>> collect(NekoScriptCatalogSnapshot snapshot, ProbeConfig cfg) {
        return collect(snapshot, cfg, new ArrayList<>());
    }

    static LinkedHashSet<Class<?>> collect(NekoScriptCatalogSnapshot snapshot, ProbeConfig cfg, List<String> warnings) {
        List<String> platformPkgs = ProbeConfigLoader.platformDefaultPackages();
        Set<String> forcedPkgs = cfg.forcedPackages();
        LinkedHashSet<Class<?>> visited = new LinkedHashSet<>();
        Queue<Object[]> queue = new LinkedList<>();

        for (EventCatalogEntry event : Stream.concat(snapshot.events().stream(),
                snapshot.moduleEvents().stream().map(ModuleEventCatalogEntry::event)).toList()) {
            if (event.eventType() != null) queue.add(new Object[]{event.eventType(), 0});
            if (event.dispatchKeyType() != null) queue.add(new Object[]{event.dispatchKeyType(), 0});
        }
        for (BindingCatalogEntry binding : Stream.concat(snapshot.bindings().stream(),
                snapshot.moduleBindings().stream().map(ModuleBindingCatalogEntry::binding)).toList()) {
            if (binding.javaType() != null) queue.add(new Object[]{binding.javaType(), 0});
            for (Class<?> extra : binding.extraDocTypes()) {
                queue.add(new Object[]{extra, 0});
            }
        }

        // Whole-field recipe inputs can introduce host types absent from event and binding signatures.
        for (var namespace : snapshot.recipeNamespaces()) {
            for (var schema : namespace.schemaTypes()) {
                if (schema.unsupportedReason() != null) continue;
                for (var field : schema.fields()) collectShapeToQueue(field.inputShape(), queue);
            }
        }

        // Authored declarations can reference types absent from every reflected signature.
        // Treat those dependencies as seeds so they share scan filters, IR edits, and depth limits.
        for (var declaration : snapshot.classDeclarations()) {
            if (!passesScanFilter(cfg, declaration.targetType().getName(), platformPkgs, forcedPkgs)) continue;
            queue.add(new Object[]{declaration.targetType(), 0});
            declaration.imports().stream().sorted(Comparator.comparing(Class::getName))
                    .forEach(imported -> queue.add(new Object[]{imported, 0}));
        }

        for (String name : MixinHookDeclarations.referencedClasses(
                MixinCarriers.discover())) {
            try { queue.add(new Object[]{Class.forName(name, false, ProbeClassCollector.class.getClassLoader()), 0}); }
            catch (ClassNotFoundException | LinkageError failure) { warnings.add("Installed mixin hook type unavailable: " + name); }
        }

        int maxDepth = cfg.scan().maxDepth() <= 0 ? 5 : cfg.scan().maxDepth();

        while (!queue.isEmpty()) {
            Object[] entry = queue.poll();
            Class<?> cls = (Class<?>) entry[0];
            int depth = (int) entry[1];

            if (depth > maxDepth) continue;
            if (cls == null || cls.isPrimitive() || cls == Object.class) continue;
            if (visited.contains(cls)) continue;
            if (!passesScanFilter(cfg, cls.getName(), platformPkgs, forcedPkgs)) continue;

            visited.add(cls);

            int nextDepth = depth + 1;
            if (nextDepth > maxDepth) continue;

            try {
                if (cls.getGenericSuperclass() != null) collectTypeToQueue(cls.getGenericSuperclass(), queue, nextDepth);
                for (Type iface : cls.getGenericInterfaces()) collectTypeToQueue(iface, queue, nextDepth);
                for (TypeVariable<?> variable : JavaGenericTypes.parameters(cls)) {
                    for (Type bound : variable.getBounds()) collectTypeToQueue(bound, queue, nextDepth);
                }

                for (Constructor<?> ctor : TypeReflector.declarationConstructors(cls)) {
                    for (Type p : ctor.getGenericParameterTypes()) collectTypeToQueue(p, queue, nextDepth);
                    for (TypeVariable<?> variable : ctor.getTypeParameters()) {
                        for (Type bound : variable.getBounds()) collectTypeToQueue(bound, queue, nextDepth);
                    }
                }
                for (Method method : TypeReflector.scanDeclarationMethods(cls).methods()) {
                    if (Modifier.isPublic(method.getModifiers())) {
                        collectTypeToQueue(method.getGenericReturnType(), queue, nextDepth, true);
                        for (Type p : method.getGenericParameterTypes()) collectTypeToQueue(p, queue, nextDepth);
                        for (TypeVariable<?> variable : method.getTypeParameters()) {
                            for (Type bound : variable.getBounds()) collectTypeToQueue(bound, queue, nextDepth);
                        }
                    }
                }
                for (Field field : cls.getDeclaredFields()) {
                    if (Modifier.isPublic(field.getModifiers())) collectTypeToQueue(field.getGenericType(), queue, nextDepth);
                }
            } catch (RuntimeException | LinkageError unavailable) {
                // A missing signature dependency can stop traversal of this class without affecting other queued types.
                String warning = "[NEKO-4029] Probe type scan incomplete for " + cls.getName()
                        + "; reachable declarations may be missing (" + unavailable + ")";
                warnings.add(warning);
                NekoJS.LOGGER.warn(warning, unavailable);
            }
        }

        List<Class<?>> sorted = new ArrayList<>(visited);
        sorted.sort(Comparator.comparing(Class::getName));
        return new LinkedHashSet<>(sorted);
    }

    /// Exclusions take precedence even in `FULL` mode and for explicitly requested packages.
    private static boolean passesScanFilter(ProbeConfig cfg, String fqn, List<String> platformPkgs, Set<String> forcedPkgs) {
        if (cfg.isExcluded(fqn)) return false;
        if (cfg.scan().mode() == ProbeConfig.ScanConfig.ScanMode.FULL) return true;
        if (cfg.isRelevantClass(fqn, platformPkgs)) return true;
        for (String pkg : forcedPkgs) {
            if (ProbeConfig.matchesPackageRule(pkg, fqn)) return true;
        }
        return false;
    }

    private static void collectShapeToQueue(AdapterInputShape shape, Queue<Object[]> queue) {
        if (shape instanceof AdapterInputShape.HostValue host) {
            queue.add(new Object[]{host.cls(), 0});
        } else if (shape instanceof AdapterInputShape.ArrayOfValue array) {
            collectShapeToQueue(array.element(), queue);
        } else if (shape instanceof AdapterInputShape.UnionValue union) {
            union.members().forEach(member -> collectShapeToQueue(member, queue));
        } else if (shape instanceof AdapterInputShape.ObjectValue object) {
            object.slots().forEach(slot -> collectShapeToQueue(slot.shape(), queue));
        } else if (shape instanceof AdapterInputShape.TemplateValue template) {
            collectShapeToQueue(template.hole(), queue);
        } else if (shape instanceof AdapterInputShape.NamedValue named) {
            collectShapeToQueue(named.shape(), queue);
        } else if (shape instanceof AdapterInputShape.CallableValue callable) {
            callable.parameters().forEach(parameter -> collectShapeToQueue(parameter.shape(), queue));
            collectShapeToQueue(callable.result(), queue);
        }
    }

    private static void collectTypeToQueue(Type type, Queue<Object[]> queue, int depth) {
        collectTypeToQueue(type, queue, depth, false);
    }

    private static void collectTypeToQueue(Type type, Queue<Object[]> queue, int depth, boolean output) {
        if (type instanceof Class<?> cls) {
            if (cls.isArray()) {
                // Array dimensions do not add signature edges; scan the actual component at this depth.
                collectTypeToQueue(cls.getComponentType(), queue, depth, false);
            } else {
                queue.add(new Object[]{output ? ScriptTypeViews.outputClass(cls) : cls, depth});
            }
        } else if (type instanceof ParameterizedType pt) {
            if (pt.getRawType() instanceof Class<?> rawCls) {
                queue.add(new Object[]{rawCls, depth});
            }
            boolean functional = FunctionalInterfaceResolver.resolve(pt) != null;
            for (Type arg : JavaGenericTypes.arguments(pt)) {
                if (functional && arg instanceof WildcardType wildcard) {
                    // Callback signatures project wildcard bounds into concrete host parameter types.
                    // Follow only these bounds, through the existing depth and package filters.
                    for (Type bound : wildcard.getLowerBounds()) collectTypeToQueue(bound, queue, depth, false);
                    for (Type bound : wildcard.getUpperBounds()) collectTypeToQueue(bound, queue, depth, false);
                } else {
                    collectTypeToQueue(arg, queue, depth, false);
                }
            }
        } else if (type instanceof GenericArrayType gat) {
            collectTypeToQueue(gat.getGenericComponentType(), queue, depth, false);
        } else if (type instanceof WildcardType wildcard) {
            // Ordinary wildcard slots render their upper bound, even inside non-functional containers.
            // The bound is part of this signature edge; its members still use the next BFS depth.
            for (Type bound : wildcard.getUpperBounds()) collectTypeToQueue(bound, queue, depth, false);
        }
        // Declaration parameter bounds are queued explicitly at their owner's next depth.
        // Other nested type variables do not expand the scan.
    }
}
