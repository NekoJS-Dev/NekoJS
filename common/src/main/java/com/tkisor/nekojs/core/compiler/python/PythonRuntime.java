package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.core.compiler.js.JsCode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Set;

/// File-local helper catalog. Dependencies are requested transitively and printed only once,
/// in a deterministic order, before the first user statement.
final class PythonRuntime {
    private static String source(String unit) {
        String path = "/nekojs/compiler/python/" + unit + ".js";
        try (var input = PythonRuntime.class.getResourceAsStream(path)) {
            if (input == null) throw new IllegalStateException("Missing Python runtime unit " + path);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException error) {
            throw new IllegalStateException("Cannot read Python runtime unit " + path, error);
        }
    }

    static final Set<String> BUILTIN_EXCEPTIONS = Set.of(
            "Exception", "ValueError", "TypeError", "KeyError", "IndexError", "RuntimeError",
            "AttributeError", "NameError", "UnboundLocalError", "ZeroDivisionError", "ArithmeticError", "LookupError",
            "AssertionError", "OverflowError", "NotImplementedError", "StopIteration", "ImportError",
            "OSError", "EOFError", "MemoryError", "RecursionError");


    private static final String TRUTHY_HELPER =
            "const __nekoTruthy = function (__v) {"
            + " if (Array.isArray(__v) || __nekoIsRange(__v)) return __v.length > 0;"
            + " if (__v instanceof Map || __v instanceof Set) return __v.size > 0;"
            + " if (__nekoRecord(__v)) return __nekoSize(__v) > 0;"
            + " return Boolean(__v); };";


    /// Sequence repetition is linear in the size of the result. In-place list
    /// repetition retains the original array so aliases observe the change.
    private static final String MUL_HELPER = """
            function __nekoMul(a, b, update = false) {
              const left = Array.isArray(a) || typeof a === "string";
              if (!left && !Array.isArray(b) && typeof b !== "string") return __nekoNumber(a) * __nekoNumber(b);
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
            """;

    private static final String ADD_HELPER = """
            function __nekoAdd(left, right) {
              if (Array.isArray(left) && Array.isArray(right)) {
                const tuple = __nekoIsTuple(left);
                if (tuple !== __nekoIsTuple(right)) throw new TypeError("cannot concatenate list and tuple");
                const result = left.concat(right);
                return tuple ? __nekoTuple(result) : result;
              }
              if (typeof left === "string" && typeof right === "string") return left + right;
              return __nekoNumber(left) + __nekoNumber(right);
            }
            """;

    /// Python's `str.replace(old, new[, count])` treats both strings literally, including
    /// `$` patterns in the replacement. An empty search string matches between characters
    /// and at both ends. A negative count replaces all matches, zero replaces none,
    /// and a positive count limits replacements from the left.
    private static final String REPLACE_HELPER =
            "const __nekoPyStrReplace = function (__s, __old, __rep, __count) {"
            + " if (__count === 0) return __s;"
            + " if (__old === '') {"
            + "   var __cp = Array.from(__s);"
            + "   var __ins = __cp.length + 1;"
            + "   var __k = (__count < 0 || __count >= __ins) ? __ins : Math.trunc(__count);"
            + "   if (__k <= 0) return __s;"
            + "   if (__cp.length === 0) return __rep;"
            + "   if (__k >= __ins) return __rep + __cp.join(__rep) + __rep;"
            + "   return __rep + __cp.slice(0, __k).join(__rep) + __cp.slice(__k).join('');"
            + " }"
            + " var __parts = __s.split(__old);"
            + " var __nsep = __parts.length - 1;"
            + " if (__count < 0 || __count >= __nsep) return __parts.join(__rep);"
            + " var __k2 = Math.trunc(__count);"
            + " if (__k2 <= 0) return __s;"
            + " return __parts.slice(0, __k2 + 1).join(__rep) + __old + __parts.slice(__k2 + 1).join(__old);"
            + "};";

