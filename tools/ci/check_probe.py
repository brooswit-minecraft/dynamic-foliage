#!/usr/bin/env python3
"""Judges what the in-game checks measured.

    check_probe.py <log of a run with the mod on> <log with it switched off> <log without it>

Prints a table and ends with an error if anything is not as the README says.
"""
import json
import math
import re
import sys

LINE = re.compile(r"\[PROBE\] (\S+) ([\[{].*)$")


def read(path):
    found = {}
    with open(path, encoding="utf-8", errors="replace") as log:
        for line in log:
            match = LINE.search(line.rstrip())
            if match:
                found[match.group(1)] = json.loads(match.group(2))
    return found


failures = []


def check(what, good, figures=""):
    print(f"{'ok  ' if good else 'FAIL'} {what}: {figures}")
    if not good:
        failures.append(what)


class Lane:
    """Columns: moved x y z, velocity x y z, turning x y z, where the nose points x z."""

    def __init__(self, rows):
        self.rows = rows

    def column(self, index):
        return [row[index] for row in self.rows]

    def speed(self):
        return [math.hypot(row[3], row[5]) for row in self.rows]

    def nose(self):
        return math.atan2(-self.rows[-1][10], self.rows[-1][9])


def largest_step(values):
    return max(abs(b - a) for a, b in zip(values, values[1:]))


def difference(one, other):
    return max(abs(a - b) for left, right in zip(one.rows, other.rows) for a, b in zip(left, right))


def lanes(run, kind="lane."):
    return {name[len(kind):]: Lane(rows) for name, rows in run.items() if name.startswith(kind)}


on, off, absent = (read(path) for path in sys.argv[1:4])
l_on, l_off, l_absent = lanes(on), lanes(off), lanes(absent)

print("== Moving bodies, mod on ==")
air, leaves = l_on["air"], l_on["leaves"]
print(f"     speed after 1.5 s: air {air.speed()[-1]:.3f}, leaves {leaves.speed()[-1]:.3f}, "
      f"fast air {l_on['airFast'].speed()[-1]:.3f}, fast leaves {l_on['leavesFast'].speed()[-1]:.3f} blocks/s")
check("a body goes on through leaves", leaves.column(0)[-1] > 0.75 * air.column(0)[-1],
      f"{leaves.column(0)[-1]:.2f} of {air.column(0)[-1]:.2f} blocks")
check("leaves slow it a little", 0.02 < 1 - leaves.speed()[-1] / air.speed()[-1] < 0.3,
      f"{100 * (1 - leaves.speed()[-1] / air.speed()[-1]):.1f}%")
check("drag has no jolt", largest_step(leaves.speed()) <= largest_step(air.speed()) + 1.5 / 20 + 0.01,
      f"largest change in a tick {largest_step(leaves.speed()):.4f}, in air {largest_step(air.speed()):.4f}")
check("a fast body has no jolt either", largest_step(l_on["leavesFast"].speed()) <= largest_step(l_on["airFast"].speed()) + 1.5 / 20 + 0.02,
      f"{largest_step(l_on['leavesFast'].speed()):.4f}, in air {largest_step(l_on['airFast'].speed()):.4f}")
check("leaves never speed it up", all(a >= b - 0.001 for a, b in zip(air.speed(), leaves.speed())))
check("leaves beside it do nothing", difference(air, l_on["beside"]) < 0.001, f"{difference(air, l_on['beside']):.6f}")
check("a trunk stops it", l_on["trunk"].column(0)[-1] < 5.0, f"{l_on['trunk'].column(0)[-1]:.2f} blocks")
left, right = l_on["left"].nose(), l_on["right"].nose()
check("leaves on the left turn it left", left > 0.005, f"{math.degrees(left):.2f} degrees")
check("leaves on the right turn it right", right < -0.005, f"{math.degrees(right):.2f} degrees")
check("both sides alike", abs(left + right) < 0.25 * abs(left), f"{math.degrees(left):.2f} and {math.degrees(right):.2f}")
check("full leaves don't turn it", abs(leaves.nose()) < 0.2 * abs(left), f"{math.degrees(leaves.nose()):.3f} degrees")
turned = l_on["leftTurned"].nose() - l_on["airTurned"].nose()
check("a body that sits askew turns left too", turned > 0.005, f"{math.degrees(turned):.2f} degrees")
spin_air, spin_leaves = l_on["airSpin"].column(7)[-1], l_on["leavesSpin"].column(7)[-1]
check("leaves slow a turning body", 0.02 < 1 - spin_leaves / spin_air < 0.5, f"{spin_air:.3f} in air, {spin_leaves:.3f} in leaves")
rest = max(abs(a - b) for a, b in zip(l_on["restAir"].rows[-1][:3], l_on["restLeaves"].rows[-1][:3]))
check("leaves don't move a body at rest", rest < 0.002, f"{rest:.6f} blocks")
check("a body falls through a roof of leaves", l_on["dropLeaves"].column(1)[-1] < -5.0, f"{l_on['dropLeaves'].column(1)[-1]:.2f} blocks")

