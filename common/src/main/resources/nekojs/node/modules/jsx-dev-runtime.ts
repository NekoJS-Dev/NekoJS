// TypeScript's react-jsxdev transform passes source location and receiver after the key.
// Keep these out of user props and use the production VNode and fragment identities.
export interface NekoJsxDevRuntime {
  readonly Fragment: import('nekojs/jsx-runtime').NekoUiFragment
  jsxDEV<T extends import('nekojs/jsx-runtime').NekoUiJsxType>(
    type: T,
    props: import('nekojs/jsx-runtime').NekoUiFactoryProps<T>,
    key?: string | number,
    staticChildren?: boolean,
    source?: { fileName: string; lineNumber: number; columnNumber: number },
    self?: unknown
  ): import('nekojs/jsx-runtime').NekoVNode
}

export declare namespace JSX {
  type ElementType = import('nekojs/jsx-runtime').JSX.ElementType
  type Element = import('nekojs/jsx-runtime').JSX.Element
  type ElementChildrenAttribute = import('nekojs/jsx-runtime').JSX.ElementChildrenAttribute
  type IntrinsicAttributes = import('nekojs/jsx-runtime').JSX.IntrinsicAttributes
  type IntrinsicElements = import('nekojs/jsx-runtime').JSX.IntrinsicElements
}

const { jsx, jsxs, Fragment } = require('nekojs/jsx-runtime')
const devRuntime: NekoJsxDevRuntime = {
  Fragment,
  jsxDEV(type, props, key, staticChildren) {
    return (staticChildren ? jsxs : jsx)(type, props, key)
  }
}
module.exports = devRuntime
