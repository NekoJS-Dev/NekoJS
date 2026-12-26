// API modules for the selected script environment.
declare module "nekojs/api/stable" {
}
declare function require(id: "nekojs/api/stable"): typeof import("nekojs/api/stable");
declare module "nekojs/api/version" {
}
declare function require(id: "nekojs/api/version"): typeof import("nekojs/api/version");
declare module "nekojs:event/versioned" {
    export {};
    type $NekoPriorityName = "HIGHEST" | "HIGH" | "NORMAL" | "LOW" | "LOWEST";
    type $NekoPrioritySpace = " " | "\t" | "\n" | "\r" | "\f" | "\v";
    type $NekoPriorityTrim<P extends string> =
        P extends `${$NekoPrioritySpace}${infer Rest}` ? $NekoPriorityTrim<Rest> :
        P extends `${infer Rest}${$NekoPrioritySpace}` ? $NekoPriorityTrim<Rest> : P;
    type $NekoEventPriority<P extends string> =
        $NekoPriorityName | (P & (Uppercase<$NekoPriorityTrim<P>> extends $NekoPriorityName ? unknown : never));
    export namespace SampleEvents {
        function cancellable<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: import("java:com/tkisor/nekojs/probe").$LegacyProbeFixture$SampleCancellableEvent) => void)
        ): void;
        function cancellable(
            handler: ((event: import("java:com/tkisor/nekojs/probe").$LegacyProbeFixture$SampleCancellableEvent) => void)
        ): void;
        function dispatch(
            handler: ((event: import("java:com/tkisor/nekojs/probe").$LegacyProbeFixture$SampleDispatchEvent) => void)
        ): void;
        function dispatch<P extends string>(
            priority: $NekoEventPriority<P>,
            extra: import("java:com/tkisor/nekojs/probe").$LegacyProbeFixture$SampleDispatchKey,
            handler: ((event: import("java:com/tkisor/nekojs/probe").$LegacyProbeFixture$SampleDispatchEvent) => void)
        ): void;
        function dispatch(
            extra: import("java:com/tkisor/nekojs/probe").$LegacyProbeFixture$SampleDispatchKey,
            handler: ((event: import("java:com/tkisor/nekojs/probe").$LegacyProbeFixture$SampleDispatchEvent) => void)
        ): void;
    }
}
declare function require(id: "nekojs:event/versioned"): typeof import("nekojs:event/versioned");
declare function require(id: string): unknown;
