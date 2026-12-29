function __nekoMod(left, right, floating = false) {
  if (typeof left !== "string") return __nekoDivmod(left, right, floating)[1]
  const args = __nekoIsTuple(right) ? right : [right]
  let index = 0
  const result = left.replace(/%(?:%|([# +0-]*)(\d*)(?:\.(\d+))?([sradiufFgGeExXoc])|)/g,
    (match, flags, width, digits, kind) => {
      if (match === "%%") return "%"
      if (!kind) throw new ValueError("invalid percent format")
      if (index >= args.length) throw new TypeError("not enough arguments for format string")
      let value = args[index++]
      const text = "sra".includes(kind)
      const minus = flags.includes("-")
      const align = minus ? "<" : text ? ">" : ""
      const sign = text ? "" : flags.includes("+") ? "+" : flags.includes(" ") ? " " : ""
      const alternate = !text && flags.includes("#") ? "#" : ""
      const zero = !text && !minus && flags.includes("0") ? "0" : ""
      let precision = digits === undefined ? "" : "." + digits
      if (!text) {
        if (typeof value !== "bigint") value = __nekoNumber(value)
        if ("idu".includes(kind)) {
          kind = "d"
          if (typeof value !== "bigint") value = Math.trunc(value)
        }
        if ("doxX".includes(kind)) precision = ""
      }
      return __nekoFmt(value, align + sign + alternate + zero + width + precision + (text ? "s" : kind), text ? kind : null)
    })
  if (index !== args.length && !(__nekoRecord(right) && index === 0)) throw new TypeError("not all arguments converted during string formatting")
  return result
}
