"""Phonent's local control window and optional home-network model gateway."""
import argparse
import base64
import errno
import hashlib
import http.client as http
import ipaddress
import json
import os
from pathlib import Path
import re
import secrets
import select
import signal
import socket
import ssl
import sys
import tempfile
import threading
import time
from contextlib import closing, suppress
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlencode, quote, urlsplit

if __package__:
    from . import desktop, qr
else:
    import desktop
    import qr

LOCAL = '127.0.0.1'
HOME = tuple(map(ipaddress.ip_network, ('10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16')))
SERVERS = {f'http://{LOCAL}:{port}/v1': name for name, port in
           [('Ollama', 11434), ('LM Studio', 1234), ('llama.cpp', 8080)]}
LIMIT = 4 * 1024 * 1024


def private(host):
    try:
        ip = ipaddress.IPv4Address(str(host))
        return ip.is_loopback or any(ip in net for net in HOME)
    except ValueError:
        return False


def addresses():
    found = []
    with suppress(OSError), socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
        # Route lookup only; no datagram leaves this computer.
        sock.connect(('192.168.1.1', 9))
        found.append(sock.getsockname()[0])
    with suppress(OSError):
        found.extend(socket.gethostbyname_ex(socket.gethostname())[2])
    return [a for a in dict.fromkeys(found) if private(a) and not a.startswith('127.')]


def custom_base(base):
    try:
        url = urlsplit(base)
        host = LOCAL if url.hostname == 'localhost' else url.hostname
        ip = ipaddress.ip_address(host)
        if (url.scheme == 'http' and ip.is_loopback and url.port and not url.username
                and not url.query and not url.fragment and re.fullmatch(r'[/a-zA-Z0-9_.-]*', url.path)):
            return f'http://{ip if ip.version == 4 else "[::1]"}:{url.port}{url.path.rstrip("/")}'
    except (ValueError, TypeError, AttributeError):
        pass
    raise ValueError('Enter a local model address like http://127.0.0.1:1919/v1.')


def upstream(base, chat=None):
    url = urlsplit(base)
    conn = http.HTTPConnection(url.hostname, url.port, timeout=1 if chat is None else 600)
    try:
        if chat is None:
            conn.request('GET', url.path + '/models')
        else:
            conn.request('POST', url.path + '/chat/completions', json.dumps(chat),
                         {'Content-Type': 'application/json'})
    except Exception:
        conn.close()
        raise
    return conn


def discover(custom):
    sources = SERVERS.copy()
    if custom:
        sources.setdefault(custom, 'Custom')
    results = {}

    def probe(base):
        try:
            with closing(upstream(base)) as conn, conn.getresponse() as reply:
                if reply.status == 200:
                    items = json.loads(reply.read(LIMIT))['data']
                    models = [m['id'] for m in items if isinstance(m.get('id'), str) and m['id']]
                    results[base] = dict(name=sources[base], base=base, models=models)
        except (OSError, http.HTTPException, ValueError, KeyError, TypeError, AttributeError):
            pass

    deadline = time.monotonic() + 1
    threads = [threading.Thread(target=probe, args=(b,), daemon=True) for b in sources]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join(max(0, deadline - time.monotonic()))
    return [results[b] for b in sources if b in results]


def alias(model):
    """The name in the link: short enough for the QR code and plain enough for the phone."""
    if model.strip() and model.isprintable() and len(quote(model, safe='')) <= 100:
        return model
    return re.sub('[^A-Za-z0-9._-]+', '-', model).strip('-')[:40] or 'model'


class SharingError(ValueError):
    def __init__(self, en, fr, ar, es):
        super().__init__(en)
        self.translations = dict(fr=fr, ar=ar, es=es)


