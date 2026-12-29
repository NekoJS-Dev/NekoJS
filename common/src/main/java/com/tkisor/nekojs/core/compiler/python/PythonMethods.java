package com.tkisor.nekojs.core.compiler.python;

import com.tkisor.nekojs.core.compiler.js.JsCode;
import com.tkisor.nekojs.core.compiler.python.PythonRuntime.Helper;

import java.util.HashMap;
import java.util.Map;

/// Each Python method fallback has an independent dependency list. The receiver
/// is read once and method lookup finishes before any arguments are evaluated.
enum PythonMethods {
    FORMAT(0, Integer.MAX_VALUE, "__nekoStrFormat", Helper.STR_FORMAT),
    UPPER(0, 0, "s => s.toUpperCase()"),
    LOWER(0, 0, "s => s.toLowerCase()"),
    STRIP(0, 1, "(s, chars) => __nekoStrip(s, chars, true, true)", Helper.UNICODE),
    LSTRIP(0, 1, "(s, chars) => __nekoStrip(s, chars, true, false)", Helper.UNICODE),
    RSTRIP(0, 1, "(s, chars) => __nekoStrip(s, chars, false, true)", Helper.UNICODE),
    REMOVEPREFIX(1, 1, "(s, prefix) => __nekoRemoveAffix(s, prefix, false)", Helper.UNICODE),
    REMOVESUFFIX(1, 1, "(s, suffix) => __nekoRemoveAffix(s, suffix, true)", Helper.UNICODE),
    CASEFOLD(0, 0, "s => Array.from(s, c => c === 'ı' ? c : c === 'ẞ' ? 'ss' : c.toUpperCase().toLowerCase()).join('')"),
    FIND(1, 1, "(s, x) => __nekoFind(s, x, false)", Helper.FIND),
    RFIND(1, 1, "(s, x) => __nekoFind(s, x, true)", Helper.FIND),
    INDEX(1, 1, """
            (o, x) => {
              const index = __nekoFind(o, x, false);
              if (index < 0) throw new ValueError(typeof o === "string" ? "substring not found" : "value is not in list");
              return index;
            }""", Helper.FIND),
    REMOVE(1, 1, """
            (o, x) => {
              if (o instanceof Set) {
                if (!o.delete(x)) throw new KeyError(String(x));
              } else {
                const i = __nekoFind(o, x, false);
                if (i < 0) throw new ValueError("list.remove(x): x not in list");
                o.splice(i, 1);
              }
              return null;
            }""", Helper.FIND),
    LJUST(1, 2, "(s, w, fill = ' ') => s + fill.repeat(Math.max(0, w - Array.from(s).length))"),
    RJUST(1, 2, "(s, w, fill = ' ') => fill.repeat(Math.max(0, w - Array.from(s).length)) + s"),
    ZFILL(1, 1, "__nekoPyZfill", Helper.ZFILL),
    REPLACE(2, 3, "(s, sub, r, n = -1) => __nekoPyStrReplace(s, sub, r, n)", Helper.REPLACE),
    STARTSWITH(1, 3, "(s, x, a, b) => __nekoAffix(s, x, false, a, b)", Helper.STRINGS),
    ENDSWITH(1, 3, "(s, x, a, b) => __nekoAffix(s, x, true, a, b)", Helper.STRINGS),
    COUNT(1, 3, "__nekoPyStrCount", Helper.STR_COUNT),
    SPLIT(0, 2, """
            (s, sep = null, limit = -1) => {
              limit = __nekoPyIndex(limit);
              if (sep === "") throw new ValueError("empty separator");
              const words = [];
              let start = 0;
              if (sep == null) {
                const gaps = /[\\p{White_Space}\\x1c-\\x1f]+/gu;
                for (let gap; (gap = gaps.exec(s)) !== null;) {
                  if (gap.index !== start) {
                    if (limit === 0) break;
                    words.push(s.slice(start, gap.index));
                    limit--;
                  }
                  start = gaps.lastIndex;
                }
                if (start < s.length) words.push(s.slice(start));
              } else {
                while (limit !== 0) {
                  const end = s.indexOf(sep, start);
                  if (end < 0) break;
                  words.push(s.slice(start, end));
                  start = end + sep.length;
                  limit--;
                }
                words.push(s.slice(start));
              }
              return words;
            }""", Helper.INDEX, Helper.EXC),
    JOIN(1, 1, "__nekoJoin", Helper.STRINGS),
    APPEND(1, 1, "(a, x) => { a.push(x); return null; }"),
    EXTEND(1, 1, "(a, xs) => { for (const x of a === xs ? a.slice() : __nekoIter(xs)) a.push(x); return null; }", Helper.ITER),
    COPY(0, 0, "o => Array.isArray(o) ? o.slice() : o instanceof Set ? Object.isFrozen(o) ? o : new __nekoSet(o) : __nekoDict(o)", Helper.SET, Helper.DICT),
    REVERSE(0, 0, "a => { a.reverse(); return null; }"),
    INSERT(2, 2, "(a, i, x) => { a.splice(__nekoPyIndex(i), 0, x); return null; }", Helper.INDEX),
    POP(0, 2, """
            (o, ...args) => {
              if (Array.isArray(o)) {
                if (args.length > 1) throw new TypeError("pop expected at most 1 argument");
                const index = args.length === 0 ? -1 : __nekoPyIndex(args[0]);
                if (index < -o.length || index >= o.length) throw new IndexError("pop index out of range");
                return o.splice(index, 1)[0];
              }
              if (o instanceof Set) {
                const first = o.values().next();
                if (first.done) throw new KeyError("pop from an empty set");
                o.delete(first.value);
                return first.value;
              }
              if (args.length === 0) throw new TypeError("dictionary pop needs a key");
              const key = args[0];
              if (!__nekoHas(o, key)) {
                if (args.length > 1) return args[1];
                throw new KeyError(String(key));
              }
              const value = o[__nekoSlot(o, key)];
              __nekoRemove(o, key);
              return value;
            }""", Helper.INDEX, Helper.EXC),
    SORT(0, 0, "a => { a.sort(__nekoCompare); return null; }", Helper.ORDER),
    KEYS(0, 0, "o => new __nekoDictView(o, 'keys')", Helper.VIEWS),
    VALUES(0, 0, "o => new __nekoDictView(o, 'values')", Helper.VIEWS),
    ITEMS(0, 0, "o => new __nekoDictView(o, 'items')", Helper.VIEWS),
    UPDATE(1, 1, """
            (o, values) => {
              if (o instanceof Set) {
                for (const item of __nekoIter(values)) o.add(item);
              } else {
                __nekoUpdate(o, values);
              }
              return null;
            }""", Helper.DICT),
    GET(1, 2, "(o, key, fallback = null) => __nekoHas(o, key) ? o[__nekoSlot(o, key)] : fallback"),
    ADD(1, 1, "(o, x) => { o.add(x); return null; }"),
    DISCARD(1, 1, "(o, x) => { o.delete(x); return null; }");

    private static final Map<String, PythonMethods> METHODS = new HashMap<>();
    static {
        for (var item : values()) METHODS.put(item.key, item);
    }

    static PythonMethods find(String name) { return METHODS.get(name); }

    final int min;
    final int max;
    final String key;
    final JsCode.Synthetic declaration;
    final Helper[] dependencies;

    PythonMethods(int min, int max, String fallback, Helper... dependencies) {
        this.min = min;
        this.max = max;
        this.key = name().toLowerCase(java.util.Locale.ROOT);
        this.declaration = new JsCode.Synthetic("const " + binding() + " = " + fallback + ";\n");
        this.dependencies = dependencies;
    }

    String binding() { return "__nekoMethod_" + key; }
}
