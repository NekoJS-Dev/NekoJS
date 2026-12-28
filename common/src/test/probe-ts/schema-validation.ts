import { Schema, type DataSchema, type SchemaIssue } from "nekojs:types"

type Message = { kind: "text", label: string } | { kind: "count", n: number | null }
interface Batch {
  items: Message[]
  next?: Batch
}

const schema: DataSchema<Batch> = Schema.of<Batch>()
const data: unknown = {items: [{kind: "count", n: 1}]}
const batch: Batch = schema.parse(data)
const result = schema.safeParse(data)
if (result.ok) {
  const message = result.value.items[0]
  if (message.kind === "count" && message.n !== null) message.n.toFixed(1)
  // @ts-expect-error Only a failed parse exposes issues.
  result.issues
} else {
  const first: SchemaIssue = result.issues[0]
  const location: readonly (string | number)[] = first.segments
  // @ts-expect-error No unvalidated value is available on failure.
  result.value
}
// @ts-expect-error The macro takes a single type and no runtime arguments.
Schema.of<Batch>(batch)
