function __nekoEqual(a, b, pairs = []) {
  const result = __nekoBinary(a, b, "__eq__", "__eq__");
  if (result !== __nekoNotImplemented) return __nekoTruthy(result);
  if (a === b) return true;
  if (typeof a === "function" && typeof b === "function") {
    const left = a[__nekoMethodInfo], right = b[__nekoMethodInfo];
    return !!left && !!right && left[0] === right[0] && left[1] === right[1];
  }
  if (__nekoNumeric(a) && __nekoNumeric(b)) return a == b;
  if (a instanceof Set && b instanceof Set) {
    if (a.size !== b.size) return false;
    for (const item of a) if (!b.has(item)) return false;
    return true;
  }
  if (__nekoIsRange(a) || __nekoIsRange(b))
    return __nekoIsRange(a) && __nekoIsRange(b) && a.length === b.length &&
        (!a.length || a.start === b.start && (a.length === 1 || a.step === b.step));
  const list = Array.isArray(a);
  if (list && __nekoIsTuple(a) !== __nekoIsTuple(b)) return false;
  if (list ? !Array.isArray(b) : !__nekoRecord(a) || !__nekoRecord(b)) return false;
  if (pairs.length >= 128 || pairs.some(([x, y]) => x === a && y === b))
    throw new RecursionError("recursive container comparison");
  pairs.push([a, b]);
  try {
    if (list) {
      if (a.length !== b.length) return false;
      for (let i = 0; i < a.length; i++) if (!__nekoEqual(a[i], b[i], pairs)) return false;
    } else {
      const keys = __nekoKeys(a);
      if (keys.length !== __nekoSize(b)) return false;
      for (const key of keys) {
        if (!__nekoHas(b, key)) return false;
        const x = Object.getOwnPropertyDescriptor(a, __nekoSlot(a, key));
        const y = Object.getOwnPropertyDescriptor(b, __nekoSlot(b, key));
        if (!y || !("value" in x) || !("value" in y) || !__nekoEqual(x.value, y.value, pairs)) return false;
      }
    }
    return true;
  } finally { pairs.pop(); }
}
