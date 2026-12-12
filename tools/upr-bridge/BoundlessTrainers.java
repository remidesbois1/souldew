import com.dabomstew.pkrandom.RomFunctions;
import com.dabomstew.pkrandom.constants.Gen5Constants;
import com.dabomstew.pkrandom.exceptions.RandomizationException;
import com.dabomstew.pkrandom.newnds.NARCArchive;
import com.dabomstew.pkrandom.pokemon.MoveLearnt;
import com.dabomstew.pkrandom.pokemon.Pokemon;
import com.dabomstew.pkrandom.pokemon.Trainer;
import com.dabomstew.pkrandom.pokemon.TrainerPokemon;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Trainer data of Boundless Black 2 (Black 2's layout with 1,271 trainers instead of 813, species by the hack's own
 * numbers, the Driftveil tournament's 17 teams kept as in Black 2). Same contract as Gen5RomHandler.getTrainers /
 * setTrainers; trainers 1–813 keep Black 2's numbers (and so its tags), the ones after them are tagged here.
 */
final class BoundlessTrainers {
    private static final String TRAINERS = "a/0/9/1", PARTIES = "a/0/9/2", DRIFTVEIL = "a/2/5/0", TEXT_BOXES = "a/0/8/9";
    private static final int CLASSES_BANK = 383, FIELD_OVERLAY = 36;
    private static final int BLACK2_TRAINERS = Gen5Constants.normalTrainerNameLength;
    private static final int DRIFTVEIL_TRAINERS = 17;

    /** Boss trainers past Black 2's (by number). Types are shared inside one tag group, never across them. */
    private static final int[][] LEADERS = {
        {822}, {823}, {833}, {855}, {856}, {858}, {868}, {869}, {1147, 1225},
        {1086}, {1108}, {1141}, {1070}, {1059}, {1061}, {1153}, {1213},
    };
    private static final String[] LEADER_NAMES = {
        "SURGE", "VALERIE", "WATTSON", "BRYCEN", "MISTY", "NESSA", "CLEMONT", "KORRINA", "CANDICE",
        "FALKNER", "BUGSY", "WHITNEY", "MORTY", "CHUCK", "JASMINE", "PRYCE", "CLAIR",
    };
    private static final int[][] STRONG = {
        {834}, {854}, {1235, 1236}, {844}, {845}, {848, 849}, {852}, {1262}, {1261}, {1254}, {1255}, {857}, {859},
        {824, 825, 826}, {1083, 1244, 1260}, {1113, 1251}, {1180}, {837}, {1179}, {1207}, {832}, {867},
    };
    private static final String[] STRONG_NAMES = {
        "RED", "CYRUS", "LYSANDRE", "GUZMA", "PLUMERIA", "LUSAMINE", "COLRESS2", "AZ", "CYNTHIA2", "HILDA", "HILBERT",
        "DIANTHA", "LEON", "HUGH", "SILVER", "LYRA", "CALEM", "GLADION", "XEROSIC", "PROTON", "WAKE", "DAWN",
    };
    private static final int[] JOHTO_ELITE = {1237, 1238, 1239, 1242};

    private final BoundlessRomHandler h;
    private final List<Integer> originalDoubleTrainers = new ArrayList<>();

    BoundlessTrainers(BoundlessRomHandler h) {
        this.h = h;
    }

    private static int word(byte[] d, int o) {
        return (d[o] & 0xFF) | ((d[o + 1] & 0xFF) << 8);
    }

    private static void putWord(byte[] d, int o, int v) {
        d[o] = (byte) v;
        d[o + 1] = (byte) (v >> 8);
    }

    private static String name(List<String> list, int i) {
        return i >= 0 && i < list.size() ? list.get(i) : "";
    }

    private Pokemon species(int raw, String who) {
        Pokemon p = h.species(raw);
        if (p == null) throw new IllegalStateException(who + " has Pokemon #" + raw + ", which is no species of this game");
        return p;
    }

    public List<Trainer> getTrainers() {
        List<Trainer> all = new ArrayList<>();
        NARCArchive trainers = h.narc(TRAINERS);
        NARCArchive parties = h.narc(PARTIES);
        int count = trainers.files.size();
        List<String> classes = h.getTrainerClassNames();
        List<String> names = h.getTrainerNames();
        originalDoubleTrainers.clear();
        for (int i = 1; i < count; i++) {
            byte[] data = trainers.files.get(i);
            byte[] party = parties.files.get(i);
            Trainer tr = new Trainer();
            tr.poketype = data[0] & 0xFF;
            tr.trainerclass = data[1] & 0xFF;
            tr.fullDisplayName = name(classes, tr.trainerclass) + " " + name(names, i - 1);
            if (data[2] == 1) originalDoubleTrainers.add(i);
            int at = 0;
            for (int n = data[3] & 0xFF; n > 0; n--) {
                int difficulty = party[at] & 0xFF;
                int raw = word(party, at + 4);
                TrainerPokemon tp = new TrainerPokemon();
                tp.level = word(party, at + 2);
                tp.pokemon = species(raw, "Trainer #" + i);
                tp.strength = difficulty;
                tp.IVs = difficulty * 31 / 255;
                tp.abilitySlot = (party[at + 1] >>> 4) & 0xF;
                tp.forcedGenderFlag = party[at + 1] & 0xF;
                tp.forme = word(party, at + 6);
                tp.formeSuffix = suffix(tp);
                at += 8;
                if (tr.pokemonHaveItems()) {
                    tp.heldItem = word(party, at);
                    at += 2;
                }
                if (tr.pokemonHaveCustomMoves()) {
                    for (int m = 0; m < 4; m++) tp.moves[m] = word(party, at + m * 2);
                    at += 8;
                }
                tr.pokemon.add(tp);
            }
            all.add(tr);
        }

        // Black 2's tags and multi battles are by its trainer numbers, with the Driftveil teams right after #813
        List<Trainer> pwt = driftveil(classes, names, count - 1);
        List<Trainer> vanilla = new ArrayList<>(all.subList(0, Math.min(BLACK2_TRAINERS, all.size())));
        vanilla.addAll(pwt);
        Gen5Constants.tagTrainersBW2(vanilla);
        Gen5Constants.setMultiBattleStatusBW2(vanilla, true);
        tagExtra(all);
        // UPR adds team members by copying the weakest one. Leave empty script slots out, after tagging by ID.
        all.removeIf(t -> t.pokemon.isEmpty());
        all.addAll(pwt);
        // UPR indexes the spoiler's original names by this one-based position, not the trainer file ID.
        // The first 813 slots (used by the main-story and Elite Four lists) are all occupied.
        for (int i = 0; i < all.size(); i++) all.get(i).index = i + 1;
        return all;
    }

    private String suffix(TrainerPokemon tp) {
        if (tp.forme == 0) return "";
        Pokemon alt = h.getAltFormeOfPokemon(tp.pokemon, tp.forme);
        return alt != tp.pokemon && alt.formeNumber > 0 && alt.formeSuffix != null ? alt.formeSuffix : "";
    }

    /** The Driftveil tournament's 17 teams: species and held item and moves per Pokemon (16 bytes), level 25, 31 IVs. */
    private List<Trainer> driftveil(List<String> classes, List<String> names, int trainerCount) {
        List<Trainer> out = new ArrayList<>();
        NARCArchive drift = h.narc(DRIFTVEIL);
        int classBase = h.text(CLASSES_BANK).size();
        int file = 1;
        for (int t = 0; t < DRIFTVEIL_TRAINERS; t++) {
            int at = Gen5Constants.bw2DriftveilTrainerOffsets.get(t);
            Trainer tr = new Trainer();
            tr.poketype = 3;
            tr.fullDisplayName = name(classes, classBase + at) + " " + name(names, trainerCount + at);
            tr.requiresUniqueHeldItems = true;
            for (int n = t < 2 ? 3 : 6; n > 0; n--, file++) {
                byte[] d = drift.files.get(file);
                TrainerPokemon tp = new TrainerPokemon();
                tp.level = 25;
                tp.pokemon = species(word(d, 0), "Tournament trainer " + (t + 1));
                tp.IVs = 31;
                tp.heldItem = word(d, 12);
                for (int m = 0; m < 4; m++) tp.moves[m] = word(d, 2 + m * 2);
                tr.pokemon.add(tp);
            }
            out.add(tr);
        }
        return out;
    }

    private static void tagExtra(List<Trainer> all) {
        for (int i = 0; i < LEADERS.length; i++) {
            for (int n : LEADERS[i]) tag(all, n, "THEMED:" + LEADER_NAMES[i] + "-LEADER");
        }
        for (int i = 0; i < STRONG.length; i++) {
            for (int n : STRONG[i]) tag(all, n, "THEMED:" + STRONG_NAMES[i] + "-STRONG");
        }
        for (int i = 0; i < JOHTO_ELITE.length; i++) tag(all, JOHTO_ELITE[i], "ELITE" + (5 + i));
        tag(all, 1243, "CHAMPION2");
    }

    private static void tag(List<Trainer> all, int number, String tag) {
        if (number <= all.size()) all.get(number - 1).tag = tag;
    }

    public List<Integer> getMainPlaythroughTrainers() {
        return Gen5Constants.bw2MainPlaythroughTrainers;
    }

    public List<Integer> getEliteFourTrainers(boolean isChallengeMode) {
        return isChallengeMode ? Arrays.asList(772, 773, 774, 775, 776) : Arrays.asList(38, 39, 40, 41, 341);
    }

    public void setTrainers(List<Trainer> trainerData, boolean doubleBattleMode) {
        Iterator<Trainer> all = trainerData.iterator();
        NARCArchive trainers = h.narc(TRAINERS);
        NARCArchive parties = h.narc(PARTIES);
        Map<Integer, List<MoveLearnt>> movesets = h.getMovesLearnt();
        int count = trainers.files.size();
        for (int i = 1; i < count; i++) {
            byte[] data = trainers.files.get(i);
            if (data[3] == 0) continue;
            Trainer tr = all.next();
            data[0] = (byte) tr.poketype;
            int n = tr.pokemon.size();
            data[3] = (byte) n;
            if (doubleBattleMode && !tr.skipImportant() && data[2] == 0) {
                data[2] = 1;
                data[12] |= 0x80; // (so that trainers don't attack their own Pokemon)
            }
            boolean items = tr.pokemonHaveItems(), moves = tr.pokemonHaveCustomMoves();
            byte[] party = new byte[n * (8 + (items ? 2 : 0) + (moves ? 8 : 0))];
            int at = 0;
            for (TrainerPokemon tp : tr.pokemon) {
                int difficulty = tp.IVs == tp.strength * 31 / 255 ? tp.strength : Math.min(255, 1 + (tp.IVs * 255) / 31);
                party[at] = (byte) difficulty;
                party[at + 1] = (byte) ((tp.abilitySlot << 4) | (tp.forcedGenderFlag & 0xF));
                putWord(party, at + 2, tp.level);
                putWord(party, at + 4, h.raw(tp.pokemon));
                putWord(party, at + 6, tp.forme);
                at += 8;
                if (items) {
                    putWord(party, at, tp.heldItem);
                    at += 2;
                }
                if (moves) {
                    int[] set = tp.resetMoves
                        ? RomFunctions.getMovesAtLevel(h.getAltFormeOfPokemon(tp.pokemon, tp.forme).number, movesets, tp.level)
                        : tp.moves;
                    for (int m = 0; m < 4; m++) putWord(party, at + m * 2, set[m]);
                    at += 8;
                }
            }
            parties.files.set(i, party);
        }
        h.dirty(TRAINERS);
        h.dirty(PARTIES);

        if (doubleBattleMode) doubleBattles();

        NARCArchive drift = h.narc(DRIFTVEIL);
        int file = 1;
        for (int t = 0; t < DRIFTVEIL_TRAINERS; t++) {
            Iterator<TrainerPokemon> team = all.next().pokemon.iterator();
            for (int n = t < 2 ? 3 : 6; n > 0; n--, file++) {
                byte[] d = drift.files.get(file);
                TrainerPokemon tp = team.next();
                putWord(d, 0, h.raw(tp.pokemon));
                putWord(d, 12, tp.heldItem);
                int[] set = tp.resetMoves ? RomFunctions.getMovesAtLevel(tp.pokemon.number, movesets, tp.level) : tp.moves;
                for (int m = 0; m < 4; m++) putWord(d, 2 + m * 2, set[m]);
            }
        }
        h.dirty(DRIFTVEIL);
    }

    /** Double Battle Mode: the text boxes and the field overlay's and main program's checks (Black 2's, as UPR does). */
    private void doubleBattles() {
        // all prefixes first: nothing is changed in a game they aren't found in
        byte[] field = h.overlay(FIELD_OVERLAY);
        byte[] arm9 = h.program();
        int boxes = find(field, "0004000C03D10320");
        int limit = find(field, "0224E3E7012817D1");
        int pointer = find(field, "0A9906980904090C");
        int choice = find(arm9, "6088A8420AD1A088");
        if (boxes <= 0 || limit <= 0 || pointer <= 0 || choice <= 0) {
            throw new RandomizationException("Double Battle Mode not supported for this game");
        }

        NARCArchive narc = h.narc(TEXT_BOXES);
        byte[] data = narc.files.get(0);
        for (int i = 0; i + 4 <= data.length; i += 4) {
            if (!originalDoubleTrainers.contains(word(data, i))) continue;
            int box = word(data, i + 2);
            if (box == 3) putWord(data, i + 2, 0);
            else if (box == 5) putWord(data, i + 2, 2);
            else if (box == 6) putWord(data, i + 2, 0x18);
        }
        h.dirty(TEXT_BOXES);

        // trainer 1 of a pair uses the text boxes of a single trainer
        int at = boxes + 8;
        field[at - 2] = 0;
        field[at] = 2;
        field[at + 2] = 0x18;
        // no limit for doubles trainers: they spot you with a single Pokemon too
        at = limit + 8;
        putWord(field, at, 0x46C0);
        putWord(field, at + 2, 0x46C0);
        // a pointer of 0 goes to the single trainer's case
        at = pointer + 8;
        putWord(field, at + 0x10, word(field, at + 0xE));
        putWord(field, at + 0xE, word(field, at + 0xC));
        putWord(field, at + 0xC, word(field, at + 0xA));
        putWord(field, at + 0xA, 0xD0C7);
        putWord(field, at + 8, 0x2800);
        h.overlay(FIELD_OVERLAY, field);
        // only the spotting trainer's text box is checked, not every trainer's
        arm9[choice + 8 - 4] = 2;
        h.programChanged();
    }

    private static int find(byte[] data, String hex) {
        int n = hex.length() / 2;
        byte[] want = new byte[n];
        for (int i = 0; i < n; i++) want[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        outer:
        for (int i = 0; i + n <= data.length; i++) {
            for (int j = 0; j < n; j++) if (data[i + j] != want[j]) continue outer;
            return i;
        }
        return -1;
    }
}
