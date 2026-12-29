<!-- wiki-page: python-scripts; locale: us -->

> **English** · [中文](python-scripts_cn)

<a id="wiki-section-1"></a>
# Python scripts

Python support is built into NekoJS. Put a `.py` file in a script folder and it loads just like a `.js` file.

You don't need to install Python, and you don't need to `pip install` anything. NekoJS converts your Python code to JavaScript and runs it on Graal. Ordinary Bindings such as `Item` remain available directly. Java plugin and native Event Groups are available through modules. The recipe example below uses a local JavaScript bridge.

NekoJS supports a subset of Python syntax, built-ins and libraries. Scripts run on GraalJS. You cannot install pip packages or use CPython native extensions directly.

<a id="wiki-section-2"></a>
## Your first Python script

Create `nekojs/server_scripts/hello.py`:

```python
from nekojs import *

print('Hello from Python!')
```

Run `/nekojs reload server`, then open `logs/nekojs/server.log` to see the line. Output from `print` goes to the log for that script type.

You can put `.py` files in any of the four script folders. They take effect the same way as `.js` files. Use `/nekojs reload server` for server scripts and restart the game for startup scripts. See [Script basics](script-basics_us).

<a id="wiki-section-3"></a>
## Setting up code completion

To get completion in VS Code, do three things:

1. Run `/nekojs probe python` in game. By default, Probe writes Python declaration files for your editor to `.neko_probe/python/` in the game folder. Plain `/nekojs probe` only generates TypeScript declarations. `/nekojs probe all` generates both.
2. Add `from nekojs import *` at the top of every `.py` file.
3. Install the Python extension and Pylance in VS Code, then open the game folder, `nekojs/`, or one of the script folders as your workspace.

The import can take either of these forms:

```python
from nekojs import *

# or import only the names you use
from nekojs import Item
```

This line exists only for your editor. NekoJS removes it when converting the code, because the bindings already exist at runtime. A script without it still runs, but the editor won't recognize ordinary Binding names like `Item`. This editor-only import does not load an event module or create an Event Group global.

Don't write `import nekojs`, and don't rename with `as` (for example `from nekojs import Item as I`). NekoJS only removes the `from nekojs import ...` form. `import nekojs` is treated as importing a file called `nekojs` and fails; the compiler rejects aliases on editor-only imports.

If completion still doesn't work, check these in order:

- Does the Python output folder exist? The default is `.neko_probe/python/`. If you changed `baseDir` or `languages.python.outputDir`, check the configured folder. If it is missing, run `/nekojs probe python` again.
- Is the import line at the top of the file?
- Is VS Code open on the game folder, `nekojs/`, or a script folder itself, rather than a folder above them? Probe writes `pyrightconfig.json` and `.vscode/settings.json` only into those folders.
- After adding a new subfolder with `.py` files, or installing new mods, run `/nekojs probe python` again.

For configuration details, see [Probe type generation](probe-type-generation_us).

<a id="wiki-section-4"></a>
## A practical example

Create `nekojs/server_scripts/event_bridge.js` first. This JavaScript file re-exports the Event Group from `nekojs:event/versioned`.

```javascript
// nekojs/server_scripts/event_bridge.js
export { ServerEvents } from "nekojs:event/versioned";
```

Then create `recipes.py` in the same folder. The first import helps your editor with code completion. The second loads the Event Group at runtime.

```python
from nekojs import *
from event_bridge import ServerEvents

STICK_SOURCES = {
    'minecraft:cobblestone': 4,
    'minecraft:bamboo': 2,
}

def add_recipes(event):
    event.remove({'output': 'minecraft:stick'})
    for item, count in STICK_SOURCES.items():
        event.shapeless(f'{count}x minecraft:stick', [item])

ServerEvents.recipes(add_recipes)
```

Save both files and run `/nekojs reload server`. This example removes the existing stick recipes and adds one for cobblestone and one for bamboo. A callback can be a normal `def` function or a `lambda`. Use `def` when the logic spans several lines.

