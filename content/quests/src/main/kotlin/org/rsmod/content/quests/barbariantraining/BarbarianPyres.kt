package org.rsmod.content.quests.barbariantraining

import jakarta.inject.Inject
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.config.refs.content
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.craftingLvl
import org.rsmod.api.player.stat.firemakingLvl
import org.rsmod.api.player.tools.carriedTools
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.tools.hasToolOf
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.seq.SeqType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Barbarian pyre ships (Wiki "Funeral pyre (Barbarian)", "Chewed bones", "Mangled bones",
 * "Peaceful barbarian spirit", "Ferocious barbarian spirit"), at the pyre sites
 * (`brut_burned_ground`, "Construct", or logs/bones used on one) by the lake above Baxtorian Falls.
 *
 * Needs Otto's pyre lesson (`brut_craft_ship` >= 1), an axe, a tinderbox or a standard bow, logs
 * (Crafting/Firemaking levels and xp from the Wiki's pyre ship table) and chewed or mangled bones.
 * The log is carved into a boat, the bones laid on it and lit; it floats off and:
 * - chewed bones: a peaceful barbarian spirit ascends and rewards the player (Wiki reward table:
 *   a 1/256 dragon full helm pre-roll, then 128ths). The first one during the lesson completes it
 *   (1 -> 2). With the Firemaking lessons reported (`brut_craft_ship` 3) the next bones buried get
 *   the barbarian bonus (`brut_prayer_total` += the log's count, max 200; BoneBurying.kt).
 * - mangled bones: a ferocious barbarian spirit (level 166, aggressive, gone after ~3 minutes)
 *   attacks; no other pyre is accepted while it lives. It does not count for the lesson.
 *
 * Logs and bones are consumed, and every reward granted, in the tick the boat is lit, so an
 * interruption never loses the bones; the boat, fire and spirit after that are cosmetic.
 */
class BarbarianPyres
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val npcTypes: NpcTypeList,
    private val locRepo: LocRepository,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val aiInteractions: AiPlayerInteractions,
    private val gameRandom: GameRandom,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    /** Pyre sites in use (one boat at a time per site). */
    private val busy = HashSet<CoordGrid>()

    /** Each player's ferocious spirit, while it lives. */
    private val ferocious = HashMap<Int, Npc>()

    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, PyreLocs.site, "Construct") { construct(it, null) }
        for (log in PyreLogs.all) {
            onOpLocU(PyreLocs.site, log.obj) { construct(it.loc, log) }
        }
        for (bones in listOf(PyreObjs.chewed_bones, PyreObjs.mangled_bones)) {
            onOpLocU(PyreLocs.site, bones) { construct(it.loc, null) }
        }
        onEvent<NpcKilledEvent> { ferociousKilled(this) }
    }

    /**
     * The ferocious spirit is pyre-spawned (not in the spawn files the drop-table generator reads),
     * so its Wiki drop table is rolled here: one main-table roll onto the floor for the killer.
     */
    private fun ferociousKilled(event: NpcKilledEvent) {
        if (event.npc.type.id != PyreNpcs.ferocious.id) return
        ferocious.remove(event.hero.uid.packed)
        val drop = FerociousDrops.roll(gameRandom) ?: return
        val count = gameRandom.of(drop.min, drop.max)
        objRepo.add(drop.obj, event.npc.coords, FLOOR_TICKS, event.hero, count)
    }

    private suspend fun ProtectedAccess.construct(site: BoundLocInfo, used: PyreLogs.Log?) {
        if (player.vars[BarbarianVarBits.craft_ship] < BarbarianTraining.LESSON_TAUGHT) {
            mes("Otto has not yet taught you how to build a pyre ship.") // Authored (not Wiki)
            return
        }
        val spirit = ferocious[player.uid.packed]
        if (spirit != null && spirit.isSlotAssigned) {
            // Wiki: "If you attempt to make another one while a barbarian spirit is around, the
            // sacrifice will be declined." Authored (not Wiki) message.
            mes("The spirits decline your sacrifice while a ferocious spirit still roams.")
            return
        }
        val chewed = invTotal(inv, PyreObjs.chewed_bones) > 0
        if (!chewed && invTotal(inv, PyreObjs.mangled_bones) == 0) {
            mes("You need the bones of a barbarian warrior to place on the pyre ship.") // Authored (not Wiki)
            return
        }
        val carried = PyreLogs.all.filter { invTotal(inv, it.obj) > 0 }
        if (carried.isEmpty()) {
            mes("You need some logs to construct a pyre ship.") // Authored (not Wiki)
            return
        }
        val log =
            (used?.takeIf { it in carried } ?: carried.lastOrNull { meetsLevels(it) } ?: carried.first())
        if (!meetsLevels(log)) {
            // Authored (not Wiki).
            mes(
                "You need a Crafting level of ${log.level} and a Firemaking level of ${log.level} " +
                    "to build a pyre ship from these logs."
            )
            return
        }
        if (!player.hasToolOf(objTypes, content.woodcutting_axe)) {
            mes("You need an axe to carve the pyre ship.") // Authored (not Wiki)
            return
        }
        val lighter = lighter()
        if (lighter == null) {
            mes("You need a tinderbox or a bow to light the pyre ship.") // Authored (not Wiki)
            return
        }
        if (!busy.add(site.coords)) {
            mes("Someone is already using this pyre site.") // Authored (not Wiki)
            return
        }
        try {
            burn(site, log, chewed, lighter)
        } finally {
            busy.remove(site.coords)
        }
    }

    private fun ProtectedAccess.meetsLevels(log: PyreLogs.Log): Boolean =
        player.craftingLvl >= log.level && player.firemakingLvl >= log.level

    /** The lighting animation: a tinderbox's, else the first carried bow's (null: neither). */
    private fun ProtectedAccess.lighter(): SeqType? {
        if (player.hasTool(PyreObjs.tinderbox)) return PyreSeqs.createfire
        return PyreObjs.bows.firstOrNull { invTotal(inv, it) > 0 }?.let { PyreSeqs.bowfire }
    }

    private suspend fun ProtectedAccess.burn(
        site: BoundLocInfo,
        log: PyreLogs.Log,
        chewed: Boolean,
        lighter: SeqType,
    ) {
        faceSquare(site.coords)
        anim(carveSeq())
        mes("You carve the logs into a small ship.") // Authored (not Wiki)
        stage(site, PyreLocs.stage1, CARVE_TICKS + REST_TICKS)
        delay(CARVE_TICKS / 2)
        stage(site, PyreLocs.stage2, CARVE_TICKS / 2 + REST_TICKS)
        delay(CARVE_TICKS / 2)
        if (invDel(inv, log.obj).failure) {
            stage(site, PyreLocs.stage3, 1)
            return
        }
        statAdvance(stats.crafting, log.craftXp * xpMods.get(player, stats.crafting))
        stage(site, PyreLocs.stage3, REST_TICKS)
        delay(1)

        // The bones go on and the ship is lit: everything the pyre gives happens in this tick.
        val bones = if (chewed) PyreObjs.chewed_bones else PyreObjs.mangled_bones
        if (invDel(inv, bones).failure) {
            stage(site, PyreLocs.stage3, 1)
            return
        }
        stage(site, PyreLocs.bones, REST_TICKS)
        anim(lighter)
        statAdvance(stats.firemaking, log.fmXp * xpMods.get(player, stats.firemaking))
        if (chewed) laidToRest(log) else angered()
        // Kandarin Elite: "Construct a Pyre ship from Magic Logs." (Wiki: chewed bones, not mangled).
        if (chewed && log.obj.id == PyreLogs.magic.id) diaries.complete(player, DiaryTask.KandarinPyreShip)
        delay(1)
        stage(site, PyreLocs.on_fire, REST_TICKS - 1)
        delay(FIRE_TICKS)
        stage(site, PyreLocs.launched, REST_TICKS - 1 - FIRE_TICKS)
        resetAnim()
    }

    private fun ProtectedAccess.laidToRest(log: PyreLogs.Log) {
        val ship = player.vars[BarbarianVarBits.craft_ship]
        if (ship == BarbarianTraining.LESSON_REPORTED) {
            val total = minOf(MAX_BONUS_BONES, player.vars[BarbarianVarBits.prayer_total] + log.bonusBones)
            VarPlayerIntMapSetter.set(player, BarbarianVarBits.prayer_total, total)
        }
        val spirit = Npc(npcTypes[PyreNpcs.peaceful], spiritTile())
        npcRepo.add(spirit, PEACEFUL_TICKS)
        val reward = PyreRewards.roll(random)
        invAddOrDrop(objRepo, reward.obj, random.of(reward.min, reward.max))
        mes("The ancient barbarian is laid to rest. The spirit leaves you a gift.") // Authored (not Wiki)
        if (ship == BarbarianTraining.LESSON_TAUGHT) {
            VarPlayerIntMapSetter.set(player, BarbarianVarBits.craft_ship, BarbarianTraining.LESSON_DONE)
            mes("You feel you have learned more of barbarian ways. Otto might wish to talk to you more.")
        }
    }

    private fun ProtectedAccess.angered() {
        val npc = Npc(npcTypes[PyreNpcs.ferocious], spiritTile())
        npcRepo.add(npc, FEROCIOUS_TICKS)
        ferocious[player.uid.packed] = npc
        npc.opPlayer2(player, aiInteractions)
        mes("The mangled bones release a ferocious barbarian spirit!") // Authored (not Wiki)
    }

    /** The spirit rises next to the player, between them and the lake. */
    private fun ProtectedAccess.spiritTile(): CoordGrid = coords

    private fun stage(site: BoundLocInfo, type: LocType, duration: Int) {
        locRepo.change(site, type, duration.coerceAtLeast(1))
    }

    /** The carving animation for the player's axe (Wiki animations; bronze for unlisted axes). */
    private fun ProtectedAccess.carveSeq(): SeqType {
        for (obj in player.carriedTools()) {
            PyreAxes.carve.firstOrNull { it.first.id == obj.id }?.let { return it.second }
        }
        return PyreAxeSeqs.bronze
    }

    private companion object {
        const val CARVE_TICKS = 4
        const val FIRE_TICKS = 3
        /** Ticks from the bones until the site is bare again. */
        const val REST_TICKS = 12
        const val PEACEFUL_TICKS = 5
        /** Wiki: the ferocious spirit disappears after "around 3 minutes". */
        const val FEROCIOUS_TICKS = 300
        /** Wiki (Mod Ash): at most 200 stored bonus bones. */
        const val MAX_BONUS_BONES = 200
        const val FLOOR_TICKS = 200
    }
}

