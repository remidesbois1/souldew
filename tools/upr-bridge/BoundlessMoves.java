import com.dabomstew.pkrandom.constants.Gen5Constants;
import com.dabomstew.pkrandom.constants.Moves;
import com.dabomstew.pkrandom.newnds.NARCArchive;
import com.dabomstew.pkrandom.pokemon.CriticalChance;
import com.dabomstew.pkrandom.pokemon.Move;
import com.dabomstew.pkrandom.pokemon.MoveCategory;
import com.dabomstew.pkrandom.pokemon.MoveLearnt;
import com.dabomstew.pkrandom.pokemon.Pokemon;
import com.dabomstew.pkrandom.pokemon.StatChangeMoveType;
import com.dabomstew.pkrandom.pokemon.StatChangeType;
import com.dabomstew.pkrandom.pokemon.StatusMoveType;
import com.dabomstew.pkrandom.pokemon.StatusType;
import com.dabomstew.pkrandom.pokemon.Type;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Boundless Black 2's moves: the move data (Gen 1-9 moves in slots 1…919, the retail Gen 5 file layout and canonical move
 * numbers), level-up learnsets, egg moves, the TM/HM table, TM/HM and tutor compatibility and the tutors' moves – the
 * methods of UPR's Gen5RomHandler for these, over the hack's tables. Move numbers are the ROM's own everywhere.
 */
final class BoundlessMoves {

    static final String MOVE_DATA = "a/0/2/1", PERSONAL = "a/0/1/6", LEARNSETS = "a/0/1/8", EGG_MOVES = "a/1/2/4";
    /** Text banks: move names, move descriptions, item descriptions (the TM items' text). */
    static final int MOVE_NAMES = 403, MOVE_DESCRIPTIONS = 402, ITEM_DESCRIPTIONS = 63;

    static final int TM_COUNT = Gen5Constants.tmCount, HM_COUNT = Gen5Constants.hmCount, TM_BLOCK_ONE = Gen5Constants.tmBlockOneCount;
    private static final byte[] TM_TABLE_PREFIX = {(byte) 0x87, 0x03, (byte) 0x88, 0x03};
    private static final byte[] ITEM_PALETTE_PREFIX = {(byte) 0xFD, 0x03, (byte) 0xFE, 0x03, 0x02, 0x00, 0x03, 0x00, 0x04, 0x00, 0x05, 0x00, 0x06, 0x00, 0x07, 0x00};
    private static final int FIRST_TM_ITEM = Gen5Constants.tmBlockOneOffset, TM_BLOCK_TWO_ITEM = Gen5Constants.tmBlockTwoOffset;
    private static final int TM_FLAGS_AT = Gen5Constants.bsTMHMCompatOffset, TUTOR_FLAGS_AT = Gen5Constants.bsMTCompatOffset;
    private static final int TUTOR_OVERLAY = 36, TUTOR_TABLE = 0x51538, TUTORS = Gen5Constants.bw2MoveTutorCount, TUTOR_STRIDE = Gen5Constants.bw2MoveTutorBytesPerEntry;
    private static final int MALIGNANT_CHAIN = 919;
    private static final int MOVE_RECORD = 36;
    /** Tutor flag groups in the personal data (4 bytes each) vs the order of the tutor table. */
    private static final int[] TUTOR_GROUP_SIZE = {15, 17, 13, 15}, TUTOR_TABLE_GROUP_SIZE = {13, 15, 15, 17}, TUTOR_GROUP_TABLE_ORDER = {1, 3, 0, 2};

    private final BoundlessRomHandler h;
    private Move[] moves;
    private boolean[] present;
    private int tmTable = -2;
    private int tutorsValid = -1;
    private Map<Integer, Integer> typePalette;

    BoundlessMoves(BoundlessRomHandler h) {
        this.h = h;
    }

    // ---- move data ----

    /** The moves, indexed by move number (0 and the slots the ROM leaves empty hold no real move: see {@link #present}). */
    Move[] moves() {
        if (moves == null) loadMoves();
        return moves;
    }

    /** Is there a move in this slot of the ROM's move table (the empty ones read "-----")? */
    boolean present(int move) {
        moves();
        return move > 0 && move < present.length && present[move];
    }

