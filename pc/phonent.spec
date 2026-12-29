from pathlib import Path
import re
from struct import pack
import sys
from xml.etree import ElementTree
import zlib


def icon():
    # The launcher vector has one circular bubble with a tail and two circular eyes.
    vector = ElementTree.parse(pc.parent / 'app/src/main/res/drawable/ic_ink.xml').getroot()
    android = '{http://schemas.android.com/apk/res/android}'
    light, dark = [bytes.fromhex(p.get(android+'fillColor')[1:]) for p in vector]
    bubble, eyes = [p.get(android+'pathData') for p in vector]
    cx, top, radius, _, _, _, _, left, cy, bottom, tx, ty, *_ = map(float, re.findall(r'[\d.]+', bubble))
    dots = [tuple(map(float, m)) for m in re.findall(r'M([\d.]+),([\d.]+)a([\d.]+)', eyes)]

    def pixel(x, y):
        tail = left <= x <= tx and cy <= y <= bottom-(x-left)*(bottom-ty)/(tx-left)
        if not tail and (x-cx)**2 + (y-cy)**2 > radius**2:
            return dark
        return dark if any((x-a)**2 + (y-b-r)**2 <= r*r for a, b, r in dots) else light

    def chunk(kind, data):
        return pack('>I', len(data)) + kind + data + pack('>I', zlib.crc32(kind + data))

    coords = [22 + (i+.5)/4 for i in range(256)]
    rows = b''.join(b'\0' + b''.join(pixel(x, y) for x in coords) for y in coords)
    png = (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', pack('>IIBBBBB', 256, 256, 8, 2, 0, 0, 0))
           + chunk(b'IDAT', zlib.compress(rows)) + chunk(b'IEND', b''))
    if sys.platform == 'win32':
        path = Path(workpath) / 'Phonent.ico'
        path.write_bytes(pack('<HHHBBBBHHII', 0, 1, 1, 0, 0, 0, 0, 1, 24, len(png), 22) + png)
        return str(path)
    (Path(DISTPATH) / 'Phonent.png').write_bytes(png)


pc = Path(SPECPATH)
a = Analysis([str(pc / 'phonent_pc.py')], pathex=[str(pc)], datas=[(str(pc / 'ui.html'), '.')])
exe = EXE(PYZ(a.pure), a.scripts, a.binaries, a.datas, [], name='Phonent',
          console=True, upx=False, icon=icon())
