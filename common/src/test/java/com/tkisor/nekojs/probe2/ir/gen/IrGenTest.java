package com.tkisor.nekojs.probe2.ir.gen;

import com.tkisor.nekojs.api.annotation.DeprecatedNekojs;
import com.tkisor.nekojs.api.annotation.Doc;
import com.tkisor.nekojs.api.annotation.HideFromJS;
import com.tkisor.nekojs.api.annotation.Overload;
import com.tkisor.nekojs.api.annotation.Param;
import com.tkisor.nekojs.api.annotation.RemapByPrefix;
import com.tkisor.nekojs.api.annotation.Return;
import com.tkisor.nekojs.api.annotation.ScriptNullable;
import com.tkisor.nekojs.probe2.impl.IrDump;
import com.tkisor.nekojs.probe2.ir.BeanDecl;
import com.tkisor.nekojs.probe2.ir.ClassDecl;
import com.tkisor.nekojs.probe2.ir.CodePath;
import com.tkisor.nekojs.probe2.ir.ExecutableDecl;
import com.tkisor.nekojs.probe2.ir.MethodDecl;
import com.tkisor.nekojs.probe2.ir.transform.IrTransformContext;
import com.tkisor.nekojs.probe2.ir.transform.IrTransformer;
import com.tkisor.nekojs.probe2.ir.transform.TypeAdapterOverride;
import com.tkisor.nekojs.probe2.ir.type.ArrayType;
import com.tkisor.nekojs.probe2.ir.type.ClassType;
import com.tkisor.nekojs.probe2.ir.type.ParamType;
import com.tkisor.nekojs.probe2.ir.type.VariableType;
import com.tkisor.nekojs.probe2.ir.type.OrType;
import com.tkisor.nekojs.probe2.ir.type.Type;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The semantic cases that a declaration must get right are the ones reflection does not hand over
/// directly: which members exist, which generic contract a signature really has, and which
/// accessors form a property.
class IrGenTest {

    private static ClassDecl only(IrGenerationResult result, Class<?> cls) {
        ClassDecl decl = result.root().get(new CodePath(cls.getName()));
        assertNotNull(decl, () -> "missing declaration for " + cls.getName() + " in " + IrDump.print(result.root()));
        return decl;
    }

    private static MethodDecl method(ClassDecl decl, String name) {
        return decl.methods.stream()
            .filter(candidate -> candidate.name.equals(name))
            .findFirst()
            .orElseThrow(() -> new AssertionError("no method " + name + " in " + IrDump.print(decl)));
    }

    // ------------------------------------------------------------------ naming and hiding

    @RemapByPrefix("neko$")
    @SuppressWarnings("unused")
    public static class Remapped {
        public String neko$data() {
            return "x";
        }

        public String plainMethod() {
            return "p";
        }

        public String neko$getId() {
            return "id";
        }

        public void neko$setId(String id) {
        }

        @HideFromJS
        public void hiddenMethod() {
        }
    }

    @Test
    void remapByPrefixBecomesTheNameAndTheJavaNameStaysReachable() {
        ClassDecl decl = only(IrGen.generate(List.of(Remapped.class)), Remapped.class);

        MethodDecl data = method(decl, "data");
        assertEquals("neko$data", data.javaName(), "the Java name survives through the source member");
        assertEquals("plainMethod", method(decl, "plainMethod").javaName(),
            "an unremapped member answers its own name in both fields");
    }

    /// Declared so that JVM declaration order is the reverse of the canonical one: ordering has to
    /// come from the key, not from reflection.
    @RemapByPrefix("neko$")
    @SuppressWarnings("unused")
    public static class RemapCollision {
        public String value() {
            return "plain";
        }

        public String neko$value() {
            return "remapped";
        }
    }

    @Test
    void twoMembersThatRemapToOneNameStillGetDistinctKeys() {
        ClassDecl decl = only(IrGen.generate(List.of(RemapCollision.class)), RemapCollision.class);

        assertEquals(List.of("value", "value"), decl.methods.stream().map(member -> member.name).toList(),
            "the remapped name is the script name, so both members are called value");
        assertNotEquals(IrGen.methodKey(decl.methods.get(0)), IrGen.methodKey(decl.methods.get(1)),
            "a shared name would otherwise leave the order to JVM reflection order");
        assertEquals(List.of("neko$value", "value"),
            decl.methods.stream().map(MethodDecl::javaName).toList(),
            "the Java name breaks the tie, so the order is reproducible");
    }