print("== Structures made of blocks, mod on ==")
s_on, s_off, s_absent = (lanes(run, "structure.") for run in (on, off, absent))
s_air, s_leaves, s_half = s_on["dropAir"], s_on["dropLeaves"], s_on["dropHalf"]
fall_air, fall_leaves = -s_air.column(4)[-1], -s_leaves.column(4)[-1]
check("a structure falls through leaves, a little slower", 0.01 < 1 - fall_leaves / fall_air < 0.3,
      f"{fall_air:.3f} blocks/s in air, {fall_leaves:.3f} in leaves")
check("no jolt", largest_step(s_leaves.column(4)) <= largest_step(s_air.column(4)) + 1.5 / 20 + 0.02,
      f"largest change in a tick {largest_step(s_leaves.column(4)):.4f}, in air {largest_step(s_air.column(4)):.4f}")
check("leaves under one half tip it towards the other", s_half.column(9)[-1] > 0.002,
      f"leaning {math.degrees(math.asin(s_half.column(9)[-1])):.2f} degrees")
check("leaves under all of it don't", abs(s_leaves.column(9)[-1]) < 0.2 * abs(s_half.column(9)[-1]),
      f"{math.degrees(math.asin(s_leaves.column(9)[-1])):.3f} degrees")
check("logs stop it", s_on["dropLogs"].column(1)[-1] > -7.0, f"{s_on['dropLogs'].column(1)[-1]:.2f} blocks")
check("leaves don't move a structure at rest", difference(s_on["restAir"], s_on["restLeaves"]) < 0.02,
      f"{difference(s_on['restAir'], s_on['restLeaves']):.6f}")

print("== A structure whose land is unloaded and loaded again, mod on ==")
start = on["reload.start"]
known = lambda state: {key: state["mod"][key] for key in ("structures", "chunks", "blocks", "unread", "waitingChunks")}
check("every block of it is known", known(start) == {"structures": 1, "chunks": start["plots"], "blocks": 1600, "unread": 0, "waitingChunks": 0},
      f"{start['plots']} chunks there, {known(start)}")
for name, state in on.items():
    if re.fullmatch(r"reload\.\d+\.(away|back)", name):
        print(f"     {name} ({state['kind']} of its land): {state['loads']} chunks reported as loaded, {state['unloads']} as unloaded, "
              f"{state['sameChunkAgain']} of them seen before, old body removed: {state['oldBodyRemoved']}")
        if name.endswith("back"):
            check(f"{name}: the same as at the start", known(state) == known(start), known(state))
        else:
            check(f"{name}: Sable lets go of it, and nothing of it is kept", state["oldBodyRemoved"] and not any(known(state).values())
                  and state["mod"]["bodies"] == 0, known(state))
check("it went and came back five times", sum(name.startswith("reload.") for name in on) == 12)
check("switched off, nothing is followed at all", not off["reload.4.back"]["mod"] and not absent["reload.4.back"]["mod"])
print("== Every third chunk of it is reported as gone, which Sable 2.0.7 never does by itself, mod on ==")
for moment in ("running", "frozen", "unread"):
    gone, later, back = (on[f"partial.{moment}.{part}"] for part in ("gone", "later", "back"))
    left = {"structures": 1, "chunks": start["plots"] - gone["chunksGone"], "blocks": 1600 - gone["blocksGone"], "waitingChunks": 0}
    seen = [{key: state["mod"][key] for key in left} for state in (gone, later)]
    check(f"{moment}: let go of in the same tick, and it stays so", gone["chunksGone"] >= 5 and gone["blocksGone"] > 0 and seen == [left, left],
          f"{gone['chunksGone']} chunks with {gone['blocksGone']} blocks gone, known: {seen}")
    check(f"{moment}: the game stood still only when it should", gone["frozen"] == later["frozen"] == (moment == "frozen") and not back["frozen"])
    check(f"{moment}: the same as at the start when they are back", known(back) == known(start), known(back))
