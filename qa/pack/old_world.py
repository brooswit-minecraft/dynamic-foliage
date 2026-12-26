#!/usr/bin/env python3
"""THROWAWAY: a world of the pack with Passable Foliage, a copy of it opened with our mod instead.

What becomes of gear with Passable Foliage's enchantment, wherever it can be; what a boat does in
leaves; whether the land keeps its leaves; and what happens when Passable Foliage comes back.
"""
import argparse
import collections
import json
import re
import shutil
import time
import zipfile
from pathlib import Path

import common
from common import LEAF, ask, require, sickos_pack, tell, world

BOOTS = 'minecraft:netherite_boots[enchantments={levels:{"%s":1}}]' % LEAF
BOTH = ('minecraft:diamond_boots[enchantments={levels:{"%s":1,"minecraft:protection":4}},damage=37,'
        "custom_name='\"Keep me\"']" % LEAF)
BOOK = 'minecraft:enchanted_book[stored_enchantments={levels:{"%s":1}}]' % LEAF
TWO = 'minecraft:enchanted_book[stored_enchantments={levels:{"%s":1,"minecraft:unbreaking":3}}]' % LEAF
ITEM = '{id:"minecraft:netherite_boots",count:1,components:{"minecraft:enchantments":{levels:{"%s":1}}}}' % LEAF
SELL = '{id:"minecraft:enchanted_book",count:1,components:{"minecraft:stored_enchantments":{levels:{"%s":1}}}}' % LEAF
HOLDERS = {
    "frame": 'minecraft:item_frame ~ ~ ~ {Tags:["frame"],Facing:1b,Fixed:1b,Item:%s}' % ITEM,
    "stand": 'minecraft:armor_stand ~ ~ ~ {Tags:["stand"],NoGravity:1b,ArmorItems:[%s,{},{},{}]}' % ITEM,
    "cow": 'minecraft:mule ~ ~ ~ {Tags:["cow"],NoAI:1b,PersistenceRequired:1b,Tame:1b,ChestedHorse:1b,Items:[{Slot:1b,id:"minecraft:diamond",count:3},'
           '{Slot:2b,%s]}' % ITEM[1:],
    "villager": 'minecraft:villager ~ ~ ~ {Tags:["villager"],NoAI:1b,VillagerData:{profession:"minecraft:librarian",level:5,type:"minecraft:plains"},'
                'Xp:300,Offers:{Recipes:[{buy:{id:"minecraft:emerald",count:5},sell:{id:"minecraft:bookshelf",count:1},maxUses:9},'
                '{buy:{id:"minecraft:emerald",count:7},sell:%s,maxUses:9}]}}' % SELL,
}
FIELDS = {"frame": "Item", "stand": "ArmorItems", "cow": "Items", "villager": "Offers"}
AREA = "0 0 111 111"
LEAVES = "minecraft:oak_leaves[persistent=true]"


def land(server):
    ask(server, f"forceload add {AREA}", r"chunks? in minecraft:overworld|Marked", 300)
    for corner in ("0 100 0", "111 100 0", "0 100 111", "111 100 111"):
        end = time.monotonic() + 400
        while ask(server, f"execute if loaded {corner}", r"Test (passed|failed)").group(1) != "passed":
            require(time.monotonic() < end, f"never generated {corner}")
            time.sleep(2)


def fill_up(server):
    """Boots, books and people with books, the way players leave them in a world."""
    tell(server, "gamerule doMobSpawning false")
    ask(server, "fill 36 299 36 60 299 60 minecraft:stone", "Successfully filled")
    ask(server, "setblock 40 300 40 minecraft:chest", world.CHANGED)
    for slot, item in enumerate((BOOTS, BOTH, BOOK, TWO, "minecraft:diamond 5")):
        ask(server, f"item replace block 40 300 40 container.{slot} with {item}", "Replaced a slot")
    ask(server, "setblock 42 300 40 minecraft:shulker_box", world.CHANGED)
    ask(server, f"item replace block 42 300 40 container.0 with {BOOTS}", "Replaced a slot")
    ask(server, "item replace block 42 300 40 container.1 with minecraft:emerald 7", "Replaced a slot")
    inner = ('minecraft:shulker_box[container=[{slot:0,item:%s},{slot:1,item:{id:"minecraft:gold_ingot",count:9}}]]' % ITEM)
    ask(server, f"item replace block 40 300 40 container.5 with {inner}", "Replaced a slot")
    for place, (tag, what) in enumerate(HOLDERS.items()):
        ask(server, f"execute positioned {44 + 3 * place}.5 300 44.5 run summon {what}", "Summoned new")
    ask(server, f"setblock 38 300 38 {LEAVES}", world.CHANGED)