def phone_tls(folder):
    try:
        from cryptography import x509
        from cryptography.hazmat.primitives import hashes, serialization
        from cryptography.hazmat.primitives.asymmetric import ec
    except ImportError:
        raise SharingError(
            'Sharing needs cryptography. Install it with python3 -m pip install cryptography.',
            'Le partage nécessite cryptography. Installez-le avec python3 -m pip install cryptography.',
            'تتطلب المشاركة حزمة cryptography. ثبّتها بالأمر python3 -m pip install cryptography.',
            'Para compartir necesitas cryptography. Instálalo con python3 -m pip install cryptography.')

    cert, key, checksum = folder / 'cert.pem', folder / 'key.pem', folder / 'sha256'
    if not folder.exists():
        try:
            private_key = ec.generate_private_key(ec.SECP256R1())
            name = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, 'Phonent')])
            now = datetime.now(timezone.utc)
            certificate = (x509.CertificateBuilder().subject_name(name).issuer_name(name)
                           .public_key(private_key.public_key()).serial_number(x509.random_serial_number())
                           .not_valid_before(now - timedelta(days=1)).not_valid_after(now + timedelta(days=10950))
                           .sign(private_key, hashes.SHA256()))
            pem = certificate.public_bytes(serialization.Encoding.PEM)
            secret = private_key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                               serialization.NoEncryption())
            # Publish the whole identity together, never one half at a time.
            with tempfile.TemporaryDirectory(dir=folder.parent) as temp:
                desktop.private_folder(Path(temp))
                for path, data in ((cert, pem), (key, secret), (checksum, hashlib.sha256(pem + secret).digest())):
                    target = Path(temp) / path.name
                    target.write_bytes(data)
                    target.chmod(0o600)
                Path(temp).rename(folder)
        except (OSError, ValueError):
            raise SharingError(
                'Cannot create the sharing certificate. Check config folder permissions.',
                'Impossible de créer le certificat de partage. Vérifiez les droits du dossier de configuration.',
                'تعذّر إنشاء شهادة المشاركة. تحقّق من أذونات مجلد الإعدادات.',
                'No se pudo crear el certificado para compartir. Revisa los permisos de la carpeta de configuración.')

    try:
        if folder.is_symlink():
            raise ValueError
        folder.chmod(0o700)
        for path in (cert, key, checksum):
            if path.is_symlink() or not path.is_file():
                raise ValueError
            path.chmod(0o600)
        pem = cert.read_bytes()
        # OpenSSL can load a damaged signature if the public key still matches.
        if hashlib.sha256(pem + key.read_bytes()).digest() != checksum.read_bytes():
            raise ValueError
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.minimum_version = ssl.TLSVersion.TLSv1_3
        context.load_cert_chain(cert, key, password=b'')
        der = ssl.PEM_cert_to_DER_cert(pem.decode('ascii'))
    except (OSError, ValueError):
        raise SharingError(
            'Cannot load the sharing certificate and key. Restore the tls folder from backup.',
            'Impossible de charger le certificat et la clé de partage. Restaurez le dossier tls sauvegardé.',
            'تعذّر تحميل شهادة المشاركة ومفتاحها. استعد مجلد tls من النسخة الاحتياطية.',
            'No se pudieron cargar el certificado y la clave. Restaura la carpeta tls desde una copia de seguridad.')
    return context, base64.urlsafe_b64encode(hashlib.sha256(der).digest()).rstrip(b'=').decode('ascii')


