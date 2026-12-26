# Clean-Room Gameplay Mechanics Specification

Sections 1–6 describe Drop 3 based on `waterballoon3.dcr` and its `Main Activity DB`, `DRCF`, `VWSC` and Lingo behavior structure. Sections 7–9 cover the differences in Drops 1, 2 and 4. Both front ends use the shared Kotlin engine.

## 1. Timing & Stage

- **Stage resolution:** `384 × 264` pixels.
- **Logic frame rate:** `15 FPS` (`DRCF.frameRate = 15`), with Director's `ticks` clock running at `60 ticks/sec` (`4` ticks per game frame).
- **Z-order during gameplay (`RoofBomber1`, Frame 27):**
  1. `sp 1`: Sky + billboard backdrop (`background`, member `#419`, `384×56` at `y = 0..55`).
  2. `sp 2..7`: Billboard HUD labels (`Score:`, `Ammo:`, `Timer:`) and live values at `x = 75`, `y = 7, 18, 29`.
  3. `sp 9`: Joe on the rooftop (`Center Bomber` `#256`, initial `pos = (194, 35)`, drawn **behind** the building ledge so ducking hides him behind the bricks!).
  4. `sp 10`: Brick building + street + 3D Joe awning (`background`, member `#420`, `384×208` at `y = 56..263`).
  5. `sp 15`: Passing Biplane (`LBndPlane1` / `RBndPlane1`, `locV = 28`).
  6. `sp 19..28`: Up to `10` active targets (`ink = 36`, background transparent).
  7. `sp 30..39`: Up to `10` active projectiles (`ink = 36`).
  8. `sp 45`: Foreground passing Truck (`Truck1` / `Truck2`, `locV = 215`).
  9. `sp 46`: Floating Jesus ascension layer.
  10. `sp 50..59`: Floating score popups (drift up `1 px/frame` for `60` ticks).

## 2. Player Controls & Rooftop Physics (`BomberMan`)

- **Bounds:** `locH ∈ [19, 340]`, `locV = 35` (from score channel 9).
  - Hitting `locH < 19` clamps to `19` and resets to `#idle`.
  - Exceeding `locH > 340` triggers **Fall Off Side of Building** (`#Injured`, plays `fall crash Snd`, ends round).
- **Horizontal velocity:**
  - Turn acceleration ramp (`#TURNINGLEFT` / `#TURNINGRIGHT`): frame 1 `±4 px` (cast offset `±1`), frame 2 `±8 px` (cast offset `±2`), then sustained run at `±12 px/frame` alternating cast offsets `±2` and `±3`.
  - Release deceleration (`#STOPFROMLEFT` / `#STOPFROMRIGHT`): `±8 px` (offset `±1`), then `±4 px` → `#idle` (`0 px`).
  - **Sprint (`Shift`):** Multiplies per-frame horizontal step by `2×` (`SpeedMultiplier = 1 + shiftDown`).
  - **Duck (`Down`):** Switches to `Bomber_Duck` (`regY = -14`, lowering Joe's bounding box cleanly below the airplane's `y ∈ [19, 38)` swath) and decelerates horizontal speed by `2 px/frame` toward `0`.
  - **Stand (`Up`):** Returns from `#Ducking` to `#idle` (`Center Bomber`).
- **Ammo & Drop (`Space`):**
  - Each level starts with `35` projectiles (`pAmmoStartCnt = 35`) and at most `10` in-flight simultaneously.
  - Dropping the last projectile (`pAmmo < 1`) ends the round with reason `#AMMO` (after a 3-second linger so the final shot can land!).

## 3. Projectiles (`#EGG` and `#TOMATO`)

- **Spawn state:** `x = bomberH + floor(bomberVx / 2)`, `y = bomberV`, `vx = floor(bomberVx / 2)`, `vy = 0`.
- **Per-frame update (15 FPS):**
  - If `y > 220` (`pGroundV`): miss splat (`Splat2.AIF`).
  - Else test rectangle intersection against:
    1. **3D Joe Awning:** `rect(197, 154, 247, 229)` — blocks the shot (`Splat.AIF`, no points).
    2. **Active targets** (slots `1..10`).
  - If still falling:
    - Horizontal air drag: `vx` steps toward `0` by `1`.
    - Gravity: `vy += 2`.
    - `x += vx`, `y += vy`.
    - Alternates falling frames `base + 0` / `base + 1`.
  - On hit or miss: plays splat frames `base + 2 .. base + 6` (`7` total frames per projectile type).

## 4. Levels (`Main Activity DB`)

All **10 levels** are parsed directly from `Main Activity DB` (`STXT` inside `waterballoon3.dcr`):

