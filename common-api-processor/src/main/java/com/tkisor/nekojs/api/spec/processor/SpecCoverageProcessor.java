package com.tkisor.nekojs.api.spec.processor;

import com.tkisor.nekojs.api.spec.PlatformAvailability;
import com.tkisor.nekojs.api.spec.PlatformAvailabilityMatcher;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.annotation.processing.SupportedOptions;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/// Compile-time processor that checks that each platform Extension interface covers every
/// `neko$` method of the Spec interfaces it extends.
///
/// How it works: it scans every interface declared in the compilation unit. For each interface
/// that directly or indirectly extends a Spec interface (an interface annotated with
/// `@PlatformAvailability`), it checks whether each `neko$` method of the Spec is
/// **declared by that interface itself** rather than inherited from the sentinel default.
///
/// Missing coverage becomes a compile ERROR.
///
/// **Platform scope enforcement (optional)**: when the compiler receives
/// `-Anekojs.loader=<loader>` (and optionally `-Anekojs.mc=<mcVersion>`), the processor evaluates
/// each spec's [PlatformAvailability] dimensions (`loaders`, `minMc`, `maxMc`) through
/// [PlatformAvailabilityMatcher]. If the spec applies to the target loader and Minecraft version
/// but no non-Spec interface in this compilation **directly extends** that spec, it reports a
/// compile ERROR. Without `-Anekojs.loader` it only checks method coverage; when no spec interface
/// exists at all, it skips silently (or warns when target options were passed).
@SupportedAnnotationTypes("*")
@SupportedOptions({
    SpecCoverageProcessor.LOADER_OPTION,
    SpecCoverageProcessor.MC_OPTION,
    SpecCoverageProcessor.LEGACY_PLATFORM_OPTION
})
public class SpecCoverageProcessor extends AbstractProcessor {

    /// Compile option name for the target loader ID (for example `neoforge`, `fabric`, `cleanroom`).
    static final String LOADER_OPTION = "nekojs.loader";

    /// Compile option name for the target Minecraft version (for example `1.21.1`, `26.1.2`, `26.2`).
    static final String MC_OPTION = "nekojs.mc";

    /// Legacy compile option recognized solely to emit a fail-fast migration error.
    static final String LEGACY_PLATFORM_OPTION = "nekojs.platform";

    /// Packages that hold the spec interfaces; they are scanned to enumerate every spec, including
    /// the ones that exist only on the classpath.
    private static final String[] SPEC_PACKAGES = {
        "com.tkisor.nekojs.api.spec",
        "com.tkisor.nekojs.api.spec.inject"
    };

    /// Platform scope checks only care about the nekojs interface hierarchy; other packages such as
    /// `net.minecraft.*` can never be part of a spec chain.
    private static final String NEKOJS_PACKAGE_PREFIX = "com.tkisor.nekojs.";

    private Types types;
    private Elements elements;
    private Messager messager;

    /// Normalized target loader ID; `null` means scope checking is disabled or option validation failed.
    private String targetLoader;
    /// Trimmed target Minecraft version; `null` if `-Anekojs.mc` was omitted.
    private String targetMc;
    /// Ensures target options are parsed and validated once, in the first round.
    private boolean targetOptionsResolved;
    /// Ensures classpath spec packages are scanned once.
    private boolean packageSpecsCollected;
    /// Specs accumulated across all rounds, keyed by qualified name.
    private final Map<String, TypeElement> allSpecs = new LinkedHashMap<>();
    /// Qualified names of specs directly extended by non-Spec interfaces across all rounds.
    private final Set<String> coveredSpecs = new HashSet<>();

    @Override
    public synchronized void init(ProcessingEnvironment env) {
        super.init(env);
        this.types = env.getTypeUtils();
        this.elements = env.getElementUtils();
        this.messager = env.getMessager();
    }

    /// Follows the latest `SourceVersion` of the running compiler so newer JDKs do not report
    /// outdated source-version warnings.
    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        if (!targetOptionsResolved) {
            targetOptionsResolved = true;
            resolveTargetOptions();
        }

        if (round.processingOver()) {
            if (targetLoader != null) {
                finalizePlatformScope();
            }
            return false;
        }

        if (targetLoader != null) {
            collectPlatformScopeRound(round);
        }

