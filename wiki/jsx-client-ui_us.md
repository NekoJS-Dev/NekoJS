<!-- wiki-page: jsx-client-ui; locale: us -->

> **English** · [中文](jsx-client-ui_cn)

<a id="wiki-section-1"></a>
# JSX client UI

Build Minecraft screens with JSX, from buttons, text fields and sliders to tabs, dialogs and a multi-window desktop. You describe what the screen looks like and how its state changes. NekoJS handles layout, drawing, focus, and mouse and keyboard input.

> **Available on NeoForge 26.1.2, 26.2.0, 26.3.0 and 26.4.0 clients only.** UI scripts go in `client_scripts/` and use the global `ClientUI` object. Fabric, NeoForge 1.21.1 and dedicated servers have no `ClientUI`. See [Platform and compatibility](platform-compatibility_us).

<a id="wiki-section-2"></a>
## 1. Setup

`ClientUI` requires automatic mode. The default classic mode compiles JSX, but its `<>...</>` fragments are incompatible with the UI runtime. Enable the automatic runtime in `nekojs/config/engine.toml`.

```toml
jsxAutomaticRuntime = true
```

Save the file, **restart the game** and run `/nekojs probe` once so VS Code can offer code completion for JSX tags and properties.

> `nekojs/jsx-runtime` ships with NekoJS. The compiler imports `jsx`, `jsxs` and `Fragment` as needed. Import only the `UI` object or components you use. No npm packages are required.

<a id="wiki-section-3"></a>
## 2. Your first screen, a counter

Save this as `nekojs/client_scripts/counter.tsx` and run `/nekojs reload client`. The screen opens as soon as the reload succeeds.

```tsx
import { UI } from 'nekojs/jsx-runtime'

// 1. Keep reactive state outside the render function.
const count = UI.createSignal(0)

// 2. Create a screen host that leaves the game running.
const host = ClientUI.screen('Counter', false)

// 3. Render again whenever a signal read here changes.
const root = UI.createRoot(() => (
  <screen padding={12}>
    <column gap={8} align="center">
      <label>{`Count: ${count.get()}`}</label>
      <button id="increment" onClick={() => count.update(value => value + 1)}>
        Add one
      </button>
    </column>
  </screen>
), host)

// 4. Bind and open the screen. Press Esc to close it.
host.bindRoot(root)
host.open()
```

Keep these three rules in mind.

1. **Create signals outside the render function.** A call to `UI.createSignal()` inside `createRoot(() => ...)` resets the state on every render.
2. **Give each interactive element a unique `id`.** Buttons, text fields, sliders and other controls need a screen-wide ID to receive events such as `onClick` or `onChange`. A click handler alone cannot receive clicks.
3. **Create a new host and root to reopen a screen.** Pressing Esc disposes of the previous pair. If a key opens your screen, wrap the setup in a function and call it each time the player presses that key.

<a id="wiki-section-4"></a>
## 3. How JSX elements work

JSX provides syntax for native NekoJS GUI elements such as `<panel>`, `<row>` and `<button>`. There is no browser DOM.

- **Web tags** such as `<div>`, `<span>` and `<form>` are unavailable.
- **CSS** features such as `className`, `style={{ ... }}`, selectors and inheritance are unavailable. Properties such as `margin`, `box-shadow`, `transform`, `z-index` and `font-weight` produce an `Unsupported prop` error.
- **Java classes, vanilla widgets and `GuiGraphics`** cannot be used as tags.

Capitalized tags can refer to function components. Use them to share colors and spacing, as shown in “Components and lists” below.

<a id="wiki-section-5"></a>
### The 16 built-in elements

Lowercase tags must be one of these 16 elements. You can also call `UI.primitives()` to list them.

