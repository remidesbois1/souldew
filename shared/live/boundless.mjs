// What Pokémon Boundless Black 2 (game code IMWE, shared/hackprofiles.mjs) says about its own Pokémon, moves and
// abilities – read from the ROM so the app can show the hack's data, not Black 2's or the National Dex's:
//   - names by National Dex number (the game's text bank 90, which clips names at 10 characters; `opts.dexNames` –
//     lists of full names by number, any language – completes a clipped name when exactly one of them continues it),
//   - move names (bank 403) and ability names (bank 374) by the game's own number, the moves' type and power
//     (a/0/2/1, the 36-byte records of Black 2: type +0, power +3, PP +5),
//   - every Pokémon's forms from the personal data (a/0/1/6, 76-byte records as tools/upr-bridge/BoundlessDex.java reads
//     them): the species' own record, then `count` (+0x20) − 1 records from `first` (+0x1c) on. Base stats at +0..5
//     (HP, Atk, Def, Speed, Sp. Atk, Sp. Def), abilities at +24..26, with the high bytes at +53..55 when the record is
//     marked "B2" 1 at +57..59.
//
// The forms are named as far as the game or the data says so (`kind`, null = the Pokémon's own form or one that only
// looks different):
//   'alola' 'galar' 'hisui' 'paldea' – the regional forms (Meowth: 1 Alola, 2 Galar; Slowbro: 1 Galar, its Mega 2 – the
//   hack numbers forms its own way, so each species is listed with its form number, checked against the types of
//   its records); Tauros' breeds 'paldea', 'paldeaBlaze', 'paldeaAqua'; Darmanitan 'galar' and 'galarZen'
//   'mega', 'megaX' 'megaY' (Charizard, Mewtwo, Raichu), 'megaZ' (Absol, Garchomp, Lucario: 'mega' and 'megaZ') – a
//   form whose base stats are 30+ above its species' that no other rule names; 'gmax' – the hack's Gigantamax forms,
//   which it makes Megas (the "… G" Mega Stones; the hack's own Pokédex, magickappy.github.io/boundless-black-2/docs,
//   names them "Gigantamax …"), by species and form number; 'primal'
//   'origin' 'sky' 'therian' 'unbound' 'crowned' 'bloodmoon' 'eternal' 'complete' 'school' 'hero' 'ash'
//   'kyuremWhite' 'kyuremBlack' 'calyrexIce' 'calyrexShadow' 'necrozmaDusk' 'necrozmaDawn' 'necrozmaUltra'
//   'terastal' 'stellar' 'rotomHeat' 'rotomWash' 'rotomFrost' 'rotomFan' 'rotomMow'
import { listNdsFiles, ndsFile, parseNarc } from '../nds.mjs';
import { gen5Messages } from './romloc.mjs';
import { nameKey } from './romspecies.mjs';
import { megaXY } from '../forms.mjs';

const COUNT = 1025;
const marked = (b) => b[57] === 0x42 && b[58] === 0x32 && b[59] === 1;
const bst = (s) => s.reduce((a, b) => a + b, 0);

