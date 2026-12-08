package org.rsmod.api.diaries

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.game.entity.Player
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.game.type.varp.VarpType

/**
 * Achievement Diaries (Ryan 2026-11-29, P2b: Easy tiers, Ardougne first).
 *
 * Per-task progress lives in each region's cache task varps (`ardounge_achievement_diary`, sic:
 * server-only, no cs2 reads them, saved as Perm varps); [DiaryTask.bit] is the real OSRS bit
 * (Quest Helper diary helpers).
 * The client's diary tab draws from the per-tier count varbits (`ardougne_easy_count`, out of the
 * cs2 `diary_completion_info` totals) and the reward varbits; [complete] keeps both in step and
 * [recount] rebuilds them from the task bits (login), so they can't drift.
 *
 * Content calls [complete] from the task's real path (idempotent: a done task does nothing).
 * Inject it (one per injector: no static state).
 */
@Singleton
public class AchievementDiaries @Inject constructor() {
    /** Marks [task] done for [player]: the Wiki messages, the tab count, the tier flag. */
    public fun complete(player: Player, task: DiaryTask) {
        if (isDone(player, task)) return
        val region = task.region
        val counter = DiaryVars.taskVarbits[task]
        if (counter != null) {
            // Karamja's tasks are one cache varbit each; counted ones (5 bananas) step up to
            // their target and only the last step completes the task.
            VarPlayerIntMapSetter.set(player, counter, minOf(task.target, player.vars[counter] + 1))
            if (!isDone(player, task)) return
        } else {
            val varp = region.taskVarp(task.bit)
            val value = player.vars[varp] or (1 shl (task.bit % BITS))
            VarPlayerIntMapSetter.set(player, varp, value)
        }
        if (player.vars[region.started] == 0) VarPlayerIntMapSetter.set(player, region.started, 1)
        // Wiki (Kandarin Elite sharks): "Completing or updating any other task in-between these
        // steps will reset the progress for this task."
        if (task != DiaryTask.KandarinFiveSharks && player.vars[DiaryTempVarps.kandarin_sharks] != 0) {
            VarPlayerIntMapSetter.set(player, DiaryTempVarps.kandarin_sharks, 0)
        }
        // OSRS game messages (the chat lines RuneLite's diary tracking reads).
        player.mes(
            "Well done! You have completed ${task.tier.article} ${task.tier.label} task in the " +
                "${region.areaName} area. Your Achievement Diary has been updated."
        )
        recountTier(player, region, task.tier)
        if (tierComplete(player, region, task.tier)) {
            player.mes(
                "Congratulations! You have completed all of the ${task.tier.label} tasks in the " +
                    "${region.areaName} area. ${region.claimHint}"
            )
        }
    }

    /**
     * Kandarin Elite "Fish and Cook 5 Sharks in Catherby using the Cooking gauntlets": a shark
     * caught in Catherby. Progress is the temp varp kandarin_elite_sharks (not saved; Wiki: any
     * other task completed in between resets it): caught in bits 0-2, cooked in bits 3-5.
     */
    public fun kandarinSharkCaught(player: Player) {
        if (isDone(player, DiaryTask.KandarinFiveSharks)) return
        val value = player.vars[DiaryTempVarps.kandarin_sharks]
        val caught = value and 7
        if (caught >= SHARKS) return
        VarPlayerIntMapSetter.set(player, DiaryTempVarps.kandarin_sharks, (value and 7.inv()) or (caught + 1))
    }

    /** A shark cooked at the Catherby range with the cooking gauntlets worn, after five caught. */
    public fun kandarinSharkCooked(player: Player) {
        if (isDone(player, DiaryTask.KandarinFiveSharks)) return
        val value = player.vars[DiaryTempVarps.kandarin_sharks]
        if (value and 7 < SHARKS) return
        val cooked = (value shr 3 and 7) + 1
        if (cooked >= SHARKS) {
            VarPlayerIntMapSetter.set(player, DiaryTempVarps.kandarin_sharks, 0)
            complete(player, DiaryTask.KandarinFiveSharks)
            return
        }
        VarPlayerIntMapSetter.set(player, DiaryTempVarps.kandarin_sharks, (value and 7) or (cooked shl 3))
    }

    /**
     * One step of a counted varp-bit task ("Kill 5 Rock crabs"): a saved 4-bit counter in
     * `diary_counts` (one slot per [COUNTED] task); the [need]th step completes the task.
     */
    public fun progress(player: Player, task: DiaryTask, need: Int) {
        if (isDone(player, task)) return
        val count = minOf(need, readSlot(player, task) + 1)
        writeSlot(player, task, count)
        if (count >= need) complete(player, task)
    }

    /**
     * One part of a "one of each" varp-bit task ("Defeat one of each elemental"): [part] (0 until
     * [parts], at most 4) is set in the task's 4-bit `diary_counts` slot; all [parts] done
     * completes the task.
     */
    public fun progressPart(player: Player, task: DiaryTask, part: Int, parts: Int = COUNTER_BITS) {
        if (isDone(player, task)) return
        require(parts in 1..COUNTER_BITS && part in 0 until parts) { "part $part of $parts" }
        val mask = readSlot(player, task) or (1 shl part)
        writeSlot(player, task, mask)
        if (mask == (1 shl parts) - 1) complete(player, task)
    }

    /** A counted task's steps so far (tests). */
    public fun progressOf(player: Player, task: DiaryTask): Int {
        if (task !in COUNTED) return 0
        return readSlot(player, task)
    }

    /**
     * A [COUNTED] task's 4-bit slot: slot N lives in counts varp N / 8 (`diary_counts`, then
     * `diary_counts2`), bits (N % 8) * 4. Slots 0-7 are where they always were (saves load as-is).
     */
    private fun slotOf(task: DiaryTask): Pair<VarpType, Int> {
        val slot = COUNTED_SLOTS[task]
        requireNotNull(slot) { "$task has no counter slot" }
        val varp = DiaryVarps.countVarps.getOrNull(slot / SLOTS_PER_VARP)
        checkNotNull(varp) { "$task: counter slot $slot is past the counts varps" }
        return varp to (slot % SLOTS_PER_VARP) * COUNTER_BITS
    }

    private fun slotMask(task: DiaryTask): Int = if (task in WIDE) (1 shl (2 * COUNTER_BITS)) - 1 else COUNTER_MASK

    private fun readSlot(player: Player, task: DiaryTask): Int {
        val (varp, shift) = slotOf(task)
        return (player.vars[varp] ushr shift) and slotMask(task)
    }

    private fun writeSlot(player: Player, task: DiaryTask, value: Int) {
        val (varp, shift) = slotOf(task)
        val mask = slotMask(task)
        val old = player.vars[varp]
        VarPlayerIntMapSetter.set(player, varp, (old and (mask shl shift).inv()) or ((value and mask) shl shift))
    }

    /** The one done-check (tab, journal, recount, reward): a varbit task's value reached its target. */
    public fun isDone(player: Player, task: DiaryTask): Boolean {
        val counter = DiaryVars.taskVarbits[task]
        if (counter != null) return player.vars[counter] >= task.target
        return player.vars[task.region.taskVarp(task.bit)] and (1 shl (task.bit % BITS)) != 0
    }

    /** A varbit task's raw value (Karamja: the cache varbit), for tests; null for varp-bit tasks. */
    public fun taskValue(player: Player, task: DiaryTask): Int? = DiaryVars.taskVarbits[task]?.let { player.vars[it] }

    /**
     * [region]'s raw task bits (both task varps, the second shifted by 32): tests pin them. For a
     * region whose tasks are varbits (Karamja) this is SYNTHETIC: `1 shl bit` for each done task;
     * tests of those assert [taskValue] (the real varbit) too.
     */
    public fun taskBits(player: Player, region: DiaryRegion): Long {
        val varps = DiaryVars.taskVarps[region]
            ?: return DiaryTask.entries
                .filter { it.region == region && isDone(player, it) }
                .fold(0L) { acc, t -> acc or (1L shl t.bit) }
        return varps.foldIndexed(0L) { i, acc, varp ->
            acc or ((player.vars[varp].toLong() and 0xFFFFFFFFL) shl (i * BITS))
        }
    }

    public fun doneCount(player: Player, region: DiaryRegion, tier: DiaryTier): Int =
        DiaryTask.of(region, tier).count { isDone(player, it) }

    public fun tierComplete(player: Player, region: DiaryRegion, tier: DiaryTier): Boolean {
        val tasks = DiaryTask.of(region, tier)
        return tasks.isNotEmpty() && tasks.all { isDone(player, it) }
    }

    /** Whether [player] claimed [tier]'s reward from the taskmaster. */
    public fun claimed(player: Player, region: DiaryRegion, tier: DiaryTier): Boolean =
        region.tier(tier)?.let { player.vars[it.reward] != 0 } ?: false

    public fun setClaimed(player: Player, region: DiaryRegion, tier: DiaryTier) {
        val vars = region.tier(tier) ?: return
        VarPlayerIntMapSetter.set(player, vars.reward, 1)
    }

    /** Rebuilds every built tier's count / complete varbits from the task bits (login). */
    public fun recount(player: Player) {
        for (region in DiaryRegion.entries) {
            for (tier in DiaryTier.entries) recountTier(player, region, tier)
        }
    }

    private fun recountTier(player: Player, region: DiaryRegion, tier: DiaryTier) {
        val vars = region.tier(tier) ?: return
        if (DiaryTask.of(region, tier).isEmpty()) return
        val count = doneCount(player, region, tier)
        if (player.vars[vars.count] != count) VarPlayerIntMapSetter.set(player, vars.count, count)
        val done = if (tierComplete(player, region, tier)) 1 else 0
        if (player.vars[vars.complete] != done) VarPlayerIntMapSetter.set(player, vars.complete, done)
    }

    public companion object {
        /** Kandarin Elite: sharks caught, then cooked. */
        private const val SHARKS = 5

        private const val BITS = 32
        private const val COUNTER_BITS = 4
        private const val COUNTER_MASK = (1 shl COUNTER_BITS) - 1
        private const val SLOTS_PER_VARP = 32 / COUNTER_BITS

        /** How many [COUNTED] tasks the counts varps hold (tests). */
        public val COUNTER_CAPACITY: Int
            get() = DiaryVarps.countVarps.size * SLOTS_PER_VARP

        /**
         * Varp-bit tasks counted in `diary_counts`, by explicit slot (slots are saved: never move or
         * reuse one; 8 per counts varp, slot / 8 picks the varp). Explicit so branches merged in any
         * order can't shift a slot; claim new slots through world (skilling + world, 2026-12-07).
         */
        public val COUNTED_SLOTS: Map<DiaryTask, Int> =
            mapOf(
                DiaryTask.FremennikRockCrabs to 0,
                DiaryTask.FremennikSnapeGrass to 1,
                DiaryTask.KandarinFlax to 2,
                // A part mask, not a count (progressPart).
                DiaryTask.KandarinElementals to 3,
                DiaryTask.WildernessSpiderEggs to 4,
                DiaryTask.DesertClay to 5,
                DiaryTask.DesertPotatoCacti to 6,
                // Part masks of two-step tasks (Kandarin Medium: the unfinished potion / the bass
                // caught, then the finished potion / the bass cooked).
                DiaryTask.KandarinSuperAntipoison to 7,
                DiaryTask.KandarinBass to 8,
                // Western Medium: the teak chopped on Ape Atoll, then burnt there.
                DiaryTask.WesternApeTeak to 9,
                // Kandarin Hard: yew logs chopped in Seers' Village, then the longbow strung there;
                // the granite body bought from Commander Connad, then equipped.
                DiaryTask.KandarinYewLongbow to 12,
                DiaryTask.KandarinGraniteBody to 13,
                // Fremennik Hard: adamantite ores mined on Jatizso (a count, to 5).
                DiaryTask.FremennikJatizsoAddy to 14,
                // Western Hard: mahogany chopped on Ape Atoll, then burnt there (part mask).
                DiaryTask.WesternApeMahogany to 15,
                // Varrock Medium: the Stronghold emotes performed (part mask: Flap, Slap Head, Idea, Stamp).
                DiaryTask.VarrockStrongholdEmotes to 10,
                // Varrock Hard: yew logs chopped in Varrock (0), then burned atop the church (1) (part mask).
                DiaryTask.VarrockChurchYew to 11,
                // Lumbridge Hard (diary_counts3): the amulet of power crafted (0), strung (1), enchanted (2) in Lumbridge (part mask).
                DiaryTask.LumbAmuletOfPower to 16,
                // Morytania Hard: mahogany chopped on Mos Le'Harmless, then burnt there (part mask).
                DiaryTask.MorytaniaMahogany to 20,
                // Varrock Elite: mahogany planks Plank Made in the Lumber Yard, to 20 (a WIDE
                // counter: slots 17 and 18), then the rune dart tips smithed (0) and the darts
                // fletched (1) in Varrock (part mask).
                DiaryTask.VarrockPlankMake to 17,
                DiaryTask.VarrockRuneDarts to 19,
                // Wilderness Hard + Elite (diary_counts3 / diary_counts4).
                DiaryTask.WildernessThreeBosses to 21,
                DiaryTask.WildernessDarkCrab to 22,
                DiaryTask.WildernessRuneScimitar to 23,
                DiaryTask.WildernessMagicLogs to 24,
                // Wilderness Elite: Callisto (0), Venenatis (1), Vet'ion (2) killed (part mask; 25-26 are
                // Kourend Elite / Ardougne Elite on their branches).
                DiaryTask.WildernessWildyBosses to 27,
                // Ardougne Elite: the rune crossbow from scratch (part mask: crossbow string spun in
                // Witchaven, runite limbs smithed in Yanille, yew stock, strung in either; 4 parts).
                DiaryTask.ArdyRuneCrossbow to 26, // diary_counts4 (21-25: Wilderness Hard/Elite, Kourend Elite)
                // 21-24: world's Wilderness Hard + Elite branch (diary_counts3 / diary_counts4).
                // Kourend Elite: an anglerfish caught (0), then cooked in Great Kourend (1) (part mask).
                DiaryTask.KourendAnglerfish to 25,
            )

        /**
         * Counted tasks past 15: their slot and the next one hold one 8-bit count (the next slot
         * is never assigned: it's in [WIDE_HIGH_SLOTS]).
         */
        public val WIDE: Set<DiaryTask> = setOf(DiaryTask.VarrockPlankMake)

        /** The high-nibble slots of the [WIDE] counters (taken; never assign them). */
        public val WIDE_HIGH_SLOTS: Set<Int> = WIDE.map { COUNTED_SLOTS.getValue(it) + 1 }.toSet()

        /** Slots claimed on branches not merged here yet (world, Varrock Hard): never assign them. */
        public val RESERVED_SLOTS: Map<Int, String> =
            emptyMap()

        /** The counted tasks in slot order (tests; the slot itself is [COUNTED_SLOTS]). */
        public val COUNTED: List<DiaryTask> = COUNTED_SLOTS.entries.sortedBy { it.value }.map { it.key }
    }
}