    private void loadMoves() {
        NARCArchive data = h.narc(MOVE_DATA);
        List<String> names = h.text(MOVE_NAMES);
        int count = data.files.size();
        if (count != MALIGNANT_CHAIN + 1 || names.size() != count) throw new IllegalArgumentException("Unknown Boundless Black 2 move table");
        Move[] list = new Move[count];
        present = new boolean[count];
        for (int i = 1; i < count; i++) {
            byte[] d = data.files.get(i);
            String name = names.get(i).trim();
            Move m = new Move();
            m.number = i;
            m.internalId = i;
            m.name = names.get(i);
            m.type = Type.NORMAL;
            m.category = MoveCategory.STATUS;
            list[i] = m;
            if (d.length != MOVE_RECORD) throw new IllegalArgumentException("Invalid move record " + i);
            if (d[5] == 0 || name.isEmpty() || name.equals("-----")) continue;
            present[i] = true;
            parse(m, d, i);
        }
        moves = list;
    }

    private static void parse(Move m, byte[] d, int i) {
        m.effectIndex = word(d, 16);
        m.hitratio = d[4] & 0xFF;
        m.power = d[3] & 0xFF;
        m.pp = d[5] & 0xFF;
        m.type = type(d[0] & 0xFF);
        m.flinchPercentChance = d[15] & 0xFF;
        m.target = d[20] & 0xFF;
        int category = d[2] & 0xFF;
        m.category = category < Gen5Constants.moveCategoryIndices.length ? Gen5Constants.moveCategoryIndices[category] : MoveCategory.STATUS;
        m.priority = d[6];
        int crit = d[14] & 0xFF;
        if (crit == 6) m.criticalChance = CriticalChance.GUARANTEED;
        else if (crit > 0) m.criticalChance = CriticalChance.INCREASED;
        int status = word(d, 8);
        int flags = word(d, 32) | word(d, 34) << 16;
        m.makesContact = (flags & 0x001) != 0;
        m.isChargeMove = (flags & 0x002) != 0;
        m.isRechargeMove = (flags & 0x004) != 0;
        m.isPunchMove = (flags & 0x080) != 0;
        m.isSoundMove = (flags & 0x100) != 0;
        m.isTrapMove = m.effectIndex == Gen5Constants.trappingEffect || status == 8;
        int quality = d[1];
        if (quality == Gen5Constants.damageAbsorbQuality) m.absorbPercent = d[18];
        else m.recoilPercent = -d[18];
        // hits per use: byte 7 holds the range (min | max << 4)
        int hits = d[7] & 0xFF;
        if (hits == 0x52) m.hitCount = 19 / 6.0;
        else if (hits == 0x22) m.hitCount = 2;
        else if (hits == 0x33) m.hitCount = 2.71; // (as UPR's Triple Kick: the first hit lands)
        switch (quality) {
            case Gen5Constants.noDamageStatChangeQuality:
            case Gen5Constants.noDamageStatusAndStatChangeQuality:
                m.statChangeMoveType = m.target == 6 || m.target == 7 ? StatChangeMoveType.NO_DAMAGE_USER : StatChangeMoveType.NO_DAMAGE_TARGET;
                break;
            case Gen5Constants.damageTargetDebuffQuality:
                m.statChangeMoveType = StatChangeMoveType.DAMAGE_TARGET;
                break;
            case Gen5Constants.damageUserBuffQuality:
                m.statChangeMoveType = StatChangeMoveType.DAMAGE_USER;
                break;
            default:
                m.statChangeMoveType = StatChangeMoveType.NONE_OR_UNKNOWN;
        }
        StatChangeType[] statTypes = StatChangeType.values();
        for (int s = 0; s < 3; s++) {
            int t = d[21 + s] & 0xFF;
            m.statChanges[s].type = t < statTypes.length ? statTypes[t] : StatChangeType.NONE;
            m.statChanges[s].stages = d[24 + s];
            m.statChanges[s].percentChance = d[27 + s];
        }
        if (status < 7) {
            m.statusType = StatusType.values()[status];
            if (m.statusType == StatusType.POISON && (i == Moves.toxic || i == Moves.poisonFang || i == MALIGNANT_CHAIN)) {
                m.statusType = StatusType.TOXIC_POISON;
            }
            m.statusPercentChance = d[10] & 0xFF;
            if (i == Moves.chatter) m.statusPercentChance = 1.0;
            if (quality == Gen5Constants.noDamageStatusQuality || quality == Gen5Constants.noDamageStatusAndStatChangeQuality) {
                m.statusMoveType = StatusMoveType.NO_DAMAGE;
            } else if (quality == Gen5Constants.damageStatusQuality) {
                m.statusMoveType = StatusMoveType.DAMAGE;
            }
        }
    }

