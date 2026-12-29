(({Object, Symbol, TypeError, Reflect}) => (annotations, base, members, factory) => {
  const before = [], statics = [], classes = [];
  const metadata = Symbol.metadata ? Object.create(base?.[Symbol.metadata] ?? null) : undefined;
  function run(actions, receiver) {
    for (const action of actions) Reflect.apply(action, receiver, []);
  }
  function callable(fn) {
    if (typeof fn !== 'function') throw new TypeError('Expected a decorator function or initializer');
    return fn;
  }
  function apply(list, input, info, extras, init) {
    for (let i = list.length - 1; i >= 0; --i) {
      let open = true, next;
      const context = {...info, metadata, addInitializer(fn) {
        if (!open) throw new TypeError('Decorator has already returned');
        extras.push(callable(fn));
      }};
      if (info.access) context.access = {...info.access};
      try { next = Reflect.apply(list[i], undefined, [input, context]); }
      finally { open = false; }
      if (next === undefined) continue;
      if (info.kind === 'field') init.unshift(callable(next));
      else if (info.kind === 'accessor') {
        if (next === null || typeof next !== 'object') throw new TypeError('Expected an accessor descriptor');
        if (next.get !== undefined) input.get = callable(next.get);
        if (next.set !== undefined) input.set = callable(next.set);
        if (next.init !== undefined) init.unshift(callable(next.init));
      } else input = callable(next);
    }
    return input;
  }
  function install(owner, entry) {
    const [name, kind, shared, list] = entry;
    const target = shared ? owner : owner.prototype;
    const access = {has: value => name in value};
    if (kind !== 'setter') access.get = value => value[name];
    if (kind === 'field' || kind === 'accessor' || kind === 'setter')
      access.set = (value, next) => { value[name] = next; };
    const info = {name, kind, access, static: shared, private: false};
    const field = kind === 'field', accessor = kind === 'accessor';
    const extras = field || accessor ? entry.extras = [] : shared ? statics : before;
    const descriptor = field ? null : Object.getOwnPropertyDescriptor(target, name);
    const slot = kind === 'getter' ? 'get' : kind === 'setter' ? 'set' : 'value';
    const input = field ? undefined : accessor ? {get:descriptor.get, set:descriptor.set} : descriptor[slot];
    const value = apply(list, input, info, extras, entry.initializers = []);
    if (field) return;
    if (accessor) { descriptor.get = value.get; descriptor.set = value.set; }
    else descriptor[slot] = value;
    Object.defineProperty(target, name, descriptor);
  }
  let result;
  factory({
    prepare(owner) {
      for (const field of [false, true]) for (const shared of [true, false]) {
        for (const entry of members) {
          if (entry[2] === shared && (entry[1] === 'field') === field) install(owner, entry);
        }
      }
      result = apply(annotations, owner, {kind:'class', name:owner.name}, classes);
      if (metadata) Object.defineProperty(result, Symbol.metadata, {value:metadata, configurable:true});
      run(statics, owner);
    },
    before(receiver) { run(before, receiver); },
    value(receiver, index, value) {
      for (const fn of members[index].initializers) value = Reflect.apply(fn, receiver, [value]);
      return value;
    },
    after(receiver, index) { run(members[index].extras, receiver); }
  }, base);
  run(classes, result);
  return result;
})
