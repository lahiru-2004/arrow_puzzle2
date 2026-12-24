# Arrow Surge — Canonical Rules (v2.0.0)

Arrow Surge is a pure-logic arrow puzzle. There are no lives, no timers, and no
punitive mechanics. The only resource is **taps**. These rules are normative;
the engine (`com.nebula.arrowsurge.engine`) implements exactly this document.

---

## 1. Board & Cells

* A level is an **N×N grid** (shipping range: 4..9).
* Each cell holds exactly one of:
  * **Arrow** — points **U / R / D / L** (dir index `0=UP, 1=RIGHT, 2=DOWN, 3=LEFT`,
    clockwise order). An arrow may carry modifiers (§6): locked, frozen.
  * **Special tile** — stone (immovable blocker), portal pad (§6).
  * **Empty** — a former arrow cell; rays pass through empty cells.
* Every level belongs to a **zone** (1..5). Zones gate which mechanics appear.

## 2. Tap = Rotate 90° Clockwise

* Tapping an arrow rotates it 90° clockwise (U→R→D→L→U). **Costs 1 tap.**
* Rotation is *always allowed* on any unfrozen arrow — even if the rotation does
  nothing useful. There is no "wrong tap" penalty.
* Tapping a **stone**, **portal pad**, or **empty** cell does nothing (0 taps,
  soft "invalid" blip).
* Tapping a **locked** arrow shakes it (6 px horizontal shake + dim pulse) —
  feedback only, never punitive, 0 taps cost, no rotation.
* Tapping a **frozen** arrow shakes it the same way until it thaws.

## 3. Launching (the core rule)

* From an arrow, cast a **straight ray** in its direction toward the board edge.
* The arrow **LAUNCHES** iff the ray crosses **no occupied cell** before leaving
  the board. Occupied = arrow, stone, or portal pad. Empty cells do not block.
* A launchable arrow flies off-board along its ray (it does **not** jump over
  anything and it **never lands back on the board** — there are no jump lengths).
* Its cell becomes **empty**. Portal pads are permanent floor tiles; they are
  never consumed.

## 4. Deterministic Cascade Resolution

After **any** state change (a tap, a thaw, an unlock, a launch):

1. Scan all cells in **row-major order** (row 0 top-left → row N−1 bottom-right).
2. Launch the **first launchable arrow** found.
3. Repeat from step 1 until **no arrow is launchable** (board is *stable*).

* The resolution is fully deterministic — same board ⇒ same launch sequence.
* Visually, launches within one cascade are **staggered 60–90 ms** so chains read
  as chains. Internally the whole cascade resolves atomically per player tap.
* Each launch in a cascade increments the **combo counter** (rising audio pitch
  per step). Combo resets when the board becomes stable.

## 5. Settled Invariant (hard contract)

> **A stable ("settled") board has zero launchable arrows.**

* Every shipped level **LOADS SETTLED**: nothing auto-flies at start.
* Enforced three ways:
  * **Generator**: after construction + start-rotation, asserts stability; retries
    / repairs rotations until the invariant holds.
  * **Build-time validation test**: loads all 100 JSON levels and asserts
    `RulesResolver.firstLaunchable(board) == null` at load.
  * **Runtime assert**: `GameView` verifies settled-on-load in debug builds.
* Player turns always begin and end in the settled state (tap → cascade → settled).

## 6. Mechanics (per zone)

### Z1 — Plain arrows
The base game above. Teaches rotate → launch → cascade → plan-ahead.

### Z2 — Stones
* Immovable, untappable blockers occupying a cell. Rays stop at stones.
* Never launch, never disappear. Distinct rounded-square shape with cross-hatch.

### Z3 — Locked arrows
* Drawn with a shackle and an integer counter badge **N** (1..3).
* Cannot be tapped (shake feedback) and still blocks rays while locked.
* When **N other arrows have launched** since level start (or since the level
  state was created), the lock breaks: the arrow becomes a normal arrow.
  Unlocking can make it launchable → triggers a cascade re-scan.

