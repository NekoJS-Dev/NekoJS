package com.tkisor.nekojs.probe2.ir.gen;

import com.tkisor.nekojs.api.JavaMemberIndex;
import com.tkisor.nekojs.api.ScriptTypeViews;
import com.tkisor.nekojs.api.annotation.Overload;
import com.tkisor.nekojs.api.annotation.ScriptInternalConstructor;
import com.tkisor.nekojs.api.annotation.ScriptNullable;
import com.tkisor.nekojs.core.reflect.FunctionalInterfaceResolver;
import com.tkisor.nekojs.core.reflect.JavaGenericTypes;
import com.tkisor.nekojs.probe2.ir.BeanDecl;
import com.tkisor.nekojs.probe2.ir.BeanNaming;
import com.tkisor.nekojs.probe2.ir.ClassDecl;
import com.tkisor.nekojs.probe2.ir.Code;
import com.tkisor.nekojs.probe2.ir.CodePath;
import com.tkisor.nekojs.probe2.ir.ConstructorDecl;
import com.tkisor.nekojs.probe2.ir.ExecutableDecl;
import com.tkisor.nekojs.probe2.ir.FieldDecl;
import com.tkisor.nekojs.probe2.ir.IrRoot;
import com.tkisor.nekojs.probe2.ir.MethodDecl;
import com.tkisor.nekojs.probe2.ir.transform.IrTransformContext;
import com.tkisor.nekojs.probe2.ir.transform.IrTransformer;
import com.tkisor.nekojs.probe2.ir.transform.TypeAdapter;
import com.tkisor.nekojs.probe2.ir.transform.TypeAdapterOverride;
import com.tkisor.nekojs.probe2.ir.type.ArrayType;
import com.tkisor.nekojs.probe2.ir.type.ClassType;
import com.tkisor.nekojs.probe2.ir.type.ParamType;
import com.tkisor.nekojs.probe2.ir.type.VariableType;
import com.tkisor.nekojs.probe2.ir.type.WildType;
import com.tkisor.nekojs.probe2.ir.type.LiteralType;
import com.tkisor.nekojs.probe2.ir.type.OrType;
import com.tkisor.nekojs.probe2.ir.type.Type;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.GenericDeclaration;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.lang.reflect.TypeVariable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/// Turns Java classes into declarations.
///
/// # Why enumeration and pruning live here
/// Most of what a declaration contains is decided before any plugin sees it: which members exist,
/// which bridges are not real overloads, which inherited overloads are genuinely part of the type,
/// which accessors pair into properties. All of it reads reflection, which never changes, so
/// nothing depending on it has to depend on plugin or class ordering either.
///
/// Transformers therefore only edit existing declarations. Nothing here is overridable: a hook that
/// replaces member enumeration competes with [IrTransformer], which composes instead of replacing.
///
/// # Inherited members
/// [ClassDecl#methods] holds the members the type declares, plus the inherited overloads that a
/// backend's own inheritance cannot express: an overload hidden by a declared one, a default method
/// behind an `implements` clause, an inherited accessor that owns reads of a subclass field. An
/// ordinary inherited method is not re-emitted — it stays on the declaration that owns it and is
/// reachable through the supertype — so a class does not repeat its whole ancestry.
///
/// Re-emitting those is a Java fact rather than a TypeScript one: a sub-interface really does have
/// both its own overload and its parent's. Whether a backend emits an inherited entry or lets the
/// language's inheritance cover it is a rendering decision, and `ExecutableDecl#origin()` gives it the
/// information to make that call.
///
/// # Ordering
/// Classes are generated in [CodePath] order and results are memoised, so the run is reproducible.
/// Members are sorted as soon as they are built; [normalize] sorts again once plugins are through.
public final class IrGen {

    private final TypeAdapter types;
    private final List<IrTransformer> transformers;
    private final TypeSubstitutions substitutions;
    private final JavaContracts contracts;