    @Test
    void hideFromJsRemovesTheMember() {
        ClassDecl decl = only(IrGen.generate(List.of(Remapped.class)), Remapped.class);
        assertTrue(decl.methods.stream().noneMatch(candidate -> candidate.name.equals("hiddenMethod")),
            () -> "hidden methods must not reach the IR: " + IrDump.print(decl));
    }

    @Test
    void accessorsPairIntoProperties() {
        ClassDecl decl = only(IrGen.generate(List.of(Remapped.class)), Remapped.class);

        List<BeanDecl> id = decl.beans.stream().filter(bean -> bean.name.equals("id")).toList();
        assertEquals(2, id.size(), "a read-write property owns one getter and one setter node");
        assertInstanceOf(BeanDecl.Getter.class, id.get(0));
        assertInstanceOf(BeanDecl.Setter.class, id.get(1));

        // Both accessors stay callable: `obj.id` and `obj.getId()` are both valid at runtime.
        assertNotNull(method(decl, "getId"));
        assertNotNull(method(decl, "setId"));
    }

    // ------------------------------------------------------------------ bridges

    public interface BaseSpec {
        default Object value() {
            return null;
        }
    }

    public interface ConcreteSpec extends BaseSpec {
        @Override
        String value();
    }

    public static class CovariantHost implements BaseSpec {
        @Override
        public String value() {
            return "v";
        }
    }

    @Test
    void covariantOverrideLosesItsBridge() {
        ClassDecl decl = only(IrGen.generate(List.of(CovariantHost.class)), CovariantHost.class);
        List<MethodDecl> values = decl.methods.stream()
            .filter(candidate -> candidate.name.equals("value")).toList();
        assertEquals(1, values.size(), () -> "the Object bridge is not an overload: " + IrDump.print(decl));
        assertEquals("java:java.lang.String", IrDump.printType(values.getFirst().returnType));
    }

    // ------------------------------------------------------------------ generic contracts

    @SuppressWarnings("unused")
    public static class Data<T> {
    }

    private static final class Key<T> {
        public T value;
    }

    @RemapByPrefix("neko$")
    @SuppressWarnings("unused")
    public interface TypedContract<T> {
        Data<T> neko$data();
    }

    /// The implementation erases `Signature`, so the return type has to come from the contract.
    public static class TypedHost implements TypedContract<CharSequence> {
        @SuppressWarnings("rawtypes")
        public Data neko$data() {
            return new Data<>();
        }
    }

    @Test
    void erasedReturnTypeIsRestoredFromTheOnlyContract() {
        ClassDecl decl = only(IrGen.generate(List.of(TypedHost.class)), TypedHost.class);
        ParamType returned = assertInstanceOf(ParamType.class,
            method(decl, "data").returnType);
        assertEquals(Data.class, returned.base.erasedClass());
        assertEquals(List.of(new ClassType(CharSequence.class)), returned.params);
    }

    @RemapByPrefix("neko$")
    @SuppressWarnings("unused")
    public interface ConflictingContract<T> {
        Data<T> neko$data();
    }

    /// Two contracts disagree, so neither may be imposed.
    public static class ConflictingHost implements TypedContract<CharSequence>, ConflictingContract<Number> {
        @SuppressWarnings("rawtypes")
        public Data neko$data() {
            return new Data<>();
        }
    }

    @Test
    void disagreeingContractsLeaveTheErasedTypeAlone() {
        ClassDecl decl = only(IrGen.generate(List.of(ConflictingHost.class)), ConflictingHost.class);
        assertEquals("java:" + Data.class.getName(), IrDump.printType(method(decl, "data").returnType),
            "an ambiguous contract must not be guessed");
    }

    @RemapByPrefix("neko$")
    public interface AttachmentContract {
        <A> A neko$attached(Key<A> key);
    }

    /// A method-level type parameter erased by the implementation is restored whole.
    public static class AttachmentHost implements AttachmentContract {
        @SuppressWarnings("rawtypes")
        public Object neko$attached(Key key) {
            return key.value;
        }
    }