    private static final String STR_COUNT_HELPER =
            "const __nekoPyStrCount = function (__s, __sub, __start, __end) {"
            + " if (Array.isArray(__s)) return __s.reduce((n, item) => n + Number(__nekoEqual(item, __sub)), 0);"
            + " var __cp = Array.from(__s);"
            + " var __n = __cp.length;"
            + " var __lo = (__start === null || __start === undefined) ? 0 : Math.trunc(__start);"
            + " var __hi = (__end === null || __end === undefined) ? __n : Math.trunc(__end);"
            + " if (__lo < 0) { __lo += __n; if (__lo < 0) __lo = 0; }"
            + " if (__hi < 0) { __hi += __n; if (__hi < 0) __hi = 0; }"
            + " if (__hi > __n) __hi = __n;"
            + " if (__lo > __hi) return 0;"
            + " if (__sub === '') return (__hi - __lo) + 1;"
            + " var __slice = __cp.slice(__lo, __hi).join('');"
            + " var __count = 0, __idx = 0, __subLen = __sub.length;"
            + " while (true) {"
            + "   var __i = __slice.indexOf(__sub, __idx);"
            + "   if (__i < 0) break;"
            + "   __count++;"
            + "   __idx = __i + __subLen;"
            + " }"
            + " return __count;"
            + "};";

    private static final String ZFILL_HELPER =
            "const __nekoPyZfill = function (__s, __w) {"
            + " __s = String(__s);"
            + " __w = Math.trunc(__w);"
            + " var __len = Array.from(__s).length;"
            + " if (__len >= __w) return __s;"
            + " var __sign = (__s.charAt(0) === '-' || __s.charAt(0) === '+') ? __s.charAt(0) : '';"
            + " var __digits = (__sign === '') ? __s : __s.substring(1);"
            + " return __sign + \"0\".repeat(__w - __len) + __digits;"
            + "};";

    private static final String IN_HELPER = """
            const __nekoIn = function (item, values) {
              if (values instanceof Map || values instanceof Set) return values.has(item);
              if (Array.isArray(values)) return values.some(x => __nekoEqual(x, item));
              if (typeof values === "string") {
                if (typeof item !== "string") throw new TypeError("string membership requires a string");
                return values.includes(item);
              }
              if (__nekoRecord(values)) return __nekoHas(values, item);
              if (values != null && typeof values[Symbol.iterator] === "function") {
                const iterator = values[Symbol.iterator]();
                // Returning from a for-of loop would close a partially consumed generator.
                for (;;) {
                  const entry = iterator.next();
                  if (entry.done) return false;
                  if (__nekoEqual(entry.value, item)) return true;
                }
              }
              throw new TypeError("expected an iterable");
            };
            """;

    private static final String SEQUENCE_HELPER = """
            const __nekoTupleBrand = Symbol.for("nekojs.python.tuple.v1");
            function __nekoTuple(items) {
              Object.defineProperty(items, __nekoTupleBrand, {value:true});
              return Object.freeze(items);
            }
            function __nekoIsTuple(value) { return Array.isArray(value) && value[__nekoTupleBrand] === true; }
            function __nekoSequenceSlice(value, start, end) {
              const result = [];
              for (let i = start; i < end; ++i) result.push(value.at(i));
              return result;
            }
            const __nekoRangeBrand = Symbol.for("nekojs.python.range.v1");
            function __nekoIsRange(value) {
              if (value == null || typeof value !== "object") return false;
              const prototype = Object.getPrototypeOf(value);
              return prototype != null && Object.hasOwn(prototype, __nekoRangeBrand);
            }
            """;

    private static final String INDEX_HELPER = """
            function __nekoPyIndex(value) {
              if (typeof value === "boolean") return Number(value);
              if (!Number.isInteger(value)) throw new TypeError("expected an integer");
              return value;
            }
            """;

    private static final String RANGE_HELPER = """
            class __nekoProgression {
              constructor(start, stop, step, length) {
                this.start = start;
                this.stop = stop;
                this.step = step;
                this.length = length;
                Object.freeze(this);
              }
              at(index) { return this.start + index * this.step; }
              *[Symbol.iterator]() {
                for (let i = 0; i < this.length; i++) yield this.at(i);
              }
              toString() {
                return "range(" + this.start + ", " + this.stop + (this.step === 1 ? "" : ", " + this.step) + ")";
              }
            }
            Object.defineProperty(__nekoProgression.prototype, __nekoRangeBrand, {value:true});
            function __nekoRange(...args) {
              if (args.length < 1 || args.length > 3) throw new TypeError("range expects 1 to 3 arguments");
              if (args.length === 1) args.unshift(0);
              const [start, stop, step = 1] = args.map(__nekoPyIndex);
              if (step === 0) throw new ValueError("range() arg 3 must not be zero");
              const length = Math.max(0, Math.ceil((stop - start) / step));
              if (!Number.isSafeInteger(length)) throw new OverflowError("range length exceeds the safe range");
              return new __nekoProgression(start, stop, step, length);
            }
            """;

