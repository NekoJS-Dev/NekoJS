declare module 'node:module' {
    export interface NekoRequire {
        (id: string): unknown;
        resolve(id: string): string;
    }

    export function createRequire(metaUrl: string): NekoRequire;
    export const builtinModules: string[];
    export function isBuiltin(id: unknown): boolean;

    export interface NekoModuleApi {
        createRequire: typeof createRequire;
        readonly builtinModules: string[];
        isBuiltin: typeof isBuiltin;
    }

    const __nekoNodeDefaultExport: NekoModuleApi;
    export default __nekoNodeDefaultExport;
}

declare module 'module' {
    export * from 'node:module';
    export { default } from 'node:module';
}