def read(server):
    seen = {}
    for name, where in (("chest", "40 300 40"), ("shulker", "42 300 40")):
        seen[name] = ask(server, f"data get block {where} Items", r"block data: (.*)", must=False)
    for tag, field in FIELDS.items():
        end = time.monotonic() + 40
        while True:
            seen[tag] = ask(server, f"data get entity @e[tag={tag},limit=1] {field}", r"entity data: (.*)", must=False)
            if seen[tag] or time.monotonic() > end:
                break
            time.sleep(2)
    return {name: found.group(1).strip() if found else "NOTHING" for name, found in seen.items()}


def show(name, seen):
    for holder, said in seen.items():
        print(f"SEEN {name} {holder}: leaf_walker {said.count('leaf_walker')}x, boots {said.count('_boots')}x, books "
              f"{said.count('enchanted_book')}x | {said}", flush=True)


def boats(server, name):
    """A real boat pushed over blue ice, in the open, through leaves and against logs."""
    ask(server, "fill 60 299 64 111 299 100 minecraft:blue_ice", "Successfully filled|No blocks")
    ask(server, "fill 60 300 64 111 303 100 minecraft:air", "Successfully filled|No blocks")
    lanes = {"clear": (66, None), "leaves": (78, LEAVES), "logs": (90, "minecraft:oak_log")}
    for lane, (z, block) in lanes.items():
        if block:
            ask(server, f"fill 74 300 {z - 3} 84 302 {z + 3} {block}", "Successfully filled|No blocks")
        ask(server, 'summon minecraft:boat 66.5 300 %d.5 {Type:"oak",Tags:["%s"],Rotation:[-90f,0f],Motion:[0.4d,0d,0d]}' % (z, lane), "Summoned new")
    time.sleep(12)
    ends = {}
    for lane in lanes:
        found = ask(server, f"data get entity @e[tag={lane},limit=1] Pos", r"entity data: \[(.*)\]", must=False)
        ends[lane] = found.group(1) if found else "gone"
    print(f"BOATS {name}: started at x 66.5, leaves and logs from 74 to 85; ended at {json.dumps(ends)}", flush=True)
    tell(server, "kill @e[type=minecraft:boat]")


def leaves(folder):
    found = collections.Counter()
    for chunk in world.chunks(folder):
        if chunk.get("Status") == "minecraft:full" and 0 <= chunk["xPos"] <= 6 and 0 <= chunk["zPos"] <= 6:
            for section in chunk.get("sections", []):
                for entry in {e["Name"] for e in section.get("block_states", {}).get("palette", [])}:
                    if "leaves" in entry or not entry.startswith("minecraft:"):
                        found[entry] += 1
    return found


# Written for this test: only what the game needs to know an enchantment by that name. It does nothing.
KEPT = {"description": "Leaf Walker", "supported_items": "#minecraft:enchantable/foot_armor", "weight": 1, "max_level": 1,
        "min_cost": {"base": 10, "per_level_above_first": 0}, "max_cost": {"base": 40, "per_level_above_first": 0},
        "anvil_cost": 4, "slots": ["feet"]}


def run(root, logs, name, steps):
    log = world.boot(root, name, logs, steps)
    said = [line.strip()[:420] for line in log if "leaf_walker" in line and "entity data" not in line and "block data" not in line]
    print(f"LOG {name}: {len(said)} lines name the enchantment", flush=True)
    for line in said[:12]:
        print("LOG   " + line, flush=True)
    world.summarize_problems(log)