// forms that no rule finds, by species → { form: kind | null }
const nulls = (n) => Object.fromEntries(Array.from({ length: n }, (_, i) => [i + 1, null]));
const SPECIAL = {
  25: nulls(14), // Pikachu: cosplay and caps (its 15th form: Gigantamax)
  52: { 1: 'alola', 2: 'galar' },
  128: { 1: 'paldea', 2: 'paldeaBlaze', 3: 'paldeaAqua' },
  382: { 1: 'primal' },
  383: { 1: 'primal' },
  479: { 1: 'rotomHeat', 2: 'rotomWash', 3: 'rotomFrost', 4: 'rotomFan', 5: 'rotomMow' },
  483: { 1: 'origin' },
  484: { 1: 'origin' },
  487: { 1: 'origin' },
  492: { 1: 'sky' },
  555: { 1: null, 2: 'galar', 3: 'galarZen' },
  641: { 1: 'therian' },
  642: { 1: 'therian' },
  645: { 1: 'therian' },
  646: { 1: 'kyuremWhite', 2: 'kyuremBlack' },
  658: { 1: 'mega', 2: null, 3: 'ash' },
  670: { 5: 'eternal', 6: 'mega' },
  718: { 1: null, 2: null, 3: null, 4: 'complete', 5: 'mega' },
  720: { 1: 'unbound' },
  746: { 1: 'school' },
  774: nulls(7),
  800: { 1: 'necrozmaDusk', 2: 'necrozmaDawn', 3: 'necrozmaUltra' },
  888: { 1: 'crowned' },
  889: { 1: 'crowned' },
  898: { 1: 'calyrexIce', 2: 'calyrexShadow' },
  901: { 1: 'bloodmoon' },
  905: { 1: 'therian' },
  964: { 1: 'hero' },
  1024: { 1: 'terastal', 2: 'stellar' },
};
// species whose Megas are named by letter (every other Mega is 'mega')
const MEGA_LETTERS = { 26: ['megaX', 'megaY'], 359: ['mega', 'megaZ'], 445: ['mega', 'megaZ'], 448: ['mega', 'megaZ'] };
const BATTLE_ONLY = /^(mega|gmax|primal)/;
// a move record's byte 2
const MOVE_CLASSES = ['status', 'physical', 'special'];
// the Gigantamax forms: species → form numbers
const GMAX = {
  3: [2], 6: [3], 9: [2], 12: [1], 25: [15], 52: [3], 68: [1], 94: [2], 99: [1], 131: [1], 133: [1], 143: [1], 569: [1],
  809: [1], 812: [1], 815: [1], 818: [1], 823: [1], 826: [1], 834: [1], 839: [1], 844: [1], 849: [2], 851: [1], 858: [1],
  861: [1], 869: [1], 879: [1], 884: [1], 892: [2, 3],
};
// the regional forms (form 1 unless SPECIAL says otherwise)
const REGIONAL = {
  alola: [19, 20, 26, 27, 28, 37, 38, 50, 51, 53, 74, 75, 76, 88, 89, 103, 105],
  galar: [77, 78, 79, 80, 83, 110, 122, 144, 145, 146, 199, 222, 263, 264, 554, 562, 618],
  hisui: [58, 59, 100, 101, 157, 211, 215, 503, 549, 570, 571, 628, 705, 706, 713, 724],
  paldea: [194],
};
const REGION_OF = {};
for (const [kind, list] of Object.entries(REGIONAL)) for (const n of list) REGION_OF[n] = kind;

/** The text of bank `bank` of a/0/0/2 (null: no such bank). */
const bank = (banks, i) => (banks[i] ? gen5Messages(banks[i]) : null);

/**
 * A full name for a name the game clipped at 10 characters: the one name of `lists` (names by National Dex number) that
 * `name` begins and which is longer – else `name` itself.
 */
function complete(name, lists, n) {
  if (name.length < 10 || !lists.length) return name;
  const key = nameKey(name);
  const own = lists.map((l) => l?.[n]).filter((x) => x && nameKey(x).startsWith(key) && nameKey(x) !== key);
  const uniq = [...new Set(own)];
  return uniq.length === 1 ? uniq[0] : name;
}

/**
 * Boundless Black 2's data (see the top) or null when `rom` isn't one – no IMWE game code, or its layout (the National
 * Dex order `species` read from, the 1,086 species names, the personal data and the move table) isn't the one this reads.
 * `species` = gen5Species(rom). `opts.dexNames` = lists of full names by National Dex number (optional).
 * → { names, moves, abilities, moveData, forms } – names by National Dex number; moves and abilities by the game's
 * number (the game's own text, '' for unused or unnamed ones); moveData by move number: { type, power, cls } of the moves with PP
 * (the game's type number: Black 2's, Fairy 17), else null; forms[national number][form] = { kind, stats [HP Atk Def
 * SpA SpD Spe], abilities [3 numbers], bridgeId? } – form 0 for every Pokémon, bridgeId on the forms with a record
 * of their own: their index in the randomizer bridge's list (BoundlessDex.all – 1026 for the first one).
 */
