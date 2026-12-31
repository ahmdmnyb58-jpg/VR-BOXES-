"""Downloads real recordings from Wikimedia Commons (free licences) at build time."""
import html, json, os, re, subprocess, time
import urllib.error, urllib.parse, urllib.request

import imageio_ffmpeg

# Fixed recordings, so every build sounds the same
PINNED = {
    "rain": "Heavy rain in Glenshaw, PA.ogg",
    "wind": "20221229 - Abisko Turiststation at night - Wind and snow.wav",
    "waves": "Sea waves.wav",
    "fire": "Campfire sound ambience.ogg",
    "thunder": "Summer thunderstorm in the woods.ogg",
    "crickets": "Cricket Gryllus bimaculatus Chirps.oga",
    "birds": "Home Dawn Chorus 2020-04-28 0600.mp3",
    "crowd": "Restaurant ambience.ogg",
}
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


def lookup(file):
    """Address, length and credit of one named recording, only if it is free to use."""
    query = urllib.parse.urlencode({
        "action": "query", "format": "json", "titles": "File:" + file,
        "prop": "imageinfo", "iiprop": "url|size|extmetadata"})
    pages = json.loads(get("https://commons.wikimedia.org/w/api.php?" + query))
    info = next(iter(pages["query"]["pages"].values()))["imageinfo"][0]
    meta = info.get("extmetadata", {})
    licence = meta.get("LicenseShortName", {}).get("value", "")
    if not (licence.startswith("CC0") or licence == "Public domain"
            or re.match(r"CC BY(-SA)? \d", licence)):
        raise ValueError("licence " + licence)
    author = meta.get("Artist", {}).get("value", "")
    author = " ".join(html.unescape(re.sub("<[^>]+>", "", author)).split())[:40]
    return info["url"], float(info.get("duration", 0)), "%s, %s" % (author or "unknown", licence)


ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
os.makedirs("app/src/main/assets/sound", exist_ok=True)
chosen, credits = [], []
for name, file in PINNED.items():
    once = name == "thunder"
    done = False
    for attempt in range(1):
        for title in ["File:" + file]:
            try:
                time.sleep(3)
                url, length, credit = lookup(file)
                with open("sound.bin", "wb") as out:
                    out.write(get(url))
                target = "app/src/main/assets/sound/%s.ogg" % name
                seconds = min(length, 60)
                # some recordings have long stretches of pure silence
                if name == "birds":
                    subprocess.run([ffmpeg, "-y", "-loglevel", "error", "-i", "sound.bin", "-af",
                                    "silenceremove=start_periods=1:start_threshold=-60dB:"
                                    "stop_periods=-1:stop_duration=1:stop_threshold=-60dB",
                                    "trimmed.wav"], check=True)
                    os.replace("trimmed.wav", "sound.bin")
                    length = os.path.getsize("sound.bin") / 176400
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
