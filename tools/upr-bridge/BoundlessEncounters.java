import com.dabomstew.pkrandom.newnds.NARCArchive;
import com.dabomstew.pkrandom.pokemon.Encounter;
import com.dabomstew.pkrandom.pokemon.EncounterSet;
import com.dabomstew.pkrandom.pokemon.IngameTrade;
import com.dabomstew.pkrandom.pokemon.Pokemon;
import com.dabomstew.pkrandom.pokemon.StaticEncounter;
import compressors.DSDecmp;
import pptxt.PPTxtHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Wild encounters, starters, static encounters (script battles and gifts, Hidden Grottoes) and in-game trades of
 * Boundless Black 2, behind the same methods as Gen5RomHandler's (the hack has 11-bit species ids, new script offsets and
 * more wild files than the retail game, so UPR's own tables can't be used).
 *
 * Everything is found by structure, not by retail offsets, and every write is checked against the bytes it expects.
 * Battles (0x174, 0x297), gifts (0x10C, 0x10E), eggs (0x10F), fossils and Hidden Grottoes. Black 2 has no
 * roaming table: Latios and Latias are script battles.
 */
final class BoundlessEncounters {

    private static final String SCRIPTS = "a/0/5/6", WILD = "a/1/2/7", MAP_TABLE = "a/0/1/2", POKEGRA = "a/0/0/4",
        STARTER_GFX = "a/2/0/2", GROTTOES = "a/2/7/3", TRADES = "a/1/6/3", STORY = "a/0/0/3";
    private static final int MAP_NAMES_BANK = 109, TRADE_TEXT_BANK = 37, STARTER_TEXT_BANK = 169, STARTER_TEXT_FIRST = 37;
    private static final int STARTER_SCRIPT = 854, STARTER_CRY_OVERLAY = 316;
    private static final byte[] STARTER_CRY_PREFIX = {0x08, 0x0A, 0x07, 0x00, 0x00, 0x08, 0x00, 0x00};

    private static final int SEASON = 232;
    private static final int[] AMOUNTS = {12, 12, 12, 5, 5, 5, 5};
    private static final String[] TYPE_NAMES = {"Grass/Cave", "Doubles Grass", "Shaking Spots", "Surfing", "Surfing Spots", "Fishing", "Fishing Spots"};
    private static final String[] SEASON_NAMES = {"Spring", "Summer", "Autumn", "Winter"};

    private static final int GROTTO_VERSION = 1, GROTTO_VERSION_LEN = 78, GROTTO_RARITY_LEN = 26;
    /** Black 2 has no use for this trade (a second, White 2 copy of the Cottonee/Petilil one). */
    private static final int UNUSED_TRADE = 25;
    private static final int TRADE_MIN_LEN = 0x60;
    /** Trade → story text bank where the trader talks about the Pokémon (trades 24–30). */
    private static final int[][] TRADE_TALK = {{24, 529}, {26, 555}, {27, 193}, {28, 594}, {29, 628}, {30, 628}};

    private static final int BATTLE = 0, GIFT = 1, EGG = 2, MENU = 3, BALL = 4, GROTTO = 5, EGG_MENU = 6;
    private static final int FUSION_BATTLE = 0x97; // low byte of 0x297: species, level, forme, result variable

    private final BoundlessRomHandler h;
    private Map<Integer, String> wildNames;
    private int starterFile = -2;
    private int[][] starterOffsets;
    private List<List<Spot>> groups;

    BoundlessEncounters(BoundlessRomHandler h) {
        this.h = h;
    }

    // ---------------------------------------------------------------- bytes

    private static int w(byte[] d, int o) {
        return (d[o] & 0xFF) | ((d[o + 1] & 0xFF) << 8);
    }

    private static void pw(byte[] d, int o, int v) {
        d[o] = (byte) v;
        d[o + 1] = (byte) (v >> 8);
    }

    private static int l(byte[] d, int o) {
        return w(d, o) | (w(d, o + 2) << 16);
    }

    private static void pl(byte[] d, int o, int v) {
        pw(d, o, v);
        pw(d, o + 2, v >> 16);
    }

    private static Pokemon base(Pokemon p) {
        while (p.baseForme != null) p = p.baseForme;
        return p;
    }

    private int rawOf(Pokemon p) {
        return h.raw(base(p));
    }

    private boolean ok(int raw) {
        return raw > 0 && h.species(raw) != null;
    }

