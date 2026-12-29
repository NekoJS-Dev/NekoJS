function __nekoFixed(digits, precision, point) {
  const all = digits.padStart(precision + 1, "0")
  if (!precision) return all + (point ? "." : "")
  return all.slice(0, -precision) + "." + all.slice(-precision)
}

function __nekoScientific(abs, precision, general, alternate) {
  let power = Number(abs.toExponential().split("e")[1])
  const count = general ? Math.max(1, precision) : precision + 1
  let digits = String(__nekoDecimal(abs, count - 1 - power))
  if (digits.length > count) {
    ++power
    digits = digits.slice(0, count)
  }
  const exponent = !general || power < -4 || power >= count
  const places = count - 1 - (exponent ? 0 : power)
  let text = __nekoFixed(digits, places, alternate)
  if (general && !alternate && text.includes(".")) text = text.replace(/0+$/, "").replace(/\.$/, "")
  if (!exponent) return text
  return text + (power < 0 ? "e-" : "e+") + String(Math.abs(power)).padStart(2, "0")
}

function __nekoGrouped(text, separator, width, group) {
  const match = /^\d+/.exec(text)
  if (!match) return text
  const rest = text.slice(match[0].length)
  const available = width - rest.length
  const size = available > 0 ? available - Math.floor((available - 1) / (group + 1)) : 0
  const digits = match[0].padStart(size, "0")
  const parts = []
  for (let end = digits.length; end > 0; end -= group) parts.push(digits.slice(Math.max(0, end - group), end))
  return parts.reverse().join(separator) + rest
}

function __nekoFmt(value, spec, conversion, hint) {
  if (conversion) {
    value = conversion === "s" ? __nekoPyStr(value, hint) : __nekoRepr(value, hint)
    if (conversion === "a") value = value.replace(/[^\x00-\x7f]/gu, __nekoEscape)
  }
  if (!spec) return __nekoPyStr(value, hint)
  const fields = /^(?:(.)?([<>=^]))?([+ -]?)(#?)(0?)(\d*)([,_]?)(?:\.(\d+))?([bcdeEfFgGosxX%]?)$/u.exec(spec)
  if (!fields) throw new ValueError("unsupported format specifier")
  const [, pad, alignment, sign, alternate, zero, size, separator, digits, kind] = fields
  const width = Number(size), precision = digits === undefined ? undefined : Number(digits)
  if (width > 1000000 || precision > 1000000) throw new ValueError("format field too large")
  const numeric = __nekoNumeric(value)
  const fill = pad ?? (zero ? "0" : " ")
  const align = alignment ?? (!numeric ? "<" : zero ? "=" : ">")
  let prefix = "", out
  if (!numeric) {
    if (kind && kind !== "s" || sign || alternate || separator || alignment === "=")
      throw new ValueError("invalid string format specifier")
    out = __nekoPyStr(value)
    if (precision !== undefined) out = Array.from(out).slice(0, precision).join("")
  } else {
    const number = Number(value)
    const abs = Math.abs(number) * (kind === "%" ? 100 : 1)
    prefix = number < 0 || Object.is(number, -0) ? "-" : sign === "-" ? "" : sign
    let group = 3
    if (kind && "boxXd".includes(kind)) {
      if (!__nekoInteger(value) || precision !== undefined) throw new ValueError("invalid integer format")
      const base = kind === "b" ? 2 : kind === "o" ? 8 : kind === "d" ? 10 : 16
      if (alternate && base !== 10) prefix += "0" + kind
      if (base !== 10) {
        if (separator === ",") throw new ValueError("invalid grouping option")
        group = 4
      }
      out = __nekoAbs(value).toString(base)
    } else if (kind === "c") {
      if (!Number.isInteger(number) || number < 0 || number > 0x10ffff) throw new ValueError("invalid character")
      out = String.fromCodePoint(number)
    } else if (kind === "s" || precision > 1000) throw new ValueError("invalid numeric format specifier")
    else if (!kind && typeof value === "bigint") out = String(__nekoAbs(value))
    else if (!Number.isFinite(abs)) out = Number.isNaN(abs) ? "nan" : "inf"
    else if (kind === "f" || kind === "F" || kind === "%") {
      const places = precision ?? 6
      out = __nekoFixed(String(__nekoDecimal(abs, places)), places, alternate)
    } else if (kind || precision !== undefined) {
      out = __nekoScientific(abs, precision ?? 6, kind.toLowerCase() !== "e", alternate)
    } else out = String(abs)
    if (kind === "%") out += "%"
    if (kind && "XEFG".includes(kind)) out = out.toUpperCase()
    if (separator) out = __nekoGrouped(out, separator, fill === "0" && align === "=" ? width - prefix.length : 0, group)
  }
  const needed = width - prefix.length - Array.from(out).length
  if (needed < 1) return prefix + out
  if (align === "=") return prefix + fill.repeat(needed) + out
  const left = align === "<" ? 0 : align === "^" ? Math.floor(needed / 2) : needed
  return fill.repeat(left) + prefix + out + fill.repeat(needed - left)
}
