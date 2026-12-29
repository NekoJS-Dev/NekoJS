function __nekoAdd(left, right, floating = false) {
  const overload = __nekoBinary(left, right, "__add__", "__radd__");
  if (overload !== __nekoNotImplemented) return overload;
  if (Array.isArray(left) && Array.isArray(right)) {
    const tuple = __nekoIsTuple(left);
    if (tuple !== __nekoIsTuple(right)) throw new TypeError("cannot concatenate list and tuple");
    const result = left.concat(right);
    return tuple ? __nekoTuple(result) : result;
  }
  if (typeof left === "string" && typeof right === "string") return left + right;
  return __nekoArithmetic(left, right, "+", floating);
}
