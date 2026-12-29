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
            "AssertionError", "OverflowError", "NotImplementedError", "StopIteration", "StopAsyncIteration", "GeneratorExit", "ImportError",
            "OSError", "EOFError", "MemoryError", "RecursionError");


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
            }
            __nekoProgression.prototype.toString = function() {
              return "range(" + this.start + ", " + this.stop + (this.step === 1 ? "" : ", " + this.step) + ")";
            };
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
        SEQUENCE(SEQUENCE_HELPER),
        EXC(source("errors")),
        HANDLERS(source("handlers"), EXC, SEQUENCE),
        PROTOCOL(source("protocol"), EXC),
        ASYNC(source("async"), PROTOCOL),
        ATTRIBUTES(source("attributes"), PROTOCOL),
        INDEX(INDEX_HELPER, EXC),
        NUMBER(source("number"), PROTOCOL),
        RECORD(source("records"), EXC),
        TRUTH(source("truth"), RECORD, SEQUENCE, INDEX, PROTOCOL),
        LEN(source("length"), TRUTH),
        EQUAL(source("equality"), TRUTH, NUMBER),
        KEYS(source("keys"), EQUAL),
        DICTIONARY(source("dictionaries"), KEYS),
        SET(source("sets"), KEYS),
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
                    if (!excluded.some(x => __nekoEqual(x, key)))
                      __nekoPut(rest, key, value[__nekoSlot(value, key)]);
                  }
                  return rest;
                }
                """, DICTIONARY),
        RANGE(RANGE_HELPER, EXC, INDEX, SEQUENCE),
        SLICE(source("slices"), RANGE, PROTOCOL),
        ITEM(source("item"), RECORD, SLICE),
        DELETE("""
                function __nekoDeleteItem(value, key) {
                  if (key instanceof __nekoSliceSpec && Array.isArray(value)) return key.change(value, null);
                  const remove = __nekoSpecial(value, "__delitem__");
                  if (remove) return remove(key);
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
                """, RECORD, SLICE),
        BITS("""
                function __nekoBits(left, right, op, update = false, floating = false) {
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
                  if (op === "-") {
                    const overload = __nekoBinary(left, right, "__sub__", "__rsub__");
                    return overload !== __nekoNotImplemented ? overload : __nekoArithmetic(left, right, "-", floating);
                  }
                  const booleans = typeof left === "boolean" && typeof right === "boolean";
                  if (typeof left === "boolean") left = Number(left);
                  if (typeof right === "boolean") right = Number(right);
                  if (!__nekoInteger(left) || !__nekoInteger(right))
                    throw new TypeError("expected integers for " + op);
                  if ((op === "<<" || op === ">>") && right < 0) throw new ValueError("negative shift count");
                  if (op === "<<" && right > 16777216 && left !== 0) throw new OverflowError("shift is too large");
                  const a = BigInt(left), b = BigInt(right);
                  let result;
                  switch (op) {
                    case "|": result = a | b; break;
                    case "^": result = a ^ b; break;
                    case "&": result = a & b; break;
                    case "<<": result = left === 0 ? 0n : a << b; break;
                    case ">>": result = a >> b; break;
                  }
                  return booleans && op !== "<<" && op !== ">>" ? Boolean(result) : __nekoCompact(result);
                }
                """, NUMBER, SET),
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
        MUL(source("multiply"), INDEX, NUMBER, SEQUENCE),
        ADD(source("add"), NUMBER, SEQUENCE),
        REPLACE(REPLACE_HELPER),
        STR_COUNT(STR_COUNT_HELPER, EQUAL),
        ZFILL(ZFILL_HELPER),
        VIEWS(source("views"), RECORD, SEQUENCE, EXC),
        ITER(source("iteration"), VIEWS, PROTOCOL),
        IN(source("membership"), ITER, EQUAL),
        GENERATOR(source("generators"), ITER, HANDLERS),
        STRINGS(source("stringtests"), ITER, INDEX),
        UNICODE(source("unicode"), INDEX),
        ORDER(source("ordering"), EQUAL),
        QUANTIFY(QUANTIFY_HELPER, ITER, TRUTH),
        TYPES(source("types"), RECORD, PROTOCOL, SEQUENCE),
        FIND("""
                function __nekoFind(value, needle, last) {
                  if (Array.isArray(value)) return value.findIndex(x => __nekoEqual(x, needle));
                  const index = last ? value.lastIndexOf(needle) : value.indexOf(needle);
                  return index < 0 ? index : Array.from(value.slice(0, index)).length;
                }
                """, EQUAL),
        METHOD(source("methods"), EXC, SEQUENCE, RECORD),
        INT("""
                function __nekoInt(value = 0, base) {
                  if (typeof value === "bigint" && base === undefined) return value;
                  if (typeof value !== "string") {
                    if (base !== undefined || typeof value !== "number" && typeof value !== "boolean")
                      throw new TypeError("int() expects a number or a string");
                    const integer = Math.trunc(value);
                    if (Number.isNaN(integer)) throw new ValueError("cannot convert NaN to integer");
                    if (!Number.isFinite(integer)) throw new OverflowError("cannot convert infinity to integer");
                    return __nekoCompact(BigInt(integer));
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
                  if (text.length > 32768) throw new ValueError("integer string too long");
                  let result = 0n, separated = true;
                  for (const c of text) {
                    if (c === "_" && !separated) { separated = true; continue; }
                    const digit = "0123456789abcdefghijklmnopqrstuvwxyz".indexOf(c);
                    if (digit < 0 || digit >= base) throw new ValueError("invalid literal for int()");
                    result = result * BigInt(base) + BigInt(digit);
                    separated = false;
                  }
                  if (separated) throw new ValueError("invalid literal for int()");
                  return __nekoCompact(negative ? -result : result);
                }
                """, INDEX, NUMBER),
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
                  if (key instanceof __nekoSliceSpec && Array.isArray(obj))
                    return key.change(obj, Array.from(__nekoIter(value)));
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
                  const set = __nekoSpecial(obj, "__setitem__");
                  if (set) return set(key, value);
                  if (__nekoPrototype(obj)) throw new TypeError("object does not support item assignment");
                  obj[key] = value;
                }
                """, ITER, SLICE),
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
        DICT(source("mappings"), UNPACK, DICTIONARY),
        UNION(PythonRuntime.UNION, DICT, BITS, SET),
        CALLS(source("calls"), RECORD, SEQUENCE),
        KEYWORDS(source("keywords"), CALLS, DICTIONARY),
        CLASSES(source("classes"), CALLS, PROTOCOL),
        STR_FORMAT(source("strformat"), FMT, KEYWORDS, ATTRIBUTES, ITEM),
        NEXT("""
                function __nekoNext(iterator, ...defaults) {
                  const next = __nekoSpecial(iterator, "__next__");
                  if (next) {
                    try { return next(); } catch (error) {
                      if (defaults.length && __nekoExcIs(error, StopIteration)) return defaults[0];
                      throw error;
                    }
                  }
                  const item = iterator.next();
                  if (!item.done) return item.value;
                  if (defaults.length !== 0) return defaults[0];
                  throw new StopIteration(item.value);
                }
                """, PROTOCOL),
        SORT("""
                function __nekoSorted(iterable, options = {}) {
                  const key = options.key;
                  const sign = __nekoTruthy(options.reverse) ? -1 : 1;
                  const values = Array.from(__nekoIter(iterable));
                  const items = values.map(value => [key == null ? value : key(value), value]);
                  items.sort(([a], [b]) => sign * __nekoCompare(a, b));
                  return items.map(item => item[1]);
                }
                """, ITER, ORDER),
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
                """, ITER, TRUTH),
        ZIP("""
                function __nekoZip(...values) { return __nekoZipRows(values, false); }
                function __nekoZipRows(values, strict) {
                  strict = __nekoTruthy(strict);
                  const iterators = values.map(value => __nekoIter(value)[Symbol.iterator]());
                  return (function* () {
                    while (iterators.length) {
                      const row = [];
                      for (const iterator of iterators) {
                        const step = iterator.next();
                        if (step.done) {
                          if (strict && (row.length || iterators.slice(1).some(it => !it.next().done)))
                            throw new ValueError("zip() arguments have different lengths");
                          return;
                        }
                        row.push(step.value);
                      }
                      yield __nekoTuple(row);
                    }
                  })();
                }
                """, ITER, TRUTH);

        final JsCode.Synthetic code;
        final Helper[] dependencies;

        Helper(String source, Helper... dependencies) {
            this.code = new JsCode.Synthetic(source.endsWith("\n") ? source : source + "\n");
            this.dependencies = dependencies;
        }
    }

    enum Operation {
        TRUTHY("__nekoTruthy", Helper.TRUTH),
        ITER("__nekoIter", Helper.ITER),
        DELETE("__nekoDeleteItem", Helper.DELETE),
        UNION("__nekoUnion", Helper.UNION),
        BITS("__nekoBits", Helper.BITS),
        DIV("__nekoDiv", Helper.DIV),
        FLOOR_DIV("__nekoFloorDiv", Helper.DIV),
        POWER("__nekoPower", Helper.DIV),
        POSITIVE("__nekoPositive", Helper.NUMBER),
        ABS("__nekoAbs", Helper.NUMBER),
        HASH("__nekoHash", Helper.KEYS),
        ORD("__nekoOrd", Helper.UNICODE),
        CHR("__nekoChr", Helper.UNICODE),
        MATMUL("__nekoMatmul", Helper.PROTOCOL),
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
        DELEGATE("__nekoDelegate", Helper.GENERATOR),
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
