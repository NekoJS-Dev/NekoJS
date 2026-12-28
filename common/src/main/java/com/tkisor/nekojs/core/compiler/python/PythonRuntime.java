package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.core.compiler.js.JsCode;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Set;

/// File-local helper catalog. Dependencies are requested transitively and printed only once,
/// in a deterministic order, before the first user statement.
final class PythonRuntime {
    static final Set<String> BUILTIN_EXCEPTIONS = Set.of(
            "Exception", "ValueError", "TypeError", "KeyError", "IndexError", "RuntimeError",
            "AttributeError", "NameError", "ZeroDivisionError", "ArithmeticError", "LookupError",
            "AssertionError", "OverflowError", "NotImplementedError", "StopIteration", "ImportError",
            "OSError", "EOFError", "MemoryError", "RecursionError");


    /// Parse the supported format subset once per invocation. JS string length
    /// counts UTF-16 units, while Python width and precision count code points.
    private static final String FMT_HELPER = """
            function __nekoFmt(value, spec, conversion) {
              if (conversion) {
                value = conversion !== 's' && typeof value === 'string' ? JSON.stringify(value) : __nekoPyStr(value);
                if (conversion === 'a') {
                  value = value.replace(/[^\\x00-\\x7f]/gu, char => {
                    const n = char.codePointAt(0), width = n < 256 ? 2 : n < 65536 ? 4 : 8;
                    return (width === 2 ? '\\\\x' : width === 4 ? '\\\\u' : '\\\\U') + n.toString(16).padStart(width, '0');
                  });
                }
              }
              if (!spec) return __nekoPyStr(value);
              const fields = /^(?:(.)?([<>=^]))?([+ -]?)(#?)(0?)(\\d*)(,?)(?:\\.(\\d+))?([bcdeEfFosxX%]?)$/u.exec(spec);
              if (!fields) throw new ValueError("unsupported format specifier");
              const [, pad, alignment, sign, alternate, zero, size, comma, digits, kind] = fields;
              const width = Number(size), precision = digits === undefined ? undefined : Number(digits);
              if (width > 1000000 || precision > 1000000) throw new ValueError("format field too large");
              const numeric = typeof value === "number" || typeof value === "boolean";
              let prefix = "", out;
              if (!numeric) {
                if ((kind && kind !== "s") || sign || alternate || comma || alignment === "=") {
                  throw new ValueError("invalid string format specifier");
                }
                out = __nekoPyStr(value);
                if (precision !== undefined) out = Array.from(out).slice(0, precision).join("");
              } else {
                const number = Number(value), abs = Math.abs(number);
                prefix = number < 0 || Object.is(number, -0) ? "-" : sign === "-" ? "" : sign;
                if ("boxXd".includes(kind) && kind) {
                  if (!Number.isSafeInteger(number) || precision !== undefined) throw new ValueError("invalid integer format");
                  const base = kind === "b" ? 2 : kind === "o" ? 8 : kind === "d" ? 10 : 16;
                  if (alternate && base !== 10) prefix += "0" + kind;
                  out = abs.toString(base);
                  if (kind === "X") out = out.toUpperCase();
                } else if (kind === "c") {
                  if (!Number.isInteger(number) || number < 0 || number > 0x10ffff) throw new ValueError("invalid character");
                  out = String.fromCodePoint(number);
                } else if (kind === "s" || precision > 100) {
                  throw new ValueError("invalid numeric format specifier");
                } else if (kind === "e" || kind === "E") {
                  out = abs.toExponential(precision ?? 6).replace(/e([+-])(\\d)$/, "e$10$2");
                  if (kind === "E") out = out.toUpperCase();
                } else if (kind === "%") out = (abs * 100).toFixed(precision ?? 6) + "%";
                else if (kind === "f" || kind === "F") out = abs.toFixed(precision ?? 6);
                else out = precision === undefined ? String(abs) : String(Number(abs.toPrecision(precision || 1)));
                if (comma) out = out.replace(/^\\d+/, n => n.replace(/\\B(?=(\\d{3})+(?!\\d))/g, ","));
              }
              const fill = pad ?? (zero ? "0" : " ");
              const align = alignment ?? (!numeric ? "<" : zero ? "=" : ">");
              const needed = width - prefix.length - Array.from(out).length;
              if (needed < 1) return prefix + out;
              if (align === "=") return prefix + fill.repeat(needed) + out;
              const left = align === "<" ? 0 : align === "^" ? Math.floor(needed / 2) : needed;
              return fill.repeat(left) + prefix + out + fill.repeat(needed - left);
            }
            """;

