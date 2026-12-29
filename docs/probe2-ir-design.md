# probe2 IR 设计方案

> 时间：`2026/12/10`
> 范围：`common/src/main/java/com/tkisor/nekojs/probe2/**`（`ir/`、`ir/type/`、`ir/transform/`）。
> 前置：[probe-type-generation-inventory.md](probe-type-generation-inventory.md)（旧 `probe` 包现状盘点）。
> 本文是**设计**，不是现状描述。旧 `probe` 包只作参考，不作为兼容目标。

## 0. 范围与不做什么

**本次实现只覆盖 IR 包。**

| 在范围内 | 不在范围内 |
|---|---|
| `ir` 的节点模型与容器（`IrRoot` / `ClassDecl` / `ExecutableDecl` / `MethodDecl` / `ConstructorDecl` / `FieldDecl` / `BeanDecl`） | `ProbeCoordinator` 的完整流水线（配置、类收集 BFS、输出提交、陈旧清理） |
| 类型系统（`Type` / 5 种反射形状 / `AndType` `OrType` `LiteralType` `RawType`） | 任何 backend（`backend/typescript`、`backend/python`） |
| `TypeAdapter` + `TypeAdapterOverride` | 编辑器配置、Agent 模板、snippets、`probe.toml` |
| `IrGen`：Java 反射 → IR，含全部 Java 语义解析 | `probe.assign_type` / `probe.modify_type` 脚本事件 |
| `IrTransformer` + `IrTransformContext` | `.neko_probe` 目录布局与产物写盘 |

`ProbePlugin` / `ProbePlugins` 已有骨架，本次只承担两件事：收集 `IrTransformer` 与 `TypeAdapterOverride`，并在一次生成开始时**冻结成不可变列表**。流水线级接线留到后续。

**包名**：开发期保持 `probe2`。`probe2` 完全实现后会重命名为 `probe`（届时旧 `probe` 退役），这一点写进 `package-info`。

## 1. 核心命题

`package-info` 承诺三件事，本设计逐条给出可判定的定义：

1. **语言中立** —— 不是"没有 `java.lang.reflect` import"，而是"插件拿到足够 API 后，不必自己去 `getMethod(name, types)` 拼签名"。只读地读取 `Class<?>` / `Method` 是数据访问，不是反射行为，允许存在。
2. **可变** —— 公开字段、构造期校验、修改不校验（`package-info` 原话）。
3. **不绑死 Java** —— 体现为：插件可以完全手工构造 IR，不需要任何被加载的 Java 类。

第 3 条靠**类型层级的分叉**兑现（见 §2），不靠 import 规则。

## 2. 类型系统

### 2.1 一条开放层级，没有 `JavaType`

```
ir.type.Type                      ← 根，开放，不 sealed；声明位置只用它
  ├─ ClassType                    ← ClassType(Foo)
  ├─ ArrayType                    ← ArrayType(Type)
  ├─ ParamType                    ← ParamType(base, params, owner)
  ├─ VariableType                 ← T extends Number
  ├─ WildType                     ← ? extends Number / ? super String
  ├─ AndType                      ← 交集
  ├─ OrType                       ← 并集
  ├─ LiteralType                  ← 3 / "hi" / true
  └─ RawType                      ← 原样文本，兜底
```

早期版本有一个 `JavaType` 子接口，定义为"能擦除成 `Class<?>`"。它被删掉了，因为那条定义是一个**闭代数**承诺：容器一旦可以装 `RawType`（`$Foo[]`、`Map<K, ? extends $Bar>`），容器自己就不可擦除了，谓词遂变成恒假却仍被 `implements`。删掉之后：

- 每个节点的子字段都声明为 `Type`，容器可以装任何节点；
- "这个类型有没有 Java 类"改由 `erasedClass()` 逐个节点回答，而不是由节点的类型回答；
- `TypeAdapter.fromJava` 与 `TypeAdapterOverride.map` 都返回 `Type`，override 可以映射成 `OrType` / `RawType`（旧文档里的开放问题 5 由此关闭）。

```java
public interface Type {
    /// 擦除（JLS 4.6），没有 Java 类时返回 null。
    default @Nullable Class<?> erasedClass() { return null; }
}
```

`null` 的语义是"Java 没有这个形状的类，因此无法与反射比较"，**不是**"未知"。绝不能回退 `Object.class`：那会让 `List<? super String>` 匹配成 `List<Object>`，并静默造出错误的 bridge。

### 2.2 `erasedClass()` 的语义

| 类型 | 擦除 |
|---|---|
| `ClassType(Foo)` | `Foo` |
| `ParamType(List<String>)` | `List`（实参不改变类） |
| `VariableType(T extends Number & Comparable)` | `Number`（左界） |
| `ArrayType(T[])`，`T extends Number` | `Number[]`（**这是 JLS 的正确结果**，不是 bug） |
| `WildType` | **上界**的擦除：`? extends Number` → `Number`；`? super String` → `Object`；`?` → `Object` |
| `AndType` / `OrType` / `LiteralType` / `RawType` | `null` |
| 装在容器里的上述节点 | `null`（`$Foo[]` 没有类；`List<$Bar>` 的擦除仍是 `List`，因为只看 base） |

通配符一行是**行为变更**：旧实现"有下界取下界"，`? super String` 会返回 `String`，把 `List<? super String>` 误判成 `List<String>` 的同族。

`ArrayType` 的擦除按需计算（`Array.newInstance(component.erasedClass(), 0)`），不再有按 component 身份维护的缓存——擦除可为 `null` 之后，"没算过"和"算过是 null"没法用一对字段区分。

### 2.3 不做 `sealed`

`Type` 不加 `sealed`。理由是插件可能想加 `ConditionalType` 之类；`and` / `or` / `literal` / `raw` 本身就是"非 Java 反射形状"，说明这个集合必须开放。

代价是"反射的 5 种形状"没有类型系统保证。**用测试来守**：`TypeAdapterTest#builtInMappingProducesTheReflectedKinds` 逐个断言五种具体节点，`#unknownReflectionImplementationIsReportedWithItsCode` 断言未知实现抛 `[NEKO-4111]`。

### 2.4 命名：为什么是 `ParamType` / `WildType`

去掉 `Java` 前缀后，`ParameterizedType` 与 `java.lang.reflect.ParameterizedType`、`WildCardType` 与 `java.lang.reflect.WildcardType` 会在同一个文件里并存（`TypeAdapter` 正是同时使用两边的地方），需要处处全限定。改成 `ParamType` / `WildType` 后，IR 名字与 JDK 名字不再相差一两个字母：`ParamType` 的代价是可能被读成"方法参数的类型"（IR 里确实有 `MethodDecl.Param`），所以类注释第一句必须写清它是 `Map<String, Object>` 这种"参数化使用"。

### 2.5 遍历：`visit` 带守卫，节点只声明直接子节点

环是真实的 Java 形状（`T extends Comparable<T>`），也是插件能造出来的形状（`array.component = array`），所以**守卫必须在遍历期、且只写一处**。

```java
static void visit(Type type, Consumer<? super Type> sink) {
    Objects.requireNonNull(type, "type == null");
    new TypeVisitor(sink).accept(type);
}

final class TypeVisitor implements Consumer<Type> {
    private final Consumer<? super Type> action;
    private final Set<Type> seen = Collections.newSetFromMap(new IdentityHashMap<>());

    @Override
    public void accept(Type type) {
        if (!seen.add(type)) return;
        action.accept(type);
        type.forEachChild(this);
    }
}

/// 节点唯一的扩展点：报告直接子节点，不带守卫、不含自身。
default void forEachChild(Consumer<? super Type> sink) { }
```

