package com.tkisor.nekojs.probe2.ir.type;

import java.util.List;
import java.util.Objects;

/// A union type: a value of any member, such as `A | B`.
///
/// Not a [JavaType]: a union has no JVM class to erase to. Members keep insertion order; duplicate
/// members are the caller's responsibility, matching the package contract that construction is
/// validated but modification is not.
public final class OrType implements Type {
    public final List<Type> members;

    /// @throws IllegalArgumentException if `members` holds fewer than two entries
    public OrType(List<Type> members) {
        Objects.requireNonNull(members, "members == null");
        if (members.size() < 2) {
            throw new IllegalArgumentException("union requires at least two members");
        }
        this.members = List.copyOf(members);
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof OrType other && members.equals(other.members);
    }

    @Override
    public int hashCode() {
        return Objects.hash(OrType.class, members);
    }

    @Override
    public String toString() {
        return "OrType" + members;
    }
}
