package com.tkisor.nekojs.probe2.ir;

import com.tkisor.nekojs.probe2.impl.IrDump;
import com.tkisor.nekojs.probe2.ir.type.AndType;
import com.tkisor.nekojs.probe2.ir.type.ClassType;
import com.tkisor.nekojs.probe2.ir.type.LiteralType;
import com.tkisor.nekojs.probe2.ir.type.OrType;
import com.tkisor.nekojs.probe2.ir.type.RawType;
import com.tkisor.nekojs.probe2.ir.type.VariableType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/// Pins the canonical dump format against an inline golden so a structural regression shows up as a
/// readable diff instead of a failed field-by-field assertion.
class IrDumpTest {

    @Test
    void dumpsASyntheticDeclarationCanonically() {
        IrRoot root = new IrRoot();
        ClassDecl decl = root.add(new ClassDecl(null, ClassDecl.Kind.CLASS, new CodePath("a.b.Item"), null));

        decl.docs.add(new Comment.Text("Represents an item."));
        decl.docs.add(new Comment.Param("id", "item id"));
        decl.docs.add(new Comment.Return("the item"));
        decl.typeParams.add(new VariableType("T", List.of(new ClassType(Number.class))));
        decl.superType = new RawType("$Base");
        decl.interfaces.add(new ClassType(Runnable.class));

        ConstructorDecl constructor = decl.addConstructor(new ConstructorDecl(null));
        constructor.params.add(new ExecutableDecl.Param("id", new ClassType(String.class)));

        MethodDecl getter = decl.addMethod(new MethodDecl(null, "getCount"));
        getter.returnType = new ClassType(int.class);
        getter.isStatic = true;

        FieldDecl field = decl.addField(new FieldDecl(null, "COUNT"));
        field.type = new ClassType(String.class);
        field.isStatic = true;
        field.isFinal = true;

        decl.addBean(new BeanDecl.Getter(getter, field));

        assertEquals("""
            package a.b.*
              type a.b.Item CLASS
                doc: Represents an item.
                doc: @param id: item id
                doc: @return: the item
                param T: java:java.lang.Number
                extends raw($Base)
                implements java:java.lang.Runnable
                constructor Item(id: java:java.lang.String)
                method getCount(): java:int [static]
                field COUNT: java:java.lang.String [static final]
                bean count getter -> getCount field=COUNT [readable]""",
            IrDump.print(root));
    }

    @Test
    void dumpsTypeExpressionsInTheirOwnShape() {
        assertEquals("java:java.lang.String", IrDump.printType(new ClassType(String.class)));
        assertEquals("raw($Marker)", IrDump.printType(new RawType("$Marker")));

        AndType and = new AndType(List.of(new RawType("$A"), new RawType("$B")));
        OrType or = new OrType(List.of(and, new LiteralType("hi")));
        assertEquals("or(and(raw($A) & raw($B)) | literal(\"hi\"))", IrDump.printType(or));
    }

    @Test
    void dumpOrderFollowsInsertionSoOrderingRegressionsSurface() {
        IrRoot root = new IrRoot();
        ClassDecl decl = root.add(new ClassDecl(null, ClassDecl.Kind.INTERFACE, new CodePath("a.B"), null));
        decl.addMethod(new MethodDecl(null, "second"));
        decl.addMethod(new MethodDecl(null, "first"));

        String dumped = IrDump.print(decl);
        assertEquals(dumped.indexOf("second") < dumped.indexOf("first"), true,
            "the dump must not sort: sorting is P4's job and must stay observable");
    }
}
