// Optional integration test: SOULDEW_TEST_ROMS with a patched IMWE .nds and optionally retail IREO as a control.
// Exercise the wizard's inspection, the bundled bridge, and the rebuilt files, not only the spoiler log.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { closeSync, existsSync, mkdtempSync, openSync, readFileSync, readdirSync, readSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { PRESETS, buildValues, valuesForGame, toProperties } from '../shared/randomizer-options.mjs';
import { listNdsFiles, ndsFile, parseNarc } from '../shared/nds.mjs';
import { gen5Species } from '../shared/live/romspecies.mjs';
import { gen5Messages } from '../shared/live/romloc.mjs';

const dir = process.env.SOULDEW_TEST_ROMS;
const inputs = new Map();
if (dir && existsSync(dir)) for (const file of readdirSync(dir).filter((f) => /\.nds$/i.test(f))) {
  const path = join(dir, file);
  const fd = openSync(path, 'r');
  const code = Buffer.alloc(4);
  try { readSync(fd, code, 0, 4, 12); } finally { closeSync(fd); }
  if (['IMWE', 'IREO'].includes(code.toString())) inputs.set(code.toString(), path);
}

function tables(rom) {
  const files = listNdsFiles(rom);
  const archive = (path) => parseNarc(ndsFile(rom, path, files));
  return { personal: archive('a/0/1/6'), wild: archive('a/1/2/7'), trainers: archive('a/0/9/1'), parties: archive('a/0/9/2'),
    evos: archive('a/0/1/9'), moves: archive('a/0/1/8'), text: archive('a/0/0/2') };
}

function checkBoundless(rom, data, original, preset) {
  const { map } = gen5Species(rom);
  const out = tables(rom);
  const abilities = gen5Messages(out.text[374]);
  assert.equal(new Set(map.filter(Boolean)).size, 1025);
  assert.equal(out.personal.length, original.personal.length);
  assert.deepEqual(out.personal.slice(650, 685), original.personal.slice(650, 685), 'no rolls into Pokéstar props');
  for (let raw = 1; raw < map.length; raw++) {
    if (!map[raw]) continue;
    const p = data.pokemon[map[raw] - 1];
    const b = out.personal[raw];
    assert.equal(p.id, map[raw]);
    assert.deepEqual(p.stats, [b[0], b[1], b[2], b[4], b[5], b[3]]);
    assert.equal(p.catchRate, b[8]);
    const high = b[57] === 66 && b[58] === 50 && b[59] === 1;
    for (let j = 0; j < 3; j++) {
      const id = b[24 + j] + (high ? 256 * b[53 + j] : 0);
      if (id) assert.equal(p.abilities[j], abilities[id], `ability ${j} of #${p.id}`);
    }
    const targets = [];
    for (let k = 0; k < 42; k += 6) if (out.evos[raw][k]) targets.push(map[out.evos[raw].readUInt16LE(k + 4) & 2047]);
    assert.deepEqual(targets, p.evolvesTo.map((e) => e.to));
  }
  for (let i = 1; i < original.trainers.length; i++) {
    const trainer = out.trainers[i], party = out.parties[i];
    if (!original.trainers[i][3]) {
      assert.deepEqual(party, original.parties[i]);
      continue;
    }
    const size = 8 + (trainer[0] & 2) + (trainer[0] & 1) * 8;
    assert.equal(party.length, size * trainer[3], `party size for trainer ${i}`);
    for (let j = 0; j < trainer[3]; j++) assert.ok(map[party.readUInt16LE(j * size + 4)], `species for trainer ${i}`);
  }
  const changed = (a, b) => a.length !== b.length || a.some((v, i) => !v.equals(b[i]));
  if (preset.id === 'light') {
    for (const key of ['personal', 'evos', 'trainers', 'parties', 'moves']) assert.ok(!changed(out[key], original[key]), key);
  }
  if (preset.id === 'chaos') assert.ok(out.moves.slice(710, 1086).some((b, i) => !b.equals(original.moves[i + 710])));
  assert.equal(changed(out.wild, original.wild), preset.values.wildPokemonMod !== 'UNCHANGED');
  assert.equal(changed(out.parties, original.parties), preset.values.trainersMod !== 'UNCHANGED');
  assert.ok(data.encounters.some((e) => e.slots.some(([n]) => n > 649 && n <= 1025)));
}

