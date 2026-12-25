#!/usr/bin/env python3
"""Make a Custom Stickers .zip from a Telegram sticker link, in order and tagged with emoji.

    python3 telegram_pack.py https://t.me/addstickers/PackName

Asks for a bot token (free, from @BotFather). Works with any Custom Stickers build that has
Import pack. Animated and video stickers are saved as their still preview.
"""
import getpass
import json
import re
import sys
import urllib.error
import urllib.request
import uuid
import zipfile


def get(url):
    try:
        with urllib.request.urlopen(url, timeout=30) as response:
            return response.read()
    except urllib.error.HTTPError as error:
        # The URL holds the token, so only the status is shown.
        sys.exit({400: "Telegram has no sticker pack with this link.",
                  401: "Telegram did not accept this bot token.",
                  404: "Telegram did not accept this bot token."}.get(
                      error.code, f"Telegram answered with error {error.code}."))
    except urllib.error.URLError:
        sys.exit("Could not reach Telegram.")


def build(name, token, fetch=get):
    api = "https://api.telegram.org"

    def call(method):
        return json.loads(fetch(f"{api}/bot{token}/{method}"))["result"]

    pack = call(f"getStickerSet?name={name}")
    stickers, tags, images = [], {}, {}
    for number, sticker in enumerate(pack["stickers"], 1):
        still = sticker.get("is_animated") or sticker.get("is_video")
        source = sticker.get("thumbnail") if still else sticker
        if not source:
            continue
        path = call(f"getFile?file_id={source['file_id']}")["file_path"]
        data = fetch(f"{api}/file/bot{token}/{path}")
        kind = "webp" if data[8:12] == b"WEBP" else "png" if data[1:4] == b"PNG" else None
        if kind is None:
            print(f"Skipped sticker {number}: not a WebP or PNG image")
            continue
        file = f"{uuid.uuid4().hex}.{kind}"
        stickers.append(file)
        images[file] = data
        if sticker.get("emoji"):
            tags[file] = sticker["emoji"]
        print(f"{number}/{len(pack['stickers'])}", end="\r")
    index = {"version": 1, "packs": [{"id": uuid.uuid4().hex, "name": pack["title"][:60],
                                       "stickers": stickers, "tags": tags}]}
    with zipfile.ZipFile(f"{name}.zip", "w", zipfile.ZIP_DEFLATED) as archive:
        archive.writestr("pack.json", json.dumps(index, ensure_ascii=False))
        for file, data in images.items():
            archive.writestr(file, data)
    print(f"Saved {name}.zip with {len(stickers)} stickers")


if __name__ == "__main__":
    link = sys.argv[1] if len(sys.argv) > 1 else input("Sticker link: ")
    match = re.search(r"([A-Za-z][A-Za-z0-9_]{0,63})/?$", link.strip())
    if not match:
        sys.exit("Paste a t.me/addstickers link.")
    build(match.group(1), getpass.getpass("Bot token (hidden while you type): ").strip())
