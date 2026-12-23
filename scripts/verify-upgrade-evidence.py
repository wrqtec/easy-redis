#!/usr/bin/env python3
"""Fail-closed validation of ER-512 consumer evidence, independent of the build."""

import argparse
import re
import shutil
import tempfile
from pathlib import Path
from types import SimpleNamespace

BOOT3_STAGES = {
    "old-seed.properties": ("old", "seed"),
    "new-upgrade.properties": ("new", "upgrade"),
    "old-mixed-old.properties": ("old", "mixed-old"),
    "new-mixed-new.properties": ("new", "mixed-new"),
    "old-rollback.properties": ("old", "rollback"),
}
BOOT2_STAGES = {
    "old-seed.properties": ("old", "seed"),
    "new-upgrade.properties": ("new", "upgrade"),
    "old-rollback.properties": ("old", "rollback"),
}
BOOT3_ASSERTIONS = (
    "oldWriteNewRead",
    "newWriteOldRead",
    "oldToNewCacheInvalidation",
    "newToOldCacheInvalidation",
    "bloomBidirectional",
    "boot3ExpandContract",
    "freshOldRollback",
)
BOOT2_ASSERTIONS = (
    "oldWriteNewRead",
    "newWriteOldRead",
    "boot2ExpandContract",
    "freshOldRollback",
)
TOPOLOGIES = ("STANDALONE", "SENTINEL", "CLUSTER")


def fail(message):
    raise SystemExit("ER-512 evidence rejected: " + message)


def load(root, relative):
    path = root / relative
    if not path.is_file():
        fail("missing " + relative)
    result = {}
    for number, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith(("#", "!")):
            continue
        separators = [index for index in (line.find("="), line.find(":")) if index >= 0]
        if not separators:
            fail(f"{relative}:{number} is not a key=value property")
        separator = min(separators)
        key, value = line[:separator].strip(), line[separator + 1 :].strip()
        if not key or key in result:
            fail(f"{relative}:{number} has an empty or duplicate key")
        result[key] = value
    return result


def require(properties, key, expected=None, context="summary"):
    value = properties.get(key)
    if value is None or not value.strip():
        fail(f"{context} is missing {key}")
    if expected is not None and value != expected:
        fail(f"{context} {key} expected {expected!r}, got {value!r}")
    return value


def verify_summary(properties, args, assertions, context):
    require(properties, "status", "PASS", context)
    for key, expected in (
        ("oldCommit", args.old_commit),
        ("newCommit", args.new_commit),
        ("oldRevision", args.old_revision),
        ("newRevision", args.new_revision),
        ("formatVersion", "1"),
        ("artifactKind", "GIT_REVISION_NOT_RELEASE"),
    ):
        require(properties, key, expected, context)
    for assertion in assertions:
        require(properties, assertion, "true", context)


def verify_stages(root, topology, stages, args):
    stage_dir = root / topology / "stages" if topology else root / "stages"
    actual = ({path.name for path in stage_dir.glob("*.properties") if path.name != "summary.properties"}
              if stage_dir.is_dir() else set())
    if actual != set(stages):
        fail(f"{topology or 'boot2'} stages expected {sorted(stages)}, got {sorted(actual)}")
    for filename, (side, mode) in stages.items():
        relative = Path(topology) / "stages" / filename if topology else Path("stages") / filename
        properties = load(root, relative)
        context = str(relative)
        require(properties, "status", "PASS", context)
        require(properties, "side", side, context)
        require(properties, "mode", mode, context)
        require(properties, "revision", args.old_revision if side == "old" else args.new_revision, context)
        require(properties, "commit", args.old_commit if side == "old" else args.new_commit, context)
        require(properties, "formatVersion", "1", context)
        if topology:
            require(properties, "realRedisMode", topology, context)


def verify_mixed_readiness(root, topology):
    for filename in ("old-mixed-old.properties", "new-mixed-new.properties"):
        relative = Path(topology) / "stages" / filename
        properties = load(root, relative)
        context = str(relative)
        if topology == "CLUSTER":
            require(properties, "cacheReadiness", "PEER_READY_PLUS_REAL_INVALIDATION", context)
        else:
            require(properties, "cacheReadiness", "TWO_SUBSCRIBERS", context)
            subscribers = require(properties, "cacheSubscriptionSubscribers", None, context)
            try:
                count = int(subscribers)
            except ValueError:
                fail(f"{context} cacheSubscriptionSubscribers is not an integer: {subscribers!r}")
            if count < 2:
                fail(f"{context} cacheSubscriptionSubscribers expected >= 2, got {count}")