public enum class DiaryTier(public val label: String, public val article: String) {
    Easy("easy", "an"),
    Medium("medium", "a"),
    Hard("hard", "a"),
    Elite("elite", "an"),
}

/** A tier's client varbits: the tab's task count, the tier-complete flag, the claimed flag. */
public class DiaryTierVars(
    public val count: VarBitType,
    public val complete: VarBitType,
    public val reward: VarBitType,
)

public enum class DiaryRegion(
    public val areaName: String,
    /** The tier-complete message's second sentence (where to claim). */
    public val claimHint: String,
    /** cs2 `diary_completion_info`'s area index (the diary tab's area_task:taskbox comsub). */
    public val areaIndex: Int,
) {
    Ardougne(
        "Ardougne",
        "Speak to Two-pints at the Flying Horse Inn in East Ardougne to claim your reward.",
        areaIndex = 1,
    ),
    Lumbridge(
        "Lumbridge & Draynor",
        "Speak to Mikasi in Lumbridge to claim your reward.",
        areaIndex = 6,
    ),
    Varrock(
        "Varrock",
        "Speak to Toby in Varrock to claim your reward.",
        areaIndex = 8,
    ),
    Falador(
        "Falador",
        "Speak to Sir Rebral in the courtyard of the White Knights' Castle to claim your reward.",
        areaIndex = 2,
    ),
    // areaIndex 10: cs2 proc diary_completion_info (2200)'s switch, case 10 -> western_easy_count.
    Western(
        "Western Provinces",
        "Speak to the Elder Gnome child in the Tree Gnome Stronghold to claim your reward.", // Authored (not Wiki).
        areaIndex = 10,
    ),
    Karamja(
        "Karamja",
        "Speak to Pirate Jackie the Fruit in Brimhaven to claim your reward.",
        areaIndex = 0,
    ),
    Kandarin(
        "Kandarin",
        "Speak to The 'Wedge' outside Camelot to claim your reward.",
        areaIndex = 4,
    ),
    Fremennik(
        "Fremennik",
        "Speak to Thorodin south of Rellekka to claim your reward.",
        areaIndex = 3,
    ),
    // areaIndex 11: cs2 proc diary_completion_info (2200)'s switch, case 11 -> kourend_easy_count.
    Kourend(
        "Kourend & Kebos",
        // Authored (not Wiki).
        "Speak to Elise in the Kourend Castle courtyard to claim your reward.",
        areaIndex = 11,
    ),
    // areaIndex 9: cs2 proc diary_completion_info (2200)'s switch, case 9 -> wilderness_easy_count
    // (tools/cache-check/cs2_dump.py <cache> 2200).
    Wilderness(
        "Wilderness",
        // Authored (not Wiki).
        "Speak to the Lesser Fanatic in Edgeville to claim your reward.",
        areaIndex = 9,
    ),
    // areaIndex 7: diary_completion_info (2200) reads morytania_easy_count in the 8th case block,
    // between Lumbridge (6) and Varrock (8) in the game's diary order.
    Morytania(
        "Morytania",
        // Authored (not Wiki).
        "Speak to Le-Sabrè near Canifis to claim your reward.",
        areaIndex = 7,
    ),
    // areaIndex 5: diary_completion_info (2200)'s switch table maps case 5 to the block reading
    // desert_easy_count.
    Desert(
        "Desert",
        // Authored (not Wiki).
        "Speak to Jarr at the Shantay Pass to claim your reward.",
        areaIndex = 5,
    );

    internal fun taskVarp(bit: Int): VarpType = DiaryVars.taskVarps.getValue(this)[bit / 32]

    public val started: VarBitType
        get() = DiaryVars.started.getValue(this)

    public fun tier(tier: DiaryTier): DiaryTierVars? = DiaryVars.tiers[this]?.get(tier)
}

/**
 * One diary task. [bit] indexes the region's task varps (0-31 the first, 32-63 the second); the
 * layout is the real OSRS one (Quest Helper diary helpers). [text] is the Wiki task line (the journal).
 */
