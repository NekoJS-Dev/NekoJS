// Only Python field names are interpreted here. The value formatter is
// shared with f-strings and format(value, spec).
function __nekoStrFormat(text, ...args) {
  const keywords = args.at(-1)?.[__nekoKw] ? args.pop()[__nekoKw] : null
  let automatic = 0, numbered = false
  function field(name) {
    const [root] = /^[^.[\]]*/u.exec(name)
    let value
    if (!root || /^\d+$/u.test(root)) {
      if (root ? automatic : numbered) throw new ValueError("mixed field numbering")
      if (root) numbered = true
      const index = root ? Number(root) : automatic++
      if (index >= args.length) throw new IndexError("replacement index out of range")
      value = args[index]
    } else {
      if (!keywords || !__nekoHas(keywords, root)) throw new KeyError(root)
      value = keywords[root]
    }
    const suffix = /(?:\.([^.[\]]+)|\[([^\]]+)\])/uy
    for (let i = root.length; i < name.length; i = suffix.lastIndex) {
      suffix.lastIndex = i
      const access = suffix.exec(name)
      if (!access) throw new ValueError("invalid field access")
      if (access[1]) value = __nekoAttr(value, access[1])
      else value = __nekoGetItem(value, /^\d+$/u.test(access[2]) ? Number(access[2]) : access[2])
    }
    return value
  }
  let i = 0
  function render(nesting) {
    if (nesting > 2) throw new ValueError("format nesting limit exceeded")
    let out = ""
    while (i < text.length) {
      const ch = text[i++]
      if (nesting && ch === "}") return out
      if ((ch === "{" || ch === "}") && text[i] === ch) { out += ch; ++i; continue }
      if (ch === "}") throw new ValueError("unmatched closing brace")
      if (ch !== "{") { out += ch; continue }
      const begin = i
      while (i < text.length && !":!}".includes(text[i])) i++
      const value = field(text.slice(begin, i))
      let conversion = null, spec = ""
      if (text[i] === "!") {
        conversion = text[++i]
        if (!"ars".includes(conversion)) throw new ValueError("unknown conversion")
        i++
      }
      const delim = text[i++]
      if (delim === ":") spec = render(nesting + 1)
      else if (delim !== "}") throw new ValueError("unclosed replacement field")
      out += __nekoFmt(value, spec, conversion)
    }
    if (nesting) throw new ValueError("unclosed format specification")
    return out
  }
  return render(0)
}
