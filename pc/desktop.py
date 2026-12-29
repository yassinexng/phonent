"""Per-user files and the local control window."""
from functools import cache
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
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


def private_folder(folder, files=()):
    folder.mkdir(mode=0o700, parents=True, exist_ok=True)
    if os.name == 'nt':
        for path in (folder, *(folder / f for f in files)):
            if path.is_symlink() or (hasattr(path, 'is_junction') and path.is_junction()):
                raise OSError('Choose a config folder without links.')
            if path.exists():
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


def open_window(url):
    for path in browsers():
        if path.is_file():
            try:
                subprocess.Popen([path, '--app=' + url], start_new_session=True)
                return
            except OSError:
                continue
    webbrowser.open(url)