push = on["reload.push"]
check("leaves slow it after all that", push["slowed"] == 1, push)
check("no force once its chunks are gone, and again when they are back", push["slowedWithoutChunks"] == 0 and push["slowedAgain"] == 1, push)

print("== Switched off, against a run without the mod ==")
for name in sorted(l_absent):
    gap = difference(l_off[name], l_absent[name])
    # Bodies that hit something bounce a little differently from run to run.
    limit = 0.001 if name in ("air", "airFast", "airTurned", "airSpin", "beside") else 0.25
    check(f"{name} is the same", gap < limit, f"largest difference {gap:.6f}")
for name in sorted(s_absent):
    gap = difference(s_off[name], s_absent[name])
    check(f"structure {name} is the same", gap < (0.001 if name == "dropAir" else 0.25), f"largest difference {gap:.6f}")
check("block rules are the same", off["rules"] == absent["rules"], off["rules"])
check("sight and blasts are the same", off["sight"] == absent["sight"], off["sight"])

print("== Creatures and block rules, mod on ==")
print("     on    ", on["rules"])
print("     absent", absent["rules"])
check("only the solid shape changed", {k for k in on["rules"] if on["rules"][k] != absent["rules"][k]} == {"collision"})
check("mobs see through leaves as much as before", on["sight"] == absent["sight"], f"{on['sight']} / {absent['sight']}")
for name in ("pig", "item", "sand", "zombie"):
    through, solid, plain = (on[f"creature.{name}{roof}"]["y"] for roof in ("Leaves", "Glass", "Open"))
    stopped = absent[f"creature.{name}Leaves"]["y"]
    check(f"{name} falls through leaves, not through glass", through < 1.5 and solid > 3.5 and stopped > 3.5,
          f"leaves {through}, glass {solid}, open {plain}, leaves without the mod {stopped}")
stand = on["standing"]
check("boots with the old enchantment hold their wearer on leaves", on["creature.boots"]["y"] > 6.9 and on["creature.zombieLeaves"]["y"] < 1.5,
      f"boots {on['creature.boots']['y']}, bare feet {on['creature.zombieLeaves']['y']}")
check("sneaking lets the wearer down", on["creature.bootsSneaking"]["y"] < 1.5, on["creature.bootsSneaking"]["y"])
check("a wearer in a long fall goes through, and lives", on["creature.bootsLongFall"]["y"] < 1.5 and on["creature.bootsLongFall"]["alive"],
      on["creature.bootsLongFall"])
check("only from above, and only with the boots", [key for key in stand if stand[key]] == ["enchanted", "bootsAbove"], stand)
check("an old book goes on boots at an anvil", "iron_boots" in on["anvil"]["made"] and "leaf_walker" in on["anvil"]["enchantments"]
      and not on["anvil"]["bookLeft"] and "boots" not in absent["anvil"]["made"], on["anvil"])
check("without the mod the game knows no such enchantment", not absent["standing"]["enchanted"])
check("switched off, leaves are solid for everybody", all(off["standing"].values()), off["standing"])
check("an arrow flies through leaves", on["creature.arrow"]["x"] > 10 and absent["creature.arrow"]["x"] < 7,
      f"{on['creature.arrow']['x']}, without the mod {absent['creature.arrow']['x']}")
check("falling through leaves hurts less than open air", on["creature.pigLeaves"]["health"] >= on["creature.pigOpen"]["health"],
      f"{on['creature.pigLeaves']['health']} and {on['creature.pigOpen']['health']}")
check("no block changed and no chunk was loaded",
      on["land"]["same"] and on["land"]["chunksAfter"] <= on["land"]["chunksBefore"], on["land"])

if failures:
    print(f"::error::{len(failures)} not as they should be: {'; '.join(failures)}")
    sys.exit(1)
