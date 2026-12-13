"""Attach only the four bundled covers to a disposable Emby server over loopback."""
import base64
from pathlib import Path
import sys
import time
from urllib.request import Request

sys.path.insert(0, "qa-scrub")
import emby


def populate():
    for _ in range(20):
        try:
            emby.root = "http://127.0.0.1:18196/emby"
            emby.call("/System/Info/Public")
            break
        except OSError:
            time.sleep(.5)
    secret = Path("qa-emby-local/local.secret").read_text().strip()
    auth = emby.call("/Users/AuthenticateByName", {"Username": "seekqa", "Pw": secret})
    emby.token = auth["AccessToken"]
    try:
        config = emby.call("/System/Configuration")
        config["ServerName"] = "Cinema"
        emby.call("/System/Configuration", config)
    except OSError:
        pass
    path = "/Users/" + auth["User"]["Id"] + "/Items"
    media = Path("qa-media")
    titles = {p.stem for p in media.glob("*.mp4")}
    for _ in range(24):
        items = emby.call(path, query={"Recursive": "true", "IncludeItemTypes": "Movie,Video"})["Items"]
        if titles.issubset({item["Name"] for item in items}):
            break
        time.sleep(1)
    count = 0
    for item in items:
        title = item["Name"]
        if title not in titles:
            continue
        endpoint = emby.root + "/Items/" + str(int(item["Id"])) + "/Images/"
        for role, suffix in (("Primary", ".jpg"), ("Backdrop", "-fanart.jpg")):
            data = base64.b64encode((media / (title + suffix)).read_bytes())
            headers = {**emby.hdr, "X-Emby-Token": emby.token, "Content-Type": "image/jpeg"}
            try:
                with emby.op.open(Request(endpoint + role, data=data, headers=headers), timeout=20) as response:
                    count += int(200 <= response.status < 300)
            except OSError:
                # Some versions only allow the media scanner to supply backgrounds.
                continue
    print("Bundled artwork registered", count, flush=True)


if __name__ == "__main__":
    try:
        populate()
    except Exception as error:
        print("Local poster import incomplete", type(error).__name__, flush=True)
