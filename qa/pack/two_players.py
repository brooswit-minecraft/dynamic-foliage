#!/usr/bin/env python3
"""THROWAWAY: two real clients with the whole pack and our mod, in a new world or in one that ran Passable Foliage."""
import argparse
import csv
import json
import os
import re
import shutil
import signal
import subprocess
import time
from pathlib import Path

import common
from common import LEAF, ask, require, sickos_pack, tell, world

HERE = Path(__file__).resolve().parent
NAMES = ("Walker", "Watcher")
OPTIONS = ("onboardAccessibility:false\nrenderDistance:4\nsimulationDistance:5\nmaxFps:15\ngraphicsMode:0\n"
           "pauseOnLostFocus:false\ntutorialStep:none\njoinedFirstServer:true\nskipMultiplayerWarning:true\nsoundCategory_master:0.0\n")
BOOTS = 'minecraft:netherite_boots[enchantments={levels:{"%s":1}}]' % LEAF
BOOK = 'minecraft:enchanted_book[stored_enchantments={levels:{"%s":1}}]' % LEAF


class Client:
    def __init__(self, name, game, project, neoforge, log):
        self.name, self.game, self.log = name, game, log
        for made in ("order.txt", "seen.csv", "mods.json", "anvil.txt"):
            (game / made).unlink(missing_ok=True)
        self.out = log.open("w", encoding="utf-8")
        self.process = subprocess.Popen(
            ["gradle", "-p", str(project), "runClient", "--no-daemon", f"-PneoVersion={neoforge}", f"-PgameDir={game}",
             f"-Pjoin=127.0.0.1:{world.PORT}", f"-Pplayer={name}"],
            stdin=subprocess.DEVNULL, stdout=self.out, stderr=subprocess.STDOUT, start_new_session=True)

    def order(self, text):
        (self.game / "order.tmp").write_text(text, encoding="utf-8")
        os.replace(self.game / "order.tmp", self.game / "order.txt")

    def rows(self):
        path = self.game / "seen.csv"
        return list(csv.reader(path.read_text(encoding="utf-8").split("\n")[:-1])) if path.is_file() else []

    def kill(self):
        if self.process.poll() is None:
            os.killpg(self.process.pid, signal.SIGKILL)
            self.process.wait()
        self.out.close()


def join(server, clients, made):
    for name in NAMES:
        clients[name] = made(name)
        server.expect(rf"{name} joined the game", 900, f"{name} to join")
        end = time.monotonic() + 300
        while not clients[name].rows():
            require(time.monotonic() < end and clients[name].process.poll() is None, f"{name} never drew the world")
            time.sleep(1)
        print(f"OK    {name} joined and draws the world", flush=True)
        print(f"AT    {name} at {place(server, name)}, health and falling", ask(server, f"data get entity {name} Health", r"entity data: (.*)").group(1),
              ask(server, f"data get entity {name} FallDistance", r"entity data: (.*)").group(1), flush=True)


def leave(server, clients):
    for client in clients.values():
        client.order("quit")
    for name, client in clients.items():
        client.process.wait(timeout=180)
        require(client.process.returncode == 0, f"{name} ended with code {client.process.returncode}")


def place(server, name):
    return [float(v.strip().rstrip("d")) for v in ask(server, f"data get entity {name} Pos", r"entity data: \[(.*)\]").group(1).split(",")]


def gear(server, kept=False):
    for field in ("Inventory", "EnderItems"):
        said = ask(server, f"data get entity Walker {field}", r"entity data: (.*)").group(1)
        for item in re.split(r"(?<=\}), (?=\{)", said):
            if "boots" in item or "enchanted_book" in item or "diamond" in item:
                print(f"GEAR {field}: {item[:300]}", flush=True)
        print(f"GEAR {field}: leaf_walker {said.count('leaf_walker')}x, boots {said.count('_boots')}x, books {said.count('enchanted_book')}x", flush=True)
        require(not kept or said.count("leaf_walker") == {"Inventory": 2, "EnderItems": 1}[field], f"{field} lost the enchantment")


def lanes(server):
    ask(server, "forceload add 32 0 63 47", r"chunks? in minecraft:overworld|Marked", 300)
    for corner in ("32 100 0", "63 100 47"):
        end = time.monotonic() + 300
        while ask(server, f"execute if loaded {corner}", r"Test (passed|failed)").group(1) != "passed":
            require(time.monotonic() < end, f"never generated {corner}")
            time.sleep(2)
    ask(server, "fill 34 299 2 62 299 40 minecraft:bedrock", "Successfully filled")
    ask(server, "fill 34 300 2 62 305 40 minecraft:air", "Successfully filled|No blocks")
    ask(server, "fill 38 300 14 42 302 20 minecraft:oak_leaves[persistent=true]", "Successfully filled")
    ask(server, "fill 38 300 26 42 302 26 minecraft:stone", "Successfully filled")


