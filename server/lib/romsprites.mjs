// Local front sprites only. A scan packs both palettes and the 4-bit pixels into fixed-size records; only a
// requested image is compressed. The content key lets randomized runs share one cache without sharing ROM paths.
import { createHash } from 'node:crypto';
import { existsSync, mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { deflateSync } from 'node:zlib';
import { crc32 } from '../../shared/checksum.mjs';
import { readRange, writeFileAtomic } from './fsutil.mjs';
import { boundlessSprites } from './boundless-sprites.mjs';

const SIDE = 96;
const PALETTE = 16 * 3;
const RECORD = 2 * PALETTE + SIDE * (1 + SIDE / 2);
const file = (cacheDir, key) => join(cacheDir, 'romloc', `${key}.sprites`);

export function cacheSprites(rom, species, cacheDir) {
  const index = [];
  const records = [];
  for (const { id, form, pixels, palette, shiny } of boundlessSprites(rom, species)) {
    const record = Buffer.alloc(RECORD);
    record.set(palette);
    record.set(shiny || palette, PALETTE);
    let dst = 2 * PALETTE;
    for (let src = 0; src < pixels.length; src += 2) {
      if (src % SIDE === 0) dst++; // PNG scanline filter: none
      record[dst++] = pixels[src] << 4 | pixels[src + 1];
    }
    (index[id] ||= [])[form] = records.length;
    records.push(record);
  }
  if (!records.length) return null;
  const bytes = Buffer.concat(records);
  const key = createHash('sha1').update(bytes).digest('hex');
  if (!existsSync(file(cacheDir, key))) {
    mkdirSync(join(cacheDir, 'romloc'), { recursive: true });
    writeFileAtomic(file(cacheDir, key), bytes);
  }
  return { key, index };
}

export function spritesCached(cacheDir, sprites) {
  return !sprites || existsSync(file(cacheDir, sprites.key));
}

function chunk(type, data) {
  const b = Buffer.alloc(12 + data.length);
  b.writeUInt32BE(data.length);
  b.write(type, 4, 'ascii');
  b.set(data, 8);
  b.writeUInt32BE(crc32(b.subarray(4, -4)), 8 + data.length);
  return b;
}

const header = Buffer.concat([Buffer.from('89504e470d0a1a0a', 'hex'),
  chunk('IHDR', [0, 0, 0, SIDE, 0, 0, 0, SIDE, 4, 3, 0, 0, 0])]);
const transparent = chunk('tRNS', [0]);
const end = chunk('IEND', []);

/** The route accepts only a hex content key and a decimal record number, never a path. */
export function spritePng(cacheDir, key, index, shiny) {
  const path = file(cacheDir, key);
  if (!existsSync(path)) return null;
  const record = readRange(path, index * RECORD, RECORD);
  if (record.length !== RECORD) return null;
  const start = shiny ? PALETTE : 0;
  return Buffer.concat([header, chunk('PLTE', record.subarray(start, start + PALETTE)), transparent,
    chunk('IDAT', deflateSync(record.subarray(2 * PALETTE))), end]);
}