/** Wiki "Funeral pyre (Barbarian)" pyre ship table (Crafting and Firemaking share the level). */
internal object PyreLogs : ObjReferences() {
    val magic = find("magic_logs")
    class Log(val obj: ObjType, val level: Int, val craftXp: Double, val fmXp: Double, val bonusBones: Int)

    /** Lowest to highest. */
    val all: List<Log> =
        listOf(
            Log(find("logs"), 11, 10.0, 40.0, 1),
            Log(find("achey_tree_logs"), 11, 10.0, 40.0, 1),
            Log(find("oak_logs"), 25, 15.0, 60.0, 2),
            Log(find("willow_logs"), 40, 22.5, 90.0, 2),
            Log(find("teak_logs"), 45, 26.2, 105.0, 3),
            Log(find("arctic_pine_log"), 52, 31.2, 125.0, 3),
            Log(find("maple_logs"), 55, 33.7, 135.0, 3),
            Log(find("mahogany_logs"), 60, 39.3, 157.5, 4),
            Log(find("yew_logs"), 70, 50.6, 202.5, 4),
            Log(find("camphor_logs"), 76, 61.2, 245.0, 4),
            Log(magic, 85, 75.9, 303.8, 5),
            Log(find("ironwood_logs"), 90, 80.0, 320.0, 5),
            Log(find("redwood_logs"), 95, 87.0, 350.0, 5),
            Log(find("rosewood_logs"), 97, 105.0, 420.0, 5),
        )
}

