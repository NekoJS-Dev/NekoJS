// Host bindings available while evaluating a bundled CommonJS source unit.
declare const module: { exports: unknown };
declare const console: {
  info(...args: unknown[]): void;
  error(...args: unknown[]): void;
  log(...args: unknown[]): void;
  warn(...args: unknown[]): void;
};