`visit` 是 **static** 而非 default：节点只能提供数据（`forEachChild`），不能替换遍历。一个 override 足以丢掉 visited 集合，把刚压下去的递归放回来。守卫放进 `TypeVisitor` 还有第二个好处——遍历从"每个节点分配一个捕获 `sink`/`seen` 的 lambda"降到"每次遍历分配一个 walker"。

`visit` 必须**先访问根再访问子节点**：`forEachChild` 的契约是"不含自身"，所以写成 `type.forEachChild(new TypeVisitor(sink))` 会静默丢掉根节点——某次重构真的这样丢过，四个断言根节点的用例当场变红（`[param, Map, …]` 变成 `[Map, …]`）。`visitReportsALeafItselfEvenThoughItHasNoChildren` 就是钉这一条的：叶子没有子节点，但遍历仍必须报告它。

`TypeVisitor` 是普通类而不是 record：visited 集合在遍历中被修改，值语义本身就是假的；更实际的问题是 record 自动生成的 `equals`/`hashCode`/`toString` 会遍历集合，而 `array.component = array` 那种自指节点在这三个方法里都会栈溢出——调试器打印 walker 的时刻，恰好就是有人在排查环的时刻。

**这里没有 `parts()`。** 早先的草案让节点实现 `parts(): List<Type>`，由默认 `visit` 拼装。对 `ParamType` 来说那就要把 `owner`/`base`/`params` 拼进一个新列表（`addAll(param.parts())`），比直接 `params.forEach(sink)` 多一次分配、也不更好读。既然 `visit` 是唯一消费者，pull 形态的列表就是中间人；push 形态的 `forEachChild` 与 `visit` 需要的形状完全一致。

但**第二个方法无法省掉**，因为守卫必须集中：如果每个节点自己实现遍历并递归调用 `Type.visit(child, sink)`，每次调用都会新建 visited 集合，环就不再被切断。所以契约是"`visit` 是唯一入口，`forEachChild` 只喂直接子节点"——后者的注释写死了这条禁令。

两条行为约定（有测试）：

| 约定 | 理由 |
|---|---|
| 自身先于其组件 | 否则每个消费者都要在循环前手工处理根节点 |
| 每个**实例**最多一次 | visited 集合贯穿整次遍历：`Map<T, T>` 里同一个 `T` 只来一次；想要"每次出现都来"的消费者自己递归 |

**整体顺序不作承诺**，这一点是后改的：早先的 javadoc 写死了 pre-order 与子节点顺序，等于把遍历策略变成长久契约——将来想换成迭代实现或改顺序就得改约定。现在只承诺"自身先于组件"，序列由实现决定。`forEachChild` 仍按声明顺序枚举直接子节点（那是节点自己的数据），但由此产生的整体序列不构成对外的承诺。测试因此也只断言成员覆盖与"根在前"，不再断言序列（`TypeVisitTest` 的类注释写明了原因）。

**变量把 bounds 当子节点**，于是 `<U extends Number, T extends U>` 从 `T` 出发能收到 `Number`——这正好是"shallow 变种"想解决的问题，但不需要两套 `fromJava`：一套图、一个遍历，环由守卫切断。

`IrDump` **没有**改用 `visit`：它要输出嵌套结构（`T extends Comparable<T>` 的括号层级），扁平的访问序列给不了。它自己那段 `visiting` 守卫因此保留——打印机按性质必须自己递归。

## 3. 标识：`CodePath`

```java
public final class CodePath implements Comparable<CodePath> {
    public static final String PACKAGE_MARKER = "*";

    public CodePath(String path);              // validates
    public List<String> parts();               // a.b.Outer$Inner → [a, b, Outer$Inner]
    public String joinBy(CharSequence delimiter);
    public boolean isPackage();                // 末段是 "*"
    public CodePath asPackage();               // 已是包则返回 this
    public int compareTo(CodePath other);
}
```

**构造后只读，不提供任何派生方法。** 旧实现里 `resolve()` 同时承担"降入类型"和"降入子包"两种语义，且 `asPackage()` 会产出 `com.example.Foo.*`（把类路径当包，追加了）。这两个都删掉。

既然容器改成了扁平 `TreeMap`（§5），包路径只通过 `asPackage()` 得到，`childType` / `childPackage` 没有调用者，一并不提供。

**校验**（构造期，`package-info` 要求）：

- 拒绝空段（`a..b`）、拒绝空字符串；
- `*` 只能出现在最后一段。

**`compareTo` 与 `equals` 必须严格一致**，否则 `TreeMap` 会丢键。逐段比较，`*` 视为小于任何名字段，于是 `a.b.*` 排在 `a.b.C` 之前。

**`$` 不解释。** `Class.getName()` 对嵌套类给 `a.b.Outer$Inner`，`parts()` 就是 `[a, b, Outer$Inner]`，`joinBy(".")` 能原样回吐二进制名。不拆成 `[a, b, Outer, Inner]`，因为反向还原不可靠：匿名类 `Outer$1`、局部类 `Outer$1Local` 的 `getCanonicalName()` 都返回 `null`，任何"把 `$` 换成 `.`"的规则都会编出假名字。嵌套命名是渲染，归 backend（TS 要 `$Outer$Inner`，Python 要 `Outer.Inner`）。

## 4. 声明模型

### 4.1 `Code`

```java
public interface Code {
    /// Null only for the root.
    @UnknownNullability Code parent();
}
```

结构关系（`parent`）与来源关系（`source`）是两回事，不合并成一个可空字段：否则"合成节点"和"根节点"无法区分。

### 4.2 `IrRoot`

```java
public final class IrRoot implements Code {
    public final TreeMap<CodePath, ClassDecl> types = new TreeMap<>();
    @Nullable @Override public Code parent();
    public List<ClassDecl> inPackage(CodePath packagePath);
}
```

**选择扁平 `TreeMap` 而不是 `PackageDecl` 树**：

1. backend 真正需要的两件事——按 `CodePath` 查（import 解析、引用跳转）、按包分组生成文件——map 都能给；树只多给一个"遍历包结构"，而它和 `inPackage` 的结果相同。
2. 树要维护双向一致（父指针 + 子列表），插件删一个节点必须改两处，是悬空引用的温床。
3. `TreeMap` 的键顺序**同时就是** transform 顺序与 backend 遍历顺序，确定性只在一处定义。

包是**派生视图**，不是节点：`record PackageView(CodePath path, List<ClassDecl> types)`，由 `IrRoot` 按需产出，不 `implements Code`、不持有可变子列表。

### 4.3 `ClassDecl`

```java
public class ClassDecl implements Code {
    public enum Kind { CLASS, INTERFACE, ENUM }

    public final CodePath path;                    // identity, non-null
    public final @Nullable Class<?> source;        // null ⇔ 插件合成
    public @Nullable IrRoot parent;                 // structural
    public Kind kind;

    public final List<VariableType> typeParams = new ArrayList<>();
    public @Nullable Type superType;
    public final List<Type> interfaces = new ArrayList<>();

    public final List<ConstructorDecl> constructors = new ArrayList<>();
    public final List<MethodDecl> methods = new ArrayList<>();
    public final List<FieldDecl> fields = new ArrayList<>();
    public final List<BeanDecl> beans = new ArrayList<>();

    public final List<String> comments = new ArrayList<>();
    public final List<String> memberOmissions = new ArrayList<>();
    public boolean hidden;
}
```