def walk(server, clients, when):
    """The walker holds the real forward key through seven blocks of leaves, up to a stone wall."""
    tell(server, "gamemode survival Walker", "gamemode creative Watcher", "gamerule doDaylightCycle false", "time set 6000", "gamerule doMobSpawning false")
    ask(server, "tp Walker 40.5 300 8.5 0 0", "Teleported")
    ask(server, "tp Watcher 50.5 300 18.5 90 0", "Teleported")
    time.sleep(8)
    start = place(server, "Walker")
    marks = {name: len(client.rows()) for name, client in clients.items()}
    clients["Walker"].order("walk 260")
    time.sleep(20)
    end = place(server, "Walker")
    views = {}
    for name, client in clients.items():
        rows = client.rows()[marks[name]:]
        views[name] = max(float(row[2]) for row in rows if row[1] == "Walker")
        print(f"VIEW {when} {name}: " + " ".join(f"{row[0]}:{float(row[2]):.2f}" for row in rows if row[1] == "Walker")[:900], flush=True)
    print(f"WALK {when}: the server had the walker at z {start[2]:.2f}, then {end[2]:.2f}; furthest seen by " + json.dumps(views), flush=True)
    for view in (end[2], *views.values()):
        require(25.5 < view < 25.8, f"{when}: the walker got to {view}, not through the leaves to the stone at 26")
    print(f"OK    {when}: both players saw the same walk through the leaves, up to the stone", flush=True)


def stand(server, clients, when):
    """A real player set down over the leaves: held up by the old boots, let through by plain ones."""
    if ask(server, "data get entity Walker Inventory", r"entity data: (.*)").group(1).count("netherite_boots") == 0:
        ask(server, f"item replace entity Walker armor.feet with {BOOTS}", "Replaced a slot")
    heights, seen = {}, {}
    for boots in ("old", "plain", "old again"):
        if boots != "old":
            item = "minecraft:netherite_boots" if boots == "plain" else BOOTS
            ask(server, f"item replace entity Walker armor.feet with {item}", "Replaced a slot")
        ask(server, "tp Walker 40.5 304.5 17.5 0 0", "Teleported")
        time.sleep(8)
        heights[boots] = place(server, "Walker")[1]
    print(f"STAND {when}: leaves from 300 to 303, the walker ended at " + json.dumps(heights), flush=True)
    require(heights["old"] == heights["old again"] == 303 and heights["plain"] == 300, f"{when}: {heights}")
    print(f"OK    {when}: the old boots hold a real player on the leaves, plain ones don't", flush=True)


def anvil(server, clients):
    """A real player at a real anvil puts the old world's book on boots, and stands on leaves in them."""
    ask(server, "setblock 44 300 8 minecraft:anvil", "Changed the block")
    ask(server, 'item replace entity Walker hotbar.0 with minecraft:netherite_boots[enchantments={levels:{"minecraft:protection":2}}]', "Replaced a slot")
    tell(server, "xp set Walker 30 levels", "gamemode survival Walker")
    ask(server, "tp Walker 42.5 300 8.5 -90 30", "Teleported")
    time.sleep(4)
    clients["Walker"].order("anvil 44 300 8")
    told, end = clients["Walker"].game / "anvil.txt", time.monotonic() + 90
    while not told.is_file():
        require(time.monotonic() < end, "nothing came of the anvil")
        time.sleep(1)
    time.sleep(2)
    print("ANVIL the player's screen:", told.read_text(encoding="utf-8"), flush=True)
    has = ask(server, "data get entity Walker Inventory", r"entity data: (.*)").group(1)
    made = [item for item in re.split(r"(?<=\}), (?=\{)", has) if "leaf_walker" in item and "protection" in item]
    print("ANVIL the server has:", made, "levels left", ask(server, "xp query Walker levels", r"has (\d+) experience").group(1), flush=True)
    require(len(made) == 1 and "enchanted_book" not in has, f"the anvil made {made} of {has}")
    slot = int(re.search(r"Slot: (\d+)b", made[0]).group(1))
    slot = f"hotbar.{slot}" if slot < 9 else f"inventory.{slot - 9}"
    ask(server, f"item replace entity Walker armor.feet from entity Walker {slot}", "Replaced a slot")
    ask(server, "tp Walker 40.5 304.5 17.5 0 0", "Teleported")
    time.sleep(8)
    height = place(server, "Walker")[1]
    require(height == 303, f"those boots let the player down to {height}")
    print("OK    the old world's book went on boots at an anvil, and they hold the player on the leaves", flush=True)


def falls(server, when):
    """Where a real player with the old boots ends after a fall on three layers of leaves, and what it costs."""
    tell(server, "gamemode survival Walker", "gamerule naturalRegeneration false", "attribute Walker minecraft:generic.max_health base set 200")
    for item, name in ((BOOTS, "old boots"), ("minecraft:netherite_boots", "plain boots")):
        ask(server, f"item replace entity Walker armor.feet with {item}", "Replaced a slot")
        for height in (1, 2, 3, 4, 5, 6, 8, 11, 16, 24):
            tell(server, "effect give Walker minecraft:instant_health 1 10 true")
            time.sleep(2)
            ask(server, f"tp Walker 40.5 {303 + height} 17.5 0 0", "Teleported")
            time.sleep(5)
            at = place(server, "Walker")
            health = ask(server, "data get entity Walker Health", r"entity data: ([\d.]+)").group(1)
            print(f"FALL {when} {name}: {height} blocks above the leaves, ended at y {at[1]:.2f}, lost {200 - float(health):.2f}", flush=True)
    tell(server, "attribute Walker minecraft:generic.max_health base set 20", "gamerule naturalRegeneration true")


