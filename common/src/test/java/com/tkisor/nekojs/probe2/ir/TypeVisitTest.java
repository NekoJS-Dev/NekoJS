package com.tkisor.nekojs.probe2.ir;

import com.tkisor.nekojs.probe2.ir.transform.TypeAdapter;
import com.tkisor.nekojs.probe2.ir.type.ArrayType;
import com.tkisor.nekojs.probe2.ir.type.ClassType;
import com.tkisor.nekojs.probe2.ir.type.ParamType;
import com.tkisor.nekojs.probe2.ir.type.Type;
import com.tkisor.nekojs.probe2.ir.type.VariableType;
import com.tkisor.nekojs.probe2.ir.type.WildType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Covers the contract of [Type#visit] and [Type#forEachChild].
///
/// The interesting cases are all the ones a plain recursive printer gets wrong: a bound that names
/// its own variable, a node shared by two paths, and a cycle a transformer closed by hand.
///
/// Sequences are not asserted on purpose. [Type#visit] promises that the type itself comes before
/// its components and that an identity is reported once — not that the components arrive in any
/// particular order — so a test that spelled out a sequence would pin behaviour the contract does
/// not offer. Only [Type#forEachChild] is checked for order, and only by calling it directly.
class TypeVisitTest {

    static class Fixture<T extends Number> {
        Map<String, List<? extends Number>> nested;
        Map<T, T> shared;
    }

    /// `T extends U`, `U extends Number` — the bound of a bound has to be reached.
    static class Chained<U extends Number, T extends U> {
        T value;
    }

    /// `T extends Comparable<T>` — the shape that made eager bound expansion recurse forever.
    static class SelfBounded<T extends Comparable<T>> {
        T value;
    }

    private static final TypeAdapter ADAPTER = new TypeAdapter(List.of());

    private static Type getFieldType(Class<?> owner, String field) {
        try {
            return ADAPTER.fromJava(owner.getDeclaredField(field).getGenericType());
        } catch (NoSuchFieldException exception) {
            throw new AssertionError(exception);
        }
    }

    private static List<Type> walk(Type root) {
        List<Type> seen = new ArrayList<>();
        Type.visit(root, seen::add);
        return seen;
    }

    /// A stable label per node, so an assertion can spell out the walk order.
    private static String label(Type node) {
        if (node instanceof ClassType cls) {
            return cls.clazz.getSimpleName();
        }
        if (node instanceof ParamType) {
            return "param";
        }
        if (node instanceof VariableType variable) {
            return "var " + variable.symbol;
        }
        if (node instanceof ArrayType) {
            return "array";
        }
        return node.getClass().getSimpleName();
    }

    private static List<String> labels(Type root) {
        return walk(root).stream().map(TypeVisitTest::label).toList();
    }

    // ------------------------------------------------------------------- the type, then its parts

    @Test
    void visitReportsTheTypeItselfBeforeItsComponents() {
        ParamType nested = (ParamType) getFieldType(Fixture.class, "nested");
        ParamType list = (ParamType) nested.params.get(1);
        WildType wildcard = (WildType) list.params.getFirst();

        List<Type> seen = walk(nested);

        assertSame(nested, seen.getFirst(),
            "the type itself is always visited before its components");
        assertEquals(7, seen.size(),
            "the type plus every component the contract lists, each identity reported once");
        assertTrue(seen.containsAll(List.of(
                nested.base,
                nested.params.getFirst(),
                list,
                list.base,
                wildcard,
                wildcard.upperBounds.getFirst())),
            "the table in the contract says which components are visited");
    }

    @Test
    void forEachChildReportsImmediateChildrenOnlyAndNeverItself() {
        ParamType applied = (ParamType) getFieldType(Fixture.class, "nested");
        List<Type> children = new ArrayList<>();
        applied.forEachChild(children::add);

        List<Type> expected = new ArrayList<>();
        expected.add(applied.base);
        expected.addAll(applied.params);
        assertEquals(expected, children, "no guard, no self, no grandchildren");
    }

    @Test
    void forEachChildPutsTheOwnerBeforeTheBase() {
        ClassType owner = new ClassType(Map.class);
        ParamType inner = new ParamType(new ClassType(Map.Entry.class),
            List.of(new ClassType(String.class)), owner);

        List<Type> children = new ArrayList<>();
        inner.forEachChild(children::add);

        assertEquals(List.of(owner, inner.base, inner.params.getFirst()), children,
            "a parameterized nested type declares its owner first");
    }

    @Test
    void forEachChildOfALeafReportsNothing() {
        List<Type> children = new ArrayList<>();
        new ClassType(String.class).forEachChild(children::add);
        new com.tkisor.nekojs.probe2.ir.type.RawType("$Foo").forEachChild(children::add);
        new com.tkisor.nekojs.probe2.ir.type.LiteralType(3).forEachChild(children::add);

        assertTrue(children.isEmpty(), "a leaf has no children, and the default says so");
    }

    /// The walk starts at the root, not at the root's children: a leaf is still one node.
    @Test
    void visitReportsALeafItselfEvenThoughItHasNoChildren() {
        assertEquals(List.of("String"), labels(new ClassType(String.class)),
            "a walk that began with forEachChild would report nothing here");
    }

    // -------------------------------------------------------------------------------- cycles

    @Test
    void aSelfReferentialBoundTerminatesAndReachesItsBound() {
        VariableType variable = (VariableType) getFieldType(SelfBounded.class, "value");
        List<Type> seen = walk(variable);

        assertEquals(3, seen.size(),
            "the variable, its bound, and the bound's base: the cycle is cut, not expanded");
        assertSame(variable, seen.getFirst(),
            "the type itself is always visited before its components");
        assertEquals(1, seen.stream().filter(node -> node == variable).count(),
            "the bound points back here and must not be reported twice");
        assertTrue(seen.contains(variable.bounds.getFirst()), "the bound itself was reported");
        assertEquals("Comparable", label(((ParamType) variable.bounds.getFirst()).base),
            "and the bound names the class that made it cyclic");
    }

    @Test
    void theBoundsOfABoundArePartOfTheWalk() {
        VariableType value = (VariableType) getFieldType(Chained.class, "value");
        List<Type> seen = walk(value);

        assertSame(value, seen.getFirst(), "the type itself comes before its components");
        assertEquals(3, seen.size(), "T, U, and Number — stopping at T would lose Number");
        assertTrue(seen.stream().anyMatch(node -> node instanceof VariableType bound && "U".equals(bound.symbol)),
            "the bound of the bound is a node of its own");
        assertTrue(seen.stream().anyMatch(node -> node instanceof ClassType cls && cls.clazz == Number.class),
            "and its own bound is reached as well");
    }

    @Test
    void aSharedNodeIsReportedOnceBecauseTheSetIsSharedByTheWholeWalk() {
        ParamType both = (ParamType) getFieldType(Fixture.class, "shared");
        assertSame(both.params.get(0), both.params.get(1),
            "the adapter caches by type variable, so `Map<T, T>` holds one instance");

        List<Type> seen = walk(both);
        assertSame(both, seen.getFirst(), "the type itself comes first");
        assertEquals(1, seen.stream().filter(node -> node instanceof VariableType).count(),
            "one instance, one report, and its bound is reported once too");
        assertEquals(4, seen.size(),
            "the second `T` adds nothing: the identity check spans the whole walk, not one branch");
    }

    @Test
    void aCycleClosedByHandTerminates() {
        ArrayType array = new ArrayType(new ClassType(String.class));
        array.component = array;

        List<Type> seen = walk(array);
        assertEquals(List.of(array), seen, "a mutable node lets a transformer build this, and it ends");
    }
}