| Level | Activity ID | Max Concurrent Targets | Ammo Type | Time Limit (s) | Wave Entries |
| ---: | ---: | ---: | --- | ---: | ---: |
| 1 | 10 | 2 | `#EGG` | 60 | 14 |
| 2 | 13 | 3 | `#EGG` | 60 | 8 |
| 3 | 16 | 3 | `#TOMATO` | 60 | 14 |
| 4 | 19 | 4 | `#TOMATO` | 50 | 18 |
| 5 | 22 | 4 | `#EGG` | 50 | 22 |
| 6 | 25 | 4 | `#EGG` | 50 | 16 |
| 7 | 28 | 5 | `#TOMATO` | 45 | 22 |
| 8 | 31 | 5 | `#TOMATO` | 45 | 20 |
| 9 | 34 | 6 | `#EGG` | 45 | 27 |
| 10 | 37 | 6 | `#EGG` | 40 | 33 |

Every `15` ticks (`0.25s`), if active targets `< maxConcurrent` and `random(1..3) == 1`, the game advances cyclically through the level's wave entries and spawns `(targetType, difficultyLvl)`.

## 5. All 18 Targets & Special Behaviors

Score on hit = `basePoints × difficultyLvl` (and surviving targets speed up by `difficultyLvl += 2` after recovering).

### Moving Street Targets (`GenericTarget`, speed = `difficultyLvl` px/frame)
| Type | `locV` | Base Pts | Sound | Special Rule |
| --- | ---: | ---: | --- | --- |
| `#PINKWOMAN` | 204 | 12 | `Oooh w/splat.AIF` | Standard walker |
| `#GREENMAN` | 217 | 20 | `kid.aif` | 16-bit RGB555 sprite |
| `#SKATER` | 203 | 11 | `Dude w/splat.AIF` | Fast skater |
| `#CAB` | 213 | 3 | `Squish.AIF` | No hit stun (keeps rolling) |
| `#COP` | 212 | 0 | `Cop Car Hit.AIF` | **Hitting arrests Joe** (`#ARREST`, ends round!) |
| `#OldLady` | 206 | 0 | `Old Lady Hit.AIF` | **Calls the cops** (`#CALLINGCOPS` → spawns `#COP` → `#ARREST`!) |
| `#BIKEMESSENGER` | 210 | 17 | `bike2.aif` | Cyclist |
| `#CLOWN` | 213 | 9 | `clown.aif` | Clown |
| `#MOMANDBABY` | 206 | 7 | `ladycry` | Stroller |
| `#RedJeep` | 209 | 5 | `rogerSnd` | Jeep |
| `#Steve` | 194 | 20 | `steveSnd` | Tall character |
| `#JGlenn` | 205 | 30 | `glenn1Snd` | Spawns max once/round; half-speed at `diff=1`; loops celebration after hit |
| `#Jesus` | 195 | 20 | `jesus1Snd` | After hit cycle, ascends on layer 46 (`vy -= 0.8`, `y += int(vy/15)`) |
| `#WillyBrownLimo` | 212 | 2 | `Squish.AIF` | Randomly opens sunroof & waves (`williethanxSnd`); hitting Mayor Willie's zone (`[-97,-51]` R / `[51,94]` L) scores **150 flat bonus** (`willie hitSnd`)! |
| `#Doggie` | 228 | 11 | `dog whineSnd` | 1/3 chance to pause at `x = 330` (fire hydrant!) and pee (`dog pissSnd`) |

### Stationary Window/Manhole Targets (`StationaryTarget`)
| Type | `(locH, locV)` | Base Pts | Sound | Special Rule |
| --- | --- | ---: | --- | --- |
| `#PACGUY` | `(83, 232)` | 25 | `Hey cut that out.AIF` | Emerges from street manhole |
| `#WINDOWGUY` | `(87, 102)` | 25 | `WindowKid.aif` | Kid leaning out of 2nd-floor window |
| `#WINDOWPILOT` | `(87, 102)` | 70 | `WindowKid.aif` | Spawns the **RC Biplane** (`Airplane`, `locV=28`, speed `2 + 2*diff` px/frame, 180-tick turn delay). Hitting the pilot makes the plane ascend away; colliding with Joe triggers `#Injured` (`plane hit Snd`)! |

### Foreground Truck (`TruckManager`)
Every `600` ticks (`10s`), randomly spawns `Truck1` or `Truck2` at `(481, 215)` moving left at `12 px/frame` until `x < -97`, alternating wheels every `15` ticks. Visual occluder on channel `45`.

## 6. Round End, Tally, Game Over, and Local High Scores

- **Round ends** when: `timer == 0` (`#time`), `ammo < 1` (`#AMMO`), cop hit / old lady calls cops (`#ARREST`), or plane crash / fall off right roof edge (`#Injured`).
- After a `180`-tick (`3s`) linger, transitions to **`RoofTally`** showing Level Completed, Hit Percentage (`min(100, int(100 * hits / 35))`), Total Score, Time Limit, reason message, and reason portrait (`OutOfAmmoPic`, `OutOfTimePic`, `ArrestedPic`, `InjuredPic`).
- Wait: notice in the original `Main Activity DB` + `Mode Manager`, pressing **OK** on `RoofTally` always advances to the next level (`mAdvanceActivity`), even if arrested/injured, until Level 10's tally advances to **`GameOver`**!
- **`GameOver`** rates your score against `pUltimateHighScore = 30000` across 17 achievement tiers (`"an embarrassing"` through `"an unreal"`), then offers a place in that game’s local top ten for a qualifying score on Android or desktop.
- The ports start each attempt with a fresh timer. Retrying from play or tally restores the score recorded at level entry.

