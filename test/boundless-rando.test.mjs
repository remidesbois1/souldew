// Optional integration test: SOULDEW_TEST_ROMS with a patched IMWE .nds and optionally retail IREO as a control.
// Exercise the wizard's inspection, the bundled bridge, and the rebuilt files, not only the spoiler log.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { closeSync, existsSync, mkdtempSync, openSync, readFileSync, readdirSync, readSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { DEFAULT_VALUES, PRESETS, buildValues, valuesForGame, toProperties } from '../shared/randomizer-options.mjs';
import { listNdsFiles, ndsArm9, ndsFile, parseNarc } from '../shared/nds.mjs';
import { ndsOverlays } from '../shared/live/romtypes.mjs';
import { crc32Hex } from '../shared/checksum.mjs';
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
    evos: archive('a/0/1/9'), learnsets: archive('a/0/1/8'), moves: archive('a/0/2/1'), text: archive('a/0/0/2'),
    scripts: archive('a/0/5/6'), areas: archive('a/1/7/6'), starterText: archive('a/0/0/3')[169] };
}

// gen5Messages deliberately drops strings with variables. Keep the starter name and formatting codes here
// so we also catch accidental changes to either side of the type label.
function starterLabel(bank, slot) {
  const section = bank.readUInt32LE(12);
  const entry = section + 4 + (37 - slot) * 8;
  const start = section + bank.readUInt32LE(entry);
  const words = new Array(bank.readUInt16LE(entry + 4));
  let key = bank.readUInt16LE(start + 2 * (words.length - 1)) ^ 0xffff;
  for (let i = words.length - 1; i >= 0; i--) {
    words[i] = bank.readUInt16LE(start + 2 * i) ^ key;
    key = ((key >>> 3) | (key << 13)) & 0xffff;
  }
  return String.fromCharCode(...words);
}

function checkStarterTypes(map, data, original, out) {
  const types = gen5Messages(out.text[398]);
  for (const [slot, id] of data.starters.entries()) {
    const before = starterLabel(original.starterText, slot);
    const oldType = types[original.personal[[495, 498, 501][slot]][6]];
    const newType = types[out.personal[map.indexOf(id)][6]];
    assert.ok(before.includes(oldType));
    assert.equal(starterLabel(out.starterText, slot), before.replace(oldType, newType), `starter ${slot + 1}: ${newType}`);
  }
}

const tweaks = ['FASTEST_TEXT', 'NATIONAL_DEX_AT_START', 'RUN_WITHOUT_RUNNING_SHOES', 'FORCE_CHALLENGE_MODE',
  'DISABLE_LOW_HP_MUSIC', 'NO_FREE_LUCKY_EGG', 'BAN_LUCKY_EGG', 'BAN_BIG_MANIAC_ITEMS', 'UPDATE_TYPE_EFFECTIVENESS'];
const overlays = (rom) => new Map(ndsOverlays(rom).map(({ id, bytes }) => [id, Buffer.from(bytes)]));

function checkToggles(rom, original) {
  const arm = Buffer.from(ndsArm9(rom).bytes);
  const ov = overlays(rom);
  assert.equal(arm.readUInt32LE(0x1e544), 0x46c046c0, 'instant text');
  assert.equal(arm.readUInt16LE(0x1e5fc), 0xd1c5);
  assert.equal(arm.readUInt32LE(50472), 0x47702002, 'challenge mode');
  assert.equal(ov.get(36).readUInt16LE(112186), 0x46c0, 'run before getting the shoes');
  assert.equal(ov.get(168).readUInt16LE(81672), 0xe000, 'skip low HP track');
  for (const [id, start] of [[55, 7124], [167, 252992]]) {
    for (const type of [7, 16]) assert.equal(ov.get(id)[start + type * 17 + 8], 4, 'neutral vs Steel');
  }
  assert.deepEqual(arm.subarray(711974, 711974 + 18 * 18), original.chart, 'keep the Fairy chart');
  const scripts = tables(rom).scripts;
  const gift = scripts[676].readUInt16LE(154);
  assert.ok(gift >= 95 && gift <= 98);
  assert.equal(scripts[676].readUInt16LE(403), gift, 'both branches give the same mulch');
  const dex = scripts[854];
  const jump = (at) => {
    assert.equal(dex.readUInt16LE(at), 0x1e);
    return at + 6 + dex.readInt32LE(at + 2);
  };
  const entry = jump(1660);
  assert.equal(entry, original.scripts[854].length);
  assert.equal(dex.subarray(entry, entry + 8).toString('hex'), '3f0023006209c601');
  assert.equal(jump(entry + 8), 1666, 'resume the original intro after enabling the National Dex');
  assert.deepEqual(dex.subarray(1666, entry), original.scripts[854].subarray(1666));
}

