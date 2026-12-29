import base64
from contextlib import suppress
import hashlib
import http.client
from http.server import BaseHTTPRequestHandler
import json
import os
from pathlib import Path
import re
import socket
import ssl
import subprocess
import sys
import tempfile
import threading
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from urllib.parse import parse_qs, urlsplit
from xml.etree import ElementTree

from pc import desktop, phonent_pc as pc, qr

MODEL = 'small & fast/1'
CHAT = '/v1/chat/completions'
FIRST = b'data: {"choices":[]}\n\n'
LAST = b'data: [DONE]\n\n'
WAITING = b': waiting\n\n'


class Pinned(http.client.HTTPSConnection):
    def __init__(self, server, pin):
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.check_hostname = False
        context.verify_mode = ssl.CERT_NONE
        super().__init__(pc.LOCAL, server.server_port, timeout=1.5, context=context)
        self.pin = pin

    def connect(self):
        super().connect()
        self.sock.suppress_ragged_eofs = False
        der = self.sock.getpeercert(binary_form=True)
        if base64.urlsafe_b64encode(hashlib.sha256(der).digest()) != (self.pin + '=').encode():
            self.close()
            raise ssl.SSLCertVerificationError('Wrong certificate')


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
        if test.silent:
            return self.wait_for_close(test)
        if test.refuse:
            if test.release.wait(2):
                self.send_response(503)
                self.end_headers()
            return
        self.send_response(200)
        self.send_header('Content-Type', 'text/event-stream')
        self.end_headers()
        if not test.first.wait(2):
            return
        self.wfile.write(FIRST)
        if test.wait_close:
            self.wait_for_close(test)
        elif test.release.wait(2):
            self.wfile.write(LAST)

    def wait_for_close(self, test):
        self.connection.settimeout(2)
        try:
            if not self.connection.recv(1):
                test.closed.set()
        except ConnectionResetError:
            test.closed.set()


