#!/usr/bin/env python3
"""THROWAWAY, branch claude/pack-drives only: never merge.

A real server, a real client and real key presses: one vehicle drives through a wood of leaves, over
open ground, with leaves on one side only, and against a trunk. Uses the drive test kept in the
Dynamic Immersive Vehicles repository, read only, and changes only the track and the foliage mod.
"""
import csv
import io
import json
import math
import os
import shutil
import sys
import time
import tomllib
import zipfile
from pathlib import Path

sys.path.insert(0, os.environ["DRIVE_TEST"])
import compare  # noqa: E402

OURS = Path(os.environ["OUR_JAR"]).resolve()
# How the leaves behave: the pack without any foliage mod, with today's Passable Foliage, with ours.
KINDS = ("solid", "passable", "ours")
compare.RUNS.update({f"{kind}-1": ("base", None) for kind in KINDS})
WOOD = (1010, 1070)
LANES = {"clear": 95, "wood": 130, "leftside": 165, "trunk": 200}
AIR = "--air" in sys.argv
WATER = os.environ.get("ON_WATER") == "1"
if WATER:  # a boat turns a little while it waits afloat, so its lanes are wide, and so is the wood
    LANES = {"clear": 105, "wood": 210}
if AIR:  # an aircraft only taxis: the leaves start 8 blocks before it, and there is no hard braking at speed
    WOOD = (996, 1030)
    logger = Path(os.environ["DRIVE_TEST"]) / "logger" / "QuadTrace.java"  # the checkout of this job only
    text = logger.read_text(encoding="utf-8")
    for old, new in (("flying <= 220 && !String.valueOf(System.getenv(\"TRY_NAME\")).startsWith(\"bell\") ? .4", "flying <= 400 ? .5"),
                     ("flying > 220 ? 1", "flying > 400 ? 1"), ("flying > 120 && flying <= 180 ? 20", "false ? 20"),
                     ("if (flying == 120) phase(\"taxi\", tick);", "if (flying == 100) phase(\"taxi-100\", tick);"),
                     ("if (flying == 180) phase(\"rudder-right\", tick);", "if (flying == 200) phase(\"taxi-200\", tick);"),
                     ("if (flying == 220) phase(\"straight\", tick);", "if (flying == 400) phase(\"taxi-400\", tick);"),
                     ("flying == 380", "flying == 560"), ("flying == 382", "flying == 562")):
        compare.require(text.count(old) == 1, f"the logger changed: {old}")
        text = text.replace(old, new)
    logger.write_text(text, encoding="utf-8")
# The logger asks for the parts of packs that aren't installed here, and the vehicle mod then throws.
fitter = Path(os.environ["DRIVE_TEST"]) / "logger" / "QuadTrace.java"
text = fitter.read_text(encoding="utf-8")
old = "var items = PackParser.getAllItemsForPack(pack, true);"
compare.require(text.count(old) == 1, "the logger changed its fitting")
fitter.write_text(text.replace(old, "java.util.Collection<AItemPack<?>> items; try { items = PackParser.getAllItemsForPack(pack, true); }"
                               " catch (NullPointerException absent) { continue; }"), encoding="utf-8")
if os.environ.get("ON_WATER") == "1":  # the packs leave starting a boat to a button in its panel: press it, and put it in gear
    text = fitter.read_text(encoding="utf-8")
    old = "        if (air) {\n"
    compare.require(text.count(old) == 1, "the logger changed its first step")
    fitter.write_text(text.replace(old, """        for (EntityVehicleF_Physics boat : WrapperWorld.getWrapperFor(event.getServer().overworld()).getEntitiesOfType(EntityVehicleF_Physics.class)) {
            for (PartEngine engine : boat.engines) {
                if (!engine.running && age > 60 && age % 100 == 0) {
                    say("BOAT starting an engine, running=" + engine.running + " rpm=" + engine.rpm + " in water=" + engine.isInLiquid() + " fuel=" + boat.fuelTank.getFluidLevel());
                    engine.autoStartEngine();
                    minecrafttransportsimulator.mcinterface.InterfaceManager.packetInterface.sendToAllClients(new minecrafttransportsimulator.packets.instances.PacketPartEngine(engine, minecrafttransportsimulator.packets.instances.PacketPartEngine.Signal.AS_ON));
                } else if (engine.running && engine.currentGearVar.currentValue < 1) {
                    engine.currentGearVar.setTo(1, true);
                }
            }
        }
""" + old), encoding="utf-8")
if any(name.startswith("bell") for name in sys.argv):  # it doesn't taxi: it stands in the leaves with its rotor turning
    WOOD = (975, 1030)
