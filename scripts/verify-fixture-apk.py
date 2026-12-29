"""Reject non-framework dependencies in a synthetic provider started in its *own* test process."""
import re
import subprocess
import sys
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile

owner = "com/umv/app/TestFixtureProvider"
def owned(name):
    return name == owner or name.startswith(owner + "$")

def scan(apk, dexdump):
    found = set()
    blocked = set()
    with ZipFile(apk) as z, TemporaryDirectory() as root:
        for name in z.namelist():
            if not re.fullmatch(r"classes(?:[0-9]+)?\.dex",name):
                continue
            f = Path(root, name)
            f.write_bytes(z.read(name))
            with subprocess.Popen([str(dexdump), "-d", str(f)], stdout=subprocess.PIPE, text=True,
                                  encoding="utf-8", errors="replace") as p:
                active = False
                for line in p.stdout:
                    if line.startswith("Class #"):
                        active = False
                    match = re.match(r"\s*Class descriptor\s*:\s*'L([^']+);'", line)
                    if match:
                        active = owned(match[1])
                        if active: found.add(match[1])
                    if active:
                        for t in re.findall(r"L([a-zA-Z_$][\w$]*(?:/[\w$]+)+);", line):
                            if not (t.startswith(("android/", "java/")) or owned(t)):
                                blocked.add(t)
                if p.wait():
                    raise SystemExit("Could not inspect the packaged instrumentation DEX")
    if owner not in found:
        raise SystemExit("Synthetic Android provider absent from test APK")
    if blocked:
        raise SystemExit("Standalone fixture references code unavailable in its Android process: " + ", ".join(sorted(blocked)))
    return len(found)

if __name__ == "__main__":
    apk, tool = map(Path, sys.argv[1:])
    print(f"Standalone test provider: {scan(apk, tool)} packaged Android/Java-only DEX class(es) verified")