    /// An omitted reverse stop stays at -1, while an explicit -1 counts from the end.
    private static final String SLICE_HELPER = """
            function __nekoSlice(value, lo, hi, step) {
              step = step === null ? 1 : __nekoPyIndex(step);
              if (step === 0) throw new ValueError("slice step cannot be zero");
              const string = typeof value === "string";
              const items = string ? Array.from(value) : value;
              const min = step > 0 ? 0 : -1, max = items.length + min;
              function bound(index, fallback) {
                if (index === null) return fallback;
                index = __nekoPyIndex(index);
                if (index < 0) index += items.length;
                return Math.max(min, Math.min(max, index));
              }
              const start = bound(lo, step > 0 ? min : max);
              const stop = bound(hi, step > 0 ? max : min);
              if (__nekoIsRange(value)) return __nekoRange(value.at(start), value.at(stop), value.step * step);
              const result = [];
              for (let i = start; step > 0 ? i < stop : i > stop; i += step) result.push(items[i]);
              return string ? result.join("") : __nekoIsTuple(value) ? __nekoTuple(result) : result;
            }
            """;

    /// Short-circuit without closing an iterator that the caller can still consume.
    private static final String QUANTIFY_HELPER = """
            function __nekoQuantify(values, match) {
              const iterator = __nekoIter(values)[Symbol.iterator]();
              for (let item = iterator.next(); !item.done; item = iterator.next()) {
                if (__nekoTruthy(item.value) === match) return match;
              }
              return !match;
            }
            """;

    private static final String LEN_HELPER =
            "const __nekoLen = function (__v) {"
            + " if (typeof __v === 'string') return Array.from(__v).length;"
            + " if (__v instanceof Map || __v instanceof Set) return __v.size;"
            + " if (__nekoRecord(__v)) return __nekoSize(__v);"
            + " if (__v != null && typeof __v.length === 'number') return __v.length;"
            + " throw new TypeError('object has no len()'); };";

    private static final String EQUAL = """
            function __nekoEqual(a, b, pairs = []) {
              if (a === b) return true;
              if (typeof a === "function" && typeof b === "function") {
                const left = a[__nekoMethodInfo], right = b[__nekoMethodInfo];
                return !!left && !!right && left[0] === right[0] && left[1] === right[1];
              }
              if ((typeof a === "number" || typeof a === "boolean") &&
                  (typeof b === "number" || typeof b === "boolean")) return Number(a) === Number(b);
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
            """;

    private static final String ITEM = """
            function __nekoGetItem(value, key) {
              const range = __nekoIsRange(value);
              if (typeof value === "string" || Array.isArray(value) || range) {
                const items = typeof value === "string" ? Array.from(value) : value;
                key = __nekoPyIndex(key);
                if (key < 0) key += items.length;
                if (key < 0 || key >= items.length) throw new IndexError("index out of range");
                return range ? items.at(key) : items[key];
              }
              if (__nekoRecord(value)) {
                if (!__nekoHas(value, key)) throw new KeyError(String(key));
                return value[__nekoSlot(value, key)];
              }
              return value[key];
            }
            """;

    private static final String UNION = """
            function __nekoUnion(left, right, update = false) {
              if (left instanceof Set && right instanceof Set) {
                const result = update && !Object.isFrozen(left) ? left : new __nekoSet(left);
                for (const item of right) result.add(item);
                return Object.isFrozen(left) ? Object.freeze(result) : result;
              }
              if (__nekoRecord(left) && __nekoRecord(right)) {
                const result = update ? left : __nekoEmptyDict();
                if (!update) __nekoMerge(result, left);
                __nekoMerge(result, right);
                return result;
              }
              return __nekoBits(left, right, "|");
            }
            """;

