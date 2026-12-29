package com.tkisor.nekojs.core.compiler.python.ast;

import java.util.List;
import java.util.Map;

/// Statements and expressions in the Python subset supported by the JavaScript transpiler.
public sealed interface PythonNode {

    // ---- module ----
    record Module(List<PythonNode> body) implements PythonNode {}

    // ---- statements ----
    record FunctionDef(String name, List<Param> params, List<PythonNode> body, List<String> decorators,
                       boolean isGenerator, PythonNode returns)
            implements PythonNode {}                                   // isGenerator → emit function*
    record ClassDef(String name, PythonNode base, List<PythonNode> body, List<String> decorators)
            implements PythonNode {}                                   // base == null → no extends
    record If(PythonNode cond, List<PythonNode> thenBody, List<PythonNode> elseBody) implements PythonNode {}
    record For(PythonNode target, PythonNode iter, List<PythonNode> body, List<PythonNode> elseBody)
            implements PythonNode {}                                   // elseBody empty → no else (runs if no break)
    record While(PythonNode cond, List<PythonNode> body, List<PythonNode> elseBody)
            implements PythonNode {}                                   // elseBody empty → no else (runs if no break)
    record Return(PythonNode value) implements PythonNode {}          // value == null → bare return
    record Break() implements PythonNode {}
    record Continue() implements PythonNode {}
    record Pass() implements PythonNode {}
    record Assign(List<PythonNode> targets, PythonNode value, PythonNode annotation) implements PythonNode {}
    record AugAssign(PythonNode target, String op, PythonNode value) implements PythonNode {}
    record ExprStmt(PythonNode expr) implements PythonNode {}
    record Raise(PythonNode exc, PythonNode from) implements PythonNode {}   // exc == null → bare raise; from ignored
    record Yield(PythonNode value, boolean from) implements PythonNode {}    // value null → bare yield; from → yield from
    record Assert(PythonNode cond, PythonNode msg) implements PythonNode {}  // msg == null → bare assert
    record Del(List<PythonNode> targets) implements PythonNode {}
    record Import(List<Spec> specs) implements PythonNode {}                 // import m [as a], ...
    record ImportFrom(String module, List<Spec> specs, boolean star) implements PythonNode {}   // from m import ...

    // ---- expressions ----
    record IntLit(long value) implements PythonNode {}
    record FloatLit(double value) implements PythonNode {}
    record StrLit(String value) implements PythonNode {}
    record FString(List<PythonNode> parts) implements PythonNode {}   // part: StrLit (literal) | expression | Formatted
    record Formatted(PythonNode expr, String spec, String conv) implements PythonNode {}  // f-string {expr[:spec][!conv]}
    record BoolLit(boolean value) implements PythonNode {}
    record NoneLit() implements PythonNode {}
    record Name(String id) implements PythonNode {}
    record Attribute(PythonNode obj, String attr) implements PythonNode {}
    record Index(PythonNode obj, PythonNode index) implements PythonNode {}     // index may be a Slice
    record Slice(PythonNode lower, PythonNode upper, PythonNode step) implements PythonNode {}   // any nullable
    record Call(PythonNode func, List<PythonNode> args) implements PythonNode {}     // an arg may be a Kwarg
    record Kwarg(String name, PythonNode value) implements PythonNode {}              // name=value at a call site
    record Unary(String op, PythonNode operand) implements PythonNode {}
    record Binary(String op, PythonNode left, PythonNode right) implements PythonNode {}
    /// One comparison grammar level. Parenthesized comparisons remain separate operands.
    record Compare(PythonNode left, List<Comparison> steps) implements PythonNode {
        public Compare {
            steps = List.copyOf(steps);
            if (steps.isEmpty()) throw new IllegalArgumentException("Comparison requires an operator");
        }
    }
    record Comparison(String op, PythonNode right) {}
    record Ternary(PythonNode cond, PythonNode ifTrue, PythonNode ifFalse) implements PythonNode {}
    record Walrus(String name, PythonNode value) implements PythonNode {}  // named expression (:=) → (name = value)
    record ListLit(List<PythonNode> elements) implements PythonNode {}
    record TupleLit(List<PythonNode> elements) implements PythonNode {}
    record DictLit(List<PythonNode> keys, List<PythonNode> values) implements PythonNode {}
    record SetLit(List<PythonNode> elements) implements PythonNode {}
    record Lambda(List<Param> params, PythonNode body, boolean generator) implements PythonNode {}
    record ListComp(PythonNode element, List<CompClause> clauses) implements PythonNode {}
    record DictComp(PythonNode key, PythonNode value, List<CompClause> clauses) implements PythonNode {}
    record SetComp(PythonNode element, List<CompClause> clauses) implements PythonNode {}
    record GenExp(PythonNode element, List<CompClause> clauses) implements PythonNode {}   // (expr for ...) → generator
    record Starred(PythonNode value, boolean dictSpread) implements PythonNode {}           // *x / **x unpacking
    record Try(List<PythonNode> body, List<ExceptClause> excepts, List<PythonNode> elseBody,
               List<PythonNode> finallyBody)
            implements PythonNode {}                                    // else/finally empty → absent
    record With(List<WithItem> items, List<PythonNode> body) implements PythonNode {}   // 1+ context-manager items
    record Match(PythonNode subject, List<MatchCase> cases) implements PythonNode {}

    /// Function or lambda parameter: `starArg` denotes `*name` and `kwDict` denotes `**name`.
    record Param(String name, PythonNode defaultValue, boolean starArg, boolean kwDict, PythonNode annotation) {}

    /// The module or imported name, with a `null` alias when `as` is omitted.
    record Spec(String name, String alias) {}

    /// An empty type list denotes a bare `except`; a `null` name means no binding.
    record ExceptClause(List<PythonNode> types, String name, List<PythonNode> body) {}

    /// A `with` item has a `null` target when `as` is omitted.
    record WithItem(PythonNode context, PythonNode target) {}

    /// A `for` loop or `if` guard in a comprehension.
    sealed interface CompClause permits ForComp, IfComp {}
    record ForComp(PythonNode target, PythonNode iter) implements CompClause {}
    record IfComp(PythonNode cond) implements CompClause {}

    /// A `match` case with a `null` guard when no condition is given.
    record MatchCase(Pattern pattern, PythonNode guard, List<PythonNode> body) {}

    /// Pattern tested by a `case` clause.
    sealed interface Pattern permits LiteralPat, CapturePat, OrPat, SequencePat, MappingPat, ClassPat {}
    record LiteralPat(PythonNode value) implements Pattern {}                                   // 1 / 'x' / True / None / -1
    record CapturePat(String name) implements Pattern {}                                        // bare name; "_" → wildcard (no bind)
    record OrPat(List<Pattern> alts) implements Pattern {}                                      // a | b | c
    record SequencePat(List<Pattern> elements, String starName, int starIndex) implements Pattern {}  // [a, *r, b]; starName null → no star
    record MappingPat(List<PythonNode> keys, List<Pattern> values, String restName) implements Pattern {}
    record ClassPat(Name root, String suffix, List<Pattern> positional, Map<String, Pattern> keyword) implements Pattern {}
}
