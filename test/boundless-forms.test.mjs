// What boundlessInfo (shared/live/boundless.mjs) reads from Boundless Black 2: names by National Dex number, the game's
// move and ability text, each Pokémon's forms – regional forms, Megas, bridge indexes – from the personal data. The
// synthetic ROM below carries no game data (every number comes from this test); the last test runs on a real patched
// ROM when there is one:
//   SOULDEW_TEST_ROMS=/folder/with/roms node --test test/boundless-forms.test.mjs
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync, existsSync } from 'node:fs';
import { join } from 'node:path';
import { boundlessInfo } from '../shared/live/boundless.mjs';
import { gen5Species } from '../shared/live/romspecies.mjs';
import { ndsRom, narc, gen5Text } from './fixtures/nds.mjs';

// raw species numbers: 1–649 are National Dex numbers, the later Pokémon follow at 710 in an order of their own
const rawOf = (n) => (n <= 649 ? n : 710 + (n - 650));
const order = () => {
  const o = Buffer.alloc(2050);
  for (let n = 1; n <= 1025; n++) o.writeUInt16LE(rawOf(n), (n - 1) * 2);
  return o;
};
function record({ stats = [50, 60, 70, 80, 90, 100], abilities = [1, 2, 3], high = null, first = 0, count = 0 } = {}) {
  const b = new Uint8Array(76);
  // (stored as HP, Atk, Def, Speed, Sp. Atk, Sp. Def)
  b.set([stats[0], stats[1], stats[2], stats[5], stats[3], stats[4]], 0);
  b[6] = 11;
  b[7] = 11;
  b.set(abilities, 24);
  b[28] = first & 255;
  b[29] = first >> 8;
  b[32] = count;
  if (high) {
    b.set(high, 53);
    b.set([0x42, 0x32, 1], 57); // the "B2" mark
  }
  return b;
}
function rom({ code = 'IMWE' } = {}) {
  const names = ['', ...Array.from({ length: 649 }, (_, i) => `Mon${i + 1}`)];
  while (names.length < 710) names.push('');
  for (let n = 650; n <= 1025; n++) names.push(`Mon${n}`);
  names[rawOf(700)] = 'ClippedNam';
  const texts = Array.from({ length: 404 }, () => gen5Text(['']));
  texts[90] = gen5Text(names);
  texts[374] = gen5Text(['-', 'Stench', 'Drizzle']);
  texts[403] = gen5Text(['-----', 'Pound', ...Array.from({ length: 700 }, (_, i) => `Move${i + 2}`)]);
  const personal = Array.from({ length: 1110 }, (_, i) => record({ stats: [10, 20, 30, 40, 50, 60].map((v) => v + (i % 7)) }));
  // Rattata (19): Alolan form at 1102; Charizard (6): Megas X, Y and a third at 1103–1105; Mon1000: a marked record at 1107
  personal[19] = record({ first: 1102, count: 2 });
  personal[1102] = record({ stats: [30, 56, 35, 25, 35, 72] });
  personal[6] = record({ stats: [78, 84, 78, 109, 85, 100], first: 1103, count: 4 });
  personal[1103] = record({ stats: [78, 130, 111, 130, 85, 100] });
  personal[1104] = record({ stats: [78, 104, 78, 159, 115, 100] });
  personal[1105] = record({ stats: [78, 104, 78, 109, 85, 100] }); // (looks different only)
  // Slowbro (80): Galar form first, Mega second – the hack's own numbering
  personal[80] = record({ stats: [95, 75, 110, 100, 80, 30], first: 1106, count: 3 });
  personal[1106] = record({ stats: [95, 100, 95, 100, 70, 30] });
  personal[1107] = record({ stats: [95, 75, 180, 130, 80, 30], abilities: [12, 20, 144], high: [0, 1, 0] });
  personal[rawOf(1000)] = record({ stats: [70, 71, 72, 73, 74, 75], abilities: [7, 0, 9], high: [1, 0, 1], first: 1108, count: 2 });
  personal[1108] = record({ stats: [70, 130, 72, 73, 74, 75] });
  const moveData = Array.from({ length: 702 }, (_, i) => {
    const d = new Uint8Array(36);
    if (i === 33) d.set([0, 0, 1, 40, 100, 35], 0); // Tackle: Normal, physical, 40, PP 35
    if (i === 52) d.set([9, 0, 2, 90, 100, 15], 0); // a special Fire move
    return d;
  });
  return ndsRom({ code, files: { 'a/0/0/2': narc(texts), 'a/0/1/6': narc(personal), 'a/0/2/1': narc(moveData), 'a/0/9/7': narc([[], [], [], order()]) } });
}
const at = (n, name) => Object.assign([], { [n]: name });
const info = (r = rom(), opts) => boundlessInfo(r, gen5Species(r), opts);

test('Boundless: only the real layout reads – another game code, a species table that isn’t its own, no data: null', () => {
  assert.equal(boundlessInfo(rom({ code: 'IREO' }), gen5Species(rom({ code: 'IREO' }))), null);
  assert.equal(boundlessInfo(rom(), null), null);
  assert.equal(boundlessInfo(rom(), { engine: 'vanilla' }), null);
  assert.equal(boundlessInfo(new Uint8Array(10), { map: [] }), null);
  assert.notEqual(info(), null);
});

