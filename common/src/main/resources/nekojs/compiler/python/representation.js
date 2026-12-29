function __nekoQuoted(value) {
  const delimiter = value.includes("'") && !value.includes('"') ? '"' : "'"
  let result = delimiter
  for (const ch of value) {
    if (ch === delimiter || ch === "\\") result += "\\" + ch
    else if (ch === "\n") result += "\\n"
    else if (ch === "\t") result += "\\t"
    else if (ch === "\r") result += "\\r"
    else if (ch !== " " && /[\p{C}\p{Z}]/u.test(ch)) result += __nekoEscape(ch)
    else result += ch
  }
  return result + delimiter
}

function __nekoEscape(ch) {
  const n = ch.codePointAt(0)
  const width = n < 256 ? 2 : n < 65536 ? 4 : 8
  return (width === 2 ? "\\x" : width === 4 ? "\\u" : "\\U") + n.toString(16).padStart(width, "0")
}

function __nekoRepr(value, hint, seen = new Set()) {
  if (typeof value === "string") return __nekoQuoted(value)
  if (value == null) return "None"
  if (value === Symbol.for("nekojs.python.ellipsis")) return "Ellipsis"
  if (value === Symbol.for("nekojs.python.NotImplemented")) return "NotImplemented"
  if (typeof value === "boolean") return value ? "True" : "False"
  if (typeof value === "number") {
    if (Object.is(value, -0)) return "-0.0"
    if (!Number.isFinite(value)) return Number.isNaN(value) ? "nan" : value < 0 ? "-inf" : "inf"
    if (hint === true && Number.isInteger(value) && Math.abs(value) < 1e16) return value.toFixed(1)
    return String(value)
  }
  const array = Array.isArray(value)
  const tuple = __nekoIsTuple(value)
  if (seen.has(value)) return tuple ? "(...)" : array ? "[...]" : "{...}"
  seen.add(value)
  try {
    const repr = (item, i) => __nekoRepr(item, hint?.[i], seen)
    if (array) {
      const body = value.map(repr).join(", ")
      return tuple ? "(" + body + (value.length === 1 ? "," : "") + ")" : "[" + body + "]"
    }
    if (__nekoRecord(value)) {
      const fields = __nekoKeys(value).map(k => repr(k) + ": " + repr(value[__nekoSlot(value, k)]))
      return "{" + fields.join(", ") + "}"
    }
    if (value instanceof Set) {
      const name = Object.isFrozen(value) ? "frozenset" : "set"
      if (!value.size) return name + "()"
      const body = "{" + Array.from(value, repr).join(", ") + "}"
      return Object.isFrozen(value) ? name + "(" + body + ")" : body
    }
    if (typeof value.__repr__ === "function") return value.__repr__()
    return String(value)
  } finally { seen.delete(value) }
}
function __nekoPyStr(value, hint) {
  if (typeof value === "string") return value
  if (value instanceof Error) return value.message
  if (value != null && !__nekoRecord(value) && typeof value.__str__ === "function") return value.__str__()
  return __nekoRepr(value, hint)
}