test('Boundless Black 2: inspect and rebuild the six presets, with Black 2 as control when available', {
  skip: !inputs.has('IMWE') && 'needs Boundless Black 2 in SOULDEW_TEST_ROMS', timeout: 600000,
}, async (t) => {
  const temp = mkdtempSync(join(tmpdir(), 'souldew-boundless-'));
  process.env.SLS_DATA_DIR = temp;
  t.after(() => rmSync(temp, { recursive: true, force: true, maxRetries: 3 }));
  const { inspectRom, runBridge } = await import('../server/lib/toolchain.mjs');
  const props = join(temp, 'settings.properties'), dest = join(temp, 'game.nds'), json = join(temp, 'game.json');
  for (const [code, file] of inputs) {
    const info = await inspectRom(file, { gen: 5 });
    assert.equal(info.trial, null, JSON.stringify(info));
    assert.equal(info.romCode, code);
    assert.equal(info.pokemonCount, code === 'IMWE' ? 1025 : 649);
    for (const feature of ['startersSupported', 'staticsSupported', 'shopsSupported', 'tutorsSupported']) {
      assert.equal(info[feature], true, `${code}: ${feature}`);
    }
    const original = code === 'IMWE' ? tables(readFileSync(file)) : null;
    for (const preset of PRESETS) await t.test(`${code}: ${preset.id}`, async () => {
      const values = buildValues(valuesForGame(preset.values, info), 5);
      writeFileSync(props, toProperties(values));
      try {
        await runBridge(['randomize', file, dest, props, '424242', join(temp, 'log.txt'), json]);
        const data = JSON.parse(readFileSync(json));
        const rom = readFileSync(dest);
        assert.equal(rom.toString('ascii', 12, 16), code);
        assert.equal(data.pokemon.filter((p) => !p.forme).length, info.pokemonCount);
        assert.equal(data.starters.length, 3);
        assert.equal(data.starters.join(',') === '495,498,501', values.startersMod === 'UNCHANGED');
        assert.ok(data.encounters.length && data.encounters.every((e) => e.slots.length));
        if (original) {
          checkBoundless(rom, data, original, preset);
          const reload = (await runBridge(['info', dest])).json;
          assert.deepEqual(reload.starters, data.starters.map((n) => data.pokemon[n - 1].name));
        }
      } catch (e) {
        if (e.details) t.diagnostic([e.details.stdout, e.details.stderr].filter(Boolean).join('\n'));
        throw e;
      } finally { rmSync(dest, { force: true }); }
    });
    if (original) await t.test('Time-independent evolutions keep all branches, including alternate forms', async () => {
      const values = buildValues({ ...PRESETS.find((p) => p.id === 'light').values, removeTimeBasedEvolutions: true }, 5);
      writeFileSync(props, toProperties(values));
      await runBridge(['randomize', file, dest, props, '998877', join(temp, 'log.txt'), json]);
      const { evos } = tables(readFileSync(dest));
      for (let i = 0; i < original.evos.length; i++) {
        const before = original.evos[i], after = evos[i];
        const triggers = new Set();
        for (let k = 0; k < before.length; k += 6) {
          if (![32, 33, 36, 37, 43].includes(before[k])) continue;
          assert.equal(after.readUInt16LE(k + 4), before.readUInt16LE(k + 4), `target of ${i}`);
          assert.ok([4, 8, 39].includes(after[k]), `trigger of ${i}`);
          const trigger = after.readUInt32LE(k);
          assert.ok(!triggers.has(trigger), `unreachable branch of ${i}`);
          triggers.add(trigger);
        }
      }
    });
  }
});
