# Dynamic Foliage

A NeoForge 1.21.1 mod for servers and clients.

- Everything passes through leaves: players, mobs, items, arrows, falling blocks and vehicles.
- Moving [Sable](https://github.com/ryanhcode/sable) bodies feel a light drag where they really touch the
  leaves. Leaves on one side of a floating or falling body turn it to that side; a car on its wheels is slowed but
  keeps its heading.

[Releases](https://github.com/brooswit-minecraft/dynamic-foliage/releases) are on GitHub only. What is in each: [CHANGELOG.md](CHANGELOG.md).

## Needs

| | |
| --- | --- |
| NeoForge | 21.1.250 or newer, for Minecraft 1.21.1 |
| Sable | 2.0.7 up to, but not including, 2.1. **Required**: without it the game says so and doesn't start. |
| Sable Companion | 1.6, which comes inside Sable |
| Sickos Observability | Optional. See below. |

Install the same version on the server and on every client.

## What changes, and what doesn't

Only the solid shape of the tagged blocks goes away. They can still be aimed at, broken, placed on, burnt and
sheared. Snow stays on them, vines hold on to them, water doesn't run through them, mobs don't see through
them, and they shield from explosions, all as before.

Creatures are slowed a little inside leaves and fall more softly.

Boots with the enchantment `passablefoliage:leaf_walker` hold their wearer on top of foliage. Sneaking lets them down, and
after a fall of more than about 5 blocks they go through and the leaves break the fall, as without the boots.
It is here for worlds that had Passable Foliage: its items keep the enchantment, which the game would otherwise drop for
good. This mod adds no way to find or make new ones.

Two block tags say which blocks take part. Data packs can change both:

- `dynamicfoliage:passable`, what can be passed through. At first `#minecraft:leaves`.
- `dynamicfoliage:drag`, what slows Sable bodies. At first the same blocks. Only passable blocks count.

## The drag

Once a tick the server looks at each moving Sable body, takes evenly spread points inside it and finds the ones that
lie in foliage right now. Every such point is pushed against its own movement, turning included, in proportion
to its speed. The pushes of one body are added up and handed to Sable as one impulse, so a point never counts twice.

- The more of the body is in the leaves, the stronger the drag.
- A body that stands still, or that isn't touching foliage, gets nothing.
- The sum has a limit, and can never turn a movement round.
- The work of a tick has limits, however many or big the bodies are. What doesn't fit has its turn in the next tick.
- No block is changed, no chunk is loaded, and clients calculate nothing: they see the server's result.

## Settings

In the world's `serverconfig/dynamicfoliage-server.toml`. All but `enabled` work at once after a change.

| Setting | At first | |
| --- | --- | --- |
| `enabled` | `true` | Off means the game behaves as if the mod weren't there. Needs a restart. |
| `creatures.playersOnly` | `false` | Only players are slowed. Everything passes through either way. |
| `creatures.horizontalSpeed` | `0.85` | What is left of a creature's sideways speed each tick |
| `creatures.fallingSpeed` | `0.9` | The same for falling |
| `creatures.fallDistance` | `0.8` | The same for the height that counts for fall damage |
| `drag.enabled` | `true` | |
| `drag.ratePerSecond` | `0.15` | A body wholly in leaves loses about this share of its speed a second. |
| `drag.maxDeceleration` | `1.5` | The most the drag may slow a body, in blocks per second, each second |
| `drag.maxAngularAcceleration` | `1.5` | The most it may turn a body, in radians per second, each second |
| `drag.minContactSpeed` | `0.05` | Slower points, in blocks per second, get no drag. |
| `drag.maxPointsPerBody` | `256` | |
| `drag.maxPointsPerTick` | `16384` | The work for all bodies of one dimension: points tested plus chunk sections looked at. Bodies left out come first in the next tick. |
| `drag.maxStructureBlocksPerTick` | `32768` | The work on structures that appeared or changed, in one dimension: blocks read, sections passed over and points chosen. The rest follows in the next ticks, structures taking turns. |

The drag's strength is a first guess to be felt out in play: light enough that a car keeps driving, strong enough to notice.

## Sickos Observability

If [Sickos Observability](https://github.com/brooswit-minecraft/sickos-observability) is installed **and** switched on,
the mod hands it five totals once a second: points in foliage, bodies slowed, the time to find them, the time to
push them, and how much was left for the next tick because a limit was reached. No positions, no names, nothing for a single body. If it is absent or off,
nothing is measured, and this mod itself never opens a connection.

## Known limits

- Foliage counts when it stands in the world. Leaves that are part of a moving structure don't slow other bodies.
- Drag works on Sable's box bodies and block structures. Ropes and other kinds of bodies feel none.
- Foliage counts as a whole block, whatever its shape.
- Sable remembers the shape of the land it has loaded, so restart after changing the `passable` tag.

## Building and checking

`gradle build` compiles and runs the unit tests. The in-game checks start a real server with a small test mod
from `src/probe`, which is never part of the jar:

```
tools/ci/run-server.sh checks checks-on.log
```

GitHub runs them with the mod on, switched off and absent, and compares the three. It also joins two real players to
one server, starts a server without Sable, and measures what many moving bodies cost, with and without a
wide, thin structure among them.

## Releasing

Nothing is released by itself, neither by a merge nor by a tag. Somebody starts it by hand:

1. The pull request that is to be released adds a section for its version at the top of `CHANGELOG.md`.
2. After the merge, when CI has passed on main: **Actions**, **Release**, **Run workflow**, with the version and the full
   commit id. Or:

```
gh workflow run release.yml -f version=0.1.0 -f commit=<40 characters>
```

It publishes only if that commit is on main, CI passed on exactly that commit, the changelog has a section for the
version, and the version is newer than every released one. It then builds the jar, looks into it, and puts it on
GitHub with its checksum. The same commit gives the same jar again, and CI prints the checksum it would have.

## Licence

[MIT](LICENSE). Dynamic Foliage is written from scratch and holds no code or assets of other mods. Sable is a separate mod
under its own licence and isn't part of this one.
