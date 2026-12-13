import com.dabomstew.pkrandom.MiscTweak;
import com.dabomstew.pkrandom.RomFunctions;
import com.dabomstew.pkrandom.Settings;
import com.dabomstew.pkrandom.constants.Gen5Constants;
import com.dabomstew.pkrandom.constants.Items;
import com.dabomstew.pkrandom.exceptions.RandomizerIOException;
import com.dabomstew.pkrandom.newnds.NARCArchive;
import com.dabomstew.pkrandom.pokemon.*;
import com.dabomstew.pkrandom.romhandlers.Gen5RomHandler;
import pptxt.PPTxtHandler;
import java.io.IOException;
import java.util.*;

/** IMWE uses Black 2's filesystem but not its species, move, script or program layout.
 * Keep UPR's seeded randomizer and DS writer; don't run the retail loader (it even patches ARM9 on load).
 * Format references: magickappy/boundless-black-2 and sidtharthj/boundless-black-randomiser. */
final class BoundlessRomHandler extends SoulLinkBridge.SafeGen5RomHandler {
    private static final String TEXT = "a/0/0/2", SCRIPTS = "a/0/5/6";
    private final Map<String, NARCArchive> archives = new HashMap<>();
    private final Set<String> changed = new LinkedHashSet<>();
    private byte[] arm9;
    private boolean programChanged;
    private BoundlessDex dex;
    private BoundlessEncounters encounters;
    private BoundlessTrainers trainers;
    private BoundlessMoves moveData;
    private BoundlessTweaks tweaks;

    BoundlessRomHandler(Random random) { super(random); }
    static boolean matches(String file) { return "IMWE".equals(getROMCodeFromFile(file)); }
    @Override protected boolean detectNDSRom(String code, byte version) { return "IMWE".equals(code); }
    @Override public String getROMCode() { return "IMWE"; }
    @Override public String getROMName() { return "Pokémon Boundless Black 2"; }
    @Override public boolean isRomValid() { return false; } // UPR means retail checksums

    NARCArchive narc(String path) {
        return archives.computeIfAbsent(path, key -> {
            try {
                byte[] data = readFile(key);
                if (data == null) throw new IllegalArgumentException("Missing Boundless Black 2 archive " + key);
                return new NARCArchive(data);
            } catch (IOException e) { throw new RandomizerIOException(e); }
        });
    }
    void dirty(String path) { changed.add(path); }
    void putWord(byte[] data, int offset, int value) { writeWord(data, offset, value); }
    byte[] program() { return arm9; }
    void programChanged() { programChanged = true; }
    byte[] overlay(int id) {
        try { return readOverlay(id); } catch (IOException e) { throw new RandomizerIOException(e); }
    }
    void overlay(int id, byte[] data) {
        try { writeOverlay(id, data); } catch (IOException e) { throw new RandomizerIOException(e); }
    }
    List<String> text(int bank) { return new ArrayList<>(PPTxtHandler.readTexts(narc(TEXT).files.get(bank))); }
    void text(int bank, List<String> strings) {
        List<byte[]> files = narc(TEXT).files;
        files.set(bank, PPTxtHandler.saveEntry(files.get(bank), strings));
        dirty(TEXT);
    }
    Pokemon species(int raw) { return dex.species(raw); }
    int raw(Pokemon p) { return dex.raw(p); }
    int personal(Pokemon p) { return dex.personal(p); }

    // UPR's Gen 5 data is private. Supply the tables used by its unchanged text, items and evolution routines.
    private void bind(String name, Object value) throws ReflectiveOperationException {
        SoulLinkBridge.setField(Gen5RomHandler.class, this, name, value);
    }