class Program(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.wait_close = self.silent = self.refuse = False
        self.first = threading.Event()
        self.first.set()
        self.closed, self.release = threading.Event(), threading.Event()
        self.app = pc.App(Path(folder.name), 0)
        self.addCleanup(self.app.stop)
        self.fake = pc.serve(self, pc.LOCAL, 0, Fake)
        self.window = pc.serve(self.app, pc.LOCAL, 0)
        for server in (self.window, self.fake):
            self.addCleanup(server.server_close)
            self.addCleanup(server.shutdown)
        self.base = f'http://127.0.0.1:{self.fake.server_port}/v1'
        self.cookie, token = self.open()
        self.token = {'Cookie': self.cookie, 'X-Phonent': token}
        self.auth = {'Authorization': 'Bearer ' + self.app.key}

    def open(self):
        path = self.app.invite(self.window.server_port).partition(str(self.window.server_port))[2]
        page = self.request(self.window, path, {}, stream=True)
        cookie, *flags = page.getheader('Set-Cookie').split('; ')
        self.assertEqual(flags, ['HttpOnly', 'SameSite=Strict', 'Path=/'])
        token = re.search(r"'phonent\.token','([\w-]+)'", page.read().decode())[1]
        self.request(self.window, path, {}, status=403)
        return cookie, token

    def request(self, server, path, headers, body=None, status=200, stream=False):
        if server is self.window:
            conn = http.client.HTTPConnection(pc.LOCAL, server.server_port, timeout=1.5)
        else:
            conn = Pinned(server, self.pin)
        self.addCleanup(conn.close)
        data = json.dumps(body) if body is not None else None
        conn.request('GET' if body is None else 'POST', path, data, headers)
        result = conn.getresponse()
        self.addCleanup(result.close)
        self.assertEqual(result.status, status)
        return result if stream else result.read()

    def api(self, action, body=None, status=200):
        return json.loads(self.request(self.window, '/api/' + action, self.token, body, status))

    def choose(self):
        with patch.dict(pc.SERVERS, clear=True):
            self.api('custom', {'base': self.base})
        self.api('choose', dict(server=self.base, model=MODEL))
        self.api('address', dict(address=pc.LOCAL))

    def start(self):
        self.choose()
        state = self.api('share', dict(on=True))
        self.assertTrue(state['sharing'])
        self.gate = self.app.gate
        self.pin = parse_qs(urlsplit(state['link']).query)['cert'][0]
        self.assertRegex(self.pin, r'^[A-Za-z0-9_-]{43}\Z')
        return state

    def test_window(self):
        page = {'Cookie': 'other=1; ' + self.cookie}
        for _ in range(2):  # A reload works. The page itself holds no secret.
            text = self.request(self.window, '/', page)
            for secret in (self.app.token, self.app.cookie, self.app.key):
                self.assertNotIn(secret.encode(), text)
        for headers in ({}, {'Cookie': self.cookie + 'x'}, {'X-Phonent': self.app.token}):
            self.assertNotIn(b'<script', self.request(self.window, '/', headers, status=403))
        for path in ('/open', '/open?', '/open?wrong'):
            self.request(self.window, path, page, status=403)
        for headers in ({}, page, {'X-Phonent': self.app.token}, dict(self.token, **{'X-Phonent': 'wrong'}),
                        dict(self.token, Host='bad.example'),
                        dict(self.token, Origin='https://bad.example')):
            self.request(self.window, '/api/state', headers, status=403)
        self.request(self.window, '/', dict(page, Host='bad.example'), status=403)
        self.request(self.window, '/api/qr', self.token, status=404)
        self.api('share', {'on': True}, 400)
        for host in ('0.0.0.0', '8.8.8.8', '::', 'example.org', '169.254.1.1'):
            self.api('address', {'address': host}, 400)
            self.api('custom', {'base': f'http://{host}:4321/v1'}, 400)
        self.api('custom', {'base': 'http://192.168.1.1:1234/v1'}, 400)

    def test_gate(self):
        state = self.start()
        self.assertEqual(state['address'], f'https://127.0.0.1:{self.gate.server_port}/v1')
        self.assertTrue(state['link'].startswith('phonent://connect?'))
        self.assertTrue(parse_qs(urlsplit(state['link']).query) == dict(
            address=[state['address']], key=[self.app.key], model=[MODEL], cert=[self.pin]))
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

    def test_refusal_reaches_a_phone_that_is_still_sending(self):
        self.start()
        question = dict(messages=[dict(role='user', content='x' * 3_000_000)])
        for _ in range(4):
            self.request(self.gate, CHAT, {'Authorization': 'Bearer replaced'}, question, 401)

    def test_browser_and_headers(self):
        self.start()
        for extra in (dict(Host='bad'), dict(Origin='null'), {'Sec-Fetch-Site': 'cross-site'}):
            self.request(self.gate, '/v1/models', dict(self.auth, **extra), status=403)
        page = self.request(self.window, '/', self.token, stream=True)
        nonce = re.search('nonce="([^"]+)"', page.read().decode())[1]
        self.assertIn("'nonce-" + nonce + "'", page.getheader('Content-Security-Policy'))
        self.assertNotIn(nonce, self.token.values())
        for result in (page, self.request(self.gate, '/v1/models', self.auth, stream=True)):
            self.assertEqual(result.getheader('Referrer-Policy'), 'no-referrer')
            self.assertEqual(result.getheader('Cache-Control'), 'no-store')
            self.assertEqual(result.getheader('X-Content-Type-Options'), 'nosniff')
        self.assertEqual(self.gate.context.minimum_version, ssl.TLSVersion.TLSv1_3)

    def test_key_limit_and_recent(self):
        self.start()
        for _ in range(5):
            self.request(self.gate, '/v1/models', {}, status=401)
        self.request(self.gate, '/v1/models', self.auth, status=429)
        self.assertEqual(self.api('state')['recent'], [])
        self.gate.failures[pc.LOCAL] = [pc.time.monotonic() - 61] * 5
        for _ in range(2):
            self.request(self.gate, '/v1/models', self.auth)
        recent = self.api('state')['recent']
        self.assertEqual([p['requests'] for p in recent], [2])
        self.assertNotIn(pc.LOCAL, str(recent))
        self.assertEqual(self.api('key', {})['recent'], [])

    def test_expiry(self):
        self.choose()
        for minutes in (True, -1, 0, 1441):
            self.api('share', dict(on=True, minutes=minutes), 400)
        state = self.api('share', dict(on=True, minutes=2))
        old = self.app.gate
        self.assertAlmostEqual(state['expires'], pc.time.time() + 120, delta=5)
        self.app.expires = self.app.ends = 0  # As after a night asleep.
        self.app.expire(old)
        self.assertFalse(self.api('state')['sharing'])
        self.api('share', dict(on=True))
        self.app.expire(old)
        self.assertTrue(self.api('state')['sharing'])

    def test_no_answers_after_the_end(self):
        self.start()
        self.request(self.gate, '/v1/models', self.auth)
        with patch.object(self.app, 'expire'):
            self.app.ends = 0
            self.request(self.gate, '/v1/chat/completions', self.auth, dict(messages=[]), 401)

    def test_second_start_reopens_the_window(self):
        folder, opened = Path(tempfile.mkdtemp()), threading.Event()
        self.addCleanup(folder.rmdir)
        threading.Thread(target=pc.desktop.answer, args=(folder, opened.set), daemon=True).start()
        self.assertTrue(pc.desktop.ask_running(folder))
        self.assertTrue(opened.wait(3))
        with tempfile.TemporaryDirectory() as empty, patch.object(pc.desktop.time, 'sleep'):
            self.assertFalse(pc.desktop.ask_running(Path(empty)))
            self.assertEqual(list(Path(empty).iterdir()), [])

    @patch.object(pc.Window, 'read_limit', .1)
    def test_input_limits(self):
        with socket.create_connection(self.window.server_address, timeout=1) as sock:
            sock.sendall(b'GET / HTTP/1.1\r\n')
            self.assertEqual(sock.recv(1), b'')
        for length in ('+2', '2,2', '3_0'):
            self.request(self.window, '/api/share', dict(self.token, **{'Content-Length': length}), {}, 400)
        self.start()
        with self.gate.guard:
            self.gate.peers[pc.LOCAL] = 8
        with socket.create_connection(self.gate.server_address, timeout=1) as sock:
            self.assertEqual(sock.recv(1), b'')

    def test_silent_phones_leave_the_window_free(self):
        self.start()
        sockets = [socket.create_connection(self.gate.server_address, timeout=5) for _ in range(60)]
        for sock in sockets:
            self.addCleanup(sock.close)
        # More than the limit are closed at once, long before the handshake deadline.
        for sock in sockets[8:]:
            try:
                self.assertEqual(sock.recv(1), b'')
            except ConnectionError:
                pass
        with self.gate.guard:
            self.assertEqual(self.gate.peers, {pc.LOCAL: 8})
        self.assertTrue(self.api('state')['sharing'])

    @patch.object(pc.Gate, 'timeout', .3)
    @patch.object(pc.Gate, 'read_limit', .3)
    def test_slow_handshake_and_headers_end(self):
        self.start()
        with socket.create_connection(self.gate.server_address, timeout=2) as sock:
            closed = threading.Event()
            def wait():
                with suppress(ConnectionError):  # Windows calls it a reset.
                    sock.recv(1)
                closed.set()
            threading.Thread(target=wait, daemon=True).start()
            # The start of a TLS record, one byte at a time: each byte is in time, the whole is not.
            for byte in b'\x16\x03\x01\x02\x00' + b'\x01' * 95:
                if closed.wait(.02):
                    break
                try:
                    sock.sendall(bytes([byte]))
                except OSError:
                    break
            self.assertTrue(closed.wait(1))
        conn = Pinned(self.gate, self.pin)
        self.addCleanup(conn.close)
        conn.connect()
        conn.sock.sendall(b'GET /v1/models HTTP/1.1\r\n')
        try:
            self.assertEqual(conn.sock.recv(1), b'')
        except ssl.SSLEOFError:
            pass

    def test_port_has_one_owner(self):
        for handler in (pc.Window, pc.Gate):
            first = pc.serve(self.app, pc.LOCAL, 0, handler)
            self.addCleanup(first.server_close)
            self.addCleanup(first.shutdown)
            with self.assertRaises(OSError) as caught:
                pc.serve(self.app, pc.LOCAL, first.server_port, handler).server_close()
            self.assertTrue(pc.taken(caught.exception))
        self.choose()
        self.app.port = first.server_port
        error = self.api('share', {'on': True}, 400)['error']
        self.assertIn(f'Port {first.server_port} is already in use', error)

    def test_key_only_while_sharing(self):
        self.assertIsNone(self.api('state')['key'])
        self.assertEqual(self.start()['key'], self.app.key)
        state = self.api('share', {'on': False})
        self.assertIsNone(state['key'])
        self.assertIsNone(state['link'])

    def test_a_hanging_server_does_not_hold_up_phones(self):
        def slow(custom):
            free = threading.Thread(target=lambda: self.app.lock.acquire(timeout=2) and (freed.set(), self.app.lock.release()))
            free.start()
            free.join()
            return []
        freed = threading.Event()
        self.app.refresh = 0
        with patch.object(pc, 'discover', slow):
            self.app.state()
        self.assertTrue(freed.is_set())

    def test_long_model_name(self):
        self.start()
        self.app.model = 'maker/' + 'très-long ' * 40
        link = parse_qs(urlsplit(self.api('state')['link']).query)
        name = link['model'][0]
        self.assertRegex(name, r'^[A-Za-z0-9._-]{1,40}\Z')
        self.assertEqual(decode(self.request(self.window, '/api/qr', self.token)), self.app.link())
        models = json.loads(self.request(self.gate, '/v1/models', self.auth))
        self.assertEqual([m['id'] for m in models['data']], [name])
        self.release.set()
        self.request(self.gate, CHAT, self.auth, dict(model=name))
        self.assertEqual(self.received['model'], self.app.model)
        for model in ('\u202e', ' ', '\u4f60' * 90):
            self.assertRegex(pc.alias(model), r'^[A-Za-z0-9._-]{1,40}\Z')

    def test_wrong_pin_sends_nothing(self):
        self.start()
        finished = threading.Event()
        process = pc.PhoneServer.process_request_thread

        def observe(server, request, address):
            process(server, request, address)
            finished.set()

        conn = Pinned(self.gate, 'A' * 43)
        self.addCleanup(conn.close)
        with patch.object(pc.PhoneServer, 'process_request_thread', observe), \
                patch.object(pc.Gate, 'parse_request', return_value=False) as parse:
            with self.assertRaises(ssl.SSLCertVerificationError):
                conn.request('POST', CHAT, '{}', self.auth)
            self.assertTrue(finished.wait(1))
            parse.assert_not_called()
        self.assertIsNone(self.app.seen)

    def test_plain_http_refused(self):
        self.start()
        with socket.create_connection(self.gate.server_address, timeout=1) as sock:
            sock.sendall(b'GET /v1/models HTTP/1.0\r\n\r\n')
            try:
                self.assertEqual(sock.recv(1), b'')
            except ConnectionResetError:
                pass
        self.request(self.gate, '/v1/models', self.auth)

    def test_silent_handshake(self):
        self.start()
        with socket.create_connection(self.gate.server_address, timeout=1):
            self.request(self.gate, '/v1/models', self.auth)

    def test_missing_cryptography(self):
        with patch.dict('sys.modules', cryptography=None):
            self.choose()
            error = self.api('share', {'on': True}, 400)['error']
            self.assertIn('pip install cryptography', error)
            self.assertFalse(self.api('state')['sharing'])

    def test_damaged_identity(self):
        self.start()
        self.app.stop()
        folder = self.app.path.parent / 'tls'
        cert, key = folder / 'cert.pem', folder / 'key.pem'
        if os.name == 'posix':
            for path in (cert, key):
                self.assertEqual(path.stat().st_mode & 0o777, 0o600)
        original = cert.read_bytes()
        cert.write_bytes(b'damaged')
        self.assertIn('certificate', self.api('share', {'on': True}, 400)['error'])
        self.assertTrue(cert.read_bytes() == b'damaged')
        cert.write_bytes(original)
        key.unlink()
        self.assertIn('certificate', self.api('share', {'on': True}, 400)['error'])
        self.assertFalse(key.exists())

    def test_rotation_and_stop(self):
        self.start()
        state = self.api('key', {})
        self.assertEqual(parse_qs(urlsplit(state['link']).query)['cert'], [self.pin])
        self.request(self.gate, '/v1/models', self.auth, status=401)
        self.request(self.gate, '/v1/models', {'Authorization': 'Bearer ' + state['key']})
        self.assertFalse(self.api('share', {'on': False})['sharing'])
        with self.assertRaises(OSError):
            socket.create_connection(self.gate.server_address, timeout=.5).close()
        restart = pc.App(self.app.path.parent, 0)
        self.addCleanup(restart.stop)
        self.assertIsNone(restart.gate)
        self.assertTrue(restart.key == state['key'] and len(restart.key) == 32)
        if os.name == 'posix':
            self.assertEqual(restart.path.stat().st_mode & 0o777, 0o600)
        restart.host, restart.model, restart.server = pc.LOCAL, MODEL, self.base
        link = restart.state('share', {'on': True})['link']
        self.assertEqual(parse_qs(urlsplit(link).query)['cert'], [self.pin])
        self.request(restart.gate, '/v1/models', {'Authorization': 'Bearer ' + state['key']})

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

    def waiting_stream(self):
        stream = self.request(self.gate, CHAT, self.auth, dict(stream=True), stream=True)
        self.assertEqual(stream.getheader('Content-Type'), 'text/event-stream')
        self.assertEqual(stream.read(len(WAITING)), WAITING)
        return stream

    @patch.object(pc.Gate, 'wait_interval', .05)
    def test_late_first_byte(self):
        self.start()
        self.first.clear()
        stream = self.waiting_stream()
        self.assertEqual(stream.read(len(WAITING)), WAITING)
        self.first.set()
        self.assertEqual(stream.read(len(FIRST)), FIRST)
        # Keep the model quiet again: no comments once its stream has begun.
        self.assertFalse(self.release.wait(.15))
        self.release.set()
        self.assertEqual(stream.read(), LAST)

    @patch.object(pc.Gate, 'wait_interval', .05)
    def test_late_refusal(self):
        self.start()
        self.refuse = True
        stream = self.waiting_stream()
        self.release.set()
        self.assertIn('refused', self.stream_error(stream))

    def stream_error(self, stream):
        event = stream.read()
        while event.startswith(WAITING):
            event = event[len(WAITING):]
        self.assertTrue(event.startswith(b'data: ') and event.endswith(b'\n\n'))
        return json.loads(event[6:])['error']['message']

    @patch.object(pc.Gate, 'wait_interval', .05)
    @patch.object(pc.Gate, 'wait_limit', .25)
    def test_wait_limit(self):
        self.start()
        self.silent = True
        self.assertIn('Cannot reach', self.stream_error(self.waiting_stream()))
        self.assertTrue(self.closed.wait(1))

    @patch.object(pc.Gate, 'wait_interval', .05)
    def test_disconnect_while_waiting(self):
        self.start()
        self.silent = True
        streams = [self.waiting_stream() for _ in range(4)]
        self.request(self.gate, CHAT, self.auth, {}, 429)
        streams[0].close()
        self.assertTrue(self.closed.wait(1))
        for stream in streams[1:]:
            stream.close()

    @patch.object(pc.Gate, 'wait_interval', .05)
    def test_revoke_while_waiting(self):
        self.start()
        self.silent = True
        for action, body in [('key', {}), ('share', {'on': False})]:
            self.closed.clear()
            stream = self.waiting_stream()
            self.api(action, body)
            self.assertTrue(self.closed.wait(1))
            self.assertEqual(stream.read().replace(WAITING, b''), b'')
            self.auth = {'Authorization': 'Bearer ' + self.app.key}

    @patch.object(pc.Gate, 'wait_interval', .2)
    def test_fast_reply_and_refusal(self):
        self.start()
        self.release.set()
        body = dict(stream=True)
        self.assertEqual(self.request(self.gate, CHAT, self.auth, body), FIRST + LAST)
        self.refuse = True
        self.request(self.gate, CHAT, self.auth, body, 502)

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

    def test_tls_buffered_data_interrupts_model(self):
        self.start()
        self.wait_close = True
        conn = Pinned(self.gate, self.pin)
        self.addCleanup(conn.close)
        # One TLS record larger than the HTTP reader buffer leaves data invisible to select().
        request = (f'POST {CHAT} HTTP/1.0\r\nAuthorization: Bearer {self.app.key}\r\n'
                   'Content-Length: 2\r\n\r\n{}').encode()
        conn.send(request + b'x' * 12000)
        self.assertTrue(self.closed.wait(1))

    def test_stop_active_stream(self):
        self.start()
        self.wait_close = True
        stream = self.request(self.gate, CHAT, self.auth, dict(stream=True), stream=True)
        self.assertEqual(stream.read(len(FIRST)), FIRST)
        self.api('share', {'on': False})
        self.assertTrue(self.closed.wait(1))
        self.assertEqual(stream.read(), b'')


class Desktop(unittest.TestCase):
    def test_launcher_is_private_and_used_once(self):
        with tempfile.TemporaryDirectory() as folder:
            app = pc.App(Path(folder), 0)
            url = app.invite(1234)
            with patch.object(desktop.Path, 'is_dir', return_value=False):
                app.launcher = page = desktop.launcher(Path(folder), url)
            self.assertIn(url, page.read_text(encoding='utf-8'))
            if os.name == 'posix':
                self.assertEqual(page.stat().st_mode & 0o777, 0o600)
            secret = url.partition('?')[2]
            self.assertNotIn(secret, page.as_uri())
            self.assertTrue(app.admit(secret))
            self.assertFalse(page.exists())
            self.assertFalse(app.admit(secret))

    def test_browser_gets_the_system_libraries(self):
        for original in ('/usr/lib/other', None):
            changed = dict(LD_LIBRARY_PATH='/tmp/bundle')
            if original:
                changed['LD_LIBRARY_PATH_ORIG'] = original
            with patch.dict(os.environ, changed), patch.object(desktop, 'browsers', return_value=[Path(sys.executable)]), \
                    patch.object(desktop.subprocess, 'Popen') as started:
                desktop.open_window('about:blank')
                self.assertEqual(os.environ['LD_LIBRARY_PATH'], '/tmp/bundle')
                with patch.object(sys, 'frozen', True, create=True):
                    desktop.open_window('about:blank')
                self.assertEqual(os.environ.get('LD_LIBRARY_PATH'), original)
                self.assertNotIn('LD_LIBRARY_PATH_ORIG', os.environ)
                self.assertEqual(started.call_count, 2)

    def test_windows_folder_checks(self):
        with tempfile.TemporaryDirectory() as name:
            folder = Path(name)
            with patch.object(desktop, 'os', SimpleNamespace(name='nt')), \
                    patch.object(desktop, 'user_sid', return_value='S-1-5-21-1'), \
                    patch.object(Path, 'is_junction', create=True, return_value=False), \
                    patch.object(desktop, 'owner', return_value='S-1-5-21-1') as owner, \
                    patch.object(desktop, 'restrict') as restrict:
                desktop.private_folder(folder)
                restrict.assert_called_once_with(folder)
                owner.return_value = 'S-1-5-21-2'
                with self.assertRaisesRegex(OSError, 'belongs to your account'):
                    desktop.private_folder(folder)
                owner.return_value = 'S-1-5-21-1'
                old_python = SimpleNamespace(mkdir=lambda **options: None)  # A path without is_junction.
                with self.assertRaisesRegex(OSError, 'Python 3.12'):
                    desktop.private_folder(old_python)
                restrict.assert_called_once_with(folder)

    @unittest.skipUnless(os.name == 'nt', 'Windows only')
    def test_windows_owner(self):
        with tempfile.TemporaryDirectory() as folder:
            self.assertIn(desktop.owner(Path(folder)), (desktop.user_sid(), 'S-1-5-32-544'))

    def test_taken_window_port_is_named(self):
        with tempfile.TemporaryDirectory() as folder, socket.socket() as used:
            used.bind((pc.LOCAL, 0))
            used.listen()
            port = str(used.getsockname()[1])
            result = subprocess.run([sys.executable, pc.__file__, '--no-window', '--window-port', port, '--config', folder],
                                    stdin=subprocess.DEVNULL, capture_output=True, encoding='utf-8', timeout=30)
        self.assertEqual(result.returncode, 2)
        self.assertIn(f'Port {port} is already in use', result.stderr)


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
