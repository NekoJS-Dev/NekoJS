# JSX client UI

`ClientUI` retained JSX Screens are available in **`CLIENT` scripts on NeoForge 26.x only** (not on Fabric, NeoForge 1.21.1, or dedicated servers). Configure JSX to use the automatic runtime `nekojs/jsx-runtime`.

Runnable shipped examples (install one auto-opening Screen script at a time):

- Minimal signal counter: [examples/client/counter.tsx](../examples/client/counter.tsx)
- Input, toggle, slider, and inline select: [examples/client/controls.tsx](../examples/client/controls.tsx)
- Tabs, form validation, modal dialog, and item icon: [examples/client/forms-and-dialogs.tsx](../examples/client/forms-and-dialogs.tsx)
- Multi-window desktop workspace: [examples/client/workspace.tsx](../examples/client/workspace.tsx)

## Runtime exports and primitives

Import from `nekojs/jsx-runtime`:

- Core API: `UI` (`createSignal`, `createStore`, `batch`, `createRoot`, `primitives`)
- Controlled components: `Toggle`, `Slider`, `Select`, `Tabs`, `Dialog`
- Form validation: `validateForm`, `Validators`
- 16 lowercase primitives: `screen`, `panel`, `row`, `column`, `stack`, `scroll`, `label`, `button`, `input`, `slider`, `image`, `item`, `dialog`, `spacer`, `workspace`, `window`

When structured snapshot indexing does not expand `@manual` JSX declarations, read the local `.d.ts` files directly.

## Signals, stores, and Screen mounting

Allocate signals and stores **outside** render functions so re-renders preserve state. Render callbacks and state updaters must be synchronous (return VNodes, strings, numbers, booleans, `null`/`undefined`, or arrays—never Promises or plain objects; return `null` rather than `void` to render nothing):

```tsx
import { UI } from "nekojs/jsx-runtime";

const count = UI.createSignal(0);
const state = UI.createStore({ count: 0, title: "Ready" });
// Dynamic keys: UI.createStore<Record<string, unknown>>({})

const host = ClientUI.screen("Counter", false); // (title, pausesGame)
const root = UI.createRoot(() => (
    <screen padding={12}>
        <column gap={6}>
            <label id="count">{String(count.get())}</label>
            <button id="inc" onClick={() => {
                count.update(n => n + 1);
                state.update("count", n => n + 1);
            }}>Increment</button>
        </column>
    </screen>
), host);
host.bindRoot(root);
host.open();
```

### Embedding in a caller-owned GUI region

`ClientUI.region(x, y, width, height)` mounts a JSX root inside an existing Screen or custom GUI owner using positive integer logical GUI bounds (do not call `ClientUI.screen` or expect `region.open()` to navigate Screens):

```tsx
import { UI } from "nekojs/jsx-runtime";

const count = UI.createSignal(0);
const region = ClientUI.region(24, 24, 180, 100);
const regionRoot = UI.createRoot(() => (
    <column width="fill" height="fill" padding={6} gap={6}>
        <label>Region clicks: {count.get()}</label>
        <button id="region-click" onClick={() => count.update(v => v + 1)}>Count</button>
    </column>
), region);
region.bindRoot(regionRoot);
```

Forward frame, input, and lifecycle calls from the caller in caller GUI coordinates (input methods return `true` when consumed; still forward `mouseDragged`/`mouseReleased` outside bounds while a drag is captured):

| Caller event | Adapter method |
|---|---|
| Frame draw | `render(GuiGraphicsExtractor, int mouseX, int mouseY)` |
| Pointer press / drag / release / wheel | `mouseClicked(x, y, button, modifiers)`, `mouseDragged(x, y, button)`, `mouseReleased(x, y, button)`, `mouseScrolled(x, y, delta)` |
| Keyboard / text | `keyPressed(key, modifiers)`, `charTyped(codepoint)` |
| Resize & focus | `setRegion(x, y, width, height)`, `setFocused(boolean)`, `isFocused()` |
| Close vs. detach | `close(): boolean` (retryable) vs. `dispose(): void` (terminal teardown on detach) |

