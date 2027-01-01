# Changelog

Player-facing notes in English, newest first. `DEVLOG.md` stays the Chinese engineering log
(phenomenon / evidence / fix / acceptance); this file only says what changed for players.

Cut a release by adding a section headed `## [<mod_version>] - <date>`. `release.yml` looks up
the section whose header contains `[<mod_version>]`, so the heading has to match `mod_version`
in `gradle.properties`.

## [2.6.3] - 2027-01-01

Minecraft 1.21.1 · Fabric · requires Fabric API and Fabric Language Kotlin

Maintenance release. Gameplay, commands and configuration are identical to 2.6.2; the mod version was bumped for a fresh build.

## [2.6.2] - 2027-01-01

Minecraft 1.21.1 · Fabric · requires Fabric API and Fabric Language Kotlin

Elite mobs become truly elite: resistance grades, multi-affix mobs and bosses, group hatred commands,
and a big batch of combat and command fixes.

### Added

**`/fst summon` command**
`/fst summon <entity> [pos <x> <y> <z>] [level <n>] [element <id|none>] [affixes <id[.grade]+...|none>] [boss]`
summons a mob with explicit level, element, elite affixes (any number at once, each with an optional
grade `.1`–`.5`) and boss flag. Options may be written in any order. Works under `/fst` and
`/simple_tweaks` with permission level 2.

**`/fst hate` and `/fst calm` commands**
`/fst hate <attackers> <targets> [duration <seconds>]` makes every mob in the attacker selector hunt
the target group: each attacker picks the nearest target, chases and attacks it, and switches when it
dies. Lasts 60 seconds by default (`duration` 1–3600). `/fst calm [attackers]` or
`/fst hate clear [attackers]` clears hatred and drops current targets. Session-only, not saved.

**Resistance grades and defensive affixes**
Elemental mobs gain resistance grades I–V from their level: strong resistance to their own element
(35%→75%), moderate resistance to one random secondary element (14%→30%), and a random weakness that
takes extra damage (+9%→+25%); other elements are neutral. The info bar shows the element, resistance
percentage and grade, plus the secondary and weak elements. New affixes: Spellward (all elemental
damage reduction), Adaptive (stacking resistance after repeated elemental hits) and Steadfast (dampens
amplifying and transformative reaction damage).

**21 elite affixes with grades I–V**
Armored, Swift, Vampiric, Warded, Frenzied, Hardened, Massive, Ferocious, Regenerating, Venomous,
Thorns, Blazing, Spellward, Adaptive, Steadfast, Corrosive, Chilling, Blinding, Executioner, Berserk
and Reach. A natural elite now carries several affixes at once: at least 1 at Lv1–9, then +1 every
10 levels (2 from Lv10, 3 from Lv20, 4 from Lv30, 5 from Lv40, 6 from Lv50), with a 20% chance for
one extra (cap 6). Every affix scales with its grade.

**Per-save gameplay configuration**
Mob enhancement, enchantment blacklist and attribute-cap settings now live in each save's
`simple_tweaks.json`, so different worlds no longer overwrite each other. Display settings stay global.

### Changed

- **Super Knockback now respects knockback resistance**: horizontal and vertical knockback are scaled
  by `1 - resistance`; a mob at 100% resistance (including bosses) is not moved at all.
- **Frenzied** now actually shortens the melee attack interval (I 18 ticks → V 12 ticks, vanilla 20);
  **Reach** expands the melee attack box up to 3.0 blocks (the player cap, never beyond).
- **Mob attacks by all elemental mobs (not just bosses)** now trigger elemental reactions; previously
  a common elemental mob only attached its element to the victim.
- Short-form `/summon <mob>` and NBT-authored `/summon` mobs now receive the full spawn enrichment
  (level, element, affixes, boss) exactly once, and survive chunk reloads without re-rolling or
  double-applying modifiers.
- `/fst summon`, `/fst hate` and `/fst calm` are registered under both `/simple_tweaks` and `/fst`.

### Fixed

- Super Knockback ignored knockback resistance and pushed even 100%-resistant bosses
- Elemental mobs could not trigger reactions on targets that already carried an element
- Short-form and NBT `/summon` mobs skipped affix/boss rolls or applied stats only partially
- The info bar trait line now shows multiple affixes with their grades, secondary and weak elements

## [2.6.1] - 2026-12-05

Minecraft 1.21.1 · Fabric · requires Fabric API and Fabric Language Kotlin

Mob elements become visible, elite mobs arrive, and the enchanter gets a server-side ability to
switch any enchantment off.

### Added

**Element reaction codex**
A 7×7 matrix of every reaction: rows are the mark on the target, columns the element that triggers
it. Every cell shows the reaction's initial, and hovering it gives the multiplier, the aura units it
consumes and how long the effect lasts. Open with `/fst codex`, or from the button under the
enchantment index.

- Generated from the same table the combat code reads, so a codex cell cannot disagree with a hit

**Mob elements and resistance on the info bar**
Mobs that carry an element now show a line above their aura: element, its resistance percentage and
any elite affixes. Resistance is sent as the final percentage the server will apply, not as a level
to recompute on the client, so the bar cannot drift away from real damage.

