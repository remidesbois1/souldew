import com.dabomstew.pkrandom.constants.Gen5Constants;
import com.dabomstew.pkrandom.pokemon.*;
import java.util.*;

/** Keep UPR's numbers dense and in National Dex order. The ROM stores a different species ID,
 * and a third index for a particular form's personal, evolution and learnset records. */
final class BoundlessDex {
    static final String PERSONAL = "a/0/1/6", EVOS = "a/0/1/9";
    static final int COUNT = 1025;
    private final BoundlessRomHandler rom;
    private final Entry[] species = new Entry[1086];
    final List<Pokemon> all = new ArrayList<>();
    final List<Pokemon> irregular = new ArrayList<>();
    private final List<byte[]> stats, evos;
    private final BitSet abilities = new BitSet();

    private static final class Entry extends Pokemon {
        final int index;
        int firstForm;
        Entry(int index) { this.index = index; }

        @Override public boolean isLegendary() {
            int n = getBaseNumber();
            return super.isLegendary() || n == 808 || n == 809 || n >= 888 && n <= 898 || n == 905
                    || n >= 1001 && n <= 1004 || n == 1007 || n == 1008 || n >= 1014 && n <= 1017 || n >= 1024 && n <= 1025;
        }
        @Override public boolean isStrongLegendary() {
            int n = getBaseNumber();
            return super.isStrongLegendary() || n >= 888 && n <= 890 || n == 898 || n == 1007 || n == 1008 || n == 1024;
        }
    }

    BoundlessDex(BoundlessRomHandler rom) {
        this.rom = rom;
        stats = rom.narc(PERSONAL).files;
        evos = rom.narc(EVOS).files;
        List<String> names = rom.text(90);
        byte[] order = rom.narc("a/0/9/7").files.get(3);
        if (order.length != COUNT * 2 || names.size() != species.length || stats.size() != evos.size())
            throw new IllegalArgumentException("Unknown Boundless Black 2 Pokédex layout");
        all.add(null);
        for (int n = 1; n <= COUNT; n++) {
            int raw = word(order, 2 * (n - 1));
            if ((n <= 649 ? raw != n : raw < 710 || raw >= species.length) || species[raw] != null)
                throw new IllegalArgumentException("Invalid Boundless Black 2 species order");
            species[raw] = load(raw, names.get(raw));
        }
        for (int n = 1; n <= COUNT; n++) {
            Entry base = (Entry) all.get(n);
            byte[] data = stats.get(base.index);
            int first = word(data, 28);
            if (first == 0) continue;
            base.firstForm = all.size();
            for (int form = 1; form < (data[32] & 255); form++) {
                Entry p = load(first + form - 1, base.name);
                p.baseForme = base;
                p.formeNumber = form;
                p.formeSuffix = "-" + form;
                // Only forms the game actually puts in wild slots are safe to roll (not battle-only Megas).
                irregular.add(p);
            }
        }
        for (Pokemon p : all) if (p != null) loadEvolutions(p);
    }

    Pokemon species(int raw) { return raw > 0 && raw < species.length ? species[raw] : null; }
    int personal(Pokemon p) { return ((Entry) p).index; }
    int raw(Pokemon p) { return personal(p.baseForme == null ? p : p.baseForme); }
    Pokemon form(Pokemon p, int form) {
        if (form <= 0 || p.baseForme != null) return p;
        int first = ((Entry) p).firstForm;
        if (first == 0 || form >= (stats.get(personal(p))[32] & 255)) return p;
        return all.get(first + form - 1);
    }

    private static int word(byte[] b, int pos) { return (b[pos] & 255) | ((b[pos + 1] & 255) << 8); }
    private static boolean marked(byte[] b) { return b[57] == 'B' && b[58] == '2' && b[59] == 1; }
    private static int ability(byte[] b, int slot) {
        return (b[24 + slot] & 255) | (marked(b) ? (b[53 + slot] & 255) << 8 : 0);
    }

    private Entry load(int id, String name) {
        Entry p = new Entry(id);
        p.number = all.size();
        p.name = name;
        byte[] b = stats.get(id);
        if (b.length != 76 || b[0] == 0 || (b[6] & 255) > 17 || (b[7] & 255) > 17 || evos.get(id).length != 42)
            throw new IllegalArgumentException("Invalid Boundless Black 2 personal entry " + id);
        p.hp = b[0] & 255; p.attack = b[1] & 255; p.defense = b[2] & 255;
        p.speed = b[3] & 255; p.spatk = b[4] & 255; p.spdef = b[5] & 255;
        p.primaryType = Gen5Constants.typeTable[b[6]];
        p.secondaryType = b[6] == b[7] ? null : Gen5Constants.typeTable[b[7]];
        p.catchRate = b[8] & 255;
        p.growthCurve = ExpCurve.fromByte(b[21]);
        p.ability1 = ability(b, 0); p.ability2 = ability(b, 1); p.ability3 = ability(b, 2);
        abilities.set(p.ability1); abilities.set(p.ability2); abilities.set(p.ability3);
        if (word(b, 12) == word(b, 14) && word(b, 16) == 0) p.guaranteedHeldItem = word(b, 12);
        else {
            p.commonHeldItem = word(b, 12); p.rareHeldItem = word(b, 14); p.darkGrassHeldItem = word(b, 16);
        }
        all.add(p);
        return p;
    }