    @Override protected void loadedROM(String code, byte version) {
        try {
            bind("romEntry", SoulLinkBridge.method(Gen5RomHandler.class, "entryFor", String.class, byte.class)
                    .invoke(null, "IREO", (byte) 0));
            arm9 = readARM9();
            bind("arm9", arm9);
            bind("stringsNarc", narc(TEXT));
            bind("scriptNarc", narc(SCRIPTS));
            bind("shopNarc", narc("a/2/8/2"));
            bind("shopNames", Gen5Constants.bw2ShopNames);
            bind("abilityNames", text(374));
            bind("itemNames", text(64));
            bind("allowedItems", Gen5Constants.allowedItems.copy());
            bind("nonBadItems", Gen5Constants.nonBadItemsBW2.copy());
            bind("regularShopItems", Gen5Constants.regularShopItems);
            bind("opShopItems", Gen5Constants.opShopItems);
            dex = new BoundlessDex(this);
            // Gen 5's held-item picker reads this field directly, not isEffectivenessUpdated().
            bind("effectivenessUpdated", true);
            bind("pokes", dex.all.toArray(new Pokemon[0]));
            bind("pokemonListInclFormes", dex.all);
            bind("pokemonList", dex.all.subList(0, BoundlessDex.COUNT + 1));
            moveData = new BoundlessMoves(this);
            bind("moves", moveData.moves());
            encounters = new BoundlessEncounters(this);
            trainers = new BoundlessTrainers(this);
            tweaks = new BoundlessTweaks(this);
        } catch (IOException e) { throw new RandomizerIOException(e); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException("Incompatible UPR Gen 5 handler", e); }
    }

    @Override void probe() {
        fairy = true;
        // Do not probe by *calling* the retail static handler. It reads and patches scripts by retail offsets.
        if (!encounters.startersSupported() || !moveData.tmsValid()) throw new IllegalArgumentException("Unknown Boundless Black 2 layout");
        tutorsBroken = !hasMoveTutors();
        staticsBroken = !encounters.canChangeStaticPokemon();
        for (EncounterSet set : getEncounters(true)) for (Encounter e : set.encounters) {
            if (e.formeNumber != 0) dex.irregular.remove(dex.form(e.pokemon, e.formeNumber));
            if (e.pokemon.baseForme != null) dex.irregular.remove(e.pokemon);
        }
    }

    @Override protected void savingROM() {
        tweaks.extraEvolution();
        dex.save();
        encounters.updateStarterTypes();
        moveData.saveMoves();
        try {
            if (programChanged) writeARM9(arm9);
            for (String path : changed) writeFile(path, archives.get(path).getBytes());
        } catch (IOException e) { throw new RandomizerIOException(e); }
    }

