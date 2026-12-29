function __nekoAffix(text, candidates, suffix, start = 0, end = null) {
  const items = Array.from(text)
  start = __nekoPyIndex(start)
  end = end === null ? items.length : __nekoPyIndex(end)
  const part = items.slice(start, end).join("")
  for (const candidate of __nekoIsTuple(candidates) ? candidates : [candidates]) {
    if (typeof candidate !== "string") throw new TypeError("expected a string or tuple of strings")
    if (start <= items.length && (suffix ? part.endsWith(candidate) : part.startsWith(candidate))) return true
  }
  return false
}
function __nekoJoin(separator, values) {
  const items = Array.from(__nekoIter(values))
  if (!items.every(item => typeof item === "string")) throw new TypeError("expected a sequence of strings")
  return items.join(separator)
}
