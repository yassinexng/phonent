import http.client
from http.server import BaseHTTPRequestHandler
import json
import os
from pathlib import Path
import re
import socket
import tempfile
import threading
import unittest
from unittest.mock import patch
from xml.etree import ElementTree

from pc import phonent_pc as pc, qr

MODEL = 'small & fast/1'
CHAT = '/v1/chat/completions'
FIRST = b'data: {"choices":[]}\n\n'
LAST = b'data: [DONE]\n\n'


class Fake(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        if self.path != '/v1/models':
            return self.send_error(404)
        self.send_response(200)
        self.end_headers()
        self.wfile.write(json.dumps({'data': [{'id': MODEL}, {'id': 'other'}]}).encode())

    def do_POST(self):
        if self.path != CHAT:
            return self.send_error(404)
        test = self.server.app
        test.received = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        self.send_response(200)
        self.send_header('Content-Type', 'text/event-stream')
        self.end_headers()
        self.wfile.write(FIRST)
        if test.wait_close:
            self.connection.settimeout(2)
            try:
                if not self.connection.recv(1):
                    test.closed.set()
            except ConnectionResetError:
                test.closed.set()
        elif test.release.wait(2):
            self.wfile.write(LAST)


class Program(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.wait_close = False
        self.closed, self.release = threading.Event(), threading.Event()
        self.app = pc.App(Path(folder.name), 0)
        self.addCleanup(self.app.stop)
        self.fake = pc.serve(self, pc.LOCAL, 0, Fake)
        self.window = pc.serve(self.app, pc.LOCAL, 0)
        for server in (self.window, self.fake):
            self.addCleanup(server.server_close)
            self.addCleanup(server.shutdown)
        self.base = f'http://127.0.0.1:{self.fake.server_port}/v1'
        self.token = {'X-Phonent': self.app.token}
        self.auth = {'Authorization': 'Bearer ' + self.app.key}

    def request(self, server, path, headers, body=None, status=200, stream=False):
        conn = http.client.HTTPConnection(pc.LOCAL, server.server_port, timeout=1.5)
        self.addCleanup(conn.close)
        data = json.dumps(body) if body is not None else None
        conn.request('GET' if body is None else 'POST', path, data, headers)
        result = conn.getresponse()
        self.addCleanup(result.close)
        self.assertEqual(result.status, status)
        return result if stream else result.read()

    def api(self, action, body=None, status=200):
        return json.loads(self.request(self.window, '/api/' + action, self.token, body, status))

    def start(self):
        with patch.dict(pc.SERVERS, clear=True):
            self.api('custom', {'base': self.base})
        self.api('choose', dict(server=self.base, model=MODEL))
        self.api('address', dict(address=pc.LOCAL))
        state = self.api('share', dict(on=True))
        self.assertTrue(state['sharing'])
        self.gate = self.app.gate
        return state

    def test_window(self):
        self.assertTrue(self.app.token.encode() in self.request(self.window, '/', {}))
        for headers in ({}, {'X-Phonent': 'wrong'}, dict(self.token, Host='bad.example'),
                        dict(self.token, Origin='https://bad.example')):
            self.request(self.window, '/api/state', headers, status=403)
        self.request(self.window, '/', {'Host': 'bad.example'}, status=403)
        self.request(self.window, '/api/qr', self.token, status=404)
        self.api('share', {'on': True}, 400)
        for host in ('0.0.0.0', '8.8.8.8', '::', 'example.org', '169.254.1.1'):
            self.api('address', {'address': host}, 400)
            self.api('custom', {'base': f'http://{host}:4321/v1'}, 400)
        self.api('custom', {'base': 'http://192.168.1.1:1234/v1'}, 400)

    def test_gate(self):
        state = self.start()
        self.assertTrue('model=small%20%26%20fast%2F1' in state['link'])
        image = self.request(self.window, '/api/qr', self.token)
        self.assertTrue(decode(image) == state['link'])
        for headers in ({}, {'Authorization': 'Bearer wrong'}):
            self.request(self.gate, '/v1/models', headers, status=401)
            self.request(self.gate, CHAT, headers, {}, 401)
        for path in ('/', '/api/state', CHAT, '/v1/models?all'):
            self.request(self.gate, path, self.auth, status=404)
        result = json.loads(self.request(self.gate, '/v1/models', self.auth))
        self.assertEqual([m['id'] for m in result['data']], [MODEL])
        self.assertEqual(self.api('state')['seen']['requests'], 1)
        self.request(self.gate, CHAT, dict(self.auth, **{'Content-Length': str(pc.LIMIT+1)}), {}, 413)

    def test_rotation_and_stop(self):
        self.start()
        state = self.api('key', {})
        self.request(self.gate, '/v1/models', self.auth, status=401)
        self.request(self.gate, '/v1/models', {'Authorization': 'Bearer ' + state['key']})
        self.assertFalse(self.api('share', {'on': False})['sharing'])
        with self.assertRaises(OSError):
            socket.create_connection(self.gate.server_address, timeout=.5).close()
        restart = pc.App(self.app.path.parent)
        self.assertIsNone(restart.gate)
        self.assertTrue(restart.key == state['key'] and len(restart.key) == 32)
        if os.name == 'posix':
            self.assertEqual(restart.path.stat().st_mode & 0o777, 0o600)

    def test_stream(self):
        self.start()
        body = dict(messages=[], stream=True, model='other')
        stream = self.request(self.gate, CHAT, self.auth, body, stream=True)
        self.assertEqual(stream.read(len(FIRST)), FIRST)
        self.assertEqual(self.received['model'], MODEL)
        self.release.set()
        self.assertEqual(stream.read(), LAST)
        self.assertEqual(self.request(self.window, '/api/chat', self.token, dict(messages=[])), FIRST+LAST)
        self.assertEqual(self.received, dict(messages=[], model=MODEL, stream=True))

    def test_disconnect_and_limit(self):
        self.start()
        self.wait_close = True
        streams = [self.request(self.gate, CHAT, self.auth, dict(stream=True), stream=True)
                   for _ in range(4)]
        self.request(self.gate, CHAT, self.auth, {}, 429)
        streams[0].close()
        self.assertTrue(self.closed.wait(1))
        for stream in streams[1:]:
            stream.close()


def decode(image):
    """Read the M format strip and zigzag data from the rendered SVG."""
    root = ElementTree.fromstring(image)
    side = int(root.attrib['viewBox'].split()[-1])
    n = side - 8
    version = (n - 17)//4
    black = {(int(x)-4, int(y)-4) for x, y in re.findall(r'M(\d+) (\d+)h1v1h-1z', root[1].attrib['d'])}
    assert all(0 <= x < n and 0 <= y < n for x, y in black)
    fmt = sum(1 << i for i in range(8) if (n-1-i, 8) in black)
    fmt += sum(1 << i for i in range(8, 15) if (8, n-15+i) in black)
    mask = [0x5412, 0x5125, 0x5e7c, 0x5b4b, 0x45f9, 0x40ce, 0x4f97, 0x4aa0].index(fmt)
    centers = [6, n-7] if version > 1 else []
    if version > 6:
        centers.append(8 + 2*version)
    columns = [x for x in reversed(range(n)) if x != 6]
    bits = ''
    for i in range(0, n-1, 2):
        for step in range(n):
            y = step if i % 4 else n-1-step
            for x in columns[i:i+2]:
                if y == 6 or (x < 9 and (y < 9 or y >= n-8)) or (x >= n-8 and y < 9):
                    continue
                if version > 6 and ((x < 6 and y >= n-11) or (y < 6 and x >= n-11)):
                    continue
                if any(abs(x-a) <= 2 and abs(y-b) <= 2 for a in centers for b in centers
                       if (a, b) not in [(6, 6), (6, n-7), (n-7, 6)]):
                    continue
                flip = [x%2 == y%2, not y%2, not x%3, not (x+y)%3, (y//2)%2 == (x//3)%2,
                        not (x*y)%6, x*y%6 < 3,
                        (x+y)%2 == (x*y%3)%2][mask]
                bits += str(int(((x, y) in black) != flip))
    words = iter(int(bits[i:i+8], 2) for i in range(0, len(bits)-7, 8))
    count = [1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8][version-1]
    ecc = [10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22][version-1]
    size, extra = divmod(len(bits)//8, count)
    blocks = [bytearray() for _ in range(count)]
    for _ in range(size-ecc):
        for block in blocks:
            block.append(next(words))
    for block in blocks[count-extra:]:
        block.append(next(words))
    data = ''.join(f'{b:08b}' for block in blocks for b in block)
    for _ in range(ecc):
        for block in blocks:
            block.append(next(words))
    for block in blocks:
        for power in range(ecc):
            syndrome = 0
            for b in block:
                for _ in range(power):
                    syndrome = (syndrome*2) ^ (285 if syndrome >= 128 else 0)
                syndrome ^= b
            assert syndrome == 0
    assert data[:4] == '0100'
    start = 12 if version < 10 else 20
    length = int(data[4:start], 2)
    return bytes(int(data[i:i+8], 2) for i in range(start, start+8*length, 8)).decode()


class QR(unittest.TestCase):
    def test_versions(self):
        for v, length in enumerate([14, 26, 42, 62, 84, 106, 122, 152, 180, 213, 251, 287], 1):
            text = 'Hello, Phonent' + '!' * (length-14)
            image = qr.svg(text)
            self.assertIn(f'viewBox="0 0 {25+4*v} {25+4*v}"', image)
            self.assertEqual(decode(image), text)
        with self.assertRaises(ValueError):
            qr.svg('a'*288)