    private final IrRoot root = new IrRoot();
    private final List<IrDiagnostic> diagnostics = new ArrayList<>();
    private final Map<Class<?>, ClassDecl> finished = new LinkedHashMap<>();
    private final Set<Class<?>> inProgress = Collections.newSetFromMap(new IdentityHashMap<>());
    private final IrTransformContext context = new GenerationContext();

    public IrGen(List<TypeAdapterOverride> overrides, List<IrTransformer> transformers) {
        this.types = new TypeAdapter(overrides);
        // The table needs the adapter because the context hands it out as IR nodes.
        this.substitutions = new TypeSubstitutions(this.types);
        this.contracts = new JavaContracts(this.substitutions);
        // The script annotations run first so plugins see their result instead of reproducing it.
        List<IrTransformer> chain = new ArrayList<>();
        chain.add(new InjectDocAnnotations());
        chain.add(new ScriptAnnotations());
        chain.addAll(transformers);
        this.transformers = List.copyOf(chain);
    }

    /// Generates declarations without plugins.
    public static IrGenerationResult generate(Collection<Class<?>> classes) {
        return new IrGen(List.of(), List.of()).run(classes);
    }

    /// Generates one declaration per class, then runs every transformer over it.
    public IrGenerationResult run(Collection<Class<?>> classes) {
        List<Class<?>> ordered = new ArrayList<>(classes);
        ordered.sort(Comparator.comparing(cls -> new CodePath(cls.getName())));
        for (Class<?> cls : ordered) {
            ensure(cls);
        }
        normalize();
        return new IrGenerationResult(root, List.copyOf(diagnostics));
    }

    // ------------------------------------------------------------------ orchestration

    /// Builds `cls` on demand.
    ///
    /// A request that arrives while the class is being generated — the cycle case — returns the
    /// declaration as it stands, which is after generation but possibly before some transformers
    /// ran. That keeps generation order-independent at the cost of hiding a plugin's edits from the
    /// other end of a cycle.
    private @Nullable ClassDecl ensure(Class<?> cls) {
        ClassDecl done = finished.get(cls);
        if (done != null) {
            return done;
        }
        if (!inProgress.add(cls)) {
            return root.get(cls);
        }
        ClassDecl decl;
        try {
            decl = build(cls);
        } catch (RuntimeException | LinkageError failure) {
            record("NEKO-4122", cls.getName(), "generation failed: " + failure);
            inProgress.remove(cls);
            return null;
        }
        root.add(decl);
        transform(decl);
        inProgress.remove(cls);
        finished.put(cls, decl);
        return decl;
    }

    private void transform(ClassDecl decl) {
        for (IrTransformer transformer : transformers) {
            invoke(transformer, decl, () -> transformer.transformClass(context, decl));
            for (ConstructorDecl member : List.copyOf(decl.constructors)) {
                invoke(transformer, decl, () -> transformer.transformConstructor(context, member));
                for (ExecutableDecl.Param param : List.copyOf(member.params)) {
                    invoke(transformer, decl, () -> transformer.transformParameter(context, member, param));
                }
            }
            for (MethodDecl member : List.copyOf(decl.methods)) {
                invoke(transformer, decl, () -> transformer.transformMethod(context, member));
                for (ExecutableDecl.Param param : List.copyOf(member.params)) {
                    invoke(transformer, decl, () -> transformer.transformParameter(context, member, param));
                }
            }
            for (FieldDecl member : List.copyOf(decl.fields)) {
                invoke(transformer, decl, () -> transformer.transformField(context, member));
            }
            for (BeanDecl member : List.copyOf(decl.beans)) {
                invoke(transformer, decl, () -> transformer.transformBean(context, member));
            }
        }
    }

    private void invoke(IrTransformer transformer, ClassDecl decl, Runnable hook) {
        try {
            hook.run();
        } catch (RuntimeException failure) {
            record("NEKO-4120", decl.path.joinBy("."),
                transformer.getClass().getName() + " failed: " + failure);
        }
    }

    /// Sorts members once plugins are through and drops properties whose accessor is gone.
    private void normalize() {
        for (ClassDecl decl : root.types.values()) {
            sortMembers(decl);
            removeDanglingBeans(decl);
            for (MethodDecl member : decl.methods) {
                repairVarargs(decl, member);
            }
            for (ConstructorDecl member : decl.constructors) {
                repairVarargs(decl, member);
            }
        }
    }

