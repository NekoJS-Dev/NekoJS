import path, { join } from "node:path"
import { resolve } from "path"
import assert from "node:assert"
import strict from "assert/strict"
import { readFile } from "node:fs/promises"
import { setTimeout as wait } from "timers/promises"
import { add } from "example:math"
import defaultAdd, { welcome, names, type Model } from "example:public"
import { add as starAdd } from "public-utils"
import { add as aliasAdd } from "math-utils"
import { make } from "example:points"
import { origin, inherited as getInherited } from "example:box"
import type { Point as GeometryPoint } from "example:geometry"
import { greet, prefix } from "example:greetings"
import overlay, { inherited, changed, added } from "example:overlay"
import common, { count } from "example:common"
import objects, { Point, type Point as Position } from "example:shapes"
import { echo, pair, kind } from "example:more/shapes"

const a: string = join("one", "two")
const b: string = resolve(path.dirname(a))
const fmt: string = path.format({ dir: "dir", base: "file" })
const viaRequire: string = require("path").join(a, b)
const deep: boolean = assert.deepEqual(a, b)
const strictDeep: void = strict.deepEqual(a, b)
require("node:assert")(true)
const delayed: Promise<number> = wait(1, 42)
const payload: Promise<string | import("node:buffer").Buffer> = readFile("file.txt", "utf8")

const total: number = add(aliasAdd(1, 2), 3)
const forwarded: number = defaultAdd(starAdd(1, 2), 3)
const text: string = names.greet(welcome("NekoJS"))
const model: Model<number> = { inherited: forwarded }
// @ts-expect-error A re-export retains the original Python parameter types.
starAdd("one", 2)
// @ts-expect-error Namespace forwarding retains the original callable signature.
names.greet(42)
const named: string = greet("NekoJS")
const prefixed: string = prefix(undefined, "NekoJS")
const required: number = require("math-utils").add(1, 2)
const corner: GeometryPoint = origin({ corner: make(3) })
declare const fixture: NekoProbeFixture
const ambientPoint: GeometryPoint = fixture.point
const ambientSize: number = fixture.box.size
// @ts-expect-error The type referenced only from a global augmentation must retain its members.
const wrongSize: string = fixture.box.size
const actual: number = getInherited({ inherited: corner.x })
// @ts-expect-error The Python return type resolves to the originating TypeScript class.
const wrongPoint: string = make(4).x
// @ts-expect-error Imported generic names retain their arguments.
getInherited({ inherited: "bad" })
const p: Position = new Point(3)
const x: number = objects.Point.origin().x
const s: string = p.label()
const identity: string = echo("value")
const coords: [number, number] = pair()
const choices: "a" | "b" = kind
const fromBase: string = inherited
const refined: number = changed
const explicit: boolean = added
const fromDefault: number = overlay.changed
const fromRequire: boolean = require("example:overlay").added
const original: string = overlay.inherited
// @ts-expect-error The refinement also applies to the CommonJS root.
const wrongRefinement: string = require("example:overlay").changed
const commonLabel: string = common.default
const commonCount: number = require("example:common").count + count
// @ts-expect-error CommonJS exports its entire object as the default.
const wrongDefault: string = common

// @ts-expect-error Python's int annotation does not accept a string.
add("1", 2)
// @ts-expect-error Alias require must resolve its literal overload.
require("math-utils").add(1, "two")
// @ts-expect-error The TypeScript source declares a string argument.
greet(3)
// @ts-expect-error A defaulted parameter cannot displace the required argument after it.
prefix("NekoJS")
// @ts-expect-error Constructor arguments are preserved.
new Point("x")
// @ts-expect-error Instance members are distinct from static members.
p.origin()
// @ts-expect-error The public field is readonly.
p.x = 4
// @ts-expect-error Type variables preserve the argument's type.
const badIdentity: number = echo("text")
// @ts-expect-error Arguments retain their annotated types for literal require calls.
require("node:path").join(1)
// @ts-expect-error The strict variant throws instead of returning a boolean.
const strictResult: boolean = strict.deepEqual(1, 1)
// @ts-expect-error Plugin metadata refines the source interface's unknown field.
const wrongRefinement: string = changed
