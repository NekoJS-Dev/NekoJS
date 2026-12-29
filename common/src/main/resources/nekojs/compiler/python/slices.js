class __nekoSliceSpec {
  constructor(start, stop, step) {
    this.start = start
    this.stop = stop
    this.step = step
  }
  // Omitted reverse stops stay at -1, explicit -1 counts from the end.
  indices(length) {
    const step = this.step === null ? 1 : __nekoPyIndex(this.step)
    if (step === 0) throw new ValueError("slice step cannot be zero")
    const min = step > 0 ? 0 : -1, max = length + min
    function bound(index, fallback) {
      if (index === null) return fallback
      index = __nekoPyIndex(index)
      if (index < 0) index += length
      return Math.max(min, Math.min(max, index))
    }
    return __nekoTuple([bound(this.start, step > 0 ? min : max), bound(this.stop, step > 0 ? max : min), step])
  }
  change(items, replacement) {
    if (__nekoIsTuple(items)) throw new TypeError("tuples do not support slice assignment")
    const [start, stop, step] = this.indices(items.length)
    const count = Math.max(0, Math.ceil((stop - start) / step))
    if (step === 1) {
      const added = replacement?.length ?? 0
      const length = items.length
      if (added > count) items.length += added - count
      items.copyWithin(start + added, start + count, length)
      items.length = length + added - count
      for (let i = 0; i < added; ++i) items[start + i] = replacement[i]
    } else if (replacement) {
      if (replacement.length !== count) throw new ValueError("extended slice assignment size mismatch")
      for (let i = 0; i < count; ++i) items[start + i * step] = replacement[i]
    } else if (count) {
      const first = step < 0 ? start + (count - 1) * step : start
      let write = first, removed = 0
      for (let i = first; i < items.length; ++i) {
        if (removed < count && i === first + removed * Math.abs(step)) removed++
        else items[write++] = items[i]
      }
      items.length = write
    }
  }
}
function __nekoSlice(value, lo, hi, stride) {
  const key = new __nekoSliceSpec(lo, hi, stride)
  const get = __nekoSpecial(value, "__getitem__")
  if (get) return get(key)
  const string = typeof value === "string"
  const items = string ? Array.from(value) : value
  if (!Array.isArray(items) && !__nekoIsRange(value)) throw new TypeError("expected a sequence")
  const [start, stop, step] = key.indices(items.length)
  if (__nekoIsRange(value)) return __nekoRange(value.at(start), value.at(stop), value.step * step)
  const result = []
  for (let i = start; step > 0 ? i < stop : i > stop; i += step) result.push(items[i])
  return string ? result.join("") : __nekoIsTuple(value) ? __nekoTuple(result) : result
}
