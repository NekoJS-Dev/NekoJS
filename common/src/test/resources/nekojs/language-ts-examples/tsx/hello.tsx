// TSX example: import a type and render a JSX list with a typed map callback.
import { label, type LabelProps } from './greet.tsx';

const props: LabelProps = { text: 'tsx' };
const names: string[] = ['a', 'b'];

const view = <ul id="list">{names.map((item: string) => <li>{item}</li>)}</ul>;
const single = label(props);

export const listId: string = view.props.id;
export const childCount: number = view.children.length;
export const labelText: string = single.props.children;
