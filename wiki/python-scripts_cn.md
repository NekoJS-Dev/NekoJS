<!-- wiki-page: python-scripts; locale: cn -->

> **中文** · [English](python-scripts_us)

<a id="wiki-section-1"></a>
# Python 脚本

NekoJS 本体内置了 Python 支持。把 `.py` 文件放进脚本目录，它就会和 `.js` 一样被加载。

不需要安装 Python，也不需要 `pip install` 任何东西。NekoJS 会先把 Python 代码转成 JavaScript，再交给 Graal 执行。普通 Binding（例如 `Item`）仍可直接使用。Java 插件和原生事件组通过模块提供，下文的配方示例使用本地 JavaScript 桥接文件。

NekoJS 支持 Python 的部分语法、内置函数与常用库。脚本由 GraalJS 执行，不能直接安装 pip 包或使用 CPython 原生扩展。

<a id="wiki-section-2"></a>
## 第一个 Python 脚本

新建 `nekojs/server_scripts/hello.py`：

```python
from nekojs import *

print('Hello from Python!')
```

执行 `/nekojs reload server`，然后打开 `logs/nekojs/server.log`，就能看到这行输出。`print` 的内容会写进对应脚本类型的日志。

四个脚本目录都可以放 `.py`，生效方式和 `.js` 一样。服务端脚本用 `/nekojs reload server`，启动脚本要重启游戏。见 [脚本基础](script-basics_cn)。

<a id="wiki-section-3"></a>
## 开启代码补全

想在 VS Code 里得到补全，需要做三件事：

1. 在游戏里执行 `/nekojs probe python`。默认情况下，Probe 把供编辑器使用的 Python 声明文件写到游戏目录下的 `.neko_probe/python/`。单独执行 `/nekojs probe` 只会生成 TypeScript 声明。`/nekojs probe all` 会同时生成两种。
2. 在每个 `.py` 文件顶部写 `from nekojs import *`。
3. 在 VS Code 里装好 Python 扩展和 Pylance，然后打开游戏目录、`nekojs/` 或某个脚本目录作为工作区。

导入可以写成下面两种之一：

```python
from nekojs import *

# 或者只导入用到的名字
from nekojs import Item
```

这一行只是给编辑器看的。NekoJS 转换代码时会把它直接去掉，运行时的绑定本来就存在。所以不写它脚本也能跑，只是编辑器不认识 `Item` 等普通 Binding。这个编辑器专用导入不会加载事件模块，也不会创建事件组全局。

不要写成 `import nekojs`，也不要用 `as` 起别名（比如 `from nekojs import Item as I`）。NekoJS 只会去掉 `from nekojs import ...` 这种写法。`import nekojs` 会被当成导入一个叫 `nekojs` 的文件而报错；对编辑器导入起别名会在编译时直接报错。

还是没有补全时，按顺序检查：

- Python 输出目录是否存在。默认目录是 `.neko_probe/python/`。如果改过 `baseDir` 或 `languages.python.outputDir`，请检查实际输出目录。目录不存在时，重新执行 `/nekojs probe python`。
- 文件顶部是否有上面那行导入。
- VS Code 打开的是不是游戏目录、`nekojs/` 或脚本目录本身，而不是它们的上一级文件夹。probe 只在这些目录里写了 `pyrightconfig.json` 和 `.vscode/settings.json`。
- 新建了放 `.py` 的子文件夹，或者加了新模组之后，再执行一次 `/nekojs probe python`。

更多配置细节见 [Probe 类型生成](probe-type-generation_cn)。

<a id="wiki-section-4"></a>
## 一个实际的例子

先创建 `nekojs/server_scripts/event_bridge.js`。这个 JavaScript 文件从 `nekojs:event/versioned` 导出事件组。

```javascript
// nekojs/server_scripts/event_bridge.js
export { ServerEvents } from "nekojs:event/versioned";
```