| Category | Element | Purpose | Common properties |
|---|---|---|---|
| **Root** | `screen` | Root container for a screen | `title`, `pausesGame`, `closeOnEscape` |
| **Layout** | `panel` | Panel with a background, border and rounded corners | `background`, `borderColor`, `borderWidth`, `radius`, `opacity` |
| | `row` | Arranges children horizontally | Shared layout properties |
| | `column` | Arranges children vertically | Shared layout properties |
| | `stack` | Draws children on top of each other | Set `anchor` on each child to select one of nine positions |
| | `scroll` | Shows a scrollbar when content overflows | `scrollX`, `scrollY`, `scrollOffset` |
| | `spacer` | Reserves empty space | Shared layout properties |
| **Display** | `label` | Displays text | `text`, `color`, `fontSize`, `font`, `wrap`, `truncate` |
| | `image` | Displays a texture or icon | `resource`, `icon`, `fit`, `crop`, `opacity` |
| | `item` | Displays a read-only item icon with a vanilla tooltip | `item`, `count`, `itemTooltip`, `tooltip` |
| **Controls** | `button` | Button | `text`, `disabled`, `tooltip`, `appearance` |
| | `input` | Single-line text field | `value`, `placeholder`, `maxLength`, `disabled`, `appearance` |
| | `slider` | Numeric slider | `value`, `min`, `max`, `step`, `disabled`, `appearance` |
| **Advanced containers** | `dialog` | Underlying modal dialog element | `title`, `closeOnEscape`, `closeOnBackdrop`. Prefer the `<Dialog>` component |
| | `workspace` / `window` | Multi-window desktop and its child windows | Managed by `createWorkspace`. See the [advanced guide](jsx-client-ui-advanced_us) |

> Supply text for `<label>` and `<button>` as children (`<label>Hello</label>`) or through the `text` property. You can mix strings, numbers, fragments and nested arrays. The runtime skips `undefined`, `null` and booleans. For example, `<label>A{["B", [undefined, false, 0]]}</label>` displays `AB0`. Children of these controls must resolve to text.

<a id="wiki-section-6"></a>
## 4. Layout and responsive sizing

Lengths use Minecraft GUI pixels. Elements share these layout properties.

- **Size.** Set `width`, `height`, `minWidth`, `maxWidth`, `minHeight` or `maxHeight` to a number such as `120`, `"auto"`, `"fill"` for the remaining space, or a percentage such as `"80%"`.
- **Spacing.** Use `gap` between children and `padding` on all four sides. For outer spacing, use the parent's `padding` or `gap`, or add a `<spacer />`. There is no `margin` property.
- **Alignment**
  - `align` controls the cross axis and accepts `"start"`, `"center"`, `"end"` or `"stretch"`.
  - `justify` controls the main axis and accepts `"start"`, `"center"`, `"end"`, `"spaceBetween"` or `"spaceAround"`.
- **Direction and stacking.** Set `direction` to `"row"` or `"column"`. Inside a `<stack>`, `anchor` places a child at one of nine positions, including `"topLeft"`, `"center"` and `"bottomRight"`. Later children draw on top.
- **Visibility and identity.** Set `visible` to a boolean. Use `id` for events and focus, and `key` to identify list items.

```tsx
<panel width="80%" minWidth={240} maxWidth={640} padding={12}>
  <label>Grows with the window but never narrower than 240 pixels</label>
</panel>
```

<a id="wiki-section-7"></a>
### Scrolling (`<scroll>`)

Wrap content that may overflow in a `<scroll>`. When it overflows, a thin scrollbar appears. Drag the thumb or click the track to move one page.
- Set `direction="row"` to scroll horizontally. The default is vertical.
- The scrollbar overlays the content edge and takes no layout space. Add some `padding` to the inner container to leave room for text.
- Put long text in a `<label>` inside a `<scroll>`. NekoJS measures and wraps it using the game font.

<a id="wiki-section-8"></a>
### Adapting to window size with profiles

To adapt to window size and GUI scale, set sizes, spacing, alignment or `visible` to a responsive value of the form `{ base, profiles: { tier: value } }`.

```tsx
<column
  padding={{ base: 8, profiles: { 1: 4, 5: 16, 6: 24 } }}
  gap={{ base: 6, profiles: { 1: 3, 6: 12 } }}
>
  {/* ... */}
</column>
```

NekoJS calculates a tier from **1 to 6** for each screen dimension in GUI pixels and uses the lower tier.

| Tier | Minimum width | Minimum height | How NekoJS picks a value |
|---|---|---|---|
| 1 | None | None | It first tries the current tier, then the nearest lower tier you supplied, then `base`. It never looks up a higher tier. In the example, `padding` for tiers 1 through 6 is `4, 4, 4, 4, 16, 24`. |
| 2 | 320 | 180 | |
| 3 | 480 | 240 | |
| 4 | 640 | 360 | |
| 5 | 854 | 480 | |
| 6 | 1280 | 720 | |

> Resizing recalculates the layout without calling the render function again. Colors do not accept responsive values.

<details>
<summary>💡 Translating HTML and CSS layouts into NekoJS</summary>

