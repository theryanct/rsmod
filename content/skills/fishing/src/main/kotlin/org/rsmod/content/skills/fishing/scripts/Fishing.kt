package org.rsmod.content.skills.fishing.scripts

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.synths
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.events.interact.NpcEvents
import org.rsmod.api.player.features.invAddGathered
import org.rsmod.api.player.features.invFullForGathering
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.agilityLvl
import org.rsmod.api.player.stat.fishingLvl
import org.rsmod.api.player.stat.strengthLvl
import org.rsmod.api.player.tools.hasAnyTool
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.stats.levelmod.InvisibleLevels
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.skills.fishing.FishingHooks
import org.rsmod.content.skills.fishing.configs.BarbarianVarBits
import org.rsmod.content.skills.fishing.configs.fishing_objs
import org.rsmod.content.skills.fishing.configs.fishing_seqs
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NpcWanderRules
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.game.type.seq.SeqType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

// Barbarian fishing (Use-rod: leaping trout/salmon/sturgeon, + Agility/Strength xp) and karambwan
// fishing (Fish at karambwan spots with a loaded vessel) use the same per-type op binding.
// Spot relocation lives in FishingSpotRelocation.kt. Not yet: special members spots (anglerfish, dark crab,
// eels), big net junk items, angler outfit, clue bottles, heron pet, karambwanji net fishing.
// Barbarian Training (Otto, content/quests barbariantraining): the barbarian rod stays usable
// without Otto's lesson (kept ungated on purpose so existing saves keep working); a leaping catch
// during the lesson (brut_fishing_r 1) marks it done. Barehanded harpoon fishing (tuna, swordfish,
// shark; +20 Fishing levels, Strength level and xp) needs Otto's harpoon lesson (brut_fishing_s).
class Fishing
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val xpMods: XpModifiers,
    private val invisibleLvls: InvisibleLevels,
    private val mapClock: MapClock,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    private val logger = InlineLogger()

    override fun ScriptContext.startup() {
        // Every fishing spot is an npc named "Fishing spot"; each location has its own npc type.
        // The pair of ops a spot offers identifies what it yields (e.g. "Bait" gives sardine at a
        // Net/Bait sea spot but pike at a Lure/Bait river spot), so methods are resolved per type.
        var bound = 0
        for (type in npcTypes.values) {
            // River (Lure/Bait) spots are named "Rod Fishing spot" in the cache.
            val name = type.name
            if (!name.equals("Fishing spot", ignoreCase = true) && !name.equals("Rod Fishing spot", ignoreCase = true)) {
                continue
            }
            // Fishing spots never random-walk (the cache wander range walked them onto land).
            NpcWanderRules.holdInPlace(type.id)
            // Spots whose catch the generic op mapping would get wrong (eels, dark crabs, minnows,
            // minigame fish...) stay unbound until their own method exists.
            if (UNSUPPORTED_SPOTS.any { type.internalName.orEmpty().contains(it) }) {
                continue
            }
            // The Hemenster contest spots (0_41_53_*) belong to the Fishing Contest quest.
            if (type.internalName.orEmpty().startsWith(CONTEST_SPOT_PREFIX)) {
                continue
            }
            val ops = type.op.mapNotNull { it?.trim()?.lowercase() }.toSet()
            for ((index, text) in type.op.withIndex()) {
                val op = text?.trim()?.lowercase() ?: continue
                val method = FishingMethod.resolve(op, ops, type.internalName.orEmpty()) ?: continue
                registerOp(type, index + 1, method)
                bound++
            }
        }
        logger.info { "Fishing bound $bound spot ops." }
    }

    private fun ScriptContext.registerOp(type: UnpackedNpcType, op: Int, method: FishingMethod) {
        // Another script (a quest) may already own this spot's op; boot order must not matter.
        val event =
            when (op) {
                1 -> NpcEvents.Op1::class.java
                2 -> NpcEvents.Op2::class.java
                3 -> NpcEvents.Op3::class.java
                4 -> NpcEvents.Op4::class.java
                else -> return
            }
        if (eventBus.isClaimed(event, type.id)) {
            return
        }
        when (op) {
            1 -> onOpNpc1(type) { fish(it.npc, op, method) }
            2 -> onOpNpc2(type) { fish(it.npc, op, method) }
            3 -> onOpNpc3(type) { fish(it.npc, op, method) }
            4 -> onOpNpc4(type) { fish(it.npc, op, method) }
            // ProtectedAccess has no opNpc5 to re-trigger the loop; no fishing op sits on op5.
        }
    }

    private fun ProtectedAccess.fish(spot: Npc, op: Int, spotMethod: FishingMethod) {
        // A quest-gated spot (FishingHooks), e.g. Piscatoris monkfish before Swan Song.
        val gated = FishingHooks.blocked(player, spot.type.id)
        if (gated != null) {
            mes(gated)
            resetAnim()
            return
        }
        val method = barehanded(spotMethod) ?: spotMethod
        if (!canFish(method)) {
            resetAnim()
            return
        }

        if (skillAnimDelay <= mapClock) {
            skillAnimDelay = mapClock + 5
            anim(method.anim)
        }

        if (actionDelay < mapClock) {
            // Fresh attempt, or the tick right after a roll. Rolls happen every 5 ticks.
            if (actionDelay < mapClock - 1) {
                spam(method.startMessage)
            }
            actionDelay = mapClock + 4
        } else if (actionDelay == mapClock) {
            rollCatch(method)
            if (!canFish(method)) {
                resetAnim()
                return
            }
        }

        reop(spot, op)
    }

    /**
     * Barbarian Training: at a harpoon spot with no harpoon, a player Otto has taught fishes
     * barehanded instead (OSRS Wiki Barbarian Training: same speed and catch rate as a harpoon).
     */
    private fun ProtectedAccess.barehanded(method: FishingMethod): FishingMethod? {
        val barehanded =
            when (method) {
                FishingMethod.Harpoon -> FishingMethod.BarehandHarpoon
                FishingMethod.SharkHarpoon -> FishingMethod.BarehandShark
                else -> return null
            }
        if (hasTool(method) || player.vars[BarbarianVarBits.fishing_s] < LESSON_TAUGHT) {
            return null
        }
        return barehanded
    }

    private fun ProtectedAccess.meetsBonus(catch: Catch): Boolean =
        player.strengthLvl >= catch.bonusLevel &&
            (catch.strengthOnly || player.agilityLvl >= catch.bonusLevel)

    private fun ProtectedAccess.canFish(method: FishingMethod): Boolean {
        val lowest = method.catches.minOf { it.level }
        if (player.fishingLvl < lowest) {
            mes("You need a Fishing level of at least $lowest to ${method.verb} these fish.")
            return false
        }
        if (!hasTool(method)) {
            mes(method.missingToolMessage)
            return false
        }
        if (method.gloves.isNotEmpty()) {
            val worn = player.worn[Wearpos.Hands.slot]
            if (worn == null || method.gloves.none { objTypes[it].id == worn.id }) {
                mes("You need to wear ice gloves to handle these eels.")
                return false
            }
        }
        if (method.baits.isNotEmpty() && method.baits.none { it in inv }) {
            mes(method.missingBaitMessage)
            return false
        }
        val lowestBonus = method.catches.minOf { it.bonusLevel }
        if (lowestBonus > 0 && method.catches.none { meetsBonus(it) }) {
            val skills =
                if (method.catches.all { it.strengthOnly }) "a Strength level"
                else "Agility and Strength levels"
            mes("You need $skills of at least $lowestBonus to ${method.verb} these fish.")
            return false
        }
        // Only the catches this player can roll: each one needs room (or a note stack to grow).
        val rollable = method.catches.filter { player.fishingLvl >= it.level && meetsBonus(it) }
        if (invFullForGathering(objTypes, rollable.map { it.fish })) {
            mes("You can't carry any more fish.")
            soundSynth(synths.pillory_wrong)
            return false
        }
        return true
    }

    /** Any of the method's tools, worn, carried or on the tool belt. */
    private fun ProtectedAccess.hasTool(method: FishingMethod): Boolean =
        method.tools.isEmpty() || player.hasAnyTool(method.tools)

    private fun ProtectedAccess.rollCatch(method: FishingMethod) {
        // Catches cascade: the highest-level fish the player can catch is rolled first, then the
        // next one down, each with its own OSRS Wiki skilling-success curve.
        for (catch in method.catches) {
            if (player.fishingLvl < catch.level) {
                continue
            }
            if (!meetsBonus(catch)) {
                continue
            }
            if (!statRandom(stats.fishing, catch.low, catch.high, invisibleLvls)) {
                continue
            }
            // First bait in the list the player carries (e.g. feathers before fish offcuts).
            val bait = method.baits.firstOrNull { it in inv }
            if (bait != null) {
                invDel(inv, bait, count = 1)
            }
            val xp = catch.xp * xpMods.get(player, stats.fishing)
            spam(catch.message)
            statAdvance(stats.fishing, xp)
            if (catch.bonusXp > 0) {
                if (!catch.strengthOnly) {
                    statAdvance(stats.agility, catch.bonusXp * xpMods.get(player, stats.agility))
                }
                statAdvance(stats.strength, catch.bonusXp * xpMods.get(player, stats.strength))
            }
            val count = if (catch.perLevels > 0) player.fishingLvl / catch.perLevels + 1 else 1
            invAddGathered(objTypes[catch.fish], count)
            // Rada's blessing (Wiki): worn, a 2/4/6/8% chance (by tier) of a second fish, no xp or bait.
            val blessing = worn[Wearpos.Quiver.slot]?.let { held -> RadasBlessings.tiers.indexOfFirst { it.id == held.id } } ?: -1
            if (blessing >= 0 && random.of(BLESSING_ROLL) < (blessing + 1) * BLESSING_STEP) {
                invAddGathered(objTypes[catch.fish], count)
                mes("Rada's blessing enabled you to catch an extra fish.")
            }
            // Lumbridge & Draynor Easy: "Catch some Anchovies in Al Kharid." (authored bounds:
            // the Al Kharid shore net spots, map square 51_49).
            val c = player.coords
            if (catch.fish == fishing_objs.raw_anchovies && c.x in 3264..3327 && c.z in 3136..3199) {
                diaries.complete(player, DiaryTask.LumbAnchovies)
            }
            // Morytania Elite: "Catch a shark in Burgh de Rott with your bare hands." (the
            // 0_54_49_memberfish spots, map square 54_49).
            if (method == FishingMethod.BarehandShark && catch.fish == fishing_objs.raw_shark && c.x in 3456..3519 && c.z in 3136..3199) {
                diaries.complete(player, DiaryTask.MorytaniaBareHandShark)
            }
            // Lumbridge & Draynor Medium: "Catch some Salmon in Lumbridge." (authored bounds: the
            // River Lum rod spots east of the castle, 3225-3250 x 3230-3260).
            if (catch.fish == fishing_objs.raw_salmon && c.x in 3225..3250 && c.z in 3230..3260) {
                diaries.complete(player, DiaryTask.LumbSalmon)
            }
            // Varrock Easy: "Catch some trout in the River Lum at Barbarian Village." (authored
            // bounds: the two rod spots at 3104,3424 and 3110,3434 and their bank tiles).
            if (catch.fish == fishing_objs.raw_trout && c.x in 3098..3116 && c.z in 3418..3440) {
                diaries.complete(player, DiaryTask.VarrockTrout)
            }
            // Kandarin Easy: "Catch a Mackerel at Catherby." (authored bounds: Catherby's shore
            // spots, 2836-2861 x 3420-3436).
            if (catch.fish == fishing_objs.raw_mackerel && c.x in 2830..2866 && c.z in 3416..3440) {
                diaries.complete(player, DiaryTask.KandarinMackerel)
            }
            // Kandarin Elite: "Fish and Cook 5 Sharks in Catherby using the Cooking gauntlets."
            // Step 1, five caught (Quest Helper KandarinElite's catherby zone, 2801-2864 x 3416-3457).
            if (catch.fish == fishing_objs.raw_shark && c.level == 0 && c.x in 2801..2864 && c.z in 3416..3457) {
                diaries.kandarinSharkCaught(player)
            }
            // Ardougne Medium: "Catch any fish on the Fishing Platform." (authored bounds: the
            // platform, 2760-2800 x 3268-3300, surface).
            if (c.level == 0 && c.x in 2760..2800 && c.z in 3268..3300) {
                diaries.complete(player, DiaryTask.ArdyFishingPlatform)
            }
            // Kandarin Medium: "Catch and cook a Bass in Catherby." Step 1, the catch (the same
            // Catherby shore bounds); the cooking (Cooking) completes it.
            if (catch.fish == fishing_objs.raw_bass && c.x in 2830..2866 && c.z in 3416..3440) {
                diaries.progressPart(player, DiaryTask.KandarinBass, part = 0, parts = 2)
            }
            // Western Medium: "Fish some Bass on Ape Atoll." (Quest Helper WesternMedium's apeAtoll
            // zone, 2687-2817 x 2686-2814; its big net spots 0_42_42 and 0_43_42_memberfish)
            if (catch.fish == fishing_objs.raw_bass && c.level == 0 && c.x in 2687..2817 && c.z in 2686..2814) {
                diaries.complete(player, DiaryTask.WesternApeBass)
            }
            // Kandarin Hard: "Catch a Leaping Sturgeon." (anywhere, Wiki task text).
            if (catch.fish == fishing_objs.leaping_sturgeon) {
                diaries.complete(player, DiaryTask.KandarinSturgeon)
            }
            // Karamja Easy: "Use the Fishing spots north of the banana plantation." (any catch;
            // authored bounds: Musa Point's spots, 2921-2926 x 3174-3181).
            if (c.x in 2915..2932 && c.z in 3168..3188) {
                diaries.complete(player, DiaryTask.KaramjaFishing)
            }
            // Kourend & Kebos Easy: "Fish a Trout from the River Molch." (authored bounds around
            // the rod spot at 1271,3707, south-east of the Farming Guild).
            if (catch.fish == fishing_objs.raw_trout && c.x in 1255..1285 && c.z in 3695..3720) {
                diaries.complete(player, DiaryTask.KourendTrout)
            }
            // Kourend & Kebos Elite: "Catch an Anglerfish and cook it whilst in Great Kourend." Step 1:
            // the catch (Piscarilius has the only spots; Cooking does step 2).
            if (catch.fish == fishing_objs.raw_anglerfish) {
                val angler = DiaryTask.KourendAnglerfish
                if (!diaries.isDone(player, angler) && diaries.progressOf(player, angler) and 1 == 0) {
                    diaries.progressPart(player, angler, part = 0, parts = 2)
                    mes("Achievement Diary Stage Task - Current stage: 1.")
                }
            }
            // Karamja Medium: "Catch a karambwan."
            if (catch.fish == fishing_objs.raw_karambwan) diaries.complete(player, DiaryTask.KaramjaKarambwan)
            // Wilderness Hard: "Fish some Raw Lava Eel in the Wilderness." (the Lava Maze spot;
            // surface x 2944-3391 z 3520-3967).
            if (catch.fish == fishing_objs.raw_lava_eel && c.x in 2944..3391 && c.z in 3520..3967) {
                diaries.complete(player, DiaryTask.WildernessLavaEel)
            }
            // Wilderness Elite: "Fish and Cook a Dark Crab in the Resource Area." Step 1: caught in
            // the Resource Area (3174-3196 x 3923-3945; Cooking does step 2).
            if (catch.fish == fishing_objs.raw_dark_crab && c.level == 0 && c.x in 3174..3196 && c.z in 3923..3945) {
                diaries.progressPart(player, DiaryTask.WildernessDarkCrab, part = 0, parts = 2)
            }
            advanceLesson(method)
            return
        }
    }

    /** Barbarian Training: the first catch of a taught method completes that lesson (1 -> 2). */
    private fun ProtectedAccess.advanceLesson(method: FishingMethod) {
        val varbit =
            when (method) {
                FishingMethod.BarbarianRod -> BarbarianVarBits.fishing_r
                FishingMethod.BarehandHarpoon,
                FishingMethod.BarehandShark -> BarbarianVarBits.fishing_s
                else -> return
            }
        if (player.vars[varbit] != LESSON_TAUGHT) {
            return
        }
        VarPlayerIntMapSetter.set(player, varbit, LESSON_DONE)
        mes("You feel you have learned more of barbarian ways. Otto might wish to talk to you more.")
    }

    private fun ProtectedAccess.reop(spot: Npc, op: Int) {
        when (op) {
            1 -> opNpc1(spot)
            2 -> opNpc2(spot)
            3 -> opNpc3(spot)
            4 -> opNpc4(spot)
        }
    }

    private class Catch(
        val fish: ObjType,
        val level: Int,
        val xp: Double,
        val low: Int,
        val high: Int,
        val message: String,
        /** Barbarian fishing: Agility and Strength level needed, and xp given in each. */
        val bonusLevel: Int = 0,
        val bonusXp: Double = 0.0,
        /** Karambwanji: floor(level / [perLevels]) + 1 fish per catch (0 = always one). */
        val perLevels: Int = 0,
        /** Barehanded fishing: [bonusLevel]/[bonusXp] are Strength only (no Agility). */
        val strengthOnly: Boolean = false,
    )

    private enum class FishingMethod(
        val verb: String,
        val tools: List<ObjType>,
        /** Accepted baits in preference order (empty = none needed). */
        val baits: List<ObjType>,
        val anim: SeqType,
        val startMessage: String,
        val missingToolMessage: String,
        val missingBaitMessage: String,
        /** Highest level first: rolled in this order. */
        val catches: List<Catch>,
        /** Gloves one of which must be worn (infernal eels: ice gloves / smiths gloves (i)). */
        val gloves: List<ObjType> = emptyList(),
    ) {
        SmallNet(
            verb = "net",
            tools = listOf(fishing_objs.net),
            baits = emptyList(),
            anim = fishing_seqs.human_smallnet,
            startMessage = "You cast out your net...",
            missingToolMessage = "You need a small fishing net to catch these fish.",
            missingBaitMessage = "",
            catches =
                listOf(
                    Catch(fishing_objs.raw_anchovies, 15, 40.0, 24, 128, "You catch some anchovies."),
                    Catch(fishing_objs.raw_shrimps, 1, 10.0, 48, 256, "You catch some shrimps."),
                ),
        ),
        SeaBait(
            verb = "bait",
            tools = listOf(fishing_objs.fishing_rod),
            baits = listOf(fishing_objs.fishing_bait),
            anim = fishing_seqs.human_fishing_casting,
            startMessage = "You cast out your line...",
            missingToolMessage = "You need a fishing rod to catch these fish.",
            missingBaitMessage = "You don't have any bait left.",
            catches =
                listOf(
                    Catch(fishing_objs.raw_herring, 10, 30.0, 24, 128, "You catch a herring."),
                    Catch(fishing_objs.raw_sardine, 5, 20.0, 32, 192, "You catch a sardine."),
                ),
        ),
        RiverBait(
            verb = "bait",
            tools = listOf(fishing_objs.fishing_rod),
            baits = listOf(fishing_objs.fishing_bait),
            anim = fishing_seqs.human_fishing_casting,
            startMessage = "You cast out your line...",
            missingToolMessage = "You need a fishing rod to catch these fish.",
            missingBaitMessage = "You don't have any bait left.",
            catches = listOf(Catch(fishing_objs.raw_pike, 25, 60.0, 16, 96, "You catch a pike.")),
        ),
        Lure(
            verb = "lure",
            tools = listOf(fishing_objs.fly_fishing_rod),
            baits = listOf(fishing_objs.feather),
            anim = fishing_seqs.human_fishing_casting,
            startMessage = "You cast out your line...",
            missingToolMessage = "You need a fly fishing rod to catch these fish.",
            missingBaitMessage = "You don't have any feathers left.",
            catches =
                listOf(
                    Catch(fishing_objs.raw_salmon, 30, 70.0, 16, 96, "You catch a salmon."),
                    Catch(fishing_objs.raw_trout, 20, 50.0, 32, 192, "You catch a trout."),
                ),
        ),
        Cage(
            verb = "cage",
            tools = listOf(fishing_objs.lobster_pot),
            baits = emptyList(),
            anim = fishing_seqs.human_lobster,
            startMessage = "You attempt to catch a lobster.",
            missingToolMessage = "You need a lobster pot to catch lobsters.",
            missingBaitMessage = "",
            catches = listOf(Catch(fishing_objs.raw_lobster, 40, 90.0, 6, 95, "You catch a lobster.")),
        ),
        Harpoon(
            verb = "harpoon",
            tools = harpoons,
            baits = emptyList(),
            anim = fishing_seqs.human_harpoon,
            startMessage = "You start harpooning fish.",
            missingToolMessage = "You need a harpoon to catch these fish.",
            missingBaitMessage = "",
            catches =
                listOf(
                    Catch(fishing_objs.raw_swordfish, 50, 100.0, 4, 48, "You catch a swordfish."),
                    Catch(fishing_objs.raw_tuna, 35, 80.0, 8, 64, "You catch a tuna."),
                ),
        ),
        SharkHarpoon(
            verb = "harpoon",
            tools = harpoons,
            baits = emptyList(),
            anim = fishing_seqs.human_harpoon,
            startMessage = "You start harpooning fish.",
            missingToolMessage = "You need a harpoon to catch these fish.",
            missingBaitMessage = "",
            catches = listOf(Catch(fishing_objs.raw_shark, 76, 110.0, 3, 40, "You catch a shark!")),
        ),
        BigNet(
            verb = "net",
            tools = listOf(fishing_objs.big_net),
            baits = emptyList(),
            anim = fishing_seqs.human_largenet,
            startMessage = "You cast out your net...",
            missingToolMessage = "You need a big fishing net to catch these fish.",
            missingBaitMessage = "",
            catches =
                listOf(
                    Catch(fishing_objs.raw_bass, 46, 100.0, 3, 40, "You catch a bass."),
                    Catch(fishing_objs.raw_cod, 23, 45.0, 4, 55, "You catch a cod."),
                    Catch(fishing_objs.raw_mackerel, 16, 20.0, 5, 65, "You catch a mackerel."),
                ),
        ),
        MonkfishNet(
            verb = "net",
            tools = listOf(fishing_objs.net),
            baits = emptyList(),
            anim = fishing_seqs.human_smallnet,
            startMessage = "You cast out your net...",
            missingToolMessage = "You need a small fishing net to catch these fish.",
            missingBaitMessage = "",
            catches =
                listOf(Catch(fishing_objs.raw_monkfish, 62, 120.0, 48, 90, "You catch a monkfish.")),
        ),
        /** OSRS Wiki Barbarian Fishing: one cascaded chart, Agility/Strength reqs and xp. */
        BarbarianRod(
            verb = "fish",
            tools = listOf(fishing_objs.barbarian_rod),
            // Wiki Leaping trout: bait is used in the order offcuts, fishing bait, feathers, roe, caviar.
            baits =
                listOf(
                    fishing_objs.fish_offcuts,
                    fishing_objs.fishing_bait,
                    fishing_objs.feather,
                    fishing_objs.roe,
                    fishing_objs.caviar,
                ),
            anim = fishing_seqs.human_fishing_casting,
            startMessage = "You cast out your line...",
            missingToolMessage = "You need a barbarian rod to catch these fish.",
            missingBaitMessage = "You need feathers or fish offcuts to use as bait.",
            catches =
                listOf(
                    Catch(fishing_objs.leaping_sturgeon, 70, 80.0, 8, 64, "You catch a leaping sturgeon.", 45, 7.0),
                    Catch(fishing_objs.leaping_salmon, 58, 70.0, 16, 96, "You catch a leaping salmon.", 30, 6.0),
                    Catch(fishing_objs.leaping_trout, 48, 50.0, 32, 192, "You catch a leaping trout.", 15, 5.0),
                ),
        ),
        /**
         * Wiki Barbarian Training (barehanded): tuna 55 Fishing / 35 Strength (80 + 8 Strength xp),
         * swordfish 70 / 50 (100 + 10). Catch curves as the harpoon (same speed and catch rate).
         */
        BarehandHarpoon(
            verb = "catch",
            tools = emptyList(),
            baits = emptyList(),
            anim = fishing_seqs.hand_fishing,
            startMessage = "You start fishing with your bare hands.", // Authored (not Wiki)
            missingToolMessage = "",
            missingBaitMessage = "",
            catches =
                listOf(
                    Catch(fishing_objs.raw_swordfish, 70, 100.0, 4, 48, "You catch a swordfish.", 50, 10.0, strengthOnly = true),
                    Catch(fishing_objs.raw_tuna, 55, 80.0, 8, 64, "You catch a tuna.", 35, 8.0, strengthOnly = true),
                ),
        ),
        /** Wiki Barbarian Training (barehanded): shark 96 Fishing / 76 Strength (110 + 11 Strength xp). */
        BarehandShark(
            verb = "catch",
            tools = emptyList(),
            baits = emptyList(),
            anim = fishing_seqs.hand_fishing,
            startMessage = "You start fishing with your bare hands.", // Authored (not Wiki)
            missingToolMessage = "",
            missingBaitMessage = "",
            catches =
                listOf(
                    Catch(fishing_objs.raw_shark, 96, 110.0, 3, 40, "You catch a shark!", 76, 11.0, strengthOnly = true),
                ),
        ),
        /** Wiki Raw karambwanji: level 5, 5 xp, chart 100/250, floor(lvl/5)+1 each, shrimps cascade. */
        Karambwanji(
            verb = "net",
            tools = listOf(fishing_objs.net),
            baits = emptyList(),
            anim = fishing_seqs.human_smallnet,
            startMessage = "You cast out your net...",
            missingToolMessage = "You need a small fishing net to catch these fish.",
            missingBaitMessage = "",
            catches =
                listOf(
                    Catch(fishing_objs.raw_karambwanji, 5, 5.0, 100, 250, "You catch some karambwanji.", perLevels = 5),
                    Catch(fishing_objs.raw_shrimps, 1, 10.0, 48, 256, "You catch some shrimps."),
                ),
        ),
        /** Wiki Frog spawn: level 33, 75 xp, chart 16/96 (Lumbridge Swamp Caves, Dorgesh-Kaan). */
        FrogSpawn(
            verb = "net",
            tools = listOf(fishing_objs.net),
            baits = emptyList(),
            anim = fishing_seqs.human_smallnet,
            startMessage = "You cast out your net...",
            missingToolMessage = "You need a small fishing net to catch frog spawn.",
            missingBaitMessage = "",
            catches = listOf(Catch(fishing_objs.frog_spawn, 33, 75.0, 16, 96, "You catch some frog spawn.")),
        ),
        /** Wiki cave + slimy eel chart (cascade): cave eel 38 / slimy eel 28, both 80 xp, 10/80. */
        CaveEel(
            verb = "bait",
            tools = listOf(fishing_objs.fishing_rod),
            baits = listOf(fishing_objs.fishing_bait),
            anim = fishing_seqs.human_fishing_casting,
            startMessage = "You cast out your line...",
            missingToolMessage = "You need a fishing rod to catch these fish.",
            missingBaitMessage = "You don't have any bait left.",
            catches =
                listOf(
                    Catch(fishing_objs.raw_cave_eel, 38, 80.0, 10, 80, "You catch a cave eel."),
                    Catch(fishing_objs.raw_slimy_eel, 28, 80.0, 10, 80, "You catch a slimy eel."),
                ),
        ),
        /** Wiki Raw slimy eel: Mort Myre gives 65 xp (chart as the caves). */
        SlimyEel(
            verb = "bait",
            tools = listOf(fishing_objs.fishing_rod),
            baits = listOf(fishing_objs.fishing_bait),
            anim = fishing_seqs.human_fishing_casting,
            startMessage = "You cast out your line...",
            missingToolMessage = "You need a fishing rod to catch these fish.",
            missingBaitMessage = "You don't have any bait left.",
            catches = listOf(Catch(fishing_objs.raw_slimy_eel, 28, 65.0, 10, 80, "You catch a slimy eel.")),
        ),
        /** Wiki Raw lava eel: level 53, 60 xp, oily fishing rod + bait, chart 16/96. */
        LavaEel(
            verb = "bait",
            tools = listOf(fishing_objs.oily_fishing_rod),
            baits = listOf(fishing_objs.fishing_bait),
            anim = fishing_seqs.human_fishing_casting,
            startMessage = "You cast out your line...",
            missingToolMessage = "You need an oily fishing rod to fish in lava.",
            missingBaitMessage = "You don't have any bait left.",
            catches = listOf(Catch(fishing_objs.raw_lava_eel, 53, 60.0, 16, 96, "You catch a lava eel.")),
        ),
        /** Wiki Infernal eel: level 80, 95 xp, oily rod + bait, ice gloves worn, chart 30/93. */
        InfernalEel(
            verb = "bait",
            tools = listOf(fishing_objs.oily_fishing_rod),
            baits = listOf(fishing_objs.fishing_bait),
            anim = fishing_seqs.human_fishing_casting,
            startMessage = "You cast out your line...",
            missingToolMessage = "You need an oily fishing rod to fish in lava.",
            missingBaitMessage = "You don't have any bait left.",
            catches = listOf(Catch(fishing_objs.infernal_eel, 80, 95.0, 30, 93, "You catch an infernal eel.")),
            gloves = listOf(fishing_objs.ice_gloves, fishing_objs.smiths_gloves_i),
        ),
        /** Wiki Sacred eel: level 87, 105 xp, rod + bait, chart 0/60 (Zul-Andra). */
        SacredEel(
            verb = "bait",
            tools = listOf(fishing_objs.fishing_rod),
            baits = listOf(fishing_objs.fishing_bait),
            anim = fishing_seqs.human_fishing_casting,
            startMessage = "You cast out your line...",
            missingToolMessage = "You need a fishing rod to catch these fish.",
            missingBaitMessage = "You don't have any bait left.",
            catches = listOf(Catch(fishing_objs.sacred_eel, 87, 105.0, 0, 60, "You catch a sacred eel.")),
        ),
        /** Wiki Raw anglerfish: level 82, 120 xp, rod + sandworms, chart 3/36. */
        Anglerfish(
            verb = "bait",
            tools = listOf(fishing_objs.fishing_rod),
            baits = listOf(fishing_objs.sandworms),
            anim = fishing_seqs.human_fishing_casting,
            startMessage = "You cast out your line...",
            missingToolMessage = "You need a fishing rod to catch these fish.",
            missingBaitMessage = "You need sandworms to catch anglerfish.",
            catches = listOf(Catch(fishing_objs.raw_anglerfish, 82, 120.0, 3, 36, "You catch an anglerfish.")),
        ),
        /** Wiki Raw dark crab: level 85, 130 xp, lobster pot + dark fishing bait, chart 3/40. */
        DarkCrab(
            verb = "cage",
            tools = listOf(fishing_objs.lobster_pot),
            baits = listOf(fishing_objs.dark_fishing_bait),
            anim = fishing_seqs.human_lobster,
            startMessage = "You attempt to catch a dark crab.",
            missingToolMessage = "You need a lobster pot to catch dark crabs.",
            missingBaitMessage = "You need dark fishing bait to catch dark crabs.",
            catches = listOf(Catch(fishing_objs.raw_dark_crab, 85, 130.0, 3, 40, "You catch a dark crab.")),
        ),
        /** OSRS Wiki Raw karambwan: level 65, 50 xp, chart 5/160. */
        Karambwan(
            verb = "fish",
            tools = listOf(fishing_objs.karambwan_vessel_loaded),
            baits = listOf(fishing_objs.raw_karambwanji),
            anim = fishing_seqs.human_lobster,
            startMessage = "You start fishing for karambwan.",
            missingToolMessage = "You need a karambwan vessel loaded with karambwanji to catch karambwan.",
            missingBaitMessage = "You need raw karambwanji to bait your vessel.",
            catches = listOf(Catch(fishing_objs.raw_karambwan, 65, 50.0, 5, 160, "You catch a karambwan.")),
        );

        companion object {
            /**
             * Resolves a spot op into a method using the spot's full op set (OSRS spot kinds:
             * Net/Bait, Lure/Bait, Cage/Harpoon, Big Net/Harpoon, Net/Harpoon (Piscatorius)), plus
             * Use-rod (barbarian) and Fish on karambwan spots (by internal name; other "Fish"
             * spots such as Sailing's are left alone).
             */
            fun resolve(op: String, spotOps: Set<String>, internalName: String): FishingMethod? {
                // Special spot types never fall through to the generic op mapping.
                val special = SPECIAL_SPOTS.entries.firstOrNull { internalName.contains(it.key) }
                if (special != null) {
                    return special.value[op]
                }
                return generic(op, spotOps, internalName)
            }

            /** Internal-name fragment -> op -> method, for spots the generic mapping gets wrong. */
            private val SPECIAL_SPOTS: Map<String, Map<String, FishingMethod>> by lazy {
                mapOf(
                    "karambwanji" to mapOf("net" to Karambwanji, "small net" to Karambwanji),
                    "cavefish" to mapOf("net" to FrogSpawn, "small net" to FrogSpawn, "bait" to CaveEel),
                    "slimey_eel" to mapOf("bait" to SlimyEel),
                    "lavafish" to mapOf("bait" to LavaEel),
                    "morulrek_eels" to mapOf("bait" to InfernalEel),
                    "snakeboss_fishingspot" to mapOf("bait" to SacredEel),
                    "piscariliusfish" to mapOf("bait" to Anglerfish),
                    "_crabs" to mapOf("cage" to DarkCrab),
                    // Jatizso: Net/Harpoon in the cache, a big net + shark spot on the Wiki
                    // ("Fishing spot (big net, harpoon)" lists id 5821).
                    "0_37_59_tuna" to mapOf("net" to BigNet, "big net" to BigNet, "harpoon" to SharkHarpoon),
                )
            }

            private fun generic(op: String, spotOps: Set<String>, internalName: String): FishingMethod? =
                when (op) {
                    "use-rod" -> BarbarianRod
                    "fish" -> if (internalName.contains("karambwan")) Karambwan else null
                    "net",
                    "small net" ->
                        when {
                            // Fishing Guild / Kebos / Isle of Souls "memberfish" spots are Net/Harpoon
                            // in the cache but big net + shark spots in OSRS.
                            internalName.contains("memberfish") -> BigNet
                            "harpoon" in spotOps -> MonkfishNet
                            else -> SmallNet
                        }
                    "bait" -> if ("lure" in spotOps) RiverBait else SeaBait
                    "lure" -> Lure
                    "cage" -> Cage
                    "harpoon" ->
                        if ("big net" in spotOps || internalName.contains("memberfish")) SharkHarpoon
                        else Harpoon
                    "big net" -> BigNet
                    else -> null
                }
        }
    }

    private companion object {
        /** Barbarian Training lesson states (see BarbarianTraining.kt): taught, then task done. */
        const val LESSON_TAUGHT = 1
        const val LESSON_DONE = 2

        /** Fishing Contest's Hemenster spots (map square 41_53), owned by the quest. */
        const val CONTEST_SPOT_PREFIX = "0_41_53_"

        /** Internal-name fragments of spot types not handled by the generic methods (rev 243 audit). */
        val UNSUPPORTED_SPOTS =
            listOf(
                "minnow",
                "camdozaal",
                "tempoross",
                "lanternfish",
                "fairy2_fakefish",
                "aldarin_special",
            )

        val harpoons: List<ObjType>
            get() =
                listOf(
                    fishing_objs.harpoon,
                    fishing_objs.dragon_harpoon,
                    fishing_objs.infernal_harpoon,
                    fishing_objs.crystal_harpoon,
                )
    }
}

/** Rada's blessings 1-4 (Kourend & Kebos Diary rewards), in tier order. */
internal object RadasBlessings : ObjReferences() {
    val tiers =
        listOf(
            find("zeah_blessing_easy"), find("zeah_blessing_medium"),
            find("zeah_blessing_hard"), find("zeah_blessing_elite"),
        )
}

/** Rada's blessing: [BLESSING_STEP] per tier out of [BLESSING_ROLL]. */
private const val BLESSING_ROLL = 100
private const val BLESSING_STEP = 2