**类型参数就是类型节点本身，不是另一个类。** `typeParams` 装的是 `VariableType`：`TypeAdapter` 按反射的 `TypeVariable` 实例缓存节点，`fromJavaVariable` 把同一个节点交给声明列表，于是"这个 `T` 是哪一个 `T`"由**身份**回答而不是由名字回答——字段类型里的 `T` 与 `typeParams` 里的条目是同一个对象，插件改 `VariableType#symbol` 会连带改掉所有使用处。同一个事实也记录在 `VariableType#raw` 上，所以"同一个 `T`"可以被比较：`equals/hashCode` 比 `raw`，`raw == null` 的合成节点退回比 `symbol`。旧的 `ClassDecl.TypeParam`（`name` + 可空 `bound` + `additionalBounds` + `bounds()` 的"改了就丢附加界"语义）因此整个删除。

**无界参数带 `Object` 界。** Java 没有"没有界"这个状态，`class Box<T>` 的形式语义是 `T extends Object`，擦除（JLS 4.6）也就是 `Object`；`VariableType` 的空 `bounds` 只表示"适配器还没填"，不是一种声明。所以生成器不再丢掉 `Object` 界（旧实现丢它是为了给可空 `bound` 一个表示法），后端要省略渲染时按 `bounds == [Object]` 判断即可。

`source` 是 `final` 的溯源字段。`package-info` 的规则"public final fields for the identifier"同样适用于它——身份不可被改写，只有内容可变。

**只有一个 `name`，没有 `renameTo`。** 旧 `probe` 用 `name`（Java 名）+ `renameTo`（JS 名）+ `effectiveName()` 三件套，代价是每个读者都要选一个：排序按 Java 名、`Bean` 配对按 JS 名、渲染按 `effectiveName()`、诊断按 `name`——这正是最容易漂的一类接口。probe2 的取舍是：

- **`name` 就是脚本看到的名字**，`@Remap` / `@RemapByPrefix` 在生成期解析完直接写入；人工构造的 decl 只有一个名字要填，不必两个字段互相约束。
- **Java 名不丢**：反射成员仍持有 `source`，`javaName()` 取回（`source.getName()`）；人工成员本来就没有 Java 名，`javaName()` 为 `null` 是正确回答，而不是"少存了一个字段"。
- **确定性靠排序键收尾**：`name` 现在是脚本名，`@RemapByPrefix("neko$")` 会把 `neko$getId` 与同名同签名的 `getId` 变成两个 `getId`，键相同就退回 JVM 顺序。因此 `methodKey` / 字段排序键都以 `javaName()` 收尾（人工成员为空串，排最前）。

### 4.4 `ExecutableDecl` / `MethodDecl` / `ConstructorDecl` / `FieldDecl`

```java
public abstract class ExecutableDecl implements Code {
    public final @Nullable Executable source;      // Method 或 Constructor，都只是溯源
    public final List<Param> params = new ArrayList<>();
    public final List<VariableType> typeParams = new ArrayList<>();
    public boolean varargs;                        // the last parameter was declared `...`
    public boolean hidden;
    public final List<String> comments = new ArrayList<>();
    public final List<Overload> overloads = new ArrayList<>();
    public @Nullable ClassDecl parent;

    /// 诊断打印的名字：方法答 name，构造器答 `<init>`
    public abstract String targetName();

    /// Declaring class of the underlying Java member; null for synthetic members.
    public @Nullable Class<?> origin();

    /// The variadic parameter — the last one — or null when there is none.
    public @Nullable Param variadicParam();
}

public class MethodDecl extends ExecutableDecl {
    public String name;                            // the script-facing name, remap already applied
    public @Nullable Type returnType;
    public boolean isStatic;
    public final Map<String, Type> returnTypeOverrides = new LinkedHashMap<>();

    /// The Java name of the source member; null for synthetic members.
    public @Nullable String javaName();
}

public class ConstructorDecl extends ExecutableDecl {
    // 没有 name、returnType、isStatic、returnTypeOverrides
}

public class FieldDecl implements Code {
    public final @Nullable Field source;
    public String name;
    public @Nullable Type type;
    public boolean isStatic, isFinal, isEnumConstant, hidden;
    public final List<String> comments = new ArrayList<>();
    public @Nullable ClassDecl parent;

    public @Nullable String javaName();
}
```

**构造器是独立节点，不是共享节点上的一个 `isConstructor`。** 早先的写法用 `MethodDecl` 同时表示两者，那个布尔与"成员在哪张列表里"互为镜像：`addConstructor` 的全部职责就是把标志置真，而置真的目的又是让 backend 不必看列表——把结构事实复制成可写字段，两份状态必然有一份会漂。切分之后：

- **构造器没有名字。** Java 里它的名字就是声明它的类名，而那已经由 `ClassDecl#path` 表达；旧实现存的那份来自 `Constructor#getName()`，是二进制全限定名 `a.b.Item`，与 `MethodDecl#name`"脚本看到的名字"的承诺冲突——backend 照 `new ${name}` 渲染，写出的是 `new a.b.Item(...)`。现在后端从 `parent` 取末段，套用它渲染类型名时的同一套嵌套规则（`$` 不解释）。
- **构造器没有返回类型、静态性、按后端覆盖。** 这些不是"约定上不许写"，而是类型上不存在。
- **`Param` / `Overload` 上移到基类。** Java 继承静态嵌套类型，所以 `MethodDecl.Param` 这一历史拼写仍解析到同一个类，调用点无需跟着改。

**变更点**：`isGetter` / `isSetter` / `property` / `setterParamType` 四个字段从 `MethodDecl` 上移除，下沉到 `BeanDecl`（§4.5）；`isConstructor` 与构造器专属的"无名、无返回类型"约束由节点类型表达（见上）。`MethodDecl` 回到纯"方法声明"。

**`typeParameterBounds` 也移除了。** 方法级类型参数和类级用同一种表示（`List<VariableType>`，界在 `VariableType#bounds` 上）。旧版的 `List<String>` + `Map<String, List<Type>>` 把同一个变量拆成"名字"和"界"两份，而且和类级用两套形状；名字作键还把变量身份重复了一遍——`@Overload` 或签名恢复重排之后，键与列表下标就可能对不上。节点自带 `symbol` 之后，一处失败不可能再只影响两处中的一处。

**`origin()` 是派生方法，不是存储字段。** `source.getDeclaringClass()` 已经给了答案，另存一份只会失配。它承担两件事：

1. 标记继承来源。`origin() != parent.source` 即"这条成员是从祖先继承来的"。
2. **把"要不要靠继承省略"的决定权交给 backend**。TS 的 `implements` 不继承 Java 默认方法，所以要全 emit；Python 的 `extends` 已经继承了，跳过 `origin != 本类` 即可。

这让 `IrGen` 可以内置这批重载补录而**不偏向任何输出语言**：补录的成员是 Java 视角下真实存在的成员（子接口确实同时拥有自己的重载和父接口的重载），是否省略是 backend 的一行 `filter`。

**边界要说清**：补录的是"本类声明会被语言继承规则遮蔽的继承重载"（同名重载被覆盖、`implements` 背后的默认方法、拥有子类字段读属性的继承 accessor），**不是**祖先成员的完整展开。普通继承方法留在声明它的那个 decl 上，通过 `superType` 可达。理由：完整展开会让每个类重复整条祖先链（含 JDK 基类），而所有目标语言的继承都能表达普通继承。**一个没有继承概念的后端需要自己沿 `superType` 走到 `ClassType.clazz` 再 `IrRoot.get(...)`**——这条能力缺口写在 `ClassDecl` 的文档里，而不是靠 IR 冗余来兜；跨这一步的类型变量替换由 `IrTransformContext#substitutions` 提供（§5.4）。

