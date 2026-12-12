import com.dabomstew.pkrandom.constants.Gen5Constants;
import com.dabomstew.pkrandom.newnds.NARCArchive;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Pokédex area data of Boundless Black 2, rebuilt from the wild encounters the same way UPR does for retail Black 2
 * (Gen5RomHandler.updatePokedexAreaData). Layout, as found in the ROM:
 * <ul>
 * <li>a/1/7/6 holds one 345-byte record per Pokédex entry: byte 0 "same in every season", then 4 seasons of 86 bytes
 *     (byte 1 of a season "not obtainable", bytes 2.. one flag byte per area, bit = encounter type).</li>
 * <li>Entry n-1 belongs to species id n (1..1085). The entries after that belong to the alternate forms the Pokédex
 *     lists (a/0/9/7 file 6) that Black 2 didn't already have, in (species, form) order. Black 2's own forms (Unown,
 *     Deoxys, Basculin, Deerling…) have no entry of their own: their encounters count for the base species.</li>
 * <li>Only the first 135 wild files, the ones Black 2 has, belong to a Pokédex area (UPR's file→area table). The hack's
 *     additional wild files have no area in the original data and stay out of it, as they do in the hack itself.</li>
 * </ul>
 * Rebuilding the unmodified data this way gives back all 1247 original records, byte for byte.
 */
final class BoundlessAreas {
    private static final String WILD = "a/1/2/7", AREAS = "a/1/7/6", DEX = "a/0/9/7";
    private static final int DEX_FORMS = 6, BASE = 1085, SEASON = Gen5Constants.perSeasonEncounterDataLength;
    private static final int[] AMOUNTS = Gen5Constants.encountersOfEachType;
    /** {species, highest form} of the forms Black 2's own Pokédex lists; these never got an area entry of their own. */
    private static final int[][] BLACK2_FORMS = {
        {201, 27}, {351, 3}, {386, 3}, {412, 2}, {413, 2}, {421, 1}, {422, 1}, {423, 1}, {479, 5}, {487, 1}, {492, 1},
        {493, 16}, {550, 1}, {555, 1}, {585, 3}, {586, 3}, {641, 1}, {642, 1}, {645, 1}, {646, 2}, {647, 1}, {648, 1}, {649, 4}};

    private BoundlessAreas() {}

    private static int w(byte[] d, int o) { return (d[o] & 0xFF) | ((d[o + 1] & 0xFF) << 8); }

    private static boolean black2Form(int species, int form) {
        for (int[] f : BLACK2_FORMS) if (f[0] == species) return form <= f[1];
        return false;
    }

    /** (species << 5 | form) → entry index, for the forms with an entry of their own. */
    private static Map<Integer, Integer> formEntries(BoundlessRomHandler h, int entries) {
        byte[] list = h.narc(DEX).files.get(DEX_FORMS);
        Map<Integer, Integer> forms = new TreeMap<>();
        for (int i = 0; i + 1 < list.length; i += 2) {
            int v = w(list, i), species = v & 0x7FF, form = v >> 11;
            if (form != 0 && !black2Form(species, form)) forms.put(species << 5 | form, 0);
        }
        if (BASE + forms.size() != entries) throw new IllegalArgumentException("Unknown Boundless Black 2 Pokédex area layout");
        int next = BASE;
        for (Map.Entry<Integer, Integer> entry : forms.entrySet()) entry.setValue(next++);
        return forms;
    }

    /** Call after the wild encounters were written: rebuilds every Pokédex area record from them. */
    static void update(BoundlessRomHandler h) {
        int areaCount = Gen5Constants.getEncounterAreaCount(Gen5Constants.Type_BW2);
        int entryLength = Gen5Constants.getAreaDataEntryLength(Gen5Constants.Type_BW2), stride = areaCount + 1;
        int[] areaOf = Gen5Constants.getWildFileToAreaMap(Gen5Constants.Type_BW2);
        NARCArchive wild = h.narc(WILD), table = h.narc(AREAS);
        List<byte[]> records = table.files;
        if (wild.files.size() < areaOf.length || records.size() <= BASE) throw new IllegalArgumentException("Unknown Boundless Black 2 Pokédex area layout");
        for (byte[] r : records) if (r.length != entryLength) throw new IllegalArgumentException("Unknown Boundless Black 2 Pokédex area layout");
        Map<Integer, Integer> forms = formEntries(h, records.size());

        for (byte[] r : records) Arrays.fill(r, (byte) 0);
        for (int f = 0; f < areaOf.length; f++) {
            int area = areaOf[f];
            if (area < 0) continue; // not on the Pokédex map
            byte[] e = wild.files.get(f);
            if (e.length < SEASON) throw new IllegalArgumentException("Wild encounter file " + f + " is too short");
            boolean seasonal = e.length >= 4 * SEASON;
            for (int season = 0; season < 4; season++) {
                int start = seasonal ? season * SEASON : 0, off = start + 8;
                for (int t = 0; t < 7; t++) {
                    if ((e[start + t] & 0xFF) != 0) {
                        for (int k = 0; k < AMOUNTS[t]; k++) {
                            int v = w(e, off + k * 4), species = v & 0x7FF, form = v >> 11;
                            if (h.species(species) == null || species > BASE) throw new IllegalStateException("wild encounter with species id " + species + ", which is no Pokémon");
                            Integer entry = form == 0 ? null : forms.get(species << 5 | form);
                            records.get(entry != null ? entry : species - 1)[season * stride + 2 + area] |= 1 << t;
                        }
                    }
                    off += AMOUNTS[t] * 4;
                }
            }
        }
        for (byte[] r : records) {
            for (int season = 0; season < 4; season++) {
                boolean none = true;
                for (int a = 0; a < areaCount && none; a++) none = r[season * stride + 2 + a] == 0;
                if (none) r[season * stride + 1] = 1;
            }
            boolean seasonal = false;
            for (int a = 0; a < areaCount && !seasonal; a++) {
                for (int season = 1; season < 4; season++) {
                    if (r[season * stride + 2 + a] != r[2 + a]) { seasonal = true; break; }
                }
            }
            if (!seasonal) r[0] = 1;
        }
        h.dirty(AREAS);
    }
}
