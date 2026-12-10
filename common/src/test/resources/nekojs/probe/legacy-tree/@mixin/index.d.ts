// Generated for the isolated mixins editor project, not ordinary script execution.
declare module "nekojs/mixin" {
  interface Targets {
    "com.tkisor.nekojs.probe.LegacyProbeFixture$SampleCancellableEvent": "getMessage()Ljava/lang/String;";
    "com.tkisor.nekojs.probe.LegacyProbeFixture$SampleContext": "getWorld()Ljava/lang/String;";
    "com.tkisor.nekojs.probe.LegacyProbeFixture$SampleDispatchEvent": "getResult()Ljava/lang/String;";
    "com.tkisor.nekojs.probe.LegacyProbeFixture$SampleDispatchKey": "getValue()Ljava/lang/String;";
    "com.tkisor.nekojs.probe.LegacyProbeFixture$SampleHelper": "getName()Ljava/lang/String;" | "of(Ljava/lang/String;)Ljava/lang/String;" | "of(Ljava/lang/String;I)Ljava/lang/String;";
  }
  /** Unscanned classes remain possible; the compiler validates their exact target bytes. */
  type ClassName = keyof Targets | (string & {});
  type Selector<T extends string> = T extends keyof Targets ? Targets[T] : `${string}(${string})${string}`;
  interface HookBuilder {
    /** HEAD by default. Supports HEAD, RETURN, and INVOKE. */
    at: "HEAD" | "RETURN" | "INVOKE";
    /** JVM invoke target (Lowner;name(args)ret); required when at is INVOKE. */
    target: string;
    /** 0-based invocation ordinal for INVOKE, or -1 for all matches. */
    ordinal: number;
    cancellable: boolean;
    /** SERVER by default; thread must match the selected script type. */
    scriptType: "SERVER" | "CLIENT";
    thread: "SERVER_MAIN" | "CLIENT_MAIN";
    require: 1;
    /** Set true for a static target method; false by default. */
    staticMethod: boolean;
  }
  interface ModifyArgBuilder {
    /** HEAD by default. Supports HEAD and INVOKE. */
    at: "HEAD" | "INVOKE";
    /** JVM invoke target (Lowner;name(args)ret); required when at is INVOKE. */
    target: string;
    /** 0-based invocation ordinal for INVOKE, or -1 for all matches. */
    ordinal: number;
    /** 0-based argument index to modify. */
    index: number;
    /** SERVER by default; thread must match the selected script type. */
    scriptType: "SERVER" | "CLIENT";
    thread: "SERVER_MAIN" | "CLIENT_MAIN";
    require: 1;
    /** Set true for a static target method; false by default. */
    staticMethod: boolean;
  }
  interface Target<T extends string> {
    inject(selector: Selector<T>, id: `${string}:${string}`, build: (builder: HookBuilder) => undefined): void;
    modifyArg(selector: Selector<T>, id: `${string}:${string}`, build: (builder: ModifyArgBuilder) => undefined): void;
  }
  export const Mixin: {
    /** Names and descriptors belong to this Probe runtime, not a portable mapping namespace. */
    target<T extends ClassName>(className: T, configure: (target: Target<T>) => undefined): void;
  };
}