    /** Writes back what UPR's randomizers change in the move array {@link #moves()} (type, category, power, accuracy, PP). */
    void saveMoves() {
        if (moves == null) return;
        NARCArchive narc = h.narc(MOVE_DATA);
        boolean changed = false;
        for (int i = 1; i < moves.length; i++) {
            Move m = moves[i];
            byte[] d = narc.files.get(i);
            if (!present[i] || m == null) continue;
            int hit = (int) Math.round(m.hitratio);
            hit = hit < 0 ? 0 : hit > 101 ? 100 : hit;
            if (type(d[0] & 0xFF) != m.type) {
                d[0] = (byte) typeByte(m.type);
                changed = true;
            }
            changed |= put(d, 2, Gen5Constants.moveCategoryToByte(m.category), Gen5Constants.moveCategoryToByte(category(d[2])));
            changed |= put(d, 3, m.power, d[3] & 0xFF);
            changed |= put(d, 4, hit, d[4] & 0xFF);
            changed |= put(d, 5, m.pp, d[5] & 0xFF);
        }
        if (changed) h.dirty(MOVE_DATA);
    }

    private static boolean put(byte[] d, int at, int value, int old) {
        if (value == old) return false;
        d[at] = (byte) value;
        return true;
    }

    private static MoveCategory category(int b) {
        b &= 0xFF;
        return b < Gen5Constants.moveCategoryIndices.length ? Gen5Constants.moveCategoryIndices[b] : MoveCategory.STATUS;
    }

    /** Byte 17 is Fairy in this hack. */
    private static Type type(int b) {
        if (b == 17) return Type.FAIRY;
        Type t = b < Gen5Constants.typeTable.length ? Gen5Constants.typeTable[b] : null;
        return t == null ? Type.NORMAL : t;
    }

    private static int typeByte(Type t) {
        return t == Type.FAIRY ? 17 : Gen5Constants.typeToByte(t) & 0xFF;
    }

    // ---- learnsets and egg moves ----

    Map<Integer, List<MoveLearnt>> getMovesLearnt() {
        Map<Integer, List<MoveLearnt>> sets = new TreeMap<>();
        NARCArchive narc = h.narc(LEARNSETS);
        for (Pokemon p : h.getPokemonInclFormes()) {
            if (p == null) continue;
            List<MoveLearnt> learnt = new ArrayList<>();
            int index = h.personal(p);
            if (index >= 0 && index < narc.files.size()) {
                byte[] d = narc.files.get(index);
                for (int at = 0; at + 3 < d.length && (word(d, at) != 0xFFFF || word(d, at + 2) != 0xFFFF); at += 4) {
                    MoveLearnt ml = new MoveLearnt();
                    ml.move = word(d, at);
                    ml.level = word(d, at + 2);
                    learnt.add(ml);
                }
            }
            sets.put(p.number, learnt);
        }
        return sets;
    }

    void setMovesLearnt(Map<Integer, List<MoveLearnt>> sets) {
        NARCArchive narc = h.narc(LEARNSETS);
        for (Pokemon p : h.getPokemonInclFormes()) {
            List<MoveLearnt> learnt = p == null ? null : sets.get(p.number);
            int index = p == null ? -1 : h.personal(p);
            if (learnt == null || index < 0 || index >= narc.files.size()) continue;
            byte[] d = new byte[learnt.size() * 4 + 4];
            int at = 0;
            for (MoveLearnt ml : learnt) {
                putWord(d, at, ml.move);
                putWord(d, at + 2, ml.level);
                at += 4;
            }
            putWord(d, at, 0xFFFF);
            putWord(d, at + 2, 0xFFFF);
            narc.files.set(index, d);
        }
        h.dirty(LEARNSETS);
    }

