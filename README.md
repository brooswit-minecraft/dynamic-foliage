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
| Minecraft Rollout Provider | Optional dedicated server only. See below. |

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
wide, thin structure among them. `tools/ci/snow.sh` opens a small world that was
played with [Layered Blocks](https://github.com/brooswit-minecraft/layered-blocks) before, which turns old snow into its own
layers, and checks that this snow stays on leaves.

## Releasing

A merge alone releases nothing. The private source repository accepts an owner-created lightweight
`vMAJOR.MINOR.PATCH` tag on the exact current main commit once its full CI is green and the source
is prepared for that version: it is the newest section of the changelog, and `gradle.properties` says the same with
`-SNAPSHOT` behind it. The build requires the newest exact private-main CI run and all nine distinct jobs
on the repository-scoped runner, including the private-checkout guard and required test steps. A read-only
private runner rebuilds and tests the version twice, checks the jar,
and hands the exact jar, its checksum and the receipt over in its own log. An independent publishing controller must verify
the full receipts and recheck the same latest main run/attempt before each publication mutation,
privately publish the exact jar, then publish an identical public asset and a
tree-only source snapshot at the configured public repository. No secrets or publication credentials
are available to the build runner. Public Actions are disabled. Never retag or overwrite an existing
release. The canonical public destination must be explicitly provisioned and verified before enabling
the controller. [docs/releasing.md](docs/releasing.md) has the steps, the format of the log and what to do when a build fails.

## Licence

[MIT](LICENSE). Dynamic Foliage is written from scratch and holds no code or assets of other mods. Sable is a separate mod
under its own licence and isn't part of this one.

## Optional dedicated-server rollout control

If the separately installed Minecraft Rollout Provider is present and explicitly configured on a
**dedicated server**, Foliage can evaluate foliage-drag-enabled using its own personal project
and report measured time of the selected actual level-tick work as foliage-tick-duration-ms.
This does not configure a project, load a server SDK on the physical client, or depend on Sickos
Observability. Missing provider, OFF, unavailable/missing flag, or incompatible API preserves
existing locally configured drag. The existing local drag.enabled and normal tick checks always
win: if local drag is disabled the flag is not evaluated and no rollout result is sent.

The remote flag can disable **Sable drag only**, without making foliage solid again or changing
existing creature behavior. Keep the classic local config as the final override. The provider's
bounded evaluation/result correlation measures server-installation context, not individual players.
A false flag selects idle bookkeeping, not faster equivalent physics; compare actual overlap,
applied drag, and outcomes separately before judging regression. One local context cannot establish
statistical guarded-rollout evidence. No personal project or production telemetry has been tested by
the local proof.

For the optional native regression, supply the locally verified common/server provider libraries
and its official pinned Java SDK to the **test-only** probe compile classpath:

    gradle jar rolloutProbeJar -ProlloutProofClasspath=/path/common.jar,/path/server.jar,/path/official-sdk.jar

Then run python3 tools/ci/run-rollout-native.py --help with a disposable NeoForge 1.21.1
runtime's read-only libraries, exact Sable/observer/provider-server JARs, provider SHA-256, and freshly built Foliage
and test-only probe JAR from build/rollout-proof (never build/libs). The script uses a new world, scrubbed environment and private loopback-only dummy
SDK receiver; the test fixture runs actual matched air/leaf Sable lanes for default OFF, tracked
true, tracked false, and local-disabled-overrides-true. It verifies actual drag and contact points,
two matched SDK feature/measurement contexts, no exposure when local config is off, and clean save
and shutdown. It never installs the server carrier on the client and does not claim live guarded
rollout approval. The ordinary build/tests remain SDK-independent.

### Optional leaf litter

When a compatible Layered Blocks installation provides a decay-only `leaf_litter` material map, natural decay of a nonpersistent leaf with distance 7 releases a small falling pile of its mapped leaf species. Its amount is chosen once at decay (1–16 layers) and saved with the falling entity. Landing on a supported floor adds matching layers one at a time; layers that cannot fit are returned as the corresponding items, or retained for retry if the item spawn is refused. Natural vanilla leaf drops still happen. Player harvesting, shearing, and persistent leaves do not create litter.

At most 64 landing work operations and 64 parcel spawns are attempted per level per tick, with a bounded retry ledger. Its pending rows rotate in queue order, reserving their slots throughout spawn callbacks; retry work shares the per-level spawn budget with fresh decay (continuous fresh traffic can defer pending retries). When its capacity is full, optional natural decay waits before vanilla drops/removal rather than losing a payload. A failed transaction that cannot establish whether a layer was committed parks its remaining load for inspection instead of duplicating it. Clean saves preserve the retry ledger and parcel state; atomic recovery from a process crash between vanilla chunk, entity, and saved-data writes is not guaranteed.

The integration is optional: without the matching Layered Blocks API, no new parcels spawn. The ordinary canopy is not a litter conversion target. Saved parcels retain their original material ID and count if their material becomes unavailable. Data packs can supply decay mappings to layer-only materials; ordinary full-block forms are excluded.