export function boundlessInfo(rom, species, opts = {}) {
  try {
    if (!rom || rom.length < 0x200 || String.fromCharCode(...rom.subarray(0x0c, 0x10)) !== 'IMWE') return null;
    const map = species?.map;
    if (!map || species.engine !== 'expanded' || map.length !== 1086) return null;
    const files = listNdsFiles(rom);
    const textNarc = ndsFile(rom, 'a/0/0/2', files);
    const personalNarc = ndsFile(rom, 'a/0/1/6', files);
    const moveNarc = ndsFile(rom, 'a/0/2/1', files);
    if (!textNarc || !personalNarc || !moveNarc) return null;
    const banks = parseNarc(textNarc);
    const personal = parseNarc(personalNarc);
    const moveFiles = parseNarc(moveNarc);
    const speciesText = bank(banks, 90);
    // (an unused or unnamed entry – "-----", "--" – is no name: the app's own one is shown instead, e.g. Embody Aspect)
    const unnamed = (list) => list?.map((s) => (/^-+$/.test(s.trim()) ? '' : s));
    const moves = unnamed(bank(banks, 403));
    const abilities = unnamed(bank(banks, 374));
    if (!speciesText || speciesText.length !== 1086 || !moves || moves.length !== moveFiles.length || moves.length < 600 || !abilities) return null;
    if (personal.length < 1086) return null;
    const lists = opts.dexNames?.filter(Array.isArray) || [];

    const raw = [0];
    for (let r = 1; r < map.length; r++) if (map[r] > 0 && map[r] <= COUNT) raw[map[r]] = r;
    for (let n = 1; n <= COUNT; n++) if (!raw[n] || personal[raw[n]]?.length !== 76) return null;

    const names = ['']; // (index 0: no Pokémon)
    for (let n = 1; n <= COUNT; n++) names[n] = complete(speciesText[raw[n]].trim(), lists, n);

    const moveData = moveFiles.map((d) => (d.length > 5 && d[5] > 0 ? { type: d[0], power: d[3], cls: MOVE_CLASSES[d[2]] ?? null } : null));
    moveData[0] = null;

    const stats = (b) => [b[0], b[1], b[2], b[4], b[5], b[3]];
    const abil = (b) => [0, 1, 2].map((i) => b[24 + i] | (marked(b) ? b[53 + i] << 8 : 0));
    const forms = {};
    let bridge = COUNT + 1;
    for (let n = 1; n <= COUNT; n++) {
      const base = personal[raw[n]];
      const baseStats = stats(base);
      const out = (forms[n] = { 0: { kind: null, stats: baseStats, abilities: abil(base) } });
      const first = base[28] | (base[29] << 8);
      const count = base[32];
      if (!first || count < 2) continue;
      const letters = megaXY(n) ? ['megaX', 'megaY', 'megaZ'] : MEGA_LETTERS[n] || null;
      let megas = 0;
      for (let k = 1; k < count; k++) {
        const rec = first + k - 1;
        const b = personal[rec];
        if (b?.length !== 76) continue;
        const s = stats(b);
        let kind;
        const named = SPECIAL[n];
        if (named && k in named) kind = named[k];
        else {
          if (GMAX[n]?.includes(k)) kind = 'gmax';
          else if (k === 1 && REGION_OF[n]) kind = REGION_OF[n];
          else if (bst(s) >= bst(baseStats) + 30) kind = letters ? letters[megas++] ?? null : 'mega';
          else kind = null;
        }
        // A Mega's (Gigantamax, Primal) record repeats its species' abilities: the hack gives it its own one in battle
        // only (Mega Charizard X: Tough Claws), which the live reader reads there – the record's would be wrong ones.
        const a = abil(b);
        const copied = BATTLE_ONLY.test(kind || '') && a.every((v, i) => v === out[0].abilities[i]);
        out[k] = { kind, stats: s, abilities: copied ? null : a, bridgeId: bridge++ };
      }
    }
    return { names, moves, abilities, moveData, forms };
  } catch {
    return null;
  }
}