    @Test
    void methodTypeParameterIsRestoredFromAConsistentContract() {
        ClassDecl decl = only(IrGen.generate(List.of(AttachmentHost.class)), AttachmentHost.class);
        MethodDecl attached = method(decl, "attached");

        VariableType returned = assertInstanceOf(VariableType.class, attached.returnType);
        assertEquals("A", returned.symbol);
        ParamType param = assertInstanceOf(ParamType.class,
            attached.params.getFirst().type);
        assertEquals(1, param.params.size(), "Key<A> keeps its argument");

        assertEquals(1, attached.typeParams.size(), "the contract's A is declared on the method");
        assertSame(returned, attached.typeParams.getFirst(),
            "the return type is the declared node, not a look-alike");
        assertSame(returned, param.params.getFirst());
    }

    /// The binding is declared through a self-referential bound, which used to expand forever while
    /// the declaration was being built.
    public static class SelfBounded<T extends Comparable<T>> {
        public T value;
    }

    @Test
    void aSelfBoundedTypeParameterGenerates() {
        IrGenerationResult result = IrGen.generate(List.of(SelfBounded.class));
        assertTrue(result.isClean(), () -> result.diagnostics().toString());

        ClassDecl decl = only(result, SelfBounded.class);
        assertEquals(1, decl.typeParams.size());
        VariableType param = decl.typeParams.getFirst();
        assertEquals("T", param.symbol);
        assertEquals(1, param.bounds.size(), "the bound survives generation");

        VariableType value = assertInstanceOf(VariableType.class, decl.fields.getFirst().type);
        assertSame(param, value, "the field's T is the declaration's own node");
        assertSame(value, ((ParamType) value.bounds.getFirst()).params.getFirst(),
            "the field's T is the same node its own bound points back at");
    }

    public static class Unbounded<V> {
        public V value;
    }

    /// A parameter declared without `extends` is still bounded: `V` means `V extends Object`, which is
    /// both what reflection reports and what the JVM erases to.
    @Test
    void anUnboundedTypeParameterKeepsItsObjectBound() {
        ClassDecl decl = only(IrGen.generate(List.of(Unbounded.class)), Unbounded.class);
        VariableType param = decl.typeParams.getFirst();

        assertEquals("V", param.symbol);
        assertEquals(List.of(new ClassType(Object.class)), param.bounds);
        assertEquals(Object.class, param.erasedClass());
        assertSame(param, decl.fields.getFirst().type);
    }

    public static class GenericBase<T> {
    }

    public static class StringChild extends GenericBase<String> {
    }

    @Test
    void genericSuperclassKeepsItsArguments() {
        ClassDecl decl = only(IrGen.generate(List.of(StringChild.class)), StringChild.class);
        ParamType superType = assertInstanceOf(ParamType.class, decl.superType);
        assertEquals(GenericBase.class, superType.base.erasedClass());
        assertEquals(List.of(new ClassType(String.class)), superType.params);
    }

    // ------------------------------------------------------------------ inherited members

    public static class Parent {
        public String inherited() {
            return "p";
        }

        public String shadowed(String value) {
            return value;
        }
    }

    public static class Child extends Parent {
        public String shadowed(int value) {
            return String.valueOf(value);
        }
    }

    @Test
    void inheritedMembersArePartOfTheTypeAndSayWhereTheyCameFrom() {
        ClassDecl decl = only(IrGen.generate(List.of(Child.class)), Child.class);

        MethodDecl declared = method(decl, "shadowed");
        assertEquals(Child.class, declared.origin(), "a declared member originates here");

        MethodDecl inherited = decl.methods.stream()
            .filter(candidate -> candidate.name.equals("shadowed") && candidate.params.size() == 1
                && candidate.params.getFirst().type.equals(new ClassType(String.class)))
            .findFirst()
            .orElseThrow(() -> new AssertionError("the parent overload must remain part of the type: "
                + IrDump.print(decl)));
        assertEquals(Parent.class, inherited.origin(), "an inherited member remembers its declaring class");
    }

    // ------------------------------------------------------------------ variable identity and keys

    public static class SelfBoundedMethods {
        public <T extends Comparable<T>> void first(T value) {
        }

        public <T extends Comparable<T>> void second(T value) {
        }
    }

