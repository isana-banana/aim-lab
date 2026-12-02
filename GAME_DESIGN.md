# Plant vs the Universe — Game Design

## Product direction
Portrait idle tower-defense game built with AIM v0.5. The garden is the player's first base and the first defense lane. Plants are grown in plots; mature plants awaken as defenders and automatically attack incoming mobs.

## First playable slice
1. Portrait splash screen.
2. Loading screen.
3. Starting garden with 20 plots.
4. Three starter seed archetypes:
   - Pea Sprout: basic ranged damage.
   - Sun Bloom: passive coin generation.
   - Thorn Bud: slower growth, higher damage.
5. Plants mature over time and fight automatically.
6. Mob rewards coins; each victory advances the level and raises the next mob's health.
7. Local progress persists between launches.

## Tower-defense combat
- The garden is the protected base.
- Mobs approach along a single lane and are defeated by plants assigned to garden plots.
- The initial build simulates lane combat in a compact vertical screen; later iterations will add animated mob movement, projectiles, attack effects, waves, boss encounters, and lane health.
- Plant roles and enemy resistances will be data-driven rather than hard-coded into screen layout.

## Progression direction
Early levels use small animals and insects. Later regions introduce forest monsters, giants, dragons, aliens, planetary rulers, gods, and cosmic entities. Level progression is intended to continue beyond level 300; the initial mob table is only a prototype.

## Multiplayer-ready boundary (future phase)
Sending squads to other players or remote worlds is intentionally deferred. The current game is single-player tower defense. Keep the future multiplayer boundary clean:
- Stable player, plant, mob, plot, and battle identifiers.
- Separate game rules/data from presentation.
- Persist timestamps and deterministic combat inputs.
- Treat future remote battles as server-authoritative; never trust client-reported rewards or damage.
- Add asynchronous squad dispatch, matchmaking, rooms, and real-time synchronization only in a later multiplayer milestone.

## Next implementation milestones
1. Integrate the supplied logo GIF, loading artwork, and garden artwork.
2. Replace placeholder text/controls with polished art-driven screens.
3. Add animated plant growth, character idle/attack animations, mob pathing, projectiles, and health bars.
4. Add plot unlocks, seed inventory, upgrades, plant collection, and offline progress calculation.
5. Add wave selection, bosses, regions, and long-term level balancing.
6. Add audio, settings, accessibility, and save migration tests.