### Z4 — Frozen arrows
* Drawn with an ice shell. Blocks rays, cannot be tapped (shake feedback).
* **Thaws** when an arrow in one of the 4 orthogonally adjacent cells launches.
* Thawing happens during cascade resolution and triggers a re-scan; a thawed
  arrow may itself immediately launch (that's the intended chain design).

### Z5 — Portals
* Paired pads (same id, two distinct colors/shapes: ◈ and ◇ share an id).
* A launching arrow whose ray hits a portal pad **enters** the pad and **exits**
  from the partner pad **keeping its direction**, continuing the ray from there.
* Exit side blocking check: after exiting, the ray continues from the cell just
  past the partner pad in the same direction; if that continuation reaches the
  edge unobstructed, the launch succeeds. Otherwise the arrow is not launchable.
* Pads themselves never move or vanish.

## 7. Win, Stars, Par

* **Win** = every arrow removed (stones/pads may remain; they don't count).
* **Par** = the solver-computed tap budget for the level (exact minimum via IDA*
  for boards ≤ 6×6; best-found witness otherwise, upper-bounded).
* Stars at win:
  * ★★★ : taps ≤ par
  * ★★  : taps ≤ ⌈par × 1.25⌉
  * ★   : cleared at all
* Coins: each star earned (first time per level) pays coins; extra replays pay a
  small completion trickle. Coins buy hints beyond the free one.

## 8. Deadlock & Player Aids

* **Deadlock** = the board is stable, non-empty, and **no single rotation of any
  tappable arrow leads (after full cascade resolution) to ever making progress**;
  the cheap detection API used in-game is: *no arrow is launchable AND no
  single-tap can produce a launchable arrow now or in any future settled state
  reachable without already-deadlocked branches* — concretely, the solver proves
  no solution exists from the current state.
* Levels are generated so the witness path can never reach deadlock; shuffle
  exists purely for off-witness player exploration.
* On deadlock: automatic dialog offering **free Undo** or **Shuffle** (re-rolls
  remaining arrows' directions, solver-verified solvable, preserves progress).
  Never a hard fail.
* **Undo**: exact-state stack (board incl. locks/frozen/launched counters, taps,
  combo), cap 50 entries, always free.
* **Hint**: solver's best next tap — highlights the arrow and shows a ghost
  arrow in the target direction. 1 free hint per level attempt, then costs coins.
* **Restart**: reloads the settled start state (counts as new attempt).
* **Resume**: mid-level exact state (board, taps, undo stack) persists across
  app restarts via versioned JSON in SharedPreferences.

## 9. Input & Feel Contract

* State machine: `LOADING → SETTLED → ANIMATING → RESOLVING → WON / DEADLOCK`.
* Input is locked during ANIMATING/RESOLVING; **at most 1 tap may be queued**.
* Rotation anim 120 ms spring; launch anim 250–350 ms ease-in with motion trail.
* Blocked-rotation feedback: 6 px shake + dim pulse.
* Touch targets ≥ 48 dp; colorblind-safe palette; direction is encoded by
  **shape**, never color alone. Zero allocations in `onDraw` (pooled paints,
  paths, particles). Generation ≤ 5 ms p95.

## 10. Level Format (assets/levels/zoneX.json)

```json
{ "schema": 2, "zone": 1, "levels": [ {
    "id": 1, "seed": 100001, "size": 4, "par": 5,
    "mechanics": ["plain"],
    "cells": "URDL...."      // size*size chars: U,R,D,L arrows; '.' empty;
                             // 'S' stone; 'P' portal pad;
                             // digits '1'-'3' locked arrow w/ counter;
                             // 'f' placeholder replaced by generator for frozen
  }, ... ] }
```
Cells are row-major. The JSON is committed and byte-stable: regenerating from
the same seed yields identical bytes (golden test). Runtime only loads JSON.