    /// The sort key must not walk a bound that names the variable it bounds. With one member the
    /// comparator never runs, which is why a single-method fixture could not catch this: the key used
    /// to recurse `T -> Comparable<T> -> T` until the stack ran out.
    @Test
    void twoSelfBoundedGenericMethodsSortWithoutOverflowing() {
        IrGenerationResult result = IrGen.generate(List.of(SelfBoundedMethods.class));
        assertTrue(result.isClean(), () -> result.diagnostics().toString());

        ClassDecl decl = only(result, SelfBoundedMethods.class);
        assertEquals(2, decl.methods.size());
        assertEquals(2, decl.methods.stream().map(IrGen::paramsKey).distinct().count(),
            "each method keeps its own key: " + IrDump.print(decl));
    }

    public static class TakesFirst<T> {
        public void take(T value) {
        }
    }

    public static class TakesSecond<T> {
        public void take(T value) {
        }
    }

    @Test
    void keysSeparateVariablesThatShareAName() {
        ClassDecl first = only(IrGen.generate(List.of(TakesFirst.class)), TakesFirst.class);
        ClassDecl second = only(IrGen.generate(List.of(TakesSecond.class)), TakesSecond.class);

        assertNotEquals(IrGen.paramsKey(method(first, "take")), IrGen.paramsKey(method(second, "take")),
            "a name is not an identity, so two T's from different declarations cannot share a key");
    }

    // ------------------------------------------------------------------ the host scope a plugin can read

    public interface ListLike extends Iterable<String> {
    }

    private static Map<VariableType, Type> hostScopeOf(Class<?> cls) {
        List<Map<VariableType, Type>> held = new ArrayList<>();
        IrTransformer reader = new IrTransformer() {
            @Override
            public void transformClass(IrTransformContext context, ClassDecl decl) {
                if (decl.source == cls) {
                    held.add(context.substitutions(cls));
                }
            }
        };
        new IrGen(List.of(), List.of(reader)).run(List.of(cls));
        return held.getFirst();
    }

    /// An ordinary inherited member stays on the declaration that owns it, so the host scope is how a
    /// backend without inheritance restates it: `Iterable#iterator` returns `Iterator<String>` here.
    @Test
    void theHostScopeMapsAnAncestorVariableOntoTheHostsArgument() {
        Map<VariableType, Type> scope = hostScopeOf(ListLike.class);

        assertEquals(1, scope.size(), () -> "exactly one ancestor variable is in scope: " + scope);
        VariableType variable = scope.keySet().iterator().next();
        assertEquals("T", variable.symbol);
        assertEquals(Iterable.class, variable.raw.getGenericDeclaration(),
            "the key stands for the ancestor's variable");
        assertEquals(new ClassType(String.class), scope.get(variable));
    }

    /// The key is the declared variable, not a node instance: a caller that reads the variable off the
    /// declaration it is expanding — or builds its own node around it — still finds the entry.
    @Test
    void aNodeTheCallerBuildsFindsTheSameEntry() {
        Map<VariableType, Type> scope = hostScopeOf(ListLike.class);
        VariableType byHand = new VariableType(Iterable.class.getTypeParameters()[0]);

        assertEquals(new ClassType(String.class), scope.get(byHand));
    }

    /// An adapter override may replace the node a variable maps to; the table still keys on the node
    /// the declarations use, otherwise a lookup from a declaration would miss.
    public static class VariableOverride implements TypeAdapterOverride {
        @Override
        public boolean test(java.lang.reflect.Type type) {
            return type instanceof java.lang.reflect.TypeVariable<?> variable
                && variable.getGenericDeclaration() == Iterable.class;
        }

        @Override
        public TargetType target() {
            return TargetType.VARIABLE;
        }

        @Override
        public Type map(java.lang.reflect.Type type) {
            return new VariableType("$T", List.of(new ClassType(Object.class)));
        }
    }

    @Test
    void anOverrideOnVariablesDoesNotMoveTheKeys() {
        List<String> overrideResult = new ArrayList<>();
        List<Map<VariableType, Type>> held = new ArrayList<>();
        IrTransformer reader = new IrTransformer() {
            @Override
            public void transformClass(IrTransformContext context, ClassDecl decl) {
                if (decl.source != ListLike.class) {
                    return;
                }
                held.add(context.substitutions(ListLike.class));
                overrideResult.add(context.types()
                    .fromJavaVariable(Iterable.class.getTypeParameters()[0]).symbol);
            }
        };
        new IrGen(List.of(new VariableOverride()), List.of(reader)).run(List.of(ListLike.class));

        assertEquals(List.of("$T"), overrideResult, "the override does apply to a declaration position");
        assertEquals(new ClassType(String.class),
            held.getFirst().get(new VariableType(Iterable.class.getTypeParameters()[0])),
            "the table keys on the canonical node, which the override cannot replace: " + held.getFirst());
    }

