const s: string = Stable("hello");

const overloadedStr: string = Overloaded("test");
Overloaded(42);

const cbPayload: (name: string) => void = (name: string) => {};
WithCallback(cbPayload);

const callbackRef: (name: string) => void = (name: string): void => {};
WithCallback(callbackRef);

interface $Box<T> {
    readonly value: T;
}

const boxedText: string = GetBox().value;
// @ts-expect-error The type argument of Box must remain string.
const boxedNumber: number = GetBox().value;

const maybeCallback: (() => string) | null = GetCallback();
// @ts-expect-error The callback itself can be null.
GetCallback()();
if (maybeCallback !== null) {
    const callbackText: string = maybeCallback();
}
