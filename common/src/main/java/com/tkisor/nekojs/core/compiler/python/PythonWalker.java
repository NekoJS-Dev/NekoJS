package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.core.compiler.python.ast.PythonNode;
import com.tkisor.nekojs.core.compiler.python.ast.PythonNode.Param;

import java.util.List;
import java.util.function.Consumer;

final class PythonWalker {
    private PythonWalker() {}

    /// Visits every direct child `PythonNode` of `node` (including nodes nested inside helper records
    /// such as `Param`, `ExceptClause`, `WithItem`, `CompClause`, `MatchCase`, and `Pattern`).
    /// The exhaustive switch over the sealed `PythonNode` hierarchy guarantees compile-time coverage
    /// without reflection.
    static void forEachChild(PythonNode node, Consumer<PythonNode> visitor) {
        switch (node) {
            case PythonNode.Module m -> visitAll(m.body(), visitor);
            case PythonNode.FunctionDef f -> {
                visitAll(f.decorators(), visitor);
                visitParams(f.params(), visitor);
                visitAll(f.body(), visitor);
            }
            case PythonNode.ClassDef c -> {
                visitAll(c.bases(), visitor);
                visitAll(c.decorators(), visitor);
                visitAll(c.body(), visitor);
            }
            case PythonNode.If i -> {
                visit(i.cond(), visitor);
                visitAll(i.thenBody(), visitor);
                visitAll(i.elseBody(), visitor);
            }
            case PythonNode.For f -> {
                visit(f.target(), visitor);
                visit(f.iter(), visitor);
                visitAll(f.body(), visitor);
                visitAll(f.elseBody(), visitor);
            }
            case PythonNode.While w -> {
                visit(w.cond(), visitor);
                visitAll(w.body(), visitor);
                visitAll(w.elseBody(), visitor);
            }
            case PythonNode.Return r -> visit(r.value(), visitor);
            case PythonNode.Break ignored -> { }
            case PythonNode.Continue ignored -> { }
            case PythonNode.Pass ignored -> { }
            case PythonNode.TypeAlias ignored -> { }
            case PythonNode.ScopeDirective ignored -> { }
            case PythonNode.Import ignored -> { }
            case PythonNode.ImportFrom ignored -> { }
            case PythonNode.IntLit ignored -> { }
            case PythonNode.FloatLit ignored -> { }
            case PythonNode.StrLit ignored -> { }
            case PythonNode.BoolLit ignored -> { }
            case PythonNode.NoneLit ignored -> { }
            case PythonNode.Name ignored -> { }
            case PythonNode.Assign a -> {
                visitAll(a.targets(), visitor);
                visit(a.value(), visitor);
            }
            case PythonNode.AugAssign a -> {
                visit(a.target(), visitor);
                visit(a.value(), visitor);
            }
            case PythonNode.ExprStmt e -> visit(e.expr(), visitor);
            case PythonNode.Raise r -> {
                visit(r.exc(), visitor);
                visit(r.from(), visitor);
            }
            case PythonNode.Yield y -> visit(y.value(), visitor);
            case PythonNode.Assert a -> {
                visit(a.cond(), visitor);
                visit(a.msg(), visitor);
            }
            case PythonNode.Del d -> visitAll(d.targets(), visitor);
            case PythonNode.FString f -> visitAll(f.parts(), visitor);
            case PythonNode.Formatted f -> {
                visit(f.expr(), visitor);
                visit(f.spec(), visitor);
            }
            case PythonNode.Attribute a -> visit(a.obj(), visitor);
            case PythonNode.Index ix -> {
                visit(ix.obj(), visitor);
                visit(ix.index(), visitor);
            }
            case PythonNode.Slice s -> {
                visit(s.lower(), visitor);
                visit(s.upper(), visitor);
                visit(s.step(), visitor);
            }
            case PythonNode.Call c -> {
                visit(c.func(), visitor);
                visitAll(c.args(), visitor);
            }
            case PythonNode.Kwarg k -> visit(k.value(), visitor);
            case PythonNode.Unary u -> visit(u.operand(), visitor);
            case PythonNode.Binary b -> {
                visit(b.left(), visitor);
                visit(b.right(), visitor);
            }
            case PythonNode.Compare c -> {
                visit(c.left(), visitor);
                for (var step : c.steps()) visit(step.right(), visitor);
            }
            case PythonNode.Ternary t -> {
                visit(t.cond(), visitor);
                visit(t.ifTrue(), visitor);
                visit(t.ifFalse(), visitor);
            }
            case PythonNode.Walrus w -> visit(w.value(), visitor);
            case PythonNode.ListLit l -> visitAll(l.elements(), visitor);
            case PythonNode.TupleLit t -> visitAll(t.elements(), visitor);
            case PythonNode.DictLit d -> {
                visitAll(d.keys(), visitor);
                visitAll(d.values(), visitor);
            }
            case PythonNode.SetLit s -> visitAll(s.elements(), visitor);
            case PythonNode.Lambda l -> {
                visitParams(l.params(), visitor);
                visit(l.body(), visitor);
            }
            case PythonNode.ListComp lc -> {
                visit(lc.element(), visitor);
                visitCompClauses(lc.clauses(), visitor);
            }
            case PythonNode.DictComp dc -> {
                visit(dc.key(), visitor);
                visit(dc.value(), visitor);
                visitCompClauses(dc.clauses(), visitor);
            }
            case PythonNode.SetComp sc -> {
                visit(sc.element(), visitor);
                visitCompClauses(sc.clauses(), visitor);
            }
            case PythonNode.GenExp ge -> {
                visit(ge.element(), visitor);
                visitCompClauses(ge.clauses(), visitor);
            }
            case PythonNode.Starred s -> visit(s.value(), visitor);
            case PythonNode.Try t -> {
                visitAll(t.body(), visitor);
                for (PythonNode.ExceptClause ec : t.excepts()) {
                    visitAll(ec.types(), visitor);
                    visitAll(ec.body(), visitor);
                }
                visitAll(t.elseBody(), visitor);
                visitAll(t.finallyBody(), visitor);
            }
            case PythonNode.With w -> {
                for (PythonNode.WithItem wi : w.items()) {
                    visit(wi.context(), visitor);
                    visit(wi.target(), visitor);
                }
                visitAll(w.body(), visitor);
            }
            case PythonNode.Match m -> {
                visit(m.subject(), visitor);
                for (PythonNode.MatchCase mc : m.cases()) {
                    visitPatternNodes(mc.pattern(), visitor);
                    visit(mc.guard(), visitor);
                    visitAll(mc.body(), visitor);
                }
            }
        }
    }

