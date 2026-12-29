<!-- wiki-page: jsx-client-ui-advanced; locale: us -->

> **English** · [中文](jsx-client-ui-advanced_cn)

<a id="wiki-section-1"></a>
# JSX advanced controls and workspace

This guide builds on [JSX client UI](jsx-client-ui_us). It covers switches, sliders, selection lists, tabs, form validation, modal dialogs, and multi-window workspaces. The final section explains how Java plugin authors can embed JSX in an existing screen.

> Save these examples under `nekojs/client_scripts/` on any supported NeoForge or Fabric client. Restart the game if you switch to `jsxAutomaticRuntime = true` as shown in the introductory guide. Enable only one example that opens a screen at a time. Save your changes and run `/nekojs reload client`.

<a id="wiki-section-2"></a>
## 1. Controlled components (Toggle, Slider and Select)

Import `Toggle` for a switch, `Slider` for a numeric slider and `Select` for a selection list from `nekojs/jsx-runtime`.

These are **controlled components**. Your script owns their state. Pass the current signal value on each render and update the signal in `onChange`.

<a id="wiki-section-3"></a>
### Component properties

| Component | Required properties | Options and behavior |
|---|---|---|
| `<Toggle>` | `id`, `checked`, `onChange(boolean)` | `label` displays text next to the switch. You can also set `disabled` and `appearance`. |
| `<Slider>` | `id`, `value`, `onChange(number)` | `min` defaults to `0`, `max` to `100` and `step` to `1`. You can set `disabled` and `appearance`.<br>The capitalized `<Slider>` passes a **number** to `onChange`. Lowercase `<slider>` passes an event with a string value. |
| `<Select>` | `id`, `value`, `options`, `expanded`, `onExpandedChange(boolean)`, `onChange(string)` | Use `[{ value, label, disabled? }]` for `options`. Values must be unique and include the current selection.<br>The list expands in place and displays up to six rows. Scroll to see more. |

> **Input and control behavior**
> - **Text fields** support a single line. `maxLength` limits the character count. There is no IME candidate window. Use Ctrl+A to select all, Shift+arrows to extend the selection, and Ctrl+C, X or V to copy, cut or paste. Use Cmd on macOS. Pasting removes line breaks and tabs.
> - **Sliders** require `min < max`, `step > 0` and a `value` within range. Invalid settings report `NEKO-7011`. Dragging snaps to `step`. Focus the slider and use the arrow keys, or drag to either end or press Home or End to reach `min` or `max` exactly.
> - **Derived IDs** belong to a component's internal elements. For example, a `Select` with `id="quality"` also uses `quality:root`, `quality:options` and `quality:option:...`. Keep those IDs free.

<details>
<summary>📄 Complete controls example (<code>client_scripts/controls.tsx</code>)</summary>

The summary starts at `enabled=true; volume=40; quality=balanced`. Turn off Enable volume to disable the slider, then turn it back on and use the keyboard to adjust it. Pick Fast and check that the summary shows `quality=fast`. Unavailable stays disabled. Try selecting, copying and pasting text in the input. Close the screen and reload the client scripts to reset the example.

```tsx
import { UI, Toggle, Slider, Select } from "nekojs/jsx-runtime";

const text = UI.createSignal("Paste or type a long single-line message here.");
const enabled = UI.createSignal(true);
const volume = UI.createSignal(40);
const quality = UI.createSignal("balanced");
const expanded = UI.createSignal(false);

const options = [
  { value: "balanced", label: "Balanced" },
  { value: "fast", label: "Fast" },
  { value: "unavailable", label: "Unavailable", disabled: true }
];

const appearance = {
  background: "#20252B",
  borderColor: "#708090",
  color: "#FFFFFF",
  placeholderColor: "#A0A0A0",
  selectionColor: "#804488CC",
  cursorColor: "#FFFFFF",
  trackColor: "#4C566A",
  thumbColor: "#88C0D0",
  hover: { background: "#303B46" },
  focused: { borderColor: "#88C0D0" },
  pressed: { background: "#405466" },
  disabled: { color: "#777777", background: "#181C20" }
};

const host = ClientUI.screen("Authoring controls", false);
const root = UI.createRoot(() => (
  <screen padding={12}>
    <scroll id="controls-scroll" width="fill" height="fill">
      <column gap={8} width={280}>
        <label>Clipboard and controlled components</label>
        <input id="controls-text" width="fill" height={20}
          value={text.get()} maxLength={160} appearance={appearance}
          onChange={event => text.set(event.value || "")} />
        <Toggle id="controls-enabled" width="fill" height={20}
          checked={enabled.get()} label="Enable volume"
          appearance={appearance} onChange={value => enabled.set(value)} />
        <Slider id="controls-volume" width="fill" height={20}
          value={volume.get()} min={0} max={100} step={5}
          disabled={!enabled.get()} appearance={appearance}
          onChange={value => volume.set(value)} />
        <Select id="controls-quality" width="fill"
          value={quality.get()} options={options} expanded={expanded.get()}
          onExpandedChange={value => expanded.set(value)}
          appearance={appearance} onChange={value => quality.set(value)} />
        <label id="controls-summary">{
          `enabled=${enabled.get()}; volume=${volume.get()}; quality=${quality.get()}`
        }</label>
      </column>
    </scroll>
  </screen>
), host);

host.bindRoot(root);
host.open();
```
</details>

