// Annotations are erased by the frontend. Their imported names must still link
// when a module mixes type annotations and executable typing helpers.
export interface PythonTyping {
  readonly TYPE_CHECKING: false
  readonly Any: symbol
  readonly Never: symbol
  readonly NoReturn: symbol
  readonly List: symbol
  readonly Dict: symbol
  readonly Set: symbol
  readonly Tuple: symbol
  readonly Optional: symbol
  readonly Union: symbol
  readonly Literal: symbol
  readonly Iterator: symbol
  readonly Iterable: symbol
  readonly Callable: symbol
  readonly Sequence: symbol
  readonly Mapping: symbol
  readonly Final: symbol
  readonly ClassVar: symbol
  readonly Annotated: symbol
  cast<T>(type: unknown, value: T): T
  assert_type<T>(value: T, type: unknown): T
}

const typing: PythonTyping = {
  TYPE_CHECKING: false,
  Any: Symbol('Any'), Never: Symbol('Never'), NoReturn: Symbol('NoReturn'),
  List: Symbol('List'), Dict: Symbol('Dict'), Set: Symbol('Set'), Tuple: Symbol('Tuple'),
  Optional: Symbol('Optional'), Union: Symbol('Union'), Literal: Symbol('Literal'),
  Iterator: Symbol('Iterator'), Iterable: Symbol('Iterable'), Callable: Symbol('Callable'),
  Sequence: Symbol('Sequence'), Mapping: Symbol('Mapping'), Final: Symbol('Final'),
  ClassVar: Symbol('ClassVar'), Annotated: Symbol('Annotated'),
  cast(type, value) { return value },
  assert_type(value, type) { return value }
}
module.exports = typing
