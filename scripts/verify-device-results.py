"""Require executed (not skipped) gates before advertising a disposable emulator result."""
from pathlib import Path
from sys import argv
from xml.etree import ElementTree as ET

cases = {}
for path in Path(argv[1]).rglob("*.xml"):
    for node in ET.parse(path).getroot().iter("testcase"):
        cases[(node.get("classname", ""), node.get("name", ""))] = node
gates = {
    "publisherCatalogRoundTripsAndDoesNotReenableJobs",
    "oneInputOpensAccountAndRecreationKeepsItWithoutASecondEditor",
    "aRequestedCardSurvivesRecompositionAndRotationWithoutAnotherRequest",
    "oneFindReturnsTheBaselineAndAllCachedPagesWithoutDoubleFetchOrBackfill",
    "socialProfilesUseNoFeedTransportAndFailureIsNotAPhantomEmptyAccount",
    "cancelledResultCannotCreateAccountOrApplyToNewFeed",
    "twoDatabasesIncludingPriorSourceReadBackIntoAnEmptyCache",
    "duplicateHistoricalIdRollsBackBothDatabases",
    "realTreeGrantExternalBytesRevokeAndRegrant",
    "notificationOpensFollowingAndRecreationKeepsTheDestination",
    "threeDestinationsHaveNonoverlapping48dpTargetsAt320dpAndDoubleTextSize",
}
ok = {n for (_, n), case in cases.items() if all(case.find(v) is None for v in ("skipped", "error", "failure"))}
for name in sorted(gates):
    matches = [node for (_, n), node in cases.items() if n == name]
    verdict = ("passed" if name in ok else "not run" if not matches else
               "skipped" if all(node.find("skipped") is not None for node in matches) else "failed")
    print(f"Device gate {name}: {verdict}", flush=True)
if gates-ok:
    raise SystemExit("Missing required device gates: "+", ".join(sorted(gates-ok)))
print(f"Disposable emulator: {len(ok)}/{len(cases)} cases passed; real folder grant, write, revoke, regrant, two-DB restore rollback, navigation, single-input dashboard, preview retention, source discovery and paging gates executed.")