<a id="wiki-section-4"></a>
## 2. Tabs, form validation and dialogs

Import `Tabs`, `Dialog`, `validateForm` and `Validators` from `nekojs/jsx-runtime` to build a settings screen with several tabs and a confirmation dialog that opens after validation.

<a id="wiki-section-5"></a>
### Tabs (`<Tabs>`)

`Tabs` requires `id`, the selected `value`, `tabs` and `onChange`. Each tab has the shape `{ value, label, disabled?, render }`.

```tsx
const currentTab = UI.createSignal("profile");
const tabs = [
  { value: "profile", label: "Profile", render: () => <label>Profile details</label> },
  { value: "preview", label: "Preview", render: () => <label>Preview content</label> },
  { value: "locked", label: "Locked", disabled: true, render: () => <label>Not selectable</label> }
];

// Use this inside the render function.
<Tabs id="my-tabs" width="fill" height={190} value={currentTab.get()} tabs={tabs}
  onChange={val => currentTab.set(val)} />
```

- **Rendering on demand.** Only the selected tab's `render` runs. Keep input values in external signals so they survive switching tabs.
- **Sizing.** `<Tabs>` fills its parent by default. Give it an explicit `height` if buttons or text appear below it.
- **Keyboard navigation.** Focus the tab bar and press the arrow keys, Home or End to switch tabs. Navigation skips disabled tabs.

<a id="wiki-section-6"></a>
### Form validation (`validateForm`)

`validateForm(values, rules)` checks data and returns `{ valid: boolean, errors: { [field]: string[] } }`. Your script decides how to show the errors and when to submit the form.

```javascript
const result = validateForm({ name: name.get(), qty: quantity.get() }, {
  name: [
    Validators.required("Enter a name"),
    Validators.maxLength(24, "Use at most 24 characters")
  ],
  qty: [
    Validators.required("Enter a quantity"),
    Validators.numberRange(1, 64, "Quantity must be between 1 and 64"),
    // A custom rule takes (value, values) and returns an error message or null.
    val => Number.isInteger(Number(val)) ? null : "Quantity must be a whole number"
  ]
});

if (!result.valid) {
  // result.errors contains only fields that failed validation.
}
```

- `Validators.required(msg?)` treats whitespace-only strings as empty and accepts `0` and `false`. Use `Validators.minLength(n, msg?)` and `Validators.maxLength(n, msg?)` to check string length. `Validators.numberRange(min, max, msg?)` checks the range. Add a separate rule for whole numbers. All rules must run synchronously.

<a id="wiki-section-7"></a>
### Modal dialogs (`<Dialog>`)

`Dialog` requires `id`, `open` and `onOpenChange`. The `title` is optional. Both `width` and `height` default to `80%`. Both `closeOnEscape` and `closeOnBackdrop` default to `true`. Wrap tall content in a `<scroll>` inside the dialog.

```tsx
<Dialog id="confirm-dialog" open={dialogOpen.get()} title="Confirm submission"
  onOpenChange={open => dialogOpen.set(open)}>
  <column gap={8}>
    <label>Apply these settings?</label>
    <button id="btn-ok" onClick={() => dialogOpen.set(false)}>Confirm</button>
  </column>
</Dialog>
```