class App:
    def __init__(self, config, port=8765):
        self.port = port
        self.lock = threading.RLock()
        self.slots = threading.BoundedSemaphore(4)
        # A page needs the cookie and every request the token too. The browser sends
        # the cookie to all ports of this computer, but never the token.
        self.token, self.cookie = secrets.token_urlsafe(24), secrets.token_urlsafe(24)
        self.invites = []
        self.launcher = None
        self.gate = self.seen = self.server = self.model = self.custom = None
        self.recent = {}
        self.expires = None
        self.ends = 0
        self.servers = []
        self.refresh = 0
        self.addresses = addresses()
        self.host = next(iter(self.addresses), None)
        desktop.private_folder(config, ('key',))
        if (config / 'tls').exists():
            desktop.private_folder(config / 'tls', ('cert.pem', 'key.pem', 'sha256'))
        self.path = config / 'key'
        if self.path.is_symlink():
            raise ValueError('Invalid saved key. Move the key file and restart.')
        if self.path.exists():
            self.path.chmod(0o600)
            self.key = self.path.read_text(encoding='utf-8').strip()
            if not re.fullmatch('[A-Za-z0-9_-]{32}', self.key):
                raise ValueError('Invalid saved key. Move the key file and restart.')
        else:
            self.rotate()

    def rotate(self):
        key = secrets.token_urlsafe(24)
        with tempfile.NamedTemporaryFile(dir=self.path.parent, delete=False) as f:
            f.write(key.encode())
        os.replace(f.name, self.path)
        self.key, self.seen = key, None
        self.recent.clear()

    def invite(self, port):
        """An address that opens the control window once."""
        secret = secrets.token_urlsafe(24)
        with self.lock:
            self.invites = self.invites[-3:] + [secret]
        return f'http://{LOCAL}:{port}/open?{secret}'

    def admit(self, secret):
        with self.lock:
            found = [s for s in self.invites if secrets.compare_digest(s.encode(), secret.encode())]
            self.invites = [s for s in self.invites if s not in found]
            if found:
                self.forget_launcher()
            return bool(found)

    def forget_launcher(self):
        if self.launcher:
            with suppress(OSError):
                self.launcher.unlink()
            self.launcher = None

    def expire(self, gate):
        # The wall clock also counts the time a computer sleeps.
        while gate is self.gate and time.time() < self.ends:
            time.sleep(1)
        with self.lock:
            if gate is self.gate:
                self.stop()

    def stop(self):
        with self.lock:
            if self.gate:
                self.expires = None
                self.gate.shutdown()
                self.gate.server_close()
                self.gate = None
                self.recent.clear()
                self.seen = None

    def link(self):
        if self.gate:
            params = dict(address=self.address(), key=self.key, model=alias(self.model), cert=self.gate.cert)
            return 'phonent://connect?' + urlencode(params, quote_via=quote)

    def address(self):
        if self.host:
            port = self.gate.server_port if self.gate else self.port
            return f'https://{self.host}:{port}/v1'

    def state(self, action='state', body=None):
        with self.lock:
            if action == 'custom':
                self.custom = custom_base(body.get('base'))
                self.refresh = 0
            custom, due = self.custom, action in ('custom', 'state') and time.monotonic() >= self.refresh
            if due:
                self.refresh = time.monotonic() + 3
        if due:  # Without the lock: a server that hangs must not hold up the phone.
            servers = discover(custom)
            with self.lock:
                if custom == self.custom:
                    self.servers = servers
        with self.lock:
            if action == 'choose':
                base, model = body.get('server'), body.get('model')
                if not any(s['base'] == base and model in s['models'] for s in self.servers):
                    raise ValueError('Choose a model from the list.')
                self.server, self.model = base, model
            elif action == 'address':
                host = body.get('address')
                if not private(host):
                    raise ValueError('Choose a private home network address.')
                if self.gate:
                    raise ValueError('Turn sharing off before changing the address.')
                self.host = host
            elif action == 'key':
                try:
                    self.rotate()
                except OSError:
                    raise ValueError('Cannot save the key. Check folder permissions.')
            elif action == 'share':
                if body.get('on') is False:
                    self.stop()
                elif body.get('on') is not True:
                    raise ValueError('Choose whether to share.')
                elif not self.gate:
                    minutes = body.get('minutes', 60)
                    if type(minutes) is not int or not 1 <= minutes <= 1440:
                        raise SharingError('Choose 1 to 1440 minutes.', 'Choisissez entre 1 et 1440 minutes.',
                                           'اختر من دقيقة إلى ١٤٤٠ دقيقة.', 'Elige entre 1 y 1440 minutos.')
                    if not self.model or not private(self.host):
                        raise ValueError('Choose a model and a private address first.')
                    try:
                        self.gate = serve(self, self.host, self.port, Gate)
                    except (OSError, OverflowError) as error:
                        if taken(error):
                            raise SharingError(
                                f'Port {self.port} is already in use. Close the other program or start Phonent with another --port.',
                                f'Le port {self.port} est déjà utilisé. Fermez l’autre programme ou lancez Phonent avec un autre --port.',
                                f'المنفذ {self.port} مستخدم بالفعل. أغلق البرنامج الآخر أو شغّل Phonent بقيمة أخرى لـ --port.',
                                f'El puerto {self.port} ya está en uso. Cierra el otro programa o inicia Phonent con otro --port.')
                        raise ValueError('Cannot share. Check the address and port.')
                    self.expires = int(time.time()) + minutes * 60
                    self.ends = self.expires
                    threading.Thread(target=self.expire, args=(self.gate,), daemon=True).start()
            return dict(servers=self.servers, server=self.server, model=self.model,
                        sharing=bool(self.gate), address=self.address(), addresses=self.addresses,
                        expires=self.expires, recent=list(reversed(self.recent.values())),
                        key=self.key if self.gate else None, link=self.link(), seen=self.seen, error=None)


