declare module 'nekojs:types' {
  export interface SchemaIssue {
    readonly kind: 'type' | 'required' | 'cycle' | 'limit';
    readonly path: string;
    readonly segments: readonly (string | number)[];
    readonly expected: string;
    readonly actual: string;
  }

  export type ParseResult<T> =
    | { readonly ok: true; readonly value: T }
    | { readonly ok: false; readonly issues: readonly SchemaIssue[] };

  export interface DataSchema<T> {
    parse(value: unknown): T;
    safeParse(value: unknown): ParseResult<T>;
  }

  export const Schema: {
    of<T>(): DataSchema<T>;
  };
}