<a id="wiki-section-5"></a>
## Common patterns

Everything below works as written.

<a id="wiki-section-6"></a>
### Functions

Default arguments, `*args` and `**kwargs` work. Call `def f(a, /, *, b)` as `f(1, b=2)`.

```python
def greet(name, prefix='Hello'):
    return f'{prefix}, {name}!'

def total(*nums):
    return sum(nums)

def describe(name, **opts):
    color = opts.get('color', 'white')
    return f'{name} ({color})'

print(greet('NekoJS'))              # Hello, NekoJS!
print(total(1, 2, 3))               # 6
print(describe('gem', color='red')) # gem (red)
```

Use keyword arguments such as `greet(name='x')` for local Python functions and methods. The function selected at runtime raises `TypeError` for duplicate values, missing required arguments or unknown names without `**kwargs`. Use positional arguments for imported functions and Java objects. Built-ins support `print(sep=...)`, `sorted(key=..., reverse=...)`, `min(key=..., default=...)` and `max(key=..., default=...)`.

Defaults are evaluated once from left to right when the definition runs. A default list is shared across calls. To create a fresh list each time, use `None` as the default and build the list inside the function.

<a id="wiki-section-7"></a>
### Classes

`__init__`, inheritance, `super()`, `@staticmethod`, `@classmethod`, `@property` and `__str__` are supported:

```python
class Counter:
    def __init__(self, start=0):
        self.value = start

    def add(self, n):
        self.value += n
        return self

    @property
    def doubled(self):
        return self.value * 2

    def __str__(self):
        return f'Counter({self.value})'

class LoudCounter(Counter):
    def add(self, n):
        print('adding', n)
        return super().add(n)

c = LoudCounter(5).add(3)
print(c, c.doubled)   # Counter(8) 16
```

Keep these rules in mind when defining a class.

- Python base classes use C3 method resolution. Call `super()` to reach the next implementation.
- To make a `value` property writable, define another method named `value` and decorate it with `@value.setter`.
- Assigning `x = 5` in the class body creates a shared class attribute. Read it as `C.x` or `self.x`. Assigning to `self.x` affects the current instance only.
- Use `cls(...)` inside a `@classmethod` to create an instance of the calling class, including a subclass.

<a id="wiki-section-8"></a>
### String formatting

f-strings support the usual format specs:

```python
price = 3.14159
print(f'{price:.2f}')      # 3.14
print(f'{255:x}')          # ff
print(f'{42:05d}')         # 00042
print(f'{"hi":>6}|')       #     hi|
print(f'{1234567:,}')      # 1,234,567
print(f'{0.25:.0%}')       # 25%
print('%s has %d items' % ('box', 3))
```

You can also use `format(x, '.2f')`, `%` formatting, `'{:03d}'.format(12)`, `f'{x=}'` and dynamic widths such as `f'{x:{width}}'`.

<a id="wiki-section-9"></a>
### Comprehensions and generators

```python
evens = [n for n in range(10) if n % 2 == 0]
pairs = [(i, j) for i in range(2) for j in range(2) if i != j]
lengths = {name: len(name) for name in ['oak', 'birch']}

def squares(n):
    for i in range(n):
        yield i * i

print(list(squares(4)))                    # [0, 1, 4, 9]
print(sum(x for x in squares(4) if x > 1)) # 13
```

List, dict and set comprehensions, nested `for` clauses, `yield`, `yield from` and generator expressions all work. Function generators support `send`, `throw` and `close`. Use `[*row for row in rows]` to flatten rows into a list.

<a id="wiki-section-10"></a>
### Exceptions

```python
def parse_count(text):
    try:
        n = int(text)
        if n < 0:
            raise ValueError('count must not be negative')
        return n
    except ValueError as e:
        print('bad count:', e.message)
        return 0
    finally:
        print('checked', text)
```

You can use multiple `except` clauses, `except (A, B)`, `else` and `finally`. Catch a base class such as `LookupError` to handle errors such as `KeyError`. Use `str(e)` for the message. A bare `raise` rethrows the active exception or raises `RuntimeError` if there is none.

