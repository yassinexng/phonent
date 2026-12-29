"""Per-user files and the local control window."""
from contextlib import suppress
from functools import cache
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time
import webbrowser


def config_folder():
    if os.name == 'nt':
        root = os.getenv('APPDATA') or Path.home() / 'AppData' / 'Roaming'
    else:
        root = os.getenv('XDG_CONFIG_HOME') or Path.home() / '.config'
    return Path(root) / 'phonent'


@cache
def user_sid():
    tool = Path(os.environ['SystemRoot']) / 'System32' / 'whoami.exe'
    result = subprocess.run([tool, '/user', '/fo', 'csv', '/nh'], capture_output=True)
    sid = re.search(rb'"(S-1-[0-9-]+)"\s*$', result.stdout)
    if result.returncode or not sid:
        raise OSError('Cannot identify the Windows account. Check account permissions.')
    return sid[1].decode('ascii')


def restrict(path):
    # Replace explicit grants too. The protected, inheritable DACL covers temporary
    # files from the instant they are created, including every replacement key.
    import ctypes as win
    flags = win.c_ulong()
    if not win.windll.kernel32.GetVolumeInformationW(path.absolute().anchor, None, 0, None,
                                                     None, win.byref(flags), None, 0) or not flags.value & 8:
        raise OSError('Use a Windows config folder that supports file permissions.')
    inherit = 'OICI' if path.is_dir() else ''
    acl = f'D:P(A;{inherit};FA;;;{user_sid()})'
    security = win.windll.advapi32
    descriptor = win.c_void_p()
    if not security.ConvertStringSecurityDescriptorToSecurityDescriptorW(acl, 1, win.byref(descriptor), None):
        raise win.WinError()
    try:
        if not security.SetFileSecurityW(str(path), 0x80000004, descriptor):  # protected DACL
            raise win.WinError()
    finally:
        win.windll.kernel32.LocalFree(descriptor)


def owner(path):
    import ctypes as win
    security = win.windll.advapi32
    size, defaulted = win.c_ulong(), win.c_int()
    sid, text = win.c_void_p(), win.c_wchar_p()
    security.GetFileSecurityW(str(path), 1, None, 0, win.byref(size))  # owner only
    data = win.create_string_buffer(size.value)
    if not (security.GetFileSecurityW(str(path), 1, data, size, win.byref(size))
            and security.GetSecurityDescriptorOwner(data, win.byref(sid), win.byref(defaulted))
            and security.ConvertSidToStringSidW(sid, win.byref(text))):
        raise win.WinError()
    try:
        return text.value
    finally:
        win.windll.kernel32.LocalFree(win.cast(text, win.c_void_p))


def private_folder(folder, files=()):
    folder.mkdir(mode=0o700, parents=True, exist_ok=True)
    if os.name == 'nt':
        if not hasattr(folder, 'is_junction'):
            raise OSError('Phonent needs Python 3.12 or newer on Windows.')
        for path in (folder, *(folder / f for f in files)):
            if path.is_symlink() or path.is_junction():
                raise OSError('Choose a config folder without links.')
            if path.exists():
                # Its owner could undo the restriction. Windows gives what an administrator
                # creates to the Administrators group, which can read everything anyway.
                if owner(path) not in (user_sid(), 'S-1-5-32-544'):
                    raise OSError('Choose a config folder that belongs to your account.')
                restrict(path)
    else:
        folder.chmod(0o700)


def browsers():
    if os.name == 'nt':
        for app in ('Microsoft/Edge/Application/msedge.exe', 'Google/Chrome/Application/chrome.exe'):
            for var in ('ProgramFiles(x86)', 'ProgramFiles', 'LOCALAPPDATA'):
                if os.getenv(var):
                    yield Path(os.environ[var]) / app
    elif sys.platform == 'darwin':
        for app in ('Microsoft Edge', 'Google Chrome'):
            for root in (Path('/Applications'), Path.home() / 'Applications'):
                yield root / (app + '.app') / 'Contents' / 'MacOS' / app
    else:
        for app in ('microsoft-edge', 'google-chrome', 'google-chrome-stable', 'chromium', 'chromium-browser'):
            if path := shutil.which(app):
                yield Path(path)


def launcher(folder, url):
    """A private page that leads to the address, so no command line shows its secret."""
    # Browsers installed as snaps cannot read hidden folders.
    folder = Path.home() if Path('/snap').is_dir() else folder
    with tempfile.NamedTemporaryFile('w', dir=folder, prefix='Phonent-', suffix='.html',
                                     encoding='utf-8', delete=False) as page:
        page.write('<!doctype html><meta charset="utf-8"><meta name="referrer" content="no-referrer">'
                   f'<title>Phonent</title><meta http-equiv="refresh" content="0;url={url}">')
    return Path(page.name).absolute()


# A second start by the same person asks the first through this file. The folder is private to them.
def ask_running(folder):
    asked = folder / 'reopen'
    asked.touch(mode=0o600)
    for _ in range(50):
        if not asked.exists():
            return True
        time.sleep(.1)
    with suppress(OSError):
        asked.unlink()
    return False


def answer(folder, reopen):
    asked = folder / 'reopen'
    while True:
        with suppress(OSError):
            asked.unlink()
            reopen()
        time.sleep(1)


def system_libraries():
    # The one-file program looks for libraries in its own folder first. A browser must not.
    if getattr(sys, 'frozen', False):
        original = os.environ.pop('LD_LIBRARY_PATH_ORIG', None)
        os.environ.pop('LD_LIBRARY_PATH', None)
        if original:
            os.environ['LD_LIBRARY_PATH'] = original


def open_window(url):
    system_libraries()
    for path in browsers():
        if path.is_file():
            try:
                subprocess.Popen([path, '--app=' + url], start_new_session=True)
                return
            except OSError:
                continue
    webbrowser.open(url)
