class StatisticsError(ValueError):
    pass


def mean(data) -> float:
    values = list(data)
    if not values:
        raise StatisticsError("mean requires at least one data point")
    return sum(values) / len(values)


def median(data) -> float:
    values = sorted(data)
    size = len(values)
    if size == 0:
        raise StatisticsError("no median for empty data")
    mid = size // 2
    if size % 2:
        return values[mid]
    return (values[mid - 1] + values[mid]) / 2


def median_low(data) -> float:
    values = sorted(data)
    if not values:
        raise StatisticsError("no median for empty data")
    return values[(len(values) - 1) // 2]


def median_high(data) -> float:
    values = sorted(data)
    if not values:
        raise StatisticsError("no median for empty data")
    return values[len(values) // 2]


def multimode(data) -> list:
    counts = {}
    largest = 0
    for item in data:
        counts[item] = counts.get(item, 0) + 1
        largest = max(largest, counts[item])
    return [item for item in counts if counts[item] == largest]


def mode(data):
    modes = multimode(data)
    if not modes:
        raise StatisticsError("no mode for empty data")
    return modes[0]