### 4.5 `BeanDecl`

Bean 提升为一等节点。旧的四个散落标记（`isGetter` / `isSetter` / `property` / `setterParamType`）加上 `TypeDecl.beanGetterForField` / `beanFieldWriteType`，全部由这一组节点取代。

```java
public abstract class BeanDecl implements Code {
    public String name;                            // 存储，非派生
    public final @Nullable FieldDecl field;         // 背后字段；读写两节点共享同一引用
    public @Nullable ClassDecl parent;

    public abstract @Nullable MethodDecl accessor();
    public abstract boolean readable();
    public abstract boolean writable();

    /// Recomputes name from accessor().effectiveName(); keeps the old name and returns false
    /// when the accessor no longer matches a Bean naming rule.
    public boolean resyncName();

    public static final class Getter extends BeanDecl { /* accessor = getter */ }
    public static final class Setter extends BeanDecl { /* accessor = setter */ }
}
```

子类化的价值：**读和写的类型本来就不同**。旧 IR 用 `beanFieldWriteType()` 判断 `setterParamType != null ? setterParamType : (isFinal ? null : field.type)`，那正是 `Getter` 的读视图与 `Setter` 的写视图之差。子类化之后这个差异由类型系统表达，不再靠 `if`。

四条规则：

1. **一个 `MethodDecl` 最多被一个 `BeanDecl` 引用**（`getFoo` 不可能同时是 getter 和 setter）。构造期可断言。
2. **`name` 是存储字段，不是读时派生。** `getPropertyName("retrieveFoo")` 返回 `null`，读时派生会让改名后的属性**静默消失**。改名后要同步属性名，显式调用 `resyncName()`。
3. **`properties`/`beans` 与 `methods` 有意重叠。** Graal 里 `obj.foo` 和 `obj.getFoo()` 都合法，所以 getter/setter 必须继续留在 `methods` 里，`beans` 是派生的可读视图。两边都 emit 是后端的选择，不是 IR 的错误。
4. **`field` 的代价**：读写两节点共享同一个 `FieldDecl` 引用，因此 backend 必须按 `name` 分组才能避免把字段 emit 两遍。这是本设计的已知成本。

## 5. 生成流程

### 5.1 四个阶段

```
IrGen.build(classes)
  ├─ P1 enumerate+prune   —— Java 语义：成员枚举与裁剪（per class，只读反射）
  ├─ P2 type              —— 类型映射（TypeAdapter，三个具名位置入口）
  └─ P3 transform         —— IrTransformer 链（per class，可跨类请求）
P4 normalize              —— 全树一次：排序、悬空引用清理
```

P1–P3 对**每个类**串成一条完整链，结果 memoized。入口顺序固定为 `TreeMap` 的 `CodePath` 顺序，因此**输出与插件注册顺序无关**。

P4 单独存在的原因：插件可以增删成员，所以排序必须在全部 transform 之后再做一次。

### 5.2 P1：为什么 Java 语义在 transform 之前

`TypeReflector`（884 行）里绝大多数逻辑是"**决定这个 decl 里有哪些成员**"，而不是"改一个已有成员的类型"。这类逻辑读的是**反射**（不可变），不是 IR，所以放在 transform 之前就天然消除了"顺序依赖 transform 注册顺序"的问题。

清单（`⚠` = 决定成员存在性）：

| # | 职责 | 旧实现 |
|---|---|---|
| 1 | public 成员扫描 + `getDeclaringClass()==cls` 过滤；构造器排除 synthetic 与 `@ScriptInternalConstructor` | `declarationMethods` / `declarationConstructors` |
| 2 ⚠ | bridge 丢弃；synthetic 丢弃**但注入接口实现例外**（需列举全部接口方法） | `reflectMethodsLikeClassDecl` / `implementsInterfaceMethod` |
| 3 ⚠ | 方法集不可用（`NoClassDefFoundError`）时降级：只保留独立反射成员 + `memberOmissions`（枚举类直抛） | `scanDeclarations` |
| 4 ⚠ | heritage 收集：`superType`（排除 Object）、`interfaces`，跳过"整体隐藏的接口契约" | `reflect` / `hidesAllInterfaceMethods` |
| 5 ⚠⚠ | 继承重载补录：接口补父接口重载 / 多父不同契约显式补；类补父类同名重载、补接口声明的 `Object` 操作、补静态重载 | `declarationMethods` |
| 6 ⚠ | 名字不动点迭代：getter 的 property 与 setter 名闭包进 `names` 直到稳定 | 同上 |
| 7 ⚠ | 协变接口重载去重：同名同参分组，保留最具体返回类型 | `covariantInterfaceMethods` |
| 8 ⚠ | 字段/枚举常量：类取 public 声明字段；接口取 public static final；枚举取 `isEnumConstant()` + 其余 public 字段 | `reflectIndependentMembers` / `reflectEnumMembers` |
| 9 | 继承方法签名替换：把父/接口类型变量换成宿主视角的具体类型；不可达则 `[NEKO-4121]`。宿主视角由 `TypeSubstitutions` 承担：**每类一份 consolidate 表**（`Ta→Tb` 与 `Tb→Te` 在建表期合成为 `Ta→Te`），一个签名一遍替换到底，不再逐成员重走继承路径；`covariantInterfaceMethods` 也因此候选只解析一次 | `inheritedSignature` / `TypeSubstitutions` |
| 10 | 整方法契约恢复：实现被字节码注入擦掉 Signature 时从接口契约恢复；要求所有匹配接口**一致同意** + 契约变量在作用域内 | `interfaceMethodContract` / `sameMethodContract` |
| 11 | 返回契约恢复：只修返回类型，要求原类型裸类、接口返回同 raw 的 `ParameterizedType` | `interfaceReturnContract` |
| 12 | 方法级类型参数（`fromJavaVariable`，界含 `Object`） | `reflectTypeParameters` |
| 13 | 类级类型参数（同上；非静态内部类还要带外层的参数，名字按 `JavaGenericTypes#parameterName` 消歧后写回共享节点） | `typeParametersOf` |
| 14 | varargs 泛型保真：变参必须走 `getParameterizedType()` 拿到 `GenericArrayType`，而不是 `getType()` 的裸数组类（`MemoryModuleType<?>...` 会丢成裸 `MemoryModuleType`）；**但存下来的是完整数组类型 `T[]`，`...` 另由 `Param#varargs` 记录** | `reflectParamsInto` |
| 15 | JS 名映射：`JavaMemberIndex.remapName`；null ⇔ `@HideFromJS`；否则映射结果**直接写进 `name`**（Java 名留在 `source`，经 `javaName()` 取回） | `jsName` |
| 16 | Bean 配对：每属性只留一个 getter；setter 类型按"声明类优先 + 确定性次序"选 | `findSetterParamSlot` |
| 17 | 注解文档：`@Doc`（可多次）、`@Param`、`@Return`、`@Overload` | `AnnotatedDocs` |

第 5、7 条是旧代码为 TypeScript 写的（注释原话："TypeScript implements clauses do not inherit Java's default interface methods"、"Declaring one overload on a TypeScript subclass hides inherited same-name overloads"）。但它们的**产物**是"Java 视角下真实存在的成员集"——子接口确实同时拥有自己的重载和父接口的重载，这一点没有争议。因此内置它们不构成语言偏见，偏见的消除靠 `origin()`（§4.4）。