    enum Helper {
        RECORD(source("records")),
        SEQUENCE(SEQUENCE_HELPER),
        EXC(source("errors")),
        HANDLERS(source("handlers"), EXC, SEQUENCE),
        ATTRIBUTES(source("attributes"), EXC),
        INDEX(INDEX_HELPER),
        EQUAL(PythonRuntime.EQUAL, RECORD, EXC, SEQUENCE),
        NUMBER(source("number"), EXC),
        SET(source("sets"), EQUAL),
        PATTERN("""
                const __nekoMissing = Symbol("missing pattern attribute");
                function __nekoPatternAttr(target, key) {
                  if (key === null) return target;
                  try {
                    return key in Object(target) ? target[key] : __nekoMissing;
                  } catch (error) {
                    if (__nekoExcIs(error, AttributeError)) return __nekoMissing;
                    throw error;
                  }
                }
                function __nekoRest(value, excluded) {
                  const rest = __nekoEmptyDict();
                  for (const key of __nekoKeys(value)) {
                    if (!excluded.some(x => __nekoKey(x) === __nekoKey(key)))
                      __nekoPut(rest, key, value[__nekoSlot(value, key)]);
                  }
                  return rest;
                }
                """, RECORD, EXC),
        ITEM(PythonRuntime.ITEM, RECORD, EXC, INDEX, SEQUENCE),
        DELETE("""
                function __nekoDeleteItem(value, key) {
                  if (Array.isArray(value)) {
                    if (__nekoIsTuple(value)) throw new TypeError("tuples do not support deletion");
                    key = __nekoPyIndex(key);
                    if (key < 0) key += value.length;
                    if (key < 0 || key >= value.length) throw new IndexError("index out of range");
                    value.splice(key, 1);
                  } else {
                    if (!__nekoRecord(value)) throw new TypeError("expected a list or dictionary");
                    if (!__nekoHas(value, key)) throw new KeyError(String(key));
                    __nekoRemove(value, key);
                  }
                }
                """, RECORD, EXC, INDEX, SEQUENCE),
        BITS("""
                function __nekoBits(left, right, op, update = false) {
                  if (left instanceof Set || right instanceof Set) {
                    if (!(left instanceof Set && right instanceof Set) || !["&", "^", "-"].includes(op))
                      throw new TypeError("unsupported set operation");
                    const result = new __nekoSet();
                    for (const x of left) if (right.has(x) === (op === "&")) result.add(x);
                    if (op === "^") for (const x of right) if (!left.has(x)) result.add(x);
                    if (Object.isFrozen(left)) return Object.freeze(result);
                    if (!update) return result;
                    left.clear();
                    for (const x of result) left.add(x);
                    return left;
                  }
                  if (op === "-") return __nekoNumber(left) - __nekoNumber(right);
                  const booleans = typeof left === "boolean" && typeof right === "boolean";
                  if (typeof left === "boolean") left = Number(left);
                  if (typeof right === "boolean") right = Number(right);
                  if (!Number.isSafeInteger(left) || !Number.isSafeInteger(right))
                    throw new TypeError("expected safe integers for " + op);
                  if ((op === "<<" || op === ">>") && right < 0) throw new ValueError("negative shift count");
                  if (op === "<<" && right >= 53 && left !== 0) throw new OverflowError("shift exceeds the safe range");
                  const a = BigInt(left), b = BigInt(right);
                  let result;
                  switch (op) {
                    case "|": result = a | b; break;
                    case "^": result = a ^ b; break;
                    case "&": result = a & b; break;
                    case "<<": result = left === 0 ? 0n : a << b; break;
                    case ">>": result = a >> b; break;
                  }
                  const number = Number(result);
                  if (!Number.isSafeInteger(number)) throw new OverflowError("integer exceeds the safe range");
                  return booleans && op !== "<<" && op !== ">>" ? Boolean(number) : number;
                }
                """, NUMBER, SET),
        TRUTHY(TRUTHY_HELPER, RECORD, SEQUENCE),
        PY_STR(source("representation"), RECORD, SEQUENCE),
        PRINT("""
                function __nekoPrint(args, options, hints) {
                  const separator = options.sep ?? " ";
                  if (typeof separator !== "string") throw new TypeError("sep must be a string or None");
                  if (options.end != null && typeof options.end !== "string") throw new TypeError("end must be a string or None");
                  console.log(args.map((value, i) => __nekoPyStr(value, hints?.[i])).join(separator));
                  return null;
                }
                """, PY_STR, EXC),
        DIV(source("arithmetic"), NUMBER, SEQUENCE),
        DECIMAL(source("decimal"), EXC, INDEX, DIV),
        FMT(source("format"), PY_STR, DECIMAL),
        MOD(source("percent"), FMT),
        MUL(MUL_HELPER, INDEX, NUMBER, SEQUENCE),
        ADD(ADD_HELPER, NUMBER, SEQUENCE),
        REPLACE(REPLACE_HELPER),
        STR_COUNT(STR_COUNT_HELPER, EQUAL),
        ZFILL(ZFILL_HELPER),
        IN(IN_HELPER, EQUAL),
        VIEWS(source("views"), RECORD, SEQUENCE, EXC),
        ITER(source("iteration"), VIEWS),
        GENERATOR(source("generators"), ITER, HANDLERS),
        STRINGS(source("stringtests"), ITER, INDEX),
        ORDER(source("ordering"), EQUAL),
        LEN(LEN_HELPER, RECORD, EXC),
        RANGE(RANGE_HELPER, EXC, INDEX, SEQUENCE),
        SLICE(SLICE_HELPER, RANGE),
        QUANTIFY(QUANTIFY_HELPER, ITER, TRUTHY),
        TYPES(source("types"), RECORD, EXC, SEQUENCE),
        FIND("""
                function __nekoFind(value, needle, last) {
                  if (Array.isArray(value)) return value.findIndex(x => __nekoEqual(x, needle));
                  const index = last ? value.lastIndexOf(needle) : value.indexOf(needle);
                  return index < 0 ? index : Array.from(value.slice(0, index)).length;
                }
                """, EQUAL),
        METHOD(source("methods"), EXC, SEQUENCE, RECORD),
        INT("""
                function __nekoInt(value, base) {
                  if (typeof value !== "string") {
                    if (base !== undefined || typeof value !== "number" && typeof value !== "boolean")
                      throw new TypeError("int() expects a number or a string");
                    const integer = Math.trunc(value);
                    if (Number.isNaN(integer)) throw new ValueError("cannot convert NaN to integer");
                    if (!Number.isSafeInteger(integer)) throw new OverflowError("integer exceeds the safe range");
                    return integer;
                  }
                  base = base === undefined ? 10 : __nekoPyIndex(base);
                  if (base !== 0 && (base < 2 || base > 36)) throw new ValueError("invalid base for int()");
                  let text = value.trim().toLowerCase();
                  const negative = text.startsWith("-");
                  if (negative || text.startsWith("+")) text = text.slice(1);
                  const prefix = text.startsWith("0x") ? 16 : text.startsWith("0b") ? 2 : text.startsWith("0o") ? 8 : 0;
                  if (prefix && (base === 0 || base === prefix)) {
                    base = prefix;
                    text = text.slice(text[2] === "_" ? 3 : 2);
                  }
                  if (base === 0 && text.startsWith("0") && /[^0_]/.test(text))
                    throw new ValueError("leading zeros in int() with base 0");
                  if (base === 0) base = 10;
                  let result = 0, separated = true;
                  for (const c of text) {
                    if (c === "_" && !separated) { separated = true; continue; }
                    const digit = "0123456789abcdefghijklmnopqrstuvwxyz".indexOf(c);
                    if (digit < 0 || digit >= base) throw new ValueError("invalid literal for int()");
                    result = result * base + digit;
                    if (!Number.isSafeInteger(result)) throw new OverflowError("integer exceeds the safe range");
                    separated = false;
                  }
                  if (separated) throw new ValueError("invalid literal for int()");
                  return negative && result !== 0 ? -result : result;
                }
                """, INDEX, EXC),
        SUM("""
                function __nekoSum(iterable, start = 0) {
                  for (const item of __nekoIter(iterable)) start = __nekoAdd(start, item);
                  return start;
                }
                """, ADD, ITER),
        IADD("""
                function __nekoIAdd(left, right) {
                  if (!Array.isArray(left) || __nekoIsTuple(left)) return __nekoAdd(left, right);
                  if (left === right) {
                    for (let i = 0, n = left.length; i < n; i++) left.push(left[i]);
                  } else {
                    for (const item of __nekoIter(right)) left.push(item);
                  }
                  return left;
                }
                """, ADD, ITER),
        STORE("""
                function __nekoSetItem(obj, key, value) {
                  if (Array.isArray(obj)) {
                    if (__nekoIsTuple(obj)) throw new TypeError("tuples do not support item assignment");
                    key = __nekoPyIndex(key);
                    if (key < 0) key += obj.length;
                    if (key < 0 || key >= obj.length) throw new IndexError("list assignment index out of range");
                  } else if (typeof obj === "string") {
                    throw new TypeError("strings do not support item assignment");
                  } else if (__nekoRecord(obj)) {
                    __nekoPut(obj, key, value);
                    return;
                  }
                  obj[key] = value;
                }
                """, RECORD, EXC, INDEX, SEQUENCE),
        UNPACK("""
                function __nekoUnpack(value, count, star = -1) {
                  const items = [];
                  const iterator = __nekoIter(value)[Symbol.iterator]();
                  if (star >= 0) {
                    for (let next = iterator.next(); !next.done; next = iterator.next()) items.push(next.value);
                    if (items.length < count - 1) throw new ValueError("not enough values to unpack");
                    const end = items.length - (count - star - 1);
                    return [...items.slice(0, star), items.slice(star, end), ...items.slice(end)];
                  }
                  while (items.length < count) {
                    const next = iterator.next();
                    if (next.done) throw new ValueError("not enough values to unpack");
                    items.push(next.value);
                  }
                  if (!iterator.next().done) throw new ValueError("too many values to unpack");
                  return items;
                }
                """, ITER, EXC),
        DICT(source("mappings"), UNPACK),
        UNION(PythonRuntime.UNION, DICT, BITS, SET),
        CALLS(source("calls"), RECORD, EXC, SEQUENCE),
        CLASSES(source("classes"), CALLS),
        NEXT("""
                function __nekoNext(iterator, ...defaults) {
                  const item = iterator.next();
                  if (!item.done) return item.value;
                  if (defaults.length !== 0) return defaults[0];
                  throw new StopIteration(item.value);
                }
                """, EXC),
        SORT("""
                function __nekoSorted(iterable, options = {}) {
                  const key = options.key;
                  const sign = __nekoTruthy(options.reverse) ? -1 : 1;
                  const values = Array.from(__nekoIter(iterable));
                  const items = values.map(value => [key == null ? value : key(value), value]);
                  items.sort(([a], [b]) => sign * __nekoCompare(a, b));
                  return items.map(item => item[1]);
                }
                """, ITER, TRUTHY, ORDER),
        EXTREME("""
                function __nekoExtreme(args, largest, options) {
                  if (!args.length) throw new TypeError("expected at least one argument");
                  if (args.length > 1 && "default" in options) throw new TypeError("default requires one iterable");
                  const key = options.key;
                  const values = args.length === 1 ? args[0] : args;
                  let present = false, best, former;
                  for (const value of __nekoIter(values)) {
                    const current = key == null ? value : key(value);
                    if (!present || (largest ? __nekoLess(former, current) : __nekoLess(current, former))) {
                      present = true;
                      best = value;
                      former = current;
                    }
                  }
                  if (!present && "default" in options) return options.default;
                  if (!present) throw new ValueError("empty sequence");
                  return best;
                }
                const __nekoMax = (...values) => __nekoExtreme(values, true, {});
                const __nekoMin = (...values) => __nekoExtreme(values, false, {});
                """, ITER, EXC, ORDER),
        ENUMERATE("""
                function __nekoEnumerate(iterable, start = 0) {
                  const iterator = __nekoIter(iterable)[Symbol.iterator]();
                  let index = __nekoPyIndex(start);
                  return (function* () {
                    while (true) {
                      const next = iterator.next();
                      if (next.done) return;
                      yield __nekoTuple([index++, next.value]);
                    }
                  })();
                }
                """, ITER, EXC, INDEX),
        MAP("""
                function __nekoMap(fn, ...sources) {
                  const iterators = sources.map(value => __nekoIter(value)[Symbol.iterator]());
                  if (!iterators.length) throw new TypeError("map requires an iterable");
                  return new __nekoIterator(() => {
                    const args = [];
                    for (const iterator of iterators) {
                      const step = iterator.next();
                      if (step.done) return {done:true};
                      args.push(step.value);
                    }
                    return {done:false, value:fn(...args)};
                  });
                }
                """, ITER),
        FILTER("""
                function __nekoFilter(fn, source) {
                  const iterator = __nekoIter(source)[Symbol.iterator]();
                  return new __nekoIterator(() => {
                    for (;;) {
                      const step = iterator.next();
                      if (step.done || __nekoTruthy(fn === null ? step.value : fn(step.value))) return step;
                    }
                  });
                }
                """, ITER, TRUTHY),
        ZIP("""
                function __nekoZip(...values) {
                  const iterators = values.map(value => __nekoIter(value)[Symbol.iterator]());
                  return (function* () {
                    while (iterators.length) {
                      const row = [];
                      for (const iterator of iterators) {
                        const step = iterator.next();
                        if (step.done) return;
                        row.push(step.value);
                      }
                      yield __nekoTuple(row);
                    }
                  })();
                }
                """, ITER);