    @Override public List<Pokemon> getAltFormes() { return dex.all.subList(BoundlessDex.COUNT + 1, dex.all.size()); }
    @Override public Pokemon getAltFormeOfPokemon(Pokemon p, int form) { return dex.form(p, form); }
    @Override public boolean altFormesCanHaveDifferentEvolutions() { return true; }
    @Override public List<Pokemon> getIrregularFormes() { return dex.irregular; }
    @Override public List<Pokemon> getBannedFormesForPlayerPokemon() {
        List<Pokemon> banned = super.getBannedFormesForPlayerPokemon();
        banned.addAll(dex.irregular);
        return banned;
    }
    @Override public List<Pokemon> getBannedFormesForTrainerPokemon() { return new ArrayList<>(dex.irregular); }
    // UPR adds a null gem for damaging Fairy moves, or tries to addAll a missing list of type boosters.
    // Keep its weighting for the other moves and for weaknesses. IMWE has a Pixie Plate but no Fairy Gem.
    private static final int PIXIE_PLATE = 798;
    @Override public List<Integer> getSensibleHeldItemsFor(TrainerPokemon tp, boolean consumableOnly, List<Move> moves, int[] ids) {
        int[] retail = ids;
        for (int i = 0; i < ids.length; i++) {
            Move move = moves.get(ids[i]);
            if (move == null || move.type != Type.FAIRY || move.category == MoveCategory.STATUS) continue;
            if (retail == ids) retail = ids.clone();
            retail[i] = 0;
        }
        List<Integer> items = super.getSensibleHeldItemsFor(tp, consumableOnly, moves, retail);
        if (retail == ids) return items;
        for (int i = 0; i < ids.length; i++) {
            if (retail[i] == ids[i]) continue;
            boolean physical = moves.get(ids[i]).category == MoveCategory.PHYSICAL;
            items.add(physical ? Items.liechiBerry : Items.petayaBerry);
            if (!consumableOnly) {
                items.add(PIXIE_PLATE);
                items.add(physical ? Items.choiceBand : Items.choiceSpecs);
                items.add(physical ? Items.muscleBand : Items.wiseGlasses);
            }
        }
        return items;
    }
    @Override public int highestAbilityIndex() { return dex.maxAbility(); }
    @Override public List<Integer> getUselessAbilities() {
        List<Integer> banned = super.getUselessAbilities();
        dex.excludeAbilities(banned);
        return banned;
    }
    @Override public void setTrainerNames(List<String> names) { super.setTrainerNames(names); dirty(TEXT); }
    @Override public void setTrainerClassNames(List<String> names) { super.setTrainerClassNames(names); dirty(TEXT); }
    @Override public void setFieldTMs(List<Integer> items) { super.setFieldTMs(items); dirty(SCRIPTS); }
    @Override public void setRegularFieldItems(List<Integer> items) { super.setRegularFieldItems(items); dirty(SCRIPTS); }
    @Override public void setShopPrices() {
        String path = "a/0/2/4";
        List<byte[]> items = narc(path).files;
        Gen5Constants.balancedItemPrices.forEach((id, price) -> {
            if (id > 0 && id < items.size()) writeWord(items.get(id), 0, price);
        });
        dirty(path);
    }
    @Override public int miscTweaksAvailable() { return tweaks.available; }
    @Override public void applyMiscTweak(MiscTweak tweak) {
        if (tweak == MiscTweak.BAN_LUCKY_EGG || tweak == MiscTweak.BAN_BIG_MANIAC_ITEMS) super.applyMiscTweak(tweak);
        else tweaks.apply(tweak, random);
    }
    @Override public boolean hasStaticMusicFix() { return false; }
    @Override public void makeEvolutionsEasier(Settings settings) {
        super.makeEvolutionsEasier(settings);
        programChanged();
    }
    @Override public void removeTimeBasedEvolutions() {
        // Boundless has day/night/dusk level-ups and an extra Eevee form. Adding an opposite-time
        // evolution would overflow its seven slots, or make one branch of a split unreachable.
        String[] items = getItemNames();
        for (Pokemon p : dex.all) {
            if (p == null) continue;
            for (Evolution e : p.evolutionsFrom) {
                boolean happiness = e.type == EvolutionType.HAPPINESS_DAY || e.type == EvolutionType.HAPPINESS_NIGHT;
                if (!happiness && e.type != EvolutionType.LEVEL_DAY && e.type != EvolutionType.LEVEL_NIGHT
                        && e.type != EvolutionType.LEVEL_DUSK) continue;
                if (p.evolutionsFrom.size() > 1) {
                    boolean day = e.type == EvolutionType.HAPPINESS_DAY || e.type == EvolutionType.LEVEL_DAY;
                    e.extraInfo = day ? Items.sunStone : e.type == EvolutionType.LEVEL_DUSK ? Items.duskStone : Items.moonStone;
                    e.type = EvolutionType.STONE;
                    addEvoUpdateStone(timeBasedEvolutionUpdates, e, items[e.extraInfo]);
                } else if (happiness) {
                    e.type = EvolutionType.HAPPINESS;
                    addEvoUpdateHappiness(timeBasedEvolutionUpdates, e);
                } else {
                    e.type = EvolutionType.LEVEL;
                    addEvoUpdateLevel(timeBasedEvolutionUpdates, e);
                }
            }
        }
        super.removeTimeBasedEvolutions(); // held items
    }
    @Override public List<Integer> getIllegalMoves() {
        List<Integer> banned = super.getIllegalMoves();
        for (int i = 1; i < moveData.moves().length; i++) if (!moveData.present(i)) banned.add(i);
        return banned;
    }