**`IrGen` 不提供 override 钩子。** `IrTransformer` 是叠加语义（多插件依次改同一份 IR），`collectMethods()` override 是替换语义（两个插件都重写只能靠注册顺序决胜）。看不出需要替换枚举算法的场景；要改就在 transformer 里增删。

**排序在 P1 结束即做**，排序键必须包含 varargs/optional 标记——两者都是 Java 签名的一部分（`of(int)` 与 `of(int?)`、合成的 `of(int[])` 与真实的 `of(int...)` 都只差这个标记），键里不带标记就会撞键。

#### 5.2.1 varargs：旧 `probe` 为什么剥成组件类型，probe2 为什么不剥

旧 `TypeReflector.reflectParamsInto` 对变参做两件事：**读 `getParameterizedType()` 而不是 `getType()`**，然后**把 `T[]` 剥成 `T` 存进 slot**。两件事的动机完全不同：

| 动作 | 动机 | 在 probe2 是否成立 |
|---|---|---|
| 走 `getParameterizedType()` | `Parameter#getType()` 对变参给的是**擦除后的数组类**（`MemoryModuleType[]`），组件上的类型实参全丢；只有 `GenericArrayType.getGenericComponentType()` 保得住 `MemoryModuleType<?>` | **成立**，且仍然必须照做 |
| 剥成组件类型 | 旧 IR 的 `ApiTypeRef`/渲染管线以**文本**为单位：TS 侧 `type + "[]"`、Python 侧 `*args: <T>` 的注解就是元素类型，两边都在"元素类型 + 一个后缀"上收敛，存组件省一次字符串拆解 | **不成立**。probe2 的类型是结构化节点，"取元素类型"是一次 `instanceof ArrayType` 解包，不存在字符串拆解；而剥掉的代价是实的：`Param#type` 不再等于反射给出的声明类型，反射路径与契约恢复路径必须各自记得剥，一旦漏一处，同一个方法的参数类型就取决于签名有没有被契约恢复过（实现期真的撞上了，`applySignature` 剥、`addParameters` 没剥）；并且 `of(int)` 与 `of(int...)` 在 IR 里同型，排序键必须额外打标记才不撞键 |

所以 probe2 的约定是：**`Param#type` 就是声明类型 `T[]`，`...` 由 `ExecutableDecl#varargs` 记录**。后端要元素类型时解包一层，`ReferenceBackend` 正是这样做的——它同时证明了后端不需要为此回退到反射。

#### 5.2.2 `...` 为什么挂在声明上而不是参数上

Java 只允许**一个**变参且**必须在最后**（JLS 8.4.1），所以"哪个参数是变参"不需要每个参数各带一个位：`ExecutableDecl#varargs` 加 `variadicParam()`（就是 `params.getLast()`）表达同一件事，而且**类型系统层面就说不出"两个变参"这种非法状态**。反过来，参数级标志允许 `p1.varargs && p2.varargs`，而每个读者还得在参数列表里找那个带标记的——这是把不变式下放给了每个调用方。

`...` 也不能从类型推出来：`f(int[])` 与 `f(int...)` 参数类型完全相同（前者是 `VarargsOverloads.fixed`，后者是 `apply`，测试里两个都断言了），所以这个标志必须存在，只是位置在声明上更省事。

代价是标志与参数列表可能脱节——transformer 删掉最后那个参数、或在它后面插入一个参数。因此 normalize 有一条 `repairVarargs`：`varargs` 置位但最后参数不存在或不是数组类型时，记 `[NEKO-4131]` 并**清掉标志**（不猜、不静默保留）。清掉之后 IR 的不变式是干净的：`varargs ⇒ 最后参数的类型是 ArrayType`，后端不必再做防御。

### 5.3 P2：三个具名位置入口，`TypeAdapter` 无位置

```java
// TypeAdapter: no position, no annotations, pure leaf mapping
public final class TypeAdapter {
    public TypeAdapter(List<TypeAdapterOverride> overrides);
    public Type fromJava(java.lang.reflect.Type type);
    public List<Type> fromJava(java.lang.reflect.Type[] types);
    public VariableType fromJavaVariable(TypeVariable<?> variable);
}
```

`fromJavaVariable` 是 `fromJava` 的窄化版本：只接受 `TypeVariable`、只产出 `VariableType`，供声明位（类级/方法级类型参数）取到**缓存里的那个节点**。它的 override 语义也要窄一格——命中的 override 若不是产出 `VariableType` 就忽略，因为声明位不能拿一个 `OrType` 来声明参数。有了它，`ClassDecl.typeParams` / `ExecutableDecl.typeParams` 与所有使用处共享同一批节点，名字与界的唯一真相就是那个节点。

**不用 `Position` 枚举。** 唯一的"位置相关类型变换"是 `ScriptTypeViews.outputClass`（`@ScriptTypeView` 把实现类换成只读视图接口，非法组合抛 `[NEKO-4065]`），它只作用于返回位。一个四值枚举只有一值被读，是伪一般化参数；三个方法名表达得更准，也忘不了。

`@ScriptNullable` / `@ScriptTypeView` 描述的是**类型语义**，所以留在 P2；`@ScriptInput` / `@ScriptOutput` 描述的是**位置上的后端提示**，所以移交给内置 transformer（§5.6）。`TypeAdapter` 两类都不读——这也让 override 钩子保持在 `test(Type)` 的极简形态。

`TypeAdapterOverride` 不加 position 参数：需要"只改某位置的类型"的插件走 `IrTransformer`。

### 5.4 P3：`IrTransformContext`

```java
public interface IrTransformContext {
    TypeAdapter types();

    /// Ensures the target class is fully generated (P1-P3); returns its final decl.
    /// While a class is already being generated, returns its P1/P2 output (provisional).
    /// Returns null when the class is not part of this run.
    @Nullable ClassDecl type(CodePath path);
    @Nullable ClassDecl type(Class<?> cls);

    IrRoot root();
    void error(Code target, String code, String message);

    /// 宿主视角的替换表：祖先的全部类型变量 → 本类看到的类型
    Map<VariableType, Type> substitutions(Class<?> cls);
}
```

**`substitutions` 补的是 §4.4 那条能力缺口，也只补这一点**：普通继承成员留在声明它的 decl 上，且是**声明者视角**的类型。绝大多数情况 IR 在生成期已经处理完（补录的重载、契约恢复、协变去重都直接以宿主视角出现），所以这里没有"给一个 `Method` 换一份签名"的入口——那会把生成期该做的判断推给每一个后端，并且要求后端再持有反射对象。只有"后端自己要展开整条祖先链"这种少见情形需要字典：它沿 `superType` / `interfaces` 走到祖先，遇到的 `Iterator<T>` 用表换成 `Iterator<String>`。

键是 `VariableType`（`raw` 让它能当键，见 §10 第 3 条），**由 `TypeAdapter#computeVariableType` 产出、不受 `TypeAdapterOverride` 影响**——override 可以把某个变量映射成自己的节点，而表必须与声明里那个节点一致，否则从声明查表会落空；值也是 IR 类型，宿主自己的变量仍映射回 `typeParams` 里那个节点。方法级类型参数不进表：它由成员自己声明，在被展开的成员上含义不变。

**跨类请求的语义**（这是 `TypeReflector` 语义能落地的关键，也是唯一有环风险的地方）：

