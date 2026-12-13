// The front sprites of Pokémon Boundless Black 2 (game code IMWE, shared/hackprofiles.mjs), read from its own Pokémon
// graphics (a/0/0/4) – the hack's art for its 1,025 Pokémon and their regional forms, Megas and other forms.
//
// The graphics NARC, as found in the real v1.0.8 ROM:
// - 20 files per graphics group: file 0 the 96×96 front picture (RGCN, 4 bits per pixel, often LZ11-compressed),
//   file 18 its palette and file 19 the shiny one (RLCN, 16 BGR555 colours at +0x28).
// - The picture is in 8×8 tiles, laid out as the game's four OAM blocks: 64×64 at (0, 0), 32×64 at (64, 0), 64×32
//   at (0, 64) and 32×32 at (64, 64).
// - Group = the Pokémon's own number in the ROM (raw, tools/upr-bridge/BoundlessDex.java): 1–649 as in Black 2, the
//   later ones (raw 710–1085) at raw + 43; from group 753 on the files sit 5 further (group × 20 + 5).
// - Black 2's own forms keep Black 2's scheme, 33 groups further: group 684 + the species' form-sprite index
//   (personal data +0x1E) + form (Unown's index is 0). How many forms each of them has there is the gap to the next
//   species' index (Genesect, the last: all its forms).
// - Every other form follows from group 1129 on, in the order of its personal record (+0x1C first, +0x20 count) – but
//   not the forms Black 2's scheme already draws (Basculin's Blue-Striped, Darmanitan's Zen Mode) and not Arceus'
//   16 types of Black 2; Arceus' Fairy form, the 17th, has a group.
// - Arceus' 16 types are his own picture with a palette of theirs: Black 2's 32 palettes right before the hack's first
//   added group (file 15033 on: Fighting … Dark, each normal then shiny).
// Checked: every group of the real ROM is assigned exactly once (all 307 after 1129), and the pictures were compared
// by eye with the forms they are assigned to. A ROM that doesn't fit this gives no forms (base sprites only), or none.
import { listNdsFiles, ndsFile, parseNarc } from '../../shared/nds.mjs';
import { lz11 } from '../../shared/live/ctrzones.mjs';

const SIDE = 96;
const BLOCKS = [[0, 0, 64, 64], [64, 0, 32, 64], [0, 64, 64, 32], [64, 64, 32, 32]];
const PICTURE = 0x30 + SIDE * SIDE / 2;
const FIRST_ADDED_GROUP = 1129, ADDED_RECORDS = 1222, VANILLA_FORMS = 684, ARCEUS = 493, ARCEUS_TYPES = 16;

const u16 = (b, o) => b[o] | (b[o + 1] << 8);
const fileOf = (group) => (group < 753 ? group * 20 : group * 20 + 5);
const groupOf = (raw) => (raw >= 1 && raw <= 649 ? raw : raw >= 710 && raw <= 1085 ? raw + 43 : -1);
const magic = (b, s) => b?.length >= 4 && String.fromCharCode(b[0], b[1], b[2], b[3]) === s;

/** The 96×96 picture of an RGCN file as one palette index per pixel, or null. */
function picture(file) {
  const b = lz11(file);
  if (!magic(b, 'RGCN') || b.length !== PICTURE) return null;
  const px = new Uint8Array(SIDE * SIDE);
  let tile = 0;
  for (const [bx, by, bw, bh] of BLOCKS) {
    for (let ty = 0; ty < bh / 8; ty++) {
      for (let tx = 0; tx < bw / 8; tx++, tile++) {
        for (let y = 0; y < 8; y++) {
          for (let x = 0; x < 8; x++) {
            const v = b[0x30 + tile * 32 + y * 4 + (x >> 1)];
            px[(by + ty * 8 + y) * SIDE + bx + tx * 8 + x] = x & 1 ? v >> 4 : v & 15;
          }
        }
      }
    }
  }
  return px;
}

/** An RLCN palette as 16 RGB888 colours, or null. */
function palette(file) {
  if (!magic(file, 'RLCN') || file.length < 0x48) return null;
  const out = new Uint8Array(48);
  for (let i = 0; i < 16; i++) {
    const v = u16(file, 0x28 + i * 2);
    const c = [v & 31, (v >> 5) & 31, (v >> 10) & 31];
    for (let k = 0; k < 3; k++) out[i * 3 + k] = (c[k] << 3) | (c[k] >> 2);
  }
  return out;
}