    /** The Pokémon a species id and forme number stand for (cosmetic formes stay the base Pokémon). */
    private Pokemon formed(Pokemon base, int forme) {
        if (forme <= 0 || forme <= base.cosmeticForms || forme >= 30) return base;
        Pokemon alt = h.getAltFormeOfPokemon(base, forme);
        return alt != null ? alt : base;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // ---------------------------------------------------------------- wild encounters

    boolean hasTimeBasedEncounters() {
        return true;
    }

    private Map<Integer, String> wildNames() {
        if (wildNames != null) return wildNames;
        Map<Integer, String> names = new HashMap<Integer, String>();
        byte[] headers = h.narc(MAP_TABLE).files.get(0);
        List<String> text = h.text(MAP_NAMES_BANK);
        for (int o = 0; o + 48 <= headers.length; o += 48) {
            int set = headers[o + 20] & 0xFF;
            if (set == 255) continue;
            int name = headers[o + 26] & 0xFF;
            names.put(set, name < text.size() ? text.get(name) : "? Unknown ?");
        }
        return wildNames = names;
    }

    private static int seasons(byte[] e, boolean timeOfDay) {
        if (e.length < SEASON) return 0;
        return timeOfDay && e.length >= 4 * SEASON ? 4 : 1;
    }

    List<EncounterSet> getEncounters(boolean useTimeOfDay) {
        NARCArchive narc = h.narc(WILD);
        Map<Integer, String> names = wildNames();
        List<EncounterSet> out = new ArrayList<EncounterSet>();
        for (int idx = 0; idx < narc.files.size(); idx++) {
            byte[] e = narc.files.get(idx);
            String map = names.containsKey(idx) ? names.get(idx) : "? Unknown ?";
            int seasons = seasons(e, useTimeOfDay);
            for (int s = 0; s < seasons; s++) {
                int start = s * SEASON, off = start + 8;
                for (int t = 0; t < 7; t++) {
                    int rate = e[start + t] & 0xFF;
                    if (rate != 0) {
                        EncounterSet area = new EncounterSet();
                        area.rate = rate;
                        area.offset = idx;
                        area.displayName = map + " " + TYPE_NAMES[t] + (seasons == 4 ? " (" + SEASON_NAMES[s] + ")" : "");
                        for (int k = 0; k < AMOUNTS[t]; k++) area.encounters.add(slot(e, off + k * 4));
                        out.add(area);
                    }
                    off += AMOUNTS[t] * 4;
                }
            }
        }
        return out;
    }

    private Encounter slot(byte[] e, int p) {
        int v = w(e, p);
        int forme = v >> 11;
        Pokemon base = h.species(v & 0x7FF);
        if (base == null) throw new IllegalStateException("wild encounter with species id " + (v & 0x7FF) + ", which is no Pokémon");
        Encounter enc = new Encounter();
        enc.pokemon = formed(base, forme);
        enc.formeNumber = forme;
        enc.level = e[p + 2] & 0xFF;
        enc.maxLevel = e[p + 3] & 0xFF;
        return enc;
    }

    void setEncounters(boolean useTimeOfDay, List<EncounterSet> encounters) {
        NARCArchive narc = h.narc(WILD);
        walk(narc, useTimeOfDay, encounters, false); // (nothing is written unless the whole list fits)
        walk(narc, useTimeOfDay, encounters, true);
        if (!useTimeOfDay) {
            // every season like the first: a route doesn't change under the player
            for (byte[] e : narc.files) {
                if (e.length >= 4 * SEASON) {
                    for (int s = 1; s < 4; s++) System.arraycopy(e, 0, e, s * SEASON, SEASON);
                }
            }
        }
        h.dirty(WILD);
    }

    private void walk(NARCArchive narc, boolean timeOfDay, List<EncounterSet> sets, boolean write) {
        int next = 0;
        for (byte[] e : narc.files) {
            int seasons = seasons(e, timeOfDay);
            for (int s = 0; s < seasons; s++) {
                int start = s * SEASON, off = start + 8;
                for (int t = 0; t < 7; t++) {
                    if ((e[start + t] & 0xFF) != 0) {
                        if (next >= sets.size()) throw new IllegalArgumentException("fewer wild encounter sets than the game has");
                        EncounterSet area = sets.get(next++);
                        if (area.encounters.size() < AMOUNTS[t]) throw new IllegalArgumentException("a wild encounter set has too few slots");
                        for (int k = 0; k < AMOUNTS[t]; k++) {
                            Encounter enc = area.encounters.get(k);
                            if (enc == null || enc.pokemon == null) throw new IllegalArgumentException("a wild encounter has no Pokémon");
                            int raw = rawOf(enc.pokemon);
                            if (!ok(raw)) throw new IllegalArgumentException("wild encounter Pokémon " + enc.pokemon.fullName() + " has no species id");
                            if (write) {
                                int p = off + k * 4;
                                int forme = enc.pokemon.baseForme != null ? enc.pokemon.formeNumber : enc.formeNumber;
                                pw(e, p, raw | ((forme & 0x1F) << 11));
                                e[p + 2] = (byte) clamp(enc.level, 1, 100);
                                e[p + 3] = (byte) clamp(enc.maxLevel, 0, 100);
                            }
                        }
                    }
                    off += AMOUNTS[t] * 4;
                }
            }
        }
        if (next != sets.size()) throw new IllegalArgumentException("more wild encounter sets than the game has");
    }

    // ---------------------------------------------------------------- starters

    /** The three starters' places in the intro script: [starter][the 3 places holding its species], or null. */
    private int[][] starterOffsets() {
        if (starterFile != -2) return starterOffsets;
        starterFile = -1;
        List<byte[]> files = h.narc(SCRIPTS).files;
        List<Integer> order = new ArrayList<Integer>();
        if (STARTER_SCRIPT < files.size()) order.add(STARTER_SCRIPT);
        for (int f = 0; f < files.size(); f++) if (f != STARTER_SCRIPT) order.add(f);
        for (int f : order) {
            byte[] b = files.get(f);
            List<int[]> hits = new ArrayList<int[]>();
            // 25 80 <species> 57 00 01 <species> 57 00 02 <species>
            for (int i = 0; i + 14 <= b.length; i++) {
                if (b[i] == 0x25 && b[i + 1] == (byte) 0x80 && b[i + 4] == 0x57 && b[i + 5] == 0 && b[i + 6] == 1
                    && b[i + 9] == 0x57 && b[i + 10] == 0 && b[i + 11] == 2) {
                    int sp = w(b, i + 2);
                    if (w(b, i + 7) == sp && w(b, i + 12) == sp && ok(sp)) hits.add(new int[] {i + 2, i + 7, i + 12});
                }
            }
            if (hits.size() == 3) {
                int a = w(b, hits.get(0)[0]), c = w(b, hits.get(1)[0]), d = w(b, hits.get(2)[0]);
                if (a != c && a != d && c != d) {
                    starterFile = f;
                    starterOffsets = hits.toArray(new int[0][]);
                    return starterOffsets;
                }
            }
        }
        starterOffsets = null;
        return null;
    }

    boolean startersSupported() {
        return starterOffsets() != null;
    }

    /** The three starters (an empty list when the intro script isn't the shape the randomizer can change). */
    List<Pokemon> getStarters() {
        List<Pokemon> out = new ArrayList<Pokemon>();
        int[][] offs = starterOffsets();
        if (offs == null) return out;
        byte[] b = h.narc(SCRIPTS).files.get(starterFile);
        for (int[] o : offs) out.add(h.species(w(b, o[0])));
        return out;
    }

    boolean setStarters(List<Pokemon> starters) {
        int[][] offs = starterOffsets();
        if (offs == null || starters == null || starters.size() != 3) return false;
        Pokemon[] pk = new Pokemon[3];
        int[] raw = new int[3];
        for (int i = 0; i < 3; i++) {
            if (starters.get(i) == null) return false;
            pk[i] = base(starters.get(i));
            raw[i] = h.raw(pk[i]);
            if (!ok(raw[i])) return false;
        }
        // the selection screen's pictures first: nothing is written when a starter has none
        NARCArchive gfx = h.narc(STARTER_GFX), sprites = h.narc(POKEGRA);
        if (gfx.files.size() < 15) return false;
        byte[][] palette = new byte[3][], picture = new byte[3][];
        for (int i = 0; i < 3; i++) {
            int at = spriteBase(raw[i], sprites);
            if (at < 0) return false;
            byte[] pic;
            try {
                pic = DSDecmp.Decompress(sprites.files.get(at));
            } catch (RuntimeException e) {
                return false;
            }
            if (pic == null || pic.length != gfx.files.get(12 + i).length) return false;
            palette[i] = sprites.files.get(at + 18).clone();
            picture[i] = pic;
        }
        byte[] script = h.narc(SCRIPTS).files.get(starterFile);
        int[] old = new int[3];
        for (int i = 0; i < 3; i++) old[i] = w(script, offs[i][0]);
        for (int i = 0; i < 3; i++) {
            for (int o : offs[i]) pw(script, o, raw[i]);
            gfx.files.set(i * 2, palette[i]);
            gfx.files.set(12 + i, picture[i]);
        }
        h.dirty(SCRIPTS);
        h.dirty(STARTER_GFX);
        // NDSY9Entry recompresses the overlay on save; the starter screen needs the compressed layout.
        patchCries(old, raw);
        starterTypeText(pk);
        return true;
    }

    /** First file of a species' 20-file sprite set in the Pokémon graphics, or -1 (vanilla ids, then the hack's appended ones). */
    private static int spriteBase(int raw, NARCArchive pg) {
        int at;
        if (raw >= 1 && raw <= 649) at = raw * 20;
        else if (raw >= 710 && raw <= 1085) at = 15065 + (raw - 710) * 20;
        else return -1;
        if (at + 18 >= pg.files.size()) return -1;
        byte[] pal = pg.files.get(at + 18), pic = pg.files.get(at);
        boolean palette = pal.length >= 4 && pal[0] == 'R' && pal[1] == 'L' && pal[2] == 'C' && pal[3] == 'N';
        return palette && pic.length > 4 && (pic[0] == 0x10 || pic[0] == 0x11) ? at : -1;
    }

    /** The cries the selection screen plays: three species ids behind a fixed prefix in the starter overlay. */
    private void patchCries(int[] old, int[] raw) {
        byte[] ovl = h.overlay(STARTER_CRY_OVERLAY);
        int at = indexOf(ovl, STARTER_CRY_PREFIX);
        if (at < 0 || indexOf(ovl, STARTER_CRY_PREFIX, at + 1) >= 0) return;
        at += STARTER_CRY_PREFIX.length;
        if (at + 6 > ovl.length) return;
        for (int i = 0; i < 3; i++) if (w(ovl, at + i * 2) != old[i]) return;
        for (int i = 0; i < 3; i++) pw(ovl, at + i * 2, raw[i]);
        h.overlay(STARTER_CRY_OVERLAY, ovl);
    }

    private static int indexOf(byte[] d, byte[] needle) {
        return indexOf(d, needle, 0);
    }

    private static int indexOf(byte[] d, byte[] needle, int from) {
        outer:
        for (int i = from; i + needle.length <= d.length; i++) {
            for (int k = 0; k < needle.length; k++) if (d[i + k] != needle[k]) continue outer;
            return i;
        }
        return -1;
    }

    /** "The Grass-type Pokémon" on the pedestals follows the new starters' types (their names are in the text as a variable). */
    private void starterTypeText(Pokemon[] pk) {
        final Pattern type = Pattern.compile("(The )[A-Za-z]+(-type Pok)");
        rewriteStory(STARTER_TEXT_BANK, new Function<List<String>, Boolean>() {
            public Boolean apply(List<String> strings) {
                boolean changed = false;
                for (int i = 0; i < 3; i++) {
                    int at = STARTER_TEXT_FIRST - i;
                    if (at >= strings.size() || pk[i].primaryType == null) continue;
                    Matcher m = type.matcher(strings.get(at));
                    if (m.find()) {
                        String s = strings.get(at).substring(0, m.start()) + m.group(1) + pk[i].primaryType.camelCase()
                            + m.group(2) + strings.get(at).substring(m.end());
                        if (!s.equals(strings.get(at))) {
                            strings.set(at, s);
                            changed = true;
                        }
                    }
                }
                return changed;
            }
        });
    }

    /** Edit one story text bank; left alone unless the text codec reads back exactly what it wrote. */
    private boolean rewriteStory(int bank, Function<List<String>, Boolean> edit) {
        NARCArchive story = h.narc(STORY);
        if (bank >= story.files.size()) return false;
        byte[] raw = story.files.get(bank);
        List<String> strings = new ArrayList<String>(PPTxtHandler.readTexts(raw));
        if (!edit.apply(strings)) return false;
        byte[] saved = PPTxtHandler.saveEntry(raw, strings);
        if (!PPTxtHandler.readTexts(saved).equals(strings)) return false;
        story.files.set(bank, saved);
        h.dirty(STORY);
        return true;
    }

    // ---------------------------------------------------------------- static encounters

    /** One place in the data holding a Pokémon that is given or fought. */
    private static final class Spot {
        final int kind, file, cmd, species, level, maxLevel, forme, opcode;
        final int raw, origForme, origLevel, origMax;

        Spot(int kind, int file, int cmd, int species, int level, int maxLevel, int forme, int opcode, byte[] d) {
            this.kind = kind;
            this.file = file;
            this.cmd = cmd;
            this.species = species;
            this.level = level;
            this.maxLevel = maxLevel;
            this.forme = forme;
            this.opcode = opcode;
            boolean grotto = kind == GROTTO;
            raw = w(d, species);
            origForme = forme < 0 ? 0 : grotto ? d[forme] & 0xFF : w(d, forme);
            origLevel = level < 0 ? 1 : grotto ? d[level] & 0xFF : w(d, level);
            origMax = maxLevel < 0 ? 0 : d[maxLevel] & 0xFF;
        }
    }

    boolean canChangeStaticPokemon() {
        return !statics().isEmpty();
    }

    private List<List<Spot>> statics() {
        if (groups == null) groups = scanStatics();
        return groups;
    }

    private List<List<Spot>> scanStatics() {
        List<List<Spot>> out = new ArrayList<List<Spot>>();
        Map<Integer, List<Spot>> bySpecies = new LinkedHashMap<Integer, List<Spot>>();
        List<byte[]> files = h.narc(SCRIPTS).files;
        starterOffsets();
        for (int f = 0; f < files.size(); f++) {
            byte[] b = files.get(f);
            List<Spot> menu = new ArrayList<Spot>();
            for (Spot s : scriptSpots(f, b, f == starterFile, menu)) {
                List<Spot> g = bySpecies.get(groupKey(s));
                if (g == null) bySpecies.put(groupKey(s), g = new ArrayList<Spot>());
                g.add(s);
            }
            for (Spot s : menu) out.add(new ArrayList<Spot>(Collections.singletonList(s)));
        }
        // a Pokémon met or given in several places is one encounter, so every place keeps agreeing with the others
        List<List<Spot>> merged = new ArrayList<List<Spot>>(bySpecies.values());
        merged.addAll(out);
        out = merged;
        List<byte[]> hollows = h.narc(GROTTOES).files;
        identicalHalves.clear();
        for (int f = 0; f < hollows.size(); f++) {
            byte[] b = hollows.get(f);
            if (b.length < 2 * GROTTO_VERSION_LEN) continue;
            if (Arrays.equals(Arrays.copyOfRange(b, 0, GROTTO_VERSION_LEN), Arrays.copyOfRange(b, GROTTO_VERSION_LEN, 2 * GROTTO_VERSION_LEN))) {
                identicalHalves.add(f);
            }
            for (int r = 0; r < 3; r++) {
                int at = GROTTO_VERSION * GROTTO_VERSION_LEN + r * GROTTO_RARITY_LEN;
                List<List<Spot>> block = new ArrayList<List<Spot>>();
                for (int g = 0; g < 4; g++) {
                    int raw = w(b, at + g * 2);
                    if (!ok(raw)) continue;
                    Spot s = new Spot(GROTTO, f, at, at + g * 2, at + 12 + g, at + 8 + g, at + 20 + g, 0, b);
                    List<Spot> same = null;
                    for (List<Spot> x : block) if (x.get(0).raw == s.raw && x.get(0).origForme == s.origForme) same = x;
                    if (same == null) block.add(same = new ArrayList<Spot>());
                    same.add(s);
                }
                out.addAll(block);
            }
        }
        return out;
    }

    /**
     * Places of one encounter: by species, except that a battle with a form of its own (Kyurem-Black, Giratina-Origin,
     * the Galarian birds…, command 0x297) is not the same encounter as the plain Pokémon (UPR keeps Kyurem, Kyurem-Black
     * and Kyurem-White apart too).
     */
    private static int groupKey(Spot s) {
        return s.kind == BATTLE && s.opcode == FUSION_BATTLE ? s.raw | s.origForme << 16 : s.raw;
    }

    /**
     * The Pokémon a script file fights (0x174; 0x297 with a form) or gives (0x10C, 0x10E; eggs 0x10F; a chosen one by
     * variable, eggs included), literal only.
     */
    private List<Spot> scriptSpots(int f, byte[] b, boolean starters, List<Spot> menu) {
        List<Spot> out = new ArrayList<Spot>();
        List<int[]> varGives = new ArrayList<int[]>(); // {command, variable, level offset (-1: egg), egg}
        for (int i = 0; i + 10 <= b.length; i++) {
            if ((b[i] & 0xFF) == FUSION_BATTLE && b[i + 1] == 2) {
                // 97 02 <species> <level> <forme> <result variable>, as of Kyurem-Black/White and the hack's legends
                int sp = w(b, i + 2), lv = w(b, i + 4), forme = w(b, i + 6), result = w(b, i + 8);
                if (ok(sp) && lv >= 2 && lv <= 100 && forme < 32 && result >= 0x8000 && result < 0x8100) {
                    out.add(new Spot(BATTLE, f, i, i + 2, i + 4, -1, i + 6, FUSION_BATTLE, b));
                }
                continue;
            }
            if (b[i + 1] != 1) continue;
            int op = b[i] & 0xFF;
            if (op == 0x74) {
                int sp = w(b, i + 2), lv = w(b, i + 4);
                if (!ok(sp)) continue;
                if (lv >= 2 && lv <= 100) out.add(new Spot(BATTLE, f, i, i + 2, i + 4, -1, -1, op, b));
                // the level is a variable (Foongus/Amoonguss "item balls"): only the species is ours
                else if (lv >= 0x8000 && lv < 0x8100 && w(b, i + 6) == 0x0400 && b[i + 8] == 0x77 && b[i + 9] == 1) {
                    out.add(new Spot(BALL, f, i, i + 2, -1, -1, -1, op, b));
                }
            } else if ((op == 0x0C || op == 0x0E || op == 0x0F) && b[i + 3] == (byte) 0x80) {
                int sp = w(b, i + 4);
                if (op == 0x0F) {
                    if (w(b, i + 6) != 0) continue;
                    if (ok(sp)) out.add(new Spot(EGG, f, i, i + 4, -1, -1, -1, op, b));
                    else if (sp >= 0x8000 && sp < 0x8100) varGives.add(new int[] {i, sp, -1, 1});
                    continue;
                }
                int forme = w(b, i + 6), lv = w(b, i + 8);
                if (lv < 1 || lv > 100) continue;
                if (ok(sp) && forme < 32) out.add(new Spot(GIFT, f, i, i + 4, i + 8, -1, i + 6, op, b));
                else if (op == 0x0C && sp >= 0x8000 && sp < 0x8100) varGives.add(new int[] {i, sp, i + 8, 0});
            }
        }
        if (starters) return out; // (the starters' own gift is not one to change by variable)
        // a gift whose species comes from a variable (fossils, a menu of gifts): the values the variable is set to
        // (28 00 <variable> <species>), when every non-zero one of them is a Pokémon
        Map<Integer, Boolean> done = new HashMap<Integer, Boolean>();
        for (int[] g : varGives) {
            if (done.put(g[1], true) != null) continue;
            List<Spot> sets = new ArrayList<Spot>();
            boolean all = true;
            for (int i = 0; i + 6 <= b.length; i++) {
                if (b[i] == 0x28 && b[i + 1] == 0 && w(b, i + 2) == g[1]) {
                    int sp = w(b, i + 4);
                    if (sp == 0) continue;
                    if (!ok(sp)) all = false;
                    else sets.add(new Spot(g[3] != 0 ? EGG_MENU : MENU, f, i, i + 4, g[2], -1, -1, 0x28, b));
                }
            }
            if (all && sets.size() >= 2) menu.addAll(sets);
        }
        return out;
    }

    List<StaticEncounter> getStaticPokemon() {
        groups = scanStatics();
        List<StaticEncounter> out = new ArrayList<StaticEncounter>();
        for (List<Spot> g : groups) {
            StaticEncounter se = encounter(g.get(0));
            for (int i = 1; i < g.size(); i++) se.linkedEncounters.add(encounter(g.get(i)));
            out.add(se);
        }
        return out;
    }

    private StaticEncounter encounter(Spot s) {
        StaticEncounter se = new StaticEncounter(formed(h.species(s.raw), s.origForme));
        se.forme = s.origForme;
        se.level = s.origLevel;
        se.maxLevel = s.kind == GROTTO ? s.origMax : 0;
        se.isEgg = s.kind == EGG || s.kind == EGG_MENU;
        return se;
    }

    boolean setStaticPokemon(List<StaticEncounter> list) {
        List<List<Spot>> g = statics();
        groups = null;
        if (list == null || list.size() != g.size()) return false;
        for (int i = 0; i < g.size(); i++) {
            StaticEncounter se = list.get(i);
            if (se == null || se.pkmn == null || !ok(rawOf(se.pkmn)) || se.linkedEncounters.size() != g.get(i).size() - 1) return false;
        }
        List<byte[]> scripts = h.narc(SCRIPTS).files, hollows = h.narc(GROTTOES).files;
        // "play cry" commands to follow a replaced Pokémon: per script file, and in every file for a legend that is
        // fought (UPR changes the cries of Reshiram, Kyurem… in the story scripts too); species | forme << 16 → same
        Map<Integer, Map<Integer, Integer>> cries = new HashMap<Integer, Map<Integer, Integer>>();
        Map<Integer, Integer> legends = new HashMap<Integer, Integer>();
        java.util.Set<Integer> plain = new java.util.HashSet<Integer>(); // species that have an encounter of their base form
        for (List<Spot> group : g) for (Spot s : group) if (s.origForme == 0) plain.add(s.raw);
        for (int i = 0; i < g.size(); i++) {
            StaticEncounter se = list.get(i);
            int raw = rawOf(se.pkmn);
            for (int k = 0; k < g.get(i).size(); k++) {
                Spot s = g.get(i).get(k);
                StaticEncounter x = k == 0 ? se : se.linkedEncounters.get(k - 1);
                byte[] d = s.kind == GROTTO ? hollows.get(s.file) : scripts.get(s.file);
                // Linked gifts can be different forms of the same species (e.g. Pikachu caps).
                int forme = raw == s.raw ? s.origForme : x.forme;
                if (write(s, d, raw, forme, x.level, x.maxLevel) && s.kind != GROTTO && s.kind != MENU && s.kind != EGG_MENU
                        && raw != s.raw) {
                    Map<Integer, Integer> m = cries.computeIfAbsent(s.file, f -> new HashMap<>());
                    cry(m, s, raw, clamp(forme, 0, 31), plain);
                    Pokemon was = h.species(s.raw);
                    if (s.kind == BATTLE && was != null && was.isLegendary()) cry(legends, s, raw, clamp(forme, 0, 31), plain);
                }
            }
        }
        if (!cries.isEmpty() || !legends.isEmpty()) {
            for (int f = 0; f < scripts.size(); f++) {
                Map<Integer, Integer> own = cries.get(f);
                if (own != null || !legends.isEmpty()) replaceCries(scripts.get(f), own, legends);
            }
        }
        h.dirty(SCRIPTS);
        mirrorGrottoes(hollows);
        h.dirty(GROTTOES);
        return true;
    }

    /** Write a spot, only where the data is still what was scanned. Returns whether its species was changed. */
    private boolean write(Spot s, byte[] d, int raw, int forme, int level, int maxLevel) {
        boolean grotto = s.kind == GROTTO;
        if (s.kind != GROTTO && (d[s.cmd] & 0xFF) != s.opcode) return false;
        if (w(d, s.species) != s.raw) return false;
        if (s.level >= 0 && level >= 1 && level <= 100 && level != s.origLevel) {
            if (grotto) {
                d[s.level] = (byte) level;
            } else if (w(d, s.level) == s.origLevel) {
                pw(d, s.level, level);
            }
        }
        if (grotto && s.maxLevel >= 0) {
            int max = maxLevel <= 0 ? Math.max(level, s.origMax) : maxLevel;
            if (max >= 1 && max <= 100 && max >= Math.max(level, 1)) d[s.maxLevel] = (byte) max;
        }
        forme = clamp(forme, 0, 31);
        if (raw == s.raw && (s.forme < 0 || forme == s.origForme)) return false;
        pw(d, s.species, raw);
        if (s.forme >= 0) {
            if (grotto) d[s.forme] = (byte) forme;
            else pw(d, s.forme, forme);
        }
        return raw != s.raw;
    }

    /**
     * The cry a replaced Pokémon's spot is followed by. The cry of its own form is replaced with the new Pokémon and its
     * form; a form-less cry (ab 00 <species> 00 00) of an encounter whose form the cry doesn't name too, unless another
     * encounter owns the plain Pokémon.
     */
    private static void cry(Map<Integer, Integer> m, Spot s, int raw, int forme, java.util.Set<Integer> plain) {
        m.put(s.raw | s.origForme << 16, raw | forme << 16);
        if (s.origForme != 0 && !plain.contains(s.raw)) {
            Integer none = s.raw;
            if (!m.containsKey(none)) m.put(none, raw);
        }
    }

    /** The "play cry" command (ab 00 <species> <forme>) of every Pokémon that was replaced in this script. */
    private static void replaceCries(byte[] d, Map<Integer, Integer> own, Map<Integer, Integer> legends) {
        for (int i = 0; i + 6 <= d.length; i++) {
            if ((d[i] & 0xFF) == 0xAB && d[i + 1] == 0) {
                int key = w(d, i + 2) | w(d, i + 4) << 16;
                Integer to = own == null ? null : own.get(key);
                if (to == null) to = legends.get(key);
                if (to != null) {
                    pw(d, i + 2, to);
                    pw(d, i + 4, to >>> 16);
                }
            }
        }
    }

    /** Hidden Grotto files whose two game-version halves were identical stay identical. */
    private void mirrorGrottoes(List<byte[]> hollows) {
        for (int f = 0; f < hollows.size(); f++) {
            if (!identicalHalves.contains(f)) continue;
            byte[] b = hollows.get(f);
            System.arraycopy(b, GROTTO_VERSION_LEN, b, 0, GROTTO_VERSION_LEN);
        }
    }

    private final java.util.Set<Integer> identicalHalves = new java.util.HashSet<Integer>();

    // ---------------------------------------------------------------- in-game trades

    private boolean tradeUsable(int i, byte[] t) {
        return i != UNUSED_TRADE && t.length >= TRADE_MIN_LEN && ok(l(t, 4)) && ok(l(t, 0x5C));
    }

    List<IngameTrade> getIngameTrades() {
        List<IngameTrade> out = new ArrayList<IngameTrade>();
        List<byte[]> files = h.narc(TRADES).files;
        List<String> text = h.text(TRADE_TEXT_BANK);
        for (int i = 0; i < files.size(); i++) {
            byte[] t = files.get(i);
            if (!tradeUsable(i, t)) continue;
            IngameTrade trade = new IngameTrade();
            trade.id = i;
            trade.nickname = i * 2 < text.size() ? text.get(i * 2) : "";
            trade.otName = i * 2 + 1 < text.size() ? text.get(i * 2 + 1) : "";
            trade.givenPokemon = formed(h.species(l(t, 4)), l(t, 8));
            trade.requestedPokemon = h.species(l(t, 0x5C));
            trade.ivs = new int[6];
            for (int k = 0; k < 6; k++) trade.ivs[k] = l(t, 0x10 + k * 4);
            trade.otId = w(t, 0x34);
            trade.item = l(t, 0x4C);
            out.add(trade);
        }
        return out;
    }

    void setIngameTrades(List<IngameTrade> trades) {
        List<byte[]> files = h.narc(TRADES).files;
        List<Integer> used = new ArrayList<Integer>();
        for (int i = 0; i < files.size(); i++) if (tradeUsable(i, files.get(i))) used.add(i);
        if (trades == null || trades.size() != used.size()) throw new IllegalArgumentException("the trade list doesn't match the game's trades");
        for (IngameTrade t : trades) {
            if (t == null || t.givenPokemon == null || t.requestedPokemon == null
                || !ok(rawOf(t.givenPokemon)) || !ok(rawOf(t.requestedPokemon))) {
                throw new IllegalArgumentException("a trade has no valid Pokémon");
            }
        }
        List<String> text = new ArrayList<String>(h.text(TRADE_TEXT_BANK));
        boolean textChanged = false;
        Map<Integer, String[]> renames = new HashMap<Integer, String[]>(); // trade → {old given, new given, old requested, new requested}
        for (int n = 0; n < used.size(); n++) {
            int i = used.get(n);
            byte[] t = files.get(i);
            IngameTrade trade = trades.get(n);
            Pokemon oldGiven = h.species(l(t, 4)), oldRequested = h.species(l(t, 0x5C));
            int given = rawOf(trade.givenPokemon), requested = rawOf(trade.requestedPokemon);
            int forme = trade.givenPokemon.baseForme != null ? trade.givenPokemon.formeNumber : given == l(t, 4) ? l(t, 8) : 0;
            if (given != l(t, 4) || forme != l(t, 8)) {
                pl(t, 4, given);
                pl(t, 8, forme);
            }
            if (requested != l(t, 0x5C)) pl(t, 0x5C, requested);
            if (trade.ivs != null && trade.ivs.length == 6) {
                // 0xff means the game rolls this IV. Only overwrite it when UPR supplied a new IV.
                for (int k = 0; k < 6; k++) {
                    int iv = trade.ivs[k];
                    if (iv >= 0 && iv <= 31) pl(t, 0x10 + k * 4, iv);
                }
            }
            pw(t, 0x34, trade.otId & 0xFFFF);
            pl(t, 0x4C, Math.max(0, trade.item));
            if (i * 2 + 1 < text.size()) {
                String nick = clip(trade.nickname, 10), ot = clip(trade.otName, 7);
                if (!nick.equals(text.get(i * 2))) {
                    text.set(i * 2, nick);
                    textChanged = true;
                }
                if (!ot.equals(text.get(i * 2 + 1))) {
                    text.set(i * 2 + 1, ot);
                    textChanged = true;
                }
            }
            renames.put(i, new String[] {oldGiven.name, base(trade.givenPokemon).name, oldRequested.name, base(trade.requestedPokemon).name});
        }
        h.dirty(TRADES);
        if (textChanged) h.text(TRADE_TEXT_BANK, text);
        traderTalk(renames);
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) : s;
    }