再创建同一目录下的 `recipes.py`。第一条导入给编辑器提供补全，第二条导入在运行时加载事件组。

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

保存这两个文件，执行 `/nekojs reload server`。示例会移除原来的木棍配方，再添加圆石和竹子两种配方。回调可以是普通的 `def` 函数，也可以是 `lambda`。写多行逻辑时用 `def` 更清楚。

<a id="wiki-section-5"></a>
## 常用写法

下面这些写法都可以直接用。

<a id="wiki-section-6"></a>
### 函数

默认参数、`*args`、`**kwargs` 都支持。`def f(a, /, *, b)` 要用 `f(1, b=2)` 调用。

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

本文件中的 Python 函数和方法可以用 `greet(name='x')` 这样的关键字调用。运行时按实际调用的函数检查参数。重复传值、漏传必需参数，或传入 `**kwargs` 未接收的未知参数时，会抛出 `TypeError`。导入的函数和 Java 对象请用位置参数。内置函数支持 `print(sep=...)`、`sorted(key=..., reverse=...)`、`min(key=..., default=...)` 和 `max(key=..., default=...)`。

默认值在执行函数定义时从左到右计算一次。如果默认值是列表，多次调用会共用同一个列表。需要独立列表时，用 `None` 作默认值，并在函数内新建列表。

<a id="wiki-section-7"></a>
### 类

支持 `__init__`、继承、`super()`、`@staticmethod`、`@classmethod`、`@property` 和 `__str__`：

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

定义类时要注意以下几点。

- 多个 Python 父类按 C3 顺序查找方法。用 `super()` 调用下一个实现。
- 给 `@property` 定义的属性添加同名方法并标记 `@value.setter`，即可为 `value` 赋值。
- 在类体里写 `x = 5` 会创建共享的类属性。用 `C.x` 或 `self.x` 读取。给 `self.x` 赋值只会修改当前实例。
- 在 `@classmethod` 里可以用 `cls(...)` 创建实例。通过子类调用时，返回的是子类实例。

<a id="wiki-section-8"></a>
### 字符串格式化

f-string 支持常用的格式说明：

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

也支持 `format(x, '.2f')`、`%` 格式化、`'{:03d}'.format(12)`、`f'{x=}'` 和动态宽度 `f'{x:{width}}'`。

<a id="wiki-section-9"></a>
### 推导式和生成器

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

列表、字典、集合推导式，多层 `for`，`yield`、`yield from` 和生成器表达式都支持。函数生成器支持 `send`、`throw` 和 `close`。`[*row for row in rows]` 把多行展开成一个列表。

<a id="wiki-section-10"></a>
### 异常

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

支持多个 `except`、`except (A, B)`、`else` 和 `finally`。可以按基类捕获异常，例如 `except LookupError` 能捕获 `KeyError`。`str(e)` 返回异常消息。处理异常时，裸 `raise` 会重新抛出当前异常。如果没有正在处理的异常，就会抛出 `RuntimeError`。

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

支持字面量、`_`、捕获、`|`、带 `*rest` 的序列模式、嵌套字典模式和 `if` 守卫。类模式可以写成 `case Point(x=0):`。如果类定义了 `__match_args__ = ('x', 'y')`，还可以写 `case Point(0, y):`。内置类型支持 `case int(n):` 等写法。守卫求值前已绑定捕获的名字。还可以用 `case [a, b] as pair:` 保留完整对象，或用 `case Keys.ID:` 比较已定义的常量。

<a id="wiki-section-12"></a>
### with 和装饰器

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

`with` 要求对象实现 `__enter__` 和 `__exit__`。成功进入的上下文按相反顺序退出。正常退出时 `__exit__` 接收三个 `None`，异常退出时接收异常类型、异常对象和 `None`。返回真值可以抑制异常。装饰器可写成 `@double`、`@pkg.helper` 或 `@deco(1)`。

<a id="wiki-section-13"></a>
## 在文件之间导入

