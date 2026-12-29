// Preserve the first representative of an equal boolean/integer pair.
class __nekoSet extends Set {
  key(value) {
    if (typeof value === "function" && value[__nekoMethodInfo]) {
      for (const item of this) if (__nekoEqual(value, item)) return item
    }
    if (typeof value === "boolean" && super.has(Number(value))) return Number(value)
    if ((value === 0 || value === 1) && super.has(Boolean(value))) return Boolean(value)
    return value
  }
  has(value) { return super.has(this.key(value)) }
  add(value) {
    if (Object.isFrozen(this)) throw new AttributeError("frozenset has no attribute 'add'")
    return super.add(this.key(value))
  }
  delete(value) {
    if (Object.isFrozen(this)) throw new AttributeError("frozenset has no attribute 'remove'")
    return super.delete(this.key(value))
  }
}