public enum class DiaryTask(
    public val region: DiaryRegion,
    public val tier: DiaryTier,
    public val bit: Int,
    public val text: String,
    /** A varbit task's done value (Karamja's 5 bananas / seaweed); 1 otherwise. */
    public val target: Int = 1,
) {
    // Ardougne Easy (OSRS Wiki "Ardougne Diary" order; bits = real varp bits per Quest Helper ArdougneEasy).
    ArdyCromperty(DiaryRegion.Ardougne, DiaryTier.Easy, 0, "Have Wizard Cromperty teleport you to the Rune Essence mine."),
    ArdyCake(DiaryRegion.Ardougne, DiaryTier.Easy, 1, "Steal a cake from the Ardougne market stalls."),
    ArdySilk(DiaryRegion.Ardougne, DiaryTier.Easy, 2, "Sell silk to the Silk trader in Ardougne for 60 coins each."),
    ArdyAltar(DiaryRegion.Ardougne, DiaryTier.Easy, 4, "Use the altar in East Ardougne's church."),
    ArdyTrawler(DiaryRegion.Ardougne, DiaryTier.Easy, 5, "Go out fishing on the Fishing Trawler."),
    ArdyTrainingCamp(DiaryRegion.Ardougne, DiaryTier.Easy, 6, "Enter the Combat Training Camp north of W. Ardougne."),
    ArdyTindel(DiaryRegion.Ardougne, DiaryTier.Easy, 7, "Have Tindel Marchant identify a rusted sword for you."),
    ArdyLever(DiaryRegion.Ardougne, DiaryTier.Easy, 9, "Use the Ardougne lever to teleport to the Wilderness."),
    ArdyAleck(DiaryRegion.Ardougne, DiaryTier.Easy, 11, "View Aleck's Hunter Emporium in Yanille."),
    ArdyProbita(DiaryRegion.Ardougne, DiaryTier.Easy, 12, "Check what pets you have insured with Probita in Ardougne."),
    // Ardougne Medium (Wiki order; real bits 13-21, 23-25 per Quest Helper ArdougneMedium).
    ArdyUnicornPen(DiaryRegion.Ardougne, DiaryTier.Medium, 13, "Enter the Unicorn pen in Ardougne zoo using Fairy rings."),
    ArdyYanilleWall(DiaryRegion.Ardougne, DiaryTier.Medium, 14, "Grapple over Yanille's south wall."),
    ArdyStrawberries(DiaryRegion.Ardougne, DiaryTier.Medium, 15, "Harvest some strawberries from the Ardougne farming patch."),
    ArdyTeleport(DiaryRegion.Ardougne, DiaryTier.Medium, 16, "Cast the Ardougne Teleport spell."),
    ArdyBalloonCastleWars(DiaryRegion.Ardougne, DiaryTier.Medium, 17, "Travel to Castlewars by Hot Air Balloon."),
    ArdyBertSand(DiaryRegion.Ardougne, DiaryTier.Medium, 18, "Claim buckets of sand from Bert in Yanille."),
    ArdyFishingPlatform(DiaryRegion.Ardougne, DiaryTier.Medium, 19, "Catch any fish on the Fishing Platform."),
    ArdyMasterFarmer(DiaryRegion.Ardougne, DiaryTier.Medium, 20, "Pickpocket the master farmer north of Ardougne."),
    ArdyCaveNightshade(DiaryRegion.Ardougne, DiaryTier.Medium, 21, "Collect some Nightshade from the Skavid Caves."),
    ArdySwordchick(DiaryRegion.Ardougne, DiaryTier.Medium, 23, "Kill a swordchick in the Tower of Life."),
    ArdyIbanStaff(DiaryRegion.Ardougne, DiaryTier.Medium, 24, "Equip Iban's upgraded staff or upgrade an Iban staff."),
    ArdyNecromancerIsland(DiaryRegion.Ardougne, DiaryTier.Medium, 25, "Visit the Island East of the Necromancer's Tower."),
    // Ardougne Hard (Wiki order; QH ArdougneHard bits 26-31, then 32-37 in the second varp).
    ArdyTotemRecharge(DiaryRegion.Ardougne, DiaryTier.Hard, 26, "Recharge some Jewellery at the Totem in the Legends Guild."),
    ArdyMagicGuild(DiaryRegion.Ardougne, DiaryTier.Hard, 27, "Enter the Magic Guild."),
    ArdyCastleChest(DiaryRegion.Ardougne, DiaryTier.Hard, 28, "Steal from a chest in Ardougne Castle."),
    ArdyMonkeyCage(DiaryRegion.Ardougne, DiaryTier.Hard, 29, "Have a zookeeper put you in Ardougne Zoo's monkey cage."),
    ArdyWatchtowerTeleport(DiaryRegion.Ardougne, DiaryTier.Hard, 30, "Teleport to the Watchtower."),
    ArdyRedSalamander(DiaryRegion.Ardougne, DiaryTier.Hard, 31, "Catch a Red Salamander."),
    ArdyPalmTree(DiaryRegion.Ardougne, DiaryTier.Hard, 32, "Check the health of a Palm tree near tree gnome village."),
    ArdyPoisonIvy(DiaryRegion.Ardougne, DiaryTier.Hard, 33, "Pick some Poison Ivy berries from the patch south of Ardougne."),
    ArdyMithrilPlatebody(DiaryRegion.Ardougne, DiaryTier.Hard, 34, "Smith a Mithril platebody near Ardougne."),
    ArdyYanillePoh(DiaryRegion.Ardougne, DiaryTier.Hard, 35, "Enter your POH from Yanille."),
    ArdyDragonSqShield(DiaryRegion.Ardougne, DiaryTier.Hard, 36, "Smith a Dragon sq shield in West Ardougne."),
    ArdyDeathRunes(DiaryRegion.Ardougne, DiaryTier.Hard, 37, "Craft some Death runes from Essence."),
    // Ardougne Elite (Wiki order; QH ArdougneElite ARDOUNGE_ACHIEVEMENT_DIARY2 bits 6-13 = 38-45).
    ArdyTrawlerManta(DiaryRegion.Ardougne, DiaryTier.Elite, 38, "Catch a Manta ray in the Fishing Trawler and cook it in Port Khazard."),
    ArdyYanilleLock(DiaryRegion.Ardougne, DiaryTier.Elite, 39, "Picklock the door to the basement of Yanille Agility Dungeon."),
    ArdyRuneCrossbow(DiaryRegion.Ardougne, DiaryTier.Elite, 40, "Make a rune crossbow yourself from scratch within Witchaven or Yanille."),
    ArdyPickpocketHero(DiaryRegion.Ardougne, DiaryTier.Elite, 41, "Pickpocket a Hero."),
    ArdySalveImbue(DiaryRegion.Ardougne, DiaryTier.Elite, 42, "Imbue a Salve amulet at Nightmare Zone, or equip a Salve amulet that was imbued there."),
    ArdyTorstol(DiaryRegion.Ardougne, DiaryTier.Elite, 43, "Pick some Torstol from the patch north of Ardougne."),
    ArdyRooftop(DiaryRegion.Ardougne, DiaryTier.Elite, 44, "Complete a lap of Ardougne's rooftop agility course."),
    ArdyIceBarrage(DiaryRegion.Ardougne, DiaryTier.Elite, 45, "Cast Ice Barrage on another player within Castle Wars."),
    // Lumbridge & Draynor Easy (Wiki order; real bits 1-12 per Quest Helper LumbridgeEasy).
    LumbDraynorAgility(DiaryRegion.Lumbridge, DiaryTier.Easy, 1, "Complete a lap of the Draynor Village agility course."),
    LumbCaveBug(DiaryRegion.Lumbridge, DiaryTier.Easy, 2, "Slay a Cave bug beneath Lumbridge Swamp."),
    LumbSedridor(DiaryRegion.Lumbridge, DiaryTier.Easy, 3, "Have Sedridor teleport you to the Rune essence mine."),
    LumbWaterRunes(DiaryRegion.Lumbridge, DiaryTier.Easy, 4, "Craft some water runes from Essence."),
    LumbHans(DiaryRegion.Lumbridge, DiaryTier.Easy, 5, "Learn your age from Hans in Lumbridge."),
    LumbPickpocket(DiaryRegion.Lumbridge, DiaryTier.Easy, 6, "Pickpocket a man or woman in Lumbridge."),
    LumbOak(DiaryRegion.Lumbridge, DiaryTier.Easy, 7, "Chop and burn some oak logs in Lumbridge."),
    LumbZombie(DiaryRegion.Lumbridge, DiaryTier.Easy, 8, "Kill a Zombie in Draynor Sewers."),
    LumbAnchovies(DiaryRegion.Lumbridge, DiaryTier.Easy, 9, "Catch some Anchovies in Al Kharid."),
    LumbBread(DiaryRegion.Lumbridge, DiaryTier.Easy, 10, "Bake some Bread on the Lumbridge kitchen range."),
    LumbIron(DiaryRegion.Lumbridge, DiaryTier.Easy, 11, "Mine some Iron ore at the Al Kharid mine."),
    LumbHam(DiaryRegion.Lumbridge, DiaryTier.Easy, 12, "Enter the H.A.M. Hideout."),
    // Lumbridge & Draynor Medium (Wiki order and text; real bits 13-24 per Quest Helper LumbridgeMedium).
    LumbAlKharidRooftop(DiaryRegion.Lumbridge, DiaryTier.Medium, 13, "Complete a lap of the Al Kharid agility course."),
    LumbGrappleLum(DiaryRegion.Lumbridge, DiaryTier.Medium, 14, "Grapple across the River Lum."),
    LumbAvaDevice(DiaryRegion.Lumbridge, DiaryTier.Medium, 15, "Purchase an upgraded device from Ava."),
    LumbWizardsFairyRing(DiaryRegion.Lumbridge, DiaryTier.Medium, 16, "Travel to the Wizards' Tower by Fairy ring."),
    LumbTeleport(DiaryRegion.Lumbridge, DiaryTier.Medium, 17, "Cast the Teleport to Lumbridge spell."),
    LumbSalmon(DiaryRegion.Lumbridge, DiaryTier.Medium, 18, "Catch some Salmon in Lumbridge."),
    LumbCoif(DiaryRegion.Lumbridge, DiaryTier.Medium, 19, "Craft a coif in the Lumbridge cow pen."),
    LumbDraynorWillow(DiaryRegion.Lumbridge, DiaryTier.Medium, 20, "Chop some willow logs in Draynor Village."),
    LumbPickpocketMartin(DiaryRegion.Lumbridge, DiaryTier.Medium, 21, "Pickpocket Martin the Master Gardener."),
    LumbChaeldar(DiaryRegion.Lumbridge, DiaryTier.Medium, 22, "Get a slayer task from Chaeldar."),
    LumbPuroImpling(DiaryRegion.Lumbridge, DiaryTier.Medium, 23, "Catch an Essence or Eclectic impling in Puro-Puro."),
    LumbLavaRunes(DiaryRegion.Lumbridge, DiaryTier.Medium, 24, "Craft some Lava runes at the fire altar in Al Kharid."),
    // Lumbridge & Draynor Hard (Wiki order; QH LumbridgeHard bits 25-31, then 32-35 in the second varp).
    LumbBonesToPeaches(DiaryRegion.Lumbridge, DiaryTier.Hard, 25, "Cast Bones to Peaches in Al Kharid palace."),
    LumbJuttingWall(DiaryRegion.Lumbridge, DiaryTier.Hard, 26, "Squeeze past the jutting wall on your way to the cosmic altar."),
    LumbCosmicRunes(DiaryRegion.Lumbridge, DiaryTier.Hard, 27, "Craft 56 Cosmic runes simultaneously from Essence without the use of Extracts."),
    LumbWakaEdgeville(DiaryRegion.Lumbridge, DiaryTier.Hard, 28, "Travel from Lumbridge to Edgeville on a Waka Canoe."),
    LumbTearsOfGuthix(DiaryRegion.Lumbridge, DiaryTier.Hard, 29, "Collect at least 100 Tears of Guthix in one visit."),
    LumbKeldagrimTrain(DiaryRegion.Lumbridge, DiaryTier.Hard, 30, "Take the train from Dorgesh-Kaan to Keldagrim."),
    LumbBarrowsGloves(DiaryRegion.Lumbridge, DiaryTier.Hard, 31, "Purchase some Barrows gloves from the Lumbridge bank chest."),
    LumbBelladonna(DiaryRegion.Lumbridge, DiaryTier.Hard, 32, "Pick some Belladonna from the farming patch at Draynor Manor."),
    LumbMiningHelmet(DiaryRegion.Lumbridge, DiaryTier.Hard, 33, "Light your mining helmet in the Lumbridge castle basement."),
    LumbSmiteAltar(DiaryRegion.Lumbridge, DiaryTier.Hard, 34, "Recharge your prayer at Emir's Arena with Smite activated."),
    LumbAmuletOfPower(DiaryRegion.Lumbridge, DiaryTier.Hard, 35, "Craft, string and enchant an Amulet of Power in Lumbridge."),
    // Lumbridge & Draynor Elite (Wiki order; QH LumbridgeElite LUMB_DRAY_ACHIEVEMENT_DIARY2 bits 4-9 = 36-41).
    LumbRichChest(DiaryRegion.Lumbridge, DiaryTier.Elite, 36, "Steal from a Dorgesh-Kaan rich chest."),
    LumbGrapplePylon(DiaryRegion.Lumbridge, DiaryTier.Elite, 37, "Grapple across a pylon on the Dorgesh-Kaan Agility Course."),
    LumbMagicLogsMta(DiaryRegion.Lumbridge, DiaryTier.Elite, 38, "Chop some magic logs at the Mage Training Arena."),
    LumbAdamantPlatebody(DiaryRegion.Lumbridge, DiaryTier.Elite, 39, "Smith an Adamant platebody down Draynor sewer."),
    LumbWaterRunes140(DiaryRegion.Lumbridge, DiaryTier.Elite, 40, "Craft 140 or more Water runes simultaneously from Essence without the use of Extracts."),
    LumbQuestCapeEmote(DiaryRegion.Lumbridge, DiaryTier.Elite, 41, "Perform the Quest cape emote in the Wise Old Man's house."),
    // Varrock Easy (Wiki order; real bits 1-14 per Quest Helper VarrockEasy).
    VarrockThessalia(DiaryRegion.Varrock, DiaryTier.Easy, 1, "Browse Thessalia's store."),
    VarrockAubury(DiaryRegion.Varrock, DiaryTier.Easy, 2, "Have Aubury teleport you to the Essence mine."),
    VarrockIron(DiaryRegion.Varrock, DiaryTier.Easy, 3, "Mine some Iron in the south-east mining patch near Varrock."),
    VarrockPlank(DiaryRegion.Varrock, DiaryTier.Easy, 4, "Make a normal plank at the Sawmill."),
    VarrockStronghold(DiaryRegion.Varrock, DiaryTier.Easy, 5, "Enter the second level of the Stronghold of Security."),
    VarrockFence(DiaryRegion.Varrock, DiaryTier.Easy, 6, "Jump over the fence south of Varrock."),
    VarrockDyingTree(DiaryRegion.Varrock, DiaryTier.Easy, 7, "Chop down a dying tree in the Lumber Yard."),
    VarrockNewspaper(DiaryRegion.Varrock, DiaryTier.Easy, 8, "Buy a newspaper."),
    VarrockDogBone(DiaryRegion.Varrock, DiaryTier.Easy, 9, "Give a dog a bone!"),
    VarrockBowl(DiaryRegion.Varrock, DiaryTier.Easy, 10, "Spin a bowl on the pottery wheel and fire it in the oven in Barbarian Village."),
    VarrockKudos(DiaryRegion.Varrock, DiaryTier.Easy, 11, "Speak to Haig Halen after obtaining at least 50 Kudos."),
    VarrockEarthRunes(DiaryRegion.Varrock, DiaryTier.Easy, 12, "Craft some Earth runes from Essence."),
    VarrockTrout(DiaryRegion.Varrock, DiaryTier.Easy, 13, "Catch some trout in the River Lum at Barbarian Village."),
    VarrockTeaStall(DiaryRegion.Varrock, DiaryTier.Easy, 14, "Steal from the Tea stall in Varrock."),
    // Varrock Medium (Wiki order; real bits 15-16, 18-28 per Quest Helper VarrockMedium).
    VarrockApothecary(DiaryRegion.Varrock, DiaryTier.Medium, 15, "Have the Apothecary in Varrock make you a strength potion."),
    VarrockChampionsGuild(DiaryRegion.Varrock, DiaryTier.Medium, 16, "Enter the Champions' Guild."),
    VarrockKittenColour(DiaryRegion.Varrock, DiaryTier.Medium, 18, "Select a colour for your kitten."),
    VarrockSpiritTree(DiaryRegion.Varrock, DiaryTier.Medium, 19, "Use the spirit tree north of Varrock."),
    VarrockStrongholdEmotes(DiaryRegion.Varrock, DiaryTier.Medium, 20, "Perform the 4 emotes from the Stronghold of Security."),
    VarrockTolna(DiaryRegion.Varrock, DiaryTier.Medium, 21, "Enter the Tolna dungeon after completing A Soul's Bane."),
    VarrockDigsitePendant(DiaryRegion.Varrock, DiaryTier.Medium, 22, "Teleport to the digsite using a Digsite pendant."),
    VarrockTeleportSpell(DiaryRegion.Varrock, DiaryTier.Medium, 23, "Cast the teleport to Varrock spell."),
    VarrockVannaka(DiaryRegion.Varrock, DiaryTier.Medium, 24, "Get a Slayer task from Vannaka."),
    VarrockMahoganyPlanks(DiaryRegion.Varrock, DiaryTier.Medium, 25, "Make 20 Mahogany Planks in one go."),
    VarrockWhiteTreeFruit(DiaryRegion.Varrock, DiaryTier.Medium, 26, "Pick a White tree fruit."),
    VarrockBalloon(DiaryRegion.Varrock, DiaryTier.Medium, 27, "Use the balloon to travel from Varrock."),
    VarrockAgility(DiaryRegion.Varrock, DiaryTier.Medium, 28, "Complete a lap of the Varrock Agility course."),
    // Varrock Hard (Wiki order; real bits 29-38 per Quest Helper VarrockHard: 32+ in the second varp).
    VarrockSpottierCape(DiaryRegion.Varrock, DiaryTier.Hard, 29, "Trade furs with the Fancy Dress Seller for a spottier cape and equip it."),
    VarrockOrlandoKudos(DiaryRegion.Varrock, DiaryTier.Hard, 30, "Speak to Orlando Smith when you have achieved 153 Kudos."),
    VarrockWakaEdgeville(DiaryRegion.Varrock, DiaryTier.Hard, 31, "Make a Waka Canoe near Edgeville."),
    VarrockPaddewwa(DiaryRegion.Varrock, DiaryTier.Hard, 32, "Teleport to Paddewwa."),
    VarrockSkullSceptre(DiaryRegion.Varrock, DiaryTier.Hard, 33, "Teleport to Barbarian Village with a Skull sceptre."),
    VarrockChurchYew(DiaryRegion.Varrock, DiaryTier.Hard, 34, "Chop some yew logs in Varrock and burn them at the top of the Varrock church."),
    VarrockFancyStone(DiaryRegion.Varrock, DiaryTier.Hard, 35, "Have the Varrock estate agent decorate your house with Fancy Stone."),
    VarrockYewRoots(DiaryRegion.Varrock, DiaryTier.Hard, 36, "Collect at least 2 yew roots from the tree patch in Varrock Palace."),
    VarrockSmiteAltar(DiaryRegion.Varrock, DiaryTier.Hard, 37, "Pray at the altar in Varrock palace with Smite active."),
    VarrockObstaclePipe(DiaryRegion.Varrock, DiaryTier.Hard, 38, "Squeeze through the obstacle pipe in Edgeville dungeon."),
    // Varrock Elite (Wiki order; QH VarrockElite VARROCK_ACHIEVEMENT_DIARY2 bits 7-11 = 39-43).
    VarrockSuperCombat(DiaryRegion.Varrock, DiaryTier.Elite, 39, "Create a super combat potion in Varrock west bank."),
    VarrockPlankMake(DiaryRegion.Varrock, DiaryTier.Elite, 40, "Use Lunar magic to make 20 mahogany planks at the Lumberyard."),
    VarrockSummerPie(DiaryRegion.Varrock, DiaryTier.Elite, 41, "Bake a summer pie in the Cooking Guild."),
    VarrockRuneDarts(DiaryRegion.Varrock, DiaryTier.Elite, 42, "Smith and fletch ten rune darts within Varrock."),
    VarrockEarthRunes100(DiaryRegion.Varrock, DiaryTier.Elite, 43, "Craft 100 or more earth runes simultaneously from Essence without the use of Extracts."),
    // Falador Easy (Wiki order; real bits 0-10 per Quest Helper FaladorEasy).
    FaladorCrest(DiaryRegion.Falador, DiaryTier.Easy, 0, "Find out what your family crest is from Sir Renitee."),
    FaladorWall(DiaryRegion.Falador, DiaryTier.Easy, 1, "Climb over the western Falador wall."),
    FaladorSarah(DiaryRegion.Falador, DiaryTier.Easy, 2, "Browse Sarah's farm shop."),
    FaladorHaircut(DiaryRegion.Falador, DiaryTier.Easy, 3, "Get a Haircut or a Shave from the Falador Hairdresser."),
    FaladorPump(DiaryRegion.Falador, DiaryTier.Easy, 4, "Fill a bucket from the pump north of Falador west bank."),
    FaladorDuck(DiaryRegion.Falador, DiaryTier.Easy, 5, "Kill a duck in Falador Park."),
    FaladorMindTiara(DiaryRegion.Falador, DiaryTier.Easy, 6, "Make a mind tiara."),
    FaladorEntrana(DiaryRegion.Falador, DiaryTier.Easy, 7, "Take the boat to Entrana."),
    FaladorStrut(DiaryRegion.Falador, DiaryTier.Easy, 8, "Repair a broken strut in the Motherlode Mine."),
    FaladorSecurityBook(DiaryRegion.Falador, DiaryTier.Easy, 9, "Claim a security book from the Security guard at Port Sarim jail."),
    FaladorBluriteLimbs(DiaryRegion.Falador, DiaryTier.Easy, 10, "Smith some Blurite Limbs on Doric's anvil."),
    // Western Provinces Easy (Wiki order and text; real bits 1-11 per Quest Helper WesternEasy).
    WesternLongtail(DiaryRegion.Western, DiaryTier.Easy, 1, "Catch a Copper Longtail."),
    WesternPestControl(DiaryRegion.Western, DiaryTier.Easy, 2, "Complete a novice game of Pest Control."),
    WesternIron(DiaryRegion.Western, DiaryTier.Easy, 3, "Mine some Iron Ore near Piscatoris."),
    WesternGnomeAgility(DiaryRegion.Western, DiaryTier.Easy, 4, "Complete a lap of the Gnome agility course."),
    WesternGnomeball(DiaryRegion.Western, DiaryTier.Easy, 5, "Score a goal in a Gnomeball match."),
    WesternChompyHat(DiaryRegion.Western, DiaryTier.Easy, 6, "Claim any Chompy bird hat from Rantz."),
    WesternPestTeleport(DiaryRegion.Western, DiaryTier.Easy, 7, "Teleport to Pest Control using the Minigame Teleport."),
    WesternSwampToad(DiaryRegion.Western, DiaryTier.Easy, 8, "Collect a swamp toad at the Gnome Stronghold."),
    WesternBrimstail(DiaryRegion.Western, DiaryTier.Easy, 9, "Have Brimstail teleport you to the Essence Mine."),
    WesternOakShortbow(DiaryRegion.Western, DiaryTier.Easy, 10, "Fletch an Oak Shortbow in the Gnome Stronghold."),
    WesternTerrorbird(DiaryRegion.Western, DiaryTier.Easy, 11, "Kill a Terrorbird in the Terrorbird enclosure."),
    // Falador Medium (Wiki order; real bits 11-18, 20-25 per Quest Helper FaladorMedium).
    FaladorLantern(DiaryRegion.Falador, DiaryTier.Medium, 11, "Light a Bullseye lantern at the Chemist's in Rimmington."),
    FaladorTelegrabWine(DiaryRegion.Falador, DiaryTier.Medium, 12, "Telegrab some Wine of Zamorak at the Chaos Temple by the Wilderness."),
    FaladorCrystalChest(DiaryRegion.Falador, DiaryTier.Medium, 13, "Unlock the Crystal chest in Taverley."),
    FaladorScarecrow(DiaryRegion.Falador, DiaryTier.Medium, 14, "Place a Scarecrow in the Falador farm flower patch."),
    FaladorMogre(DiaryRegion.Falador, DiaryTier.Medium, 15, "Kill a Mogre at Mudskipper Point."),
    FaladorRatPits(DiaryRegion.Falador, DiaryTier.Medium, 16, "Visit the Port Sarim Rat Pits."),
    FaladorNorthWall(DiaryRegion.Falador, DiaryTier.Medium, 17, "Grapple up and then jump off the north Falador wall."),
    FaladorPickpocketGuard(DiaryRegion.Falador, DiaryTier.Medium, 18, "Pickpocket a Falador guard."),
    FaladorGuthixAltar(DiaryRegion.Falador, DiaryTier.Medium, 20, "Pray at the Altar of Guthix in Taverley whilst wearing full Initiate."),
    FaladorCraftingGuildGold(DiaryRegion.Falador, DiaryTier.Medium, 21, "Mine some Gold ore at the Crafting Guild."),
    FaladorDwarvenCrevice(DiaryRegion.Falador, DiaryTier.Medium, 22, "Squeeze through the crevice in the Dwarven mines."),
    FaladorTaverleyWillow(DiaryRegion.Falador, DiaryTier.Medium, 23, "Chop and burn some Willow logs in Taverley."),
    FaladorFruitBasket(DiaryRegion.Falador, DiaryTier.Medium, 24, "Craft a fruit basket on the Falador Farm loom."),
    FaladorTeleport(DiaryRegion.Falador, DiaryTier.Medium, 25, "Teleport to Falador."),
    // Falador Hard (Wiki order; real bits 26-36 per Quest Helper FaladorHard: 32+ in the second varp).
    FaladorMindRunes(DiaryRegion.Falador, DiaryTier.Hard, 26, "Craft 140 Mind runes simultaneously from Essence without the use of Extracts."),
    FaladorSaradominCrest(DiaryRegion.Falador, DiaryTier.Hard, 27, "Change your family crest to the Saradomin symbol."),
    FaladorGiantMole(DiaryRegion.Falador, DiaryTier.Hard, 28, "Kill the Giant Mole beneath Falador Park."),
    FaladorSkeletalWyvern(DiaryRegion.Falador, DiaryTier.Hard, 29, "Kill a Skeletal Wyvern in the Asgarnia Ice Dungeon."),
    FaladorRooftop(DiaryRegion.Falador, DiaryTier.Hard, 30, "Complete a lap of the Falador rooftop agility course."),
    FaladorMiningGuildProspector(DiaryRegion.Falador, DiaryTier.Hard, 31, "Enter the mining guild while wearing a Prospector helmet."),
    FaladorBlueDragon(DiaryRegion.Falador, DiaryTier.Hard, 32, "Kill the Blue Dragon under the Heroes' Guild."),
    FaladorWallSafe(DiaryRegion.Falador, DiaryTier.Hard, 33, "Crack a wall safe within Rogues Den."),
    FaladorProselyteAltar(DiaryRegion.Falador, DiaryTier.Hard, 34, "Recharge your prayer in the Port Sarim church while wearing full Proselyte."),
    FaladorWarriorsGuild(DiaryRegion.Falador, DiaryTier.Hard, 35, "Enter the Warriors' Guild."),
    FaladorDwarvenHelmet(DiaryRegion.Falador, DiaryTier.Hard, 36, "Equip a dwarven helmet within the dwarven mines."),
    // Falador Elite (Wiki order; QH FaladorElite FALADOR_ACHIEVEMENT_DIARY2 bits 5-10 = 37-42).
    FaladorAirRunes(DiaryRegion.Falador, DiaryTier.Elite, 37, "Craft 252 Air Runes simultaneously from Essence without the use of Extracts."),
    FaladorWhite2h(DiaryRegion.Falador, DiaryTier.Elite, 38, "Purchase a White 2h Sword from Sir Vyvin."),
    FaladorMagicRoots(DiaryRegion.Falador, DiaryTier.Elite, 39, "Find at least 3 magic roots at once when digging up your magic tree in Falador."),
    FaladorCapeEmote(DiaryRegion.Falador, DiaryTier.Elite, 40, "Perform a skillcape or quest cape emote at the top of Falador Castle."),
    FaladorStrangeFloor(DiaryRegion.Falador, DiaryTier.Elite, 41, "Jump over the strange floor in Taverley dungeon."),
    FaladorSaraBrew(DiaryRegion.Falador, DiaryTier.Elite, 42, "Mix a Saradomin brew in Falador east bank."),
    // Karamja Easy (Wiki order). Each task is its own cache varbit (atjun_easy_*, Quest Helper
    // KaramjaEasy); [bit] only orders them (synthetic taskBits).
    KaramjaBananas(DiaryRegion.Karamja, DiaryTier.Easy, 0, "Pick 5 bananas from the plantation located east of the volcano.", target = 5),
    KaramjaRopeSwing(DiaryRegion.Karamja, DiaryTier.Easy, 1, "Use the rope swing to travel to the small island north-west of Karamja, where the moss giants are."),
    KaramjaGold(DiaryRegion.Karamja, DiaryTier.Easy, 2, "Mine some gold from the rocks on the north-west peninsula of Karamja."),
    KaramjaBoatSarim(DiaryRegion.Karamja, DiaryTier.Easy, 3, "Travel to Port Sarim via the dock, east of Musa Point."),
    KaramjaBoatArdougne(DiaryRegion.Karamja, DiaryTier.Easy, 4, "Travel to Ardougne via the port near Brimhaven."),
    KaramjaCairn(DiaryRegion.Karamja, DiaryTier.Easy, 5, "Explore Cairn Island to the west of Karamja."),
    KaramjaFishing(DiaryRegion.Karamja, DiaryTier.Easy, 6, "Use the Fishing spots north of the banana plantation."),
    KaramjaSeaweed(DiaryRegion.Karamja, DiaryTier.Easy, 7, "Collect 5 seaweed from anywhere on Karamja.", target = 5),
    KaramjaTzhaar(DiaryRegion.Karamja, DiaryTier.Easy, 8, "Attempt the TzHaar Fight Pits or Fight Cave."),
    KaramjaJogre(DiaryRegion.Karamja, DiaryTier.Easy, 9, "Kill a Jogre in the Pothole dungeon."),
    // Karamja Medium (Wiki order). One cache varbit per task (atjun_med_*, Quest Helper
    // KaramjaMedium); [bit] only orders them after Easy's (synthetic taskBits).
    KaramjaArenaTicket(DiaryRegion.Karamja, DiaryTier.Medium, 10, "Claim a ticket from the Agility Arena in Brimhaven."),
    KaramjaHiddenWall(DiaryRegion.Karamja, DiaryTier.Medium, 11, "Discover hidden wall in the dungeon below the volcano."),
    KaramjaCrandor(DiaryRegion.Karamja, DiaryTier.Medium, 12, "Visit the Isle of Crandor via the dungeon below the volcano."),
    KaramjaCart(DiaryRegion.Karamja, DiaryTier.Medium, 13, "Use Vigroy and Hajedy's cart service."),
    KaramjaCleanup(DiaryRegion.Karamja, DiaryTier.Medium, 14, "Earn 100% favour in the village of Tai Bwo Wannai."),
    KaramjaSpider(DiaryRegion.Karamja, DiaryTier.Medium, 15, "Cook a spider on a stick."),
    KaramjaLadyOfTheWaves(DiaryRegion.Karamja, DiaryTier.Medium, 16, "Charter the Lady of the Waves from Cairn Isle to Port Khazard."),
    KaramjaTeak(DiaryRegion.Karamja, DiaryTier.Medium, 17, "Cut a log from a teak tree."),
    KaramjaMahogany(DiaryRegion.Karamja, DiaryTier.Medium, 18, "Cut a log from a mahogany tree."),
    KaramjaKarambwan(DiaryRegion.Karamja, DiaryTier.Medium, 19, "Catch a karambwan."),
    KaramjaMachete(DiaryRegion.Karamja, DiaryTier.Medium, 20, "Exchange gems for a machete."),
    KaramjaGlider(DiaryRegion.Karamja, DiaryTier.Medium, 21, "Use the gnome glider to travel to Karamja."),
    KaramjaFruitTree(DiaryRegion.Karamja, DiaryTier.Medium, 22, "Grow a healthy fruit tree in the patch near Brimhaven."),
    KaramjaGraahk(DiaryRegion.Karamja, DiaryTier.Medium, 23, "Trap a horned graahk."),
    KaramjaVines(DiaryRegion.Karamja, DiaryTier.Medium, 24, "Chop the vines to gain deeper access to Brimhaven Dungeon."),
    KaramjaLava(DiaryRegion.Karamja, DiaryTier.Medium, 25, "Cross the lava using the stepping stones within Brimhaven Dungeon."),
    KaramjaStairs(DiaryRegion.Karamja, DiaryTier.Medium, 26, "Climb the stairs within Brimhaven Dungeon."),
    KaramjaShipyardCharter(DiaryRegion.Karamja, DiaryTier.Medium, 27, "Charter a ship from the shipyard in the far east of Karamja."),
    KaramjaRedTopaz(DiaryRegion.Karamja, DiaryTier.Medium, 28, "Mine a red topaz from a gem rock."),
    // Karamja Hard (Wiki order). One cache varbit per task (atjun_hard_*, Quest Helper
    // KaramjaHard); [bit] only orders them after Medium's (synthetic taskBits).
    KaramjaFightPits(DiaryRegion.Karamja, DiaryTier.Hard, 29, "Become the Champion of the Fight Pits."),
    KaramjaKetZek(DiaryRegion.Karamja, DiaryTier.Hard, 30, "Kill a Ket-Zek in the Fight Caves."),
    KaramjaOomlie(DiaryRegion.Karamja, DiaryTier.Hard, 31, "Eat an oomlie wrap."),
    KaramjaNatureRunes(DiaryRegion.Karamja, DiaryTier.Hard, 32, "Craft some nature runes from Essence."),
    KaramjaCookKarambwan(DiaryRegion.Karamja, DiaryTier.Hard, 33, "Cook a karambwan thoroughly."),
    KaramjaDeathwing(DiaryRegion.Karamja, DiaryTier.Hard, 34, "Kill a deathwing in the dungeon under the Kharazi Jungle."),
    KaramjaStrongTree(DiaryRegion.Karamja, DiaryTier.Hard, 35, "Use the crossbow shortcut south of the volcano."),
    KaramjaPalmLeaves(DiaryRegion.Karamja, DiaryTier.Hard, 36, "Collect 5 palm leaves.", target = 5),
    KaramjaDuradel(DiaryRegion.Karamja, DiaryTier.Hard, 37, "Be assigned a Slayer task by the Slayer Master in Shilo Village."),
    KaramjaMetalDragon(DiaryRegion.Karamja, DiaryTier.Hard, 38, "Kill a metal dragon in Brimhaven Dungeon."),
    // Karamja Elite (Wiki order): real storage is varp atjun_tasks_4 bits 1-5 (Quest Helper
    // KaramjaElite), read through the custom varbits in DiaryVars; the bit is our order only.
    KaramjaNatureRunes56(DiaryRegion.Karamja, DiaryTier.Elite, 39, "Craft 56 Nature runes simultaneously from Essence without the use of Extracts."),
    KaramjaFireCapeMorUlRek(DiaryRegion.Karamja, DiaryTier.Elite, 40, "Equip a Fire Cape or Infernal Cape in Mor Ul Rek."),
    KaramjaPalmHealth(DiaryRegion.Karamja, DiaryTier.Elite, 41, "Check the health of a palm tree in Brimhaven."),
    KaramjaAntivenom(DiaryRegion.Karamja, DiaryTier.Elite, 42, "Create an antivenom potion whilst standing in the horse shoe mine."),
    KaramjaCalquatHealth(DiaryRegion.Karamja, DiaryTier.Elite, 43, "Check the health of your Calquat tree patch."),
    // Kandarin Easy (Wiki order; real bits 1-11 per Quest Helper KandarinEasy).
    KandarinMackerel(DiaryRegion.Kandarin, DiaryTier.Easy, 1, "Catch a Mackerel at Catherby."),
    KandarinCandle(DiaryRegion.Kandarin, DiaryTier.Easy, 2, "Buy a candle from the candle maker in Catherby."),
    KandarinFlax(DiaryRegion.Kandarin, DiaryTier.Easy, 3, "Collect 5 flax from the Seers' Village flax field."),
    KandarinOrgan(DiaryRegion.Kandarin, DiaryTier.Easy, 4, "Play the church organ in the Seers' Village church."),
    KandarinJute(DiaryRegion.Kandarin, DiaryTier.Easy, 5, "Plant jute seeds in the farming patch north of McGrubor's Wood."),
    KandarinTea(DiaryRegion.Kandarin, DiaryTier.Easy, 6, "Have Galahad make you a cup of tea."),
    KandarinElementals(DiaryRegion.Kandarin, DiaryTier.Easy, 7, "Defeat one of each elemental in the workshop."),
    KandarinPetFish(DiaryRegion.Kandarin, DiaryTier.Easy, 8, "Get a pet fish from Harry in Catherby."),
    KandarinStew(DiaryRegion.Kandarin, DiaryTier.Easy, 9, "Buy a stew from the Seers' Village pub."),
    KandarinSherlock(DiaryRegion.Kandarin, DiaryTier.Easy, 10, "Speak to Sherlock between the Sorcerer's Tower and Keep Le Faye."),
    KandarinLogShortcut(DiaryRegion.Kandarin, DiaryTier.Easy, 11, "Cross the Coal truck log shortcut."),
    // Kandarin Medium (Wiki order; real bits 12-25 per Quest Helper KandarinMedium).
    KandarinBarbarianAgility(DiaryRegion.Kandarin, DiaryTier.Medium, 12, "Complete a lap of the Barbarian agility course."),
    KandarinSuperAntipoison(DiaryRegion.Kandarin, DiaryTier.Medium, 13, "Create a Super Antipoison potion from scratch in the Seers/Catherby Area."),
    KandarinRangingGuild(DiaryRegion.Kandarin, DiaryTier.Medium, 14, "Enter the Ranging guild."),
    KandarinGrapple(DiaryRegion.Kandarin, DiaryTier.Medium, 15, "Use the grapple shortcut to get from the water obelisk to Catherby shore."),
    KandarinBass(DiaryRegion.Kandarin, DiaryTier.Medium, 16, "Catch and cook a Bass in Catherby."),
    KandarinCamelotTeleport(DiaryRegion.Kandarin, DiaryTier.Medium, 17, "Teleport to Camelot."),
    KandarinMapleShortbow(DiaryRegion.Kandarin, DiaryTier.Medium, 18, "String a Maple shortbow in Seers' Village bank."),
    KandarinLimpwurt(DiaryRegion.Kandarin, DiaryTier.Medium, 19, "Pick some Limpwurt root from the farming patch in Catherby."),
    KandarinMindHelmet(DiaryRegion.Kandarin, DiaryTier.Medium, 20, "Create a Mind helmet."),
    KandarinFireGiant(DiaryRegion.Kandarin, DiaryTier.Medium, 21, "Kill a Fire Giant inside Baxtorian Waterfall."),
    KandarinBarbarianAssault(DiaryRegion.Kandarin, DiaryTier.Medium, 22, "Complete a wave of Barbarian Assault."),
    KandarinHemensterChest(DiaryRegion.Kandarin, DiaryTier.Medium, 23, "Steal from the chest in Hemenster."),
    KandarinFairyRing(DiaryRegion.Kandarin, DiaryTier.Medium, 24, "Travel to McGrubor's Wood by Fairy Ring."),
    KandarinCoal(DiaryRegion.Kandarin, DiaryTier.Medium, 25, "Mine some coal near the coal trucks."),
    // Kandarin Hard (Wiki order; real bits 26-31 then varp 2 bits 0-4 per Quest Helper KandarinHard).
    KandarinSturgeon(DiaryRegion.Kandarin, DiaryTier.Hard, 26, "Catch a Leaping Sturgeon."),
    KandarinSeersRooftop(DiaryRegion.Kandarin, DiaryTier.Hard, 27, "Complete a lap of the Seers' Village agility course."),
    KandarinYewLongbow(DiaryRegion.Kandarin, DiaryTier.Hard, 28, "Create a Yew Longbow from scratch around Seers' Village."),
    KandarinPietyCourthouse(DiaryRegion.Kandarin, DiaryTier.Hard, 29, "Enter the Seers' Village courthouse with piety turned on."),
    KandarinWaterOrb(DiaryRegion.Kandarin, DiaryTier.Hard, 30, "Charge a Water Orb."),
    KandarinMapleBow(DiaryRegion.Kandarin, DiaryTier.Hard, 31, "Burn some Maple logs with a bow in Seers' Village."),
    KandarinShadowHound(DiaryRegion.Kandarin, DiaryTier.Hard, 32, "Kill a Shadow Hound in the Shadow dungeon."),
    KandarinMithrilDragon(DiaryRegion.Kandarin, DiaryTier.Hard, 33, "Kill a Mithril Dragon."),
    KandarinGraniteBody(DiaryRegion.Kandarin, DiaryTier.Hard, 34, "Purchase and equip a granite body from Barbarian Assault."),
    KandarinFancyStone(DiaryRegion.Kandarin, DiaryTier.Hard, 35, "Have the Seers' estate agent decorate your house with Fancy Stone."),
    KandarinAdamantSpear(DiaryRegion.Kandarin, DiaryTier.Hard, 36, "Smith an Adamant spear at Otto's Grotto."),
    // Kandarin Elite (Wiki order; real bits KANDARIN_ACHIEVEMENT_DIARY2 5-11 = 37-43, Quest Helper KandarinElite).
    KandarinBlackboard(DiaryRegion.Kandarin, DiaryTier.Elite, 37, "Read the Blackboard at Barbarian Assault after reaching level 5 in every role."),
    KandarinDwarfWeed(DiaryRegion.Kandarin, DiaryTier.Elite, 38, "Pick some Dwarf weed from the herb patch at Catherby."),
    KandarinFiveSharks(DiaryRegion.Kandarin, DiaryTier.Elite, 39, "Fish and Cook 5 Sharks in Catherby using the Cooking gauntlets."),
    KandarinStaminaMix(DiaryRegion.Kandarin, DiaryTier.Elite, 40, "Mix a Stamina Mix on top of the Seers' Village bank."),
    KandarinRuneHasta(DiaryRegion.Kandarin, DiaryTier.Elite, 41, "Smith a Rune Hasta at Otto's Grotto."),
    KandarinPyreShip(DiaryRegion.Kandarin, DiaryTier.Elite, 42, "Construct a Pyre ship from Magic Logs."),
    KandarinCatherbyTeleport(DiaryRegion.Kandarin, DiaryTier.Elite, 43, "Teleport to Catherby."),
    // Fremennik Easy (Wiki order; real bits 1-10 per Quest Helper FremennikEasy).
    FremennikTwitch(DiaryRegion.Fremennik, DiaryTier.Easy, 1, "Catch a Cerulean twitch."),
    FremennikBoots(DiaryRegion.Fremennik, DiaryTier.Easy, 2, "Change your boots at Yrsa's Shoe Store."),
    FremennikRockCrabs(DiaryRegion.Fremennik, DiaryTier.Easy, 3, "Kill 5 Rock crabs."),
    FremennikTiara(DiaryRegion.Fremennik, DiaryTier.Easy, 4, "Craft a tiara from scratch in Rellekka."),
    FremennikStonemason(DiaryRegion.Fremennik, DiaryTier.Easy, 5, "Browse the Stonemason's shop."),
    FremennikSnapeGrass(DiaryRegion.Fremennik, DiaryTier.Easy, 6, "Collect 5 Snape grass on Waterbirth Island."),
    FremennikStall(DiaryRegion.Fremennik, DiaryTier.Easy, 7, "Steal from the Keldagrim crafting or baker's stall."),
    FremennikBucket(DiaryRegion.Fremennik, DiaryTier.Easy, 8, "Fill a bucket with water at the Rellekka well."),
    FremennikTrollStronghold(DiaryRegion.Fremennik, DiaryTier.Easy, 9, "Enter the Troll Stronghold."),
    FremennikOak(DiaryRegion.Fremennik, DiaryTier.Easy, 10, "Chop and burn some oak logs in the Fremennik Province."),
    // Kourend & Kebos Easy (Wiki order and text; real bits 1-12 per Quest Helper KourendEasy).
    KourendIron(DiaryRegion.Kourend, DiaryTier.Easy, 1, "Mine some Iron at the Mount Karuulm mine."),
    KourendSandCrab(DiaryRegion.Kourend, DiaryTier.Easy, 2, "Kill a Sandcrab."),
    KourendLibraryBook(DiaryRegion.Kourend, DiaryTier.Easy, 3, "Hand in a book at the Arceuus Library."),
    KourendFruitStall(DiaryRegion.Kourend, DiaryTier.Easy, 4, "Steal from a Hosidius Food Stall."),
    KourendWarrensStore(DiaryRegion.Kourend, DiaryTier.Easy, 5, "Browse the Warrens General Store."),
    KourendLandsEnd(DiaryRegion.Kourend, DiaryTier.Easy, 6, "Take a boat to Land's End."),
    KourendCastleAltar(DiaryRegion.Kourend, DiaryTier.Easy, 7, "Pray at the Altar in Kourend Castle"),
    KourendSaltpetre(DiaryRegion.Kourend, DiaryTier.Easy, 8, "Dig up some Saltpetre."),
    KourendPoh(DiaryRegion.Kourend, DiaryTier.Easy, 9, "Enter your Player Owned House from Hosidius."),
    KourendShayzienAgility(DiaryRegion.Kourend, DiaryTier.Easy, 10, "Do a lap of either tier of the Shayzien Agility Course."),
    KourendStrengthPotion(DiaryRegion.Kourend, DiaryTier.Easy, 11, "Create a Strength potion in the Lovakengj Pub."),
    KourendTrout(DiaryRegion.Kourend, DiaryTier.Easy, 12, "Fish a Trout from the River Molch."),
    // Wilderness Easy (Wiki order; real bits 1-12 per Quest Helper WildernessEasy).
    WildernessLowAlch(DiaryRegion.Wilderness, DiaryTier.Easy, 1, "Cast Low Alchemy at the Fountain of Rune."),
    WildernessLever(DiaryRegion.Wilderness, DiaryTier.Easy, 2, "Enter the Wilderness from the Ardougne or Edgeville lever."),
    WildernessChaosAltar(DiaryRegion.Wilderness, DiaryTier.Easy, 3, "Pray at the Chaos Altar in the Western Wilderness."),
    WildernessChaosTemple(DiaryRegion.Wilderness, DiaryTier.Easy, 4, "Enter the Chaos Runecrafting temple."),
    WildernessMammoth(DiaryRegion.Wilderness, DiaryTier.Easy, 5, "Kill a Mammoth in the Wilderness."),
    WildernessEarthWarrior(DiaryRegion.Wilderness, DiaryTier.Easy, 6, "Kill an Earth Warrior in the Wilderness beneath Edgeville."),
    WildernessDemonicRuins(DiaryRegion.Wilderness, DiaryTier.Easy, 7, "Restore some prayer points at the demonic ruins."),
    WildernessKbdLair(DiaryRegion.Wilderness, DiaryTier.Easy, 8, "Enter the King Black Dragon's lair."),
    WildernessSpiderEggs(DiaryRegion.Wilderness, DiaryTier.Easy, 9, "Collect 5 Red spiders' eggs from the Wilderness."),
    WildernessIron(DiaryRegion.Wilderness, DiaryTier.Easy, 10, "Mine some Iron ore in the Wilderness."),
    WildernessAbyss(DiaryRegion.Wilderness, DiaryTier.Easy, 11, "Have the Mage of Zamorak teleport you to the Abyss."),
    WildernessTeamCape(DiaryRegion.Wilderness, DiaryTier.Easy, 12, "Equip any team cape in the Wilderness."),
    // Wilderness Medium (Wiki order; real bits 13-16, 18-24 per Quest Helper WildernessMedium).
    WildernessMithril(DiaryRegion.Wilderness, DiaryTier.Medium, 13, "Mine some Mithril ore in the wilderness."),
    WildernessEntYew(DiaryRegion.Wilderness, DiaryTier.Medium, 14, "Chop some yew logs from a fallen Ent."),
    WildernessGodWars(DiaryRegion.Wilderness, DiaryTier.Medium, 15, "Enter the Wilderness Godwars Dungeon."),
    WildernessAgility(DiaryRegion.Wilderness, DiaryTier.Medium, 16, "Complete a lap of the Wilderness Agility course."),
    WildernessGreenDragon(DiaryRegion.Wilderness, DiaryTier.Medium, 18, "Kill a Green Dragon."),
    WildernessAnkou(DiaryRegion.Wilderness, DiaryTier.Medium, 19, "Kill an Ankou in the Wilderness."),
    WildernessEarthOrb(DiaryRegion.Wilderness, DiaryTier.Medium, 20, "Charge an Earth Orb."),
    WildernessBloodveld(DiaryRegion.Wilderness, DiaryTier.Medium, 21, "Kill a Bloodveld in the Wilderness Godwars Dungeon."),
    WildernessEmblemTrader(DiaryRegion.Wilderness, DiaryTier.Medium, 22, "Talk to the Emblem Trader in Edgeville about emblems."),
    WildernessGoldHelmet(DiaryRegion.Wilderness, DiaryTier.Medium, 23, "Smith a Golden helmet in the Resource Area."),
    WildernessMuddyChest(DiaryRegion.Wilderness, DiaryTier.Medium, 24, "Open the Muddy Chest in the lava maze."),
    // Wilderness Hard (Wiki order and text; real bits 25-31 and 32-34 per Quest Helper WildernessHard).
    WildernessGodSpell(DiaryRegion.Wilderness, DiaryTier.Hard, 25, "Cast any of the 3 God spells against another player in the Wilderness."),
    WildernessAirOrb(DiaryRegion.Wilderness, DiaryTier.Hard, 26, "Charge an Air Orb."),
    WildernessBlackSalamander(DiaryRegion.Wilderness, DiaryTier.Hard, 27, "Catch a Black Salamander in the Wilderness."),
    WildernessAddyScimitar(DiaryRegion.Wilderness, DiaryTier.Hard, 28, "Smith an Adamant scimitar in the Resource Area."),
    WildernessLavaDragon(DiaryRegion.Wilderness, DiaryTier.Hard, 29, "Kill a Lava Dragon."),
    WildernessChaosElemental(DiaryRegion.Wilderness, DiaryTier.Hard, 30, "Kill the Chaos Elemental."),
    WildernessThreeBosses(DiaryRegion.Wilderness, DiaryTier.Hard, 31, "Kill the Crazy Arc., Chaos Fanatic & Scorpia."),
    WildernessTrollShortcut(DiaryRegion.Wilderness, DiaryTier.Hard, 32, "Take the agility shortcut from Trollheim into the Wilderness."),
    WildernessSpiritualWarrior(DiaryRegion.Wilderness, DiaryTier.Hard, 33, "Kill a Spiritual warrior in the Wilderness Godwars Dungeon."),
    WildernessLavaEel(DiaryRegion.Wilderness, DiaryTier.Hard, 34, "Fish some Raw Lava Eel in the Wilderness."),
    // Wilderness Elite (Wiki order and text; real bits 35-43 per Quest Helper WildernessElite).
    WildernessWildyBosses(DiaryRegion.Wilderness, DiaryTier.Elite, 35, "Kill Callisto, Venenatis & Vet'ion."),
    WildernessGhorrock(DiaryRegion.Wilderness, DiaryTier.Elite, 37, "Teleport to Ghorrock."),
    WildernessDarkCrab(DiaryRegion.Wilderness, DiaryTier.Elite, 39, "Fish and Cook a Dark Crab in the Resource Area."),
    WildernessRuneScimitar(DiaryRegion.Wilderness, DiaryTier.Elite, 40, "Smith a rune scimitar from scratch in the Resource Area."),
    WildernessRoguesChest(DiaryRegion.Wilderness, DiaryTier.Elite, 41, "Steal from the Rogues' chest."),
    WildernessSpiritualMage(DiaryRegion.Wilderness, DiaryTier.Elite, 42, "Slay a spiritual mage inside the wilderness Godwars Dungeon."),
    WildernessMagicLogs(DiaryRegion.Wilderness, DiaryTier.Elite, 43, "Cut and burn some magic logs in the Resource Area."),
    // Morytania Easy (Wiki order; real bits 1-11 per Quest Helper MorytaniaEasy).
    MorytaniaSnelm(DiaryRegion.Morytania, DiaryTier.Easy, 1, "Craft any Snelm from scratch in Morytania."),
    MorytaniaThinSnail(DiaryRegion.Morytania, DiaryTier.Easy, 2, "Cook a thin Snail on the Port Phasmatys range."),
    MorytaniaMazchna(DiaryRegion.Morytania, DiaryTier.Easy, 3, "Get a slayer task from the Slayer Master in Canifis."),
    MorytaniaBanshee(DiaryRegion.Morytania, DiaryTier.Easy, 4, "Kill a Banshee in the Slayer Tower."),
    MorytaniaSbott(DiaryRegion.Morytania, DiaryTier.Easy, 5, "Have Sbott in Canifis tan something for you."),
    MorytaniaSwamp(DiaryRegion.Morytania, DiaryTier.Easy, 6, "Enter Mort Myre Swamp."),
    MorytaniaGhoul(DiaryRegion.Morytania, DiaryTier.Easy, 7, "Kill a Ghoul."),
    MorytaniaScarecrow(DiaryRegion.Morytania, DiaryTier.Easy, 8, "Place a Scarecrow in the Morytania flower patch."),
    MorytaniaEctofuntus(DiaryRegion.Morytania, DiaryTier.Easy, 9, "Offer some bonemeal at the Ectofuntus."),
    MorytaniaWerewolf(DiaryRegion.Morytania, DiaryTier.Easy, 10, "Kill a werewolf in its human form using the Wolfbane Dagger."),
    MorytaniaGrotto(DiaryRegion.Morytania, DiaryTier.Easy, 11, "Restore your prayer points at the nature altar."),
    // Morytania Medium (Wiki order and text; real bits 12-22 per Quest Helper MorytaniaMedium).
    MorytaniaSwampLizard(DiaryRegion.Morytania, DiaryTier.Medium, 12, "Catch a swamp lizard."),
    MorytaniaCanifisAgility(DiaryRegion.Morytania, DiaryTier.Medium, 13, "Complete a lap of the Canifis agility course."),
    MorytaniaHollowBark(DiaryRegion.Morytania, DiaryTier.Medium, 14, "Obtain some Bark from a Hollow tree."),
    MorytaniaDragontooth(DiaryRegion.Morytania, DiaryTier.Medium, 15, "Travel to Dragontooth Isle."),
    MorytaniaTerrorDog(DiaryRegion.Morytania, DiaryTier.Medium, 16, "Kill a Terror Dog."),
    MorytaniaTroubleBrewing(DiaryRegion.Morytania, DiaryTier.Medium, 17, "Complete a game of trouble brewing."),
    MorytaniaSwampBoaty(DiaryRegion.Morytania, DiaryTier.Medium, 18, "Board the Swampy boat at the Hollows."),
    MorytaniaCannonballs(DiaryRegion.Morytania, DiaryTier.Medium, 19, "Make a batch of cannonballs at the Port Phasmatys furnace."),
    MorytaniaFeverSpider(DiaryRegion.Morytania, DiaryTier.Medium, 20, "Kill a Fever Spider on Braindeath Island."),
    MorytaniaEctophial(DiaryRegion.Morytania, DiaryTier.Medium, 21, "Use an ectophial to return to Port Phasmatys."),
    MorytaniaGuthixBalance(DiaryRegion.Morytania, DiaryTier.Medium, 22, "Mix a Guthix Balance potion while in Morytania."),
    // Morytania Hard (Wiki order and text; real bits 23-30 and 33-34 per Quest Helper MorytaniaHard).
    MorytaniaKharyrll(DiaryRegion.Morytania, DiaryTier.Hard, 23, "Enter the Kharyrll Portal in your POH."),
    MorytaniaAdvancedSpikes(DiaryRegion.Morytania, DiaryTier.Hard, 24, "Climb up the advanced spike chain within Slayer Tower."),
    MorytaniaWatermelon(DiaryRegion.Morytania, DiaryTier.Hard, 25, "Harvest some Watermelon from the Allotment patch on Harmony Island."),
    MorytaniaMahogany(DiaryRegion.Morytania, DiaryTier.Hard, 26, "Chop and burn some mahogany logs on Mos Le'Harmless."),
    MorytaniaTempleTrek(DiaryRegion.Morytania, DiaryTier.Hard, 27, "Complete a temple trek with a hard companion."),
    MorytaniaCaveHorror(DiaryRegion.Morytania, DiaryTier.Hard, 28, "Kill a Cave Horror."),
    MorytaniaBittercap(DiaryRegion.Morytania, DiaryTier.Hard, 29, "Harvest some Bittercap Mushrooms from the patch in Canifis."),
    MorytaniaPietyAltar(DiaryRegion.Morytania, DiaryTier.Hard, 30, "Pray at the Altar of Nature with Piety activated."),
    MorytaniaSalveBridge(DiaryRegion.Morytania, DiaryTier.Hard, 33, "Use the shortcut to get to the bridge over the Salve."),
    MorytaniaAbandonedMithril(DiaryRegion.Morytania, DiaryTier.Hard, 34, "Mine some Mithril ore in the Abandoned Mine."),
    // Morytania Elite (Wiki order and text; real bits 35-40 per Quest Helper MorytaniaElite).
    MorytaniaBareHandShark(DiaryRegion.Morytania, DiaryTier.Elite, 35, "Catch a shark in Burgh de Rott with your bare hands."),
    MorytaniaCremateShade(DiaryRegion.Morytania, DiaryTier.Elite, 36, "Cremate any Shade remains on a Magic or Redwood pyre."),
    MorytaniaFertilizeHerb(DiaryRegion.Morytania, DiaryTier.Elite, 37, "Fertilize the Morytania herb patch using Lunar Magic."),
    MorytaniaBlackDhideBody(DiaryRegion.Morytania, DiaryTier.Elite, 38, "Craft a Black dragonhide body in Canifis bank."),
    MorytaniaAbyssalDemon(DiaryRegion.Morytania, DiaryTier.Elite, 39, "Kill an Abyssal demon in the Slayer Tower."),
    MorytaniaBarrowsSet(DiaryRegion.Morytania, DiaryTier.Elite, 40, "Loot the Barrows chest while wearing any complete barrows set."),
    // Desert Easy (Wiki order; real bits 1-11 per Quest Helper DesertEasy).
    DesertWarbler(DiaryRegion.Desert, DiaryTier.Easy, 1, "Catch a Golden Warbler."),
    DesertClay(DiaryRegion.Desert, DiaryTier.Easy, 2, "Mine 5 clay in the north-eastern desert."),
    DesertKalphiteHive(DiaryRegion.Desert, DiaryTier.Easy, 3, "Enter the Kalphite Hive."),
    DesertRobes(DiaryRegion.Desert, DiaryTier.Easy, 4, "Enter the Desert with a set of desert robes equipped."),
    DesertVulture(DiaryRegion.Desert, DiaryTier.Easy, 5, "Kill a Vulture."),
    DesertNardahHerb(DiaryRegion.Desert, DiaryTier.Easy, 6, "Have the Nardah Herbalist clean a herb for you."),
    DesertPotatoCacti(DiaryRegion.Desert, DiaryTier.Easy, 7, "Collect 5 Potato Cacti from the Kalphite Hive."),
    DesertArtefact(DiaryRegion.Desert, DiaryTier.Easy, 8, "Sell some artefacts to Simon Templeton."),
    DesertSarcophagus(DiaryRegion.Desert, DiaryTier.Easy, 9, "Open the Sarcophagus in the first room of Pyramid Plunder."),
    DesertCactus(DiaryRegion.Desert, DiaryTier.Easy, 10, "Cut a desert cactus open to fill a waterskin."),
    DesertCarpet(DiaryRegion.Desert, DiaryTier.Easy, 11, "Travel from the Shantay Pass to Pollnivneach by magic carpet."),
    // Desert Medium (Wiki order and text; real bits 12-23 per Quest Helper DesertMedium).
    DesertPyramidSummit(DiaryRegion.Desert, DiaryTier.Medium, 12, "Climb to the summit of the Agility Pyramid."),
    DesertLizard(DiaryRegion.Desert, DiaryTier.Medium, 13, "Slay a desert lizard."),
    DesertOrangeSalamander(DiaryRegion.Desert, DiaryTier.Medium, 14, "Catch an Orange Salamander."),
    DesertPhoenixFeather(DiaryRegion.Desert, DiaryTier.Medium, 15, "Steal a feather from the Desert Phoenix."),
    DesertCarpetUzer(DiaryRegion.Desert, DiaryTier.Medium, 16, "Travel to Uzer via Magic Carpet."),
    DesertEagle(DiaryRegion.Desert, DiaryTier.Medium, 17, "Travel to the Desert via Eagle."),
    DesertElidinis(DiaryRegion.Desert, DiaryTier.Medium, 18, "Pray at the Elidinis statuette in Nardah."),
    DesertCombatPotion(DiaryRegion.Desert, DiaryTier.Medium, 19, "Create a combat potion in the desert."),
    DesertCamulet(DiaryRegion.Desert, DiaryTier.Medium, 20, "Teleport to Enakhra's Temple with the Camulet."),
    DesertGenie(DiaryRegion.Desert, DiaryTier.Medium, 21, "Visit the Genie."),
    DesertPollnivneachTablet(DiaryRegion.Desert, DiaryTier.Medium, 22, "Teleport to Pollnivneach with a redirected teleport to house tablet."),
    DesertUzerTeak(DiaryRegion.Desert, DiaryTier.Medium, 23, "Chop some Teak Logs near Uzer."),

    // Desert Hard (Wiki order and text; real bits 24-33 per Quest Helper DesertHard).
    DesertMenaphiteThug(DiaryRegion.Desert, DiaryTier.Hard, 24, "Knock out and pickpocket a Menaphite Thug."),
    DesertGranite(DiaryRegion.Desert, DiaryTier.Hard, 25, "Mine some Granite."),
    DesertHumidify(DiaryRegion.Desert, DiaryTier.Hard, 26, "Refill your waterskins in the Desert using Lunar magic."),
    DesertKalphiteQueen(DiaryRegion.Desert, DiaryTier.Hard, 27, "Kill the Kalphite Queen."),
    DesertPollnivneachRooftop(DiaryRegion.Desert, DiaryTier.Hard, 28, "Complete a lap of the Pollnivneach agility course."),
    DesertDustDevil(DiaryRegion.Desert, DiaryTier.Hard, 29, "Slay a Dust Devil in the desert cave with a Slayer helmet equipped."),
    DesertAncientMagicks(DiaryRegion.Desert, DiaryTier.Hard, 30, "Activate Ancient Magicks at the altar in the Jaldraocht Pyramid."),
    DesertLocustRider(DiaryRegion.Desert, DiaryTier.Hard, 31, "Defeat a Locust Rider with Keris."),
    DesertNardahYew(DiaryRegion.Desert, DiaryTier.Hard, 32, "Burn some yew logs on the Nardah Mayor's balcony."),
    DesertNardahPlatebody(DiaryRegion.Desert, DiaryTier.Hard, 33, "Create a Mithril Platebody in Nardah."),

    // Desert Elite (Wiki order; real bits: varp desert_achievement_diary2 bits 2, 4-8 per Quest
    // Helper DesertElite).
    DesertWildPie(DiaryRegion.Desert, DiaryTier.Elite, 34, "Bake a wild pie at the Nardah Clay Oven."),
    DesertIceBarrage(DiaryRegion.Desert, DiaryTier.Elite, 36, "Cast Ice Barrage against a foe in the Desert."),
    DesertDragonDarts(DiaryRegion.Desert, DiaryTier.Elite, 37, "Fletch some Dragon darts at the Bedabin Camp."),
    DesertKqHead(DiaryRegion.Desert, DiaryTier.Elite, 38, "Speak to the KQ head in your POH."),
    DesertGrandGoldChest(DiaryRegion.Desert, DiaryTier.Elite, 39, "Steal from the Grand Gold Chest in the final room of Pyramid Plunder."),
    DesertSophanemPrayer(DiaryRegion.Desert, DiaryTier.Elite, 40, "Restore at least 85 Prayer points when praying at the Altar in Sophanem."),

    // Fremennik Medium (Wiki order; real bits 11-20, no 16, per Quest Helper FremennikMedium).
    FremennikBrineRat(DiaryRegion.Fremennik, DiaryTier.Medium, 11, "Slay a Brine rat."),
    FremennikSnowyEagle(DiaryRegion.Fremennik, DiaryTier.Medium, 12, "Travel to the Snowy Hunter Area via Eagle."),
    FremennikCoal(DiaryRegion.Fremennik, DiaryTier.Medium, 13, "Mine some coal in Rellekka."),
    FremennikFishStall(DiaryRegion.Fremennik, DiaryTier.Medium, 14, "Steal from the Rellekka Fish stalls."),
    FremennikMiscellania(DiaryRegion.Fremennik, DiaryTier.Medium, 15, "Travel to Miscellania by Fairy ring."),
    FremennikSnowyKnight(DiaryRegion.Fremennik, DiaryTier.Medium, 17, "Catch a Snowy knight."),
    FremennikPetRock(DiaryRegion.Fremennik, DiaryTier.Medium, 18, "Pick up your Pet Rock from your POH Menagerie."),
    FremennikLighthouse(DiaryRegion.Fremennik, DiaryTier.Medium, 19, "Visit the Lighthouse from Waterbirth island."),
    FremennikArzinianGold(DiaryRegion.Fremennik, DiaryTier.Medium, 20, "Mine some gold at the Arzinian mine."),
    // Fremennik Hard (Wiki order; real bits 21 and 23-30 per Quest Helper FremennikHard, 22 unused).
    FremennikTrollheimTeleport(DiaryRegion.Fremennik, DiaryTier.Hard, 21, "Teleport to Trollheim."),
    FremennikKyatt(DiaryRegion.Fremennik, DiaryTier.Hard, 23, "Catch a Sabre-toothed Kyatt."),
    FremennikSuperDefence(DiaryRegion.Fremennik, DiaryTier.Hard, 24, "Mix a super defence potion in the Fremennik Province."),
    FremennikGemStall(DiaryRegion.Fremennik, DiaryTier.Hard, 25, "Steal from the Keldagrim Gem Stall."),
    FremennikNeitiznotShield(DiaryRegion.Fremennik, DiaryTier.Hard, 26, "Craft a Neitiznot shield on Neitiznot."),
    FremennikJatizsoAddy(DiaryRegion.Fremennik, DiaryTier.Hard, 27, "Mine 5 Adamantite ores on Jatizso."),
    FremennikMiscSupport(DiaryRegion.Fremennik, DiaryTier.Hard, 28, "Obtain 100% support from your kingdom subjects."),
    FremennikWaterbirthTeleport(DiaryRegion.Fremennik, DiaryTier.Hard, 29, "Teleport to Waterbirth Island."),
    FremennikFreeBlastFurnace(DiaryRegion.Fremennik, DiaryTier.Hard, 30, "Obtain the Blast Furnace Foreman's permission to use the Blast Furnace for free."),
    // Fremennik Elite (Wiki order; Quest Helper FremennikElite: FREMENNIK_ACHIEVEMENT_DIARY bit 31,
    // then FREMENNIK_ACHIEVEMENT_DIARY2 bits 0-4 = 32-36).
    FremennikDagannothKings(DiaryRegion.Fremennik, DiaryTier.Elite, 31, "Kill each of the Dagannoth Kings."),
    FremennikAstralRunes(DiaryRegion.Fremennik, DiaryTier.Elite, 32, "Craft 56 astral runes simultaneously from Essence without the use of Extracts."),
    FremennikDragonstoneAmulet(DiaryRegion.Fremennik, DiaryTier.Elite, 33, "Create a dragonstone amulet in the Neitiznot furnace."),
    FremennikRellekkaRooftop(DiaryRegion.Fremennik, DiaryTier.Elite, 34, "Complete a lap of the Rellekka agility course."),
    FremennikGodWarsGenerals(DiaryRegion.Fremennik, DiaryTier.Elite, 35, "Kill the generals of Armadyl, Bandos, Saradomin and Zamorak in the God Wars Dungeon."),
    FremennikSpiritualMage(DiaryRegion.Fremennik, DiaryTier.Elite, 36, "Slay a Spiritual mage within the Godwars Dungeon."),

    // Western Provinces Medium (Wiki order and text; real bits 12-24 per Quest Helper WesternMedium).
    WesternGnomeShortcut(DiaryRegion.Western, DiaryTier.Medium, 12, "Take the agility shortcut from the Grand Tree to Otto's Grotto."),
    WesternSpiritTree(DiaryRegion.Western, DiaryTier.Medium, 13, "Travel to the Gnome Stronghold by Spirit Tree."),
    WesternLarupia(DiaryRegion.Western, DiaryTier.Medium, 14, "Trap a Spined Larupia."),
    WesternApeBass(DiaryRegion.Western, DiaryTier.Medium, 15, "Fish some Bass on Ape Atoll."),
    WesternApeTeak(DiaryRegion.Western, DiaryTier.Medium, 16, "Chop and burn some teak logs on Ape Atoll."),
    WesternIntermediatePest(DiaryRegion.Western, DiaryTier.Medium, 17, "Complete an intermediate game of Pest Control."),
    WesternGliderFeldip(DiaryRegion.Western, DiaryTier.Medium, 18, "Travel to the Feldip Hills by Gnome Glider."),
    WesternChompyHat125(DiaryRegion.Western, DiaryTier.Medium, 19, "Claim a Chompy bird hat from Rantz after registering at least 125 kills."),
    WesternEagleFeldip(DiaryRegion.Western, DiaryTier.Medium, 20, "Travel from Eagles' Peak to the Feldip Hills by Eagle."),
    WesternChocolateBomb(DiaryRegion.Western, DiaryTier.Medium, 21, "Make a Chocolate Bomb at the Grand Tree."),
    WesternGnomeDelivery(DiaryRegion.Western, DiaryTier.Medium, 22, "Complete a delivery for the Gnome Restaurant."),
    WesternCrystalSaw(DiaryRegion.Western, DiaryTier.Medium, 23, "Turn your small crystal seed into a Crystal saw."),
    WesternGrandTreeGold(DiaryRegion.Western, DiaryTier.Medium, 24, "Mine some Gold ore underneath the Grand Tree."),
    // Kourend & Kebos Medium (Wiki order and text; real bits 13-25 per Quest Helper KourendMedium).
    KourendFairyRing(DiaryRegion.Kourend, DiaryTier.Medium, 25, "Travel to the Fairy Ring south of Mount Karuulm."),
    KourendLizardman(DiaryRegion.Kourend, DiaryTier.Medium, 13, "Kill a Lizardman."),
    KourendMemoirs(DiaryRegion.Kourend, DiaryTier.Medium, 14, "Use Kharedst's memoirs to teleport to all five cities in Great Kourend."),
    KourendSulphur(DiaryRegion.Kourend, DiaryTier.Medium, 15, "Mine some Volcanic Sulphur."),
    KourendFarmingGuild(DiaryRegion.Kourend, DiaryTier.Medium, 21, "Enter the Farming Guild."),
    KourendSpellbook(DiaryRegion.Kourend, DiaryTier.Medium, 16, "Switch to the Necromancy Spellbook at Tyss."),
    KourendCrane(DiaryRegion.Kourend, DiaryTier.Medium, 17, "Repair a Piscarilius crane."),
    KourendIntelligence(DiaryRegion.Kourend, DiaryTier.Medium, 18, "Deliver some intelligence to Captain Ginea."),
    KourendBluegill(DiaryRegion.Kourend, DiaryTier.Medium, 19, "Catch a Bluegill on Molch Island."),
    KourendBoulderLeap(DiaryRegion.Kourend, DiaryTier.Medium, 22, "Use the boulder leap shortcut in the Arceuus essence mine."),
    KourendWintertodt(DiaryRegion.Kourend, DiaryTier.Medium, 20, "Subdue the Wintertodt."),
    KourendChinchompa(DiaryRegion.Kourend, DiaryTier.Medium, 23, "Catch a Chinchompa in the Kourend Woodland."),
    KourendMahogany(DiaryRegion.Kourend, DiaryTier.Medium, 24, "Chop some Mahogany logs north of the Farming Guild."),
    // Western Provinces Hard (Wiki order; real bits 25-31, then varp 2 bits 0-5 = 32-37, Quest Helper WesternHard).
    WesternElfCrystalBow(DiaryRegion.Western, DiaryTier.Hard, 25, "Kill an Elf with a Crystal bow."),
    WesternPiscatorisMonkfish(DiaryRegion.Western, DiaryTier.Hard, 26, "Catch and cook a Monkfish in Piscatoris."),
    WesternVeteranPest(DiaryRegion.Western, DiaryTier.Hard, 27, "Complete a Veteran game of Pest Control."),
    WesternDashingKebbit(DiaryRegion.Western, DiaryTier.Hard, 28, "Catch a Dashing Kebbit."),
    WesternApeAgility(DiaryRegion.Western, DiaryTier.Hard, 29, "Complete a lap of the Ape Atoll agility course."),
    WesternApeMahogany(DiaryRegion.Western, DiaryTier.Hard, 30, "Chop and burn some Mahogany logs on Ape Atoll."),
    WesternTirannwnAddy(DiaryRegion.Western, DiaryTier.Hard, 31, "Mine some Adamantite ore in Tirannwn."),
    WesternLletyaPalm(DiaryRegion.Western, DiaryTier.Hard, 32, "Check the health of your Palm tree in Lletya."),
    WesternChompyHat300(DiaryRegion.Western, DiaryTier.Hard, 33, "Claim a Chompy bird hat from Rantz after registering at least 300 kills."),
    WesternIsafdarPainting(DiaryRegion.Western, DiaryTier.Hard, 34, "Build an Isafdar painting in your POH Quest hall."),
    WesternZulrah(DiaryRegion.Western, DiaryTier.Hard, 35, "Kill Zulrah."),
    WesternApeTeleport(DiaryRegion.Western, DiaryTier.Hard, 36, "Teleport to Ape Atoll."),
    WesternGnomePickpocket(DiaryRegion.Western, DiaryTier.Hard, 37, "Pickpocket a Gnome."),
    // Kourend & Kebos Hard (Wiki order; real bits 26-31, then varp 2 bits 0-3 = 32-35, Quest Helper KourendHard).
    KourendWoodcuttingGuild(DiaryRegion.Kourend, DiaryTier.Hard, 26, "Enter the Woodcutting Guild."),
    KourendForsakenAddy(DiaryRegion.Kourend, DiaryTier.Hard, 27, "Smelt an Adamantite bar in The Forsaken Tower."),
    KourendLizardmanShaman(DiaryRegion.Kourend, DiaryTier.Hard, 28, "Kill a Lizardman Shaman in the Lizardman Temple."),
    KourendLovakite(DiaryRegion.Kourend, DiaryTier.Hard, 29, "Mine some Lovakite."),
    KourendLogavano(DiaryRegion.Kourend, DiaryTier.Hard, 31, "Plant some Logavano seeds at the Tithe Farm."),
    KourendCryptZombie(DiaryRegion.Kourend, DiaryTier.Hard, 30, "Kill a Zombie in the Shayzien Crypts."),
    KourendXericHeart(DiaryRegion.Kourend, DiaryTier.Hard, 32, "Teleport to Xeric's Heart using Xeric's Talisman."),
    KourendArtefact(DiaryRegion.Kourend, DiaryTier.Hard, 33, "Deliver an artefact to Captain Khaled."),
    KourendWyrm(DiaryRegion.Kourend, DiaryTier.Hard, 34, "Kill a Wyrm in the Karuulm Slayer Dungeon."),
    KourendMonsterExamine(DiaryRegion.Kourend, DiaryTier.Hard, 35, "Cast Monster Examine on a Troll south of Mount Quidamortem."),
    // Kourend & Kebos Elite (Wiki order and text; real bits per Quest Helper KourendElite: _DIARY2 4-11).
    KourendBloodRune(DiaryRegion.Kourend, DiaryTier.Elite, 36, "Craft one or more Blood runes from Dark essence."),
    KourendRedwood(DiaryRegion.Kourend, DiaryTier.Elite, 37, "Chop some Redwood logs."),
    KourendSkotizo(DiaryRegion.Kourend, DiaryTier.Elite, 38, "Defeat Skotizo in the Catacombs of Kourend."),
    KourendAnglerfish(DiaryRegion.Kourend, DiaryTier.Elite, 39, "Catch an Anglerfish and cook it whilst in Great Kourend."),
    KourendHydra(DiaryRegion.Kourend, DiaryTier.Elite, 40, "Kill a Hydra in the Karuulm Slayer Dungeon."),
    KourendApeTablet(DiaryRegion.Kourend, DiaryTier.Elite, 41, "Create an Ape Atoll teleport tablet."),
    KourendRaid(DiaryRegion.Kourend, DiaryTier.Elite, 42, "Complete a Raid in the Chambers of Xeric."),
    KourendBattlestaff(DiaryRegion.Kourend, DiaryTier.Elite, 43, "Create your own Battlestaff from scratch within the Farming Guild."),
    // Western Provinces Elite (Wiki order and text; Quest Helper WesternElite: _DIARY2 6-9, 12-14).
    WesternMagicLongbow(DiaryRegion.Western, DiaryTier.Elite, 38, "Fletch a Magic Longbow in Tirannwn."),
    WesternThermy(DiaryRegion.Western, DiaryTier.Elite, 39, "Kill the Thermonuclear Smoke Devil."),
    WesternPrissyScilla(DiaryRegion.Western, DiaryTier.Elite, 40, "Have Prissy Scilla protect your Magic tree."),
    WesternAdvancedShortcut(DiaryRegion.Western, DiaryTier.Elite, 41, "Use the Elven overpass advanced cliffside shortcut."),
    WesternVoidSet(DiaryRegion.Western, DiaryTier.Elite, 44, "Equip any complete void set."),
    WesternChompyHat1000(DiaryRegion.Western, DiaryTier.Elite, 45, "Claim a Chompy bird hat from Rantz after registering at least 1,000 kills."),
    WesternElfPickpocket(DiaryRegion.Western, DiaryTier.Elite, 46, "Pickpocket an Elf.");

    public companion object {
        public fun of(region: DiaryRegion, tier: DiaryTier): List<DiaryTask> =
            entries.filter { it.region == region && it.tier == tier }
    }
}
