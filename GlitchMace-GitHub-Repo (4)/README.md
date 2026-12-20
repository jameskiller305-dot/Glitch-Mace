# Glitch Mace (Paper 26.3)

Contents
- GlitchMace-ResourcePack.zip : animated glitching textures + models (mace x2 modes, 8 fragments, 9 pedestals, blue screen)
- plugin/ : plugin source (Gradle). tools/make_pack.py regenerates the pack.

## Build
1. Install JDK 25 and Gradle (or use a Gradle wrapper).
2. Set the real Paper API version for your server in plugin/gradle.properties (paperApi=...).
3. cd plugin && gradle jar  ->  build/libs/GlitchMace-1.0.0.jar  -> put in /plugins

## Resource pack
Host GlitchMace-ResourcePack.zip (any direct-download URL) and either
- set resource-pack in server.properties, or
- fill resource-pack.url / sha1 in plugins/GlitchMace/config.yml
Current zip SHA-1: 300bcebc9644fff8a075de1e96cd110f7c2ed0f5
If the client says the pack is for a different version, bump min_format/max_format in pack.mcmeta (tools/make_pack.py).

## First setup
1. Stand looking at the Rift Forge block: /glitchmace forge set
2. Test: /glitchmace event start   (45s sky glitch -> screen breaks -> /bluescreen enter)
3. When the event ends the Rift Forge block is replaced by the Glitch Altar (/glitchmace forge place to force it).

## Controls
F = switch mode | Right-click = ability 1 | Shift+Right-click = ability 2 | Q = Blue Screen ultimate (charge by hitting)
Glitch Altar recipe: 4 Glitched Fragments, 2 Maces, 1 Dragon Egg, 1 Spire Trim, 1 Silence Trim.
Admin: /glitchmace give mace|fragment <1-8>, /glitchmace event start|stop, /glitchmace forge set|place|remove|unlock

## Version 1.1.0 changes

- **Blue Screen ultimate is now a cinematic.** The caster's screen becomes a camera (spectator-style, so the
  hotbar and HUD are hidden). It orbits a copy of the caster in their own skin lifting the Glitch Mace, which
  switches between Glitched and Corrupted mode faster and faster, ending in a real blue screen.
- **Blue Screen event warning.** The last `event.bsod-seconds` of the warning turn every player's screen into a
  real blue screen (percent counter + glitch frames) with no hotbar. Needs the updated resource pack.
- **All 8 Glitched Fragments have abilities** (hold one, right-click). See `fragments:` in `config.yml`.
- **Glitch Mace buffed:** +75% melee damage, lifesteal, Strength/Speed/Resistance while held, no fall damage,
  bigger radii, shorter cooldowns, faster ultimate charge, 40 damage ultimate.
- An old 1.0.0 `config.yml` is upgraded automatically (saved as `config.v1.yml`); your event/forge/altar/pack settings are kept.
- **You must re-host the new resource pack** (and update its sha1) because it now contains the blue screen textures.

### 1.1.1
- Camera now attaches a few ticks after it is spawned (the client has to know the entity first).
- Blue screen works without the resource pack: the camera sits inside a solid blue room and the text is shown as a title. With the pack you get the full Windows-style screen.
- Ultimate: ground sigil, rising beam, shockwave ring on every mode switch, title card, establishing shot.

### 1.1.2
- Fixed: Paper 26.3 only allows particle dust sizes up to 4.0; the sky glitch used up to 4.5, which threw an error every tick and stopped the blue screen animation.

### 1.1.3
- Without the resource pack the blue screen is now a dark blue room with a Windows-style error (":(", message, % complete) instead of a plain box.
- A fragment in your hand no longer fires its ability when you click an altar.
- If players have the pack installed by hand (not sent by the server), set `resource-pack.assume-loaded: true` so they get the full-screen texture.
