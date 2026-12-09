declare module 'node:os' {
    export interface NekoCpuInfo {
        model: string;
        speed: number;
        times: {
            user: number;
            nice: number;
            sys: number;
            idle: number;
            irq: number;
        };
    }

    export interface NekoUserInfo {
        username: string;
        homedir: string;
        shell: string;
    }

    export interface NekoNetworkInterfaceInfo {
        address: string;
        family: string;
        netmask: string;
        mac: string;
        internal: boolean;
        cidr: string;
        scopeid: number;
    }

    export interface NekoOsConstants {
        readonly UV_UDP_REUSEADDR: number;
        readonly SIGTRAP: number;
        readonly SIGKILL: number;
        readonly SIGUSR1: number;
        readonly SIGUSR2: number;
        readonly SIGPIPE: number;
        readonly SIGALRM: number;
        readonly SIGTERM: number;
        readonly errno: Record<string, number>;
        readonly priority: Record<string, number>;
        readonly dlopen: Record<string, number>;
        readonly signals: Record<string, number>;
    }

    export function arch(): string;
    export function platform(): string;
    export function cpus(): NekoCpuInfo[];
    export function freemem(): number;
    export function totalmem(): number;
    export function homedir(): string;
    export function hostname(): string;
    export function tmpdir(): string;
    export function uptime(): number;
    export function userInfo(): NekoUserInfo;
    export function networkInterfaces(): Record<string, NekoNetworkInterfaceInfo[]>;
    export function endianness(): string;
    export function loadavg(): [number, number, number];
    export const EOL: string;
    export function release(): string;
    export function type(): string;
    export function version(): string;
    export const constants: NekoOsConstants;
    export const devNull: string;

    export interface NekoOsModule {
        arch: typeof arch;
        platform: typeof platform;
        cpus: typeof cpus;
        freemem: typeof freemem;
        totalmem: typeof totalmem;
        homedir: typeof homedir;
        hostname: typeof hostname;
        tmpdir: typeof tmpdir;
        uptime: typeof uptime;
        userInfo: typeof userInfo;
        networkInterfaces: typeof networkInterfaces;
        endianness: typeof endianness;
        loadavg: typeof loadavg;
        readonly EOL: string;
        release: typeof release;
        type: typeof type;
        version: typeof version;
        readonly constants: NekoOsConstants;
        readonly devNull: string;
    }

    const __nekoNodeDefaultExport: NekoOsModule;
    export default __nekoNodeDefaultExport;
}

declare module 'os' {
    export * from 'node:os';
    export { default } from 'node:os';
}
