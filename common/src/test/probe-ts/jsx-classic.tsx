import { createElement } from 'nekojs'
import type { NekoVNode } from 'nekojs/jsx-runtime'

const Banner = (props: { title: string }) => [<label>{props.title}</label>]
const item = <item item="minecraft:stone" />
const view: NekoVNode = <><Banner title="Demo" key="demo" />{item}</>
const row: NekoVNode = __nekoJsxFactory('row', null, view)
const fallback: NekoVNode = createElement(Banner, { title: 'Demo', key: 1 })

// @ts-expect-error Component props remain required in classic mode.
const missingTitle = <Banner key="missing" />
// @ts-expect-error Only text may appear inside a label.
const nested = <label>{item}</label>
// @ts-expect-error The fallback factory requires the item ID.
createElement('item', null)
