"""Downloads the 360 photos for the environments (Poly Haven, CC0) at build time."""
import json, os, urllib.request

from PIL import Image

# environment -> preferred asset ids, then words to search for if none exists
WANTED = {
    "campfire": (["mossy_forest", "ninomaru_teien"], ["forest"]),
    "lounge": (["lythwood_lounge", "music_hall_01", "hotel_room"], ["lounge", "indoor"]),
    "beach": (["spiaggia_di_mondello", "blouberg_sunrise_2"], ["beach"]),
    "sunrise": (["blouberg_sunrise_1", "kiara_1_dawn", "venice_sunset"], ["sunrise/sunset", "sea"]),
    "lake": (["lake_pier", "lakeside", "golf_course_sunrise"], ["lake"]),
    "stars": (["rogland_clear_night", "satara_night", "dikhololo_night"], ["stars", "night"]),
    "desertnight": (["rogland_moonlit_night", "moonless_golf"], ["desert", "night"]),
    "snownight": (["snowy_park_01", "snowy_forest_path_01"], ["snow"]),
    "sandstorm": (["goegap", "goegap_road"], ["desert"]),
    "forest": (["forest_slope", "mossy_forest", "ninomaru_teien"], ["forest"]),
    "rainforest": (["misty_pines", "phalzer_forest_01"], ["forest", "overcast"]),
    "storm": (["kloofendal_overcast_puresky", "overcast_soil"], ["overcast", "skies"]),
}


def get(url):
    request = urllib.request.Request(url, headers={"User-Agent": "vr-boxes-build"})
    with urllib.request.urlopen(request, timeout=120) as response:
        return response.read()


os.makedirs("app/src/main/assets/env", exist_ok=True)
assets = json.loads(get("https://api.polyhaven.com/assets?t=hdris"))
chosen = []
for name, (ids, words) in WANTED.items():
    matching = sorted(
        (a for a, info in assets.items()
         if all(w in info.get("tags", []) + info.get("categories", []) for w in words)),
        key=lambda a: -assets[a].get("download_count", 0))
    for asset in [i for i in ids if i in assets] + matching[:3]:
        try:
            files = json.loads(get("https://api.polyhaven.com/files/" + asset))
            with open("panorama.jpg", "wb") as out:
                out.write(get(files["tonemapped"]["url"]))
            Image.MAX_IMAGE_PIXELS = None
            photo = Image.open("panorama.jpg").convert("RGB").resize((4096, 2048), Image.LANCZOS)
            if name == "campfire":
                # the same real forest, graded to look like night
                photo = photo.point([int(255 * (i / 255) ** 1.5 * gain)
                                     for gain in (0.24, 0.31, 0.46) for i in range(256)])
            photo.save("app/src/main/assets/env/%s.jpg" % name, quality=85)
            chosen.append("%s=%s" % (name, asset))
            break
        except Exception as error:
            print(name, asset, error)
    else:
        raise SystemExit("No panorama for " + name)
with open("env-list.txt", "w") as out:
    out.write("Environments (Poly Haven, CC0): " + ", ".join(chosen) + "\n")
