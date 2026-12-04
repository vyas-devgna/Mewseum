import { spawnSync } from 'node:child_process';
import { mkdirSync, writeFileSync, rmSync } from 'node:fs';
import { resolve, dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

// Assembly/encoding only. Artwork is created with imagegen, not drawn by this script.
const [heroSource, photoSheet, curatorSheet] = process.argv.slice(2).map((value) => resolve(value));
if (!heroSource || !photoSheet || !curatorSheet) {
  throw new Error('Usage: node scripts/make-assets.mjs hero.png photos-3x2.png curator-4x2.png');
}
const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const out = join(root, 'public/art');
const temp = join(root, '.asset-assembly');
mkdirSync(out, { recursive: true });
mkdirSync(temp, { recursive: true });
function ffmpeg(args) {
  const result = spawnSync('ffmpeg', ['-hide_banner', '-loglevel', 'error', '-y', ...args], { encoding: 'utf8' });
  if (result.status !== 0) throw new Error(result.stderr || 'ffmpeg failed');
}
ffmpeg(['-i', heroSource, '-vf', 'scale=1440:960:flags=lanczos', '-frames:v', '1', '-c:v', 'libwebp', '-quality', '85', join(out, 'hero.webp')]);
const names = ['biscuit-1', 'biscuit-2', 'biscuit-3', 'miso-1', 'miso-2', 'miso-3'];
for (let i = 0; i < names.length; i++) {
  const x = (i % 3) * 512;
  const y = Math.floor(i / 3) * 512;
  ffmpeg(['-i', photoSheet, '-vf', `scale=1536:1024:flags=lanczos,crop=512:512:${x}:${y}`, '-frames:v', '1', '-c:v', 'libwebp', '-quality', '86', join(out, `${names[i]}.webp`)]);
}
// Normalize sheet boundaries to even integers before slicing its eight frames.
for (let i = 0; i < 8; i++) {
  const x = (i % 4) * 444;
  const y = Math.floor(i / 4) * 444;
  ffmpeg(['-i', curatorSheet, '-vf', `scale=1776:888:flags=lanczos,crop=444:444:${x}:${y},scale=256:256:flags=lanczos`, '-frames:v', '1', join(temp, `frame-${i}.png`)]);
}
const durations = [1.2, 0.12, 0.12, 0.28, 0.2, 0.12, 0.12, 0.84];
const concat = durations.map((duration, i) => `file 'frame-${i}.png'\nduration ${duration}`).join('\n') + "\nfile 'frame-0.png'\n";
writeFileSync(join(temp, 'frames.ffconcat'), concat);
ffmpeg(['-f', 'concat', '-safe', '0', '-i', join(temp, 'frames.ffconcat'), '-filter_complex', '[0:v]split[a][b];[a]palettegen=max_colors=64:stats_mode=diff[p];[b][p]paletteuse=dither=bayer:bayer_scale=5', '-fps_mode', 'vfr', '-loop', '0', '-t', '3.04', join(out, 'curator.gif')]);
ffmpeg(['-i', join(temp, 'frame-0.png'), '-frames:v', '1', join(out, 'curator-still.png')]);
for (const size of [192, 512]) {
  ffmpeg(['-i', curatorSheet, '-vf', `scale=1776:888:flags=lanczos,crop=444:444:0:0,scale=${size}:${size}:flags=lanczos`, '-frames:v', '1', join(out, `icon-${size}.png`)]);
}
ffmpeg(['-i', join(out, 'icon-192.png'), '-vf', 'scale=48:48:flags=lanczos', '-frames:v', '1', join(out, 'favicon.png')]);
rmSync(temp, { recursive: true, force: true });
console.log(`Encoded ${names.length + 6} generated assets into ${out}`);
