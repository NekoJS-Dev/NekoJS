/// Language-independent type expressions used by declaration positions.
///
/// The root is [com.tkisor.nekojs.probe2.ir.type.Type]. [com.tkisor.nekojs.probe2.ir.type.JavaType]
/// is the subset that comes from Java reflection, which is exactly the set that erases to a JVM
/// `Class`; a `JavaType` can therefore be produced without a class loader only for types that
/// genuinely exist. Everything a plugin needs to name synthetically —
/// [com.tkisor.nekojs.probe2.ir.type.RawType], [com.tkisor.nekojs.probe2.ir.type.AndType],
/// [com.tkisor.nekojs.probe2.ir.type.OrType],
/// [com.tkisor.nekojs.probe2.ir.type.LiteralType] — sits outside that subset, so synthetic IR is
/// always constructible.
///
/// Formatting is not included. Rendering a type is the probe backend's job.
@NotNullByDefault
package com.tkisor.nekojs.probe2.ir.type;

import org.jetbrains.annotations.NotNullByDefault;
