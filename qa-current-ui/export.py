"""Export compressed copies of synthetic screenshots through the archived job log."""

import base64
import gzip
from hashlib import sha256
from io import BytesIO
from pathlib import Path

from PIL import Image

evidence = Path("evidence")


def emit(filename, data):
    body = base64.b64encode(data).decode("ascii")
    blocks = [body[index:index + 4500] for index in range(0, len(body), 4500)]
    digest = sha256(data).hexdigest()
    for index, block in enumerate(blocks, 1):
        print(f"YFUSE_UI_EVIDENCE {filename} {digest} {index}/{len(blocks)} {block}", flush=True)


for path in sorted(evidence.glob("*.png")):
    with Image.open(path) as image:
        image.thumbnail((580, 960), Image.Resampling.LANCZOS)
        buffer = BytesIO()
        image.save(buffer, "WEBP", quality=72, method=4)
        emit(path.stem + ".webp", buffer.getvalue())

for name in ("manifest.json", "emulator.txt", "package.txt"):
    path = evidence / name
    if path.is_file():
        emit(name + ".gz", gzip.compress(path.read_bytes(), mtime=0))
