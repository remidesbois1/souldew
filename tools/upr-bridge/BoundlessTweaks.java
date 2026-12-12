import com.dabomstew.pkrandom.FileFunctions;
import com.dabomstew.pkrandom.MiscTweak;
import com.dabomstew.pkrandom.RomFunctions;
import com.dabomstew.pkrandom.constants.Gen5Constants;
import com.dabomstew.pkrandom.constants.Species;
import com.dabomstew.pkrandom.exceptions.RandomizationException;
import com.dabomstew.pkrandom.pokemon.Evolution;
import com.dabomstew.pkrandom.pokemon.EvolutionType;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** Black 2 options for IMWE. Match the instructions/data we actually change, not the retail IPS offsets. */
final class BoundlessTweaks {
    private static final String SCRIPTS = "a/0/5/6";
    private static final int INTRO = 854, JUNIPER = 676, FIELD = 36, MUSIC = 168, EVOLUTION = 284;
    private static final int[] TYPE_OVERLAYS = {55, 167};
    private final BoundlessRomHandler h;
    private final int delay, advance, difficulty, shoes, music, dex;
    private final List<Integer> eggGifts;
    private final int[] charts = new int[TYPE_OVERLAYS.length];
    final int available;

    BoundlessTweaks(BoundlessRomHandler h) {
        this.h = h;
        byte[] arm = h.program();
        delay = unique(arm, "A87F002800D081E00807C00F01D0");
        advance = unique(arm, "2548814202D1022028600BE0B942");
        difficulty = unique(arm, Gen5Constants.forceChallengeModeLocator);
        shoes = unique(h.overlay(FIELD), Gen5Constants.runningShoesPrefix);
        music = unique(h.overlay(MUSIC), "022800D10127641C082C");
        List<byte[]> scripts = h.narc(SCRIPTS).files;
        dex = unique(scripts.get(INTRO), "3F0023006209A9001705E1001080");
        eggGifts = matches(scripts.get(JUNIPER), "2A000080E7002A00018001001C00F50A");
        int mask = MiscTweak.BAN_LUCKY_EGG.getValue() | MiscTweak.BAN_BIG_MANIAC_ITEMS.getValue();
        if (delay >= 0 && advance - delay == 0xB8) mask |= MiscTweak.FASTEST_TEXT.getValue();
        if (difficulty >= 0) mask |= MiscTweak.FORCE_CHALLENGE_MODE.getValue();
        if (shoes >= 0) mask |= MiscTweak.RUN_WITHOUT_RUNNING_SHOES.getValue();
        if (music >= 0) mask |= MiscTweak.DISABLE_LOW_HP_MUSIC.getValue();
        if (dex >= 0) mask |= MiscTweak.NATIONAL_DEX_AT_START.getValue();
        if (eggGifts.size() == 2) mask |= MiscTweak.NO_FREE_LUCKY_EGG.getValue();
        if (retailCharts()) mask |= MiscTweak.UPDATE_TYPE_EFFECTIVENESS.getValue();
        available = mask;
    }

