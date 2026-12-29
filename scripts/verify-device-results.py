"""Require executed (not skipped) gates before advertising a disposable emulator result."""
from pathlib import Path
from sys import argv
from xml.etree import ElementTree as ET

cases = {}
for path in Path(argv[1]).rglob("*.xml"):
    for node in ET.parse(path).getroot().iter("testcase"):
        cases[(node.get("classname", ""), node.get("name", ""))] = node
gates = {
    "twoDatabasesIncludingPriorSourceReadBackIntoAnEmptyCache",
    "realTreeGrantExternalBytesRevokeAndRegrant",
    "notificationOpensFollowingAndRecreationKeepsTheDestination",
    "threeDestinationsHaveNonoverlapping48dpTargetsAt320dpAndDoubleTextSize",
}
ok = {n for (_, n), case in cases.items() if all(case.find(v) is None for v in ("skipped", "error", "failure"))}
if gates-ok:
    raise SystemExit("Missing required device gates: "+", ".join(sorted(gates-ok)))
print(f"Disposable emulator: {len(ok)}/{len(cases)} cases passed; real folder grant, write, revoke, regrant, two-DB restore and navigation gates executed.")
