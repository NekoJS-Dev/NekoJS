package com.tkisor.nekojs.probe2.ir;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CodePathTest {

    @Test
    void rejectsMalformedPaths() {
        assertThrows(IllegalArgumentException.class, () -> new CodePath(""));
        assertThrows(IllegalArgumentException.class, () -> new CodePath("a..b"));
        assertThrows(IllegalArgumentException.class, () -> new CodePath("a.b."));
        assertThrows(IllegalArgumentException.class, () -> new CodePath("*.a.b"));
        assertThrows(IllegalArgumentException.class, () -> new CodePath("a.*.b"));
        assertThrows(NullPointerException.class, () -> new CodePath(null));
    }

    @Test
    void packageMarkerOnlyMarksTheLastSegment() {
        CodePath type = new CodePath("com.example.Foo");
        assertFalse(type.isPackage());
        assertEquals(List.of("com", "example", "Foo"), type.parts());

        CodePath pkg = new CodePath("com.example.*");
        assertTrue(pkg.isPackage());
        assertEquals(List.of("com", "example", "*"), pkg.parts());
    }

    @Test
    void asPackageReturnsThisWhenAlreadyAPackage() {
        CodePath pkg = new CodePath("com.example.*");
        assertSame(pkg, pkg.asPackage());
    }

    @Test
    void asPackageReplacesTheTypeSegmentInsteadOfAppending() {
        assertEquals("com.example.*", new CodePath("com.example.Foo").asPackage().joinBy("."));
        assertEquals("*", new CodePath("Foo").asPackage().joinBy("."),
            "a type in the unnamed package belongs to the unnamed package");
        assertTrue(new CodePath("Foo").asPackage().isPackage());
    }

    @Test
    void nestedTypesStayOpaque() {
        CodePath nested = new CodePath("com.example.Outer$Inner");
        assertEquals(List.of("com", "example", "Outer$Inner"), nested.parts());
        assertEquals("com.example.Outer$Inner", nested.joinBy("."));
        assertEquals("com.example.*", nested.asPackage().joinBy("."));
    }

    @Test
    void joinByRoundTripsTheBinaryName() {
        String binary = "com.example.Outer$Inner";
        assertEquals(binary, new CodePath(binary).joinBy("."));
        assertEquals("com/example/Outer$Inner", new CodePath(binary).joinBy("/"));
    }

    @Test
    void packageSortsBeforeAnyName() {
        assertTrue(new CodePath("a.b.*").compareTo(new CodePath("a.b.C")) < 0);
        assertTrue(new CodePath("a.b.C").compareTo(new CodePath("a.b.*")) > 0);
        assertTrue(new CodePath("a.*").compareTo(new CodePath("a.b.C")) < 0);
    }

    @Test
    void shorterPathSortsFirstWhenItIsAPrefix() {
        assertTrue(new CodePath("a.b").compareTo(new CodePath("a.b.C")) < 0);
    }

    @Test
    void compareToAgreesWithEquals() {
        List<CodePath> paths = List.of(
            new CodePath("a.*"),
            new CodePath("a.b.*"),
            new CodePath("a.b.C"),
            new CodePath("a.c"),
            new CodePath("b"),
            new CodePath("a.b.Outer$Inner"),
            new CodePath("a.b.C"));
        for (CodePath left : paths) {
            for (CodePath right : paths) {
                boolean equal = left.equals(right);
                assertEquals(equal, left.compareTo(right) == 0,
                    () -> "compareTo disagrees with equals: " + left + " vs " + right);
                assertEquals(0, Integer.signum(left.compareTo(right)) + Integer.signum(right.compareTo(left)),
                    () -> "compareTo is not antisymmetric: " + left + " vs " + right);
            }
        }
    }

    @Test
    void treeMapKeepsPackagesAndTypesApart() {
        TreeMap<CodePath, String> map = new TreeMap<>();
        map.put(new CodePath("a.b.*"), "package");
        map.put(new CodePath("a.b.C"), "type");
        assertEquals(2, map.size());
        assertEquals(List.of(new CodePath("a.b.*"), new CodePath("a.b.C")), new ArrayList<>(map.keySet()));
    }

    @Test
    void sortingIsStableAcrossInsertionOrder() {
        List<CodePath> forward = new ArrayList<>(List.of(
            new CodePath("a.b.C"), new CodePath("a.b.*"), new CodePath("a.a.Z")));
        List<CodePath> backward = new ArrayList<>(List.of(
            new CodePath("a.a.Z"), new CodePath("a.b.*"), new CodePath("a.b.C")));
        forward.sort(null);
        backward.sort(null);
        assertEquals(forward, backward);
    }
}
