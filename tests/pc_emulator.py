"""CI only: Android's browser intent and real UI, including the confirmation dialog."""
from pathlib import Path
import re
import shlex
import sys
import time
from urllib.parse import parse_qs, urlsplit
from xml.etree import ElementTree

from pc_connection import ANSWERS, MODEL, QUESTIONS, require, running
from small_phone import APP, adb, sh


CHANGED = "This computer's certificate is not the one you connected to. Scan its code again if you trust it."
REPLACED = "The code on your computer was replaced. Scan the new one to connect again."
OFFLINE = ("The computer can't be reached. Check that both are on the same network, "
           "sharing is on, and the computer's firewall lets Phonent in.")


def see(label, tap=False):
    # Dialogs are separate windows, outside the debug service's view tree.
    deadline = time.monotonic() + 55
    while time.monotonic() < deadline:
        xml = sh('rm -f /sdcard/window.xml && uiautomator dump /sdcard/window.xml >/dev/null && cat /sdcard/window.xml', check=True)
        for node in ElementTree.fromstring(xml).iter('node'):
            if node.get('package') != APP or label not in (node.get('text'), node.get('content-desc'), node.get('class')):
                continue
            if tap:
                x, y, right, bottom = map(int, re.findall(r'\d+', node.get('bounds')))
                sh(f'input tap {(x+right)//2} {(y+bottom)//2}', check=True)
            return
    raise AssertionError('Not visible: ' + label)


def connect(pc, link, wrong=False):
    before = pc.requests()
    # Send the link over stdin, never in a command line, trace or uploaded screenshot.
    command = f'am start -W -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -p {APP} -d '
    result = sh('sh', input=command + shlex.quote(link) + '\n', check=True)
    require('Status: ok' in result, 'Android did not open the link')
    see('Connect to this computer?')
    see(MODEL)
    require(pc.requests() == before, 'Contact before confirmation')
    see('Connect', tap=True)
    if wrong:
        see(CHANGED)
        see('Got it', tap=True)
        require(pc.requests() == before, 'Accepted wrong certificate')
    else:
        deadline = time.monotonic() + 30
        while time.monotonic() < deadline and pc.requests() == before:
            time.sleep(.3)
        require(pc.requests() == before + 1, 'Missing model request after Connect')


def ask(question, expected):
    see('New chat', tap=True)
    see('What can I do for you?')  # No previous answer or error can satisfy this check.
    see('android.widget.EditText', tap=True)
    sh('input text ' + question.replace(' ', '%s'), check=True)
    see(question)
    see('Send', tap=True)
    see(expected)
    if expected == OFFLINE:
        see('Answer on this phone instead')


def test(program, apk):
    require(any(sh(f'getprop ro.{key}.qemu', check=True).strip() == '1' for key in ('boot', 'kernel')),
            'Requires the CI emulator')
    sh('wm size 1080x2400; wm density 420', check=True)
    require('Success' in adb('install', '-g', apk, wait=240, check=True), 'Install failed')
    sh(f'am start -W -n {APP}/local.phonent.MainActivity', check=True)
    for label in ('Skip', 'Start', 'Got it'):
        see(label, tap=True)
    with running([Path(program).resolve()], emulator=True) as pc:
        pc.check(0, 0)
        connect(pc, pc.link)
        ask(QUESTIONS[0], ANSWERS[0])
        pin = parse_qs(urlsplit(pc.link).query)['cert'][0]
        other = ('B' if pin[0] == 'A' else 'A') + pin[1:]
        connect(pc, pc.link.replace(pin, other), wrong=True)
        pc.check(1, 2)

        pc.rotate()
        ask('Why is sand yellow', REPLACED)
        pc.check(1, 0)
        connect(pc, pc.link)
        ask(QUESTIONS[1], ANSWERS[1])
        pc.check(2, 2)

        pc.stop()
        ask('Why is water clear', OFFLINE)
        pc.check(2, 0)
        pc.restart()
        ask(QUESTIONS[2], ANSWERS[2])
        pc.check(3, 1)
    print('Android connected, refused the wrong certificate, lost access, re-paired and resumed.')


if __name__ == '__main__':
    test(*sys.argv[1:])