<a id="wiki-section-11"></a>
### match / case

```python
def describe(point):
    match point:
        case [0, 0]:
            return 'origin'
        case [x, 0]:
            return f'on x axis at {x}'
        case {'id': item_id}:
            return f'item {item_id}'
        case _:
            return 'something else'
```

Patterns support literals, `_`, captures, `|`, sequences with `*rest`, nested dict patterns and `if` guards. Use `case Point(x=0):` to match an attribute. If the class defines `__match_args__ = ('x', 'y')`, you can also use `case Point(0, y):`. Built-ins support forms such as `case int(n):`. Captures are bound before the guard runs. Use `case [a, b] as pair:` to keep the full subject or `case Keys.ID:` to compare a named constant.

<a id="wiki-section-12"></a>
### with and decorators

```python
class Timer:
    def __enter__(self):
        print('start')
        return self

    def __exit__(self, exc_type, exc, tb):
        print('stop')

with Timer() as t:
    print('working')

def double(fn):
    def wrapped(x):
        return fn(x) * 2
    return wrapped

@double
def base(x):
    return x + 1

print(base(20))   # 42
```

A `with` manager must define `__enter__` and `__exit__`. Managers exit in reverse order of entry. On success `__exit__` receives three `None` values. On failure it receives the exception type, the exception and `None`. Return a truthy value to suppress the exception. Decorators can use `@double`, `@pkg.helper` or `@deco(1)`.

<a id="wiki-section-13"></a>
## Importing between files

A `.py` file can import other `.py` or `.js` files from the script folder. Every function, class and variable defined at the top level of a file can be imported.

```python
# server_scripts/lib/kits.py
def make_kit(name, items):
    return {'name': name, 'items': items}
```

```python
# server_scripts/main.py
from lib.kits import make_kit

kit = make_kit('starter', ['minecraft:bread'])
```

Rules:

- Local module paths are relative to the current file. `foo` is `foo.py` (or `foo.js`) in the same folder, and `lib.kits` is `lib/kits.py`.
- Imports can appear at module scope or inside functions. An import after other statements loads the module when execution reaches that line. `from counter import value` binds the current value. To see later assignments to `value`, use `import counter` and read `counter.value`.
- `from .foo import x` resolves from this directory. `from ..foo import x` resolves from its parent within the allowed script root. List names explicitly except in `from nekojs import *`.
- You can import a local Python class directly. After `from models import Point`, call `Point(3)`.
- Import selected functions directly from `math`, `json`, `typing`, `statistics`, `itertools` and `asyncio`. Built-in names take precedence. Use a relative import for a local file of the same name. Run `/nekojs probe python` to see the corresponding module declarations under `nekojs.modules.python`.

**Importing registered modules.** Imports under `nekojs.modules` load a module at runtime. Here is an example using `node:path`.

```python
from nekojs.modules.node.path import join

print(join("data", "recipes"))
```

A mod that registers `example:geometry` exposes it at `nekojs.modules.example.geometry`. When the frontend identifies `Point` as a constructor-only class, you can call `Point(3)` after importing it. If a value supports both calls and construction, Python uses an ordinary call. Run `/nekojs probe python` to see the exports and import paths. Path components containing punctuation or reserved names are escaped.

Ordinary global bindings such as `Item` need no runtime import. Java plugin and native Event Groups require a module import. You can use the local JavaScript bridge above.

<a id="wiki-section-14"></a>
## Support at a glance