- **Closing the dialog.** Esc or a click on the backdrop calls `onOpenChange(false)`. Set `dialogOpen` to `false` in the callback to close the dialog. To disable either action, set `closeOnEscape={false}` or `closeOnBackdrop={false}`.
- **Modal input.** While the dialog is open, clicks, scrolling and keystrokes stay within it. Tab cycles through its controls. Esc closes only the dialog and leaves the screen open.

<details>
<summary>📄 Complete example with tabs, validation and a confirmation dialog (<code>client_scripts/forms-and-dialogs.tsx</code>)</summary>

```tsx
import { UI, Tabs, Dialog, validateForm, Validators } from "nekojs/jsx-runtime";

const tab = UI.createSignal("profile");
const name = UI.createSignal("");
const quantity = UI.createSignal("1");
const errors = UI.createSignal("");
const dialogOpen = UI.createSignal(false);
const reviewed = UI.createSignal({ name: "", quantity: 1 });
const status = UI.createSignal("Nothing confirmed");
const backgroundClicks = UI.createSignal(0);

function review() {
  const values = { name: name.get(), quantity: quantity.get() };
  const result = validateForm(values, {
    name: [Validators.required("Enter a name"), Validators.maxLength(24, "Use at most 24 characters")],
    quantity: [
      Validators.required("Enter a quantity"),
      Validators.numberRange(1, 64, "Quantity must be between 1 and 64"),
      value => Number.isInteger(Number(value)) ? null : "Quantity must be a whole number"
    ]
  });
  errors.set(Object.keys(result.errors).map(field => result.errors[field].join("; ")).join(" | "));
  if (!result.valid) return;
  reviewed.set({ name: values.name.trim(), quantity: Number(values.quantity) });
  dialogOpen.set(true);
}

const tabs = [
  {
    value: "profile", label: "Profile", render: () => (
      <column gap={6} width="fill">
        <label>Name and requested quantity (local preview only)</label>
        <input id="forms-name" width="fill" height={20} value={name.get()} maxLength={24}
          placeholder="Name" onChange={event => name.set(event.value || "")} />
        <input id="forms-quantity" width="fill" height={20} value={quantity.get()} maxLength={8}
          placeholder="Whole number 1..64" onChange={event => quantity.set(event.value || "")} />
        <label id="forms-errors">{errors.get()}</label>
        <button id="forms-review" height={20} onClick={review}>Review</button>
      </column>
    )
  },
  {
    value: "preview", label: "Preview", render: () => (
      <column gap={6}>
        <item id="forms-preview-item" item="minecraft:diamond" count={1} itemTooltip={true}
          width={32} height={32} />
        <label>Read-only icon and tooltip; no inventory is changed.</label>
      </column>
    )
  },
  { value: "locked", label: "Locked", disabled: true, render: () => <label>Not selectable</label> }
];

const host = ClientUI.screen("Authoring forms and dialogs", false);
const root = UI.createRoot(() => (
  <screen padding={12}>
    <scroll id="forms-scroll" width="fill" height="fill">
      <column gap={8} width="fill">
        <Tabs id="forms-tabs" width="fill" height={190} value={tab.get()} tabs={tabs}
          onChange={value => tab.set(value)} />
        <button id="forms-background" height={20}
          onClick={() => backgroundClicks.update(value => value + 1)}>Background action</button>
        <label id="forms-background-count">{"Background clicks: " + backgroundClicks.get()}</label>
        <label id="forms-status">{status.get()}</label>
      </column>
    </scroll>
    <Dialog id="forms-dialog" open={dialogOpen.get()} title="Confirm local profile"
      onOpenChange={value => dialogOpen.set(value)}>
      <scroll id="forms-dialog-scroll" width="fill" height="fill">
        <column gap={8} width="fill">
          <label>{reviewed.get().name + " x" + reviewed.get().quantity}</label>
          <label>Confirmation changes only this screen, not a world or inventory.</label>
          <button id="forms-cancel" height={20} onClick={() => dialogOpen.set(false)}>Cancel</button>
          <button id="forms-confirm" height={20} onClick={() => {
            status.set("Confirmed " + reviewed.get().name + " x" + reviewed.get().quantity);
            dialogOpen.set(false);
          }}>Confirm</button>
        </column>
      </scroll>
    </Dialog>
  </screen>
), host);

host.bindRoot(root);
host.open();
```

This example changes only the current screen's state. Try these checks.