## Primitives, controlled components, and validation

### Native primitives

- **`input`**: single-line text field (`maxLength` counts Unicode code points; supports `Ctrl`/`Super`+`A`/`C`/`X`/`V`, `Shift` selection, horizontal caret scrolling; strips control characters on paste; no multiline or IME composition).
- **`scroll`**: shows an automatic slim overlay scrollbar on overflow (`row` scrolls horizontally, others vertically). Overlay bars do not reserve layout width/height—add padding if content touches the edge.
- **`slider` vs. `Slider`**: lowercase `<slider>` passes a **string** `event.value` to `onChange` (`value`, `min`, `max`, `step` default to `0, 0, 100, 1`; `min < max`, `step > 0`); uppercase `<Slider>` passes a **`number`** directly to `onChange(number)`.
- **`item`**: `<item item="minecraft:diamond" count={1} itemTooltip={true} />` renders a read-only 16x16 item icon and tooltip (`item` is a resource ID string, `count` is an integer `1`–`99`, optional `tooltip: string` overrides the vanilla tooltip; invalid item IDs fail with `NEKO-6012`).

### Controlled components and reserved IDs

Every interactive node or controlled component needs a stable, root-unique `id` (inside `workspace` windows, descendant IDs are scoped per window). Components do not hold internal state—update your external signals in `onChange`:

| Component | Required / key props | Reserved child IDs |
|---|---|---|
| `Toggle` | `id`, `checked: boolean`, `onChange(boolean)`, optional `label` / `text` | Base `id` |
| `Slider` | `id`, `value: number`, `onChange(number)`, optional `min`, `max`, `step` | Base `id` |
| `Select` | `id`, `value: string`, `options: readonly { value, label, disabled? }[]`, `expanded: boolean`, `onExpandedChange(boolean)`, `onChange(string)` (inline list up to 6 rows) | `id:root`, `id:options`, `id:option:<encodeURIComponent(value)>` |
| `Tabs` | `id`, `value: string`, `tabs: [{ value, label, disabled?, render: () => ... }]`, `onChange(string)` (mounts active tab only; set explicit height inside columns) | `id:tabs`, `id:tab:<encodeURIComponent(value)>`, `id:content` |
| `Dialog` | `id`, `open: boolean`, `onOpenChange(boolean)`, optional `title`, `width`, `height` (default `80%`), `closeOnEscape`, `closeOnBackdrop` (both default `true`; wrap tall body in `scroll`) | `id:panel`, `id:content` |

### Synchronous form validation

Call `validateForm(values, rules)` on flat scalar records (`string | number | boolean | null`):

- Returns frozen `{ valid: boolean, errors: Record<string, readonly string[]> }`.
- Built-in `Validators`: `required(msg?)` (accepts `0` and `false`, rejects null/blank), `minLength(n, msg?)` / `maxLength(n, msg?)` (UTF-16 length), `numberRange(min, max, msg?)` (finite numbers/numeric strings; add a custom `(val, allValues) => string | null` rule if integers are required).

### Appearance and proportional scaling

- **`appearance` prop** (on `button`, `input`, `slider`, and their wrappers): accepts only color keys `background`, `borderColor`, `color`, `placeholderColor`, `selectionColor`, `cursorColor`, `trackColor`, `thumbColor`, plus optional state overrides `hover`, `focused`, `pressed`, `disabled` with those same keys. Colors support 32-bit ARGB ints, named colors, `#RGB`, `#RRGGBB`, and `#AARRGGBB` (**ARGB**, not CSS RGBA). Invalid appearance props report `NEKO-7008`.
- **Proportional layout**: pass `{ width, height, designWidth, designHeight }` as the root viewport and set `coordinateSpace="design"` on participating nodes (not inherited; not used on `workspace` windows).

