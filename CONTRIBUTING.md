# Contributing to Oldium

Thank you for your interest in contributing. This document describes the development
environment and the expectations for changes.

## Development environment

- **JDK**: Java 8. The legacy ForgeGradle 2.1 toolchain does not run on modern JDKs.
- **Gradle**: Use the wrapper (`./gradlew`, Gradle 2.14.1). Do not upgrade Gradle or
  ForgeGradle versions; the 1.8.9 toolchain is version-locked.
- **First setup**: run `./gradlew setupDecompWorkspace` once, then import the project as a
  Gradle project in your IDE (Eclipse or IntelliJ with the Forge plugin).
- **Build**: `./gradlew build` produces the distributable jar in `build/libs/`.
- **Run in development**: `./gradlew runClient`.

## Code conventions

- Java 8 language level; no APIs newer than the 1.8.9 environment.
- Four-space indentation, standard Oracle Java style, no wildcard imports.
- Clear names over comments; comments explain constraints and non-obvious decisions, not
  what the code obviously does.
- Small methods and explicit boundaries. No speculative abstraction layers and no
  framework code that does not solve a demonstrated problem.
- Hot paths (anything executed per frame, per block face, or per entity) avoid unnecessary
  allocations and synchronization.
- Do not alter gameplay behavior: attack timing, movement, hit registration, and network
  synchronization are off-limits.

## Performance-sensitive changes

Changes to rendering, culling, or memory management must:

1. Preserve rendering correctness, including transparent and unusual geometry.
2. Keep all OpenGL work on the render thread unless the design explicitly supports otherwise.
3. Be measured. State what was measured and how. Never claim an improvement without evidence.

## Commit expectations

- Short, descriptive subjects in the imperative mood ("Reduce chunk rebuild overhead").
- One coherent change per commit. Commits must build.
- Do not commit generated files, IDE metadata, or build artifacts.

## Pull requests

- Keep the scope narrow.
- Describe the actual change and, for optimizations, the measured impact.
- List known limitations and compatibility considerations.