`.py` 文件可以导入同一目录下的其他 `.py` 或 `.js` 文件。每个文件顶层定义的函数、类和变量都可以被导入。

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

规则：

- 本地模块的路径相对当前文件。`foo` 就是同目录的 `foo.py`（或 `foo.js`），`lib.kits` 就是 `lib/kits.py`。
- `import` 可以写在模块顶层和函数内。写在其他语句之后的导入会在执行到该行时加载模块。`from counter import value` 绑定导入时的值。要读取模块后续赋给 `value` 的新值，请用 `import counter` 和 `counter.value`。
- `from .foo import x` 从当前目录加载。`from ..foo import x` 从上一级目录加载，仍受脚本目录边界限制。除 `from nekojs import *` 外，请列出具体名字。
- 可以直接导入本地 Python 文件中定义的类，写 `from models import Point` 后调用 `Point(3)`。
- 可直接导入 `math`、`json`、`typing`、`statistics`、`itertools` 和 `asyncio` 的常用功能。内置名称优先，同名本地文件可用相对导入。执行 `/nekojs probe python` 可查看 `nekojs.modules.python` 下对应的模块声明。

**加载插件注册的模块**　`nekojs.modules` 下的导入会在运行时加载模块。比如，`node:path` 可以这样使用。

```python
from nekojs.modules.node.path import join

print(join("data", "recipes"))
```

模组注册的 `example:geometry` 对应 `nekojs.modules.example.geometry`。如果前端识别到 `Point` 是只能构造的类，导入后可直接调用 `Point(3)`。同一导出既能普通调用又能构造时，Python 使用普通调用。执行 `/nekojs probe python` 可以查看这些模块的导出和导入路径。含特殊字符或关键字的路径分段会转义。

`Item` 等普通全局 Binding 不需要运行时导入。Java 插件和原生事件组通过模块导入，可使用上面的本地 JavaScript 桥接。

<a id="wiki-section-14"></a>
## 支持情况一览

| 写法 | 能用吗 | 说明 |
|---|---|---|
| `if` / `elif` / `else`、`for`、`while`、`for ... else` | 能 | |
| `def`、默认参数、`*args`、`**kwargs`、`lambda` | 能 | 默认值在执行定义时求值一次 |
| `class`、`super()`、`@staticmethod` / `@classmethod` / `@property` | 能 | 支持多个 Python 父类 |
| 推导式、生成器、`yield` / `yield from` | 能 | |
| f-string、`%` 格式化、`format()` | 能 | 也支持常用的 `str.format` 字段 |
| `try` / `except` / `else` / `finally`、`raise` | 能 | `raise ... from ...` 的原因保存在 `e.cause` 中 |
| `match` / `case` | 部分 | 见上文 |
| `with`、装饰器 | 能 | 支持带括号的上下文管理器和带参数的装饰器 |
| 切片 `xs[1:3]`、`xs[::-1]`、`xs[-1]` | 能 | 可给列表切片赋值，也可以用 `del xs[1::2]` 删除 |
| `a, b = b, a`、`a = b = 0`、`+=` 等 | 能 | 每层解包可以有一个星号目标，如 `a, *rest = xs` |
| 海象运算符 `:=` | 能 | 可以直接引入新变量 |
| `assert`、`del x`、`del d[k]`、`del obj.attr` | 能 | 不能删除导入的绑定 |
| 类型注解 `x: int = 5`、`-> str` | 能 | 供 Probe 提取，不做运行时类型检查 |
| `import` / `from ... import ...` | 能 | 支持脚本目录中的文件和已注册的模块 |

<a id="wiki-section-15"></a>
## 内置函数和方法

这些内置函数可以用：

