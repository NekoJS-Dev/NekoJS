// Auto-generated managed API declarations for server.
// Do not edit; regenerate with /nekojs probe.

export {};

declare global {
    const GetBox: () => $Box<string>;
    const GetCallback: () => (() => string) | null;
    const Overloaded: ((input: string) => string) & ((input: number) => void);
    const Stable: (input: string) => string;
    const WithCallback: (handler: (name: string) => void) => void;
}