    /** Egg moves of the base species (a file per species number of the ROM: a count, then the moves). */
    Map<Integer, List<Integer>> getEggMoves() {
        Map<Integer, List<Integer>> eggs = new TreeMap<>();
        NARCArchive narc = h.narc(EGG_MOVES);
        for (Pokemon p : h.getPokemon()) {
            if (p == null) continue;
            List<Integer> list = new ArrayList<>();
            int raw = h.raw(p);
            if (raw > 0 && raw < narc.files.size()) {
                byte[] d = narc.files.get(raw);
                int n = d.length < 2 ? 0 : Math.min(word(d, 0), (d.length - 2) / 2);
                for (int i = 0; i < n; i++) list.add(word(d, 2 + i * 2));
            }
            eggs.put(p.number, list);
        }
        return eggs;
    }

    void setEggMoves(Map<Integer, List<Integer>> eggs) {
        NARCArchive narc = h.narc(EGG_MOVES);
        for (Pokemon p : h.getPokemon()) {
            List<Integer> list = p == null ? null : eggs.get(p.number);
            int raw = p == null ? -1 : h.raw(p);
            if (list == null || raw <= 0 || raw >= narc.files.size()) continue;
            byte[] d = new byte[2 + list.size() * 2];
            putWord(d, 0, list.size());
            for (int i = 0; i < list.size(); i++) putWord(d, 2 + i * 2, list.get(i));
            narc.files.set(raw, d);
        }
        h.dirty(EGG_MOVES);
    }

    // ---- TMs and HMs ----

    /** Is the TM/HM table in the main program where UPR looks (the first match of its prefix) and does it hold moves? */
    boolean tmsValid() {
        return tmTable() > 0;
    }

    private int tmTable() {
        if (tmTable == -2) {
            tmTable = -1;
            byte[] arm9 = h.program();
            int at = find(arm9, TM_TABLE_PREFIX, 0);
            if (at > 0) {
                at += TM_TABLE_PREFIX.length;
                boolean ok = at + (TM_COUNT + HM_COUNT) * 2 <= arm9.length;
                for (int i = 0; ok && i < TM_COUNT + HM_COUNT; i++) ok = present(word(arm9, at + i * 2));
                if (ok) tmTable = at;
            }
        }
        return tmTable;
    }

    /** The table's slot of TM number `i` (0-based): TM93…95 sit after the six HMs. */
    private static int tmSlot(int i) {
        return i < TM_BLOCK_ONE ? i : i + HM_COUNT;
    }

    /** The 95 TMs' moves (null when the table can't be found). */
    List<Integer> getTMMoves() {
        int at = tmTable();
        if (at < 0) return null;
        byte[] arm9 = h.program();
        List<Integer> tms = new ArrayList<>(TM_COUNT);
        for (int i = 0; i < TM_COUNT; i++) tms.add(word(arm9, at + tmSlot(i) * 2));
        return tms;
    }

    List<Integer> getHMMoves() {
        int at = tmTable();
        if (at < 0) return null;
        byte[] arm9 = h.program();
        List<Integer> hms = new ArrayList<>(HM_COUNT);
        for (int i = 0; i < HM_COUNT; i++) hms.add(word(arm9, at + (TM_BLOCK_ONE + i) * 2));
        return hms;
    }

