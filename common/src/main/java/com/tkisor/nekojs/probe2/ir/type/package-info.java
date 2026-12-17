/// Language-independent type expressions used by declaration positions.
///
/// The root is [com.tkisor.nekojs.probe2.ir.type.Type], and it is the only type declarations refer
/// to. One node kind covers each shape: [com.tkisor.nekojs.probe2.ir.type.ClassType],
/// [com.tkisor.nekojs.probe2.ir.type.ArrayType], [com.tkisor.nekojs.probe2.ir.type.ParamType],
/// [com.tkisor.nekojs.probe2.ir.type.VariableType],
/// [com.tkisor.nekojs.probe2.ir.type.WildType], plus the synthetic
/// [com.tkisor.nekojs.probe2.ir.type.RawType], [com.tkisor.nekojs.probe2.ir.type.AndType],
/// [com.tkisor.nekojs.probe2.ir.type.OrType] and [com.tkisor.nekojs.probe2.ir.type.LiteralType].
/// Every node declares its children as `Type`, so a container may hold anything: an array of raw
/// text, a class with a union argument.
///
/// Erasure is a question asked of a node, not a property of its kind.
/// [com.tkisor.nekojs.probe2.ir.type.Type#erasedClass()] answers "which JVM class this is once the
/// arguments are gone" (JLS 4.6) and returns `null` when Java has no class for the shape — raw text,
/// a union, a literal, an intersection, or a container built around one of those. `null` means the
/// type cannot be compared against reflection, not that the class is unknown: substituting `Object`
/// would make `List<? super String>` match `List<Object>`.
///
/// Traversal mirrors that shape. [com.tkisor.nekojs.probe2.ir.type.Type#forEachChild] is what a node
/// kind implements — its immediate children, unguarded, no self — and
/// [com.tkisor.nekojs.probe2.ir.type.Type#visit] is the entry point, static, reporting the type
/// itself before its components and each identity at most once. The guard has to live there rather
/// than in each node, because a variable's bound may point back at the variable (`T extends
/// Comparable<T>`) and a mutable node lets a transformer close a cycle by hand; and the entry point
/// is static rather than default so that a node kind cannot replace the walk and drop the guard. A
/// new node kind therefore writes one method, and every walker — a scanner collecting the classes a
/// declaration mentions, for instance — inherits the cycle safety without repeating it. The order
/// of the reported sequence is deliberately left unstated, so a walker may change strategy later.
///
/// Formatting is not included. Rendering a type is the probe backend's job.
@NotNullByDefault
package com.tkisor.nekojs.probe2.ir.type;

import org.jetbrains.annotations.NotNullByDefault;