| Syntax | Works? | Notes |
|---|---|---|
| `if` / `elif` / `else`, `for`, `while`, `for ... else` | Yes | |
| `def`, default arguments, `*args`, `**kwargs`, `lambda` | Yes | Defaults are evaluated once when the definition runs |
| `class`, `super()`, `@staticmethod` / `@classmethod` / `@property` | Yes | Supports multiple Python bases |
| Comprehensions, generators, `yield` / `yield from` | Yes | |
| f-strings, `%` formatting, `format()` | Yes | Common `str.format` fields also work |
| `try` / `except` / `else` / `finally`, `raise` | Yes | `raise ... from ...` stores the cause in `e.cause` |
| `match` / `case` | Partly | See above |
| `with`, decorators | Yes | Supports parenthesized managers and decorator factories |
| Slices `xs[1:3]`, `xs[::-1]`, `xs[-1]` | Yes | Assign to list slices or remove them with `del xs[1::2]` |
| `a, b = b, a`, `a = b = 0`, `+=` and similar | Yes | Each unpacking level can have one starred target, as in `a, *rest = xs` |
| Walrus operator `:=` | Yes | Can introduce a new variable |
| `assert`, `del x`, `del d[k]`, `del obj.attr` | Yes | You cannot delete imported bindings |
| Type annotations `x: int = 5`, `-> str` | Yes | Probe reads them without runtime type checks |
| `import` / `from ... import ...` | Yes | Files in script folders and registered modules |

<a id="wiki-section-15"></a>
## Built-in functions and methods

These built-in functions are available:

`range`, `len`, `print`, `abs`, `min`, `max`, `sum`, `round`, `divmod`, `pow`, `str`, `int`, `float`, `bool`, `list`, `dict`, `set`, `tuple`, `frozenset`, `sorted`, `reversed`, `enumerate`, `zip`, `map`, `filter`, `any`, `all`, `ord`, `chr`, `hex`, `oct`, `bin`, `repr`, `format`, `isinstance`, `type`, `callable`, `getattr`, `hasattr`, `setattr`, `delattr`, `iter`, `next`, `hash`, `frozendict`, `sentinel`.

Anything not on this list (such as `input`, `open`, `eval` or `id`) is not available.

These common methods are converted to their JavaScript equivalents automatically:

| Type | Supported methods |
|---|---|
| String | `upper` `lower` `strip` `lstrip` `rstrip` `find` `rfind` `index` `count` `replace` `split` `join` `startswith` `endswith` `ljust` `rjust` `zfill` `casefold` `removeprefix` `removesuffix` `format` |
| List | `append` `extend` `insert` `remove` `pop` `sort` `reverse` `copy` |
| Dict | `get` `keys` `values` `items` `update` `pop` `copy` |
| Set | `add` `discard` `remove` `pop` `copy` `update` |

`strip('-_')` removes selected characters from both ends. `casefold()` covers common mappings and can differ from CPython for some characters.

`d.get(key(), fallback())` calls `key()` and then `fallback()` once each, even when the key exists. To compute a default only for a missing key, save the key as `k` and use `d[k] if k in d else fallback()`.

`xs += [2]` extends the original list. `xs.sort()` sorts it in place and returns `None`. Use `xs + [2]` or `sorted(xs)` to create a new list. Tuples are immutable. `t += (2,)` binds `t` to a new tuple.

`a | b` creates a dict and `a |= b` updates the original. The right side wins on duplicate keys. `list(d)` and `iter(d)` visit keys in insertion order. Views from `keys()`, `values()` and `items()` reflect changes. To add or delete keys during iteration, loop over a snapshot from `list(d)`. Sets support `|`, `&`, `-`, `^` and their in-place forms.

For lists and plain dicts, `==` compares contents recursively and `is` checks identity. String lengths, indices and slices count Unicode code points. With `i = -1`, `'🍊x'[i]` yields `'x'`. `round(2.5)` gives `2` because ties round to even.

`range` produces numbers on demand. Slicing it gives another `range`. `map`, `filter`, `enumerate` and `zip` return iterators. You can resume an iterator after `any` or `all` stops early. After exhaustion, `next(it)` raises `StopIteration` and `next(it, None)` returns `None`. `map` accepts multiple iterables. `zip(..., strict=True)` raises `ValueError` on unequal lengths.

<a id="wiki-section-16"></a>
## Differences from standard Python

The code finally runs as JavaScript, so these cases give different results from Python:

