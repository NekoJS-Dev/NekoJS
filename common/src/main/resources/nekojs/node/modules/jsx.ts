// TypeScript's automatic transform imports createElement from the JSX import
// source when an explicit key follows a spread. Use the same VNode factory.
export interface NekoJsx {
  createElement<T extends import('nekojs/jsx-runtime').NekoUiJsxType>(
    type: T,
    props: (import('nekojs/jsx-runtime').NekoUiElementProps<T> & { key?: string | number }) | ({} extends import('nekojs/jsx-runtime').NekoUiElementProps<T> ? null : never),
    ...children: import('nekojs/jsx-runtime').NekoUiRenderable[]
  ): import('nekojs/jsx-runtime').NekoVNode
}

const {jsx} = require('nekojs/jsx-runtime')
function createElement(type, props, ...children) {
  if (children.length === 0) return jsx(type, props)
  return jsx(type, {...props, children: children.length === 1 ? children[0] : children})
}

const neko: NekoJsx = {createElement}
module.exports = neko
