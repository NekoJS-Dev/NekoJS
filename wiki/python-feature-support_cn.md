<!-- wiki-page: python-feature-support; locale: cn -->

> **中文** · [English](python-feature-support_us)

<a id="wiki-section-1"></a>
# Python 特性清单

本页列出近几个 Python 版本（3.8 到 3.14）新增的语言特性，以及它们在 NekoJS 里能不能用。

NekoJS 会把 Python 代码转成 JavaScript 再运行，只支持 Python 的一部分。日常写法（函数、类、推导式、f-string 等）的完整说明见 [Python 脚本](python-scripts_cn)。本页只回答一个问题：“我在新版 Python 里学到的这个写法，在 NekoJS 里能用吗？”

表中的状态：

- **能用**：可以照常写。
- **部分**：能用，但有限制，见说明。
- **不能用**：会报错，或者结果不对。
- **无关**：解释器、性能或标准库层面的改动，写脚本时用不到。

<a id="wiki-section-2"></a>
## 先看结论

- 支持位置和关键字参数分隔符、字典合并、海象运算符、常用模式匹配，以及用 Probe 提取导出函数的类型注解。
- 异步函数使用 JavaScript Promise。`except*`、元类和 t-string 暂不支持。
- 可直接导入 `math`、`json`、`typing`、`statistics`、`itertools` 和 `asyncio` 提供的部分功能，例如 `from typing import List`。支持的接口见 [Python 脚本](python-scripts_cn)。

<a id="wiki-section-3"></a>
## Python 3.8

| 特性 | 示例 | 状态 | 说明 |
|---|---|---|---|
| 海象运算符 | `if (n := len(xs)) > 3:` | 能用 | 可以直接定义 `n` |
| 仅限位置参数 | `def f(a, /, b):` | 能用 | `/` 前的形参必须按位置传入 |
| f-string 的 `=` 调试写法 | `f'{x=}'` | 能用 | `x` 为 3 时得到 `x=3` |

<a id="wiki-section-4"></a>
## Python 3.9

| 特性 | 示例 | 状态 | 说明 |
|---|---|---|---|
| 字典合并运算符 | `a \| b`、`a \|= b` | 能用 | 重复键采用右侧的值。`\|=` 原地修改左侧字典 |
| 内置类型做泛型注解 | `x: list[int] = []` | 能用 | 注解被忽略 |
| `str.removeprefix` / `removesuffix` | `s.removeprefix('a')` | 能用 | 移除一次完整匹配的前缀或后缀 |

<a id="wiki-section-5"></a>
## Python 3.10

| 特性 | 示例 | 状态 | 说明 |
|---|---|---|---|
| `match` / `case` | `match x:` | 部分 | 支持字面量、`_`、捕获、`\|`、序列、嵌套字典和 `if` 守卫。类模式支持关键字、内置类型的单值匹配和 `__match_args__` 声明的位置参数 |
| 联合类型注解 | `def f(x: int \| str):` | 能用 | 注解被忽略 |
| 带括号的多个上下文管理器 | `with (a as x, b as y):` | 能用 | 按相反顺序退出 |

<a id="wiki-section-6"></a>
## Python 3.11

| 特性 | 示例 | 状态 | 说明 |
|---|---|---|---|
| 异常组 | `except* ValueError:` | 不能用 | 报解析错误 |
| 给异常加备注 | `e.add_note('...')` | 不能用 | |
| `Self` 注解 | `def copy(self) -> Self:` | 能用 | 注解被忽略 |
| `asyncio.TaskGroup`、`tomllib` | | 不能用 | 内置库没有提供这两个接口 |

<a id="wiki-section-7"></a>
## Python 3.12

| 特性 | 示例 | 状态 | 说明 |
|---|---|---|---|
| `type` 语句 | `type Pair = tuple[int, int]` | 部分 | Probe 提取别名，运行时不创建类型对象 |
| 泛型参数语法 | `def first[T](xs):` | 部分 | 支持声明类型参数，运行时不检查类型 |
| 更宽松的 f-string | `f"{f"{x}"}"` | 部分 | 支持同种引号嵌套和字段内注释。支持动态格式宽度和调试字段 |
| `@override` | `@override` | 不能用 | 内置 `typing` 未提供此装饰器 |

<a id="wiki-section-8"></a>
## Python 3.13

| 特性 | 示例 | 状态 | 说明 |
|---|---|---|---|
| 类型参数默认值 | `class Box[T = int]:` | 部分 | 可以解析，Probe 仅保留参数名 |
| `@deprecated` | `@deprecated('use g')` | 部分 | 可调用自己定义的装饰器工厂。内置库未提供此函数 |
| 新 REPL、自由线程构建 | | 无关 | |

<a id="wiki-section-9"></a>
## Python 3.14

| 特性 | 示例 | 状态 | 说明 |
|---|---|---|---|
| 模板字符串 t-string | `t'hello {name}'` | 不能用 | 报解析错误 |
| 注解延迟求值 | | 无关 | 注解用于提取类型，不会在定义时执行 |

<a id="wiki-section-10"></a>
## 其他常用写法

以下写法涉及函数作用域、异步执行和类的行为。

| 写法 | 状态 | 说明 |
|---|---|---|
| `async` / `await`、`async for`、`async with` | 部分 | 调用异步函数会立即开始执行，返回 Promise |
| `global` / `nonlocal` | 能用 | 在函数内、首次使用前声明 |
| `str.format` | 部分 | 常用位置、具名、属性、下标和格式宽度字段 |
| 多个父类 | 部分 | Python 类按 C3 顺序查找方法。避免在定义子类后动态替换基类方法 |

完整的不支持列表和替代办法见 [Python 脚本](python-scripts_cn)。

<a id="wiki-section-11"></a>
## 参考链接

- [What's New in Python](https://docs.python.org/3/whatsnew/index.html)：各版本的官方更新说明。
- [PEP 572 — 海象运算符（3.8）](https://peps.python.org/pep-0572/)
- [PEP 636 — match/case 教程（3.10）](https://peps.python.org/pep-0636/)
- [PEP 654 — 异常组与 `except*`（3.11）](https://peps.python.org/pep-0654/)
- [PEP 695 — 类型参数语法（3.12）](https://peps.python.org/pep-0695/)
- [PEP 701 — f-string 语法形式化（3.12）](https://peps.python.org/pep-0701/)
- [PEP 750 — 模板字符串（3.14）](https://peps.python.org/pep-0750/)

<!-- wiki-nav -->

---

[上一篇: Python 脚本](python-scripts_cn) · [目录](Home) · [下一篇: 事件参考](event-reference_cn)
