def chain(*iterables):
    for values in iterables:
        for item in values:
            yield item


def count(start=0, step=1):
    current = start
    while True:
        yield current
        current += step


def repeat(value, times=None):
    if times is None:
        while True:
            yield value
    else:
        for i in range(times):
            yield value


def cycle(iterable):
    saved = []
    for item in iterable:
        saved.append(item)
        yield item
    while saved:
        for item in saved:
            yield item


def islice(iterable, *args):
    if len(args) == 1:
        start, stop, step = 0, args[0], 1
    elif len(args) == 2:
        start, stop, step = args[0], args[1], 1
    elif len(args) == 3:
        start, stop, step = args
    else:
        raise TypeError("islice requires a stop or a start and stop with optional step")
    if start is None:
        start = 0
    if step is None:
        step = 1
    if not isinstance(start, int) or not isinstance(step, int) or start < 0 or step <= 0:
        raise ValueError("invalid islice start or step")
    if stop is not None and (not isinstance(stop, int) or stop < 0):
        raise ValueError("invalid islice stop")
    limit = None if stop is None else max(start, stop)
    current = 0
    if limit == 0:
        return
    for item in iterable:
        if current == start:
            yield item
            start += step
        current += 1
        if current == limit:
            return


def accumulate(iterable, func=None):
    first = True
    for value in iterable:
        if first:
            total = value
            first = False
        elif func is None:
            total += value
        else:
            total = func(total, value)
        yield total


def pairwise(iterable):
    first = True
    for item in iterable:
        if not first:
            yield (previous, item)
        previous = item
        first = False


def takewhile(predicate, iterable):
    for item in iterable:
        if not predicate(item):
            return
        yield item


def dropwhile(predicate, iterable):
    dropping = True
    for item in iterable:
        if dropping and predicate(item):
            continue
        dropping = False
        yield item


def filterfalse(predicate, iterable):
    for item in iterable:
        keep = predicate(item) if predicate is not None else item
        if not keep:
            yield item
