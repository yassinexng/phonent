"""Drive the packaged desktop through its local window. No model or test hooks in the build."""
from contextlib import contextmanager
import http.client
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import queue
import re
import signal
import socket
import subprocess
import sys
import tempfile
import threading
import time
from urllib.parse import parse_qs, urlsplit
from xml.etree import ElementTree

import zxingcpp


LOCAL = socket.gethostbyname('localhost')
MODEL = 'Café & tea/1'
QUESTIONS = ['Why is the sky blue', 'Why is grass green', 'Why is snow white']
ANSWERS = ['Sapphire sunrise', 'Emerald meadow', 'Ivory mountain']


def require(ok, message):
    if not ok:
        raise AssertionError(message)


class Ollama(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        if self.path != '/v1/models':
            return self.send_error(404)
        self.send_response(200)
        self.end_headers()
        self.wfile.write(json.dumps({'data': [{'id': MODEL}]}).encode())

    def do_POST(self):
        i = self.server.chats
        self.server.chats += 1  # Count even unexpected attempts and rejected requests.
        body = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        last = body['messages'][-1]
        if (self.path != '/v1/chat/completions' or body['model'] != MODEL or body['stream'] is not True
                or i >= len(QUESTIONS) or last['role'] != 'user'
                or last['content'].splitlines()[-1] != QUESTIONS[i]):
            return self.send_error(400)
        self.send_response(200)
        self.send_header('Content-Type', 'text/event-stream')
        self.end_headers()
        event = json.dumps({'choices': [{'delta': {'content': ANSWERS[i]}}]})
        self.wfile.write(f'data: {event}\n\ndata: [DONE]\n\n'.encode())


def decode(svg):
    # Paint only the two SVG primitives served by Phonent. ZXing sees pixels, not paths.
    root = ElementTree.fromstring(svg)
    ns = '{http://www.w3.org/2000/svg}'
    rect, path = root
    side = int(root.attrib['viewBox'].split()[-1])
    require(root.tag == ns+'svg' and root.attrib == {'viewBox': f'0 0 {side} {side}', 'shape-rendering': 'crispEdges'}
            and 0 < side <= 256 and rect.tag == ns+'rect' and not len(rect) and not len(path)
            and rect.attrib == dict(width='100%', height='100%', fill='white') and path.tag == ns+'path'
            and path.attrib == dict(fill='black', d=path.attrib['d']), 'Unexpected QR drawing')
    square = re.compile(r'M(\d+) (\d+)h1v1h-1z')
    require(not square.sub('', path.attrib['d']), 'Unsupported QR path')
    rows = [bytearray(b'\xff' * side) for _ in range(side)]
    for x, y in square.findall(path.attrib['d']):
        rows[int(y)][int(x)] = 0
    pixels = bytes(p for row in rows for _ in range(5) for p in row for _ in range(5))
    image = memoryview(pixels).cast('B', (side*5, side*5))
    code = zxingcpp.read_barcode(image, formats=zxingcpp.BarcodeFormat.QRCode)
    require(code and code.valid, 'ZXing could not decode the QR picture')
    return code.bytes.decode('utf-8')


class Window:
    def __init__(self, url, stub, emulator):
        # Open the printed address as a browser would: it works once and leaves a session cookie.
        self.port, self.stub = url.port, stub
        self.headers = {}
        require(self.status('/') == 403, 'Control page open to everyone')
        opened = self.get(f'{url.path}?{url.query}').decode('utf-8')
        token = re.search(r"'phonent\.token','([\w-]+)'", opened)
        require(token and self.cookie, 'Missing session')
        self.headers = {'Cookie': self.cookie}
        page = self.get('/').decode('utf-8')
        require('X-Phonent' in page and '/api/' in page and token[1] not in page, 'Missing control page')
        self.headers.update({'X-Phonent': token[1], 'Content-Type': 'application/json'})
        require(self.status(f'{url.path}?{url.query}') == 403, 'Address works twice')
        deadline = time.monotonic() + 30  # A slow computer can miss the model server at first.
        state = self.api('state')
        while not any(s['models'] == [MODEL] for s in state['servers']):
            require(time.monotonic() < deadline, 'Model server not found')
            time.sleep(1)
            state = self.api('state')
        require(not state['sharing'], 'Sharing already on')
        server, = [s for s in state['servers'] if s['name'] == 'Ollama' and s['models'] == [MODEL]]
        self.api('choose', dict(server=server['base'], model=MODEL))
        host = next(a for a in state['addresses'] if not emulator or a.startswith('10.'))
        self.api('address', dict(address=host))
        self.link = self.offer(self.api('share', dict(on=True)))

    def status(self, path):
        conn = http.client.HTTPConnection(LOCAL, self.port, timeout=15)
        try:
            conn.request('GET', path, headers=self.headers)
            with conn.getresponse() as response:
                return response.status
        finally:
            conn.close()

    def get(self, path, body=None):
        conn = http.client.HTTPConnection(LOCAL, self.port, timeout=15)
        try:
            data = None if body is None else json.dumps(body)
            conn.request('GET' if data is None else 'POST', path, data, self.headers)
            with conn.getresponse() as response:
                require(response.status == 200, f'{path.partition("?")[0]}: HTTP {response.status}')
                self.cookie = (response.headers['Set-Cookie'] or '').partition(';')[0]
                if path == '/api/qr':
                    require(response.headers.get_content_type() == 'image/svg+xml', 'Wrong QR media type')
                return response.read()
        finally:
            conn.close()

    def api(self, action, body=None):
        return json.loads(self.get('/api/' + action, body))

    def offer(self, state):
        link = decode(self.get('/api/qr'))
        query = parse_qs(urlsplit(link).query)
        require(state['sharing'] and link == state['link'] and link.startswith('phonent://connect?')
                and query['model'] == [MODEL] and query['address'] == [state['address']]
                and query['key'] == [state['key']] and len(query['cert'][0]) == 43, 'QR does not match offer')
        return link

    def requests(self):
        return (self.api('state')['seen'] or {}).get('requests', 0)

    def rotate(self):
        previous = self.link
        self.link = self.offer(self.api('key', {}))
        old, new = [parse_qs(urlsplit(link).query) for link in (previous, self.link)]
        require(old.pop('key') != new.pop('key') and old == new, 'Expected only a new key')

    def stop(self):
        state = self.api('share', dict(on=False))
        require(not state['sharing'] and not state['link'], 'Sharing did not stop')
        address = parse_qs(urlsplit(self.link).query)['address'][0]
        target = urlsplit(address if '//' in address else '//' + address)
        with socket.socket() as probe:
            probe.settimeout(10)
            require(probe.connect_ex((target.hostname, target.port)) != 0, 'The shared port is still open')

    def restart(self):
        require(self.offer(self.api('share', dict(on=True))) == self.link, 'Pairing changed on restart')

    def check(self, chats, requests):
        require(self.stub.chats == chats and self.requests() == requests, 'Unexpected model or gateway traffic')


def check_files(config):
    for file in (config / 'key', config / 'tls/key.pem'):
        require(file.stat().st_size > 0, 'Missing key')
        if os.name == 'nt':
            # Independent check of the effective grants, including inherited rules.
            # PowerShell 7 hands down a module path that Windows PowerShell cannot load.
            env = {k: v for k, v in os.environ.items() if k.upper() != 'PSMODULEPATH'}
            subprocess.run(['powershell.exe', '-NoProfile', '-NonInteractive', '-Command', '''
                $ErrorActionPreference = 'Stop'
                $acl = Get-Acl -LiteralPath $env:TEST_FILE
                $rules = $acl.GetAccessRules($true, $true, [System.Security.Principal.SecurityIdentifier])
                $me = [System.Security.Principal.WindowsIdentity]::GetCurrent().User
                if ($rules.Count -ne 1 -or $rules[0].IdentityReference -ne $me) { exit 1 }
            '''], env=dict(env, TEST_FILE=str(file)), check=True, timeout=60)
        else:
            require(file.stat().st_mode & 0o777 == 0o600, 'Key is not private')


@contextmanager
def running(command, emulator=False):
    with tempfile.TemporaryDirectory() as tmp, ThreadingHTTPServer((LOCAL, 11434), Ollama) as stub:
        stub.chats = 0
        threading.Thread(target=stub.serve_forever, daemon=True).start()
        root = Path(tmp) / 'Config é'
        proc = subprocess.Popen([*command, '--no-window', '--window-port', '0'], cwd=tmp,
                                env=dict(os.environ, APPDATA=str(root), XDG_CONFIG_HOME=str(root)),
                                stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, encoding='utf-8')
        try:
            ready = queue.Queue()
            threading.Thread(target=lambda: ready.put(proc.stdout.readline()), daemon=True).start()
            line = ready.get(timeout=60)
            require(line.startswith('Phonent: http://'), 'Desktop failed to start')
            window = Window(urlsplit(line.split()[1]), stub, emulator)
            check_files(root / 'phonent')
            yield window
            require(proc.poll() is None, 'Desktop exited during test')
            check_files(root / 'phonent')
        finally:
            stub.shutdown()
            if proc.poll() is None:
                if os.name == 'nt':  # Stop the one-file bootloader and child together.
                    subprocess.run(['taskkill', '/F', '/T', '/PID', str(proc.pid)], check=True, timeout=15)
                else:
                    proc.send_signal(signal.SIGINT)
                    require(proc.wait(timeout=15) == 0, 'Ctrl+C did not exit cleanly')
            proc.wait(timeout=15)


def jvm(window, offer):
    # The only stdout messages are synchronization points. The link stays in a temporary file.
    for stage in ('paired', 'rotated', 'offline', 'resumed'):
        offer.write_text(window.link, encoding='utf-8')
        print('ready', flush=True)
        require(input() == stage, 'JVM test out of order')
        if stage == 'paired':
            window.check(1, 2)
            window.rotate()
        elif stage == 'rotated':
            window.check(2, 2)
            window.stop()
        elif stage == 'offline':
            window.check(2, 0)  # Stopping forgets the activity. No request got through.
            window.restart()
        else:
            window.check(3, 1)


if __name__ == '__main__':
    with running([Path(sys.argv[1]).resolve()]) as pc:
        pc.check(0, 0)
        if len(sys.argv) == 3:
            jvm(pc, Path(sys.argv[2]))
        else:
            pc.rotate()
            pc.stop()
            pc.restart()
            print('Both QR images matched; sharing resumed.')
