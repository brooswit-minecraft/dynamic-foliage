# Changelog

What players and pack makers notice. A release takes its text from the section with its version, word for word.
Versions are `major.minor.patch`; before 1.0.0, a new minor version may change settings.

## 0.1.1

The first release, for NeoForge 1.21.1. It needs Sable 2.0.7 up to, but not including, 2.1, and the same version on the
server and on every client.

- Everything passes through leaves: players, mobs, items, arrows, falling blocks and vehicles. The two block tags
  `dynamicfoliage:passable` and `dynamicfoliage:drag` say which blocks take part.
- Moving Sable bodies feel a light drag where they really touch the leaves. Leaves on one side of a floating or falling
  body turn it to that side; cars on their wheels are slowed and keep their heading.
- Every strength and limit is a setting in the world's `serverconfig/dynamicfoliage-server.toml`.
- Sickos Observability gets five totals a second when it is installed and switched on.
- Snow stays on leaves, also the snow layers that Layered Blocks makes out of a world's old snow.
- Optional leaf litter, with Layered Blocks 0.14.0 or newer: a leaf that decays by itself lets a small pile of its own
  kind fall, 1 to 16 layers, which settles on the ground as layers. The amount is fixed when the leaf goes and stays the
  same after a restart. Layers without room drop as items, and the usual leaf drops stay. Leaves that are mined, sheared or
  placed by hand make no pile. Without Layered Blocks leaves decay as always.
- Boots enchanted with Passable Foliage's Leaf Walker keep that enchantment when this mod takes its place, and their
  wearer still stands on leaves. Sneaking lets them down, and so does a fall of more than about 5 blocks. This mod
  adds no way to find or make new ones.

## 0.1.0

Never published: its build stopped before anything was compiled. 0.1.1 is the same mod.