`range`、`len`、`print`、`abs`、`min`、`max`、`sum`、`round`、`divmod`、`pow`、`str`、`int`、`float`、`bool`、`list`、`dict`、`set`、`tuple`、`frozenset`、`sorted`、`reversed`、`enumerate`、`zip`、`map`、`filter`、`any`、`all`、`ord`、`chr`、`hex`、`oct`、`bin`、`repr`、`format`、`isinstance`、`type`、`callable`、`getattr`、`hasattr`、`setattr`、`delattr`、`iter`、`next`、`hash`、`frozendict`、`sentinel`。

不在这个列表里的（比如 `input`、`open`、`eval`、`id`）都不能用。

下面这些常用方法会自动转换成 JavaScript 的对应写法：

| 类型 | 支持的方法 |
|---|---|
| 字符串 | `upper` `lower` `strip` `lstrip` `rstrip` `find` `rfind` `index` `count` `replace` `split` `join` `startswith` `endswith` `ljust` `rjust` `zfill` `casefold` `removeprefix` `removesuffix` `format` |
| 列表 | `append` `extend` `insert` `remove` `pop` `sort` `reverse` `copy` |
| 字典 | `get` `keys` `values` `items` `update` `pop` `copy` |
| 集合 | `add` `discard` `remove` `pop` `copy` `update` |

`strip('-_')` 会从两端移除指定字符。`casefold()` 支持常用大小写映射，少数字符与 CPython 存在差异。

`d.get(key(), fallback())` 先调用 `key()`，再调用 `fallback()`，各一次。即使键存在，也会调用 `fallback()`。如果只想在缺少键时计算默认值，先把键存到 `k`，再写 `d[k] if k in d else fallback()`。

`xs += [2]` 会扩展原列表，`xs.sort()` 会原地排序并返回 `None`。需要新列表时用 `xs + [2]` 或 `sorted(xs)`。元组是只读的，`t += (2,)` 会让 `t` 指向新元组。

`a | b` 创建新字典，`a |= b` 更新原字典，重复键采用右侧的值。`list(d)` 和 `iter(d)` 按插入顺序遍历键。`keys()`、`values()` 和 `items()` 会反映后续修改。遍历时要增删键，请先用 `list(d)` 复制键。集合支持 `|`、`&`、`-`、`^` 及其原地运算。

列表和普通字典的 `==` 会递归比较内容，`is` 判断对象身份。字符串的长度、索引和切片按 Unicode 码点计算。`i = -1` 时，`'🍊x'[i]` 得到 `'x'`。`round(2.5)` 得到 `2`，正好在中间时向偶数舍入。

`range` 按需生成数值，切片仍是 `range`。`map`、`filter`、`enumerate` 和 `zip` 返回迭代器。`any` 和 `all` 短路后仍可继续读取同一迭代器。耗尽时，`next(it)` 抛出 `StopIteration`，`next(it, None)` 返回 `None`。`map` 可接收多个可迭代对象。`zip(..., strict=True)` 遇到长度不一致时抛出 `ValueError`。

<a id="wiki-section-16"></a>
## 和标准 Python 不一样的地方

代码最终以 JavaScript 运行，下面这些地方结果会和 Python 不同：

| 写法 | 区别 | 建议 |
|---|---|---|
| 字典键 | Python 字典区分数字键和字符串键。JavaScript 对象和 JSON 无法完整保留这种区别 | 传给其他语言或写入 JSON 时优先使用字符串键 |
| 列表和元组 | 传到 JavaScript 时，两者都是数组。元组对应的数组被冻结 | 用 `isinstance(x, tuple)` 判断元组。需要修改时用 `list(x)` 复制 |
| 集合成员和字典键 | 等值元组可互换。列表、字典和可变集合不可用作键 | 自定义类需同时实现一致的 `__eq__` 和 `__hash__` |
| `int` 和 `float` | 小整数和浮点数共享 JavaScript 数值表示。跨函数或模块时，`2.0` 可能会被识别为整数 | 需要固定的小数位时用 `f'{value:.1f}'` |
| 大整数 | 超过 `2^53 - 1` 的整数运算会使用 JavaScript `BigInt`。字面量长度、幂和位移存在上限 | 写入 JSON 或调用仅接收普通数字的接口前，先确认范围或转换成字符串 |
| 函数里给外层变量赋值 | 默认新建局部变量 | 用 `global` 修改模块变量，用 `nonlocal` 修改外层函数变量 |
| `print(..., end='')` | `end` 被忽略，每次都换行 | 先拼好字符串再打印 |