compare.SCENES.update({name: (x, (), False) for name, x in LANES.items()})


def track(server):
    server.run("forceload add 70 930 280 1140", r"chunks? in minecraft:overworld|Marked", 300)
    for corner in ("70 100 930", "280 100 1140", "70 100 1140", "280 100 930", "170 100 1030"):
        deadline = time.monotonic() + 400
        while server.run(f"execute if loaded {corner}", r"Test (passed|failed)").group(1) != "passed":
            compare.require(time.monotonic() < deadline, f"never generated {corner}")
            time.sleep(2)
    for x in range(75, 276, 67):
        for z in range(935, 1136, 67):
            box = f"{x} {{}} {z} {min(x + 66, 275)} {{}} {min(z + 66, 1135)}"
            server.run("fill " + box.format(160, 166) + " minecraft:air", r"Successfully filled|No blocks were filled", 60)
            server.run("fill " + box.format(159, 159) + " minecraft:stone", r"Successfully filled", 60)
    leaves = "minecraft:oak_leaves[persistent=true]"

    def fill(x0, x1, z0, z1, block):
        server.run(f"fill {x0} 160 {z0} {x1} 163 {z1} {block}", r"Successfully filled", 60)
    x, wide = LANES["wood"], 28 if WATER else 6
    fill(x - wide, x + wide, *WOOD, leaves)
    if WATER:
        server.run("forceload remove all", r"[Uu]nmarked|no longer|removed", 60)
        server.run("save-all flush", r"Saved the game", 300)
        return
    # Driving to higher z, higher x is on the left.
    x = LANES["leftside"]
    fill(x + 1, x + 7, *WOOD, leaves)
    x = LANES["trunk"]
    at = 1010 if AIR else 1035
    fill(x - 6, x + 6, at, at + 1, "minecraft:oak_log")
    server.run("forceload remove all", r"[Uu]nmarked|no longer|removed", 60)
    server.run("save-all flush", r"Saved the game", 300)


def keys(said):
    """Full throttle to one place, then no key at all: the same presses on every lane."""
    marks = compare.STATE["marks"]

    def last():
        return compare.rows()[-1]
    time.sleep(1)
    marks.append(("still", int(last()["tick"])))
    began = time.monotonic()
    compare.key("keydown", "w")
    try:
        while time.monotonic() - began < 14 and float(last()["z"]) < 1040:
            time.sleep(0.02)
    finally:
        compare.key("keyup", "w")
    said.append(f"throttle {time.monotonic() - began:.1f}s")
    marks.append(("throttle", int(last()["tick"])))
    time.sleep(3)
    marks.append(("coast", int(last()["tick"])))


def who_needs(mods, wanted):
    """Which of the pack's other mods, or mods inside them, name one of these as a dependency."""
    def look(name, data):
        with zipfile.ZipFile(data) as jar:
            for entry in jar.namelist():
                if entry.endswith("neoforge.mods.toml"):
                    said = tomllib.loads(jar.read(entry).decode("utf-8", "replace"))
                    for owner, needs in (said.get("dependencies") or {}).items():
                        for need in needs:
                            if need.get("modId") in wanted:
                                print("NEEDS", name, owner, json.dumps(need), flush=True)
                elif entry.endswith(".jar"):
                    look(f"{name} > {entry}", io.BytesIO(jar.read(entry)))
    jars = sorted(mods.glob("*.jar"))
    for path in jars:
        try:
            look(path.name, path)
        except (zipfile.BadZipFile, tomllib.TOMLDecodeError) as error:
            print("NEEDS unreadable", path.name, error, flush=True)
    print(f"NEEDS looked through {len(jars)} jars for {wanted}", flush=True)