/** Wiki "Chewed bones" rewards: a 1/256 dragon full helm pre-roll, then a 128-weight table. */
internal object PyreRewards : ObjReferences() {
    class Reward(val obj: ObjType, val min: Int, val max: Int, val weight: Int)

    private val helm = Reward(find("brut_dragon_full_helm"), 1, 1, 1)

    private val table: List<Reward> =
        listOf(
            // Potions.
            Reward(find("cert_ranarrvial"), 2, 2, 8),
            Reward(find("brutal_2dose2antipoison"), 1, 1, 4),
            Reward(find("brutal_1dose1antidragon"), 1, 1, 4),
            Reward(find("brutal_2dose1antidragon"), 1, 1, 4),
            Reward(find("brutal_2dosefisherspotion"), 1, 1, 4),
            Reward(find("brutal_1doseprayerrestore"), 1, 1, 4),
            Reward(find("brutal_2doseprayerrestore"), 1, 1, 4),
            Reward(find("brutal_1dose2attack"), 1, 1, 4),
            Reward(find("brutal_2dose2attack"), 1, 1, 4),
            Reward(find("brutal_1dose2strength"), 1, 1, 4),
            Reward(find("brutal_2dose2strength"), 1, 1, 4),
            Reward(find("brutal_1dose2defense"), 1, 1, 4),
            Reward(find("brutal_2dose2defense"), 1, 1, 4),
            // Ammunition.
            Reward(find("deathrune"), 8, 15, 18),
            Reward(find("bloodrune"), 4, 7, 10),
            Reward(find("xbows_crossbow_bolts_silver"), 5, 5, 6),
            Reward(find("rune_arrow"), 10, 10, 6),
            Reward(find("xbows_crossbow_bolts_runite"), 10, 10, 6),
            // Other.
            Reward(find("cert_diamond"), 2, 2, 8),
            Reward(find("xbows_grapple_tip_bolt_mithril"), 2, 2, 6),
            Reward(find("adamant_dart_p"), 20, 20, 6),
            Reward(find("adamant_knife"), 20, 20, 6),
        )