    private static final String TRUTHY_HELPER =
            "const __nekoTruthy = function (__v) {"
            + " if (Array.isArray(__v) || __nekoIsRange(__v)) return __v.length > 0;"
            + " if (__v instanceof Map || __v instanceof Set) return __v.size > 0;"
            + " if (__nekoRecord(__v)) return Object.keys(__v).length > 0;"
            + " return Boolean(__v); };";


    /// Numeric remainders take the divisor's sign. A zero divisor raises `ZeroDivisionError`.
    /// A string on the left selects Python percent formatting via [#PERCENT_HELPER].
    private static final String MOD_HELPER =
            "const __nekoMod = function (__a, __b) {"
            + " if (typeof __a === 'string') return __nekoPyPercent(__a, Array.isArray(__b) ? __b : [__b]);"
            + " if (__b === 0 || __b === false) throw new ZeroDivisionError(\"integer division or modulo by zero\");"
            + " const r = __a % __b; return r !== 0 && (r < 0) !== (__b < 0) ? r + __b : r; };";

    private static final String PERCENT_HELPER =
            "const __nekoPyPercent = function (fmt, args) {"
            + " var ai = 0;"
            + " return String(fmt).replace(/%(-?\\d+)?(?:\\.(\\d+))?([srdifgxXo%])/g, function (_, w, p, t) {"
            + "  if (t === '%') return '%';"
            + "  var v = args[ai++];"
            + "  var s;"
            + "  if (t === 's' || t === 'r') { s = (v === null || v === undefined) ? 'None' : (t === 'r' ? JSON.stringify(v) : __nekoPyStr(v)); }"
            + "  else if (t === 'd' || t === 'i') s = String(Math.trunc(Number(v)));"
            + "  else if (t === 'f') s = Number(v).toFixed(p === undefined ? 6 : parseInt(p, 10));"
            + "  else if (t === 'x' || t === 'X' || t === 'o') { var iv = Math.trunc(Number(v)); s = Math.abs(iv).toString(t === 'o' ? 8 : 16); if (t === 'X') s = s.toUpperCase(); if (iv < 0) s = '-' + s; }"
            + "  else s = String(Number(v));"
            + "  if (w !== undefined) { var width = parseInt(w, 10); var left = width < 0; if (left) width = -width; while (s.length < width) s = left ? s + ' ' : ' ' + s; }"
            + "  return s;"
            + " });"
            + " };";

    private static final String PYSTR_HELPER =
            "const __nekoPyStr = function (v) {"
            + " if (v === null || v === undefined) return 'None';"
            + " if (v === true) return 'True';"
            + " if (v === false) return 'False';"
            + " if (Array.isArray(v)) return '[' + v.map(__nekoPyStr).join(', ') + ']';"
            + " if (__nekoRecord(v)) {"
            + "  return '{' + Object.entries(v).map(function (kv) { return \"'\" + String(kv[0]).replace(/'/g, \"\\\\'\") + \"': \" + __nekoPyStr(kv[1]); }).join(', ') + '}';"
            + " }"
            + " return String(v);"
            + " };";

    /// True division raises `ZeroDivisionError` for a zero divisor.
    private static final String DIV_HELPER =
            "const __nekoDiv = function (__a, __b) {"
            + " if (__b === 0 || __b === false) throw new ZeroDivisionError(\"division by zero\");"
            + " return __a / __b; };";

    private static final String FLOORDIV_HELPER =
            "const __nekoFloorDiv = function (__a, __b) {"
            + " if (__b === 0 || __b === false) throw new ZeroDivisionError(\"integer division or modulo by zero\");"
            + " return Math.floor(__a / __b); };";