- 请求一个"未开始"的类 → **按需触发它的完整生成**（P1–P3），memoized。
- 请求一个"已开始未完成"的类（环）→ 返回它 **P1/P2 阶段的产物**，即"未被 transform 的原始 decl"。
- 环因此天然终止，且结果与 transform 的调用顺序无关（入口顺序已固定为 `CodePath` 序）。

代价：一个插件看不到另一个插件对**环内对端**的修改。这个不一致必须写进 `package-info`，不能靠使用者猜。

`Class<?>` 参数只用于查索引，`transformClass(Class<?>, ClassDecl, ...)` 那种"把 Java 对象和 IR 并排传"的签名取消——`decl.source` 已经给了。

### 5.5 P4：normalize

1. **排序**：`constructors` / `methods` / `fields` / `beans` 按确定性键重排。
   `beans` 按 `name`，同 name 时 Getter 在 Setter 前。
2. **悬空引用清理**（Bean 是 IR 里第一个节点级引用）：
   - `Getter.accessor` / `Setter.accessor` 不在 `methods` 中 → 丢弃该节点；
   - 同一 `name` 的 Getter 与 Setter 都没了 → 属性整体消失，`field` 视图一并撤。
3. **重复 `CodePath` 检测** → `[NEKO-4130]`。
4. **`varargs` 一致性修复**：`varargs` 置位但最后参数不存在、或它的类型不是 `ArrayType` → 记 `[NEKO-4131]` 并清掉标志（见 §5.2.2）。

### 5.6 内置 transformer：位置型注解

`@ScriptInput` 与 `@ScriptOutput` 不描述类型，而描述"某个位置上的后端提示"，所以既不属于 P1（决定成员存在性），也不属于 P2（纯类型映射）。它们由一个内置 transformer 处理，`IrGen` 构造时把它放在链首，插件因此看到的是处理后的结果，而不必自己复现。

为此 `IrTransformer` 增加一个钩子：

```java
default void transformParameter(IrTransformContext context, ExecutableDecl member, ExecutableDecl.Param param) {}
```

参数必须有自己的钩子：`@ScriptInput` 挂在 `java.lang.reflect.Parameter` 上，而成员钩子拿不到它。`Param#source` 就是为此保留的。

| 注解 | 落点 | 为什么这样放 |
|---|---|---|
| `@ScriptInput` | `Param#inputShape`（`AdapterInputShape`） | 描述"脚本可以传什么"——字符串、宿主对象、带槽位的对象——是数据不是语法，中立 IR 承载它不会影响其它后端 |
| `@ScriptOutput` | `MethodDecl#returnTypeOverrides`，键是后端标识 | 注解文档写明它是 TypeScript 表达式且"不影响其它后端"，所以按后端分槽；找不到自己键的后端保留 `returnType` |

后端标识只出现在 `ScriptAnnotations.TYPESCRIPT` 一个常量上。IR 的 `returnTypeOverrides` 只承诺"某个后端要另一个类型"，不认识任何具体后端名——这比把后端名写进 `ClassDecl` 干净，也比让每个后端各自重读注解更省。

副作用：旧实现里 `outputTypeScript` 要在签名替换后手工保留（`returnSlot` 里一行），现在它在全部签名解析之后才写入，那个覆盖窗口不存在了。

## 6. 错误与诊断

`NEKO-40xx` 已被旧 `probe` 占用（`4029` 签名不可达、`4063` input shape、`4064` 空 `@ScriptOutput`、`4065` 非法视图）。probe2 新开 **`41xx`**，便于一眼区分新旧：

| 段 | 用途 |
|---|---|
| `4100–4109` | IR 构造/校验（非法 path、空 bounds、未知 `Type` 实现） |
| `4110–4119` | 类型映射（`4110` override 返回 null、`4111` 未知 `reflect.Type` 实现） |
| `4120–4129` | 生成与 transform（`4120` 插件回调异常、`4121` 继承签名不可达、`4122` 单类生成失败） |
| `4130–4139` | normalize（`4130` 重复 `CodePath`、`4131` `varargs` 与参数列表脱节、悬空 Bean、`compareTo` 与 `equals` 不一致） |
| `4140–4149` | 生成结果（`4140` 降级声明与 omission、`4141` 仅测试用的 dump 无法渲染） |

`4065`（非法 `@ScriptTypeView`）是 `api` 层已有的诊断，生成期捕获后记入诊断并回退到原始类型，不中断整类。

插件回调异常**不吞**：进 `IrGenerationResult.errors`，附声明对象路径，插件之间互不影响。

## 7. 确定性规则（全部集中，不散落）

| 规则 | 位置 |
|---|---|
| 类遍历/transform 顺序 = `TreeMap<CodePath>` 序 | `IrRoot` |
| `CodePath.compareTo` 与 `equals` 严格一致；`*` < 名字段 | `CodePath` |
| 成员排序键含 varargs/optional 标记 | P1 / P4 |
| synthetic/bridge 优先级在排序键里表达 | P1 |
| 名字不动点迭代在配对前闭合 | P1 |
| 缓存 per-run 实例化，不落静态字段 | `IrGen` / `IrTransformContext` |

最后一条对应 `package-info` 原话："type generation usually only runs once per lifecycle, keeping states might cause redundant memory consumption"。旧实现的四个 `ClassValue`（接口方法集、JS 名、类型参数模板、inputShape）与新原则冲突，改为挂在一份 per-run 的上下文里。

## 8. 测试策略

注意：`common:check`与全套测试会大量消耗时间，避免运行这两种测试，通常验证步骤只运行处于`probe2`包下的测试。完整测试只在显式要求或者`probe2`整体验收时运行。

IR 不产文本，所以没有 "parity 比对" 这个概念。三层 oracle：

1. **结构断言（主力）**。旧 `probe/ir` 下有 27 个测试 / 4659 行，但其中 **20 个 `TypeScript*Test` ≈ 3.96k 行**是 TS 渲染器测试寄生在 `ir/` 下；真正面向反射→IR 的只有 5 个文件 / 677 行，且 4/5 同时断言 TS 文本（`assertTrue(output.contains("decode(value: U): U;"))`）。**可继承的是用例集，不是断言方式。** 重点搬迁：
   - bridge 过滤（协变 override 的 Object bridge）；
   - `@RemapByPrefix` → `name` 变成映射后的名字、`javaName()` 仍是原 Java 名，`@HideFromJS` → 不出现；
   - raw vs parameterized contract 冲突（`TypeReflectorReturnContractTest` 的 14 个嵌套 fixture）；
   - 继承方法的类型变量替换（已覆盖：`aReEmittedInheritedOverloadArrivesInTheHostsScope`、`aReEmittedInheritedOverloadKeepsTheHostVariableNode`、`anInheritedOverloadIsResolvedThroughEveryLevelOfAGenericChain`、`anInterfaceWithTwoGenericParentsResolvesEachParentsOverload`、`theContextResolvesAnOrdinaryInheritedMemberInTheHostsScope`）；注解文档传递。
2. **测试专用 `IrDump`**。`src/test` 内的 canonical 缩进文本 dumper（约 60 行），配**内联 golden 字符串**（不做外部资源文件，避免来回跳转）。它不进 `src/main`、不是 backend、不在公共 API 里——`package-info` 说"formatting 是 backend 的活"，这是对边界的一次**显式例外**，仅服务于"复杂结构一眼可 diff"。
3. **充分性后端**（已实现：`src/test/.../sufficiency/ReferenceBackend.java` + `ReferenceBackendTest`）。只依赖 `probe2` 公共 API 实现的一个 printer，作为集成测试。产物没人要，价值在于**证明 API 完整**：写它时如果不得不自己拼签名，说明 IR 漏了字段。这里**不设** import 断言——"只读反射"与"反射行为"无法用规则区分。它最有价值的一条断言是 `assertFalse(rendered.contains("<unsupported"))`：只要 IR 长出这个后端表达不了的形状，测试就会把缺口打印出来。