/**
 * Each form's graphics group: Map raw → [group of form 0, form 1, …] (a form without a picture of its own: absent).
 * Null when the personal data doesn't fit the layout above.
 */
function groups(personal, total) {
  const out = new Map();
  // Black 2's forms by their form-sprite index (Unown: the one species with index 0 and forms of its own scheme)
  const vanilla = [];
  for (let raw = 1; raw <= 649; raw++) {
    const p = personal[raw];
    if (!p || p.length < 0x21) return null;
    const s = u16(p, 0x1e), count = p[0x20];
    if (count > 1 && (s || u16(p, 0x1c) === 0)) vanilla.push({ raw, s, count });
  }
  vanilla.sort((a, b) => a.s - b.s);
  const covered = new Map();
  vanilla.forEach(({ raw, s, count }, i) => {
    const n = Math.min(count - 1, i + 1 < vanilla.length ? vanilla[i + 1].s - s : count - 1);
    covered.set(raw, n);
    const list = [groupOf(raw)];
    for (let k = 1; k <= n; k++) list[k] = VANILLA_FORMS + s + k;
    out.set(raw, list);
  });
  // the hack's forms, by personal record
  const byRecord = [];
  for (let raw = 1; raw <= 1085; raw++) {
    const p = personal[raw];
    if (groupOf(raw) < 0 || !p || p.length < 0x21) continue;
    if (!out.has(raw)) out.set(raw, [groupOf(raw)]);
    const first = u16(p, 0x1c), count = p[0x20];
    if (first < ADDED_RECORDS || count < 2) continue;
    for (let k = 1; k < count; k++) {
      if (k <= (covered.get(raw) || 0) || (raw === ARCEUS && k <= 16)) continue;
      byRecord[first + k - 1] = [raw, k];
    }
  }
  let next = FIRST_ADDED_GROUP;
  for (const at of byRecord) {
    if (!at) continue;
    out.get(at[0])[at[1]] = next++;
  }
  return next === total ? out : null;
}

/**
 * The ROM's front sprites: { id (National Dex number), form, pixels (96×96 palette indexes, 0 transparent),
 * palette, shiny (RGB888, 16 colours) } per Pokémon and form. `species`: gen5Species() of the same ROM.
 */
export function* boundlessSprites(rom, species) {
  if (!species?.map) return;
  const files = listNdsFiles(rom);
  const graphics = ndsFile(rom, 'a/0/0/4', files), personalNarc = ndsFile(rom, 'a/0/1/6', files);
  if (!graphics || !personalNarc) return;
  const gfx = parseNarc(graphics);
  if ((gfx.length - 5) % 20) return;
  const forms = groups(parseNarc(personalNarc), (gfx.length - 5) / 20);
  for (let raw = 1; raw < species.map.length; raw++) {
    const id = species.map[raw];
    if (!id || groupOf(raw) < 0) continue;
    const list = forms?.get(raw) || [groupOf(raw)];
    for (let form = 0; form < list.length; form++) {
      if (list[form] === undefined) continue;
      const at = fileOf(list[form]);
      const pixels = picture(gfx[at]), normal = palette(gfx[at + 18]);
      if (!pixels || !normal) continue;
      yield { id, form, pixels, palette: normal, shiny: palette(gfx[at + 19]) };
      if (raw === ARCEUS && form === 0 && forms) yield* arceusTypes(gfx, id, pixels, [normal, palette(gfx[at + 19])]);
    }
  }
}

/** Arceus' types (forms 1–16): his picture with their palettes – only when all 32 are there and are his colours. */
function* arceusTypes(gfx, id, pixels, own) {
  const first = fileOf(753) - 2 * ARCEUS_TYPES;
  const pals = Array.from({ length: 2 * ARCEUS_TYPES }, (_, i) => palette(gfx[first + i]));
  // (a type's palette changes the plates' colours, not his body and outline: some colours stay his normal or shiny ones)
  const same = (p, o) => [...Array(16).keys()].filter((i) => p[i * 3] === o[i * 3] && p[i * 3 + 1] === o[i * 3 + 1] && p[i * 3 + 2] === o[i * 3 + 2]).length;
  if (!own[1] || !pals.every((p, i) => p && same(p, own[i % 2]) >= 4)) return;
  for (let k = 1; k <= ARCEUS_TYPES; k++) yield { id, form: k, pixels, palette: pals[2 * k - 2], shiny: pals[2 * k - 1] };
}
