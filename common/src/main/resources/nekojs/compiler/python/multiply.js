// Sequence repetition is linear in the size of the result. In-place list
// repetition retains the original array so aliases observe the change.
function __nekoMul(a, b, update = false, floating = false) {
  const result = __nekoBinary(a, b, "__mul__", "__rmul__");
  if (result !== __nekoNotImplemented) return result;
  const left = Array.isArray(a) || typeof a === "string";
  if (!left && !Array.isArray(b) && typeof b !== "string") return __nekoArithmetic(a, b, "*", floating);
  const seq = left ? a : b;
  const copies = Math.max(0, __nekoPyIndex(left ? b : a));
  if (typeof seq === "string") return seq.repeat(copies);
  const size = seq.length;
  const tuple = __nekoIsTuple(seq);
  const out = update && left && !tuple ? seq : [];
  if (copies === 0 || size === 0) {
    out.length = 0;
    return tuple ? __nekoTuple(out) : out;
  }
  const total = copies * size;
  if (total > 0xffffffff) throw new OverflowError("sequence too large");
  for (let i = out.length; i < total; i++) out.push(seq[i % size]);
  return tuple ? __nekoTuple(out) : out;
}
