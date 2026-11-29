# Security Policy

## Reporting a vulnerability

Report security issues through the
[GitHub security advisory](https://github.com/ZaminMC/Oldium/security/advisories/new) for this
repository. Please do not open public issues for unpatched vulnerabilities.

## Scope

Oldium is a client-side Minecraft Forge mod. The following are in scope:

- Crashes, corrupted rendering, or hangs caused by the mod.
- Memory-unsafety or resource lifecycle defects (unreleased GPU buffers, leaked threads).
- Any behavior that changes gameplay outcomes on multiplayer servers (attack timing,
  movement, hit registration, synchronization).

The following are out of scope:

- Vulnerabilities in Minecraft, Forge, Java, or the operating system.
- Reports based on modified game clients used for cheating; Oldium does not alter gameplay
  behavior and does not intend to.

## Supported versions

Security fixes are applied to the latest development branch (`develop`) and included in the
next release. There are no long-term support branches.