    // ------------------------------------------------------------------ nullable returns

    public static class NullableFixture {
        @ScriptNullable
        public String maybe() {
            return null;
        }

        public String definite() {
            return "";
        }
    }

    @Test
    void scriptNullableWidensTheReturnType() {
        ClassDecl decl = only(IrGen.generate(List.of(NullableFixture.class)), NullableFixture.class);
        assertInstanceOf(OrType.class, method(decl, "maybe").returnType);
        assertEquals("java:java.lang.String", IrDump.printType(method(decl, "definite").returnType));
    }

    // ------------------------------------------------------------------ properties from fields

    public static class BeanFixture {
        public String name;
        public final int count = 0;

        public String getName() {
            return name;
        }

        public void setName(String value) {
            name = value;
        }

        public int getCount() {
            return count;
        }

        public void setCount(int value) {
        }
    }

    @Test
    void propertyKeepsItsBackingFieldAndKnowsWhetherItIsWritable() {
        ClassDecl decl = only(IrGen.generate(List.of(BeanFixture.class)), BeanFixture.class);

        // `setCount` is dropped by nothing, so both properties exist; `name` is backed by a mutable
        // field and `count` by a final one.
        BeanDecl nameGetter = decl.beans.stream()
            .filter(bean -> bean.name.equals("name") && bean instanceof BeanDecl.Getter)
            .findFirst().orElseThrow();
        assertEquals("name", nameGetter.field.name);
        assertTrue(nameGetter.writable());

        BeanDecl countGetter = decl.beans.stream()
            .filter(bean -> bean.name.equals("count") && bean instanceof BeanDecl.Getter)
            .findFirst().orElseThrow();
        assertFalse(countGetter.writable(), "a final field offers no write path");
    }

    // ------------------------------------------------------------------ transforms

    @Test
    void transformerEditsAreVisibleAndDanglingPropertiesAreDropped() {
        IrTransformer remover = new IrTransformer() {
            @Override
            public void transformClass(IrTransformContext context, ClassDecl decl) {
                decl.methods.removeIf(member -> member.name.equals("getName"));
            }
        };

        IrGen gen = new IrGen(List.of(), List.of(remover));
        ClassDecl decl = only(gen.run(List.of(BeanFixture.class)), BeanFixture.class);

        assertTrue(decl.methods.stream().noneMatch(member -> member.name.equals("getName")));
        assertTrue(decl.beans.stream().noneMatch(bean -> bean.name.equals("name") && bean instanceof BeanDecl.Getter),
            "a property whose accessor is gone must not survive normalization");
        assertTrue(decl.beans.stream().anyMatch(bean -> bean.name.equals("name") && bean instanceof BeanDecl.Setter),
            "the setter half is still backed by its own accessor");
    }

    @Test
    void crossClassRequestsBuildTheTargetOnDemand() {
        AtomicInteger seen = new AtomicInteger();
        IrTransformer visitor = new IrTransformer() {
            @Override
            public void transformClass(IrTransformContext context, ClassDecl decl) {
                if (!decl.path.joinBy(".").endsWith("Child")) {
                    return;
                }
                ClassDecl parent = context.type(Parent.class);
                assertNotNull(parent, "a transformer must be able to reach a class it did not ask for");
                seen.set(parent.methods.size());
            }
        };

        IrGen gen = new IrGen(List.of(), List.of(visitor));
        IrGenerationResult result = gen.run(List.of(Child.class));
        assertEquals(2, result.root().types.size(), "the requested class joins the same run");
        assertTrue(seen.get() > 0);
    }