1. Leave the name empty and click Review. An error appears and the dialog stays closed.
2. Try quantities of `0`, `65`, `abc` and `1.5`. All four are rejected.
3. Enter `Alex` and `3`, then click Review. Cancel, Esc or a click on the backdrop closes the dialog without changing the status.
4. Review again and click Confirm. The status changes to `Confirmed Alex x3`.
5. Check that the Background action button behind the open dialog cannot be clicked.
6. Preview shows a diamond icon and Locked cannot be selected. Switch back to Profile to see your previous input.
</details>

<a id="wiki-section-8"></a>
## 3. Multi-window workspace

Import `createWorkspace` from `nekojs/jsx-workspace` to put several windows inside one Minecraft screen. Players can drag title bars to move windows, drag edges to resize them, minimize them to a taskbar, maximize them, or close them individually.

<a id="wiki-section-9"></a>
### Setting up a workspace

1. **Create the workspace.** `createWorkspace(host, options)` creates and binds the root itself. Do not call `UI.createRoot` or `host.bindRoot` again.
2. **Add windows.** Call `workspace.add(id, render, config)`. Create signals outside each render function. Hidden or minimized windows continue to receive state updates. Hiding or minimizing a window does not save the data.
3. **Choose IDs.** Elements in different windows can share an `id`. Each ID must be unique within its window.
4. **Open the desktop.** After configuring the windows, call `workspace.open()`.

<a id="wiki-section-10"></a>
### Window controls and settings

Use the following methods on `workspace`. Keep these calls outside the window's render function.

| Method | What it does |
|---|---|
| `add(id, render, config?)` | Adds a window |
| `update(id, patch)` | Changes window settings or replaces the `render` function |
| `activate(id)` | Brings the window to the front, restoring it first if minimized |
| `show(id)` / `hide(id)` | Shows or hides a window and keeps its state |
| `minimize(id)` / `maximize(id)` / `restore(id)` | Minimizes, maximizes or restores a window |
| `resize(id, rect)` | Changes the position or size with `{ x, y, width, height }` |
| `closeWindow(id)` | Closes and removes the window |
| `open()` / `close()` | Opens or closes the whole workspace |
| `snapshot()` | Reads a snapshot of all windows |

Use the third argument of `workspace.add(id, render, config)` to configure the window.
- **Appearance.** Set `title` for the title text. Both `titlebarHeight` and `titlebarButtonWidth` default to `20`. Set `titlebarTitle: false` to hide only the title text. A height of `0` hides the buttons too, so provide another way to restore the window.
- **Position and size.** The default `rect` is `{ x: 16, y: 16, width: 240, height: 160 }`. Use `minWidth`, `minHeight`, `maxWidth` and `maxHeight` to limit resizing. The minimum size cannot go below 40 × 20.
- **Responsive bounds.** Each `responsiveRect` field accepts a number, a percentage of the workspace or `{ base, profiles }`. When the player drags or resizes the window, the new bounds replace the responsive settings.
- **Window actions.** Set `resizable`, `minimizable` or `maximizable` to enable each action. All three default to `false`.

<a id="wiki-section-11"></a>
### Where minimized windows go (`minimizedPresentation`)

Pass `minimizedPresentation` to `createWorkspace(host, { minimizedPresentation: ... })` to choose how players restore minimized windows.
- `"none"` is the default. Minimized windows disappear. Provide a button that calls `workspace.restore(id)`.
- `"taskbar"` reserves a bar at the bottom even when no windows are minimized. `taskbarHeight` defaults to `28`.
- `"floating"` puts a small panel in the bottom-left corner without reducing the workspace height.
- **A custom function** such as `context => <panel ...>...</panel>` can draw your own restore panel.

<details>
<summary>📄 Workspace and custom restore panel example (<code>client_scripts/workspace.tsx</code>)</summary>

