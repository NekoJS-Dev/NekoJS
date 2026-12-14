package com.tkisor.nekojs.probe2.ir;

import com.tkisor.nekojs.probe2.ir.type.AndType;
import com.tkisor.nekojs.probe2.ir.type.ClassType;
import com.tkisor.nekojs.probe2.ir.type.LiteralType;
import com.tkisor.nekojs.probe2.ir.type.OrType;
import com.tkisor.nekojs.probe2.ir.type.RawType;
import com.tkisor.nekojs.probe2.ir.type.VariableType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Synthetic IR must be buildable without loading a single class. Every declaration here is created
/// by hand, and every type either names something through [RawType] or is a non-Java form.
class SyntheticIrTest {

    @Test
    void buildsDeclarationsWithoutReflection() {
        IrRoot root = new IrRoot();
        ClassDecl decl = root.add(new ClassDecl(null, ClassDecl.Kind.CLASS, new CodePath("com.example.Foo"), null));

        decl.superType = new AndType(List.of(new RawType("$Base"), new RawType("$Mixin")));
        decl.interfaces.add(new RawType("$Marker"));

        MethodDecl method = decl.addMethod(new MethodDecl(null, "values"));
        method.returnType = new OrType(List.of(new RawType("$A"), new RawType("$B")));
        method.params.add(new ExecutableDecl.Param("count", new LiteralType(3)));
        method.params.add(new ExecutableDecl.Param("label", new RawType("$Label")));

        assertNull(decl.source, "a synthetic declaration has no Java class");
        assertNull(method.source);
        assertNull(method.origin());
        assertSame(decl, method.parent());
        assertSame(root, decl.parent());
        assertNull(root.parent());
        assertEquals(List.of("count", "label"), method.params.stream().map(param -> param.name).toList());
    }

    @Test
    void rootRejectsAPackagePath() {
        assertThrows(IllegalArgumentException.class,
            () -> new ClassDecl(null, ClassDecl.Kind.CLASS, new CodePath("com.example.*"), null));
    }

    @Test
    void packageViewGroupsByPackageInPathOrder() {
        IrRoot root = new IrRoot();
        root.add(new ClassDecl(null, ClassDecl.Kind.CLASS, new CodePath("a.c.E"), null));
        root.add(new ClassDecl(null, ClassDecl.Kind.CLASS, new CodePath("a.b.D"), null));
        root.add(new ClassDecl(null, ClassDecl.Kind.CLASS, new CodePath("a.b.C"), null));

        Map<CodePath, List<ClassDecl>> packages = root.packages();
        assertEquals(List.of(new CodePath("a.b.*"), new CodePath("a.c.*")), List.copyOf(packages.keySet()));
        assertEquals(2, packages.get(new CodePath("a.b.*")).size());
        assertEquals(List.of(new CodePath("a.b.C"), new CodePath("a.b.D")),
            packages.get(new CodePath("a.b.*")).stream().map(decl -> decl.path).toList());
        assertEquals(1, root.inPackage(new CodePath("a.c.*")).size());
    }

    @Test
    void inPackageRejectsATypePath() {
        assertThrows(IllegalArgumentException.class, () -> new IrRoot().inPackage(new CodePath("a.b.C")));
    }

    @Test
    void beanNameIsStoredAndResyncedExplicitly() {
        MethodDecl getter = new MethodDecl(null, "getFoo");
        BeanDecl bean = new ClassDecl(null, ClassDecl.Kind.CLASS, new CodePath("com.example.Foo"), null)
            .addBean(new BeanDecl.Getter(getter));
        assertEquals("foo", bean.name);

        getter.name = "retrieveFoo";
        assertFalse(bean.resyncName(), "a name the bean rules cannot explain must not wipe the property");
        assertEquals("foo", bean.name, "the stored name survives a failed resync");

        getter.name = "getBar";
        assertTrue(bean.resyncName());
        assertEquals("bar", bean.name);
    }

    @Test
    void setterDerivesItsPropertyName() {
        BeanDecl bean = new BeanDecl.Setter(new MethodDecl(null, "setFoo"));
        assertEquals("foo", bean.name);
        assertTrue(bean.writable());
        assertFalse(bean.readable(), "without a backing field there is no read path from the setter");
    }

    @Test
    void getterIsWritableOnlyThroughANonFinalField() {
        FieldDecl field = new FieldDecl(null, "foo");
        MethodDecl getter = new MethodDecl(null, "getFoo");
        BeanDecl bean = new BeanDecl.Getter(getter, field);
        assertSame(field, bean.field);
        assertTrue(bean.writable());

        field.isFinal = true;
        assertFalse(bean.writable(), "a final field offers no write path");
    }

    @Test
    void beanRequiresABeansShapedAccessor() {
        assertThrows(IllegalArgumentException.class, () -> new BeanDecl.Getter(new MethodDecl(null, "data")));
        assertThrows(IllegalArgumentException.class, () -> new BeanDecl.Setter(new MethodDecl(null, "getFoo")));
    }

    @Test
    void aDeclaredTypeParameterIsTheNodeItsUsesReferTo() {
        ClassDecl decl = new ClassDecl(null, ClassDecl.Kind.CLASS, new CodePath("com.example.Box"), null);
        // An unbounded parameter is bounded by Object: Java has no "no bound", and an empty bounds
        // list is the node's not-yet-mapped state instead.
        VariableType param = new VariableType("T", List.of(new ClassType(Object.class)));
        decl.typeParams.add(param);

        MethodDecl value = decl.addMethod(new MethodDecl(null, "value"));
        value.returnType = param;

        assertSame(param, decl.typeParams.getFirst());
        assertSame(param, value.returnType, "a use of T is the declared node, not a copy of it");
        assertEquals(Object.class, param.erasedClass(), "a bare T erases to Object");
    }

    @Test
    void typeExpressionsValidateTheirConstruction() {
        assertThrows(IllegalArgumentException.class, () -> new AndType(List.of()));
        assertThrows(IllegalArgumentException.class, () -> new OrType(List.of(new RawType("$A"))));
        assertThrows(IllegalArgumentException.class, () -> new RawType("  "));
        assertThrows(IllegalArgumentException.class, () -> new LiteralType(new Object()));
        assertInstanceOf(LiteralType.class, new LiteralType(null));
    }

    @Test
    void commentsKeepTheirProseAndParameterName() {
        List<Comment> docs = List.of(
            new Comment.Text("Resolves an id."),
            new Comment.Param("id", "item id"),
            new Comment.Return("never null"));
        assertEquals("Resolves an id.", docs.get(0).text());
        assertNull(docs.get(0).parameterName());
        assertEquals("id", docs.get(1).parameterName());
        assertEquals("never null", docs.get(2).text());
    }

    @Test
    void codeParentIsNullableOnlyAtTheRoot() {
        IrRoot root = new IrRoot();
        assertNull(((Code) root).parent());
        ClassDecl decl = root.add(new ClassDecl(null, ClassDecl.Kind.INTERFACE, new CodePath("a.B"), null));
        assertInstanceOf(IrRoot.class, decl.parent());
    }

    @Test
    void typesCompareStructurally() {
        assertEquals(new RawType("$A"), new RawType("$A"));
        assertEquals(new OrType(List.of(new RawType("$A"), new RawType("$B"))),
            new OrType(List.of(new RawType("$A"), new RawType("$B"))));
        assertFalse(new RawType("$A").equals(new RawType("$B")));
    }
}