    @Override public void randomizeIntroPokemon() {
        // The illustration and cry must agree. Change only a matching pair of the original Minccino constants.
        byte[] art = overlay(294), sound = overlay(162);
        List<Integer> a = RomFunctions.search(art, new byte[]{90,0,0,1,0,0,0,23,0,0,0,1,0,0,0,61,2});
        List<Integer> b = RomFunctions.search(sound, new byte[]{61,2,0,0,-8,-75,28,28});
        if (a.size() != 1 || b.size() != 1) return;
        int id = raw(randomPokemon());
        writeWord(art, a.get(0) + 15, id);
        writeWord(sound, b.get(0), id);
        overlay(294, art);
        overlay(162, sound);
    }

    @Override public boolean hasTimeBasedEncounters() { return encounters.hasTimeBasedEncounters(); }
    @Override public boolean canChangeStaticPokemon() { return encounters.canChangeStaticPokemon(); }
    @Override public boolean hasMoveTutors() { return moveData.hasMoveTutors(); }
    @Override public List<Integer> getMainPlaythroughTrainers() { return trainers.getMainPlaythroughTrainers(); }
    @Override public List<Integer> getEliteFourTrainers(boolean challenge) { return trainers.getEliteFourTrainers(challenge); }
    @Override public List<Pokemon> getStarters() { return encounters.getStarters(); }
    @Override public boolean setStarters(List<Pokemon> starters) {
        if (!encounters.setStarters(starters)) throw new IllegalArgumentException("Invalid Boundless Black 2 starter assets");
        return true;
    }
    @Override public List<EncounterSet> getEncounters(boolean seasons) { return encounters.getEncounters(seasons); }
    @Override public void setEncounters(boolean seasons, List<EncounterSet> sets) {
        encounters.setEncounters(seasons, sets);
        BoundlessAreas.update(this);
    }
    @Override public List<StaticEncounter> getStaticPokemon() { return encounters.getStaticPokemon(); }
    @Override public boolean setStaticPokemon(List<StaticEncounter> list) { return encounters.setStaticPokemon(list); }
    @Override public List<IngameTrade> getIngameTrades() { return encounters.getIngameTrades(); }
    @Override public void setIngameTrades(List<IngameTrade> trades) { encounters.setIngameTrades(trades); }
    @Override public List<Trainer> getTrainers() { return trainers.getTrainers(); }
    @Override public void setTrainers(List<Trainer> list, boolean doubles) { trainers.setTrainers(list, doubles); }
    @Override public Map<Integer, List<MoveLearnt>> getMovesLearnt() { return moveData.getMovesLearnt(); }
    @Override public void setMovesLearnt(Map<Integer, List<MoveLearnt>> data) { moveData.setMovesLearnt(data); }
    @Override public Map<Integer, List<Integer>> getEggMoves() { return moveData.getEggMoves(); }
    @Override public void setEggMoves(Map<Integer, List<Integer>> data) { moveData.setEggMoves(data); }
    @Override public Map<Pokemon, boolean[]> getTMHMCompatibility() { return moveData.getTMHMCompatibility(); }
    @Override public void setTMHMCompatibility(Map<Pokemon, boolean[]> data) { moveData.setTMHMCompatibility(data); }
    @Override public Map<Pokemon, boolean[]> getMoveTutorCompatibility() { return moveData.getMoveTutorCompatibility(); }
    @Override public void setMoveTutorCompatibility(Map<Pokemon, boolean[]> data) { moveData.setMoveTutorCompatibility(data); }
    @Override public List<Integer> getTMMoves() { return moveData.getTMMoves(); }
    @Override public List<Integer> getHMMoves() { return moveData.getHMMoves(); }
    @Override public void setTMMoves(List<Integer> moves) { moveData.setTMMoves(moves); }
    @Override public List<Integer> getMoveTutorMoves() { return moveData.getMoveTutorMoves(); }
    @Override public void setMoveTutorMoves(List<Integer> moves) { moveData.setMoveTutorMoves(moves); }
}