if os.environ.get("ON_WATER") == "1":  # a boat: a canal three deep, and a dry pad to put it on that is flooded at the start
    on_ready = compare.client.drive_step

    def canal(server):
        track(server)
        server.run("forceload add 70 930 280 1140", r"chunks? in minecraft:overworld|Marked", 300)
        time.sleep(20)
        for x in LANES.values():
            for high, block in ((156, "stone"), (157, "water"), (158, "water"), (159, "water")):
                server.run(f"fill {x - 28} {high} 940 {x + 28} {high} 1130 minecraft:{block}", r"Successfully filled", 60)
            server.run(f"fill {x - 14} 157 968 {x + 14} 159 992 minecraft:stone", r"Successfully filled", 60)
        server.run("forceload remove all", r"[Uu]nmarked|no longer|removed", 60)
        server.run("save-all flush", r"Saved the game", 300)

    def launch(server, words):
        if words[0] == "READY":
            x = LANES[compare.STATE["scene"]]
            server.run(f"fill {x - 14} 157 968 {x + 14} 159 992 minecraft:water", r"Successfully filled", 60)
            time.sleep(6)
            print("AFLOAT", {k: compare.rows()[-1][k] for k in ("x", "y", "z", "rollDeg", "noseUp")}, flush=True)
        return on_ready(server, words)
    compare.client.drive_step = launch

original = compare.drive


def drive(name, base, work, vehicle, neoforge, project):
    kind = name.partition("@")[0].removesuffix("-1")
    compare.require(kind in KINDS, f"unknown run {name}")
    for mods in (base / "kept" / "mods", base / "client" / "mods"):
        store = base / "aside" / mods.parent.name
        store.mkdir(parents=True, exist_ok=True)
        for jar in [*mods.glob("PassableFoliage-*.jar"), *mods.glob("Kiwi-*.jar")]:
            shutil.move(jar, store / jar.name)
        if mods.parent.name not in compare.STATE.setdefault("scanned", set()):
            compare.STATE["scanned"].add(mods.parent.name)
            print("NEEDS in", mods.parent.name, flush=True)
            who_needs(mods, ("kiwi", "fabric_api_base"))
        (mods / OURS.name).unlink(missing_ok=True)
        if kind == "passable":
            found = [*store.glob("PassableFoliage-*.jar"), *store.glob("Kiwi-*.jar")]
            compare.require(len(found) == 2, f"Passable Foliage and Kiwi: {found}")
            for jar in found:
                shutil.copy(jar, mods)
        elif kind == "ours":
            shutil.copy(OURS, mods)
    print("LANE", name, "kind", kind, flush=True)
    result = original(name, base, work, vehicle, neoforge, project)
    folder = work / "logs" / name.replace("@", "-")
    loaded = compare.world.loaded_mods(folder, "server")
    compare.require(("dynamicfoliage" in loaded) == (kind == "ours"), f"{name}: our mod loaded: {'dynamicfoliage' in loaded}")
    compare.require(("passablefoliage" in loaded) == (kind == "passable"), f"{name}: Passable Foliage loaded")
    data = list(csv.DictReader((folder / "quad-trace.csv").open(encoding="utf-8")))
    nose = [row["noseUp"] for row in data if row["noseUp"] not in ("", "0")] or ["0"]
    used = ("tick", "x", "y", "z", "yaw", "rollDeg", "upY", "workMs")
    data = [{key: float(row[key]) for key in used} for row in data]
    speeds = [math.hypot(b["x"] - a["x"], b["z"] - a["z"]) * 20 for a, b in zip(data, data[4:])]
    speeds = [each / 4 for each in speeds]
    table = {}
    for z in range(986, 1100, 2 if AIR else 5):
        at = next((i for i, row in enumerate(data[4:]) if row["z"] >= z), None)
        if at is not None:
            table[z] = round(speeds[at], 2)
    jumps = [round(b - a, 3) for a, b in zip(speeds, speeds[1:])]
    print("FOLIAGE " + json.dumps({
        "run": name, "vehicle": vehicle, "speedByZ": table, "end": [round(data[-1][k], 2) for k in ("x", "y", "z", "yaw", "rollDeg")],
        "yawStart": round(data[0]["yaw"], 2), "highest": round(max(row["y"] for row in data) - data[0]["y"], 3),
        "worstJump": [min(jumps), max(jumps)], "minUp": min(row["upY"] for row in data),
        "noseUp": [min(float(r) for r in nose), max(float(r) for r in nose)],
        "travel": round(math.hypot(data[-1]["x"] - data[0]["x"], data[-1]["z"] - data[0]["z"]), 2), "workMs": round(sorted(row["workMs"] for row in data)[len(data) // 2], 2)}), flush=True)
    return result


compare.make_ground = canal if os.environ.get("ON_WATER") == "1" else track
compare.ramp_script = keys
compare.drive = drive
sys.exit(compare.main())
