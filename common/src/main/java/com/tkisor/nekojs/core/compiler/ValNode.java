package com.tkisor.nekojs.core.compiler;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

public sealed interface ValNode permits
    ValNode.Identifier,
    ValNode.StringLiteral,
    ValNode.NumberLiteral,
    ValNode.MemberAccess,
    ValNode.ComputedMemberAccess,
    ValNode.VarDecl,
    ValNode.Assignment,
    ValNode.ImportBinding,
    ValNode.ArrowFunc,
    ValNode.FuncDecl,
    ValNode.ObjectMethod,
    ValNode.CallExpr,
    ValNode.Block
{
    int start();
    int end();

    /** Visits every non-null direct AST child of this node. */
    default void forEachChild(Consumer<ValNode> visitor) {
        switch (this) {
            case Identifier ignored -> {}
            case ImportBinding ignored -> {}
            case StringLiteral ignored -> {}
            case NumberLiteral ignored -> {}
            case MemberAccess m -> {
                if (m.object() != null) visitor.accept(m.object());
            }
            case ComputedMemberAccess c -> {
                if (c.object() != null) visitor.accept(c.object());
                if (c.key() != null) visitor.accept(c.key());
            }
            case Assignment a -> { if (a.value() != null) visitor.accept(a.value()); }
            case VarDecl d -> {
                if (d.init() != null) visitor.accept(d.init());
            }
            case ArrowFunc af -> {
                for (ValNode s : af.body()) if (s != null) visitor.accept(s);
            }
            case FuncDecl fd -> {
                for (ValNode s : fd.body()) if (s != null) visitor.accept(s);
            }
            case ObjectMethod method -> visitor.accept(method.body());
            case CallExpr c -> {
                if (c.callee() != null) visitor.accept(c.callee());
                for (ValNode a : c.args()) if (a != null) visitor.accept(a);
            }
            case Block b -> {
                for (ValNode s : b.stmts()) if (s != null) visitor.accept(s);
            }
        }
    }

    enum DeclarationKind { CONST, LET, VAR }

    record Identifier(String name, int start, int end) implements ValNode {}
    record StringLiteral(String value, int start, int end) implements ValNode {}
    record NumberLiteral(String raw, int start, int end) implements ValNode {}
    record MemberAccess(ValNode object, String member, boolean bracket, int start, int end) implements ValNode {}
    record ComputedMemberAccess(ValNode object, ValNode key, boolean optional, int start, int end) implements ValNode {}
    record ImportBinding(String name, String imported, String module, int start, int end) implements ValNode {}
    record Assignment(String name, ValNode value, int start, int end) implements ValNode {}
    record VarDecl(DeclarationKind kind, String name, ValNode init, int start, int end) implements ValNode {}
    record ArrowFunc(List<String> params, List<ValNode> body, int start, int end) implements ValNode {}
    record FuncDecl(String name, List<String> params, List<ValNode> body, int start, int end) implements ValNode {}
    record ObjectMethod(String key, List<String> params, Block body, int start, int end) implements ValNode {}
    record CallExpr(ValNode callee, List<ValNode> args, int start, int end) implements ValNode {}
    record Block(List<ValNode> stmts, Block parent, Map<String, VarDecl> scope, int start, int end) implements ValNode {}
}
