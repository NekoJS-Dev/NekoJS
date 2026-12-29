function __nekoOrd(value) {
  if (typeof value !== "string" || value.length === 0 ||
      value.length !== (value.codePointAt(0) >= 0x10000 ? 2 : 1))
    throw new TypeError("ord() expected a character")
  return value.codePointAt(0)
}
function __nekoChr(value) {
  const point = __nekoPyIndex(value)
  if (point < 0 || point > 0x10ffff) throw new ValueError("character out of range")
  return String.fromCodePoint(point)
}
function __nekoStrip(value, chars, left, right) {
  if (chars != null && typeof chars !== "string") throw new TypeError("strip expects a string or None")
  const remove = chars == null ? ch => /[\p{White_Space}\x1c-\x1f]/u.test(ch) : ch => chars.includes(ch)
  const points = Array.from(value)
  let a = 0, b = points.length
  if (left) while (a < b && remove(points[a])) a++
  if (right) while (b > a && remove(points[b - 1])) b--
  return points.slice(a, b).join("")
}
function __nekoRemoveAffix(value, piece, suffix) {
  if (typeof piece !== "string") throw new TypeError("expected a string")
  if (!piece) return value
  if (suffix) return value.endsWith(piece) ? value.slice(0, -piece.length) : value
  return value.startsWith(piece) ? value.slice(piece.length) : value
}
