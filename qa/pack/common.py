"""THROWAWAY, branch claude/pack-check only: never merge. Shared by the checks in the real Sickos pack.

Uses the Sickos repository's own scripts, read only: they install the exact pinned pack in a new
folder and run a server that only this machine can reach.
"""
import io
import json
import os
import re
import shutil
import sys
import zipfile
from pathlib import Path

sys.path.insert(0, os.environ["SICKOS_SCRIPTS"])
import prove_sickos_world as world  # noqa: E402
import sickos_pack  # noqa: E402
from active_suite import SuiteError, require  # noqa: E402,F401

OURS = Path(os.environ["OUR_JAR"]).resolve()
LEAVING = ("PassableFoliage-*.jar", "Kiwi-*.jar")
GONE = {"passablefoliage", "kiwi", "fabric_api_base"}
LEAF = "passablefoliage:leaf_walker"
UNKNOWN = (r"Server thread/INFO\].*(?:Unknown |<--\[HERE\]|Expected |Malformed|Can't |Could not|No entity|cannot|Invalid|not found|Found no)"
           r"|<--\[HERE\]")


def swap(root, store):
    """Take Passable Foliage and Kiwi out and put our mod in: what the later pin would do."""
    store.mkdir(parents=True, exist_ok=True)
    jars = [jar for name in LEAVING for jar in (root / "mods").glob(name)]
    require(len(jars) == 2, f"Passable Foliage and Kiwi: {jars}")
    for jar in jars:
        shutil.move(jar, store / jar.name)
    shutil.copy(OURS, root / "mods")


def expected(roster, swapped):
    ids = world.expected_mods(roster)
    require(GONE <= ids, f"the roster lacks {GONE - ids}")
    return (ids - GONE) | {"dynamicfoliage"} if swapped else ids


def check_mods(roster, logs, name, swapped):
    loaded, wanted = world.loaded_mods(logs, name), expected(roster, swapped)
    require(loaded == wanted, f"{name}: loaded mods differ: {sorted(loaded ^ wanted)}")
    print(f"OK    {name}: exactly the {len(wanted)} expected mods", flush=True)


def ask(server, command, pattern, timeout=60, must=True):
    answer = server.run(command, f"(?:{pattern})|{UNKNOWN}", timeout)
    good = re.search(pattern, answer.string)
    if must and not good:
        raise SuiteError(f"{command}: {answer.string.strip()}")
    return good


def tell(server, *commands):
    for command in commands:
        server.process.stdin.write(command + "\n")
    server.process.stdin.flush()


def who_needs_kiwi(folder, side):
    """Every jar, nested ones too: a declared dependency, or a class or setting that names Kiwi's code."""
    found, looked = [], 0

    def look(name, data):
        nonlocal looked
        looked += 1
        with zipfile.ZipFile(data) as jar:
            for entry in jar.namelist():
                said = jar.read(entry)
                if entry.endswith(".jar"):
                    look(f"{name} > {entry}", io.BytesIO(said))
                elif entry.endswith("mods.toml"):
                    text = said.decode("utf-8", "replace")
                    if re.search(r'modId\s*=\s*"(kiwi|fabric_api_base|passablefoliage)"', text):
                        found.append((name, entry))
                elif entry.endswith((".class", ".json", ".MF", ".cfg")) and re.search(rb"snownee[/.](kiwi|passablefoliage)|[\"']kiwi[\"':]|passablefoliage:", said):
                    found.append((name, entry))
    for path in sorted(folder.glob("*.jar")):
        look(path.name, path)
    owners = {}
    for name, entry in found:
        owners.setdefault(name, []).append(entry)
    print(f"KIWI {side}: {looked} jars, nested ones included; named by: " + json.dumps({k: [len(v), v[:3]] for k, v in owners.items()}), flush=True)
    return {name.split(" > ")[0] for name in owners}
