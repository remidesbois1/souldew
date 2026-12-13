// Boundless Black 2's own front sprites (server/lib/boundless-sprites.mjs) and the PNGs souldew serves from them
// (server/lib/romsprites.mjs). The synthetic ROM below follows the hack's graphics layout with pictures and palettes
// that tell each group apart; the last test runs on a real patched ROM when there is one:
//   SOULDEW_TEST_ROMS=/folder/with/roms node --test test/boundless-sprites.test.mjs
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync, existsSync, mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { inflateSync } from 'node:zlib';
import { boundlessSprites } from '../server/lib/boundless-sprites.mjs';
import { cacheSprites, spritePng } from '../server/lib/romsprites.mjs';
import { gen5Species } from '../shared/live/romspecies.mjs';
import { ndsRom, narc } from './fixtures/nds.mjs';

const fileOf = (g) => (g < 753 ? g * 20 : g * 20 + 5);

/** A 96×96 RGCN whose first tile of each OAM block holds `g`'s colours: 1 (64×64), 2 (32×64), 3 (64×32), 4 (32×32). */
function picture(g, { lz = false } = {}) {
  const b = new Uint8Array(0x30 + 4608);
  b.set([0x52, 0x47, 0x43, 0x4e]);
  for (const [tile, v] of [[0, 1], [64, 2], [96, 3], [128, 4]]) b[0x30 + tile * 32] = v | ((g % 15) + 1) << 4;
  if (!lz) return b;
  // LZ11 with literals only: a flag byte 0 before every 8 bytes
  const out = [0x11, b.length & 255, (b.length >> 8) & 255, b.length >> 16];
  for (let i = 0; i < b.length; i += 8) out.push(0, ...b.subarray(i, i + 8));
  return Uint8Array.from(out);
}
/** An RLCN whose colour 1 encodes the group (red, green, blue: 5 bits each) and colour 2 the kind (red 1: shiny). */
function palette(g, shiny) {
  const b = new Uint8Array(0x48);
  b.set([0x52, 0x4c, 0x43, 0x4e]);
  b[0x2a] = g & 255;
  b[0x2b] = g >> 8;
  b[0x2c] = shiny ? 1 : 0;
  return b;
}
const groupOfPalette = (p) => (p[3] >> 3) | ((p[4] >> 3) << 5) | ((p[5] >> 3) << 10);

function record({ s = 0, first = 0, count = 0 } = {}) {
  const b = new Uint8Array(76);
  b[0x1c] = first & 255;
  b[0x1d] = first >> 8;
  b[0x1e] = s;
  b[0x20] = count;
  return b;
}

// Black 2's scheme: Unown (s 0, 3 forms here), Basculin (s 2: 1 form there, its 2nd one the hack's), raw 600 (s 3,
// the last: all its forms). The hack's: Arceus (16 types without a picture, the 17th with one), Charizard's 2 forms.
function rom({ extraGroups = 0 } = {}) {
  const personal = Array.from({ length: 1310 }, () => record());
  personal[201] = record({ count: 3 });
  personal[550] = record({ s: 2, first: 1300, count: 3 });
  personal[600] = record({ s: 3, count: 2 });
  personal[493] = record({ first: 1222, count: 18 });
  personal[6] = record({ first: 1250, count: 3 });
  const total = 1133 + extraGroups;
  const gfx = Array.from({ length: total * 20 + 5 }, () => new Uint8Array(0));
  for (const g of [1, 6, 201, 493, 550, 600, 753, 685, 686, 687, 688, 1129, 1130, 1131, 1132]) {
    gfx[fileOf(g)] = picture(g, { lz: g === 753 });
    gfx[fileOf(g) + 18] = palette(g, false);
    gfx[fileOf(g) + 19] = palette(g, true);
  }
  return ndsRom({ code: 'IMWE', files: { 'a/0/0/4': narc(gfx), 'a/0/1/6': narc(personal) } });
}
const map = [];
for (const n of [1, 6, 201, 493, 550, 600]) map[n] = n;
map[710] = 656; // the hack's first own Pokémon number (raw 710) is its graphics group 753
const SPECIES = { map };

test('Boundless sprites: a picture is four OAM blocks of 8×8 tiles; normal and shiny palettes, compressed or not', () => {
  const all = [...boundlessSprites(rom(), SPECIES)];
  const one = all.find((s) => s.id === 1 && s.form === 0);
  assert.deepEqual([[0, 0], [64, 0], [0, 64], [64, 64]].map(([x, y]) => one.pixels[y * 96 + x]), [1, 2, 3, 4]);
  assert.equal(one.pixels[1], 2, 'the high nibble is the next pixel');
  assert.equal(one.pixels.length, 96 * 96);
  assert.deepEqual([groupOfPalette(one.palette), one.palette[6], one.shiny[6]], [1, 0, 8], 'shiny: its own palette');
  const froakie = all.find((s) => s.id === 656);
  assert.equal(groupOfPalette(froakie.palette), 753, 'the hack\'s Pokémon past raw 709 are 43 groups further, 5 files on');
  assert.equal(froakie.pixels[0], 1, 'LZ11-compressed picture');
});