test('Boundless: names by National Dex number, the later Pokémon through their own raw numbers; clipped ones completed when unique', () => {
  const i = info();
  assert.equal(i.names[1], 'Mon1');
  assert.equal(i.names[650], 'Mon650');
  assert.equal(i.names[1025], 'Mon1025');
  assert.equal(i.names[700], 'ClippedNam');
  assert.equal(info(rom(), { dexNames: [[], at(700, 'ClippedName')] }).names[700], 'ClippedName');
  assert.equal(info(rom(), { dexNames: [at(700, 'Other')] }).names[700], 'ClippedNam', 'a name that doesn’t continue the game’s is no completion');
});

test('Boundless: moves, abilities and the moves’ type and power by the game’s numbers', () => {
  const i = info();
  assert.equal(i.moves[1], 'Pound');
  assert.equal(i.abilities[2], 'Drizzle');
  assert.deepEqual(i.moveData[33], { type: 0, power: 40, cls: 'physical' });
  assert.deepEqual(i.moveData[52], { type: 9, power: 90, cls: 'special' });
  assert.equal(i.moveData[1], null, 'no PP: not a move');
});

test('Boundless: every Pokémon has form 0 in the order HP Atk Def SpA SpD Spe; a marked record carries its abilities’ high bytes', () => {
  const i = info();
  assert.equal(Object.keys(i.forms).length, 1025);
  assert.deepEqual(i.forms[80][0], { kind: null, stats: [95, 75, 110, 100, 80, 30], abilities: [1, 2, 3] });
  assert.deepEqual(i.forms[1000][0].abilities, [7 | (1 << 8), 0, 9 | (1 << 8)]);
  assert.equal(i.forms[1000][0].bridgeId, undefined, 'the species’ own record has no bridge index of its own');
});

test('Boundless: forms are named by the hack’s own numbering – regional, Mega X/Y, Gigantamax', () => {
  const f = info().forms;
  assert.equal(f[19][1].kind, 'alola');
  assert.deepEqual([f[6][1].kind, f[6][2].kind, f[6][3].kind], ['megaX', 'megaY', 'gmax'], 'Charizard’s 3rd form: its Gigantamax, by number');
  assert.equal(f[6][1].abilities, null, 'a Mega whose record repeats its species’ abilities has none of its own here');
  assert.deepEqual([f[80][1].kind, f[80][2].kind], ['galar', 'mega'], 'Galar first, the Mega second');
  assert.deepEqual(f[80][2].stats, [95, 75, 180, 130, 80, 30]);
  assert.deepEqual(f[80][2].abilities, [12, 20 | 256, 144], 'a marked record’s high bytes');
  assert.deepEqual(f[80][1].abilities, [1, 2, 3], 'an unmarked one reads the low bytes only');
  assert.equal(f[1000][1].kind, 'mega');
});

test('Boundless: bridge indexes follow the randomizer bridge’s list – 1026 for the first form, species in National Dex order', () => {
  const f = info().forms;
  assert.deepEqual([f[6][1].bridgeId, f[6][2].bridgeId, f[6][3].bridgeId], [1026, 1027, 1028]);
  assert.equal(f[19][1].bridgeId, 1029);
  assert.deepEqual([f[80][1].bridgeId, f[80][2].bridgeId], [1030, 1031]);
  assert.equal(f[1000][1].bridgeId, 1032);
});

// ---------------------------------------------------------------- a real patched ROM (optional)

const DIR = process.env.SOULDEW_TEST_ROMS;
const real = DIR && existsSync(DIR) ? readdirSync(DIR).filter((f) => /\.nds$/i.test(f)).map((f) => join(DIR, f)).filter((f) => readFileSync(f).subarray(12, 16).toString('latin1') === 'IMWE') : [];

test('real ROM: Boundless Black 2 – Slowbro’s and Meowth’s forms, 1,025 names, the move table', { skip: real.length ? false : 'needs a patched Boundless Black 2 ROM in SOULDEW_TEST_ROMS' }, () => {
  for (const file of real) {
    const bytes = new Uint8Array(readFileSync(file));
    const i = boundlessInfo(bytes, gen5Species(bytes));
    assert.ok(i, file);
    assert.equal(i.moves.length, 920);
    assert.deepEqual([i.forms[80][1].kind, i.forms[80][2].kind], ['galar', 'mega'], file);
    assert.deepEqual([1, 2, 3].map((k) => i.forms[52][k].kind), ['alola', 'galar', 'gmax'], file);
    assert.deepEqual([1, 2, 3].map((k) => i.forms[6][k].kind), ['megaX', 'megaY', 'gmax']);
    assert.ok(i.names.slice(1).every(Boolean), 'a name for every Pokémon');
    const ids = Object.values(i.forms).flatMap((fs) => Object.values(fs).map((x) => x.bridgeId).filter(Boolean));
    assert.equal(ids[0], 1026);
    assert.ok(ids.every((v, k) => v === 1026 + k), 'consecutive');
  }
});
