import { UI } from "nekojs/jsx-runtime";

// Native actions enter through bridge; localization uses the shared CLIENT Binding.
export default function createErrorDashboard(host, bridge, initialErrors) {
const SPLIT_MIN_W = 460;
const TINY_W = 360;
const SHORT_H = 210;

function t(key, ...args) { return I18n.translate("nekojs.gui.dashboard." + key, ...args); }
function display(value) {
    return String(value).replace(/\r\n/g, "\n").replace(/\r/g, "\n").replace(/\t/g, "    ")
        .replace(/§/g, "\uFFFD").replace(/\0/g, "\uFFFD");
}
function oneLine(value) { return display(value).replace(/\n+/g, " "); }
function logicalViewport(raw) {
    return { width: Math.max(1, Number(raw && raw.width) || 1), height: Math.max(1, Number(raw && raw.height) || 1) };
}
function buttonWidth(text) {
    return Math.ceil(host.measureText(text, 9, 999).width) + 12;
}

const colors = {
    code: "#0E1013", detail: "#15171B", chrome: "#1F2228", elev: "#262A32",
    line: "#343944", rowLine: "#292D36", sel: "#2B3442", selBar: "#7FA4CC",
    caret: "#8BB0D8", focus: "#8CA6C8", t1: "#E4E8EE", t2: "#9FA8B7",
    t2Sel: "#BFC8D6", t3: "#858E9E", err: "#E06C75", errBg: "#261A1D",
    errLine: "#522E33", errText: "#F5C2C6", amber: "#D8A167"
};
const buttonStyle = {
    background: "#2B303A", borderColor: "#3F4552", color: colors.t1,
    hover: { background: "#353B47", borderColor: "#566070" },
    focused: { borderColor: colors.focus }, pressed: { background: "#22262E" },
    disabled: { background: "#202329", borderColor: "#2D313A", color: "#737B8A" }
};
const primaryButtonStyle = {
    background: "#2E455E", borderColor: "#4E7196", color: "#EBF2FA",
    hover: { background: "#385472", borderColor: "#648CB6" },
    focused: { borderColor: colors.focus }, pressed: { background: "#26384B" },
    disabled: buttonStyle.disabled
};
const collapseStyle = { ...buttonStyle, color: colors.t2 };
const overlayStyle = {
    background: "#00000000", borderColor: "#00000000", color: colors.t1,
    hover: { background: "#0FFFFFFF", borderColor: "#00000000" },
    focused: { borderColor: colors.focus },
    pressed: { background: "#28000000", borderColor: "#00000000" }
};
const inputStyle = {
    background: "#101215", borderColor: "#3A3F4B", color: colors.t1,
    placeholderColor: colors.t3, selectionColor: "#597C98B6", cursorColor: colors.focus,
    focused: { borderColor: colors.focus }
};

const initialViewport = logicalViewport(host.viewport());
const viewport = UI.createSignal(initialViewport);
const errors = UI.createSignal(initialErrors);
const query = UI.createSignal("");
const selected = UI.createSignal(initialErrors.length ? initialErrors[0].id : null);
const collapsed = UI.createSignal(false);
const pane = UI.createSignal(initialViewport.width < SPLIT_MIN_W && initialErrors.length === 1 ? "detail" : "list");
const rawOpen = UI.createSignal(true);
const stackOpen = UI.createSignal(false);
const status = UI.createSignal("");
const modal = UI.createSignal(null);
const location = UI.createSignal({ id: null, available: false, opening: false, reason: t("location.no_error") });

let cachedErrors = null;
let cachedNeedle = null;
let cachedRows = [];
function rowsFor(value) {
    const list = errors.get();
    const needle = value.trim().toLowerCase();
    if (list === cachedErrors && needle === cachedNeedle) return cachedRows;
    cachedErrors = list;
    cachedNeedle = needle;
    if (needle.length === 0) {
        cachedRows = list;
    } else {
        cachedRows = list.filter(entry => entry.id.toLowerCase().includes(needle)
            || entry.path.toLowerCase().includes(needle)
            || entry.message.toLowerCase().includes(needle)
            || entry.fullDetails.toLowerCase().includes(needle));
    }
    return cachedRows;
}
function refreshLocation() {
    const id = selected.get();
    location.set({ id, available: false, opening: false, reason: t(id ? "checking_location" : "location.no_error") });
    bridge.checkLocation(id);
}
function choose(entry, openDetail) {
    if (!entry) return;
    UI.batch(() => {
        selected.set(entry.id); rawOpen.set(true); stackOpen.set(false); status.set("");
        if (openDetail && viewport.get().width < SPLIT_MIN_W) pane.set("detail");
        refreshLocation();
    });
}
function search(value) {
    UI.batch(() => {
        query.set(value);
        const rows = rowsFor(value);
        const previous = selected.get();
        if (!rows.some(entry => entry.id === previous)) selected.set(rows.length ? rows[0].id : null);
        if (!rows.length && viewport.get().width < SPLIT_MIN_W) pane.set("list");
        status.set("");
        if (previous !== selected.get()) refreshLocation();
    });
}
function moveSelection(event) {
    if (event.key !== "up" && event.key !== "down") return;
    const rows = rowsFor(query.get());
    const index = rows.findIndex(row => row.id === selected.get());
    choose(rows[Math.max(0, Math.min(rows.length - 1, index + (event.key === "up" ? -1 : 1)))], false);
}
function canLocate(entry) {
    const state = location.get();
    return state.id === entry.id && state.available && !state.opening;
}
function lineText(entry) { return entry.line > 0 ? t("line", entry.line) : t("unknown_line"); }
function fileName(entry) { return entry.path.split("/").pop() || entry.path; }
function copyText(entry, full) {
    const value = full ? entry.fullDetails : entry.path;
    const success = bridge.copy(entry.id, full);
    UI.batch(() => {
        status.set(t(success ? (full ? "copied_full" : "copied_path") : "copy_failed"));
        modal.set(success ? null : {
            kind: "copy", id: entry.id, full, title: t("copy_failed"),
            text: value, note: t("copy_failed_note")
        });
    });
}
function retryCopy(dialog) {
    const entry = errors.get().find(row => row.id === dialog.id);
    if (entry) copyText(entry, dialog.full);
    else modal.set(null);
}
function locate(entry) {
    if (!canLocate(entry)) return;
    UI.batch(() => {
        location.set({ ...location.get(), opening: true, reason: t("opening") });
        status.set(t("opening"));
    });
    bridge.openSource(entry.id);
}

function ErrorRow({ entry, isSplit }) {
    const chosen = entry.id === selected.get();
    const rowBg = chosen ? colors.sel : colors.chrome;
    const secondary = chosen ? colors.t2Sel : colors.t2;
    const lineLabel = lineText(entry);
    const countLabel = t("count", entry.count);
    return (
        <stack width="fill" height={30}>
            <column width="fill" height="fill">
                <panel width="fill" height={29} background={rowBg}>
                    <row width="fill" height="fill">
                        <panel width={2} height="fill" background={chosen ? colors.selBar : rowBg} />
                        <column width="fill" height="fill" padding={4} gap={3}>
                            <row width="fill" height={9} gap={6} align="center">
                                <label width="fill" height={9} color={colors.t1} truncate={true}>{oneLine(fileName(entry))}</label>
                                <label width={host.measureText(lineLabel, 9, 999).width} height={9} color={secondary}>{lineLabel}</label>
                                <label width={host.measureText(countLabel, 9, 999).width} height={9} color={colors.amber}>{countLabel}</label>
                            </row>
                            <label width="fill" height={9} color={secondary} truncate={true}>{oneLine(entry.message)}</label>
                        </column>
                        {!isSplit ? <column width={12} height="fill" justify="center" align="center">
                            <label height={9} color={colors.t3}>›</label>
                        </column> : null}
                    </row>
                </panel>
                <panel width="fill" height={1} background={colors.rowLine} />
            </column>
            <button id={"dashboard-row:" + entry.id} width="fill" height={29} text=""
                tooltip={entry.path + "\n" + entry.message} appearance={overlayStyle}
                onClick={() => choose(entry, true)} onKey={moveSelection} />
        </stack>
    );
}

function Disclosure({ name, title, open, text, isTiny, onToggle }) {
    const shown = display(text).replace(/\n+$/, "");
    const cue = t("lines_cue", shown.split("\n").length);
    return (
        <panel width="fill" padding={1} background={colors.code} borderWidth={1} borderColor={colors.line}>
            <column width="fill">
                <stack width="fill">
                    <panel width="fill" padding={4} background={colors.elev}>
                        <row width="fill" height={9} gap={5} align="center">
                            <label width={7} height={9} color={colors.caret}>{open ? "▾" : "▸"}</label>
                            <label width="fill" height={9} color={colors.t1} truncate={true}>{title}</label>
                            <label width={host.measureText(cue, 9, 999).width} height={9} color={colors.t3}>{cue}</label>
                        </row>
                    </panel>
                    <button id={"dashboard-toggle-" + name} width="fill" height="fill" text=""
                        tooltip={title} appearance={overlayStyle} onClick={onToggle} />
                </stack>
                {open ? <panel width="fill" height={1} background={colors.line}></panel> : null}
                {open ? <panel id={"dashboard-" + name + "-panel"} width="fill" padding={isTiny ? 4 : 6} background={colors.code}>
                    <label id={"dashboard-" + name + "-text"} width="fill" color="#C7CDD6"
                        preserveWhitespace={true}>{shown}</label>
                </panel> : null}
            </column>
        </panel>
    );
}

function EmptyState({ hasErrors }) {
    const clearLabel = t("clear");
    return (
        <column id="dashboard-empty" width="fill" height="fill" padding={10} gap={6} align="start">
            <label width="fill" color={colors.t1}>{t(hasErrors ? "no_match" : "empty")}</label>
            <label width="fill" color={colors.t2}>{t(hasErrors ? "no_match_note" : "empty_note")}</label>
            {hasErrors ? <button id="dashboard-empty-clear" width={buttonWidth(clearLabel)} height={20}
                appearance={buttonStyle} onClick={() => search("")}>{clearLabel}</button> : null}
        </column>
    );
}

function Details({ entry, isSplit, isTiny, isShort }) {
    const stackIndex = entry.fullDetails.search(/^[\t ]+at[\t ]+/m);
    const raw = stackIndex < 0 ? entry.fullDetails : entry.fullDetails.slice(0, stackIndex);
    const stack = stackIndex < 0 ? "" : entry.fullDetails.slice(stackIndex);
    const backText = t("back_list");
    const pathText = t(isTiny ? "copy_path_tiny" : "copy_path_short");
    const fullText = t(isTiny ? "copy_full_tiny" : "copy_full_short");
    const vsText = t(isTiny || !isSplit ? "vscode_short" : "vscode");
    const lineLabel = lineText(entry);
    const countLabel = t("count", entry.count);
    const showIdInline = entry.id !== "nekojs:" + entry.path && !isShort;

    return (
        <column width="fill" height="fill">
            <panel width="fill" height={28} padding={4} background={colors.chrome}>
                <row width="fill" height="fill" gap={4} align="center">
                    {!isSplit ? <button id="dashboard-back" width={buttonWidth(backText)} height={20}
                        appearance={buttonStyle} onClick={() => pane.set("list")}>{backText}</button> : null}
                    <label id="dashboard-detail-name" width="fill" height={9} color={colors.t1}
                        truncate={true}>{oneLine(fileName(entry))}</label>
                    <button id="dashboard-copy-path" width={buttonWidth(pathText)} height={20}
                        tooltip={t("copy_path_short")} appearance={buttonStyle}
                        onClick={() => copyText(entry, false)}>{pathText}</button>
                    <button id="dashboard-copy-full" width={buttonWidth(fullText)} height={20}
                        tooltip={t("copy_full_short")} appearance={buttonStyle}
                        onClick={() => copyText(entry, true)}>{fullText}</button>
                    <button id="dashboard-locate" width={buttonWidth(vsText)} height={20}
                        disabled={!canLocate(entry)} tooltip={location.get().reason}
                        appearance={primaryButtonStyle} onClick={() => locate(entry)}>{vsText}</button>
                </row>
            </panel>
            <panel width="fill" height={1} background={colors.line} />
            <scroll id="dashboard-detail-scroll" key={entry.id} width="fill" height="fill" scrollY={true}>
                <panel width="fill" minHeight="100%" padding={isTiny ? 4 : 6} background={colors.detail}>
                    <column width="fill" gap={6}>
                        <panel width="fill" padding={1} background={colors.errBg} borderWidth={1} borderColor={colors.errLine}>
                            <row width="fill" align="stretch">
                                <panel width={2} height="fill" background={colors.err} />
                                <column width="fill" padding={5}>
                                    <label id="dashboard-message" width="fill" color={colors.errText}>{display(entry.message)}</label>
                                </column>
                            </row>
                        </panel>
                        <column width="fill" gap={3}>
                            <row width="fill" height={9} gap={6} align="center">
                                <label width="fill" height={9} color={colors.t2} truncate={true}>{oneLine(entry.path)}</label>
                                <label width={host.measureText(lineLabel, 9, 999).width} height={9} color={colors.t1}>{lineLabel}</label>
                                <label width={host.measureText(countLabel, 9, 999).width} height={9} color={colors.amber}>{countLabel}</label>
                            </row>
                            {showIdInline ? <label id="dashboard-detail-id" width="fill" height={9} color={colors.t3}
                                truncate={true}>{oneLine(t("error_id", entry.id))}</label> : null}
                        </column>
                        {UI.element(Disclosure, {
                            name: "raw", title: t("raw"), open: rawOpen.get(), text: raw, isTiny,
                            onToggle: () => rawOpen.set(!rawOpen.get())
                        })}
                        {stack ? UI.element(Disclosure, {
                            name: "stack", title: t("stack"), open: stackOpen.get(), text: stack, isTiny,
                            onToggle: () => stackOpen.set(!stackOpen.get())
                        }) : null}
                    </column>
                </panel>
            </scroll>
        </column>
    );
}

function Sidebar({ isSplit, collapsedInSplit, data, rows }) {
    const clearShortText = t("clear_short");
    return (
        <panel id="dashboard-sidebar"
            width={collapsedInSplit ? 22 : (isSplit ? "33%" : "fill")}
            minWidth={collapsedInSplit || !isSplit ? 0 : 158}
            maxWidth={collapsedInSplit || !isSplit ? 9999 : 248}
            height="fill" background={colors.chrome}>
            <column width="fill" height="fill">
                <row width="fill" height={28} padding={4} gap={4} align="center"
                    justify={collapsedInSplit ? "center" : "start"}>
                    {!collapsedInSplit ? <input id="dashboard-search" width="fill" height={20} value={query.get()}
                        maxLength={4096} placeholder={t("search")} appearance={inputStyle}
                        onChange={event => search(event.value || "")}></input> : null}
                    {!collapsedInSplit && query.get() ? <button id="dashboard-clear" width={buttonWidth(clearShortText)} height={20}
                        appearance={buttonStyle} onClick={() => search("")}>{clearShortText}</button> : null}
                    {isSplit ? <button id="dashboard-collapse" width={collapsedInSplit ? 14 : 20} height={20}
                        appearance={collapseStyle} tooltip={t(collapsedInSplit ? "expand" : "collapse")}
                        onClick={() => collapsed.set(!collapsed.get())}>{collapsedInSplit ? "›" : "‹"}</button> : null}
                </row>
                <panel width="fill" height={1} background={colors.rowLine} />
                {!collapsedInSplit ? <scroll id="dashboard-list-scroll" width="fill" height="fill" scrollY={true}>
                    <panel width="fill" minHeight="100%" background={colors.chrome}>
                        <column width="fill">
                            {rows.length
                                ? rows.map(row => UI.element(ErrorRow, { key: row.id, entry: row, isSplit }))
                                : (!isSplit ? UI.element(EmptyState, { hasErrors: data.length > 0 }) : null)}
                        </column>
                    </panel>
                </scroll> : null}
            </column>
        </panel>
    );
}

function Dashboard() {
    const vp = viewport.get();
    const isSplit = vp.width >= SPLIT_MIN_W;
    const isTiny = vp.width < TINY_W;
    const isShort = vp.height < SHORT_H;

    const data = errors.get();
    const rows = rowsFor(query.get());
    const entry = rows.find(row => row.id === selected.get()) || null;
    const activePane = isSplit ? "split" : (pane.get() === "detail" && entry != null ? "detail" : "list");
    const showSidebar = isSplit || activePane === "list";
    const showDetail = isSplit || activePane === "detail";
    const collapsedInSplit = isSplit && collapsed.get();
    const dialog = modal.get();

    const occ = data.reduce((sum, row) => sum + Math.max(0, row.count), 0);
    const totalsText = t(isSplit ? "totals" : "totals_short", data.length, occ);
    const matchesText = query.get().trim() ? t("matches_badge", rows.length, data.length) : "";

    const idle = data.length === 0 ? t("readonly_empty")
        : rows.length === 0 ? t("status_no_match")
        : (selected.get() && location.get().id === selected.get() ? location.get().reason : "");
    const keysKey = isSplit ? "keys" : (activePane === "detail" ? "keys_detail" : "keys_list");
    const keysText = t(keysKey);

    return (
        <screen id="dashboard-screen" width="fill" height="fill">
            <panel id="dashboard-panel" width="fill" height="fill" padding={1} background={colors.chrome}
                borderWidth={1} borderColor={colors.line}>
                <column width="fill" height="fill">
                    <panel width="fill" height={isShort ? 18 : 20} background={colors.chrome}>
                        <row width="fill" height="fill" gap={6} align="center">
                            <spacer width={4} />
                            <panel width={5} height={5} background={data.length ? colors.err : colors.t3} />
                            <label width="fill" height={9} color={colors.t1} truncate={true}>{t("title")}</label>
                            {matchesText ? <label id="dashboard-result-count" width={host.measureText(matchesText, 9, 999).width}
                                height={9} color={colors.selBar}>{matchesText}</label> : null}
                            <label id="dashboard-totals" width={host.measureText(totalsText, 9, 999).width}
                                height={9} color={colors.t2}>{totalsText}</label>
                            <spacer width={2} />
                        </row>
                    </panel>
                    <panel width="fill" height={1} background={colors.line} />

                    <row width="fill" height="fill">
                        {showSidebar ? UI.element(Sidebar, { isSplit, collapsedInSplit, data, rows }) : null}
                        {isSplit ? <panel width={1} height="fill" background={colors.line}></panel> : null}
                        {showDetail ? <column id="dashboard-detail-pane" width="fill" height="fill">
                            {entry
                                ? UI.element(Details, { key: entry.id, entry, isSplit, isTiny, isShort })
                                : UI.element(EmptyState, { hasErrors: data.length > 0 })}
                        </column> : null}
                    </row>

                    <panel width="fill" height={1} background={colors.line} />
                    <panel width="fill" height={isShort ? 14 : 16} background={colors.chrome}>
                        <row width="fill" height="fill" gap={8} align="center">
                            <spacer width={4} />
                            <label id="dashboard-status" width="fill" height={9} color={colors.t2}
                                truncate={true}>{oneLine(status.get() || idle)}</label>
                            {!isTiny ? <label width={host.measureText(keysText, 9, 999).width} height={9}
                                color={colors.t3}>{keysText}</label> : null}
                            <spacer width={2} />
                        </row>
                    </panel>
                </column>
            </panel>

            {dialog ? <dialog id="dashboard-dialog" title={dialog.title} onDismiss={() => modal.set(null)}>
                <panel width="88%" maxWidth={340} height="auto" maxHeight="88%" anchor="center" padding={8}
                    background={colors.chrome} borderColor="#454B57" borderWidth={1}>
                    <column width="fill" gap={6}>
                        <label width="fill" color={colors.t1}>{dialog.title}</label>
                        <scroll width="fill" height="auto" maxHeight={120} scrollY={true}>
                            <panel width="fill" padding={5} background={colors.code}>
                                <column width="fill" gap={5}>
                                    <label width="fill" color={colors.errText} preserveWhitespace={true}>{dialog.text}</label>
                                    {dialog.note ? <label width="fill" color={colors.t2}>{dialog.note}</label> : null}
                                </column>
                            </panel>
                        </scroll>
                        <row width="fill" height={20} gap={6}>
                            {dialog.kind === "copy" ? <button id="dashboard-copy-retry" width="fill" height="fill"
                                appearance={primaryButtonStyle} onClick={() => retryCopy(dialog)}>{t("copy_retry")}</button> : null}
                            <button id="dashboard-dialog-close" width="fill" height="fill" appearance={buttonStyle}
                                onClick={() => modal.set(null)}>{t("dismiss")}</button>
                        </row>
                    </column>
                </panel>
            </dialog> : null}
        </screen>
    );
}

const mounted = UI.createRoot(Dashboard, host, { viewport: initialViewport });
const root = Object.freeze({
    ...mounted,
    resize(raw) {
        const next = logicalViewport(raw);
        const prev = viewport.get();
        const resized = mounted.resize(next);
        if (resized === true && (prev.width !== next.width || prev.height !== next.height)) {
            UI.batch(() => {
                viewport.set(next);
                if (prev.width >= SPLIT_MIN_W && next.width < SPLIT_MIN_W) {
                    const rows = rowsFor(query.get());
                    const active = rows.some(row => row.id === selected.get());
                    pane.set(errors.get().length === 1 && active ? "detail" : "list");
                }
            });
        }
        return resized;
    }
});

return Object.freeze({
    root,
    refreshLocation,
    escape() {
        if (root.isDisposed() || modal.get() != null) return false;
        if (viewport.get().width < SPLIT_MIN_W && pane.get() === "detail") {
            pane.set("list");
            return true;
        }
        return false;
    },
    textInput(codepoint, inputFocused) {
        if (codepoint !== 47 || inputFocused || modal.get() != null) return false;
        if (viewport.get().width < SPLIT_MIN_W && pane.get() === "detail") pane.set("list");
        collapsed.set(false);
        return typeof bridge.focus === "function" && bridge.focus("dashboard-search");
    },
    update(snapshot) {
        if (root.isDisposed()) return;
        UI.batch(() => {
            const previous = selected.get();
            errors.set(snapshot);
            const rows = rowsFor(query.get());
            if (!rows.some(row => row.id === previous)) selected.set(rows.length ? rows[0].id : null);
            if (!rows.length && viewport.get().width < SPLIT_MIN_W) pane.set("list");
            if (previous !== selected.get()) {
                rawOpen.set(true); stackOpen.set(false); modal.set(null); status.set("");
            }
            refreshLocation();
        });
    },
    locationResult(id, available, reason) {
        if (root.isDisposed() || id !== selected.get()) return;
        location.set({ id, available, opening: false, reason: t(reason) });
    },
    openResult(id, accepted, lineRequested, reason) {
        if (root.isDisposed() || id !== selected.get()) return;
        UI.batch(() => {
            const text = t(accepted ? (lineRequested ? "dispatch_accepted" : "dispatch_file_only") : reason);
            status.set(text);
            if (!accepted) modal.set({ kind: "open", title: t("open_failed"), text, note: t("open_failed_note") });
        });
    }
});
}