```tsx
import { UI } from "nekojs/jsx-runtime";
import { createWorkspace } from "nekojs/jsx-workspace";

const note = UI.createSignal("Draft note");
const toolText = UI.createSignal("Tool input");
const saved = UI.createSignal(0);
const clicks = UI.createSignal(0);

const host = ClientUI.screen("Authoring workspace", false);
const workspace = createWorkspace(host, {
  minimizedPresentation: "taskbar",
  taskbarHeight: 28
});

workspace.add("notes", () => (
  <scroll width="fill" height="fill">
    <column padding={6} gap={6} width="fill">
      <input id="notes-text" width="fill" height={20} maxLength={80}
        value={note.get()} onChange={event => note.set(event.value || "")} />
      <button id="notes-save" height={20} onClick={() => saved.update(v => v + 1)}>
        Save locally
      </button>
      <label id="notes-count">{"Notes saved: " + saved.get()}</label>
    </column>
  </scroll>
), {
  title: "Notes", rect: { x: 12, y: 12, width: 190, height: 136 },
  responsiveRect: {
    x: { base: 12, profiles: { 1: 8, 2: 12 } },
    width: { base: 190, profiles: { 1: "70%", 2: "60%" } },
    height: "65%"
  },
  minWidth: 160, minHeight: 100, maxWidth: 480, maxHeight: 320,
  resizable: true, minimizable: true, maximizable: true,
  titlebarHeight: 24, titlebarButtonWidth: 18, titlebarTitle: true
});

workspace.add("tools", () => (
  <scroll width="fill" height="fill">
    <column padding={6} gap={6} width="fill">
      <input id="tools-text" width="fill" height={20} maxLength={80}
        value={toolText.get()} onChange={event => toolText.set(event.value || "")} />
      <button id="tools-click" height={20} onClick={() => clicks.update(v => v + 1)}>
        Count this window
      </button>
      <label id="tools-count">{"Tools clicks: " + clicks.get()}</label>
    </column>
  </scroll>
), {
  title: "Tools", rect: { x: 90, y: 42, width: 190, height: 136 },
  minWidth: 140, minHeight: 100,
  resizable: true, minimizable: true, maximizable: true,
  titlebarTitle: false
});

workspace.add("preview", () => (
  <scroll width="fill" height="fill">
    <column padding={6} gap={6} width="fill">
      <item id="preview-item" item="minecraft:diamond" count={1} />
      <label id="preview-summary">{`Saved=${saved.get()}; clicks=${clicks.get()}`}</label>
      <label>Drag a titlebar; close one window without closing the desktop.</label>
    </column>
  </scroll>
), {
  title: "Preview", rect: { x: 160, y: 72, width: 190, height: 136 },
  resizable: true, minimizable: true, maximizable: true
});

workspace.open();
```

Drag a title bar, an edge or a corner. Edit the text in Notes, minimize it and restore it from the taskbar. Your input should still be there. Maximize a window and restore it, then close one window and check that the others stay open.

For a floating restore panel, replace the `const workspace = createWorkspace(...)` definition above. Create only one workspace per host.

```tsx
const workspace = createWorkspace(host, { minimizedPresentation: "floating" });
```

You can also replace that definition with a custom function. It receives `{ windows, restore, activate }`, where `windows` lists the minimized windows. It must return a `<panel>` with `width`, `height` and `anchor` set, or `null`. Give the restore buttons IDs that do not conflict with other elements.

```tsx
const workspace = createWorkspace(host, {
  minimizedPresentation: context => {
    if (context.windows.length === 0) return null;
    return (
      <panel width={220} height={32} anchor="bottomRight" background="#202020">
        <row padding={4} gap={4} width="fill" height="fill">
          {context.windows.map(win => (
            <button key={win.id} id={`restore:${win.id}`} width="fill" height="fill"
              onClick={() => context.restore(win.id)}>{win.title}</button>
          ))}
        </row>
      </panel>
    );
  }
});
```
</details>

<a id="wiki-section-12"></a>
## 4. Embedding JSX in an existing Java screen

Java plugin authors can use `ClientUI.region(x, y, width, height)` to embed a JSX region in a custom `Screen`. Use positive integer dimensions in GUI pixels.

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

`ClientUI.region` never opens a screen itself. The outer screen must forward drawing and input at the appropriate points in its lifecycle.
- **Drawing.** Call `region.render(graphics, mouseX, mouseY)`.
- **Input.** Forward `mouseClicked`, `mouseDragged`, `mouseReleased`, `mouseScrolled`, `keyPressed` and `charTyped`. Pass the outer screen's coordinates without subtracting the region origin. A return value of `true` means the region consumed the input. The outer screen must then skip its own handling.
- **Size and focus.** On resize, call `region.setRegion(x, y, width, height)`. Use `setFocused` and `isFocused` to keep focus in sync.
- **Cleanup.** Call `region.dispose()` when the outer screen closes.

<!-- wiki-nav -->

---

[Previous: Build system](build-system_us) · [Contents](Home) · [Next: AI query protocol and low-level API](ai-support-protocol_us)