    /// Keeps `varargs` coherent with the parameter list a transformer may have edited.
    ///
    /// The flag is stored on the declaration — Java allows one variadic parameter, in last position
    /// — so it says "the last parameter is variadic". A transformer that drops that parameter, or
    /// appends one after it, breaks the correspondence; without this check a backend would render
    /// `...` on something that cannot be spread. The flag is cleared rather than guessed at, and
    /// the edit is reported.
    private void repairVarargs(ClassDecl decl, ExecutableDecl<?> member) {
        if (!member.varargs) {
            return;
        }
        if (member.variadicParam() == null) {
            record("NEKO-4131", decl.path.joinBy(".") + "#" + member.targetName(),
                "varargs is set but there is no parameter to be variadic");
            member.varargs = false;
            return;
        }
        if (!(member.variadicParam().type instanceof ArrayType)) {
            record("NEKO-4131", decl.path.joinBy(".") + "#" + member.targetName(),
                "varargs is set but the last parameter is not an array type: "
                    + member.variadicParam().type);
            member.varargs = false;
        }
    }

    private static void removeDanglingBeans(ClassDecl decl) {
        Set<MethodDecl> present = Collections.newSetFromMap(new IdentityHashMap<>());
        present.addAll(decl.methods);
        decl.beans.removeIf(bean -> {
            MethodDecl accessor = bean.accessor();
            return accessor == null || !present.contains(accessor);
        });
    }

    // ------------------------------------------------------------------ generation

    private ClassDecl build(Class<?> cls) {
        ClassDecl.Kind kind;
        if (cls.isRecord()) {
            kind = ClassDecl.Kind.RECORD;
        } else if (cls.isEnum()) {
            kind = ClassDecl.Kind.ENUM;
        } else if (cls.isInterface()) {
            kind = ClassDecl.Kind.INTERFACE;
        } else {
            kind = ClassDecl.Kind.CLASS;
        }
        ClassDecl decl = new ClassDecl(root, kind, new CodePath(cls.getName()), cls);
        decl.typeParams.addAll(typeParams(cls));

        // Enums also extend `Enum<Self>`; each backend decides how to present that heritage.
        if (kind != ClassDecl.Kind.INTERFACE) {
            java.lang.reflect.Type superclass = cls.getGenericSuperclass();
            if (superclass != null && superclass != Object.class) {
                decl.superType = types.fromJava(superclass);
            }
        }
        // A wholly hidden implementation contract must not restore its methods through heritage.
        for (java.lang.reflect.Type implemented : cls.getGenericInterfaces()) {
            if (!hidesAllInterfaceMethods(cls, implemented)) {
                decl.interfaces.add(types.fromJava(implemented));
            }
        }

        // A missing public signature poisons the JVM's whole method enumeration, so a degraded class
        // keeps only independently reflected members instead of silently under-reporting.
        boolean degraded = false;
        List<Method> scanned = List.of();
        try {
            scanned = declarationMethods(cls);
        } catch (LinkageError unavailable) {
            if (cls.isEnum()) {
                throw unavailable;
            }
            decl.memberOmissions.add("Public method set and method-bearing heritage unavailable: " + unavailable);
            record("NEKO-4140", cls.getName(), "degraded declaration: " + unavailable);
            degraded = true;
        }

        addConstructors(decl, cls);
        addFields(decl, cls, kind);
        if (!degraded) {
            addMethods(decl, cls, scanned);
        }
        sortMembers(decl);
        pairBeans(decl);
        return decl;
    }

    private void addConstructors(ClassDecl decl, Class<?> cls) {
        for (Constructor<?> constructor : cls.getConstructors()) {
            if (constructor.isSynthetic() || constructor.isAnnotationPresent(ScriptInternalConstructor.class)) {
                continue;
            }
            ConstructorDecl member = new ConstructorDecl(constructor);
            addParameters(member, constructor);
            decl.addConstructor(member);
        }
    }

