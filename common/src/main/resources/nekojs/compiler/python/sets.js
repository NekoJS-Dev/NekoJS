class __nekoSet extends Set {
  constructor(source = []) {
    super()
    this.members = new __nekoKeyTable()
    for (const item of source) this.add(item)
  }
  has(value) { return this.members.has(value) }
  add(value) {
    if (Object.isFrozen(this)) throw new AttributeError("frozenset has no attribute 'add'")
    if (this.members.has(value)) return this
    this.members.set(value, value)
    return super.add(value)
  }
  delete(value) {
    if (Object.isFrozen(this)) throw new AttributeError("frozenset has no attribute 'remove'")
    const key = this.members.get(value)
    return this.members.delete(value) && super.delete(key)
  }
  clear() {
    if (Object.isFrozen(this)) throw new AttributeError("frozenset has no attribute 'clear'")
    this.members.clear()
    super.clear()
  }
}
