// API modules for the selected script environment.
declare module "nekojs:event/versioned" {
    export {};
    type $NekoPriorityName = "HIGHEST" | "HIGH" | "NORMAL" | "LOW" | "LOWEST";
    type $NekoPrioritySpace = " " | "\t" | "\n" | "\r" | "\f" | "\v";
    type $NekoPriorityTrim<P extends string> =
        P extends `${$NekoPrioritySpace}${infer Rest}` ? $NekoPriorityTrim<Rest> :
        P extends `${infer Rest}${$NekoPrioritySpace}` ? $NekoPriorityTrim<Rest> : P;
    type $NekoEventPriority<P extends string> =
        $NekoPriorityName | (P & (Uppercase<$NekoPriorityTrim<P>> extends $NekoPriorityName ? unknown : never));
    export namespace ProbeEvents {
        function addGlobal<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: import("java:com/tkisor/nekojs/probe/events").$ProbeAddGlobalEventJS) => void)
        ): void;
        function addGlobal(
            handler: ((event: import("java:com/tkisor/nekojs/probe/events").$ProbeAddGlobalEventJS) => void)
        ): void;
        function assignType<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: import("java:com/tkisor/nekojs/probe/events").$ProbeAssignTypeEventJS) => void)
        ): void;
        function assignType(
            handler: ((event: import("java:com/tkisor/nekojs/probe/events").$ProbeAssignTypeEventJS) => void)
        ): void;
        function modifyType<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: import("java:com/tkisor/nekojs/probe/events").$ProbeModifyTypeEventJS) => void)
        ): void;
        function modifyType(
            handler: ((event: import("java:com/tkisor/nekojs/probe/events").$ProbeModifyTypeEventJS) => void)
        ): void;
        function snippets<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: import("java:com/tkisor/nekojs/probe/events").$ProbeSnippetEventJS) => void)
        ): void;
        function snippets(
            handler: ((event: import("java:com/tkisor/nekojs/probe/events").$ProbeSnippetEventJS) => void)
        ): void;
    }
}
declare function require(id: "nekojs:event/versioned"): typeof import("nekojs:event/versioned");
declare function require(id: string): unknown;