function checkExtraEvolution(rom, evos) {
  const target = evos[290].readUInt16LE(10);
  if (target === 292) return;
  const code = overlays(rom).get(284);
  const at = 0x17ae;
  const instruction = code.readUInt16LE(at);
  assert.equal(instruction >> 8, 0x49, 'load the bonus species into r1');
  const literal = ((at + 4) & ~3) + (instruction & 255) * 4;
  assert.equal(code.readUInt16LE(at + 2), 0x0c09, 'use the high halfword');
  assert.equal(code.readUInt16LE(literal), 0xbdf8, 'return from the routine intact');
  assert.equal(code.readUInt32LE(literal) >>> 16, target, 'Nincada gives the species from the evolution table');
}

function checkBoundless(rom, data, original, preset) {
  const { map } = gen5Species(rom);
  const out = tables(rom);
  const abilities = gen5Messages(out.text[374]);
  checkStarterTypes(map, data, original, out);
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
    for (const key of ['personal', 'evos', 'trainers', 'parties', 'learnsets', 'moves']) assert.ok(!changed(out[key], original[key]), key);
  }
  if (preset.id === 'chaos') {
    assert.ok(out.learnsets.slice(710, 1086).some((b, i) => !b.equals(original.learnsets[i + 710])));
    checkExtraEvolution(rom, out.evos);
  }
  assert.equal(changed(out.wild, original.wild), preset.values.wildPokemonMod !== 'UNCHANGED');
  assert.equal(changed(out.areas, original.areas), preset.values.wildPokemonMod !== 'UNCHANGED');
  if (preset.id === 'light') {
    // Wild file 2 alone owns area 8. Check both new sightings and the removal of species no longer there.
    const file = out.wild[2];
    for (let season = 0; season < 4; season++) {
      const expected = new Set();
      // Winter retains old slots in the file but has no grass encounters.
      if (file[season * 232]) {
        for (let i = 0; i < 12; i++) expected.add(file.readUInt16LE(season * 232 + 8 + i * 4) & 2047);
      }
      for (let raw = 1; raw <= 1085; raw++) {
        assert.equal(!!(out.areas[raw - 1][season * 86 + 10] & 1), expected.has(raw), `grass in season ${season}, species ${raw}`);
      }
    }
  }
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
    const expected = new Set(tweaks);
    let original;
    if (code === 'IMWE') {
      const rom = readFileSync(file);
      original = tables(rom);
      original.chart = Buffer.from(ndsArm9(rom).bytes.subarray(711974, 711974 + 18 * 18));
    } else if (crc32Hex(ndsArm9(readFileSync(file)).bytes) !== 'FAF9D733') {
      // SafeGen5RomHandler only enables retail's absolute-offset instant-text patch on UPR's exact ARM9.
      expected.delete('FASTEST_TEXT');
    }
    assert.deepEqual(new Set(info.miscTweaks), expected, `${code}: Black 2 options`);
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
    if (original) await t.test('Random types update the selection screen even with the original starters', async () => {
      const values = buildValues({ ...DEFAULT_VALUES, typesMod: 'COMPLETELY_RANDOM' }, 5);
      writeFileSync(props, toProperties(values));
      await runBridge(['randomize', file, dest, props, '424242', join(temp, 'log.txt'), json]);
      const rom = readFileSync(dest);
      const data = JSON.parse(readFileSync(json));
      assert.deepEqual(data.starters, [495, 498, 501]);
      checkStarterTypes(gen5Species(rom).map, data, original, tables(rom));
    });
    if (original) await t.test('All Black 2 tweaks together, without moving existing event scripts', async () => {
      const values = buildValues({ ...DEFAULT_VALUES, '@miscTweaks': info.miscTweaks, wildLevelsModified: true, wildLevelModifier: 10 }, 5);
      writeFileSync(props, toProperties(values));
      await runBridge(['randomize', file, dest, props, '29572', join(temp, 'log.txt'), json]);
      const rom = readFileSync(dest);
      checkToggles(rom, original);
      const out = tables(rom);
      assert.equal(out.wild[2][10], Math.round(original.wild[2][10] * 1.1));
      assert.deepEqual(out.areas, original.areas, 'all 1,247 habitat records survive a levels-only rebuild');
      const reload = (await runBridge(['info', dest])).json;
      assert.deepEqual(new Set(reload.miscTweaks), new Set(['BAN_LUCKY_EGG', 'BAN_BIG_MANIAC_ITEMS']), 'do not reapply patches');
    });
    if (original) await t.test('Form battles, story cries and egg choices stay linked', async () => {
      const values = buildValues({ ...DEFAULT_VALUES, staticPokemonMod: 'COMPLETELY_RANDOM', staticLevelModified: true, staticLevelModifier: 10 }, 5);
      writeFileSync(props, toProperties(values));
      await runBridge(['randomize', file, dest, props, '62025', join(temp, 'log.txt'), json]);
      const rom = readFileSync(dest);
      const { scripts } = tables(rom);
      const { map } = gen5Species(rom);
      const kyurem = scripts[1208];
      const base = kyurem.readUInt16LE(4002);
      assert.equal(kyurem.readUInt16LE(4004), 94);
      for (const [file, offset] of [[1112, 305], [1122, 708], [1122, 795], [1128, 888], [1128, 975]]) {
        assert.equal(scripts[file].readUInt32LE(offset + 2), base, `story cry in ${file}`);
      }
      const species = new Set([base]);
      for (const [battle, cry] of [[3561, 3549], [3604, 3592]]) {
        const raw = kyurem.readUInt16LE(battle + 2);
        assert.ok(map[raw]);
        assert.equal(kyurem.readUInt16LE(battle + 4), 77);
        assert.equal(kyurem.readUInt16LE(battle + 6), 0);
        assert.equal(kyurem.readUInt32LE(cry + 2), raw);
        species.add(raw);
      }
      assert.equal(species.size, 3, 'Kyurem and both fusions roll independently');
      for (const offset of [412, 466, 520]) {
        const id = scripts[1487].readUInt16LE(offset);
        assert.ok(map[id]);
        assert.notEqual(id, original.scripts[1487].readUInt16LE(offset));
      }
      assert.deepEqual(scripts[1487].subarray(660, 668), original.scripts[1487].subarray(660, 668), 'give the chosen egg by variable');
    });
    if (original) await t.test('Sensible consumables for trainers with damaging Fairy moves', async () => {
      const values = buildValues({ ...DEFAULT_VALUES, trainersMod: 'RANDOM', randomizeMoveTypes: true,
        randomizeHeldItemsForBossTrainerPokemon: true, randomizeHeldItemsForImportantTrainerPokemon: true,
        randomizeHeldItemsForRegularTrainerPokemon: true, sensibleItemsOnlyForTrainerPokemon: true,
        consumableItemsOnlyForTrainerPokemon: true, betterTrainerMovesets: true }, 5);
      writeFileSync(props, toProperties(values));
      await runBridge(['randomize', file, dest, props, '48', join(temp, 'log.txt'), json]);
      const { trainers, parties, moves } = tables(readFileSync(dest));
      let fairy = 0;
      for (let i = 1; i < trainers.length; i++) {
        if ((trainers[i][0] & 3) !== 3) continue;
        const party = parties[i];
        for (let j = 0; j < trainers[i][3]; j++) {
          const pos = j * 18;
          for (let k = pos + 10; k < pos + 18; k += 2) {
            const move = moves[party.readUInt16LE(k)];
            if (move[0] !== 17 || !move[3]) continue;
            fairy++;
            const item = party.readUInt16LE(pos + 8);
            assert.ok(item > 0 && item !== 798, `trainer ${i}: no empty gem or permanent plate`);
          }
        }
      }
      assert.ok(fairy > 0, 'sample includes damaging Fairy moves');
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
