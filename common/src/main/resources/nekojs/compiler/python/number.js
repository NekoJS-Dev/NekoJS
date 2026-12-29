function __nekoNumber(value) {
  if (typeof value === "number" || typeof value === "boolean") return Number(value)
  throw new TypeError("expected a number")
}
