"""Builds assets/duelhub/font/thai.ttf: the Thai letters of GNU Unifont (the zip Minecraft ships) as a pixel TrueType font.

Minecraft gives every Unifont glyph its own width, so Thai vowels and tone marks above / below a letter are drawn
beside it. Here they have no width and are drawn over the letter before them. Unifont 15.1 is dual-licensed under the
SIL Open Font License 1.1 and GPLv2+ with the font embedding exception; this derived font keeps that license.

Usage: python tools/make_thai_font.py <unifont.zip> [--show]
"""
import struct
import sys
import zipfile
from pathlib import Path

PX = 64  # font units per pixel; 16 pixels = 1 em = 1024 units
BASE = 15  # rows above the baseline (one more than Unifont: level with Minecraft's Latin letters)
MARKS = [0x0E31] + list(range(0x0E34, 0x0E3B)) + list(range(0x0E47, 0x0E4F))
TONES = range(0x0E48, 0x0E4F)
UPPER = [0x0E31, 0x0E34, 0x0E35, 0x0E36, 0x0E37, 0x0E47, 0x0E4D]


def load(path):
    z = zipfile.ZipFile(path)
    text = z.read(next(n for n in z.namelist() if n.endswith('.hex'))).decode()
    out = {}
    for line in text.split():
        cp, bits = line.split(':')
        cp = int(cp, 16)
        if 0x0E01 <= cp <= 0x0E5B:
            w = len(bits) // 4  # 16 rows
            out[cp] = (w, [int(bits[r * w // 4:(r + 1) * w // 4], 16) for r in range(16)])
    return out


def glyf(w, rows, dx=0):
    """One rectangle per run of pixels."""
    pts, ends = [], []
    for r, row in enumerate(rows):
        c = 0
        while c < w:
            if not row >> (w - 1 - c) & 1:
                c += 1
                continue
            e = c
            while e < w and row >> (w - 1 - e) & 1:
                e += 1
            x0, x1, y1 = (c + dx) * PX, (e + dx) * PX, (BASE - r) * PX
            pts += [(x0, y1 - PX), (x0, y1), (x1, y1), (x1, y1 - PX)]
            ends.append(len(pts) - 1)
            c = e
    if not pts:
        return b'', (0, 0, 0, 0)
    xs, ys = [p[0] for p in pts], [p[1] for p in pts]
    box = (min(xs), min(ys), max(xs), max(ys))
    d = struct.pack('>hhhhh', len(ends), *box) + struct.pack('>%dH' % len(ends), *ends) + struct.pack('>H', 0)
    d += b'\x01' * len(pts)  # on-curve, 16-bit deltas
    for vals in (xs, ys):
        prev = 0
        for v in vals:
            d += struct.pack('>h', v - prev)
            prev = v
    return d + b'\0' * (-len(d) % 4), box


def build(src):
    order = sorted(src)
    glyphs, advances = [(b'', (0, 0, 0, 0))], [512]
    for cp in order:
        w, rows = src[cp]
        if cp in MARKS:
            glyphs.append(glyf(w, rows, -w))  # over the letter before it
            advances.append(0)
        else:
            # one empty column on the left; marks are placed from the right edge, so only letters that never carry
            # one (vowels written beside the consonant, digits, signs) are also trimmed there
            used = [c for c in range(w) if any(r >> (w - 1 - c) & 1 for r in rows)]
            left, right = (used[0], used[-1]) if used else (0, w - 1)
            bare = not (0x0E01 <= cp <= 0x0E2E)
            glyphs.append(glyf(w, rows, 1 - left))
            advances.append((right - left + 2 if bare else w - left + 1) * PX)
    n = len(glyphs)
    loca, data = [0], b''
    for g, _ in glyphs:
        data += g
        loca.append(len(data))
    ink = [b for g, b in glyphs if g]
    box = (min(b[0] for b in ink), min(b[1] for b in ink), max(b[2] for b in ink), max(b[3] for b in ink))
    maxpts = max(len(g) for g, _ in glyphs)
    cmap4 = []  # one segment per character keeps it simple
    segs = [(cp, i + 1) for i, cp in enumerate(order)] + [(0xFFFF, 0)]
    sc = len(segs)
    sr = 2 * 2 ** (sc.bit_length() - 1)
    sub = struct.pack('>HHHH', sc * 2, sr, sc.bit_length() - 1, sc * 2 - sr)
    sub += b''.join(struct.pack('>H', c) for c, _ in segs) + b'\0\0' + b''.join(struct.pack('>H', c) for c, _ in segs)
    sub += b''.join(struct.pack('>H', (g - c) & 0xFFFF if c != 0xFFFF else 1) for c, g in segs) + b'\0\0' * sc
    cmap = struct.pack('>HHHHI', 0, 1, 3, 1, 12) + struct.pack('>HHH', 4, len(sub) + 6, 0) + sub
    names = {0: 'Derived from GNU Unifont 15.1 (c) Roman Czyborra, Paul Hardy and contributors. SIL OFL 1.1 / GPLv2+ with font embedding exception.',
             1: 'Duel Hub Thai', 2: 'Regular', 4: 'Duel Hub Thai', 6: 'DuelHubThai', 13: 'SIL Open Font License 1.1'}
    recs, strs = b'', b''
    for i, t in sorted(names.items()):
        e = t.encode('utf-16-be')
        recs += struct.pack('>HHHHHH', 3, 1, 0x409, i, len(e), len(strs))
        strs += e
    tables = {
        b'OS/2': struct.pack('>HhHHHhhhhhhhhhhh10sIIII4sHHHhhhHHII', 3, 512, 400, 5, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, b'\0' * 10, 1 << 24, 0, 0, 0,
                             b'DUEL', 0x40, order[0], order[-1], 896, -128, 0, 896, 128, 1 << 16, 0) + struct.pack('>hhHHH', 448, 640, 0, 32, 1),
        b'cmap': cmap,
        b'glyf': data,
        b'head': struct.pack('>IIIIHHqqhhhhHHhhh', 0x10000, 0x10000, 0, 0x5F0F3CF5, 0, 1024, 0, 0, *box, 0, 8, 2, 1, 0),
        b'hhea': struct.pack('>IhhhHhhhhhhhhhhhH', 0x10000, 896, -128, 0, max(advances), box[0], 0, box[2], 1, 0, 0, 0, 0, 0, 0, 0, n),
        b'hmtx': b''.join(struct.pack('>Hh', a, g[1][0]) for a, g in zip(advances, glyphs)),
        b'loca': struct.pack('>%dI' % len(loca), *loca),
        b'maxp': struct.pack('>IHHHHHHHHHHHHHH', 0x10000, n, maxpts, 128, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0),
        b'name': struct.pack('>HHH', 0, len(names), 6 + len(recs)) + recs + strs,
        b'post': struct.pack('>IIhhIIIII', 0x30000, 0, 0, 0, 0, 0, 0, 0, 0),
    }
    k = len(tables)
    s = 16 * 2 ** (k.bit_length() - 1)
    head = struct.pack('>IHHHH', 0x10000, k, s, k.bit_length() - 1, k * 16 - s)
    off, dirs, body = 12 + 16 * k, b'', b''

    def total(b):
        b += b'\0' * (-len(b) % 4)
        return sum(struct.unpack('>%dI' % (len(b) // 4), b)) & 0xFFFFFFFF

    for tag in sorted(tables):
        t = tables[tag]
        dirs += tag + struct.pack('>III', total(t), off + len(body), len(t))
        body += t + b'\0' * (-len(t) % 4)
    font = bytearray(head + dirs + body)
    at = font.index(struct.pack('>I', 0x5F0F3CF5)) - 4
    font[at:at + 4] = struct.pack('>I', (0xB1B0AFBA - total(bytes(font))) & 0xFFFFFFFF)
    return bytes(font)


def show(src, text):
    """The text as the font draws it."""
    grid, x = [[' '] * (8 * len(text) + 16) for _ in range(16)], 0
    for ch in text:
        w, rows = src[ord(ch)]
        at = x - w if ord(ch) in MARKS else x
        for r, row in enumerate(rows):
            for c in range(w):
                if row >> (w - 1 - c) & 1:
                    grid[r][at + c] = '#' if grid[r][at + c] == ' ' else 'X'
        if ord(ch) not in MARKS:
            x += w
    print('\n'.join(''.join(r).rstrip() for r in grid))


if __name__ == '__main__':
    src = load(sys.argv[1])
    if '--show' in sys.argv:
        for t in ('ที่นี้ปี่', 'เมื่อน้ำผู้', 'กาญฐ์ฟ้า'):
            show(src, t)
            print('-' * 70)
    out = Path(__file__).parent.parent / 'src/main/resources/assets/duelhub/font/thai.ttf'
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_bytes(build(src))
    print(len(src), 'characters,', out.stat().st_size, 'bytes')