| HTML or CSS | NekoJS | Notes |
|---|---|---|
| `<div>` | `<column>` | Vertical by default |
| `display: flex; flex-direction: row` | `<row>` | `gap` maps directly |
| An overlay with `position: absolute` | `<stack>` and a child `anchor` | Nine anchor positions |
| `overflow: auto` | `<scroll>` | Scrollbar appears on overflow |
| `<span>`, `<p>` | `<label>` | |
| `<img src="...">` | `<image resource="...">` | Use a Minecraft resource ID such as `mymod:gui/panel` |
| `flex: 1` | `width="fill"` or `height="fill"` | Takes the remaining space |
| `@media` | `{ base, profiles }` | Adapts to tiers 1 through 6 |
| `z-index` | Child order inside `<stack>` | Later children draw on top |
| `margin` | Parent `gap` or `padding`, or `<spacer>` | There is no margin property |
| CSS Grid, animation, shadows, gradients | No equivalent property | Combine `<row>` and `<column>` for a grid |
</details>

<a id="wiki-section-9"></a>
## 5. Styles, colors and textures

Set visual properties directly on the element that uses them.

- **`<panel>`** accepts `background`, `borderColor`, `borderWidth`, `radius` for rounded corners and `opacity` from `0` to `1`.
- **`<label>`** accepts `color`, `fontSize`, `font` for the font resource ID, `wrap` and `truncate`.
- **`<image>`** accepts `resource` or `icon` for the texture, `fit` for scaling (`"contain"`, `"cover"` or `"stretch"`), `crop` as `{ x, y, width, height }` or an array of four numbers, and `opacity`.

> **Resource IDs.** Use Minecraft resource IDs such as `mymod:gui/panel` for `resource`, `icon` and `font`. File paths and URLs are unsupported. Check `/nekojs error` for missing resources.

<a id="wiki-section-10"></a>
### Color formats and alpha order

Choose one of three color formats.
1. **Hex strings** such as `#RGB`, `#RRGGBB` or `#AARRGGBB`.
2. **ARGB integers** such as `0xFF4C566A`.
3. **Basic color names** such as `"red"`, `"navy"`, `"white"` or `"transparent"`.

> ⚠️ **Eight-digit hex puts alpha first** (`#AARRGGBB`). CSS uses `#RRGGBBAA`. For half-transparent white use `#80FFFFFF`. The runtime does not support `rgb()`, `rgba()` or `hsl()`.

<a id="wiki-section-11"></a>
### Reusing colors and styles

Keep colors in a plain object and reuse them in a function component.

```tsx
const COLORS = {
  surface: '#20252B',
  border: '#4C566A',
  text: '#E5E9F0'
}

function Card({ title, children }: { title: string, children?: ReturnType<typeof UI.element> }) {
  return (
    <panel background={COLORS.surface} borderColor={COLORS.border} borderWidth={1} radius={4} padding={8} gap={4}>
      <label color={COLORS.text}>{title}</label>
      {children}
    </panel>
  )
}
```

<a id="wiki-section-12"></a>
### Control colors (`appearance`)

Buttons, inputs, sliders and the `Toggle`, `Slider`, `Select` and `Tabs` components accept an `appearance` object to customize colors for each state.

```tsx
const myAppearance = {
  background: '#20252B',
  borderColor: '#708090',
  color: '#FFFFFF',
  hover: { background: '#303B46' },
  focused: { borderColor: '#88C0D0' },
  pressed: { background: '#405466' },
  disabled: { color: '#777777', background: '#181C20' }
}
```

- **Eight color fields** are available. Use `background`, `borderColor`, `color`, `placeholderColor`, `selectionColor`, `cursorColor`, `trackColor` or `thumbColor`. The `hover`, `focused`, `pressed` and `disabled` state objects accept only these fields. Other fields report `NEKO-7008`.
- **Later states take priority.** Colors apply in the order base → `hover` → `focused` → `pressed` → `disabled`.

<a id="wiki-section-13"></a>
## 6. State and events

<a id="wiki-section-14"></a>
### Signals for individual values

Use `UI.createSignal(initial)` to hold a single reactive value.

```tsx
const query = UI.createSignal('')

const root = UI.createRoot(() => (
  <column gap={6}>
    <input
      id="query"
      value={query.get()}
      placeholder="Search..."
      onChange={event => query.set(event.value || '')}
    />
    <label>{`Query: ${query.get()}`}</label>
  </column>
), host)
```

- `get()` reads the current value. A signal read during rendering updates the screen when it changes.
- `set(newValue)` sets the value directly.
- `update(old => newValue)` computes a new value from the previous one.