`probe2` 目前零测试、零包外引用，所有测试都是新增。

## 9. 迁移顺序

1. `CodePath`（`Comparable` + 校验）— 纯单元测试
2. `Type` 层级 + `erasedClass()` — 擦除表逐条断言
3. `IrRoot` + `ClassDecl` / `ExecutableDecl` / `MethodDecl` / `ConstructorDecl` / `FieldDecl` / `BeanDecl` — 只用合成节点构造，验证"无需反射即可建 IR"
4. `TypeAdapter` + `TypeAdapterOverride` — 5 种 `reflect.Type` + 未知实现
5. `IrGen` P1 — 迁 §5.2 的 17 条，重点 5/7/10/11
6. `IrGen` P2 — 三个位置入口
7. `IrTransformer` + `IrTransformContext` — 跨类请求与环守卫
8. `IrGen` P4 normalize — 排序 + 悬空清理
9. `IrDump` + 内联 golden
10. `ProbePlugins` 冻结收集

## 10. 开放问题

1. **环内可见性**：`IrTransformContext` 对"进行中"的类返回 P1/P2 产物，意味着插件看不到环对端的 transform 结果。若将来需要，必须引入插件间声明的类依赖 + 拓扑排序 + 环检测，复杂度约为当前骨架的三倍。
2. **`BeanDecl.field` 的分组成本**：读写两节点共享字段引用，backend 需按 `name` 分组。若认为不可接受，则改回"单一属性节点 + 读写两槽位"的形态，代价是失去方向性类型。
3. ~~**`VariableType` 的归属**~~ **已解决（加 `raw`）**：旧 IR 的 `declaredBy`（一个声明对象引用）已删除，换成反射的 `raw`（`TypeVariable`）。`declaredBy` 映射时填不上（先出节点、声明列表后收它），参与 `equals` 会引入顺序依赖；`raw` 在映射那一刻就是入参，没有这个问题。`equals/hashCode` 以 `raw` 为准，`raw == null` 的合成节点退回比 `symbol`，且**永不与**有 `raw` 的节点相等。于是方法级 `T` 遮蔽类级 `T`（原「1% 场景」）、`Outer<T>.Inner<T>` 的两个 `T` 都能区分；`symbol` 只剩渲染与消歧的职责，改名不再动身份。连带修掉 `IrGen.typeKey` 走 `bounds` 导致的 `StackOverflowError`（自引用界 + 两个以上成员），见 `IrGenTest#twoSelfBoundedGenericMethodsSortWithoutOverflowing`。
4. **`RawType` 的表达力**：它只承载"原样文本"，没有任何类型结构。如果将来出现"按名字指代一个未加载类、但仍需要它是名义类型"的真实需求，再考虑 `NamedType`。
5. ~~**`TypeAdapterOverride` 只能产出 `JavaType`**~~ **已解决**：`JavaType` 删除后 `map` 的返回类型就是 `Type`，override 可以直接映射成 `OrType` / `RawType` / `LiteralType`，子字段也已放宽到 `Type`。测试里用 `aContainerMayHoldATypeWithNoJavaClass` 固定这个能力。
6. **`package-info` 已按本方案改写**（`erasedClass()` 的部分语义、`probe2` → `probe` 的改名计划、环内可见性）。改动后这个条目从待办中移出。
7. **`@ScriptInput` / `@ScriptOutput`：已定方案**。两者都描述"位置"而不是"类型"，所以不进 P2，而是交给内置的 `ir.gen.ScriptAnnotations`（`IrTransformer`），并且 `IrTransformer` 为此新增 `transformParameter(...)` 钩子。
   - `@ScriptInput` → `ExecutableDecl.Param#inputShape`，类型是 `AdapterInputShape`。它描述"脚本可以传什么"（字符串、宿主对象、带槽位的对象），是纯数据而不是语法，所以放中立 IR 不会污染其它后端。
   - `@ScriptOutput` → `MethodDecl#returnTypeOverrides`，键是后端标识，值是 `RawType`。中文档写明该注解是 TypeScript 专属且"不影响其它后端"，所以用**按后端分槽**而不是原地替换 `returnType`：找不到自己键的后端保留中立类型。后端标识只出现在 `ScriptAnnotations.TYPESCRIPT` 一个常量上，IR 不认识任何后端名。
   - 顺带解决了旧实现的"`outputTypeScript` 在签名替换后要手工保留"的问题：现在它在全部签名解析之后才写入，不存在被后续步骤覆盖的窗口。


## 11. 实现记录

已完成（`common/src/main/java/com/tkisor/nekojs/probe2/`，`probe2` 相关用例 90 个全绿；本次节点切分只跑了 `probe2` 范围的测试，未跑 `:common:check`）：

| 步骤 | 产物 |
|---|---|
| 1 | `CodePath`：`Comparable`、构造期校验、`isPackage` / `asPackage`；`resolve` 与错误版 `asPackage` 删除 |
| 2 | `type.Type` 根 + `Type#erasedClass()`；`AndType` / `OrType` / `LiteralType` / `RawType`；通配符改取上界 |
| 3 | `IrRoot`（`TreeMap` + `packages()` 派生视图）、`ClassDecl`（`typeParams` 是 `List<VariableType>`）、`ExecutableDecl`（含 `Param` / `Overload`）、`MethodDecl`、`ConstructorDecl`、`FieldDecl`、`BeanDecl`（`Getter` / `Setter`）、`Commentable`、`BeanNaming`、`Code` |
| 4 | `TypeAdapter`（`fromJava` / `fromJavaOrNull` / `fromJavaVariable` / `shapeOf`）、`TypeAdapterOverride`（形状优先于通配） |
| 5 | `ir.gen.IrGen` 的 P1：17 条全部落地，含继承重载补录、名字不动点、协变去重、契约恢复、降级与 omission |
| 6 | `ir.gen.IrGen` 的 P2：`returnType` / `parameterType` / `fieldType` 三个具名入口 |
| 7 | `IrTransformContext` 的生成期实现：按需生成、memoize、环守卫（`IrGen.GenerationContext`） |
| 8 | P4 normalize：全成员重排 + 悬空 Bean 清理 |
| 9 | `src/test` 内的 `IrDump`，配内联 golden |
| 10 | `ProbePlugins.irGenerator()`：读一次扩展点、把 override/transformer 拷进新的 `IrGen`，此后不再触碰静态字段；`ProbePlugin` 提供 `typeOverrides()` / `transformers()` 两个默认空实现的钩子 |
| 11 | `ir.gen.ScriptAnnotations`：内置 transformer，`IrTransformer` 新增 `transformParameter(...)`；`Param#inputShape` + `MethodDecl#returnTypeOverrides` 承载两个位置型注解 |
| 12 | 充分性后端 `ReferenceBackend`（`src/test`）：只依赖公共 API，逐类/逐成员/逐类型形状渲染，`<unsupported>` 兜底即失败 |
| — | `ir.gen.JavaContracts`（契约解析 + per-run 缓存）、`InjectDocAnnotations`（注解 → JSDoc 文本注释行）、`IrDiagnostic` / `IrGenerationResult` |

