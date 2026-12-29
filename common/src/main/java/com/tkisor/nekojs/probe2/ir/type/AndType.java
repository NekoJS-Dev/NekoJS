package com.tkisor.nekojs.probe2.ir.type;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/// An intersection type: a value that satisfies every member, such as `A & B`.
public final class AndType implements Type {
    public final List<Type> members;

    /// @throws IllegalArgumentException if `members` is empty
    public AndType(List<Type> members) {
        Objects.requireNonNull(members, "members == null");
        if (members.isEmpty()) {
            throw new IllegalArgumentException("intersection requires at least one member");
        }
        this.members = List.copyOf(members);
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof AndType other && members.equals(other.members);
    }

    @Override
    public void forEachChild(Consumer<? super Type> sink) {
        members.forEach(sink);
    }

    @Override
    public int hashCode() {
        return Objects.hash(AndType.class, members);
    }

    @Override
    public String toString() {
        return "AndType" + members;
    }
}