## Multi-window workspace (`nekojs/jsx-workspace`)

`createWorkspace(host, options?)` manages multiple draggable/resizable/minimizable windows inside a single `ClientUI` host (see [examples/client/workspace.tsx](../examples/client/workspace.tsx)). Never bind a second root to the same host.

- **Controller API**: `add(id, render, config?)`, `update(id, patch)`, `activate(id)`, `show(id)`, `hide(id)`, `minimize(id)`, `maximize(id)`, `restore(id)`, `resize(id, rectPatch)`, `closeWindow(id)`, `open()`, `close()`, `isDisposed()`, `snapshot()`, and `layout()` (returns constrained live bounds, whereas `snapshot()` holds requested normal bounds and `mode`: `"normal" | "minimized" | "maximized"`).
- **Window geometry & chrome**:
  - `rect`: `{ x, y, width, height }` (default `{ x: 16, y: 16, width: 240, height: 160 }`, normal minimum `40x20`), optional `minWidth`/`minHeight`/`maxWidth`/`maxHeight`.
  - `responsiveRect`: per-axis number, `"NN%"` of work area, or `{ base, profiles: { 1: ..., 6: ... } }` (`update(id, { responsiveRect: null })` clears it; manual user drag/resize also materializes normal `rect` and clears `responsiveRect`).
  - Frame flags: `resizable`, `minimizable`, `maximizable` (default `false`), `titlebarHeight` (default `20`; `0` hides titlebar and dragging), `titlebarButtonWidth` (default `20`), `titlebarTitle` (default `true`), and workspace option `closeWhenEmpty`.
- **Minimized window presentations** (`minimizedPresentation` on `createWorkspace`—replace the initializer in `workspace.tsx` rather than creating a second workspace):
  - `"none"` (default): no built-in bar; restore programmatically.
  - `"taskbar"`: reserves `taskbarHeight` (default `28`) at the bottom with equal-width restore buttons.
  - `"floating"`: bottom-left overlay panel (`220` wide, up to `160` high) without reserving work area:

```tsx
const workspace = createWorkspace(host, { minimizedPresentation: "floating" });
```

  - Custom callback `(context: NekoWorkspaceMinimizedContext) => NekoVNode | null` returning a single `<panel>` with explicit `width`, `height`, and `anchor` (or `null`), using root-unique button IDs:

```tsx
const workspace = createWorkspace(host, {
    minimizedPresentation: context => {
        if (context.windows.length === 0) return null;
        return (
            <panel width={220} height={32} anchor="bottomRight" background="#202020">
                <row padding={4} gap={4} width="fill" height="fill">
                    {context.windows.map(window => (
                        <button key={window.id} id={`demo-workspace-restore:${window.id}`}
                            width="fill" height="fill"
                            onClick={() => context.restore(window.id)}>{window.title}</button>
                    ))}
                </row>
            </panel>
        );
    }
});
```

## Lifecycle and error codes

- Reloading `CLIENT` scripts replaces active roots and Screens cleanly; if a reload fails, the previous UI stays active. Keep render functions pure (controller mutations during render fail with `NEKO-7013`; re-entrant `root.refresh()` queues up to 32 stabilization passes).
- `root.close()` is retryable (returns `false` if busy); `root.forceClose()` is terminal owner-thread disposal.
- Common JSX error codes: `NEKO-6012` (invalid `<item>` ID), `NEKO-7004` (wrong thread), `NEKO-7007` (layout/runtime/clipboard failure), `NEKO-7008` (invalid `appearance`), `NEKO-7011` (invalid slider range/step), `NEKO-7013` (invalid workspace config/ID or render-time mutation), `NEKO-7014` (invalid region bounds or duplicate root binding). For HUD/world drawing and post-effects, see [client rendering](client-rendering.md).