<a id="wiki-section-15"></a>
### Stores and batch updates

Group related fields in `UI.createStore`. Wrap several changes in `UI.batch` to update the screen only once.

```javascript
const form = UI.createStore({ name: '', enabled: true })

UI.batch(() => {
  form.set('name', 'Neko')
  form.update('name', old => old + 'JS')
  form.set('enabled', false)
})

console.log(form.get('name'), form.snapshot())
```

> Signals and stores live in client memory. After `/nekojs reload client` or a restart, they return to their initial values. For persistence or server synchronization, see [Data and state](data-and-state_us).

<a id="wiki-section-16"></a>
### Handling events

| Property | When it fires |
|---|---|
| `onClick` | A click, or Enter or Space on a focused button |
| `onRelease` | A mouse button is released |
| `onScroll` | The mouse wheel moves |
| `onKey` | A key is pressed |
| `onTextInput` | A character is typed |
| `onFocus` / `onBlur` | An element gains or loses focus |
| `onChange` | The value of an `<input>` or `<slider>` changes |
| `onSubmit` | Enter is pressed in an `<input>` |

Handlers receive an event object. Common fields are `type`, `target` (the element's `id`), `x`, `y`, `button`, `key`, `value` and `delta`.

**Event behavior**
- **Unique IDs.** An element needs an `id` to receive events.
- **Callback values.** For lowercase `<input>` and `<slider>`, `onChange` receives an event with a **string** in `event.value`. Capitalized `<Slider>` passes a number directly. See the [advanced guide](jsx-client-ui-advanced_us).
- **Event routing.** There is no bubbling, `preventDefault()` or `stopPropagation()`.
- **Disabled controls** do not receive interactions.
- **Errors in handlers** are logged once. The rest of the screen keeps working.

<a id="wiki-section-17"></a>
## 7. Components and lists

Split larger screens into function components. **Define component functions outside the render function.** Give each list item a stable, unique `key`.

```tsx
function ItemRow({ name, desc }: { key?: string, name: string, desc: string }) {
  return (
    <panel background="#20252B" padding={8} gap={4}>
      <label color="#E5E9F0">{name}</label>
      <label color="#A0A0A0">{desc}</label>
    </panel>
  )
}

const items = [
  { id: 'diamond', name: 'Diamond', desc: 'Very rare' },
  { id: 'dirt', name: 'Dirt', desc: 'Plentiful' }
]

const root = UI.createRoot(() => (
  <scroll width="fill" height="fill">
    <column gap={6}>
      {items.map(item => (
        <ItemRow key={item.id} name={item.name} desc={item.desc} />
      ))}
    </column>
  </scroll>
), host)
```

> To create elements in code, call `UI.element(type, props, key)`. For example, `UI.element(Card, { title: "Diamond" }, "a")` creates a card.

<a id="wiki-section-18"></a>
### Read-only item icons (`<item>`)

Use `<item>` to display an item icon with its vanilla tooltip.

```tsx
<item id="preview-diamond" item="minecraft:diamond" count={1} itemTooltip={true} width={32} height={32} />
```

- Pass a registered item ID string to `item`. An `ItemStack` is unsupported. Unknown IDs report `NEKO-6012`.
- `count` is an integer from `1` to `99` and defaults to `1`.
- `itemTooltip` defaults to `true`. Set `tooltip="Custom text"` to override the vanilla tooltip.
- An icon is read-only. Players cannot take items from it or change their inventory.

<a id="wiki-section-19"></a>
## 8. Translation, lifecycle and troubleshooting

<a id="wiki-section-20"></a>
### Translating UI text (`I18n`)

Client scripts on every platform can use the global `I18n` object to look up translations in the player's current language.

```javascript
const done = I18n.translate('gui.done') // Returns the key if missing.
const hello = I18n.translateWithFallback('mymod.hello', 'Hello, %s', 'Alex') // Uses the fallback if missing.
if (I18n.has('mymod.title')) {
  console.log('Current language: ', I18n.languageCode) // For example, "en_us".
}
```

When the language changes, previously computed strings stay the same. Look up translations again when reopening the screen. Use `Text.translatable(...)` for messages sent to players by a server script.

<a id="wiki-section-21"></a>
### Closing, reloading and debugging

- **Closing a screen.** Esc closes the screen unless you set `closeOnEscape={false}` on `<screen>`. A script can call `host.close()`, which returns `true` on success.
- **Reloading.** A new screen appears only after the client scripts finish loading successfully. A successful `/nekojs reload client` closes old screens. If the reload fails, the existing screen and last working scripts stay active.

<details>
<summary>Debugging methods on <code>root</code></summary>

| Method | What it does |
|---|---|
| `root.refresh()` | Triggers a render manually |
| `root.layout()` | Reads the current layout tree for debugging |
| `root.dispatch(id, eventName, event)` | Fires an element's event from code, for example `root.dispatch('increment', 'click', {})` |
| `root.isDisposed()` | Checks whether the screen has been disposed of |
</details>

<a id="wiki-section-22"></a>
### Common errors

When rendering or layout fails, the screen keeps its last good state. Read the details in `/nekojs error` or see the [error and log reference](error-reference_us).

| Code | Common cause | Fix |
|---|---|---|
| `NEKO-7001` | A closed screen or an object from old scripts was reused | Create a new host and root when reopening or reloading |
| `NEKO-7003` | The host was created outside a client script | Call `ClientUI` from `client_scripts/` |
| `NEKO-7004` | A background thread changed the UI | Update the UI on the client thread or in UI callbacks |
| `NEKO-7007` | Rendering, layout or an event handler failed, possibly due to an unsupported property such as `style` | Check `/nekojs error` for the property or line number |
| `NEKO-7008` | The `appearance` object contains an unsupported field | Use only the eight color fields listed above |
| `NEKO-7011` | Invalid slider range, step or value | Check that `min < max`, `step > 0` and `value` is in range |
| `NEKO-7012` | Invalid `<Dialog>` properties | Check the dialog's `id` and `title` |
| `NEKO-7013` | Invalid workspace or window configuration | Check window IDs and `workspace.add()` settings |
| `NEKO-7014` | Two roots share one host or the region dimensions are invalid | Call `bindRoot` once per host |
| `NEKO-6012` | An `<item>` refers to an unknown item ID | Check the item registry name |

<a id="wiki-section-23"></a>
## 9. Advanced topics and related APIs

For more complex interactions, continue with the advanced guide.

- 👉 **[JSX advanced controls and workspace](jsx-client-ui-advanced_us)** covers controlled components (`Toggle`, `Slider` and `Select`), tabs (`Tabs`), validation (`validateForm`), modal dialogs (`Dialog`), multi-window desktops (`createWorkspace`) and embedding a JSX region in a Java screen with `ClientUI.region`.

<a id="wiki-section-24"></a>
### Choosing a UI approach

JSX suits interactive panels with buttons and text fields. For a persistent HUD or world effects, use the appropriate drawing events.

| Need | Recommended approach | Reference |
|---|---|---|
| Settings, forms, lists and custom dialogs | **JSX client UI** | This page and the [advanced guide](jsx-client-ui-advanced_us) |
| Persistent text, bars or icons on the HUD | `ClientEvents.hud` / `hudRender` | [Client rendering and post effects](client-rendering_us) |
| Hints drawn over an existing screen or inventory | `ClientEvents.screenRender` | [Client rendering and post effects](client-rendering_us) |
| Outlines, paths or highlighted blocks in the world | `ClientEvents.worldRender` | [Client rendering and post effects](client-rendering_us) |
| Container screens with inventory slots and server synchronization | A Java mod or plugin | [Plugin development](plugin-development_us) |

HUD and world drawing run every frame. You specify the coordinates and handle any layout or focus yourself. Import `ClientEvents` from the event module to draw a quest reminder.

```javascript
import { ClientEvents } from "nekojs:event/versioned";

ClientEvents.hud(painter => {
  painter.rect(8, 8, 120, 18, 0xB020252B)
  painter.text('Quest in progress', 14, 14, 0xFFFFFFFF)
})
```

> **Current limits.** JSX screens are unavailable on Fabric and NeoForge 1.21.1. The runtime does not support real inventory slots, inventory synchronization, CSS, grid layout, animation, shadows, gradients, React hooks such as `useState`, drag and drop, virtualized lists, multi-line text fields or IME candidate windows.

See also [TypeScript and JSX](typescript-and-jsx_us), [Client rendering and post effects](client-rendering_us), [Event reference](event-reference_us) and [Platform and compatibility](platform-compatibility_us).

<!-- wiki-nav -->

---

[Previous: TypeScript and JSX](typescript-and-jsx_us) · [Contents](Home) · [Next: Client rendering and post effects](client-rendering_us)