    private static List<Integer> matches(byte[] data, String hex) {
        byte[] pattern = new byte[hex.length() / 2];
        for (int i = 0; i < pattern.length; i++) pattern[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return RomFunctions.search(data, pattern);
    }

    static int unique(byte[] data, String hex) {
        List<Integer> hits = matches(data, hex);
        return hits.size() == 1 ? hits.get(0) : -1;
    }

    // The hack's 18-type ARM9 chart already has neutral damage. Its two 17-type tables still resist both.
    private static final int GHOST_STEEL = 7 * 17 + 8, DARK_STEEL = 16 * 17 + 8;
    private boolean retailCharts() {
        for (int i = 0; i < charts.length; i++) {
            byte[] data = h.overlay(TYPE_OVERLAYS[i]);
            int at = unique(data, "0404040404020400020404040404040404");
            if (at < 0 || at + 17 * 17 > data.length || data[at + GHOST_STEEL] != 2 || data[at + DARK_STEEL] != 2) return false;
            for (int j = at; j < at + 17 * 17; j++) {
                int value = data[j];
                if (value != 0 && value != 2 && value != 4 && value != 8) return false;
            }
            charts[i] = at;
        }
        return true;
    }

    void apply(MiscTweak tweak, Random random) {
        if ((available & tweak.getValue()) == 0) throw new RandomizationException("Unknown layout for " + tweak.getTweakName());
        if (tweak == MiscTweak.FASTEST_TEXT) {
            h.putWord(h.program(), delay + 4, 0x46C0);
            h.putWord(h.program(), delay + 6, 0x46C0);
            h.putWord(h.program(), advance + 4, 0xD1C5);
            h.programChanged();
        } else if (tweak == MiscTweak.FORCE_CHALLENGE_MODE) {
            h.putWord(h.program(), difficulty, 0x2002); // return difficulty 2
            h.putWord(h.program(), difficulty + 2, 0x4770);
            h.programChanged();
        } else if (tweak == MiscTweak.RUN_WITHOUT_RUNNING_SHOES) {
            byte[] field = h.overlay(FIELD);
            h.putWord(field, shoes, 0x46C0);
            h.overlay(FIELD, field);
        } else if (tweak == MiscTweak.DISABLE_LOW_HP_MUSIC) {
            byte[] sound = h.overlay(MUSIC);
            sound[music + 3] = (byte) 0xE0; // always skip the low-HP track
            h.overlay(MUSIC, sound);
        } else if (tweak == MiscTweak.NO_FREE_LUCKY_EGG) {
            byte[] gifts = h.narc(SCRIPTS).files.get(JUNIPER);
            int[] mulch = Gen5Constants.mulchIndices;
            int item = mulch[random.nextInt(mulch.length)];
            for (int at : eggGifts) h.putWord(gifts, at + 4, item);
            h.dirty(SCRIPTS);
        } else if (tweak == MiscTweak.NATIONAL_DEX_AT_START) {
            nationalDex();
        } else if (tweak == MiscTweak.UPDATE_TYPE_EFFECTIVENESS) {
            for (int i = 0; i < charts.length; i++) {
                byte[] data = h.overlay(TYPE_OVERLAYS[i]);
                data[charts[i] + GHOST_STEEL] = data[charts[i] + DARK_STEEL] = 4;
                h.overlay(TYPE_OVERLAYS[i], data);
            }
        }
    }

    private void nationalDex() {
        // Black 2's IPS relocates hundreds of pointers in script 854. Boundless has extra events in that file.
        // Jump out at CloseMessage + SetFlag(0x962), replay both, run EnableNationalDex and jump straight back.
        List<byte[]> files = h.narc(SCRIPTS).files;
        byte[] src = files.get(INTRO);
        int end = src.length;
        byte[] dst = Arrays.copyOf(src, end + 16);
        System.arraycopy(src, dex, dst, end, 6);
        h.putWord(dst, end + 6, 0x1C6);
        jump(dst, dex, end);
        jump(dst, end + 8, dex + 6);
        files.set(INTRO, dst);
        h.dirty(SCRIPTS);
    }

    private void jump(byte[] script, int at, int target) {
        h.putWord(script, at, 0x1E);
        FileFunctions.writeFullInt(script, at + 2, target - (at + 6));
    }

    // The extra Pokémon from Nincada is created by the evolution overlay, not by reading the target in its table.
    // UPR expands retail ARM9 for this; that space belongs to the hack. Instead load a halfword from the alignment
    // padding after this routine's pop {...,pc}. Keep the existing function call and all its other arguments intact.
    void extraEvolution() {
        for (Evolution e : h.species(Species.nincada).evolutionsFrom) {
            if (e.type != EvolutionType.LEVEL_IS_EXTRA) continue;
            int target = h.raw(e.to);
            byte[] code = h.overlay(EVOLUTION);
            int load = unique(code, "4921201C890037F68EFF201C9821");
            if (load >= 0 && target == Species.shedinja) return;
            if (load < 0) load = unique(code, "4049090C201C37F68EFF201C9821");
            if (load < 0 || load % 4 != 2 || load + 264 > code.length
                    || FileFunctions.read2ByteInt(code, load + 256) != 0xB002
                    || FileFunctions.read2ByteInt(code, load + 258) != 0xBDF8
                    || (FileFunctions.read2ByteInt(code, load) == 0x2149 && FileFunctions.read2ByteInt(code, load + 260) != 0x46C0))
                throw new RandomizationException("Unknown Boundless Black 2 extra evolution routine");
            h.putWord(code, load, 0x4940); // ldr r1, [pc, #256]
            h.putWord(code, load + 2, 0x0C09); // lsrs r1, r1, #16
            h.putWord(code, load + 4, 0x1C20); // movs r0, r4
            h.putWord(code, load + 260, target);
            h.overlay(EVOLUTION, code);
        }
    }
}