`True` / `False` / `None` 照常使用。空列表、空字典、空字符串在 `if` 里都按假处理，和 Python 一样。自定义对象优先使用 `__bool__` 判断真假，其次使用 `__len__`。`async def` 会立即开始执行，`await` 可等待 Promise。支持 `async for` 和 `async with`。

<a id="wiki-section-17"></a>
## 不支持的写法

| 写法 | 替代办法 |
|---|---|
| `asyncio.TaskGroup` | 使用 Promise 协调异步操作 |
| 元类 | 用类装饰器 |
| `from X import *`（`nekojs` 除外） | 写出要导入的名字 |
| `import nekojs`、`from nekojs import X as Y` | 用 `from nekojs import *` 或不带别名的 `from nekojs import X` |
| `except*` | 分别捕获普通异常 |
| t-string | 直接格式化时使用 f-string |
| 对内置列表使用矩阵乘 `@` | 为自己的类型实现 `__matmul__` |
| `b'...'` 字节串、复数 | 在 JavaScript 模块中处理 |
| 未提供的库和接口 | `math` 有 `sqrt`、`gcd`、`isqrt` 等函数，`json` 支持单参数 `loads` 和 `dumps`，`typing` 支持常用注解名和 `cast`。`statistics` 提供均值、中位数和众数，`itertools` 提供 `chain`、`islice` 等迭代工具。`asyncio.sleep` 使用脚本计时器，`asyncio.gather` 按传入顺序返回结果。其他功能可用插件模块补充 |

<a id="wiki-section-18"></a>
## 脚本属性

`.py` 文件目前不能设置 `priority`、`after` 等脚本属性。NekoJS 只读取文件开头的 `//` 注释，而 `//` 在 Python 里是语法错误；写成 `# priority: 10` 则不会被读取。需要控制加载顺序时，把这部分逻辑放进 `.js` 文件。见 [脚本属性](script-properties_cn)。

<a id="wiki-section-19"></a>
## 报错怎么看

Python 写错时，错误信息会写明文件和行列号：

```text
python transpile failed in server_scripts/foo.py: python parse error at line 12, col 5: ...
```

执行 `/nekojs error` 或查看 `logs/nekojs/<类型>.log`。运行时错误映射到 `.py` 文件时，会优先标出出错的调用或运算符。例如 `print(10 / 0)` 指向第 10 列的 `/`。没有对应源码的辅助代码不会占用其他语句的位置。

<a id="wiki-section-20"></a>
## 已知问题

- 上下文管理器的 `__exit__` 收到的回溯参数始终是 `None`。需要定位异常时，请查看 NekoJS 错误日志。
- 仅在某个分支内定义的名字，只有该分支执行后才有值。需要导出的名字建议在所有分支里都赋值。

<a id="wiki-section-21"></a>
## 接下来

- [脚本基础](script-basics_cn)：脚本类型、reload、出错了怎么查。
- [Python 特性清单](python-feature-support_cn)：新版本 Python 的各项特性能不能用。
- [全局绑定](global-bindings_cn)：可以直接使用的 `Item`、`Text` 等工具。
- [Probe 类型生成](probe-type-generation_cn)：补全文件的生成和编辑器配置。
- [常见问题](faq_cn)：遇到问题先来这里。

<!-- wiki-nav -->

---

[上一篇: 数据、状态与持久化](data-and-state_cn) · [目录](Home) · [下一篇: Python 特性清单](python-feature-support_cn)