    @Test
    void mutuallyRequestingClassesTerminate() throws Exception {
        IrTransformer visitor = new IrTransformer() {
            @Override
            public void transformClass(IrTransformContext context, ClassDecl decl) {
                Class<?> other = decl.source == Child.class ? Parent.class
                    : decl.source == Parent.class ? Child.class : null;
                if (other != null) {
                    context.type(other);
                }
            }
        };

        IrGen gen = new IrGen(List.of(), List.of(visitor));
        IrGenerationResult result = gen.run(List.of(Child.class));
        assertEquals(2, result.root().types.size());
        assertTrue(result.isClean(), () -> "a cycle is not a diagnostic: " + result.diagnostics());
    }

    @Test
    void failingTransformerIsReportedInsteadOfSwallowed() {
        IrTransformer broken = new IrTransformer() {
            @Override
            public void transformClass(IrTransformContext context, ClassDecl decl) {
                throw new IllegalStateException("boom");
            }
        };

        IrGenerationResult result = new IrGen(List.of(), List.of(broken)).run(List.of(BeanFixture.class));
        assertEquals(1, result.diagnostics().size(), () -> result.diagnostics().toString());
        assertEquals("NEKO-4120", result.diagnostics().getFirst().code());
        assertNotNull(result.root().get(BeanFixture.class), "the declaration still exists");
    }

    // ------------------------------------------------------------------ determinism

    @Test
    void repeatedRunsProduceIdenticalDumps() {
        String first = IrDump.print(IrGen.generate(List.of(BeanFixture.class, Remapped.class, Child.class)).root());
        String second = IrDump.print(IrGen.generate(List.of(Child.class, Remapped.class, BeanFixture.class)).root());
        assertEquals(first, second, "input order must not change the result");
    }

    @Test
    void fieldsAreSortedAndEnumConstantsAreMarked() {
        IrGenerationResult result = IrGen.generate(List.of(BeanFixture.class, Sample.class));
        ClassDecl decl = only(result, Sample.class);

        List<String> fields = decl.fields.stream().map(field -> field.name).toList();
        assertEquals(List.of("FIRST", "SECOND"), fields, "fields are ordered by name, not by JVM order");
        assertTrue(decl.fields.stream().allMatch(field -> field.isEnumConstant));
        assertTrue(decl.fields.stream().allMatch(field -> field.type.equals(new ClassType(Sample.class))));
    }

    public enum Sample {
        SECOND,
        FIRST
    }

    /// Declared varargs-first on purpose: a key that ignores the flag ties, and the stable sort then
    /// keeps this order instead of the canonical one. `fixed` is the control case — same declared
    /// type as `apply`, no `...`.
    public static class VarargsOverloads {
        public void apply(int... values) {
        }

        public void apply(int value) {
        }

        public void fixed(int[] values) {
        }

        public void spread(String... values) {
        }

        public void spread(String value) {
        }
    }

    @Test
    void varargsKeepsTheDeclaredArrayTypeAndTheFlag() {
        ClassDecl decl = only(IrGen.generate(List.of(VarargsOverloads.class)), VarargsOverloads.class);

        List<String> signatures = decl.methods.stream()
            .map(member -> member.name + member.params.stream()
                .map(param -> (param == member.variadicParam() ? "..." : "") + IrDump.printType(param.type))
                .collect(java.util.stream.Collectors.joining(", ", "(", ")")))
            .toList();

        assertEquals(List.of(
            "apply(java:int)",
            "apply(...java:int[])",
            "fixed(java:int[])",
            "spread(java:java.lang.String)",
            "spread(...java:java.lang.String[])"), signatures,
            "the declared type is what reflection reports; `...` is a separate flag");

        MethodDecl variadic = decl.methods.stream()
            .filter(member -> member.name.equals("apply") && member.varargs)
            .findFirst()
            .orElseThrow();
        assertTrue(variadic.varargs, "the flag belongs to the declaration");
        assertEquals(variadic.params.getLast(), variadic.variadicParam(),
            "the variadic parameter is the last one, by definition");
        assertInstanceOf(ArrayType.class, variadic.variadicParam().type,
            "a backend unwraps the component instead of being handed a pre-stripped type");

        assertEquals(false, method(decl, "fixed").varargs,
            "an array parameter is not variadic: the types are equal, the flag is what differs");
        assertEquals(IrDump.printType(method(decl, "fixed").params.getFirst().type),
            IrDump.printType(variadic.variadicParam().type),
            "which is exactly why the flag cannot be derived from the parameter types");

        assertEquals(5, decl.methods.stream().map(IrGen::paramsKey).distinct().count(),
            "every declared signature needs its own key, otherwise ordering falls back to JVM order");
    }