def main():
    parser = argparse.ArgumentParser()
    for name in ("work", "bootstrap", "installer"):
        parser.add_argument(f"--{name}", required=True, type=Path)
    parser.add_argument("--world", required=True, choices=("new", "existing"))
    args = parser.parse_args()
    roster, work = sickos_pack.load_roster(), args.work.resolve()
    neoforge, logs, root = roster["pack"]["versions"]["neoforge"], work / "logs", work / "server"
    logs.mkdir(parents=True)
    world.install(root, args.bootstrap.resolve(), args.installer.resolve(), "server")
    world.check_install(roster, root, "server")
    games = {}
    for name in NAMES:
        games[name] = work / name
        world.install(games[name], args.bootstrap.resolve(), args.installer.resolve(), "client")
        world.check_install(roster, games[name], "client")
        (games[name] / "options.txt").write_text(OPTIONS, encoding="utf-8")
        shutil.copytree(HERE / "probe", work / f"probe-{name}")
    world.install_neoforge(root, neoforge)
    (root / "user_jvm_args.txt").write_text("-Xmx4G\n")

    def session(when, steps):
        clients = {}

        def play(server):
            try:
                join(server, clients, lambda name: Client(name, games[name], work / f"probe-{name}", neoforge, logs / f"{when}-{name}.log"))
                print("PLAYERS", ask(server, "list", r"There are .*").group(0), flush=True)
                steps(server, clients)
                leave(server, clients)
            except Exception:
                for name, client in clients.items():
                    seen = [row for row in client.rows() if row[1] == "Walker"]
                    print(f"SEEN by {name}: " + " ".join(f"{row[0]}:{row[4]}" for row in seen[:60] + seen[-60:]), flush=True)
                    lines = (logs / f"{when}-{name}.log").read_text(encoding="utf-8", errors="replace").splitlines()
                    print(f"--- {name}\n" + "\n".join(line[:260] for line in [x for x in lines if "/ERROR]" in x or "/FATAL]" in x or "error:" in x][-25:] + lines[-25:]), flush=True)
                for path in root.glob("logs/latest.log"):
                    lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
                    print("--- server\n" + "\n".join(line[:260] for line in lines if re.search(r"Walker|Can't keep up", line))[-9000:], flush=True)
                raise
            finally:
                for client in clients.values():
                    client.kill()
        log = world.boot(root, when, logs, play)
        world.summarize_problems(log)
        for line in [line for line in log if re.search(r"moved (wrongly|too quickly)|lost connection|leaf_walker", line) and "entity data" not in line][:20]:
            print("NOTE  " + line.strip()[:300], flush=True)
        swapped = not list((root / "mods").glob(common.LEAVING[0]))
        common.check_mods(roster, logs, when, swapped)
        for name in NAMES:
            mods = set(json.loads((games[name] / "mods.json").read_text(encoding="utf-8"))) - {"packprobe"}
            require(common.GONE.isdisjoint(mods) if swapped else common.GONE <= mods, f"{name}: {sorted(mods & common.GONE)}")
            require(("dynamicfoliage" in mods) == swapped, f"{name}: our mod")
            print(f"OK    {when}: {name} ran {len(mods)} mods", flush=True)

    if args.world == "existing":
        world.write_preset(root, logs)

        def dress(server, clients):
            lanes(server)
            walk(server, clients, "Passable Foliage")
            falls(server, "Passable Foliage")
            for slot, item in (("armor.feet", BOOTS), ("inventory.0", BOOK), ("inventory.1", "minecraft:diamond 5"), ("enderchest.0", BOOTS), ("enderchest.1", "minecraft:diamond 6")):
                ask(server, f"item replace entity Walker {slot} with {item}", "Replaced a slot")
            gear(server)
        session("before", dress)
        for folder in (root, *games.values()):
            common.swap(folder, work / "aside" / folder.name)
    else:
        for folder in (root, *games.values()):
            common.swap(folder, work / "aside" / folder.name)
        world.write_preset(root, logs)

    def after(server, clients):
        if args.world == "existing":
            gear(server, True)
        else:
            lanes(server)
        walk(server, clients, "ours")
        stand(server, clients, "ours")
        if args.world == "existing":
            anvil(server, clients)
        falls(server, "ours")
        ask(server, f"item replace entity Walker armor.feet with {BOOTS}", "Replaced a slot")
        print("AT    the end:", place(server, "Walker"), flush=True)
    session("ours", after)
    session("ours-again", lambda server, clients: (gear(server, True) if args.world == "existing" else None, walk(server, clients, "ours after a restart")))
    print(f"OK    two players in {'an existing' if args.world == 'existing' else 'a new'} world", flush=True)


if __name__ == "__main__":
    main()
