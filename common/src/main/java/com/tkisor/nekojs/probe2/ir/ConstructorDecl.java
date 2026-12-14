package com.tkisor.nekojs.probe2.ir;

import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Constructor;

/// A constructor declaration.
///
/// It carries everything [ExecutableDecl] states and nothing more: no name, no return type, no
/// receiver, no backend return-type override. Java gives a constructor none of those, and a field
/// that a shape can never use is an invitation to write nonsense into it.
///
/// # Why there is no name
/// A constructor is called by the name of the class that declares it, and that name is already
/// [ClassDecl#path] — the same identity a backend renders for the type. Storing a second copy is what
/// previously let `MethodDecl#name` hold `a.b.Item` for a member whose script-visible name was never
/// the binary name; a backend that emitted `new ${name}` produced `new a.b.Item(...)`. A backend
/// derives the name from [#parent], applying the same nested-type convention it applies to the type
/// itself, and diagnostics print `<init>` through [#targetName].
public class ConstructorDecl extends ExecutableDecl<Constructor<?>> {

    public ConstructorDecl(@Nullable Constructor<?> source) {
        super(source);
    }

    @Override
    public String targetName() {
        return "<init>";
    }
}