def verify_boot3(root, args):
    for topology in TOPOLOGIES:
        verify_stages(root, topology, BOOT3_STAGES, args)
        verify_mixed_readiness(root, topology)
        relative = Path(topology) / "stages" / "summary.properties"
        summary = load(root, relative)
        verify_summary(summary, args, BOOT3_ASSERTIONS, str(relative))
        require(summary, "realRedisMode", topology, str(relative))
        require(summary, "fixturesByteIdentical", "true", str(relative))
    summary = load(root, Path("stages") / "summary.properties")
    verify_summary(summary, args, BOOT3_ASSERTIONS, "stages/summary.properties")
    require(summary, "topologyCount", str(len(TOPOLOGIES)))
    require(summary, "realRedisModes", ",".join(TOPOLOGIES))
    require(summary, "fixturesByteIdentical", "true")
    for topology in TOPOLOGIES:
        require(summary, f"topology.{topology}.status", "PASS")
    print("ER-512 Boot 3 evidence: STANDALONE/SENTINEL/CLUSTER five-stage matrix PASS")


def verify_boot2(root, args):
    verify_stages(root, None, BOOT2_STAGES, args)
    summary = load(root, Path("summary.properties"))
    verify_summary(summary, args, BOOT2_ASSERTIONS, "summary.properties")
    require(summary, "realRedisMode", "STANDALONE")
    require(summary, "oldBoot2BytecodeMajor", "52")
    require(summary, "newBoot2BytecodeMajor", "52")
    print("ER-512 Boot 2 evidence: Standalone upgrade/refresh/rollback matrix PASS")


def write_fixture(root, relative, values):
    path = root / relative
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("".join(f"{key}={value}\n" for key, value in values.items()), encoding="utf-8")


def self_test_fixture(root, consumer, args):
    stages = BOOT3_STAGES if consumer == "boot3" else BOOT2_STAGES
    topologies = TOPOLOGIES if consumer == "boot3" else (None,)
    assertions = BOOT3_ASSERTIONS if consumer == "boot3" else BOOT2_ASSERTIONS
    common = {
        "status": "PASS",
        "oldCommit": args.old_commit,
        "newCommit": args.new_commit,
        "oldRevision": args.old_revision,
        "newRevision": args.new_revision,
        "formatVersion": "1",
        "artifactKind": "GIT_REVISION_NOT_RELEASE",
    }
    common.update((assertion, "true") for assertion in assertions)
    for topology in topologies:
        for filename, (side, mode) in stages.items():
            values = {
                "status": "PASS",
                "side": side,
                "mode": mode,
                "revision": args.old_revision if side == "old" else args.new_revision,
                "commit": args.old_commit if side == "old" else args.new_commit,
                "formatVersion": "1",
            }
            if topology:
                values["realRedisMode"] = topology
                if mode.startswith("mixed-"):
                    if topology == "CLUSTER":
                        values["cacheReadiness"] = "PEER_READY_PLUS_REAL_INVALIDATION"
                    else:
                        values["cacheReadiness"] = "TWO_SUBSCRIBERS"
                        values["cacheSubscriptionSubscribers"] = "2"
            prefix = Path(topology) if topology else Path()
            write_fixture(root, prefix / "stages" / filename, values)
        summary = dict(common)
        if topology:
            summary["realRedisMode"] = topology
            summary["fixturesByteIdentical"] = "true"
            write_fixture(root, prefix / "stages" / "summary.properties", summary)
    if consumer == "boot3":
        common["topologyCount"] = "3"
        common["realRedisModes"] = ",".join(TOPOLOGIES)
        common["fixturesByteIdentical"] = "true"
        common.update((f"topology.{topology}.status", "PASS") for topology in TOPOLOGIES)
        write_fixture(root, Path("stages") / "summary.properties", common)
    else:
        common["realRedisMode"] = "STANDALONE"
        common["oldBoot2BytecodeMajor"] = "52"
        common["newBoot2BytecodeMajor"] = "52"
        write_fixture(root, Path("summary.properties"), common)