        for (Element root : round.getRootElements()) {
            visitInterfaces(root, this::checkSpecCoverage);
        }
        return false;
    }

    /// Parses `-Anekojs.loader` and `-Anekojs.mc`; invalid or legacy options emit a fail-fast
    /// compile ERROR so a misconfiguration cannot silently disable enforcement.
    private void resolveTargetOptions() {
        Map<String, String> options = processingEnv.getOptions();
        if (options.containsKey(LEGACY_PLATFORM_OPTION)) {
            messager.printMessage(Diagnostic.Kind.ERROR,
                "-A" + LEGACY_PLATFORM_OPTION + " was replaced by -A" + LOADER_OPTION
                + "=<loader> and -A" + MC_OPTION + "=<mcVersion> (for example -A"
                + LOADER_OPTION + "=neoforge -A" + MC_OPTION + "=26.1.2)");
            return;
        }

        boolean hasLoader = options.containsKey(LOADER_OPTION);
        boolean hasMc = options.containsKey(MC_OPTION);
        if (!hasLoader && !hasMc) {
            return; // Platform scope checking is not enabled.
        }
        if (!hasLoader) {
            messager.printMessage(Diagnostic.Kind.ERROR,
                "-A" + MC_OPTION + " requires -A" + LOADER_OPTION + "=<loader>");
            return;
        }

        String rawLoader = options.get(LOADER_OPTION);
        if (rawLoader == null || rawLoader.isBlank()) {
            messager.printMessage(Diagnostic.Kind.ERROR,
                "-A" + LOADER_OPTION + " requires a non-blank loader name");
            return;
        }

        String normalizedMc = null;
        if (hasMc) {
            String rawMc = options.get(MC_OPTION);
            if (rawMc == null || rawMc.isBlank() || !PlatformAvailabilityMatcher.isValidVersion(rawMc)) {
                messager.printMessage(Diagnostic.Kind.ERROR,
                    "Invalid -A" + MC_OPTION + "='" + rawMc
                    + "': expected a dot-separated numeric Minecraft version (for example 1.21.1, 26.1.2, or 26.2)");
                return;
            }
            normalizedMc = rawMc.trim();
        }

        targetLoader = rawLoader.trim().toLowerCase(Locale.ROOT);
        targetMc = normalizedMc;
    }

    /// Collects spec interfaces and direct non-Spec implementations from the current round so
    /// types generated in Round 2+ are included before final scope verification.
    private void collectPlatformScopeRound(RoundEnvironment round) {
        if (!packageSpecsCollected) {
            packageSpecsCollected = true;
            collectSpecsFromPackages(allSpecs);
        }
        collectSpecsFromRoots(round, allSpecs);

        for (Element root : round.getRootElements()) {
            visitInterfaces(root, type -> {
                if (isSpec(type)) return; // A spec, or a spec extending another spec, does not count as an implementation.
                for (TypeMirror superType : type.getInterfaces()) {
                    Element superElem = types.asElement(superType);
                    if (superElem instanceof TypeElement specIface && isSpec(specIface)) {
                        coveredSpecs.add(specIface.getQualifiedName().toString());
                    }
                }
            });
        }
    }

    /// Enforces platform availability once all processing rounds have completed: enumerates every
    /// spec interface and evaluates its [PlatformAvailability] against the target loader and
    /// Minecraft version.
    private void finalizePlatformScope() {
        if (allSpecs.isEmpty()) {
            messager.printMessage(Diagnostic.Kind.WARNING,
                "Platform scope check enabled ([" + targetDescription()
                + "]), but no @PlatformAvailability spec interfaces were found; skipping scope check");
            return;
        }

        for (TypeElement spec : allSpecs.values()) {
            PlatformAvailability availability = spec.getAnnotation(PlatformAvailability.class);
            if (!validateSpecAvailability(spec, availability)) {
                continue;
            }
            if (PlatformAvailabilityMatcher.hasVersionBounds(availability) && targetMc == null) {
                messager.printMessage(Diagnostic.Kind.ERROR,
                    spec.getQualifiedName() + " declares version-bounded @PlatformAvailability("
                    + PlatformAvailabilityMatcher.describe(availability)
                    + "), which requires -A" + MC_OPTION + "=<mcVersion> to evaluate against target ["
                    + targetDescription() + "]",
                    spec);
                continue;
            }
            if (!PlatformAvailabilityMatcher.matches(availability, targetLoader, targetMc)) {
                continue;
            }
            if (coveredSpecs.contains(spec.getQualifiedName().toString())) {
                continue;
            }
            messager.printMessage(Diagnostic.Kind.ERROR,
                spec.getQualifiedName() + " declares @PlatformAvailability("
                + PlatformAvailabilityMatcher.describe(availability)
                + "), which requires target [" + targetDescription()
                + "] to implement it, but no non-Spec interface in this compilation directly extends it",
                spec);
        }
    }

    /// Validates `minMc` / `maxMc` declared on a spec interface and emits a compile ERROR on the
    /// spec element instead of failing the compiler with an unchecked exception.
    private boolean validateSpecAvailability(TypeElement spec, PlatformAvailability availability) {
        String minMc = availability.minMc();
        String maxMc = availability.maxMc();
        boolean hasMin = minMc != null && !minMc.isBlank();
        boolean hasMax = maxMc != null && !maxMc.isBlank();
        boolean valid = true;

        if (hasMin && !PlatformAvailabilityMatcher.isValidVersion(minMc)) {
            messager.printMessage(Diagnostic.Kind.ERROR,
                spec.getQualifiedName() + " declares invalid @PlatformAvailability minMc='" + minMc
                + "': expected a dot-separated numeric Minecraft version",
                spec);
            valid = false;
        }
        if (hasMax && !PlatformAvailabilityMatcher.isValidVersion(maxMc)) {
            messager.printMessage(Diagnostic.Kind.ERROR,
                spec.getQualifiedName() + " declares invalid @PlatformAvailability maxMc='" + maxMc
                + "': expected a dot-separated numeric Minecraft version",
                spec);
            valid = false;
        }
        if (valid && hasMin && hasMax && PlatformAvailabilityMatcher.compareVersions(minMc, maxMc) > 0) {
            messager.printMessage(Diagnostic.Kind.ERROR,
                spec.getQualifiedName() + " declares invalid @PlatformAvailability range: minMc='"
                + minMc.trim() + "' is greater than maxMc='" + maxMc.trim() + "'",
                spec);
            valid = false;
        }
        return valid;
    }

    private String targetDescription() {
        return targetMc != null
            ? "loader=" + targetLoader + ", mc=" + targetMc
            : "loader=" + targetLoader;
    }

    /// Enumerates every spec interface in the spec packages, including the ones that exist only on
    /// the classpath or in the common jar.
    private void collectSpecsFromPackages(Map<String, TypeElement> specs) {
        for (String packageName : SPEC_PACKAGES) {
            PackageElement pkg = elements.getPackageElement(packageName);
            if (pkg == null) continue;
            for (Element enclosed : pkg.getEnclosedElements()) {
                visitInterfaces(enclosed, type -> {
                    if (isSpec(type)) {
                        specs.put(type.getQualifiedName().toString(), type);
                    }
                });
            }
        }
    }

    /// Fallback: finds more specs in the parent-interface closure of the compilation unit
    /// interfaces. It only descends into nekojs packages, so Minecraft types are never expanded.
    private void collectSpecsFromRoots(RoundEnvironment round, Map<String, TypeElement> specs) {
        Set<String> visited = new HashSet<>();
        for (Element root : round.getRootElements()) {
            visitInterfaces(root, type -> collectSpecsFromClosure(type, specs, visited));
        }
    }

    private void collectSpecsFromClosure(TypeElement iface, Map<String, TypeElement> specs, Set<String> visited) {
        if (!visited.add(iface.getQualifiedName().toString())) return;
        if (isSpec(iface)) {
            specs.put(iface.getQualifiedName().toString(), iface);
        }
        for (TypeMirror superType : iface.getInterfaces()) {
            Element superElem = types.asElement(superType);
            if (superElem instanceof TypeElement superIface
                && superIface.getQualifiedName().toString().startsWith(NEKOJS_PACKAGE_PREFIX)) {
                collectSpecsFromClosure(superIface, specs, visited);
            }
        }
    }

    /// Visits an interface element and recursively visits any nested interfaces inside a type.
    private void visitInterfaces(Element element, Consumer<TypeElement> visitor) {
        if (!(element instanceof TypeElement type)) return;
        if (type.getKind().isInterface()) {
            visitor.accept(type);
        }
        for (Element enclosed : type.getEnclosedElements()) {
            if (enclosed instanceof TypeElement nested) {
                visitInterfaces(nested, visitor);
            }
        }
    }

    /// Checks whether a non-Spec interface directly or indirectly extends any Spec interface; if it
    /// does, verifies that it covers every `neko$` method of those Specs.
    private void checkSpecCoverage(TypeElement implInterface) {
        if (isSpec(implInterface)) return;

        Map<String, TypeElement> ancestorSpecs = new LinkedHashMap<>();
        collectAncestorSpecs(implInterface, ancestorSpecs, new HashSet<>());

        for (TypeElement specInterface : ancestorSpecs.values()) {
            // Find every neko$ method of the Spec and check whether implInterface (or one of its non-Spec
            // parent interfaces) declares it.
            for (Element member : specInterface.getEnclosedElements()) {
                if (!(member instanceof ExecutableElement specMethod)) continue;
                if (specMethod.getKind() != ElementKind.METHOD) continue;
                Set<Modifier> modifiers = specMethod.getModifiers();
                if (modifiers.contains(Modifier.STATIC) || modifiers.contains(Modifier.PRIVATE)) continue;
                String name = specMethod.getSimpleName().toString();
                if (!name.startsWith("neko$")) continue;

                // Recursive check: did implInterface declare it, or did one of its non-Spec parent interfaces?
                if (!isCovered(implInterface, implInterface, specMethod, new HashSet<>())) {
                    messager.printMessage(Diagnostic.Kind.ERROR,
                        implInterface.getQualifiedName() + " does not override " +
                        specInterface.getQualifiedName() + "." + name +
                        " — Spec methods must be overridden by the platform implementation (cannot inherit the sentinel default)",
                        implInterface);
                }
            }
        }
    }

    /// Collects all Spec interfaces in the transitive superinterface hierarchy of `iface`.
    private void collectAncestorSpecs(TypeElement iface, Map<String, TypeElement> specs, Set<String> visited) {
        for (TypeMirror superType : iface.getInterfaces()) {
            Element superElem = types.asElement(superType);
            if (!(superElem instanceof TypeElement superIface)) continue;
            if (!visited.add(superIface.getQualifiedName().toString())) continue;
            if (isSpec(superIface)) {
                specs.put(superIface.getQualifiedName().toString(), superIface);
            }
            collectAncestorSpecs(superIface, specs, visited);
        }
    }

    /// Recursively checks whether `implInterface` or its chain of non-Spec parent interfaces
    /// declares a method with the same name and signature as `specMethod`.
    ///
    /// A sentinel default on the Spec interface itself does not count as coverage. Only a
    /// non-static, non-private method with the same name and signature declared by a **non-Spec**
    /// interface counts.
    private boolean isCovered(TypeElement rootImpl, TypeElement iface, ExecutableElement specMethod, Set<String> visited) {
        if (!visited.add(iface.getQualifiedName().toString())) {
            return false;
        }
        // A sentinel default on the Spec interface itself does not count as coverage.
        if (isSpec(iface)) {
            // Still check the non-Spec parents of the Spec recursively, in case intermediate interfaces exist.
            return checkNonSpecParents(rootImpl, iface, specMethod, visited);
        }
        String name = specMethod.getSimpleName().toString();
        // Check the members declared by iface itself.
        for (Element member : iface.getEnclosedElements()) {
            if (!(member instanceof ExecutableElement m)) continue;
            if (m.getKind() != ElementKind.METHOD) continue;
            Set<Modifier> modifiers = m.getModifiers();
            if (modifiers.contains(Modifier.STATIC) || modifiers.contains(Modifier.PRIVATE)) continue;
            if (m.getSimpleName().toString().equals(name)
                && sameSignature(rootImpl, m, specMethod)) {
                return true;
            }
        }
        // Check the parent interfaces recursively.
        for (TypeMirror parentType : iface.getInterfaces()) {
            Element parentElem = types.asElement(parentType);
            if (parentElem instanceof TypeElement parentIface) {
                if (isCovered(rootImpl, parentIface, specMethod, visited)) {
                    return true;
                }
            }
        }
        return false;
    }

    /// A sentinel default on the Spec interface does not count as coverage; checks its non-Spec
    /// parent interfaces recursively.
    private boolean checkNonSpecParents(TypeElement rootImpl, TypeElement specIface, ExecutableElement specMethod, Set<String> visited) {
        for (TypeMirror parentType : specIface.getInterfaces()) {
            Element parentElem = types.asElement(parentType);
            if (parentElem instanceof TypeElement parentIface) {
                if (isCovered(rootImpl, parentIface, specMethod, visited)) {
                    return true;
                }
            }
        }
        return false;
    }

    /// Returns whether an interface is a Spec interface (annotated with `@PlatformAvailability`).
    private boolean isSpec(TypeElement iface) {
        return iface.getAnnotation(PlatformAvailability.class) != null;
    }

    /// Matches signatures in the context of `rootImpl`, supporting generic substitution and
    /// raw/erased overrides via [Types#isSubsignature].
    private boolean sameSignature(TypeElement rootImpl, ExecutableElement a, ExecutableElement b) {
        ExecutableType typeA = resolveExecutableType(rootImpl, a);
        ExecutableType typeB = resolveExecutableType(rootImpl, b);
        if (typeA != null && typeB != null) {
            return types.isSubsignature(typeA, typeB);
        }
        if (a.getParameters().size() != b.getParameters().size()) return false;
        for (int i = 0; i < a.getParameters().size(); i++) {
            if (!types.isSameType(types.erasure(a.getParameters().get(i).asType()),
                                  types.erasure(b.getParameters().get(i).asType()))) {
                return false;
            }
        }
        return true;
    }

    private ExecutableType resolveExecutableType(TypeElement rootImpl, ExecutableElement method) {
        if (rootImpl.asType() instanceof DeclaredType containing) {
            try {
                TypeMirror memberType = types.asMemberOf(containing, method);
                if (memberType instanceof ExecutableType execType) {
                    return execType;
                }
            } catch (IllegalArgumentException ignored) {
                // Fall back to the method's own declared ExecutableType below.
            }
        }
        return method.asType() instanceof ExecutableType execType ? execType : null;
    }
}
