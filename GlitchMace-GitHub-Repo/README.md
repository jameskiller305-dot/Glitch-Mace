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