    /** Sets the TMs' moves, the TM items' descriptions and the colours of their discs (by the new moves' types). */
    void setTMMoves(List<Integer> list) {
        int at = tmTable();
        if (at < 0 || list.size() != TM_COUNT) return;
        byte[] arm9 = h.program();
        Map<Integer, Integer> palettes = typePalette(arm9);
        for (int i = 0; i < TM_COUNT; i++) putWord(arm9, at + tmSlot(i) * 2, list.get(i));
        h.programChanged();

        List<String> items = new ArrayList<>(h.text(ITEM_DESCRIPTIONS));
        List<String> descriptions = h.text(MOVE_DESCRIPTIONS);
        for (int i = 0; i < TM_COUNT; i++) {
            int item = tmItem(i), move = list.get(i);
            if (item < items.size() && move < descriptions.size()) items.set(item, descriptions.get(move));
        }
        h.text(ITEM_DESCRIPTIONS, items);

        int pal = find(arm9, ITEM_PALETTE_PREFIX, 0);
        if (pal > 0) {
            Integer normal = palettes.get(typeByte(Type.NORMAL));
            for (int i = 0; i < TM_COUNT; i++) {
                Move m = moves()[list.get(i)];
                Integer colour = palettes.get(typeByte(m.type));
                if (colour == null) colour = normal;
                if (colour != null) putWord(arm9, pal + tmItem(i) * 4 + 2, colour);
            }
        }
    }

    private static int tmItem(int i) {
        return i < TM_BLOCK_ONE ? FIRST_TM_ITEM + i : TM_BLOCK_TWO_ITEM + i - TM_BLOCK_ONE;
    }

    /**
     * Disc colour of each type's TMs: read from the ROM's TM and HM items before the first change (types as they are in
     * the move file; a type no TM has – Fairy here – takes Psychic's).
     */
    private Map<Integer, Integer> typePalette(byte[] arm9) {
        if (typePalette != null) return typePalette;
        Map<Integer, Integer> map = new HashMap<>();
        int pal = find(arm9, ITEM_PALETTE_PREFIX, 0), at = tmTable();
        if (pal > 0) {
            NARCArchive data = h.narc(MOVE_DATA);
            for (int k = 0; k < TM_COUNT + HM_COUNT; k++) {
                // table slots: TM1-92, HM1-6 (items follow the TMs'), then TM93-95
                int move = word(arm9, at + k * 2);
                int item = k < TM_BLOCK_ONE + HM_COUNT ? FIRST_TM_ITEM + k : TM_BLOCK_TWO_ITEM + k - TM_BLOCK_ONE - HM_COUNT;
                if (move >= data.files.size()) continue;
                map.putIfAbsent(data.files.get(move)[0] & 0xFF, word(arm9, pal + item * 4 + 2));
            }
            Integer psychic = map.get(typeByte(Type.PSYCHIC));
            if (psychic != null) map.putIfAbsent(typeByte(Type.FAIRY), psychic);
        }
        typePalette = map;
        return map;
    }

    /** The TM/HM bits of each Pokémon (index 1…95 the TMs, 96…101 the HMs). */
    Map<Pokemon, boolean[]> getTMHMCompatibility() {
        Map<Pokemon, boolean[]> compat = new TreeMap<>();
        NARCArchive narc = h.narc(PERSONAL);
        for (Pokemon p : h.getPokemonInclFormes()) {
            byte[] d = personal(narc, p);
            if (d == null) continue;
            boolean[] flags = new boolean[TM_COUNT + HM_COUNT + 1];
            for (int bit = 0; bit < TM_COUNT + HM_COUNT; bit++) {
                flags[bit + 1] = (d[TM_FLAGS_AT + bit / 8] >> (bit % 8) & 1) != 0;
            }
            compat.put(p, flags);
        }
        return compat;
    }

    /** (The unused bits behind the 101 stay as they are.) */
    void setTMHMCompatibility(Map<Pokemon, boolean[]> compat) {
        NARCArchive narc = h.narc(PERSONAL);
        for (Map.Entry<Pokemon, boolean[]> e : compat.entrySet()) {
            byte[] d = personal(narc, e.getKey());
            if (d == null) continue;
            boolean[] flags = e.getValue();
            for (int bit = 0; bit < TM_COUNT + HM_COUNT && bit + 1 < flags.length; bit++) {
                setBit(d, TM_FLAGS_AT, bit, flags[bit + 1]);
            }
        }
        h.dirty(PERSONAL);
    }

    // ---- move tutors ----

    /** Black 2's 60 tutor moves: in the overlay at the retail offset, when the table there reads as 60 moves of the ROM. */
    boolean hasMoveTutors() {
        if (tutorsValid < 0) {
            byte[] ovl = h.overlay(TUTOR_OVERLAY);
            boolean ok = ovl != null && TUTOR_TABLE + TUTORS * TUTOR_STRIDE <= ovl.length;
            for (int i = 0; ok && i < TUTORS; i++) ok = present(word(ovl, TUTOR_TABLE + i * TUTOR_STRIDE));
            tutorsValid = ok ? 1 : 0;
        }
        return tutorsValid == 1;
    }