class Handler(BaseHTTPRequestHandler):
    timeout = 15
    read_limit = 30
    unread = True

    def handle(self):
        # Idle timeouts alone don't bound a request arriving a byte at a time.
        def interrupt():
            with suppress(OSError):
                self.connection.shutdown(socket.SHUT_RDWR)
        self.deadline = threading.Timer(self.read_limit, interrupt)
        self.deadline.start()
        try:
            with suppress(ConnectionError, ssl.SSLError):
                super().handle()
        finally:
            self.deadline.cancel()

    def send_error(self, code, *args):
        self.fail(404 if code == 501 else code, 'Request not supported.')

    def end_headers(self):
        if hasattr(self, 'set_cookie'):
            self.send_header('Set-Cookie', self.set_cookie)
        self.send_header('Cache-Control', 'no-store')
        self.send_header('X-Frame-Options', 'DENY')
        self.send_header('X-Content-Type-Options', 'nosniff')
        self.send_header('Referrer-Policy', 'no-referrer')
        self.send_header('Cross-Origin-Resource-Policy', 'same-origin')
        policy = "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"
        if hasattr(self, 'nonce'):
            policy += (f"; script-src 'nonce-{self.nonce}'; style-src 'nonce-{self.nonce}'; "
                       "connect-src 'self'; img-src blob:; font-src data:")
        self.send_header('Content-Security-Policy', policy)
        super().end_headers()

    def log_message(self, *args):
        pass

    def reply(self, code, data, mime='application/json'):
        raw = (json.dumps(data) if mime == 'application/json' else data).encode()
        self.send_response(code)
        self.send_header('Content-Type', mime)
        self.send_header('Content-Length', str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def fail(self, code, text):
        self.reply(code, {'error': text})

    def drain(self):
        """Closing with unread data resets the connection, and the client can lose the answer."""
        size = self.headers.get('Content-Length', '')
        if self.unread and re.fullmatch('[0-9]{1,9}', size) and int(size) <= LIMIT:
            left = int(size)
            while left and (part := self.rfile.read(min(left, 65536))):
                left -= len(part)

    def body(self):
        self.unread = False
        try:
            lengths = self.headers.get_all('Content-Length', [])
            if len(lengths) != 1 or not re.fullmatch('[0-9]+', lengths[0]) or 'Transfer-Encoding' in self.headers:
                raise ValueError
            size = int(lengths[0])
            if size > LIMIT:
                return self.fail(413, 'Send a shorter message.')
            if size > 0:
                raw = self.rfile.read(size)
                if len(raw) != size:
                    raise ValueError
                self.deadline.cancel()
                data = json.loads(raw)
                if isinstance(data, dict):
                    return data
        except (ValueError, RecursionError):
            pass
        self.fail(400, 'Send a JSON object.')

    def authorized(self, name, expected):
        values = self.headers.get_all(name, [])
        return len(values) == 1 and secrets.compare_digest(values[0].encode(), expected.encode())

    def revoked(self):
        return isinstance(self, Gate) and (self.server is not self.app.gate or time.time() >= self.app.ends or
                                           not self.authorized('Authorization', 'Bearer ' + self.app.key))

    def chat(self, body, base, model):
        if self.revoked():
            return self.fail(401, 'Check the pairing key.')
        if not model:
            return self.fail(400, 'Choose a model first.')
        body['model'] = model
        waiting = isinstance(self, Gate) and body.get('stream') is True
        started = False
        writer = threading.Lock()
        done = threading.Event()
        unreachable = 'Cannot reach the model. Check its server.'

        def start():
            nonlocal started
            if not started:
                started = True
                self.send_response(200)
                mime = 'text/event-stream' if body.get('stream') else 'application/json'
                self.send_header('Content-Type', mime)
                self.end_headers()

        def failure(message):
            with writer:
                if done.is_set():
                    return
                done.set()
                if not started:
                    self.fail(502, message)
                elif waiting:
                    data = json.dumps({'error': {'message': message}})
                    self.wfile.write(f'data: {data}\n\n'.encode())

        try:
            with closing(upstream(base, body)) as conn:
                sock = conn.sock
                if waiting:
                    sock.settimeout(self.wait_limit)
                # No more client reads: check decrypted bytes before streaming writes begin.
                pending = isinstance(self.connection, ssl.SSLSocket) and self.connection.pending()

                # Interrupt even a blocked getresponse() while the model is thinking.
                def watch():
                    if waiting:
                        now = time.monotonic()
                        deadline = now + self.wait_limit
                        next_comment = now + self.wait_interval
                    try:
                        while not done.wait(.05):
                            if pending or self.revoked() or select.select([self.connection], [], [], 0)[0]:
                                done.set()
                                break
                            with writer:
                                if not waiting or done.is_set():
                                    continue
                                now = time.monotonic()
                                if now >= deadline:
                                    break
                                if now >= next_comment:
                                    start()
                                    self.wfile.write(b': waiting\n\n')
                                    next_comment = now + self.wait_interval
                        else:
                            return
                    except (OSError, ValueError):
                        done.set()
                    with suppress(OSError):
                        sock.shutdown(socket.SHUT_RDWR)

                threading.Thread(target=watch, daemon=True).start()
                with conn.getresponse() as response:
                    if response.status != 200:
                        return failure('The model refused the request. Check the model.')
                    # Some servers send headers long before the first body byte.
                    first = response.read1(16384) if waiting else None
                    if first == b'':
                        return failure(unreachable)
                    with writer:
                        # Once waiting ends only this thread can write to the phone.
                        waiting = False
                        if done.is_set():
                            return
                        start()
                    if first:
                        if sock.fileno() != -1:
                            sock.settimeout(conn.timeout)
                        self.wfile.write(first)
                    while chunk := response.read1(16384):
                        self.wfile.write(chunk)
        except (http.HTTPException, OSError, RecursionError):
            failure(unreachable)
        finally:
            done.set()

    def do_GET(self):
        self.app = self.server.app
        try:
            self.route()
            self.drain()
        except OSError:
            pass  # The client disconnected.

    do_POST = do_GET


class Gate(Handler):
    wait_interval = 10
    wait_limit = 600
    # Limit read-ahead so a full-size TLS record leaves bytes visible to pending().
    rbufsize = 8192

    def route(self):
        app = self.app
        hosts = self.headers.get_all('Host', [])
        host, port = self.server.server_address
        if ('Origin' in self.headers or 'Sec-Fetch-Site' in self.headers or
                hosts != [f'{host}:{port}'] and (hosts or self.request_version != 'HTTP/1.0')):
            return self.fail(403, 'Request not supported.')
        if (self.command, self.path) not in [('GET', '/v1/models'), ('POST', '/v1/chat/completions')]:
            return self.fail(404, 'Not found.')
        with app.lock:
            peer = self.client_address[0]
            now = time.monotonic()
            failures = self.server.failures
            tries = [t for t in failures.get(peer, []) if t > now - 60]
            if len(tries) >= 5:
                return self.fail(429, 'Busy. Try again shortly.')
            if self.revoked():
                if len(failures) >= 256 and peer not in failures:
                    failures.pop(next(iter(failures)))
                failures[peer] = tries + [now]
                return self.fail(401, 'Check the pairing key.')
            if not app.slots.acquire(False):
                return self.fail(429, 'Busy. Try again shortly.')
            base, model = app.server, app.model
            count = app.seen['requests'] if app.seen else 0
            app.seen = dict(time=int(time.time()), requests=count + 1)
            # A temporary number per network peer, not a device fingerprint.
            last = app.recent.pop(peer, None)
            if len(app.recent) >= 16:
                app.recent.pop(next(iter(app.recent)))
            app.recent[peer] = dict(phone=last['phone'] if last else count + 1,
                                    requests=last['requests'] + 1 if last else 1, time=app.seen['time'])
        try:
            if self.command == 'GET':
                return self.reply(200, dict(object='list', data=[dict(id=alias(model), object='model')]))
            body = self.body()
            if body is not None:
                self.chat(body, base, model)
        finally:
            app.slots.release()


class Window(Handler):
    def language(self):
        return self.headers.get('Accept-Language', '')[:2].lower()

    def known(self):
        expected = f'phonent-{self.server.server_port}={self.app.cookie}'.encode()
        return any(secrets.compare_digest(part.strip().encode(), expected)
                   for value in self.headers.get_all('Cookie', []) for part in value.split(';'))

    def refuse(self):
        text = dict(
            fr='Relancez Phonent pour ouvrir une nouvelle fenêtre. Chaque adresse ne fonctionne qu’une fois.',
            ar='شغّل Phonent مرة أخرى لفتح نافذة جديدة. يعمل كل عنوان مرة واحدة فقط.',
            es='Vuelve a iniciar Phonent para abrir una ventana nueva. Cada dirección funciona una sola vez.').get(
                self.language(), 'Start Phonent again to open a new window. Each address works only once.')
        self.reply(403, f'<!doctype html><meta charset="utf-8"><title>Phonent</title><p dir="auto">{text}</p>',
                   'text/html; charset=utf-8')

    def route(self):
        app, port = self.app, self.server.server_port
        host = self.headers.get('Host')
        if (host not in (f'{LOCAL}:{port}', f'localhost:{port}') or len(self.headers.get_all('Host')) != 1
                or any(o != 'http://' + host for o in self.headers.get_all('Origin', []))):
            return self.fail(403, 'Open the local window.')
        if self.command == 'GET' and self.path.startswith('/open?'):
            if not app.admit(self.path[6:]):
                return self.refuse()
            self.nonce = secrets.token_urlsafe(24)
            self.set_cookie = f'phonent-{port}={app.cookie}; HttpOnly; SameSite=Strict; Path=/'
            # The page itself moves on, so the strict cookie is sent. The history keeps no secret.
            return self.reply(200, f'<!doctype html><title>Phonent</title><script nonce="{self.nonce}">'
                              f"sessionStorage.setItem('phonent.token','{app.token}');location.replace('/')</script>",
                              'text/html; charset=utf-8')
        if self.command == 'GET' and self.path == '/':
            if not self.known():
                return self.refuse()
            try:
                page = Path(__file__).with_name('ui.html').read_text(encoding='utf8')
            except FileNotFoundError:
                page = ('<p>Phonent: restore ui.html. For home networks only. The phone connection is '
                        'encrypted. Anyone with the code can use the model, not your files.</p>')
            self.nonce = secrets.token_urlsafe(24)
            return self.reply(200, page.replace('__NONCE__', self.nonce), 'text/html; charset=utf-8')
        if not self.known() or not self.authorized('X-Phonent', app.token):
            return self.fail(403, 'Open the local window again.')
        try:
            if self.command == 'GET':
                if self.path == '/api/state':
                    return self.reply(200, app.state())
                if self.path == '/api/qr':
                    with app.lock:
                        link = app.link()
                    if link:
                        return self.reply(200, qr.svg(link), 'image/svg+xml')
            elif self.path in ('/api/custom', '/api/address', '/api/share', '/api/key',
                               '/api/choose', '/api/chat'):
                body = self.body()
                if body is None:
                    return
                if self.path == '/api/chat':
                    with app.lock:
                        base, model = app.server, app.model
                    return self.chat(dict(messages=body.get('messages'), stream=True), base, model)
                return self.reply(200, app.state(self.path[5:], body))
        except SharingError as error:
            return self.fail(400, error.translations.get(self.language(), str(error)))
        except ValueError as error:
            return self.fail(400, str(error))
        self.fail(404, 'Not found.')


def taken(error):
    # Windows can also refuse an exclusive port with WSAEACCES.
    return getattr(error, 'errno', None) == errno.EADDRINUSE or getattr(error, 'winerror', None) == 10013


class LimitedServer(ThreadingHTTPServer):
    allow_reuse_address = os.name != 'nt'
    allow_reuse_port = False

    def server_bind(self):
        # On Windows another program could otherwise listen on the same port.
        if os.name == 'nt':
            self.socket.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        super().server_bind()

    def __init__(self, address, handler):
        self.peers = {}
        self.guard = threading.Lock()
        super().__init__(address, handler)

    def process_request(self, request, client_address):
        # Reserve before starting a worker, including for the TLS handshake.
        peer = client_address[0]
        with self.guard:
            if self.peers.get(peer, 0) >= 8 or sum(self.peers.values()) >= 24:
                return self.shutdown_request(request)
            self.peers[peer] = self.peers.get(peer, 0) + 1
        try:
            super().process_request(request, client_address)
        except RuntimeError:  # No new thread.
            self.release(peer)
            raise

    def release(self, peer):
        with self.guard:
            self.peers[peer] -= 1
            if not self.peers[peer]:
                del self.peers[peer]

    def process_request_thread(self, request, client_address):
        try:
            self.worker(request, client_address)
        finally:
            self.release(client_address[0])

    def worker(self, request, client_address):
        super().process_request_thread(request, client_address)


class PhoneServer(LimitedServer):
    def __init__(self, app, address):
        self.failures = {}
        self.context, self.cert = phone_tls(app.path.parent / 'tls')
        super().__init__(address, Gate)

    def worker(self, request, client_address):
        # A silent peer must not stall accept() or take a model slot.
        try:
            request.settimeout(Gate.timeout)
            request = self.context.wrap_socket(request, server_side=True)
        except OSError:
            request.close()
            return
        super().worker(request, client_address)

    def shutdown_request(self, request):
        # End close-delimited streams with close_notify without waiting for a reply.
        if isinstance(request, ssl.SSLSocket):
            # ValueError: the deadline already cut the connection.
            with suppress(OSError, ValueError):
                request.setblocking(False)
                request.unwrap()
        super().shutdown_request(request)


def serve(app, host, port, handler=Window):
    address = (host, port)
    server = PhoneServer(app, address) if handler is Gate else LimitedServer(address, handler)
    server.app = app
    threading.Thread(target=server.serve_forever, args=(.05,), daemon=True).start()
    return server


def main():
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, 'reconfigure'):
            stream.reconfigure(encoding='utf-8')
    parser = argparse.ArgumentParser()
    parser.add_argument('--port', type=int, default=8765)
    parser.add_argument('--window-port', type=int, default=8766)
    parser.add_argument('--no-window', action='store_true')
    parser.add_argument('--config', type=Path, default=desktop.config_folder(),
                        help='dedicated private Phonent folder (permissions will be restricted)')
    args = parser.parse_args()
    try:
        app = App(args.config, args.port)
        window = serve(app, LOCAL, args.window_port)
    except (ValueError, OSError, OverflowError) as error:
        if taken(error) and desktop.ask_running(args.config):
            print('Phonent is already running. Its window opens again.')
            return
        parser.error(f'Port {args.window_port} is already in use. Close the other Phonent or choose another '
                     '--window-port.' if taken(error) else str(error))
    try:
        port = window.server_port
        # Only this terminal shows the address. A command line would show it to other users.
        print('Phonent:', app.invite(port), flush=True)
        print('This address opens the control window once. Press Enter here for a new one.', flush=True)

        def reopen():
            app.forget_launcher()
            app.launcher = desktop.launcher(args.config, app.invite(port))
            desktop.open_window(app.launcher.as_uri())
        if not args.no_window:
            reopen()
        threading.Thread(target=desktop.answer, args=(args.config, reopen), daemon=True).start()
        if sys.stdin and sys.stdin.isatty():
            if hasattr(signal, 'SIGTTIN'):  # Started with &: don't stop for the keyboard.
                signal.signal(signal.SIGTTIN, signal.SIG_IGN)
            with suppress(OSError):
                while sys.stdin.readline():
                    print('Phonent:', app.invite(port), flush=True)
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        pass
    finally:
        window.shutdown()
        window.server_close()
        app.forget_launcher()
        app.stop()


if __name__ == '__main__':
    main()
