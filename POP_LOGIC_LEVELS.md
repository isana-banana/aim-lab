# Pop It Logic — Level Authoring

Pop It Logic uses one reusable engine and data-driven level packages. A new level should normally require only a new SVG board and a JSON definition.

## Current prototype layout

```
app/src/main/assets/levels/
  level_001/
    board.svg
    level.json
```

## SVG responsibilities

The SVG is the visual board/base: silhouette, decorative details, colors, grooves, and board texture. Bubble circles are not drawn into the SVG; the runtime renders them from JSON so their state, glow, hit testing, and animation remain interactive.

Use a `viewBox` and keep it scalable. The renderer fits the full SVG into the available viewport and centers it on the screen. Bubble coordinates use a center origin: x=0, y=0 is the board center; values range from -0.5 to 0.5 relative to board width and height.

## JSON responsibilities

Each level defines:
- `id`, `name`, and `background`
- `board.layout.type`: `manual`, `grid`, or `mask`
- bubble IDs, centered normalized `x` / `y` offsets relative to the board center (range -0.5 to 0.5), and types
- optional explicit `neighbors` IDs
- win condition and optional move limit

Bubble types:
- `normal`: toggles only itself
- `neighbor`: toggles itself and its connected neighbors
- `chain`: toggles itself and propagates through connected chain bubbles
- `obstacle`: cannot be pressed and blocks neighbor propagation

## Layout modes

- `manual`: each bubble has explicit center-relative normalized coordinates in the top-level `bubbles` array.
- `grid`: the layout object defines `rows`, `columns`, `startX`, `startY`, `gapX`, `gapY`, and optional `types`.
- `mask`: the layout object contains a `points` array with center-relative normalized positions authored to follow the SVG silhouette. This first version uses authored points; automatic SVG path sampling can be added later without changing level format version.

For custom neighbor graphs, each bubble may contain `neighbors: ["other-id"]`. If omitted, the prototype infers orthogonal neighbors by proximity.

## Add a level

1. Create `app/src/main/assets/levels/level_NNN/`.
2. Add `board.svg`.
3. Add `level.json` and set its `background` to the SVG asset path.
4. Add the level ID to the level catalog when the multi-level selector is introduced.

## Cloudflare D1 direction

The JSON is suitable for storing as text in a `level_data` column, while SVG can be stored as an asset URL or object-storage key. D1 should store metadata and JSON definitions; do not store large binary SVG strings in SQL rows as the default. The app should fetch level metadata/JSON through a Worker API and fetch SVG from a static asset/object store. No Cloudflare credentials or database are configured by this prototype yet.
