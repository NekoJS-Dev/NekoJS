package com.tkisor.nekojs.probe2.ir.gen;

import com.tkisor.nekojs.api.annotation.HideFromJS;
import com.tkisor.nekojs.api.annotation.RemapByPrefix;
import com.tkisor.nekojs.api.annotation.ScriptNullable;
import com.tkisor.nekojs.probe2.ir.BeanDecl;
import com.tkisor.nekojs.probe2.ir.ClassDecl;
import com.tkisor.nekojs.probe2.ir.CodePath;
import com.tkisor.nekojs.probe2.ir.FieldDecl;
import com.tkisor.nekojs.probe2.ir.IrDump;
import com.tkisor.nekojs.probe2.ir.MethodDecl;
import com.tkisor.nekojs.probe2.ir.transform.IrTransformContext;
import com.tkisor.nekojs.probe2.ir.transform.IrTransformer;
import com.tkisor.nekojs.probe2.ir.type.ArrayType;
import com.tkisor.nekojs.probe2.ir.type.ClassType;
import com.tkisor.nekojs.probe2.ir.type.ParamType;
import com.tkisor.nekojs.probe2.ir.type.VariableType;
import com.tkisor.nekojs.probe2.ir.type.OrType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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

    public static class Data<T> {
    }

    private static final class Key<T> {
        public T value;
    }

    @RemapByPrefix("neko$")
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
        ClassDecl.TypeParam param = decl.typeParams.getFirst();
        assertEquals("T", param.name);
        assertEquals(1, param.bounds().size(), "the bound survives generation");

        VariableType value = assertInstanceOf(VariableType.class, decl.fields.getFirst().type);
        assertEquals("T", value.symbol);
        assertSame(value, ((ParamType) value.bounds.getFirst()).params.getFirst(),
            "the field's T is the same node its own bound points back at");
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
                    decl.params.add(new MethodDecl.Param("value", new ClassType(String.class)));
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
}