    /// Sequence repetition is linear in the size of the result. In-place list
    /// repetition retains the original array so aliases observe the change.
    private static final String MUL_HELPER = """
            function __nekoMul(a, b, update = false) {
              const left = Array.isArray(a) || typeof a === "string";
              if (!left && !Array.isArray(b) && typeof b !== "string") return a * b;
              const seq = left ? a : b;
              const copies = Math.max(0, __nekoPyIndex(left ? b : a));
              if (typeof seq === "string") return seq.repeat(copies);
              const size = seq.length;
              const out = update && left ? seq : [];
              if (copies === 0 || size === 0) {
                out.length = 0;
                return out;
              }
              const total = copies * size;
              if (total > 0xffffffff) throw new OverflowError("sequence too large");
              for (let i = out.length; i < total; i++) out.push(seq[i % size]);
              return out;
            }
            """;

    /// For `+`, concatenate two arrays or two strings. A string paired with
    /// a non-string raises Python's `TypeError`; other pairs use JavaScript addition.
    private static final String ADD_HELPER =
            "const __nekoAdd = function (__a, __b) {"
            + " if (Array.isArray(__a) && Array.isArray(__b)) return __a.concat(__b);"
            + " if (Array.isArray(__a) || Array.isArray(__b)) throw new TypeError(\"expected two lists\");"
            + " var __sa = (typeof __a === 'string'), __sb = (typeof __b === 'string');"
            + " if (__sa && __sb) return __a + __b;"
            + " if (__sa || __sb) throw new TypeError(\"can only concatenate str (not \\\"\""
            + " + (__sa ? typeof __b : typeof __a) + \"\\\") to str\");"
            + " return __a + __b; };";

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
              if (__nekoRecord(values)) return Object.hasOwn(values, item);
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

    private static final String ITER_HELPER = """
            const __nekoIter = function (values, keepOpen = false) {
              if (values instanceof Map) return values.keys();
              if (__nekoRecord(values)) return Object.keys(values);
              if (!keepOpen || values == null || typeof values.next !== "function") return values;
              // JavaScript closes generators on abrupt loop exits. Python callers
              // can resume the same iterator after breaking out of a loop.
              return { [Symbol.iterator]() { return { next: () => values.next() }; } };
            };
            """;