test('Boundless sprites: Black 2\'s forms by form-sprite index, the hack\'s by personal record – skipping what Black 2 draws', () => {
  const at = Object.fromEntries([...boundlessSprites(rom(), SPECIES)].map((s) => [`${s.id}.${s.form}`, groupOfPalette(s.palette)]));
  assert.deepEqual(at, {
    '1.0': 1, '6.0': 6, '6.1': 1130, '6.2': 1131,
    '201.0': 201, '201.1': 685, '201.2': 686,
    '493.0': 493, '493.17': 1129,
    '550.0': 550, '550.1': 687, '550.2': 1132,
    '600.0': 600, '600.1': 688,
    '656.0': 753,
  });
});

test('Boundless sprites: graphics that don\'t fit the forms give the Pokémon their own sprites only', () => {
  const all = [...boundlessSprites(rom({ extraGroups: 1 }), SPECIES)];
  assert.deepEqual(all.map((s) => s.form), [0, 0, 0, 0, 0, 0, 0]);
  assert.deepEqual([...boundlessSprites(ndsRom({ code: 'IMWE' }), SPECIES)], []);
});

test('Boundless sprites: the cache serves indexed PNGs, the shiny one with its own palette', () => {
  const dir = mkdtempSync(join(tmpdir(), 'souldew-sprites-'));
  try {
    const { key, index } = cacheSprites(rom(), SPECIES, dir);
    assert.match(key, /^[0-9a-f]{40}$/);
    const png = spritePng(dir, key, index[6][2], false);
    assert.deepEqual([...png.subarray(1, 4)], [0x50, 0x4e, 0x47]);
    const chunk = (b, type) => {
      for (let p = 8; p < b.length;) {
        const len = b.readUInt32BE(p);
        if (b.toString('latin1', p + 4, p + 8) === type) return b.subarray(p + 8, p + 8 + len);
        p += 12 + len;
      }
      return null;
    };
    assert.equal(groupOfPalette(chunk(png, 'PLTE')), 1131);
    assert.equal(chunk(spritePng(dir, key, index[6][2], true), 'PLTE')[6], 8);
    const rows = inflateSync(chunk(png, 'IDAT'));
    assert.equal(rows.length, 96 * 49);
    assert.deepEqual([rows[0], rows[1] >> 4, rows[1 + 32]], [0, 1, 2 << 4 | (1131 % 15 + 1)], 'filter byte, then two pixels per byte');
    assert.equal(spritePng(dir, key, 10000, false), null, 'no such sprite');
    assert.equal(spritePng(dir, 'f'.repeat(40), 0, false), null);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

// ---------------------------------------------------------------- a real patched ROM (optional)

const DIR = process.env.SOULDEW_TEST_ROMS;
const real = DIR && existsSync(DIR) ? readdirSync(DIR).filter((f) => /\.nds$/i.test(f)).map((f) => join(DIR, f)).filter((f) => readFileSync(f).subarray(12, 16).toString('latin1') === 'IMWE') : [];

test('real ROM: Boundless Black 2 – every Pokémon\'s sprite, its regional forms and Megas, shiny palettes', { skip: real.length ? false : 'needs a patched Boundless Black 2 ROM in SOULDEW_TEST_ROMS' }, () => {
  for (const file of real) {
    const bytes = new Uint8Array(readFileSync(file));
    const all = [...boundlessSprites(bytes, gen5Species(bytes))];
    const has = (id, form) => all.some((s) => s.id === id && s.form === form);
    assert.equal(new Set(all.map((s) => s.id)).size, 1025, file);
    for (const [id, form] of [[6, 1], [6, 2], [52, 2], [80, 1], [201, 27], [479, 5], [550, 2], [555, 3], [493, 17], [1024, 2]]) assert.ok(has(id, form), `${id} form ${form}`);
    for (let k = 1; k <= 17; k++) assert.ok(has(493, k), `Arceus' type ${k}`);
    const arceus = (k) => all.find((s) => s.id === 493 && s.form === k);
    assert.ok(Buffer.from(arceus(10).pixels).equals(Buffer.from(arceus(0).pixels)), 'his types: his own picture …');
    assert.ok(!Buffer.from(arceus(10).palette).equals(Buffer.from(arceus(0).palette)), '… with a palette of theirs');
    assert.ok(all.every((s) => s.shiny && s.pixels.some(Boolean)), 'a picture and a shiny palette each');
    const x = (id, form) => Buffer.from(all.find((s) => s.id === id && s.form === form).pixels);
    assert.ok(!x(6, 0).equals(x(6, 1)) && !x(6, 1).equals(x(6, 2)), 'Mega Charizard X and Y are their own pictures');
  }
});
