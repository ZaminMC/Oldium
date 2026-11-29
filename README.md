# Oldium

Oldium is a client-side performance optimization mod for **Minecraft 1.8.9 (Forge)**. It brings
the engineering practices of modern Minecraft optimization projects to the legacy rendering
pipeline, targeting higher and more consistent frame rates without changing how the game looks
or plays.

Oldium is built for competitive play. It is designed to run on ordinary, unmodified 1.8.9
servers: no server-side installation is required, and no gameplay behavior is altered.

## Current functionality

Oldium is in early development. The current release is a minimal client-side mod that loads
correctly on Forge 1.8.9 and establishes the build and release toolchain. Optimization
subsystems (chunk rendering, culling, memory, GUI) are under active development; this section
is updated as each subsystem lands.

- Client-side Forge mod, `clientSideOnly`, no server component
- No runtime dependencies

## Installation

1. Install [Minecraft Forge 1.8.9](https://files.minecraftforge.net/net/minecraftforge/forge/promos_slim.json) (11.15.1.2318 or newer).
2. Place the Oldium jar in the `.minecraft/mods` folder.
3. Start the game. Oldium has no configuration and works automatically.

Oldium is a client-side mod. It must not be installed on dedicated servers.

## Building from source

The project uses the classic ForgeGradle 2.1 toolchain and requires a Java 8 JDK.

```bash
./gradlew build
```

The distributable jar is written to `build/libs/`. To set up a decompiled Minecraft workspace
for development, run `./gradlew setupDecompWorkspace` once and refresh your IDE project.

## Compatibility notes

- Oldium is developed against Forge 1.8.9 (11.15.1.2318-1.8.9) with MCP `stable_22` mappings.
- OptiFine compatibility is a stated goal but has not been verified yet; this note will be
  updated as compatibility testing progresses.
- No claim of compatibility with any specific mod is made until that combination is tested.

## Known limitations

- No optimizations are included yet; performance is identical to vanilla.
- The mod targets the 1.8.9 fixed-function OpenGL pipeline and does not attempt to modernize it.

## Contributing

Contributions are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md) for the development
environment, code conventions, and expectations for performance-sensitive changes.

## License

Oldium is licensed under the [GNU Lesser General Public License 3.0](LICENSE).

## Acknowledgements

Oldium is an independent implementation. Its engineering direction is informed by the
published work of the optimization community, in particular Sodium, Lithium, FerriteCore,
ImmediatelyFast, MoreCulling, and EntityCulling. No source code from those projects is used.