    private static final String SEQUENCE_HELPER = """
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
              const result = [];
              const range = __nekoIsRange(value);
              for (let i = start; step > 0 ? i < stop : i > stop; i += step)
                result.push(range ? items.at(i) : items[i]);
              return string ? result.join("") : result;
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
            + " if (__nekoRecord(__v)) return Object.keys(__v).length;"
            + " return __v.length; };";

    private static final String EXCIS_HELPER =
            "const __nekoExcIs = function (__e, __t) {"
            + " return (__e instanceof __t) || (__e instanceof Error && __e.name === __t.name); };";

    private static final String[] EXC_PRELUDE = {
            "class Exception extends Error {}",
            "class ArithmeticError extends Exception {}",
            "class LookupError extends Exception {}",
            "class RuntimeError extends Exception {}",
            "class ValueError extends Exception {}",
            "class TypeError extends Exception {}",
            "class AttributeError extends Exception {}",
            "class NameError extends Exception {}",
            "class AssertionError extends Exception {}",
            "class StopIteration extends Exception {}",
            "class ImportError extends Exception {}",
            "class OSError extends Exception {}",
            "class EOFError extends Exception {}",
            "class MemoryError extends Exception {}",
            "class OverflowError extends ArithmeticError {}",
            "class ZeroDivisionError extends ArithmeticError {}",
            "class KeyError extends LookupError {}",
            "class IndexError extends LookupError {}",
            "class NotImplementedError extends RuntimeError {}",
            "class RecursionError extends RuntimeError {}",
            // A JS subclass instance inherits Error.prototype.name ("Error") for .name; reset it to the class name so
            // e.name / e.message match Python's str(e) convention and __nekoExcIs can fall back to matching a native
            // error's name.
            "[Exception, ValueError, TypeError, AttributeError, NameError, AssertionError, StopIteration,"
            + " ImportError, OSError, EOFError, MemoryError, OverflowError, ZeroDivisionError, ArithmeticError,"
            + " LookupError, KeyError, IndexError, NotImplementedError, RecursionError]"
            + " .forEach(function (C) { C.prototype.name = C.name; })",
    };

    private static final String[] TYPE_PRELUDE = {
            "const __nekoPyInt = function (v) { return typeof v === 'boolean'"
                    + " || (typeof v === 'number' && Number.isInteger(v)); };",
            "const __nekoPyFloat = function (v) { return typeof v === 'number'; };",
            "const __nekoPyBool = function (v) { return typeof v === 'boolean'; };",
            "const __nekoPyIsStr = function (v) { return typeof v === 'string'; };",
            "const __nekoPyList = function (v) { return Array.isArray(v); };",
            "const __nekoPyDict = __nekoRecord;",
            "const __nekoPySet = function (v) { return v instanceof Set; };",
            "const __nekoPyFrozenset = function (v) { return v instanceof Set; };",
            "const __nekoPyTuple = function (v) { return Array.isArray(v); };",
    };



    private static final String RECORD = """
            function __nekoRecord(value) {
              if (value === null || typeof value !== "object") return false;
              const prototype = Object.getPrototypeOf(value);
              return prototype === null || prototype === Object.prototype;
            }
            """;

    private static final String EQUAL = """
            function __nekoEqual(a, b, pairs = []) {
              if (a === b) return true;
              if ((typeof a === "number" || typeof a === "boolean") &&
                  (typeof b === "number" || typeof b === "boolean")) return Number(a) === Number(b);
              if (a instanceof Set && b instanceof Set) {
                if (a.size !== b.size) return false;
                for (const item of a) if (!b.has(item)) return false;
                return true;
              }
              const list = Array.isArray(a);
              if (list ? !Array.isArray(b) : !__nekoRecord(a) || !__nekoRecord(b)) return false;
              if (pairs.length >= 128 || pairs.some(([x, y]) => x === a && y === b))
                throw new RecursionError("recursive container comparison");
              pairs.push([a, b]);
              try {
                if (list) {
                  if (a.length !== b.length) return false;
                  for (let i = 0; i < a.length; i++) if (!__nekoEqual(a[i], b[i], pairs)) return false;
                } else {
                  const keys = Object.keys(a);
                  if (keys.length !== Object.keys(b).length) return false;
                  for (const key of keys) {
                    const x = Object.getOwnPropertyDescriptor(a, key), y = Object.getOwnPropertyDescriptor(b, key);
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
              if (__nekoRecord(value) && !Object.hasOwn(value, key)) throw new KeyError(String(key));
              return value[key];
            }
            """;

    private static final String UNION = """
            function __nekoUnion(left, right, update = false) {
              if (left instanceof Set && right instanceof Set) {
                const result = update ? left : new Set(left);
                for (const item of right) result.add(item);
                return result;
              }
              if (__nekoRecord(left) && __nekoRecord(right)) {
                const result = update ? left : {};
                for (const source of update ? [right] : [left, right]) {
                  for (const key of Object.keys(source)) {
                    const item = Object.getOwnPropertyDescriptor(source, key);
                    if (!("value" in item)) throw new TypeError("dictionary union needs data properties");
                    Object.defineProperty(result, key, {value: item.value, enumerable: true, writable: true, configurable: true});
                  }
                }
                return result;
              }
              return __nekoBits(left, right, "|");
            }
            """;

    enum Helper {
        RECORD(PythonRuntime.RECORD),
        SEQUENCE(SEQUENCE_HELPER),
        EXC(String.join("\n", EXC_PRELUDE) + ";\n" + EXCIS_HELPER),
        INDEX(INDEX_HELPER),
        EQUAL(PythonRuntime.EQUAL, RECORD, EXC),
        ITEM(PythonRuntime.ITEM, RECORD, EXC, INDEX, SEQUENCE),
        DELETE("""
                function __nekoDeleteItem(value, key) {
                  if (Array.isArray(value)) {
                    key = __nekoPyIndex(key);
                    if (key < 0) key += value.length;
                    if (key < 0 || key >= value.length) throw new IndexError("index out of range");
                    value.splice(key, 1);
                  } else {
                    if (!__nekoRecord(value)) throw new TypeError("expected a list or dictionary");
                    if (!Object.hasOwn(value, key)) throw new KeyError(String(key));
                    delete value[key];
                  }
                }
                """, RECORD, EXC, INDEX),
        BITS("""
                function __nekoBits(left, right, op, update = false) {
                  if (left instanceof Set || right instanceof Set) {
                    if (!(left instanceof Set && right instanceof Set) || !["&", "^", "-"].includes(op))
                      throw new TypeError("unsupported set operation");
                    const result = new Set();
                    for (const x of left) if (right.has(x) === (op === "&")) result.add(x);
                    if (op === "^") for (const x of right) if (!left.has(x)) result.add(x);
                    if (!update) return result;
                    left.clear();
                    for (const x of result) left.add(x);
                    return left;
                  }
                  if (op === "-") return left - right;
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
                """, EXC),
        UNION(PythonRuntime.UNION, RECORD, BITS),
        TRUTHY(TRUTHY_HELPER, RECORD, SEQUENCE),
        PY_STR(PYSTR_HELPER, RECORD),
        FMT(FMT_HELPER, PY_STR, EXC),
        MOD(PERCENT_HELPER + "\n" + MOD_HELPER, PY_STR, EXC),
        DIV(DIV_HELPER + "\n" + FLOORDIV_HELPER, EXC),
        MUL(MUL_HELPER, INDEX, EXC),
        ADD(ADD_HELPER, EXC),
        REPLACE(REPLACE_HELPER),
        STR_COUNT(STR_COUNT_HELPER, EQUAL),
        ZFILL(ZFILL_HELPER),
        IN(IN_HELPER, EQUAL),
        ITER(ITER_HELPER, RECORD),
        LEN(LEN_HELPER, RECORD),
        RANGE(RANGE_HELPER, EXC, INDEX, SEQUENCE),
        SLICE(SLICE_HELPER, EXC, INDEX, SEQUENCE),
        QUANTIFY(QUANTIFY_HELPER, ITER, TRUTHY),
        TYPES(String.join("\n", TYPE_PRELUDE), RECORD),
        FIND("""
                function __nekoFind(value, needle, last) {
                  if (Array.isArray(value)) return value.findIndex(x => __nekoEqual(x, needle));
                  const index = last ? value.lastIndexOf(needle) : value.indexOf(needle);
                  return index < 0 ? index : Array.from(value.slice(0, index)).length;
                }
                """, EQUAL),
        METHOD("""
                function __nekoMethod(receiver, key, fallback) {
                  if (typeof receiver === "string" || Array.isArray(receiver) || receiver instanceof Set)
                    return fallback.bind(null, receiver);
                  const method = receiver[key];
                  if (typeof method === "function") return method.bind(receiver);
                  if (__nekoRecord(receiver)) return fallback.bind(null, receiver);
                  throw new TypeError("No method '" + key + "' on receiver");
                }
                """, RECORD),
        DICT("""
                function __nekoDict(value) {
                  if (__nekoRecord(value)) return __nekoUnion({}, value);
                  return Object.fromEntries(value);
                }
                """, UNION),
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
                  if (!Array.isArray(left)) return __nekoAdd(left, right);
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
                    key = __nekoPyIndex(key);
                    if (key < 0) key += obj.length;
                    if (key < 0 || key >= obj.length) throw new IndexError("list assignment index out of range");
                  } else if (typeof obj === "string") {
                    throw new TypeError("strings do not support item assignment");
                  } else if (__nekoRecord(obj) && !Object.hasOwn(obj, key)) {
                    Object.defineProperty(obj, key, {value, enumerable: true, writable: true, configurable: true});
                    return;
                  }
                  obj[key] = value;
                }
                """, RECORD, EXC, INDEX),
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
        KEYWORDS("""
                const __nekoKw = Symbol("Python keyword arguments");
                function __nekoKeywords(...parts) {
                  const values = Object.create(null);
                  for (const part of parts) {
                    if (!__nekoRecord(part)) throw new TypeError("keyword unpacking requires a dictionary");
                    for (const key of Object.keys(part)) {
                      if (Object.hasOwn(values, key)) throw new TypeError("multiple values for keyword argument '" + key + "'");
                      values[key] = part[key];
                    }
                  }
                  Object.defineProperty(values, __nekoKw, {value:true});
                  return values;
                }
                """, EXC, RECORD),
        NEXT("""
                function __nekoNext(iterator, ...defaults) {
                  const item = iterator.next();
                  if (!item.done) return item.value;
                  if (defaults.length !== 0) return defaults[0];
                  throw new StopIteration();
                }
                """, EXC),
        SORT("""
                function __nekoSorted(iterable, options) {
                  const key = options.key;
                  const sign = __nekoTruthy(options.reverse) ? -1 : 1;
                  const items = Array.from(__nekoIter(iterable), value => [key == null ? value : key(value), value]);
                  items.sort(([a], [b]) => a < b ? -sign : a > b ? sign : 0);
                  return items.map(item => item[1]);
                }
                """, ITER, TRUTHY),
        EXTREME("""
                function __nekoExtreme(values, largest, key) {
                  let present = false, best, former;
                  for (const value of __nekoIter(values)) {
                    const current = key == null ? value : key(value);
                    if (!present || (largest ? current > former : current < former)) {
                      present = true;
                      best = value;
                      former = current;
                    }
                  }
                  if (!present) throw new ValueError("empty sequence");
                  return best;
                }
                """, ITER, EXC),
        ENUMERATE("""
                function __nekoEnumerate(iterable, start = 0) {
                  const iterator = __nekoIter(iterable)[Symbol.iterator]();
                  let index = __nekoPyIndex(start);
                  return (function* () {
                    while (true) {
                      const next = iterator.next();
                      if (next.done) return;
                      yield [index++, next.value];
                    }
                  })();
                }
                """, ITER, EXC, INDEX),
        MAP("""
                function __nekoMap(fn, iterable) {
                  const iterator = __nekoIter(iterable)[Symbol.iterator]();
                  return (function* () {
                    for (let step = iterator.next(); !step.done; step = iterator.next()) yield fn(step.value);
                  })();
                }
                """, ITER),
        FILTER("""
                function __nekoFilter(fn, iterable) {
                  const iterator = __nekoIter(iterable)[Symbol.iterator]();
                  return (function* () {
                    for (let step = iterator.next(); !step.done; step = iterator.next()) {
                      if (__nekoTruthy(fn === null ? step.value : fn(step.value))) yield step.value;
                    }
                  })();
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
                      yield row;
                    }
                  })();
                }
                """, ITER),
        ROUND("""
                function __nekoRound(value, digits = 0) {
                  digits = __nekoPyIndex(digits);
                  if (!Number.isFinite(value) || value === 0 || digits > 323) return value;
                  if (digits < -308) return 0;
                  const power = 10 ** Math.abs(digits);
                  const number = digits >= 0 ? value * power : value / power;
                  if (!Number.isFinite(number)) return value;
                  const integer = Math.floor(number);
                  const rounded = number - integer === 0.5 ? integer + Math.abs(integer % 2) : Math.round(number);
                  return digits >= 0 ? rounded / power : rounded * power;
                }
                """, EXC, INDEX);

        final JsCode.Synthetic code;
        final Helper[] dependencies;

        Helper(String source, Helper... dependencies) {
            this.code = new JsCode.Synthetic(source.endsWith("\n") ? source : source + "\n");
            this.dependencies = dependencies;
        }
    }

    enum Operation {
        TRUTHY("__nekoTruthy", Helper.TRUTHY),
        EXC("__nekoExcIs", Helper.EXC),
        ITER("__nekoIter", Helper.ITER),
        DELETE("__nekoDeleteItem", Helper.DELETE),
        UNION("__nekoUnion", Helper.UNION),
        BITS("__nekoBits", Helper.BITS),
        DIV("__nekoDiv", Helper.DIV),
        FLOOR_DIV("__nekoFloorDiv", Helper.DIV),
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
        PY_STR("__nekoPyStr", Helper.PY_STR),
        QUANTIFY("__nekoQuantify", Helper.QUANTIFY),
        ROUND("__nekoRound", Helper.ROUND),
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
