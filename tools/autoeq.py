"""Rebuild the offline catalogue from AutoEq's recommended GraphicEQ profiles."""
from bisect import bisect_left
from hashlib import sha256
from io import BytesIO
from math import log
from pathlib import Path
from urllib.request import urlopen
from zipfile import ZipFile

REVISION = "7ae0f56d53074872b028649617a22bbb4232feb7"
BASE = f"https://raw.githubusercontent.com/jaakkopasanen/AutoEq/{REVISION}/"
ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"
# EqBand.FREQUENCIES_32_HZ, in the same order as the DSP.
CENTRES = (20, 25, 31.5, 40, 50, 63, 80, 100, 125, 160, 200, 250, 315, 400,
           500, 630, 800, 1000, 1250, 1600, 2000, 2500, 3150, 4000, 5000,
           6300, 8000, 10000, 12500, 16000, 18000, 20000)


def sample(points, hz):
    i = bisect_left(points, (hz,))
    if i == 0 or i == len(points):
        return points[0 if i == 0 else -1][1]
    lo, a = points[i - 1]
    hi, b = points[i]
    return a + (b - a) * log(hz / lo) / log(hi / lo)


def catalogue(data):
    index = urlopen(BASE + "results/README.md", timeout=30).read().decode()
    names = sorted(line.split("](./")[0][3:] for line in index.splitlines() if line.startswith("- ["))
    # Archive entries follow the original names in sorted order. Some brands
    # share ZIP paths (NF Audio vs NF ACOUS), so read each ZipInfo separately.
    with ZipFile(BytesIO(data)) as archive:
        for name, entry in zip(names, archive.infolist(), strict=True):
            path = entry.filename
            _, brand, model = path.removesuffix(".txt").split("/")
            assert name.casefold().endswith(model.casefold()), (name, model)
            text = archive.read(entry).decode().removeprefix("GraphicEQ: ")
            points = [tuple(map(float, pair.split())) for pair in text.strip("; \n").split(";")]
            gains = [str(round(10 * sample(points, hz))) for hz in CENTRES]
            yield f"{name}\t{','.join(gains)}\n"


if __name__ == "__main__":
    data = urlopen(BASE + "results/hesuvi.zip", timeout=60).read()
    assert sha256(data).hexdigest() == "96cc6df6cad65523c120cfd263f2c42a32eeb8a14a82dbfda25f23699c50c00b"
    rows = sorted(catalogue(data), key=str.casefold)
    assert len(set(row.split("\t")[0] for row in rows)) == len(rows) == 6033
    (ASSETS / "autoeq.tsv").write_text("".join(rows), encoding="utf-8")
    (ASSETS / "AutoEq-LICENSE.txt").write_bytes(urlopen(BASE + "LICENSE", timeout=30).read())
