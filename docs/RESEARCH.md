# Research notes

Internal working notes for Oldium's implementation. Facts about other projects were verified
against their repositories (existence, licenses, activity) in November 2026. Descriptions of
techniques summarize publicly documented behavior and are used to decide what to adapt, not
as implementation blueprints. No source code from these projects is used.

## Licensing inventory

| Project | License | Reuse verdict |
| --- | --- | --- |
| Sodium (CaffeineMC/sodium) | PolyForm Shield 1.0.0 | No code reuse. The license restricts distribution of derivative builds; techniques and knowledge only. |
| Lithium (CaffeineMC/lithium) | LGPL-3.0 | Reuse permitted with attribution; prefer independent implementation. |
| FerriteCore (malte0811/FerriteCore) | MIT | Reuse permitted with attribution. |
| ImmediatelyFast (RaphiMC/ImmediatelyFast) | LGPL-3.0 | Reuse permitted with attribution. |
| MoreCulling | GPL-3.0 (FxMorin/MoreCulling; formerly FabricMC/MoreCulling, moved) | No code reuse; GPL copyleft is incompatible with Oldium's LGPL-3.0. Techniques only. |
| EntityCulling (tr7zw) | tr7zw Protective License (custom, non-commercial) | No code reuse. Techniques only. |
| ModernFix (embeddedt) | LGPL-3.0 | Reuse permitted with attribution. |
| Radium (RtxOP/Radium) | None | No reuse. Exists as a Java project (low activity); treated as prior art only. |
| OptimaMC (Sygikal/OptimaMC) | None | No reuse. A modified 1.8.9 client source project, not a Forge mod; confirms demand for 1.8.9 performance work. |
| OptiFine | Closed source | No reuse. Compatibility target only; documented behavior used as prior art. |

Oldium is licensed LGPL-3.0. All implementations are written against the 1.8.9 environment
directly; reference projects are used to understand problems and validate approaches.

## What each project actually optimizes

**Sodium**: a full client rendering-engine replacement for modern Minecraft: multi-threaded
chunk mesh building, a compact custom vertex format per render pass, direct GPU buffer
upload and batching by render layer, graph-based chunk visibility determination, and tight
GL state management. Its value here is architectural discipline: separate mesh building from
rendering, make vertex data compact, batch draw calls, and never touch GL state
unnecessarily. None of its code or its modern-GL assumptions port to 1.8.9.

**MoreCulling**: removes hidden block faces (for example faces fully covered by a neighbor,
leaves against adjacent leaves, and doors/other model faces that are never visible). The
applicable idea for 1.8.9 is neighbor-aware face elimination beyond vanilla's
`shouldSideBeRendered` defaults, guarded to never hide visible geometry.

**EntityCulling**: skips rendering of entities and tile entities that cannot be seen, using
an async ray/occlusion check against the block world instead of GPU occlusion queries, with
caching and per-frame budgets. Directly applicable to 1.8.9: `RenderGlobal.renderEntities`
and `TileEntityRendererDispatcher` render everything the camera frustum allows, including
entities fully enclosed in blocks. Must never affect ticking, targeting, or synchronization.

**FerriteCore**: reduces memory duplication (block state property tables, deduplicated
model/data structures). 1.8.9 has a smaller block-state space, so the applicable slice is
smaller; candidate areas are duplicated model/baked-state data and retained temporary
structures.

**Lithium**: simulation optimizations (entity collisions, block ticking, data structures)
that preserve vanilla behavior. On a 1.8.9 client this translates only into safe,
client-local wins; the server owns authoritative simulation on multiplayer.

**ImmediatelyFast**: batches immediate-mode GUI/text/particle rendering to cut draw calls
and state changes. 1.8.9's GUI stack is already Tessellator-batched per element, so the
opportunity is in cross-element batching, avoiding redundant `GlStateManager` work, and
allocation reduction in text and particle paths.

**ModernFix**: memory and load-time work with legacy-compatibility techniques; mostly
informs what not to bother with on 1.8.9.

## The Minecraft 1.8.9 rendering pipeline (what Oldium builds on)

- `RenderGlobal` orchestrates terrain: a fixed grid of `WorldRenderer` section objects,
  each owning display lists or VBOs per render layer (opaque, cutout, translucent), rebuilt
  on the client thread or a small render worker pool and then drawn back-to-front by
  distance for translucent passes.
- Section rebuilds use `WorldRenderer` (the 1.8.9 buffer builder) fed through `BlockModelRenderer`
  and the `Tessellator`; the same immediate-mode path is used for GUI, entities, and
  particles, which is why draw-call and allocation discipline matters everywhere.
- Visibility: 1.8.9 culls sections with a coarse frustum check and a visibility-clustering
  flag; there is no graph-based occlusion like modern versions, so both terrain draw calls
  and entity/tile-entity frustum checks leave measurable waste in dense built areas.
- Fixed-function GL 2.x: no shader-managed chunk pipeline, no SSBOs; optimizations must be
  built from VBO discipline, face elimination, batching, and CPU-side culling.

## Applicability decisions

| Technique | Source | 1.8.9 verdict |
| --- | --- | --- |
| Chunk renderer replacement with compact vertex formats | Sodium | Partial redesign: keep VBOs and layer batching, rebuild scheduling and meshing around 1.8.9's `WorldRenderer` pipeline. High value, highest risk; only with verified visual correctness. |
| Smarter chunk rebuild scheduling | Sodium | Applicable: 1.8.9 rebuilds sections on demand with visible hitching in busy worlds. |
| Hidden block-face elimination | MoreCulling | Applicable with conservative rules; correctness first (glass, leaves, water, partial blocks). |
| Entity/tile-entity occlusion culling | EntityCulling | Applicable; async checks with caching, render-only, tick untouched. |
| GUI/text batching and state-change reduction | ImmediatelyFast | Applicable selectively where profiling shows waste. |
| Memory deduplication | FerriteCore | Smaller surface on 1.8.9; profile first, implement only demonstrated wins. |
| Simulation optimizations | Lithium | Client-local only; conservative; multiplayer correctness rules out anything server-authoritative. |

## Excluded

- Modern GL features (shaders for terrain, indirect draws, persistent mapping) — unavailable.
- Any change to packets, movement, attack timing, or synchronization — out of scope by policy.
- Occlusion query based culling on the GL thread — latency cost on 1.8.9-era hardware is
  worse than async CPU ray checks.
- Copying implementations from PolyForm Shield, GPL, or Protective licensed projects.