    public static class EditedVarargs {        public void take(int... values) {
        }

        public void empty(String... values) {
        }
    }

    @Test
    void aTransformerThatBreaksTheVariadicParameterIsReportedAndTheFlagIsDropped() {
        IrTransformer breaker = new IrTransformer() {
            @Override
            public void transformMethod(IrTransformContext context, MethodDecl decl) {
                if (decl.name.equals("take")) {
                    decl.params.clear();
                    decl.params.add(new ExecutableDecl.Param("value", new ClassType(String.class)));
                }
                if (decl.name.equals("empty")) {
                    decl.params.clear();
                }
            }
        };

        IrGenerationResult result = new IrGen(List.of(), List.of(breaker)).run(List.of(EditedVarargs.class));

        assertEquals(2, result.diagnostics().size(), () -> result.diagnostics().toString());
        assertTrue(result.diagnostics().stream().allMatch(diagnostic -> diagnostic.code().equals("NEKO-4131")),
            () -> result.diagnostics().toString());
        assertFalse(method(only(result, EditedVarargs.class), "take").varargs,
            "a backend must never render `...` on something that cannot be spread");
        assertFalse(method(only(result, EditedVarargs.class), "empty").varargs);
    }

    // ------------------------------------------------------------------ constructors

    public static class Built {
        public Built(int value) {
        }

        public Built(String value, String... rest) {
        }
    }

    @Test
    void constructorsAreTheirOwnNodeAndBorrowTheirNameFromTheOwner() {
        IrGenerationResult result = IrGen.generate(List.of(Built.class));
        ClassDecl decl = only(result, Built.class);

        assertEquals(2, decl.constructors.size(), () -> IrDump.print(decl));
        assertTrue(decl.constructors.stream().allMatch(member -> member.origin() == Built.class));
        assertTrue(decl.constructors.stream().allMatch(member -> member.parent == decl),
            "adoption writes the owning declaration exactly as `addMethod` does");
        assertEquals(List.of("<init>", "<init>"),
            decl.constructors.stream().map(ExecutableDecl::targetName).toList(),
            "a diagnostic prints `<init>` instead of repeating the owning class's name");
        assertTrue(decl.methods.isEmpty(), "a constructor never leaks into the method list");

        // The owner's last path segment, `$` and all: nested naming stays a rendering decision and the
        // dump does not interpret it either.
        String ownerName = Built.class.getName().substring(Built.class.getName().lastIndexOf('.') + 1);
        String dump = IrDump.print(decl);
        assertTrue(dump.contains("constructor " + ownerName + "("),
            "the name comes from the owner, which is the only place a constructor's name exists: " + dump);
        assertTrue(dump.lines().anyMatch(line -> line.contains("constructor " + ownerName + "(")
                && line.contains("...")),
            "the varargs flag survives on the constructor's own declaration: " + dump);
        assertFalse(dump.contains("constructor " + Built.class.getName() + "("),
            "the fully qualified name is not a constructor's name — a backend emitting `new ${name}` would "
                + "print it: " + dump);
    }

    // ------------------------------------------------------------------ documentation annotations

    public static class Documented {
        @Doc("Resolves an id.")
        @Doc("Second paragraph.")
        @Param(name = "id", value = "item id")
        @Return("the resolved item")
        @DeprecatedNekojs(value = "Moved to matchTag.", replacedBy = "matchTag")
        public String resolve(String id) {
            return id;
        }

        @DeprecatedNekojs
        public void plain() {
        }

        @Overload(value = {"id: string"}, doc = "String overload.")
        public void load(Object id) {
        }
    }

    @Test
    void docAnnotationsBecomeJsdocTextLinesAlignedWithTheOldProbe() {
        ClassDecl decl = only(IrGen.generate(List.of(Documented.class)), Documented.class);

        MethodDecl resolve = method(decl, "resolve");
        assertEquals(List.of(
            "Resolves an id.",
            "Second paragraph.",
            "@param id item id",
            "@returns the resolved item",
            "@deprecated Moved to matchTag. Use matchTag instead."), resolve.comments);
        assertEquals(List.of("@deprecated"), method(decl, "plain").comments);
        assertEquals(List.of("String overload."), method(decl, "load").overloads.getFirst().docs());
    }
}