def main():
    parser = argparse.ArgumentParser()
    for name in ("work", "bootstrap", "installer"):
        parser.add_argument(f"--{name}", required=True, type=Path)
    args = parser.parse_args()
    roster, work = sickos_pack.load_roster(), args.work.resolve()
    old, logs = work / "old", work / "logs"
    logs.mkdir(parents=True)
    world.install(old, args.bootstrap.resolve(), args.installer.resolve(), "server")
    world.check_install(roster, old, "server")
    client = work / "client"
    world.install(client, args.bootstrap.resolve(), args.installer.resolve(), "client")
    world.check_install(roster, client, "client")
    named = common.who_needs_kiwi(old / "mods", "server") | common.who_needs_kiwi(client / "mods", "client")
    print("KIWI besides Passable Foliage and Kiwi itself:", sorted(n for n in named if not n.startswith(("PassableFoliage", "Kiwi"))), flush=True)
    for jar in (old / "mods").glob("PassableFoliage-*.jar"):
        with zipfile.ZipFile(jar) as pack:
            print("DATA " + " ".join(n for n in pack.namelist() if n.startswith("data/") and n.endswith(".json")), flush=True)
    print("VEHICLES (names only)", flush=True)
    for jar in sorted((old / "mods").glob("*.jar")):
        with zipfile.ZipFile(jar) as pack:
            cars = [n for n in pack.namelist() if "/vehicles/" in n and n.endswith(".json") and "jsondefs" in n]
            text = {n: pack.read(n).decode("utf-8-sig", "replace") for n in cars}
        if cars:
            kinds = {n.rsplit("/", 1)[1][:-5]: ("air" if re.search(r'"is(Aircraft|Blimp)"\s*:\s*true', t) else "trailer" if re.search(r'"isTrailer"\s*:\s*true', t) else "ground") for n, t in text.items()}
            floats = [n.rsplit("/", 1)[1][:-5] for n, t in text.items() if re.search(r'boat|ship|pontoon|float|jetski|hull', n + " " + " ".join(re.findall(r'"types"\s*:\s*\[([^\]]*)\]', t)), re.I)]
            print("VEHICLES", jar.name, collections.Counter(kinds.values()), "air:", [k for k, v in kinds.items() if v == "air"], "may float:", floats[:40], flush=True)
    world.install_neoforge(old, roster["pack"]["versions"]["neoforge"])
    world.write_preset(old, logs)

    kept = {}

    def before(server):
        land(server)
        fill_up(server)
        kept.update(read(server))
        show("before", kept)
        boats(server, "with Passable Foliage")
        ask(server, "save-all flush", "Saved the game", 180)
    run(old, logs, "before", before)
    common.check_mods(roster, logs, "before", False)
    require(all("leaf_walker" in said for said in kept.values()), "the old world lacks some of the gear")
    had = leaves(old / "world")

    new = work / "new"
    shutil.copytree(old, new)
    common.swap(new, work / "aside")
    common.swap(client, work / "aside-client")
    for side, folder in (("server with ours", new), ("client with ours", client)):
        common.who_needs_kiwi(folder / "mods", side)

    def after(server):
        time.sleep(5)
        show("after", read(server))
        boats(server, "with ours")
        ask(server, "save-all flush", "Saved the game", 180)
    run(new, logs, "after", after)
    common.check_mods(roster, logs, "after", True)
    run(new, logs, "after-restart", lambda server: (time.sleep(5), show("after-restart", read(server))))
    has = leaves(new / "world")
    print("LAND sections with leaves or modded blocks, before and after:", json.dumps({n: [had[n], has[n]] for n in sorted(had | has) if had[n] != has[n]}), flush=True)
    print("LAND leaves:", json.dumps({n: [had[n], has[n]] for n in sorted(had | has) if "leaves" in n}), flush=True)

    kind = work / "kind"  # the same swap, but our jar also names the enchantment
    shutil.copytree(old, kind)
    common.swap(kind, work / "aside-kind")
    with zipfile.ZipFile(kind / "mods" / common.OURS.name, "a") as jar:
        jar.writestr("data/passablefoliage/enchantment/leaf_walker.json", json.dumps(KEPT))

    def named(server):
        time.sleep(5)
        seen = read(server)
        show("name-kept", seen)
        same = {holder: seen[holder] == kept[holder] for holder in kept}
        print("NAME kept: gear exactly as before:", json.dumps(same), flush=True)
        ask(server, "save-all flush", "Saved the game", 180)
    run(kind, logs, "name-kept", named)
    run(kind, logs, "name-kept-restart", lambda server: (time.sleep(5), print("NAME after a restart:", json.dumps({
        holder: said.count("leaf_walker") for holder, said in read(server).items()}), flush=True)))

    back = work / "back"  # Passable Foliage put back into the world that ran without it
    shutil.copytree(new, back)
    (back / "mods" / common.OURS.name).unlink()
    for jar in (work / "aside").glob("*.jar"):
        shutil.copy(jar, back / "mods")
    run(back, logs, "put-back", lambda server: (time.sleep(5), show("put-back", read(server))))
    print("OK    finished", flush=True)


if __name__ == "__main__":
    main()
