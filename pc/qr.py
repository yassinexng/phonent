"""QR Model 2, byte mode, error correction M, versions 1–12."""
from itertools import groupby, zip_longest

# Data codewords, number of blocks, parity bytes per block.
LAYOUT = [(16, 1, 10), (28, 1, 16), (44, 1, 26), (64, 2, 18),
          (86, 2, 24), (108, 4, 16), (124, 4, 18), (154, 4, 22),
          (182, 5, 22), (216, 5, 26), (254, 5, 30), (290, 8, 22)]


def multiply(a, b):
    product = 0
    while b:
        if b & 1:
            product ^= a
        a = (a << 1) ^ (0x11d if a & 128 else 0)
        b >>= 1
    return product


def parity(block, degree):
    # Build the Reed-Solomon generator, then divide with leading term first.
    poly, root = [1], 1
    for _ in range(degree):
        poly = [x ^ multiply(y, root) for x, y in zip(poly + [0], [0] + poly)]
        root = multiply(root, 2)
    work = list(block) + [0] * degree
    for i in range(len(block)):
        lead = work[i]
        for j, term in enumerate(poly):
            work[i + j] ^= multiply(term, lead)
    return work[-degree:]


def encode(text):
    raw = text.encode('utf8')
    for version, (size, count, degree) in enumerate(LAYOUT, 1):
        width = 8 if version < 10 else 16
        if len(raw) + width // 8 + 1 <= size:
            break
    else:
        raise ValueError('The link is too long for a QR code. Enter the details manually.')
    bits = '0100' + format(len(raw), f'0{width}b') + ''.join(f'{b:08b}' for b in raw) + '0000'
    data = bytes(int(bits[i:i+8], 2) for i in range(0, len(bits), 8))
    data = (data + b'\xec\x11' * size)[:size]
    length, longer = divmod(size, count)
    blocks = []
    for i in range(count):
        n = length + (i >= count - longer)
        blocks.append(data[:n])
        data = data[n:]
    checks = [parity(b, degree) for b in blocks]
    words = (b for group in (blocks, checks) for row in zip_longest(*group) for b in row if b is not None)
    return version, ''.join(f'{b:08b}' for b in words)


def bch(value, generator):
    shifted = value << (generator.bit_length() - 1)
    rest = shifted
    while rest.bit_length() >= generator.bit_length():
        rest ^= generator << (rest.bit_length() - generator.bit_length())
    return shifted | rest


def frame(version, mask):
    n = 17 + version * 4
    grid = [[None] * n for _ in range(n)]
    for i in range(n):
        grid[i][6] = grid[6][i] = 1 - i % 2
    for cx, cy in ((3, 3), (3, n-4), (n-4, 3)):
        for y in range(max(0, cy-4), min(n, cy+5)):
            for x in range(max(0, cx-4), min(n, cx+5)):
                grid[y][x] = int(max(abs(x-cx), abs(y-cy)) in (0, 1, 3))
    centers = [] if version == 1 else [6, n-7]
    if version >= 7:
        centers.insert(1, (n-1)//2)
        info = bch(version, 0x1f25)
        for i in range(18):
            a, b = i//3, n-11 + i%3
            grid[a][b] = grid[b][a] = (info >> i) & 1
    for x in centers:
        for y in centers:
            if (x, y) in ((6, 6), (6, n-7), (n-7, 6)):
                continue
            for dy in range(-2, 3):
                for dx in range(-2, 3):
                    grid[y+dy][x+dx] = int(max(abs(dx), abs(dy)) != 1)
    info = bch(mask, 0x537) ^ 0x5412
    for i in range(15):
        bit = (info >> i) & 1
        if i < 8:
            grid[i + (i >= 6)][8] = grid[8][n-1-i] = bit
        else:
            grid[8][14-i + (i == 8)] = grid[n-15+i][8] = bit
    grid[n-8][8] = 1
    return grid


def candidate(version, bits, mask):
    grid = frame(version, mask)
    n = len(grid)
    stream = iter(bits)
    rows = range(n-1, -1, -1)
    for right in range(n-1, 0, -2):
        right -= right <= 6
        for y in rows:
            for x in (right, right-1):
                if grid[y][x] is not None:
                    continue
                p = x*y
                flip = ((x+y)%2, y%2, x%3, (x+y)%3, (y//2+x//3)%2,
                        p%2+p%3, (p%2+p%3)%2, ((x+y)%2+p%3)%2)[mask] == 0
                grid[y][x] = int(next(stream, '0')) ^ flip
        rows = rows[::-1]
    return grid


def penalty(grid):
    area = len(grid)**2
    score = 10 * (abs(20 * sum(map(sum, grid)) - 10 * area) // area)
    for row in grid + list(zip(*grid)):
        for _, run in groupby(row):
            length = len(list(run))
            if length >= 5:
                score += length - 2
        line = ''.join(map(str, row))
        score += 40 * (line.count('00001011101') + line.count('10111010000'))
    for a, b in zip(grid, grid[1:]):
        score += 3 * sum(a[i-1] == a[i] == b[i] == b[i-1] for i in range(1, len(a)))
    return score


def svg(text):
    version, bits = encode(text)
    grid = min((candidate(version, bits, m) for m in range(8)), key=penalty)
    side = len(grid) + 8
    path = ''.join(f'M{x+4} {y+4}h1v1h-1z' for y, row in enumerate(grid)
                   for x, dark in enumerate(row) if dark)
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {side} {side}" '
            'shape-rendering="crispEdges"><rect width="100%" height="100%" fill="white"/>'
            f'<path fill="black" d="{path}"/></svg>')