实现期发现并修正的十处：

1. `PackageDecl` 删除后，`ClassDecl.parent` 的类型改为 `IrRoot`；`IrRoot.add` 负责接线。
2. `BeanNaming` 被抽成独立类：P1 的配对逻辑与 `BeanDecl.resyncName` 必须用同一套命名规则，否则两处会漂移。
3. **`MethodDecl.source` 的类型从 `Method` 改成 `Executable`**。构造器同样需要溯源，而 `Constructor` 不是 `Method`。这一步起初只加了一个 `isConstructor` 标志，后来发现它与"在哪张列表里"重复，于是把共有部分上提成 `ExecutableDecl`、构造器独立成 `ConstructorDecl`（§4.4 与 §11 第 10 条）。
4. **Bean 配对比旧实现简单**：因为 `Setter` 节点自带 accessor，不再需要旧 `findSetterParamSlot` 去猜"这一对的写类型"——配对退化成"排好序后按属性名分组"，一次性完成。
5. **varargs 参数不再在 IR 里扁平化成组件类型**（旧 `probe` 是那样做的，理由见 §5.2.1）。`Param#type` 记录反射给出的声明类型 `T[]`，`...` 由 `ExecutableDecl#varargs` 记录——**挂在声明上而不是参数上**（§5.2.2）：Java 只允许一个变参且在最后，`variadicParam()` 就是 `params.getLast()`。旧做法带来两个真实的坑：反射路径与"契约恢复路径"必须各自记得剥一层，否则同一个方法会因为签名是否被恢复而得到不同的参数类型（实现期真的撞上了）；并且 `of(int)` 与 `of(int...)` 在 IR 里同型，排序键必须额外打标记才不撞键。后端要元素类型时做一次结构化解包（`instanceof ArrayType`）即可，`ReferenceBackend` 就是这么做的，正好证明这一点不需要反射兜底。

6. **`name` / `renameTo` 合并成一个 `name`**（§4.4）。`name` 现在是脚本看到的名字，Java 名经 `javaName()` 从 `source` 取回；旧的三件套让排序、Bean 配对、渲染、诊断各自选一个名字，属于典型的漂移源。代价是重映射可能让两个成员同名，因此 `methodKey` 与字段排序键都以 `javaName()` 收尾，`IrGenTest#twoMembersThatRemapToOneNameStillGetDistinctKeys` 守这条不变式。

7. **删除 `JavaType`、节点去 `Java` 前缀、`erasedClass()` 上移到 `Type`**（§2.1、§2.4）。`ParameterizedType` / `WildCardType` 与 JDK 同名类并存会迫使处处全限定，因此取 `ParamType` / `WildType`。容器子字段全部放宽到 `Type`，`ArrayType` 的按身份缓存随擦除可空一起删除——一对 `erasedFor`/`erased` 字段无法区分"没算过"与"算过是 null"。`VariableType.equals/hashCode` 先按 `raw` 比、再看两边都无 `raw` 时比 `symbol`：自引用边界让图有环，所以谁也不碰 `bounds`（`TypeAdapterTest#comparingACyclicVariableTerminates` 是先失败后修的证据），而 `raw` 让「同名不同变量」不再被认成同一个。

8. **遍历只保留 `visit` + `forEachChild`，没有 `parts()`；`visit` 后来改为 static 并引入 `TypeVisitor`**（§2.5）。`parts()` 对 `ParamType` 要把 owner/base/实参拼进一个新列表，而 `visit` 是唯一消费者，列表就是中间人。守卫集中在一个 walker 里：节点若自己递归调用 `Type.visit(child, sink)`，每次调用都会新建 visited 集合，环不再被切断。改成 static 是为了让节点**无法**替换遍历——default 方法可以被 override 掉守卫；顺带把"每节点一个捕获 lambda"降到"每次遍历一个 walker"。这次改动引入过一个真 bug：`visit` 起初写成 `new TypeVisitor(sink)` 直接交给 `forEachChild`，而它的契约是"不含自身"，于是静默丢掉根节点；四个断言根节点的用例当场变红，`visitReportsALeafItselfEvenThoughItHasNoChildren` 是后来补的最短钉子。`TypeVisitor` 保持普通类而非 record：自指节点会让自动生成的 `equals`/`hashCode`/`toString` 栈溢出。`TypeVisitTest` 的九个用例覆盖成员覆盖与"自身先于组件"（不断言序列，见 §2.5）、直接子节点、叶子仍被报告、自引用边界、`<U extends Number, T extends U>` 的传递性、`Map<T, T>` 去重、以及插件手搓环。

9. **类型参数改成 `VariableType` 节点，`ClassDecl.TypeParam` 与 `MethodDecl.typeParameterBounds` 双双删除**（§4.3、§4.4）。生成期由 `TypeAdapter#fromJavaVariable` 把适配器缓存里那个节点直接放进声明列表，于是 `typeParams` 与使用处是同一批对象：`IrGenTest` 用 `assertSame` 钉住"字段里的 `T` 就是声明里的 `T`"，`SyntheticIrTest` 钉住手搓 IR 也能让一个节点既当声明又当用法。随之而来两个连带修正：(a) 不再跳过 `Object` 界——`VariableType` 的空 `bounds` 是"还没填"的中间态，把无界参数表示成空列表会和它撞车，而 `erasedClass()` 对空 bounds 直接抛；(b) 类级参数的名字仍按 `JavaGenericTypes#parameterName` 消歧（`Outer<T>.Inner<T>` 会声明两个都叫 `T` 的变量），但现在是写回共享节点的 `symbol`，所以使用处跟着一起改名——这一步在旧结构里做不到，旧代码给声明列表消歧、给字段类型不消歧，两者本来就不同名。

10. **`MethodDecl` 拆成 `ExecutableDecl` / `MethodDecl` / `ConstructorDecl`**（§4.4）。`isConstructor` 与"成员在哪张列表里"是同一件事的两种写法，构造器又平白带着无意义的 `name`（值是 `Constructor#getName()` 的二进制全限定名）、`returnType`、`isStatic`、`returnTypeOverrides`。共有的 `source` / `params` / `typeParams` / `varargs` / `hidden` / `docs` / `overloads` / `parent` 上提到 `ExecutableDecl`，`Param` / `Overload` 一起搬过去——Java 继承静态嵌套类型，所以 `MethodDecl.Param` 仍是同一个类，约二十处调用点不必跟改。构造器**不存名字**：那份名字由 `ClassDecl#path` 表达，后端从 `parent` 取末段，套用渲染类型名时同一套嵌套规则；诊断打印 `<init>`。唯一破坏面是 `transformParameter` 的成员参数放宽为 `ExecutableDecl`：参数长在两种成员上，钩子只有一份，而旧实现若没写 `@Override` 会静默退化成重载、从此不再被调用。`IrGenTest#constructorsAreTheirOwnNodeAndBorrowTheirNameFromTheOwner` 钉住"构造器是自己的节点、诊断名是 `<init>`、转储里不出现全限定名"。

新增的便利方法（非契约）：`ClassDecl.addMethod` / `addConstructor` / `addField` / `addBean` 会顺手写完 `parent`，避免公共可变列表与子节点反向指针不一致——这是 `IrDump` 的 golden 第一次跑就抓到的真问题。

待实现：

| 步骤 | 内容 |
|---|---|
| — | 把 `IrGen` 接进真正的 probe 流水线（类收集、`probe.toml`、产物落盘、脚本事件），属于后续范围 |