    fun roll(random: GameRandom): Reward {
        if (random.of(1, HELM_RATE) == 1) return helm
        var pick = random.of(0, TABLE_WEIGHT - 1)
        for (reward in table) {
            pick -= reward.weight
            if (pick < 0) return reward
        }
        return table.last()
    }

    private const val HELM_RATE = 256
    private const val TABLE_WEIGHT = 128
}

/**
 * Wiki "Ferocious barbarian spirit" drops (128ths). Not rolled (authored gap): its herb and gem
 * drop-table slots (18/128 with nothing) and the elite clue step's casket.
 */
internal object FerociousDrops : ObjReferences() {
    private val table: List<PyreRewards.Reward> =
        listOf(
            PyreRewards.Reward(find("mithril_mace"), 1, 1, 5),
            PyreRewards.Reward(find("adamant_mace"), 1, 1, 4),
            PyreRewards.Reward(find("rune_mace"), 1, 1, 1),
            PyreRewards.Reward(find("brut_mithril_spear"), 1, 1, 2),
            PyreRewards.Reward(find("adamant_knife"), 20, 20, 4),
            PyreRewards.Reward(find("adamant_dart_p"), 20, 20, 4),
            PyreRewards.Reward(find("rune_arrow"), 10, 10, 4),
            PyreRewards.Reward(find("xbows_crossbow_bolts_runite"), 10, 10, 4),
            PyreRewards.Reward(find("deathrune"), 5, 9, 8),
            PyreRewards.Reward(find("ranarr_seed"), 1, 1, 5),
            PyreRewards.Reward(find("brutal_1doseprayerrestore"), 1, 1, 16),
            PyreRewards.Reward(find("brutal_2doseprayerrestore"), 1, 1, 8),
            PyreRewards.Reward(find("brutal_1dose2strength"), 1, 1, 2),
            PyreRewards.Reward(find("brutal_2dose2strength"), 1, 1, 2),
            PyreRewards.Reward(find("brutal_1dose2attack"), 1, 1, 2),
            PyreRewards.Reward(find("brutal_2dose2attack"), 1, 1, 3),
            PyreRewards.Reward(find("brutal_1dose2defense"), 1, 1, 2),
            PyreRewards.Reward(find("brutal_2dose2defense"), 1, 1, 3),
            PyreRewards.Reward(find("brutal_1dose1antidragon"), 1, 1, 4),
            PyreRewards.Reward(find("brutal_2dose1antidragon"), 1, 1, 4),
            PyreRewards.Reward(find("brutal_2dose2antipoison"), 1, 1, 1),
            PyreRewards.Reward(find("brutal_2dosefisherspotion"), 1, 1, 1),
            PyreRewards.Reward(find("yew_logs"), 3, 3, 2),
            PyreRewards.Reward(find("cert_steel_bar"), 2, 2, 2),
            PyreRewards.Reward(find("cert_mithril_bar"), 2, 2, 2),
            PyreRewards.Reward(find("cert_adamantite_bar"), 1, 1, 1),
            PyreRewards.Reward(find("cert_runite_bar"), 1, 1, 1),
            PyreRewards.Reward(find("cert_big_bones"), 10, 10, 7),
            PyreRewards.Reward(find("shark"), 3, 3, 6),
        )