    private void addFields(ClassDecl decl, Class<?> cls, ClassDecl.Kind kind) {
        for (Field field : cls.getDeclaredFields()) {
            if (kind == ClassDecl.Kind.ENUM && field.isEnumConstant()) {
                FieldDecl constant = new FieldDecl(field, field.getName());
                constant.type = types.fromJava(cls);
                constant.isStatic = true;
                constant.isFinal = true;
                constant.isEnumConstant = true;
                decl.addField(constant);
                continue;
            }
            if (!Modifier.isPublic(field.getModifiers())) {
                continue;
            }
            if (kind == ClassDecl.Kind.INTERFACE && !Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            FieldDecl member = new FieldDecl(field, field.getName());
            member.type = types.fromJava(field.getGenericType());
            member.isStatic = Modifier.isStatic(field.getModifiers());
            member.isFinal = Modifier.isFinal(field.getModifiers());
            decl.addField(member);
        }
    }

    private void addMethods(ClassDecl decl, Class<?> cls, List<Method> scanned) {
        for (Method method : scanned) {
            if (!Modifier.isPublic(method.getModifiers())) {
                continue;
            }
            // Injected accessors can be synthetic public implementations of real interface methods.
            // Their Method is still needed for visibility and remapping; unrelated synthetic methods
            // and bridges are not real overloads.
            if (method.isBridge() || method.isSynthetic() && !implementsInterfaceMethod(cls, method)) {
                continue;
            }
            if (jsName(method) == null) {
                continue;
            }
            decl.addMethod(reflect(cls, method));
        }
    }

    private MethodDecl reflect(Class<?> cls, Method method) {
        String jsName = jsName(method);
        // The script name is the declaration's name; the Java one survives through `source`.
        MethodDecl member = new MethodDecl(method, jsName == null ? method.getName() : jsName);
        member.isStatic = Modifier.isStatic(method.getModifiers());
        member.returnType = returnType(method, method.getGenericReturnType());

        for (var overload : method.getAnnotationsByType(Overload.class)) {
            List<String> docs = overload.doc().isEmpty()
                ? List.of()
                : List.of(overload.doc());
            member.overloads.add(new ExecutableDecl.Overload(Arrays.asList(overload.value()), overload.returns(), docs));
        }

        addTypeParameters(member, List.of(method.getTypeParameters()));
        addParameters(member, method);

        if (method.getDeclaringClass() != cls) {
            applySignature(member, contracts.inheritedSignature(cls, method));
        }
        FunctionalInterfaceResolver.Signature contract =
            contracts.interfaceMethodContract(cls, method, candidate -> jsName(candidate) != null);
        if (contract != null) {
            applySignature(member, contract);
            return member;
        }
        java.lang.reflect.Type restored =
            contracts.interfaceReturnContract(cls, method, method.getGenericReturnType());
        if (!restored.equals(method.getGenericReturnType())) {
            member.returnType = returnType(method, restored);
        }
        return member;
    }

    private void applySignature(MethodDecl member, FunctionalInterfaceResolver.Signature signature) {
        member.typeParams.clear();
        addTypeParameters(member, signature.typeParameters());
        member.returnType = returnType(signature.method(), signature.returnType());
        for (int index = 0; index < member.params.size(); index++) {
            // No special case for varargs: a restored signature carries the same `T[]` the reflected
            // one does, and [ExecutableDecl#varargs] keeps the `...` on its own. Stripping the array
            // here would make the parameter type depend on whether a contract was restored.
            member.params.get(index).type = types.fromJava(signature.parameterTypes().get(index));
        }
    }

    private void addTypeParameters(ExecutableDecl<?> member, List<TypeVariable<?>> variables) {
        for (TypeVariable<?> variable : variables) {
            member.typeParams.add(types.fromJavaVariable(variable));
        }
    }

    /// Declares the class's type parameters, including those inherited from a generic outer class.
    ///
    /// Symbol name will be deduplicated by modifying [VariableType#symbol], see
    /// [JavaGenericTypes#parameterName] for naming logic. The symbol is a label only: the node's
    /// identity is [VariableType#raw], so a rename cannot make two variables into one.
    private List<VariableType> typeParams(Class<?> cls) {
        List<VariableType> parameters = new ArrayList<>();
        for (TypeVariable<?> variable : JavaGenericTypes.parameters(cls)) {
            VariableType mapped = types.fromJavaVariable(variable);
            String name = JavaGenericTypes.parameterName(variable);
            if (!name.equals(mapped.symbol)) {
                mapped.symbol = name;
            }
            parameters.add(mapped);
        }
        return parameters;
    }

    private void addParameters(ExecutableDecl<?> member, Executable executable) {
        Parameter[] parameters = executable.getParameters();
        member.varargs = executable.isVarArgs();
        for (int index = 0; index < parameters.length; index++) {
            Parameter parameter = parameters[index];
            member.params.add(new ExecutableDecl.Param(
                parameter,
                parameter.isNamePresent() ? parameter.getName() : "arg" + index,
                types.fromJava(parameter.getParameterizedType())));
        }
    }

    // ------------------------------------------------------------------ types by position

    private Type returnType(Method method, java.lang.reflect.Type declared) {
        Type mapped = types.fromJava(projected(declared));
        if (!method.getReturnType().isPrimitive() && method.isAnnotationPresent(ScriptNullable.class)) {
            return new OrType(List.of(mapped, new LiteralType(null)));
        }
        return mapped;
    }

    private java.lang.reflect.Type projected(java.lang.reflect.Type declared) {
        if (declared instanceof Class<?> cls && !cls.isArray()) {
            try {
                return ScriptTypeViews.outputClass(cls);
            } catch (IllegalArgumentException invalid) {
                record("NEKO-4065", cls.getName(), String.valueOf(invalid.getMessage()));
            }
        }
        return declared;
    }

    // ------------------------------------------------------------------ enumeration

    /// Public methods visible on `cls`, including the inherited overloads that are genuinely part of
    /// the type.
    private List<Method> declarationMethods(Class<?> cls) {
        Method[] visible = cls.getMethods();
        List<Method> methods = new ArrayList<>(Arrays.stream(visible)
            .filter(method -> method.getDeclaringClass() == cls)
            .toList());
        methods.sort(JavaContracts::compareCandidates);

        if (cls.isInterface()) {
            // A child interface's own overload does not hide the parent's overload set in Java, and
            // multiple parents with different contracts each need their own member.
            Set<String> names = methods.stream()
                .filter(method -> Modifier.isPublic(method.getModifiers()) && !Modifier.isStatic(method.getModifiers()))
                .map(this::jsName)
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
            Set<String> inheritedNames = new HashSet<>();
            for (Class<?> parent : cls.getInterfaces()) {
                Set<String> parentNames = Arrays.stream(parent.getMethods())
                    .filter(method -> !Modifier.isStatic(method.getModifiers()))
                    .map(this::jsName).filter(java.util.Objects::nonNull).collect(Collectors.toSet());
                for (String name : parentNames) {
                    if (!inheritedNames.add(name)) {
                        names.add(name);
                    }
                }
            }
            List<Method> inherited = Arrays.stream(visible)
                .filter(method -> method.getDeclaringClass() != cls && !Modifier.isStatic(method.getModifiers())
                    && !method.isSynthetic() && !method.isBridge()
                    && names.contains(jsName(method)))
                .sorted(JavaContracts::compareCandidates).toList();
            methods.addAll(contracts.covariantInterfaceMethods(cls, inherited));
            return methods;
        }
        if (cls.isEnum()) {
            return methods;
        }

        Set<String> names = new HashSet<>();
        // Object methods are required only when an implemented interface explicitly redeclares them.
        Set<String> interfaceNames = new HashSet<>();
        for (Class<?> ancestor = cls; ancestor != null; ancestor = ancestor.getSuperclass()) {
            for (Class<?> implemented : ancestor.getInterfaces()) {
                List<String> required = Arrays.stream(implemented.getMethods())
                    .filter(method -> !Modifier.isStatic(method.getModifiers()))
                    .map(this::jsName).filter(java.util.Objects::nonNull).toList();
                interfaceNames.addAll(required);
                if (ancestor == cls) {
                    names.addAll(required);
                }
            }
        }
        Arrays.stream(Object.class.getMethods()).map(this::jsName)
            .filter(name -> name != null && interfaceNames.contains(name)).forEach(names::add);

        Set<String> staticNames = new HashSet<>();
        Set<String> fieldNames = Arrays.stream(cls.getDeclaredFields())
            .filter(field -> Modifier.isPublic(field.getModifiers()) && !Modifier.isStatic(field.getModifiers()))
            .map(Field::getName).collect(Collectors.toSet());
        methods.stream().filter(method -> Modifier.isPublic(method.getModifiers())
                && Modifier.isStatic(method.getModifiers()))
            .map(this::jsName).filter(java.util.Objects::nonNull).forEach(staticNames::add);
        methods.stream().filter(method -> Modifier.isPublic(method.getModifiers())
                && !Modifier.isStatic(method.getModifiers()))
            .map(this::jsName).filter(java.util.Objects::nonNull).forEach(names::add);
        Arrays.stream(visible).filter(method -> method.getDeclaringClass().isInterface()
                && !Modifier.isStatic(method.getModifiers()))
            .map(this::jsName).filter(java.util.Objects::nonNull).forEach(names::add);
        // An inherited accessor can own reads of a public subclass field with a different type.
        Arrays.stream(visible).filter(method -> !Modifier.isStatic(method.getModifiers())
                && method.getParameterCount() == 0)
            .map(this::jsName)
            .filter(name -> name != null && BeanNaming.isGetterName(name)
                && fieldNames.contains(BeanNaming.propertyNameFromGetter(name)))
            .forEach(names::add);
        // A real method owns a name that would otherwise become a property alias. Which property a
        // getter selects can depend on another accessor, so close this finite set before pairing.
        int previous;
        do {
            previous = names.size();
            for (Method method : visible) {
                String name = jsName(method);
                if (!Modifier.isStatic(method.getModifiers()) && method.getParameterCount() == 0
                    && name != null && names.contains(name)) {
                    String property = BeanNaming.propertyNameFromGetter(name);
                    if (property != null) {
                        names.add(property);
                        names.add(BeanNaming.setterNameOf(property));
                    }
                }
            }
        } while (names.size() != previous);

        // Declaring one overload on a subclass does not remove the superclass overloads from Java's
        // point of view, so they stay part of the member set.
        List<Method> inherited = Arrays.stream(visible)
            .filter(method -> method.getDeclaringClass() != cls
                && (method.getDeclaringClass() != Object.class || interfaceNames.contains(jsName(method)))
                && (Modifier.isStatic(method.getModifiers())
                ? !method.getDeclaringClass().isInterface() && staticNames.contains(jsName(method))
                : names.contains(jsName(method))))
            .sorted(JavaContracts::compareCandidates)
            .toList();
        methods.addAll(inherited);
        return methods;
    }

    private boolean implementsInterfaceMethod(Class<?> cls, Method method) {
        if (cls.isInterface() || cls.isEnum() || method.getDeclaringClass() != cls
            || Modifier.isStatic(method.getModifiers())) {
            return false;
        }
        return contracts.interfaceMethods(cls).stream().anyMatch(candidate ->
            Modifier.isPublic(candidate.getModifiers())
                && !Modifier.isStatic(candidate.getModifiers())
                && !candidate.isSynthetic()
                && !candidate.isBridge()
                && candidate.getName().equals(method.getName())
                && candidate.getReturnType() == method.getReturnType()
                && Arrays.equals(candidate.getParameterTypes(), method.getParameterTypes()));
    }

    /// Retains marker and partially visible interfaces; only concrete, wholly hidden contracts hide.
    private boolean hidesAllInterfaceMethods(Class<?> owner, java.lang.reflect.Type implemented) {
        Class<?> contract = FunctionalInterfaceResolver.rawClass(implemented);
        if (contract == null) {
            return false;
        }
        boolean hasInstanceMethod = false;
        for (Method method : contract.getMethods()) {
            if (Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            hasInstanceMethod = true;
            try {
                Method resolved = owner.getMethod(method.getName(), method.getParameterTypes());
                if (Modifier.isAbstract(resolved.getModifiers()) || jsName(resolved) != null) {
                    return false;
                }
            } catch (NoSuchMethodException unresolved) {
                return false;
            }
        }
        return hasInstanceMethod;
    }

    /// JavaScript-side member name from `@Remap` / `@RemapByPrefix`.
    ///
    /// @return `null` when `@HideFromJS` hides the member
    private @Nullable String jsName(Method method) {
        return JavaMemberIndex.remapName(method, null, method.getName());
    }

    // ------------------------------------------------------------------ properties

    /// Pairs accessors into property views.
    ///
    /// Pairing happens once, from the names the annotations produced. A transformer that renames an
    /// accessor does not silently re-pair it: `BeanDecl#resyncName` is the explicit request for that,
    /// so renaming never changes what counts as a property by accident.
    private void pairBeans(ClassDecl decl) {
        Map<String, MethodDecl> getters = new LinkedHashMap<>();
        Map<String, MethodDecl> setters = new LinkedHashMap<>();
        for (MethodDecl member : decl.methods) {
            if (member.isStatic || member.hidden) {
                continue;
            }
            String name = member.name;
            if (member.params.isEmpty()) {
                String property = BeanNaming.propertyNameFromGetter(name);
                if (property != null) {
                    getters.putIfAbsent(property, member);
                }
            } else if (member.params.size() == 1) {
                String property = BeanNaming.propertyNameFromSetter(name);
                if (property != null) {
                    setters.putIfAbsent(property, member);
                }
            }
        }
        Set<String> properties = new LinkedHashSet<>(getters.keySet());
        properties.addAll(setters.keySet());
        for (String property : properties) {
            FieldDecl field = backingField(decl, property);
            MethodDecl getter = getters.get(property);
            if (getter != null) {
                decl.addBean(new BeanDecl.Getter(getter, field, property));
            }
            MethodDecl setter = setters.get(property);
            if (setter != null) {
                decl.addBean(new BeanDecl.Setter(setter, field, property));
            }
        }
    }

    private static @Nullable FieldDecl backingField(ClassDecl decl, String property) {
        for (FieldDecl field : decl.fields) {
            if (!field.isStatic && field.name.equals(property)) {
                return field;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ ordering

    /// Sorts every member list so output never depends on the order the JVM returns methods in.
    ///
    /// Every key ends in the Java name. Now that [MethodDecl#name] is the script name, two members
    /// can share one — `@RemapByPrefix("neko$")` turns `neko$getId` and a plain `getId` into the same
    /// `getId` — and without the tie-breaker the stable sort would fall back to JVM order and the
    /// output would differ between JVMs. A synthetic member has no Java name and sorts first.
    private static void sortMembers(ClassDecl decl) {
        decl.constructors.sort(Comparator.comparing(IrGen::paramsKey));
        decl.fields.sort(Comparator.comparing((FieldDecl field) -> field.name)
            .thenComparing(field -> javaNameKey(field.javaName())));
        decl.methods.sort(Comparator.comparing(IrGen::methodKey));
        decl.beans.sort(Comparator.comparing((BeanDecl bean) -> bean.name)
            .thenComparing(bean -> bean instanceof BeanDecl.Getter ? 0 : 1));
    }

    /// Package-private so [IrGenTest] can assert that two members which remap to one name still get
    /// distinct keys — the property that keeps their order from depending on JVM reflection order.
    static String methodKey(MethodDecl member) {
        return member.name + '|' + paramsKey(member) + "->" + typeKey(member.returnType)
            + '@' + javaNameKey(member.javaName());
    }

    private static String javaNameKey(@Nullable String javaName) {
        return javaName == null ? "" : javaName;
    }

    /// The varargs and optional flags belong to the key because they belong to the Java signature
    /// and nothing else distinguishes those overloads: `of(int)` and an optional `of(int?)` differ
    /// only by the flag, and a synthetic `of(int[])` can sit next to a real `of(int...)` with the
    /// same declared type.
    ///
    /// Package-private so [IrGenTest] can assert the underlying invariant directly — two distinct
    /// Java signatures never share a key — instead of relying on the JVM's reflection order to make
    /// a collision observable.
    static String paramsKey(ExecutableDecl<?> member) {
        StringBuilder key = new StringBuilder();
        for (ExecutableDecl.Param param : member.params) {
            key.append('|').append(typeKey(param.type));
            if (param.optional) {
                key.append('?');
            }
        }
        if (member.varargs) {
            key.append("...");
        }
        return key.toString();
    }

    private static String typeKey(@Nullable Type type) {
        if (type == null) {
            return "";
        }
        if (type instanceof ClassType cls) {
            return cls.clazz.getName();
        }
        if (type instanceof ArrayType array) {
            return typeKey(array.component) + "[]";
        }
        if (type instanceof ParamType parameterized) {
            return typeKey(parameterized.base) + '<'
                + parameterized.params.stream().map(IrGen::typeKey).collect(Collectors.joining(",")) + '>';
        }
        if (type instanceof VariableType variable) {
            return variableKey(variable);
        }
        if (type instanceof WildType wildcard) {
            return "?<" + wildcard.upperBounds.stream().map(IrGen::typeKey).collect(Collectors.joining(","))
                + "|" + wildcard.lowerBounds.stream().map(IrGen::typeKey).collect(Collectors.joining(",")) + '>';
        }
        return type.getClass().getName() + ':' + type;
    }

    /// A stable key for a variable: the declared variable when the node has one, the symbol otherwise.
    ///
    /// The bounds are deliberately not part of the key. They were, to tell apart two variables that
    /// share a name, and that made the key walk a bound which may name the variable it bounds — a
    /// `T extends Comparable<T>` parameter overflowed the stack as soon as two members had to be
    /// compared. The declared variable separates the same cases and cannot recurse.
    ///
    /// The key is built from names rather than from reflection `toString()`, because it orders
    /// output and a JDK-formatted string would let two JVMs disagree.
    private static String variableKey(VariableType variable) {
        TypeVariable<?> raw = variable.raw;
        if (raw == null) {
            return variable.symbol;
        }
        GenericDeclaration declaration = raw.getGenericDeclaration();
        String owner;
        if (declaration instanceof Class<?> cls) {
            owner = cls.getName();
        } else if (declaration instanceof Executable executable) {
            owner = executable.getDeclaringClass().getName() + '.' + executable.getName();
        } else {
            owner = declaration.toString();
        }
        return owner + '#' + raw.getName();
    }

    // ------------------------------------------------------------------ diagnostics

    private void record(String code, String target, String message) {
        diagnostics.add(new IrDiagnostic(code, target, message));
    }

    private final class GenerationContext implements IrTransformContext {

        @Override
        public TypeAdapter types() {
            return types;
        }

        @Override
        public IrRoot root() {
            return root;
        }

        @Override
        public @Nullable ClassDecl type(CodePath path) {
            return root.get(path);
        }

        @Override
        public @Nullable ClassDecl type(Class<?> cls) {
            return ensure(cls);
        }

        @Override
        public Map<VariableType, Type> substitutions(Class<?> cls) {
            return substitutions.projected(cls);
        }

        @Override
        public void error(@Nullable Code target, String code, String message) {
            String description = switch (target) {
                case null -> "";
                case ClassDecl decl -> decl.path.joinBy(".");
                case ExecutableDecl<?> member ->
                    member.targetName() + (member.parent == null ? "" : " in " + member.parent.path.joinBy("."));
                case FieldDecl member ->
                    member.name + (member.parent == null ? "" : " in " + member.parent.path.joinBy("."));
                case BeanDecl member ->
                    member.name + (member.parent == null ? "" : " in " + member.parent.path.joinBy("."));
                default -> target.toString();
            };
            record(code, description, message);
        }
    }
}
