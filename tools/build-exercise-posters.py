"""Build the offline phone-sized stills for catalog exercises without a motion demo."""
from concurrent.futures import ThreadPoolExecutor
from io import BytesIO
import json
from pathlib import Path
from urllib.parse import quote
from urllib.request import Request, urlopen
from PIL import Image, ImageOps

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'android/src/main/assets/exercise-illustrations'


def build(media):
    url = quote(media['sourceUrl'], safe=':/?&=%@+,()')
    svg = media['mimeType'] == 'image/svg+xml'
    final = OUT / (media['fileName'] + ('' if svg else '.webp'))
    if final.exists():
        return
    with urlopen(Request(url, headers={'User-Agent': 'TrainingCatalogAssets/1.0'}), timeout=40) as response:
        data = response.read()
    part = final.with_suffix(final.suffix + '.part')
    if svg:
        import xml.etree.ElementTree as ET
        assert ET.fromstring(data).tag.rsplit('}', 1)[-1] == 'svg', url
        part.write_bytes(data)
    else:
        with Image.open(BytesIO(data)) as im:
            image = ImageOps.exif_transpose(im)
            image.thumbnail((352, 352), Image.Resampling.LANCZOS)
            image.save(part, format='WEBP', quality=68, method=5)
    part.replace(final)


if __name__ == '__main__':
    OUT.mkdir(parents=True, exist_ok=True)
    media = [row['data'] for row in json.loads((ROOT / 'shared/src/main/resources/catalog.json').read_text('utf8')) if row['kind'] == 'media' and not row.get('deleted')]
    with ThreadPoolExecutor(max_workers=8) as pool:
        futures = [(m, pool.submit(build, m)) for m in media]
        errors = []
        for m, future in futures:
            try:
                future.result()
            except Exception as exc:
                errors.append((m['fileName'], str(exc)))
    if errors:
        raise SystemExit(errors)
    print(f'{len(media)} catalog illustrations')
