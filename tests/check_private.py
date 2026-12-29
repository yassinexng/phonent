#!/usr/bin/env python3
import ipaddress
import re
import subprocess
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
KEY = re.compile(
    r"-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY(?: BLOCK)?-----|"
    r"\b(?:AKIA|ASIA)[A-Z0-9]{16}\b|AIza[\w-]{30,}|"
    r"\b(?:gh[pousr]_|github_pat_|glpat-|sk-|[sr]k_(?:live|test)_|xox[baprs]-|hf_)[\w-]{12,}|"
    r"\beyJ[\w-]+\.eyJ[\w-]+\.[\w-]+|(?i:\bbearer\s+[\w.+/=-]{12,})"
)
ASSIGNMENT = re.compile(
    r'''(?ix)\b\w* (?:key|token|secret|password)\b ["']? \s* (?: : \s* [\w.?]+ \s* (?==) )? ([:=]) \s* (["']?)'''
    r'''([\w+/=-]{12,}) (?![\w.(])'''
)
EMAIL = re.compile(r"[\w.+%-]+@([\w-]+(?:\.[\w-]+)*\.[a-zA-Z]{2,})\b")
LONG = re.compile(r"[\"'](?=[^\"']*\d)(?=[^\"']*[a-zA-Z])(?:[\da-fA-F]{40,}|[A-Za-z\d+/]{43,}={0,2})[\"']")
HOME = re.compile(r"/(?:home|Users)/[\w.-]+")
EXAMPLES = [ipaddress.ip_network(n) for n in ("192.0.2.0/24", "198.51.100.0/24", "203.0.113.0/24")]  # Reserved for documents.
IP = re.compile(r"(?<![\w.])(?:\d{1,3}\.){3}\d{1,3}(?!\w)|\b(?:f[cd][\da-f]{2}|fe80):[\da-f:]+", re.I)
PHONE = re.compile(r"(?<![\w.])(?:\+|\()?\d(?:[ ().-]{0,3}\d){7,14}(?!\w)")
ROUTER = "192.168.1.1"  # The most common router address, used for a route lookup. Nobody's in particular.
INVENTED = {"0600000000", "+33600000000", "+33611111111"}


def credential(path, line):
    if KEY.search(line):
        return True
    for operator, quote, value in ASSIGNMENT.findall(line):
        if path.suffix in (".kt", ".kts") and operator == ":" and not quote:
            continue  # Kotlin type declaration.
        if re.search(r"[A-Z\d]|[a-z]{12}", value):
            return True
    return False


def host_address(line):
    for match in IP.finditer(line):
        try:
            address = ipaddress.ip_address(match.group())
        except ValueError:
            continue
        if match.group() == ROUTER:
            continue
        # Network definitions describe ranges, not hosts.
        prefix = re.match(r"/(\d{1,3})\b", line[match.end():])
        if prefix and int(prefix[1]) < address.max_prefixlen:
            network = ipaddress.ip_network((address, int(prefix[1])), strict=False)
            if address == network.network_address:
                continue
        if address.is_loopback or address.is_unspecified or any(address in n for n in EXAMPLES):
            continue
        return True
    return False


def phone(line):
    line = re.sub(r'''\b(?:id|viewBox)=["'][\d ]+["']''', "", line)
    for match in PHONE.finditer(line):
        raw = match.group()
        number = re.sub(r"[^+\d]", "", raw)
        if number in INVENTED:
            continue
        if re.fullmatch(r"063998\d{4}", number):
            continue  # Reserved for films and books in France.
        if re.fullmatch(r"\d+\.\d+|(?:\d{1,3}\.){3}\d{1,3}|[01]{11}", raw):
            continue
        if re.fullmatch(r"\d{3}-[01]\d{2}-\d{4}", raw):
            continue  # Invalid exchange in a North American number.
        if number.startswith("+") or (number.startswith("00") and len(number) >= 11):
            return True
        if len(number) == 10 or (len(number) == 11 and number[0] in "01"):
            return True
    return False


def check(path, line):
    if credential(path, line):
        yield "key or token"
    if path.suffix == ".kt":
        line = re.sub(r"\bthis@(?=\w+\.\w+\()", "", line)
    if any(domain.lower() != "users.noreply.github.com" for domain in EMAIL.findall(line)):
        yield "email address"
    if HOME.search(line):
        yield "home directory"
    example = ("tests" in path.parts or path.name.startswith("test_") or
               path.parts[:3] in (("app", "src", "test"), ("app", "src", "androidTest")))
    if not example and host_address(line):
        yield "IP address"
    if LONG.search(re.sub(r'(?i)"sha-?256"\s*:\s*"[\da-f]{64}"', "", line)):  # A labelled checksum is public.
        yield "long unexplained code"
    if phone(line):
        yield "phone number"


def main():
    tracked = subprocess.check_output(["git", "ls-files", "-z"], cwd=ROOT)
    failed = False
    for name in tracked.decode().split("\0")[:-1]:
        path = Path(name)
        file = ROOT / path
        if path.suffix.lower() in {".keystore", ".jks", ".p12", ".pfx", ".key"}:
            print(f"{path}:1: possible private key file")
            failed = True
        if file.is_symlink() or not file.is_file():
            continue
        data = file.read_bytes()
        # Key stores, also under another name: JKS, JCEKS and PKCS #12.
        if data[:4] in (b"\xfe\xed\xfe\xed", b"\xce\xce\xce\xce") or data[:1] == b"\x30" and b"\x2a\x86\x48\x86\xf7\x0d\x01" in data[:200]:
            print(f"{path}:1: possible private key file")
            failed = True
        if b"\0" in data:
            continue
        for number, line in enumerate(data.decode(errors="replace").splitlines(), 1):
            for reason in check(path, line):
                print(f"{path}:{number}: {reason}")
                failed = True
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main())
