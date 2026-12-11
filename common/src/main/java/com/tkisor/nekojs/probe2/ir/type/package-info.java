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
/// Formatting is not included. Rendering a type is the probe backend's job.
@NotNullByDefault
package com.tkisor.nekojs.probe2.ir.type;

import org.jetbrains.annotations.NotNullByDefault;
