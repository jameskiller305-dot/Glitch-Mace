import json, os, shutil, glob, uuid
from PIL import Image

SRC = "/home/claude/pack/assets/glitchmace/textures/item"
OUT = "/home/claude/bedrock/GlitchMace-Bedrock"
shutil.rmtree(OUT, ignore_errors=True)
os.makedirs(f"{OUT}/textures/items")

# Items that make sense on Bedrock (blue_screen_* are ItemDisplay entities, not inventory items)
names = (["glitch_mace", "glitch_mace_corrupted"]
         + [f"fragment_{i}" for i in range(1, 9)]
         + ["altar_forge"] + [f"altar_{i}" for i in range(1, 9)])

item_tex, flip = {}, []
for n in names:
    shutil.copy(f"{SRC}/{n}.png", f"{OUT}/textures/items/{n}.png")
    meta = json.load(open(f"{SRC}/{n}.png.mcmeta"))["animation"]
    img = Image.open(f"{SRC}/{n}.png")
    w = meta["width"]
    nframes = img.height // w
    frames = []
    for f in meta["frames"]:
        idx, t = (f["index"], f["time"]) if isinstance(f, dict) else (f, meta.get("frametime", 1))
        frames += [idx] * t          # Java per-frame ticks -> repeated indices, 1 tick each
    assert max(frames) < nframes, n
    item_tex[n] = {"textures": f"textures/items/{n}"}
    flip.append({"flipbook_texture": f"textures/items/{n}", "atlas_tile": n,
                 "ticks_per_frame": 1, "frames": frames})

json.dump({"resource_pack_name": "GlitchMace", "texture_name": "atlas.items",
           "texture_data": item_tex}, open(f"{OUT}/textures/item_texture.json", "w"), indent=2)
json.dump(flip, open(f"{OUT}/textures/flipbook_textures.json", "w"), indent=2)

Image.open("/home/claude/pack/pack.png").save(f"{OUT}/pack_icon.png")
json.dump({
  "format_version": 2,
  "header": {"name": "Glitch Mace (Bedrock)", "description": "§9Glitch Mace §8| §5The Last of the Final Glitch",
             "uuid": "6f1d2a3c-8b4e-4c57-9a10-3d5e7b9c1a01", "version": [1, 0, 0], "min_engine_version": [1, 21, 0]},
  "modules": [{"type": "resources", "uuid": "b2c4e6a8-1d3f-4a5b-8c7d-9e0f1a2b3c02", "version": [1, 0, 0]}]
}, open(f"{OUT}/manifest.json", "w"), indent=2)

# ---- Geyser v2 custom item mappings (must match the item_model + base material the plugin uses)
def d(model, ident, name, icon):
    return {"type": "definition", "model": f"glitchmace:{model}", "bedrock_identifier": f"glitchmace:{ident}",
            "display_name": name, "bedrock_options": {"icon": icon, "displayhandheld": True} if "mace" in icon
            else {"icon": icon}}
FN = ["Null","Overflow","Segfault","Stack","Leak","Kernel","Deadlock","Fatal"]
items = {"minecraft:mace": [d("glitch_mace","glitch_mace","Glitch Mace","glitch_mace"),
                            d("glitch_mace_corrupted","glitch_mace_corrupted","Glitch Mace","glitch_mace_corrupted")],
         "minecraft:echo_shard": [], "minecraft:nether_star": []}
for i in range(1, 9):
    items["minecraft:echo_shard"].append(d(f"fragment_{i}", f"fragment_{i}", "Glitched Fragment", f"fragment_{i}"))
    items["minecraft:echo_shard"].append(d(f"altar_{i}", f"altar_{i}", f"{FN[i-1]} Altar", f"altar_{i}"))
    # craft-button in the altar menu uses NETHER_STAR as the base item
    items["minecraft:nether_star"].append(d(f"fragment_{i}", f"fragment_{i}_btn", "Craft Glitched Fragment", f"fragment_{i}"))
items["minecraft:echo_shard"].append(d("altar_forge","altar_forge","Rift Forge","altar_forge"))
items["minecraft:nether_star"].append(d("glitch_mace","glitch_mace_btn","Forge the Glitch Mace","glitch_mace"))
os.makedirs("/home/claude/bedrock/geyser_mappings", exist_ok=True)
json.dump({"format_version": 2, "items": items},
          open("/home/claude/bedrock/geyser_mappings/glitchmace_items.json", "w"), indent=2)
print("ok", len(names), "textures;", sum(len(v) for v in items.values()), "mappings")