    int maxAbility() { return abilities.length() - 1; }
    void excludeAbilities(List<Integer> banned) {
        // Empty slots and abilities tied to a particular form or battle transformation.
        for (int i = 1; i <= maxAbility(); i++) if (!abilities.get(i)) banned.add(i);
        Collections.addAll(banned, 59, 121, 122, 161, 176, 208, 210, 211, 221, 222, 223, 225, 248, 258, 278, 279, 303, 304, 305, 306);
    }

    // Preserve the hack's extra evolution conditions, even when UPR replaces an evolution's target.
    // UPR keeps the order of the seven slots. Its own condition changes (e.g. trade -> level) take precedence.
    private static EvolutionType method(int id) {
        switch (id) {
            case 32: return EvolutionType.LEVEL_DAY;
            case 33: return EvolutionType.LEVEL_NIGHT;
            case 35: return EvolutionType.LEVEL_RAIN;
            case 36: return EvolutionType.HAPPINESS_DAY;
            case 37: return EvolutionType.HAPPINESS_NIGHT;
            case 39: return EvolutionType.HAPPINESS;
            case 42: return EvolutionType.FAIRY_AFFECTION;
            case 43: return EvolutionType.LEVEL_DUSK;
            case 41: case 44: return EvolutionType.STONE;
            case 34: case 38: case 45: return EvolutionType.NONE;
            default:
                if (id > 0 && id <= 27) return EvolutionType.fromIndex(5, id);
                throw new IllegalArgumentException("Unknown evolution method " + id);
        }
    }

    private void loadEvolutions(Pokemon p) {
        byte[] b = evos.get(personal(p));
        for (int off = 0; off < b.length; off += 6) {
            int id = word(b, off);
            if (id == 0) continue;
            Pokemon to = species(word(b, off + 4) & 0x7ff);
            if (to == null) throw new IllegalArgumentException("Invalid evolution target for " + p.name);
            Evolution e = new Evolution(p, to, true, method(id), word(b, off + 2));
            p.evolutionsFrom.add(e);
            to.evolutionsTo.add(e);
        }
        if (p.evolutionsFrom.size() > 1) for (Evolution e : p.evolutionsFrom) e.carryStats = e.type == EvolutionType.LEVEL_CREATE_EXTRA;
    }

    private void saveEvolutions(Pokemon p) {
        byte[] b = evos.get(personal(p));
        int off = 0;
        for (Evolution e : p.evolutionsFrom) {
            if (off == b.length) throw new IllegalArgumentException("Too many evolutions for " + p.name);
            int previous = word(b, off), target = word(b, off + 4);
            int id = previous != 0 && method(previous) == e.type ? previous : e.type.toIndex(5);
            if ((previous == 36 || previous == 37) && e.type == EvolutionType.HAPPINESS) id = 39;
            if (id <= 0) throw new IllegalArgumentException("Unsupported evolution method " + e.type);
            rom.putWord(b, off, id);
            rom.putWord(b, off + 2, e.extraInfo);
            int raw = raw(e.to);
            // High bits select a specific form. Never carry the old target's form onto another species.
            if ((target & 0x7ff) != raw) rom.putWord(b, off + 4, raw);
            off += 6;
        }
        Arrays.fill(b, off, b.length, (byte) 0);
    }

    private static byte type(Type t) { return t == Type.FAIRY ? 17 : Gen5Constants.typeToByte(t); }

    void save() {
        for (Pokemon p : all) {
            if (p == null) continue;
            byte[] b = stats.get(personal(p));
            b[0] = (byte) p.hp; b[1] = (byte) p.attack; b[2] = (byte) p.defense;
            b[3] = (byte) p.speed; b[4] = (byte) p.spatk; b[5] = (byte) p.spdef;
            b[6] = type(p.primaryType); b[7] = p.secondaryType == null ? b[6] : type(p.secondaryType);
            b[8] = (byte) p.catchRate;
            b[21] = p.growthCurve.toByte();
            rom.putWord(b, 12, p.guaranteedHeldItem > 0 ? p.guaranteedHeldItem : p.commonHeldItem);
            rom.putWord(b, 14, p.guaranteedHeldItem > 0 ? p.guaranteedHeldItem : p.rareHeldItem);
            rom.putWord(b, 16, p.darkGrassHeldItem);
            if ((p.ability1 | p.ability2 | p.ability3) > 255) { b[57] = 'B'; b[58] = '2'; b[59] = 1; }
            for (int i = 0; i < 3; i++) {
                int value = i == 0 ? p.ability1 : i == 1 ? p.ability2 : p.ability3;
                b[24 + i] = (byte) value;
                if (marked(b)) b[53 + i] = (byte) (value >>> 8);
            }
            saveEvolutions(p);
        }
        rom.dirty(PERSONAL);
        rom.dirty(EVOS);
    }
}