    private static void visit(PythonNode node, Consumer<PythonNode> visitor) {
        if (node != null) visitor.accept(node);
    }

    private static void visitAll(List<PythonNode> nodes, Consumer<PythonNode> visitor) {
        if (nodes == null) return;
        for (PythonNode n : nodes) {
            if (n != null) visitor.accept(n);
        }
    }

    private static void visitParams(List<Param> params, Consumer<PythonNode> visitor) {
        for (Param p : params) visit(p.defaultValue(), visitor);
    }

    private static void visitCompClauses(List<PythonNode.CompClause> clauses, Consumer<PythonNode> visitor) {
        for (PythonNode.CompClause clause : clauses) {
            switch (clause) {
                case PythonNode.ForComp fc -> {
                    visit(fc.target(), visitor);
                    visit(fc.iter(), visitor);
                }
                case PythonNode.IfComp ic -> visit(ic.cond(), visitor);
            }
        }
    }

    private static void visitPatternNodes(PythonNode.Pattern pattern, Consumer<PythonNode> visitor) {
        if (pattern == null) return;
        switch (pattern) {
            case PythonNode.LiteralPat lp -> visit(lp.value(), visitor);
            case PythonNode.AsPat as -> visitPatternNodes(as.inner(), visitor);
            case PythonNode.CapturePat ignored -> { }
            case PythonNode.OrPat op -> {
                for (PythonNode.Pattern alt : op.alts()) visitPatternNodes(alt, visitor);
            }
            case PythonNode.SequencePat sp -> {
                for (PythonNode.Pattern e : sp.elements()) visitPatternNodes(e, visitor);
            }
            case PythonNode.MappingPat mp -> {
                visitAll(mp.keys(), visitor);
                mp.values().forEach(value -> visitPatternNodes(value, visitor));
            }
            case PythonNode.ClassPat cp -> {
                visit(cp.root(), visitor);
                for (PythonNode.Pattern e : cp.positional()) visitPatternNodes(e, visitor);
                for (PythonNode.Pattern e : cp.keyword().values()) visitPatternNodes(e, visitor);
            }
        }
    }
}
