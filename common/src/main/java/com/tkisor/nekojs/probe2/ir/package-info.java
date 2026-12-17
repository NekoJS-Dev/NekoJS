/// Definition of the IR (intermediate representation) used by type declaration generation.
///
/// IR is a representation of Java code that selectively reflects how a class, method or field is
/// declared, so that typing generators can emit declarations for their own language — TypeScript,
/// Python, anything registered later — without having to reflect Java themselves.
///
/// For consumers, IR is designed to be:
///
/// - **Language independent.** Several probe backends share one IR. The IR supplies the common
/// infrastructure a backend would otherwise reimplement per language — comments, bean properties,
/// language-neutral type expressions — so adapting IR to a new language is rendering work rather
/// than re-deriving Java semantics.
/// - **Mutable by default.** Mutable parts are public non-final fields. Plugins edit declarations
/// in place by registering a [com.tkisor.nekojs.probe2.ir.transform.IrTransformer].
/// - **Mostly reflecting, but not tied to Java.** The structure mirrors how Java declares things,
/// yet a plugin can build IR by hand without reflecting anything: identity is a
/// [com.tkisor.nekojs.probe2.ir.CodePath], and the types that cannot be expressed by a loaded
/// class are covered by [com.tkisor.nekojs.probe2.ir.type.RawType],
/// [com.tkisor.nekojs.probe2.ir.type.AndType], [com.tkisor.nekojs.probe2.ir.type.OrType] and
/// [com.tkisor.nekojs.probe2.ir.type.LiteralType].
/// - **Minimally null-checked.** Constructors validate what identifies a node; mutations are not
///   validated, because plugins are trusted and the IR itself barely reads the data it carries.
///   NekoJS provides enough safety that a plugin mistake stops generation instead of corrupting
///   unrelated output.
///
/// ## Identity versus provenance
/// Every declaration carries two independent links. [com.tkisor.nekojs.probe2.ir.Code#parent] is
/// structural and says where the node sits — [com.tkisor.nekojs.probe2.ir.IrRoot] for a type. The
/// `source` field is provenance and says which Java member produced it, `null` when a plugin
/// created the node. They are separate fields because collapsing them would make a synthetic node
/// indistinguishable from the root.
///
/// ## Types
/// [com.tkisor.nekojs.probe2.ir.type.Type] is the open root used by declaration positions, and the
/// only type those positions name. It carries one operation,
/// [com.tkisor.nekojs.probe2.ir.type.Type#erasedClass()], which answers "which JVM class is this
/// once the arguments are gone" for the shapes that have one. Everything a plugin needs to name
/// without loading a class — raw text, unions, intersections, literals — is a node of its own whose
/// answer is `null`, so synthetic IR is constructible without weakening the nodes that do have a
/// class to report.
///
/// ## Names
/// [com.tkisor.nekojs.probe2.ir.MethodDecl#name] is the name the script surface sees: a `@Remap` or
/// `@RemapByPrefix` mapping is resolved during generation, so there is no second field to keep in
/// sync. A member that came from reflection still answers its Java name through `javaName()`, which
/// is also what keeps ordering deterministic when two members remap onto one name. A synthetic
/// member has no Java name, and `null` is the correct answer rather than a missing field.
///
/// A constructor has no name to state: [com.tkisor.nekojs.probe2.ir.ConstructorDecl] carries none,
/// because the name it is called by is its owner's and is already [com.tkisor.nekojs.probe2.ir.ClassDecl#path].
/// A backend derives it from the owner, applying the same nested-type convention it applies to the
/// type itself.
///
/// ## Collections
/// Declarations are collected into a [java.util.TreeMap] keyed by `CodePath` inside
/// [com.tkisor.nekojs.probe2.ir.IrRoot], so iteration order is defined once. Packages are a derived
/// view, not nodes.
///
/// ## Formatting
/// Formatting is not included. Rendering is the probe backends' job.
///
/// ## Direction
/// This package is under construction and will become `probe` once it fully replaces the previous
/// implementation. Until then the package name stays `probe2`, and plugins should treat the
/// contents as unstable.
@NotNullByDefault
package com.tkisor.nekojs.probe2.ir;

/*
for developer:

use `///` markdown doc comments for new or modified documentation

conventions:
- public, non-final field for mutable parts, e.g. `methods` and `fields` on a ClassDecl
- public final field for identity, e.g. `path` on ClassDecl, `source` on any member
- not null by default. Annotate the package with `org.jetbrains.annotations.NotNullByDefault`, and
  mark exceptions with `Nullable` or `UnknownNullability`. JSpecify is not used because it is too
  basic for this.
- validate construction, but not modification. Constructors ask only for the minimal identifying
  part. Plugins are trusted with everything after that.
- instance based. Avoid static fields: type generation usually runs once per lifecycle, so keeping
  state across runs only costs memory. "com.tkisor.nekojs.probe2.ProbePlugins" is the one exception,
  because NekoExtensionPoint itself only runs once per lifecycle.
- formatting not included. Rendering belongs to probe backends.

pipeline:
- IrGen turns Java classes obtained via reflection into IR
    - TypeAdapter maps types during IR construction; plugins register TypeAdapterOverride
    - the enumeration and pruning of members happens here, before any transformer, because it
      decides which members exist at all
- IrTransformer edits each generated declaration; plugins register IrTransformer
- declarations are collected into IrRoot, keyed by CodePath
- the collected structure is handed to each probe backend
*/

import org.jetbrains.annotations.NotNullByDefault;