    /** What the traders say names the Pokémon: follow the trades (names are replaced whole-word, all at once). */
    private void traderTalk(Map<Integer, String[]> renames) {
        Map<Integer, Map<String, String>> byBank = new HashMap<Integer, Map<String, String>>();
        for (int[] talk : TRADE_TALK) {
            String[] r = renames.get(talk[0]);
            if (r == null) continue;
            Map<String, String> m = byBank.get(talk[1]);
            if (m == null) byBank.put(talk[1], m = new HashMap<String, String>());
            addRename(m, r[0], r[1]);
            addRename(m, r[2], r[3]);
        }
        for (Map.Entry<Integer, Map<String, String>> e : byBank.entrySet()) {
            final Map<String, String> m = e.getValue();
            if (m.isEmpty()) continue;
            List<String> keys = new ArrayList<String>(m.keySet());
            Collections.sort(keys, new Comparator<String>() {
                public int compare(String a, String b) {
                    return b.length() - a.length();
                }
            });
            StringBuilder re = new StringBuilder("(?<![\\p{L}\\p{N}])(");
            for (int i = 0; i < keys.size(); i++) re.append(i > 0 ? "|" : "").append(Pattern.quote(keys.get(i)));
            final Pattern names = Pattern.compile(re.append(")(?![\\p{L}\\p{N}])").toString());
            rewriteStory(e.getKey(), new Function<List<String>, Boolean>() {
                public Boolean apply(List<String> strings) {
                    boolean changed = false;
                    for (int i = 0; i < strings.size(); i++) {
                        Matcher mt = names.matcher(strings.get(i));
                        StringBuffer sb = new StringBuffer();
                        while (mt.find()) mt.appendReplacement(sb, Matcher.quoteReplacement(m.get(mt.group(1))));
                        mt.appendTail(sb);
                        if (!sb.toString().equals(strings.get(i))) {
                            strings.set(i, sb.toString());
                            changed = true;
                        }
                    }
                    return changed;
                }
            });
        }
    }

    private static void addRename(Map<String, String> m, String from, String to) {
        if (from == null || to == null || from.isEmpty() || from.equals(to)) return;
        if (!m.containsKey(from)) m.put(from, to);
    }
}
