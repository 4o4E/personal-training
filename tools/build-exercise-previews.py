"""Rebuild checked-in Android exercise previews from full SmartWorkout MP4s (<sourceId>.mp4)."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[1]
ANDROID = ROOT / 'android/src/main'


def build(inputs):
    guides = json.loads((ROOT / 'shared/src/main/resources/smartworkout-source-guides.json').read_text('utf8'))
    posters = ANDROID / 'assets/exercise-posters'
    clips = ANDROID / 'res/raw'
    for folder in (clips, posters):
        folder.mkdir(parents=True, exist_ok=True)
    originals = {}
    index = {}
    for key, guide in sorted(guides.items()):
        url = guide.get('videoUrl')
        if not url:
            continue
        source = inputs / (key + '.mp4')
        with source.open('rb') as stream:
            digest = hashlib.file_digest(stream, 'sha256').hexdigest()
        stem = 'demo_' + digest
        originals.setdefault(stem, source)
        index[url] = stem

    def encode(item):
        stem, source = item
        # At 112dp the tested 420dpi phone draws 294px; 352px also covers a 3x screen.
        # Preserve the complete frame and the original 25fps. The source soundtracks are silent.
        subprocess.run(['ffmpeg', '-hide_banner', '-v', 'error', '-nostdin', '-y', '-threads', '1', '-i', str(source),
                        '-filter_complex_threads', '1', '-filter_complex',
                        '[0:v:0]scale=352:198:force_original_aspect_ratio=decrease:force_divisible_by=2:flags=lanczos,setsar=1,split[motion][still]',
                        '-map', '[motion]', '-an', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', '-crf', '26', '-preset', 'medium', '-threads', '2', '-movflags', '+faststart', str(clips / (stem + '.mp4')),
                        '-map', '[still]', '-frames:v', '1', '-c:v', 'libwebp', '-quality', '65', str(posters / (stem + '.webp'))], check=True)

    with ThreadPoolExecutor(max_workers=5) as pool:
        for _ in pool.map(encode, originals.items()):
            pass
    for folder, suffix in ((clips, '.mp4'), (posters, '.webp')):
        for path in folder.glob('demo_*' + suffix):
            if path.stem not in originals:
                path.unlink()
    (ANDROID / 'assets/exercise-previews.json').write_text(json.dumps(index, sort_keys=True, separators=(',', ':')) + '\n', encoding='utf8')
    print(f'{len(index)} catalog videos, {len(originals)} distinct previews and posters')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('inputs', type=Path)
    build(parser.parse_args().inputs)