---

## 7. Original 1997 Release: Waterballoon Drop 1 (`3DJROOF.dcr`, "The 3D Joe Game")

- **Stage & Timing:** `384 × 264 @ 15 FPS`, 5 levels (`#EGG`, `#EGG`, `#TOMATO`, `#TOMATO`, `#EGG`; time limits `60 / 50 / 45 / 55 / 65s`), starts directly on `StartScreen` (`Rules1`–`Rules6`, `RoofBomber1`, `RoofTally`, `GameOver` with `pUltimateHighScore = 4000` and 8 rating tiers `"a pathetic"` through `"an unreal"`).
- **Z-order & Rooftop Physics:** Joe stands on sprite channel `8` (`locV = 32`, `locH ∈ [19, 332]`, clamping safely at both roof edges), behind `bg-build.PICT` (channel `9`) and with the blue Café 330 `bg-awnin.PICT` overlay on channel `29`. No ducking or RC biplane (`supportsDuck = false`; Down arrow stops horizontal movement).
- **All 7 Targets:** Moving street speed = `2 + 2 × difficultyLvl` px/frame (`#PINKWOMAN` `locV=210`, `#GREENMAN` `locV=225`, `#SKATER` `locV=211`, `#CAB` `locV=218`, `#COP` `locV=218`, `#OldLady` `locV=214` with 74-frame phone-call animation) plus `#PACGUY` emerging randomly from either manhole (`locH = 100` or `300`, `locV = 242`).

## 8. Sister Title Differences: Waterballoon Drop 2 (`wbd2.dcr`)

- **Stage & Timing:** `384 × 264 @ 15 FPS`, 5 levels (`#WATER_BALLOON` across Levels 1–5; time limits `60 / 60 / 50 / 45 / 40s`), starts directly on `StartScreen` (`#Start`).
- **Bomber Physics:** No ducking (`supportsDuck = false`), no RC Biplane (`#WINDOWPILOT`), and the right rooftop edge clamps safely at `locH = 332` instead of falling off the building.
- **Target Speed & Awning:** Moving street targets advance at `2 + 2 × difficultyLvl` px/frame (`#PINKWOMAN`, `#GREENMAN`, `#SKATER`, `#CAB`, `#COP`, `#OldLady`, `#BIKEMESSENGER`, `#CLOWN`, `#MOMANDBABY`, `#RedJeep`, `#PACGUY`, `#WINDOWGUY` with base `15` pts). Channel 29 renders the awning foreground overlay above targets.

## 9. Sister Title Differences: Waterballoon Drop 4 (`wbd4.dcr`)

- **Stage & Timing:** Expanded `500 × 330 @ 15 FPS` stage featuring Bill Gates on the Microsoft HQ roof (`locH ∈ [19, 437]`, `locV = 46`, `pGroundV = 290`, awning `rect(248, 185, 324, 282)`), `pUltimateHighScore = 25000`.
- **Levels & Projectiles:** 6 levels from `Main Activity DB Bonus Round Version` using `#WATER_BALLOON`, `#EGG`, and `#PIE` (`60 / 60 / 60 / 60 / 50 / 50s`).
  - **Level 6 Bonus Round:** Unlocks after Level 5 when `totalScore > 5000`; doubles all points (`2×`) and introduces the UFO / X-Files boss encounter!
- **All 16 Targets & Special Mechanics:**
  - `#LING`, `#MADONNA`, `#LAWNMOWER`, `#PAULA`, `#MONICA`, `#TRIPP`, `#CLINTON`, `#RODMAN`, `#TELETUBBY`, `#COP`, `#WINDOWGUY` (Window Girl at `(143, 135)`), `#WINDOWPILOT` (spawns RC biplane using `sprite.flipH` when heading left).
  - **`#ELWAY` (John Elway):** Moves left only; when hit, transitions to his post-hit flee animation (`ElwayPostHit`).
  - **`#CARTMAN` (Eric Cartman):** On hit, emits a fading `StinkyFartCloudL` / `StinkyFartCloudR` overlay on channel 70 (`blend` fades `100 → 0`).
  - **`#JOBS` (Steve Jobs):** When hit, increases difficulty by `+2`, sprints to the opposite sidewalk edge (`JOBS_RUN`), stops (`JOBS_THROW`), and hurls a `moving_apple` back up at Bill Gates on the rooftop (`GATES_APPLE_HIT_snd`, triggers `#Injured` unless dodged!).
  - **`#SPACESHIP` (Level 6 Bonus Round):** Flies across the street; hitting it triggers a UFO beam-out (`blend` fade `100 → 0`) that deploys **Agent Mulder** (left, `flipH = true`) and **Agent Scully** (right) patrolling the sidewalk and firing 4-angle X-Files water balloons upward at the roof. Getting struck turns Bill Gates into an **Alien** (`ALIEN_snd`, `RoundEndReason.ALIENATED`, ends the round!).
