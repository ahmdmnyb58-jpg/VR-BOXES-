"""Downloads real recordings from Wikimedia Commons (free licences) at build time."""
import html, json, os, re, subprocess, time
import urllib.error, urllib.parse, urllib.request

import imageio_ffmpeg

# sound -> searches, and words one of which the file name must contain
WANTED = {
    "rain": (["rain ambience", "rain falling", "heavy rain"], ["rain"]),
    "wind": (["wind blowing", "strong wind", "wind"], ["wind"]),
    "waves": (["ocean waves", "sea waves beach", "waves shore"], ["wave", "ocean", "sea", "surf"]),
    "fire": (["fire crackling", "campfire", "fireplace"], ["fire"]),
    "thunder": (["thunder", "thunderstorm"], ["thunder"]),
    "crickets": (["crickets night", "crickets chirping", "cricket insect"], ["cricket"]),
    "birds": (["birds singing forest", "dawn chorus", "birdsong"], ["bird", "dawn"]),
    "crowd": (["crowd chatter", "restaurant ambience", "people talking crowd"],
              ["crowd", "restaurant", "chatter", "cafe", "murmur"]),
}
UNWANTED = ["pronunciation", "ll-q", "music", "song", "speech", "anthem", "symphony",
            "wind instrument", "firework", "gun", "rainbow", "seattle"]
HEADERS = {"User-Agent": "vr-boxes-build/1.0 (https://github.com/ahmdmnyb58-jpg/VR-BOXES-)"}


def get(url):
    for attempt in range(5):
        try:
            request = urllib.request.Request(url, headers=HEADERS)
            with urllib.request.urlopen(request, timeout=90) as r:
                return r.read()
        except urllib.error.HTTPError as error:
            if error.code != 429 or attempt == 4:
                raise
            time.sleep(15 * (attempt + 1))


def candidates(search, words):
    query = urllib.parse.urlencode({
        "action": "query", "format": "json", "generator": "search", "gsrnamespace": 6,
        "gsrsearch": "filetype:audio " + search, "gsrlimit": 50,
        "prop": "imageinfo", "iiprop": "url|size|mime|extmetadata"})
    # the server answers with nothing when asked too fast, so wait and ask again
    for attempt in range(5):
        pages = json.loads(get("https://commons.wikimedia.org/w/api.php?" + query))
        if "query" in pages:
            break
        print("retry", search, json.dumps(pages)[:200])
        time.sleep(8 * (attempt + 1))
    pages = pages.get("query", {}).get("pages", {}).values()
    print("search", search, "->", len(pages), "files")
    for page in sorted(pages, key=lambda p: p.get("index", 0)):
        title = page["title"].lower()
        info = page.get("imageinfo", [{}])[0]
        licence = info.get("extmetadata", {}).get("LicenseShortName", {}).get("value", "")
        # free to use; CC BY ones must name their author, which the app does
        free = (licence.startswith("CC0") or licence == "Public domain"
                or re.match(r"CC BY(-SA)? \d", licence))
        if not free:
            continue
        if "midi" in info.get("mime", "") or any(w in title for w in UNWANTED):
            continue
        if not any(w in title for w in words) or info.get("size", 0) > 40_000_000:
            continue
        author = info.get("extmetadata", {}).get("Artist", {}).get("value", "")
        author = " ".join(html.unescape(re.sub("<[^>]+>", "", author)).split())[:40]
        yield (page["title"], info["url"], float(info.get("duration", 0)),
               "%s, %s" % (author or "unknown", licence))


ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
os.makedirs("app/src/main/assets/sound", exist_ok=True)
chosen, credits = [], []
for name, (searches, words) in WANTED.items():
    once = name == "thunder"
    done = False
    for search in searches:
        if done:
            break
        try:
            time.sleep(4)
            found = list(candidates(search, words))
        except Exception as error:
            print(name, search, error)
            continue
        for title, url, length, credit in found:
            if length < (4 if once else 15):
                continue
            try:
                with open("sound.bin", "wb") as out:
                    out.write(get(url))
                target = "app/src/main/assets/sound/%s.ogg" % name
                seconds = min(length, 60)
                if once:
                    chain = "[0:a]atrim=0:20,loudnorm=I=-16[out]"
                else:
                    # the end is blended into the beginning, so it repeats without a click
                    chain = ("[0:a]asplit[a][b];[a]atrim=3:%f,asetpts=PTS-STARTPTS[body];"
                             "[b]atrim=0:3,asetpts=PTS-STARTPTS[head];"
                             "[body][head]acrossfade=d=3,loudnorm=I=-20[out]" % seconds)
                subprocess.run([ffmpeg, "-y", "-loglevel", "error", "-i", "sound.bin",
                                "-filter_complex", chain, "-map", "[out]", "-ar", "44100",
                                "-ac", "2", "-c:a", "libvorbis", "-q:a", "4", target], check=True)
                chosen.append("%s=%s (%s)" % (name, title[5:], credit))
                credits.append("%s: %s - %s" % (name, title[5:][:34], credit))
                done = True
                break
            except Exception as error:
                print(name, title, error)
    if not done:
        chosen.append("%s=made on the phone" % name)
with open("app/src/main/assets/sound/credits.txt", "w") as out:
    out.write("\n".join(credits))
with open("env-list.txt", "a") as out:
    out.write("Sounds (Wikimedia Commons, edited to loop): " + "; ".join(chosen) + "\n")