        final JsCode.Synthetic code;
        final Helper[] dependencies;

        Helper(String source, Helper... dependencies) {
            this.code = new JsCode.Synthetic(source.endsWith("\n") ? source : source + "\n");
            this.dependencies = dependencies;
        }
    }

    enum Operation {
        TRUTHY("__nekoTruthy", Helper.TRUTHY),
        ITER("__nekoIter", Helper.ITER),
        DELETE("__nekoDeleteItem", Helper.DELETE),
        UNION("__nekoUnion", Helper.UNION),
        BITS("__nekoBits", Helper.BITS),
        DIV("__nekoDiv", Helper.DIV),
        FLOOR_DIV("__nekoFloorDiv", Helper.DIV),
        POWER("__nekoPower", Helper.DIV),
        DIVMOD("__nekoDivmod", Helper.DIV),
        FLOAT("__nekoFloat", Helper.DIV),
        REPR("__nekoRepr", Helper.PY_STR),
        MOD("__nekoMod", Helper.MOD),
        MUL("__nekoMul", Helper.MUL),
        IADD("__nekoIAdd", Helper.IADD),
        SUM("__nekoSum", Helper.SUM),
        INT("__nekoInt", Helper.INT),
        ADD("__nekoAdd", Helper.ADD),
        EQUAL("__nekoEqual", Helper.EQUAL),
        IN("__nekoIn", Helper.IN),
        SLICE("__nekoSlice", Helper.SLICE),
        ITEM("__nekoGetItem", Helper.ITEM),
        DICT("__nekoDict", Helper.DICT),
        RANGE("__nekoRange", Helper.RANGE),
        LEN("__nekoLen", Helper.LEN),
        EXTREME("__nekoExtreme", Helper.EXTREME),
        MIN("__nekoMin", Helper.EXTREME),
        MAX("__nekoMax", Helper.EXTREME),
        PY_STR("__nekoPyStr", Helper.PY_STR),
        QUANTIFY("__nekoQuantify", Helper.QUANTIFY),
        ROUND("__nekoRound", Helper.DECIMAL),
        ZIP("__nekoZip", Helper.ZIP),
        FMT("__nekoFmt", Helper.FMT),
        NEXT("__nekoNext", Helper.NEXT),
        SORT("__nekoSorted", Helper.SORT),
        ENUMERATE("__nekoEnumerate", Helper.ENUMERATE),
        MAP("__nekoMap", Helper.MAP),
        FILTER("__nekoFilter", Helper.FILTER);

        final String name;
        final Helper helper;

        Operation(String name, Helper helper) {
            this.name = name;
            this.helper = helper;
        }
    }

    String reference(Operation operation) {
        need(operation.helper);
        return operation.name;
    }

    private final EnumSet<Helper> helpers = EnumSet.noneOf(Helper.class);
    private final EnumSet<PythonMethods> methods = EnumSet.noneOf(PythonMethods.class);

    String fallback(PythonMethods method) {
        if (methods.add(method)) {
            need(Helper.METHOD);
            for (var dependency : method.dependencies) need(dependency);
        }
        return method.binding();
    }

    void need(Helper id) {
        if (helpers.add(id)) {
            for (Helper dependency : id.dependencies) need(dependency);
        }
    }

    JsCode prelude() {
        var nodes = new ArrayList<JsCode>(helpers.size() + methods.size());
        for (Helper helper : helpers) nodes.add(helper.code);
        for (PythonMethods method : methods) nodes.add(method.declaration);
        return new JsCode.Sequence(nodes);
    }
}
