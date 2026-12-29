<!-- wiki-page: python-feature-support; locale: us -->

> **English** · [中文](python-feature-support_cn)

<a id="wiki-section-1"></a>
# Python feature support

This page lists the language features added in recent Python versions (3.8 through 3.14) and whether they work in NekoJS.

NekoJS converts Python code to JavaScript before running it, and supports only part of Python. For everyday syntax (functions, classes, comprehensions, f-strings and so on), see [Python scripts](python-scripts_us). This page answers one question: "I learned this in a recent Python version. Can I use it in NekoJS?"

Status values in the tables:

- **Works**: write it as usual.
- **Partly**: works with limits; see the notes.
- **No**: fails with an error, or gives a wrong result.
- **N/A**: interpreter, performance or standard library changes that don't affect scripts.

<a id="wiki-section-2"></a>
## Summary

- You can use parameter separators, dict merging, assignment expressions and common patterns. Probe reads annotations on exported functions.
- Async functions use JavaScript promises. Exception groups with `except*`, metaclasses and t-strings remain unsupported.
- Selected features of `math`, `json`, `typing`, `statistics`, `itertools` and `asyncio` are importable, including `from typing import List`. See [Python scripts](python-scripts_us) for supported functions.

<a id="wiki-section-3"></a>
## Python 3.8

| Feature | Example | Status | Notes |
|---|---|---|---|
| Walrus operator | `if (n := len(xs)) > 3:` | Yes | This can introduce `n` |
| Positional-only parameters | `def f(a, /, b):` | Yes | Supply parameters before `/` by position |
| f-string `=` for debugging | `f'{x=}'` | Yes | Produces `x=3` when `x` is 3 |

<a id="wiki-section-4"></a>
## Python 3.9

| Feature | Example | Status | Notes |
|---|---|---|---|
| Dict merge operators | `a \| b`, `a \|= b` | Yes | The right side wins on duplicate keys. `\|=` updates the left dict in place |
| Built-in generic annotations | `x: list[int] = []` | Works | The annotation is ignored |
| `str.removeprefix` / `removesuffix` | `s.removeprefix('a')` | Yes | Removes one exact prefix or suffix |

<a id="wiki-section-5"></a>
## Python 3.10

| Feature | Example | Status | Notes |
|---|---|---|---|
| `match` / `case` | `match x:` | Partly | Supports literals, `_`, captures, `\|`, sequences, nested dicts and `if` guards. Class patterns accept keywords, a single value for built-ins and positional attributes declared in `__match_args__` |
| Union type annotations | `def f(x: int \| str):` | Works | The annotation is ignored |
| Parenthesized context managers | `with (a as x, b as y):` | Yes | Managers exit in reverse order |

<a id="wiki-section-6"></a>
## Python 3.11

| Feature | Example | Status | Notes |
|---|---|---|---|
| Exception groups | `except* ValueError:` | No | Parse error |
| Exception notes | `e.add_note('...')` | No | |
| `Self` annotation | `def copy(self) -> Self:` | Works | The annotation is ignored |
| `asyncio.TaskGroup`, `tomllib` | | No | The bundled modules do not provide these APIs |

<a id="wiki-section-7"></a>
## Python 3.12

| Feature | Example | Status | Notes |
|---|---|---|---|
| `type` statement | `type Pair = tuple[int, int]` | Partly | Probe extracts the alias. No runtime type object is created |
| Type parameter syntax | `def first[T](xs):` | Partly | Type parameter declarations work without runtime checks |
| Relaxed f-strings | `f"{f"{x}"}"` | Partly | Same-quote nesting and comments inside fields work. Dynamic widths and debug fields also work |
| `@override` | `@override` | No | The bundled `typing` module does not define this decorator |

<a id="wiki-section-8"></a>
## Python 3.13

| Feature | Example | Status | Notes |
|---|---|---|---|
| Type parameter defaults | `class Box[T = int]:` | Partly | Parsed. Probe keeps the parameter name only |
| `@deprecated` | `@deprecated('use g')` | Partly | User-defined decorator factories work. This function is not bundled |
| New REPL, free-threaded builds | | N/A | |

<a id="wiki-section-9"></a>
## Python 3.14

| Feature | Example | Status | Notes |
|---|---|---|---|
| Template strings (t-strings) | `t'hello {name}'` | No | Parse error |
| Deferred annotation evaluation | | N/A | Annotations contribute to type information without evaluation at definition time |

<a id="wiki-section-10"></a>
## Other common features

These features affect function scope, asynchronous execution and class behavior.

| Syntax | Status | Notes |
|---|---|---|
| `async` / `await`, `async for`, `async with` | Partly | Calling an async function starts execution immediately and returns a promise |
| `global` / `nonlocal` | Yes | Declare inside a function before first use |
| `str.format` | Partly | Supports common positional, named, attribute, index and width fields |
| Multiple base classes | Partly | Python classes use C3 method resolution. Avoid replacing base methods after defining subclasses |

For the full list of unsupported syntax and alternatives, see [Python scripts](python-scripts_us).

<a id="wiki-section-11"></a>
## References

- [What's New in Python](https://docs.python.org/3/whatsnew/index.html): official release notes for each version.
- [PEP 572 — Assignment expressions (3.8)](https://peps.python.org/pep-0572/)
- [PEP 636 — match/case tutorial (3.10)](https://peps.python.org/pep-0636/)
- [PEP 654 — Exception groups and `except*` (3.11)](https://peps.python.org/pep-0654/)
- [PEP 695 — Type parameter syntax (3.12)](https://peps.python.org/pep-0695/)
- [PEP 701 — Formalized f-string syntax (3.12)](https://peps.python.org/pep-0701/)
- [PEP 750 — Template strings (3.14)](https://peps.python.org/pep-0750/)

<!-- wiki-nav -->

---

[Previous: Python scripts](python-scripts_us) · [Contents](Home) · [Next: Event reference](event-reference_us)