    List<Integer> getMoveTutorMoves() {
        List<Integer> list = new ArrayList<>();
        if (!hasMoveTutors()) return list;
        byte[] ovl = h.overlay(TUTOR_OVERLAY);
        for (int i = 0; i < TUTORS; i++) list.add(word(ovl, TUTOR_TABLE + i * TUTOR_STRIDE));
        return list;
    }

    void setMoveTutorMoves(List<Integer> list) {
        if (!hasMoveTutors() || list.size() != TUTORS) return;
        byte[] ovl = h.overlay(TUTOR_OVERLAY);
        for (int i = 0; i < TUTORS; i++) putWord(ovl, TUTOR_TABLE + i * TUTOR_STRIDE, list.get(i));
        h.overlay(TUTOR_OVERLAY, ovl);
    }

    /** Tutor bits in the order of the tutor table (index 1…60); the personal data keeps four groups in another order. */
    Map<Pokemon, boolean[]> getMoveTutorCompatibility() {
        Map<Pokemon, boolean[]> compat = new TreeMap<>();
        if (!hasMoveTutors()) return compat;
        NARCArchive narc = h.narc(PERSONAL);
        for (Pokemon p : h.getPokemonInclFormes()) {
            byte[] d = personal(narc, p);
            if (d == null) continue;
            boolean[] flags = new boolean[TUTORS + 1];
            for (int group = 0; group < 4; group++) {
                int to = groupStart(group);
                for (int bit = 0; bit < TUTOR_GROUP_SIZE[group]; bit++) {
                    flags[to + bit + 1] = (d[TUTOR_FLAGS_AT + group * 4 + bit / 8] >> (bit % 8) & 1) != 0;
                }
            }
            compat.put(p, flags);
        }
        return compat;
    }

    void setMoveTutorCompatibility(Map<Pokemon, boolean[]> compat) {
        if (!hasMoveTutors()) return;
        NARCArchive narc = h.narc(PERSONAL);
        for (Map.Entry<Pokemon, boolean[]> e : compat.entrySet()) {
            byte[] d = personal(narc, e.getKey());
            if (d == null) continue;
            boolean[] flags = e.getValue();
            for (int group = 0; group < 4; group++) {
                int from = groupStart(group);
                for (int bit = 0; bit < TUTOR_GROUP_SIZE[group]; bit++) {
                    setBit(d, TUTOR_FLAGS_AT + group * 4, bit, from + bit + 1 < flags.length && flags[from + bit + 1]);
                }
            }
        }
        h.dirty(PERSONAL);
    }

    /** Where personal-data tutor group `group` starts among the tutor table's moves. */
    private static int groupStart(int group) {
        int at = 0;
        for (int i = 0; i < TUTOR_GROUP_TABLE_ORDER[group]; i++) at += TUTOR_TABLE_GROUP_SIZE[i];
        return at;
    }

    // ---- helpers ----

    private byte[] personal(NARCArchive narc, Pokemon p) {
        if (p == null) return null;
        int index = h.personal(p);
        return index >= 0 && index < narc.files.size() ? narc.files.get(index) : null;
    }

    private static void setBit(byte[] d, int base, int bit, boolean on) {
        int mask = 1 << (bit % 8), at = base + bit / 8;
        d[at] = (byte) (on ? d[at] | mask : d[at] & ~mask);
    }

    private static int word(byte[] d, int at) {
        return (d[at] & 0xFF) | (d[at + 1] & 0xFF) << 8;
    }

    private static void putWord(byte[] d, int at, int v) {
        d[at] = (byte) v;
        d[at + 1] = (byte) (v >> 8);
    }

    private static int find(byte[] data, byte[] what, int from) {
        outer:
        for (int i = from; i + what.length <= data.length; i++) {
            for (int j = 0; j < what.length; j++) if (data[i + j] != what[j]) continue outer;
            return i;
        }
        return -1;
    }
}