def expect_rejection(action):
    try:
        action()
    except SystemExit as error:
        if str(error).startswith("ER-512 evidence rejected:"):
            return
        raise
    raise AssertionError("Invalid ER-512 evidence was accepted")


def self_test():
    args = SimpleNamespace(old_commit="a" * 40, new_commit="b" * 40,
                           old_revision="old-revision", new_revision="new-revision")
    with tempfile.TemporaryDirectory(prefix="er512-evidence-test-") as temporary:
        root = Path(temporary)
        self_test_fixture(root / "valid-boot3", "boot3", args)
        verify_boot3(root / "valid-boot3", args)
        self_test_fixture(root / "valid-boot2", "boot2", args)
        verify_boot2(root / "valid-boot2", args)

        missing = root / "missing-stage"
        shutil.copytree(root / "valid-boot3", missing)
        (missing / "CLUSTER" / "stages" / "old-rollback.properties").unlink()
        expect_rejection(lambda: verify_boot3(missing, args))

        wrong = root / "wrong-revision"
        shutil.copytree(root / "valid-boot3", wrong)
        stage = wrong / "SENTINEL" / "stages" / "old-seed.properties"
        stage.write_text(stage.read_text(encoding="utf-8").replace("revision=old-revision",
                         "revision=" + args.new_revision), encoding="utf-8")
        expect_rejection(lambda: verify_boot3(wrong, args))

        missing_readiness = root / "missing-readiness"
        shutil.copytree(root / "valid-boot3", missing_readiness)
        stage = missing_readiness / "CLUSTER" / "stages" / "old-mixed-old.properties"
        stage.write_text("".join(line for line in stage.read_text(encoding="utf-8").splitlines(keepends=True)
                         if not line.startswith("cacheReadiness=")), encoding="utf-8")
        expect_rejection(lambda: verify_boot3(missing_readiness, args))

        false_assertion = root / "false-assertion"
        shutil.copytree(root / "valid-boot2", false_assertion)
        summary = false_assertion / "summary.properties"
        summary.write_text(summary.read_text(encoding="utf-8").replace("boot2ExpandContract=true",
                           "boot2ExpandContract=false"), encoding="utf-8")
        expect_rejection(lambda: verify_boot2(false_assertion, args))

        wrong_bytecode = root / "wrong-bytecode"
        shutil.copytree(root / "valid-boot2", wrong_bytecode)
        summary = wrong_bytecode / "summary.properties"
        summary.write_text(summary.read_text(encoding="utf-8").replace("oldBoot2BytecodeMajor=52",
                           "oldBoot2BytecodeMajor=61"), encoding="utf-8")
        expect_rejection(lambda: verify_boot2(wrong_bytecode, args))
    print("PASS: ER-512 evidence validator positive and fail-closed self-tests")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--self-test", action="store_true")
    parser.add_argument("--evidence-dir", type=Path)
    parser.add_argument("--consumer", choices=("boot2", "boot3"))
    parser.add_argument("--old-commit")
    parser.add_argument("--new-commit")
    parser.add_argument("--old-revision")
    parser.add_argument("--new-revision")
    args = parser.parse_args()
    if args.self_test:
        self_test()
        return
    for name in ("evidence_dir", "consumer", "old_commit", "new_commit", "old_revision", "new_revision"):
        if getattr(args, name) is None:
            parser.error("--" + name.replace("_", "-") + " is required unless --self-test is used")
    for name in ("old_commit", "new_commit"):
        if re.fullmatch(r"[0-9a-f]{40}", getattr(args, name)) is None:
            fail("--" + name.replace("_", "-") + " must be a lowercase 40-character commit")
    if args.old_commit == args.new_commit:
        fail("old and new commits must differ")
    root = args.evidence_dir.resolve()
    if not root.is_dir():
        fail("evidence directory does not exist")
    if args.consumer == "boot3":
        verify_boot3(root, args)
    else:
        verify_boot2(root, args)


if __name__ == "__main__":
    main()