    /** One roll; `null` for the empty remainder. */
    fun roll(random: GameRandom): PyreRewards.Reward? {
        var pick = random.of(0, 127)
        for (drop in table) {
            pick -= drop.weight
            if (pick < 0) return drop
        }
        return null
    }
}

internal object PyreObjs : ObjReferences() {
    val chewed_bones = find("brut_barbarian_bones")
    val mangled_bones = find("brut_barbarian_bones_bad")
    val tinderbox = find("tinderbox")

    /** Wiki: any standard bow lights a pyre ship (the bows that light logs). */
    val bows =
        listOf(
            find("shortbow"),
            find("longbow"),
            find("oak_shortbow"),
            find("oak_longbow"),
            find("willow_shortbow"),
            find("willow_longbow"),
            find("maple_shortbow"),
            find("maple_longbow"),
            find("yew_shortbow"),
            find("yew_longbow"),
            find("magic_shortbow"),
            find("magic_longbow"),
        )
}

internal object PyreLocs : LocReferences() {
    val site = find("brut_burned_ground")
    val stage1 = find("brut_pyre_boat_station_stage1")
    val stage2 = find("brut_pyre_boat_station_stage2")
    val stage3 = find("brut_pyre_boat_station_stage3")
    val bones = find("brut_pyre_boat_station_stage3_bones")
    val on_fire = find("brut_pyre_boat_station_on_fire")
    val launched = find("brut_pyre_boat_station_launched")
}

internal object PyreNpcs : NpcReferences() {
    val peaceful = find("brut_ascending_spirit")
    val ferocious = find("brut_angry_spirit_bad")
}

internal object PyreSeqs : SeqReferences() {
    val createfire = find("human_createfire")
    val bowfire = find("brut_player_firemaking_shortbow")
}

/** Axes and their pyre-carving animation (Wiki: any woodcutting axe). */
internal object PyreAxes : ObjReferences() {
    private val seqs = PyreAxeSeqs

    val carve: List<Pair<ObjType, SeqType>> =
        listOf(
            find("bronze_axe") to seqs.bronze,
            find("iron_axe") to seqs.iron,
            find("steel_axe") to seqs.steel,
            find("black_axe") to seqs.black,
            find("mithril_axe") to seqs.mithril,
            find("adamant_axe") to seqs.adamant,
            find("rune_axe") to seqs.rune,
            find("dragon_axe") to seqs.dragon,
        )
}

internal object PyreAxeSeqs : SeqReferences() {
    val bronze = find("brut_human_canoeing_carve_bronze_axe")
    val iron = find("brut_human_canoeing_carve_iron_axe")
    val steel = find("brut_human_canoeing_carve_steel_axe")
    val black = find("brut_human_canoeing_carve_black_axe")
    val mithril = find("brut_human_canoeing_carve_mithril_axe")
    val adamant = find("brut_human_canoeing_carve_adamant_axe")
    val rune = find("brut_human_canoeing_carve_rune_axe")
    val dragon = find("brut_human_canoeing_carve_dragon_axe")
}