**Elite affixes**
Levelled mobs can spawn with one of six affixes — Armored, Swift, Vampiric, Warded, Frenzied,
Hardened — at 5% at Lv.1 rising to 35% at Lv.25, with a 25% chance of a second affix from Lv.10.
Vampiric mobs heal for 25% of the damage they deal; Warded mobs raise their resistance cap to 80%.
Toggle everything with `Elite affixes` on the Mob enhancement page.

**Server-side enchantment blacklist**
`/fst enchant ban <enchantment>`, `unban` and `blacklist` (admin, permission level 2) switch an
enchantment off: its item levels read as zero, its presence cache is invalidated, and it stops
appearing in loot. `/fst diagnose` prints a one-block summary of mobs, elements and the blacklist.

### Changed

**Config screen rebuilt around categories**
A permanent category column on the left (General / Damage / Mobs / Mob bar / Numbers / Movement),
one scrolling panel on the right. Options that belong to the same subsystem sit together instead of
being split across numbered pages.

### Fixed

- Element codex column headers overlapped each other for long names; they are now set diagonally
- The config screen's "applies at once" hint was drawn below the panel edge
- Damage numbers at the end of their fade turned fully opaque for the last couple of frames before
  disappearing: vanilla's text renderer forces an opaque colour whenever the alpha byte is below
  4/255, so those frames were skipped instead

## [2.6.0] - 2026-11-29

Minecraft 1.21.1 · Fabric · requires Fabric API and Fabric Language Kotlin

174 custom enchantments (33 advanced forms), 7 elements with reactions, levelled mobs, and a full
HUD and damage feedback suite.

### Added

**Elemental aura on the info bar**
An entity's aura is now mirrored to clients, so the info bar shows a coloured line above the name
(`Fire 2`, same palette as the damage numbers): what it is carrying, and how much, before you commit
to a hit. Toggle with `Show elemental aura` on the info bar config page.

- Only sent when the element or the whole-unit amount changes, so a decaying aura costs a handful of
  packets instead of one per tick
- Safe for vanilla and older clients: it is a new payload id, which `UnknownCustomPayload` discards

### Removed

- Healer: it healed the entity you hit and cancelled the damage, which turned a sword slot into a
  support tool nobody could aim; the healing line is still covered by Healing Blade, Delayed
  Recovery and Healing Multiplier

### Fixed

- The `!!` critical mark was painted even when a later listener vetoed the crit, so the popup said
  "critical" while the damage was computed as a normal hit

### Internal

- Dropped the leftover infinite-bag sources that were still tracked although not on the build path
- The release workflow now fails before building when the CurseForge project id or token is missing,
  instead of silently publishing only to GitHub (as happened for 2.5.0)

## [2.5.0] - 2026-11-28

Minecraft 1.21.1 · Fabric · requires Fabric API and Fabric Language Kotlin

175 custom enchantments (33 advanced forms), 7 elements with reactions, levelled mobs, and a full
HUD and damage feedback suite.

### Added

**Floating info bar**
Every levelled mob now shows a compact bar above its head: name (with `[Lv.N]`), health bar, health
text, and armor value. The bar keeps a white ghost segment when health drops and stacks absorption
as a golden segment. Below 30% it switches to red. Inside the visible range it takes over the
vanilla name tag so the name is not drawn twice.

- Rendered entirely client side: players without the mod see nothing and are not affected
- New config page: enable, health text (off / absolute / percent), show armor, also show over other
  players, hide the vanilla name tag, background opacity, scale, and visible distance

**Sword blocking**
Three new enchantments: Blocking, Advanced Blocking and Auto Block. Holding a sword reduces incoming
damage by the block value; advanced blocking additionally reflects a share of it; auto block rolls a
per-level chance to raise the sword for a single tick on hit. A master switch turns the whole family
off.

**Bow enchantments**
Windbreaker (cancels air drag), Weightless (cancels gravity), Split Arrow and Burst. Quality of the
multi-arrow enchantments is now derived from the number of arrows actually fired, and each Burst
volley counts the arrows produced by Multishot.

**Damage feedback**
Critical hits are marked with `!!`; elemental reaction popups split into two lines, one for the
reaction and one for the value.

### Changed

- Mob projectiles gain damage from mob level
- Non-melee mob damage (projectiles, explosions, sonic boom) is scaled up across the board
- Creepers only gain explosion damage, no longer explosion radius
- Levelled mobs regenerate 2% of max health per second after 10 seconds out of combat
- Mob level grants knockback resistance, so high level mobs are no longer pushed around easily

### Fixed

- First person sword model disappearing while blocking
- Damage numbers and the info bar flickering in some viewing angles, and the background darkening
  sprites drawn on top of it
- The info bar occasionally crashing with a `BufferBuilder` error
- Tracking arrows staying stuck inside a body they pierced but did not leave
- Windbreaker and Weightless overwriting other enchantments' speed changes (now reverted
  incrementally)

### Removed

- `noHurtCam`: conflicted with more camera mods than it helped
- Elemental Sight: the effect was invisible and permanently occupied the action bar

### Internal

- Element damage math moved into a pure JVM module with 11 unit tests, run during the build
- One rewrite entry point for enchantment snapshots, so in-place rewrites no longer read stale levels
- Build-time checks grew from 17 to 20: every subscribed event must have a post site, every config
  key must have a reader, hand-written enchantment JSON must agree with its annotation
- Client packet receivers split out of the initializer; a best-effort protocol handshake warns on
  version mismatch instead of refusing the connection
- Feature counts in the startup log are derived at runtime instead of hardcoded