| Code | Difference | What to do |
|---|---|---|
| Dict keys | A Python dict distinguishes numeric keys from string keys. JavaScript objects and JSON can lose this distinction | Prefer string keys when exporting data to JavaScript or JSON |
| Lists and tuples | Both reach JavaScript as arrays. The array for a tuple is frozen | Check `isinstance(x, tuple)` in Python. Copy with `list(x)` before making changes |
| Set elements and dict keys | Equal tuples are interchangeable. Lists, dicts and mutable sets cannot be keys | Keep `__eq__` and `__hash__` consistent for custom classes |
| `int` and `float` | Small integers and floats share the JavaScript number representation. Across a function or module boundary, `2.0` can be treated as an integer | For a fixed decimal place, use `f'{value:.1f}'` |
| Large integers | Integers outside the safe range use JavaScript `BigInt`. Literal length, powers and shifts have limits | Check the range or use strings for JSON and APIs that only accept ordinary numbers |
| Assigning to an outer variable in a function | Assignment creates a local by default | Use `global` for module variables and `nonlocal` for enclosing function variables |
| `print(..., end='')` | `end` is ignored; every call ends the line | Build the string first, then print it |

`True`, `False` and `None` work as usual. Empty lists, dicts and strings count as false in `if`, just like in Python. Custom objects use `__bool__`, falling back to `__len__`. Calling an `async def` starts execution immediately. `await` accepts promises. You can also use `async for` and `async with`.

<a id="wiki-section-17"></a>
## Unsupported syntax

| Syntax | Alternative |
|---|---|
| `asyncio.TaskGroup` | Coordinate asynchronous operations with promises |
| Metaclasses | Use class decorators |
| `from X import *` (except `nekojs`) | List the names you import |
| `import nekojs`, `from nekojs import X as Y` | Use `from nekojs import *` or an unaliased `from nekojs import X` |
| `except*` | Handle ordinary exceptions separately |
| t-strings | Use f-strings for immediate formatting |
| Matrix multiplication `@` on lists | Implement `__matmul__` on a custom type |
| `b'...'` byte strings and complex numbers | Handle these in a JavaScript module |
| Missing libraries and functions | `math` includes `sqrt`, `gcd` and `isqrt`. `json` supports single-argument `loads` and `dumps`. `typing` supports common annotation names and `cast`. `statistics` supplies means, medians and modes. `itertools` includes `chain` and `islice`. `asyncio.sleep` uses the script timer queue and `asyncio.gather` returns results in input order. Plugins can supply additional modules |

<a id="wiki-section-18"></a>
## Script properties

`.py` files can't set script properties such as `priority` or `after` yet. NekoJS reads only `//` comments at the start of a file, and `//` is a syntax error in Python. `# priority: 10` is not read. If you need to control load order, put that logic in a `.js` file. See [Script properties](script-properties_us).

<a id="wiki-section-19"></a>
## Reading errors

When your Python code has a mistake, the error shows the file, line and column:

```text
python transpile failed in server_scripts/foo.py: python parse error at line 12, col 5: ...
```

Run `/nekojs error` or check `logs/nekojs/<type>.log`. A runtime error mapped to your `.py` file can identify the failing call or operator. For example, `print(10 / 0)` points at the `/` in column 10. Generated helpers have no source location of their own.

<a id="wiki-section-20"></a>
## Known issues

- The traceback argument to `__exit__` is always `None`. Use the NekoJS error log to locate failures.
- A name defined inside a branch only gets a value when that branch runs. Assign exported names on every path.

<a id="wiki-section-21"></a>
## Next steps

- [Script basics](script-basics_us): script types, reloading, and finding errors.
- [Python feature support](python-feature-support_us): which features from recent Python versions work.
- [Global bindings](global-bindings_us): ready-to-use tools such as `Item` and `Text`.
- [Probe type generation](probe-type-generation_us): generating completion files and editor setup.
- [FAQ](faq_us): check here first when something goes wrong.

<!-- wiki-nav -->

---

[Previous: Data, state and persistence](data-and-state_us) · [Contents](Home) · [Next: Python feature support](python-feature-support_us)
