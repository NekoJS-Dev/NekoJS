import { $LegacyProbeCompatibilityTest$SampleEvent } from "java:com/tkisor/nekojs/probe";

type $NekoPriorityName = "HIGHEST" | "HIGH" | "NORMAL" | "LOW" | "LOWEST";
type $NekoPrioritySpace = " " | "\t" | "\n" | "\r" | "\f" | "\v";
type $NekoPriorityTrim<P extends string> =
    P extends `${$NekoPrioritySpace}${infer Rest}` ? $NekoPriorityTrim<Rest> :
    P extends `${infer Rest}${$NekoPrioritySpace}` ? $NekoPriorityTrim<Rest> : P;
type $NekoEventPriority<P extends string> =
    $NekoPriorityName | (P & (Uppercase<$NekoPriorityTrim<P>> extends $NekoPriorityName ? unknown : never));

declare module "@side-only/server/events" {
}

export {};

declare global {
    namespace ServerEvents {
        function sample<P extends string>(
            priority: $NekoEventPriority<P>,
            handler: ((event: $LegacyProbeCompatibilityTest$SampleEvent) => void)
        ): void;
        function sample(handler: ((event: $LegacyProbeCompatibilityTest$SampleEvent) => void)): void;
    }

}
