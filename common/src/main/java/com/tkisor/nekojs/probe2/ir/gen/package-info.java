/// The generation pass: Java reflection in, declarations out.
///
/// [com.tkisor.nekojs.probe2.ir.gen.IrGen] runs three stages per class and one at the end:
///
/// 1. enumerate and prune members, which decides what exists at all;
/// 2. map types, with one entry point per declaration position;
/// 3. run the registered [com.tkisor.nekojs.probe2.ir.transform.IrTransformer]s;
/// 4. sort and drop dangling properties across the whole result.
///
/// Stages 1 and 2 read reflection only, so nothing here depends on plugin order. This is the only
/// package that interprets annotations and Java generic contracts; [com.tkisor.nekojs.probe2.ir]
/// stays a plain data model.
@NotNullByDefault
package com.tkisor.nekojs.probe2.ir.gen;

import org.jetbrains.annotations.NotNullByDefault;
