package org.rsmod.content.skills.farming

import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.combat.manager.MagicRuneManager.CastResult
import org.rsmod.api.random.GameRandom
import org.rsmod.api.spells.MagicSpellRegistry
import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import kotlin.math.abs
import kotlin.math.max
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.player.events.interact.LocEvents
import org.rsmod.api.player.events.interact.LocUEvents
import org.rsmod.api.player.features.invAddGathered
import org.rsmod.api.player.features.invAddGatheredOrDrop
import org.rsmod.api.player.features.invFullForGathering
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.righthand
import org.rsmod.api.player.stat.farmingLvl
import org.rsmod.api.player.stat.woodcuttingLvl
import org.rsmod.api.player.tools.hasTool
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.isLocOpBound
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpLoc2
import org.rsmod.api.script.onOpLoc3
import org.rsmod.api.script.onOpLoc4
import org.rsmod.api.script.onOpLoc5
import org.rsmod.api.script.onOpLocT
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc2
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpc4
import org.rsmod.api.script.onOpNpc5
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.stats.levelmod.InvisibleLevels
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.interfaces.skill.guides.SkillGuideIds
import org.rsmod.content.interfaces.skill.guides.openSkillGuide
import org.rsmod.content.skills.farming.FarmingData.Bin
import org.rsmod.content.skills.farming.FarmingData.Crop
import org.rsmod.content.skills.farming.FarmingData.Kind
import org.rsmod.content.skills.farming.FarmingData.Patch
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting.Companion.axeWoodcuttingAnim
import org.rsmod.content.skills.woodcutting.scripts.Woodcutting.Companion.treeXp
import org.rsmod.events.EventBus
import org.rsmod.game.MapClock
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.enums.EnumTypeList
import org.rsmod.game.type.loc.LocType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.loc.UnpackedLocType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Farming: allotments, herbs, flowers and compost bins at Falador, Catherby, Ardougne and Port
 * Phasmatys; oak/willow tree patches (Taverley, Falador, Varrock, Lumbridge, Gnome Stronghold);
 * low-tier hops (Yanille, Seers', Lumbridge, McGrubor's Wood).
 *
 * Each patch's state is saved in two varps (`farming_<patch>_state` / `_time`); growth is real
 * time (Wiki minutes per growth cycle, counted from planting, also while logged out). The client
 * draws patches from the shared `farming_transmit_*` varbits, which are rewritten for whichever
 * farming area the player is in (on login and every few seconds).
 *
 * - Rake weeds (4 xp and a weeds item per stage), compost/supercompost (+1/+2 harvest lives),
 *   plant with a seed dibber, water allotments/flowers (visual only: disease is off for them, as
 *   the Wiki gives no allotment/flower rate and no watering factor), harvest
 *   with Wiki save-a-life chances (flowers give a fixed amount), clear with a spade.
 * - Trees: plant a sapling with a spade, Check-health when grown (Wiki xp), then chop for logs
 *   (axe + Woodcutting level) until it becomes a stump, which regrows; a spade clears it.
 * - Compost bins: fill with 15 compostables, close, wait for it to rot, open, take buckets.
 * - Tool leprechauns note produce, and store tools, a watering can, buckets and compost.
 * - Barbarian Training (Otto, content/quests barbariantraining): once taught, seeds plant without a
 *   dibber (`brut_farming_planting`; the first success completes the lesson) and a sapling's empty
 *   pot is smashed (`brut_farming_smashing`; afterwards while `brut_smash_pots_automatically`).
 * - Farming Guild redwood (Farming 90; Wiki "Redwood tree (Farming)"): 19 base locs on one patch
 *   across three floors; Check-health, then Cut on its four level-1 sides (each side cuts out
 *   1/11 per log, back after 200 ticks); Alexandra protects it (6 dragonfruit) or removes it (2,000
 *   coins); a spade won't clear it once grown. Known gap: no bird nests from it (Wiki "Bird nest":
 *   "Randomly dropped while Woodcutting"), as with every farmed-tree chop here; the nest table is
 *   internal to the woodcutting module.
 * - Farming Guild anima patch (Farming 76; attas/iasor/kronos): one plant at a time (one patch),
 *   8 x 640 min then dead; attas's and iasor's effects are live (see [animaAlive]).
 * - Disease (Wiki "Disease (Farming)", [advanceDisease]): live for herbs, fruit trees, maple and
 *   magic (the crops with a Wiki rate); off for every other crop.
 *
 * Not yet: weed regrowth, higher tiers. Saplings: [Seedlings].
 */
class Farming
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
    private val spells: MagicSpellRegistry,
    private val runes: MagicRuneManager,
    private val random: GameRandom,
    private val enumTypes: EnumTypeList,
    private val invisibleLvls: InvisibleLevels,
    /** The map clock (the redwood sides' respawn); not `mapClock`, which ProtectedAccess shadows. */
    private val clock: MapClock,
) : PluginScript() {
    private val logger = InlineLogger()

    /** Every base loc of every patch (the redwood has 19) -> its patch. */
    private val patchesByLoc by lazy {
        FarmingData.patches
            .flatMap { patch -> patch.locs.map { FarmingLocs.byName.getValue(it).id to patch } }
            .toMap()
    }

    /** The redwood's four Cut side locs -> their bit in the cut-out mask. */
    private val redwoodSideByLoc by lazy {
        FarmingData.REDWOOD_SIDE_LOCS.withIndex().associate { (bit, name) -> FarmingLocs.byName.getValue(name).id to bit }
    }

    private val binsByLoc by lazy {
        FarmingData.bins.associateBy { FarmingLocs.byName.getValue(it.loc).id }
    }

    override fun ScriptContext.startup() {
        var childOps = 0
        val children = HashSet<Int>()
        for (patch in FarmingData.patches) {
            for (name in patch.locs) {
                val base = FarmingLocs.byName.getValue(name)
                bindItems(patch, base)
                for (child in locTypes[base].multiLoc) {
                    val id = child.toInt() and 0xFFFF
                    if (id == 0xFFFF || !children.add(id)) continue
                    childOps += bindChildOps(locTypes[id] ?: continue)
                }
            }
        }
        // Disease ops ("Cure", "Prune") only where a crop can turn diseased: on any other patch the
        // diseased stage locs never show.
        val diseaseChildren = HashSet<Int>()
        for (patch in FarmingData.patches.filter { FarmingData.diseaseReachable(it) }) {
            for (name in patch.locs) {
                for (child in locTypes[FarmingLocs.byName.getValue(name)].multiLoc) {
                    val id = child.toInt() and 0xFFFF
                    if (id == 0xFFFF || !diseaseChildren.add(id)) continue
                    childOps += bindChildOps(locTypes[id] ?: continue) { it in DISEASE_OPS }
                }
            }
        }
        for (bin in FarmingData.bins) {
            val base = FarmingLocs.byName.getValue(bin.loc)
            for (name in FarmingData.compostables) {
                onOpLocU(base, FarmingObjs.byName.getValue(name)) { fillBin(bin, it.objType.id, superItem = false) }
            }
            for (name in FarmingData.supercompostables) {
                onOpLocU(base, FarmingObjs.byName.getValue(name)) { fillBin(bin, it.objType.id, superItem = true) }
            }
            onOpLocU(base, FarmingObjs.bucket) { takeCompost(it.loc, bin, 0) }
            // Wiki "Cure Plant" trivia: cast on a compost bin, "Bins don't often get diseased."
            onOpLocT(base, CurePlantComps.spell) { mes("Bins don't often get diseased.") }
            for ((index, potion) in FarmingObjs.compost_potions.withIndex()) {
                val next = FarmingObjs.compost_potions.getOrNull(index - 1) ?: FarmingObjs.vial
                onOpLocU(base, potion) { compostPotion(bin, potion, next) }
            }
            for (child in locTypes[base].multiLoc) {
                val id = child.toInt() and 0xFFFF
                if (id == 0xFFFF || !children.add(id)) continue
                childOps += bindChildOps(locTypes[id] ?: continue)
            }
        }
        val leprechaunOps = npcTypes[FarmingNpcs.leprechaun].op.map { it?.trim()?.lowercase() }
        for (label in listOf("talk-to", "exchange")) {
            when (leprechaunOps.indexOf(label) + 1) {
                1 -> if (!isNpcOpBound(FarmingNpcs.leprechaun, 1)) onOpNpc1(FarmingNpcs.leprechaun) { toolStore(it.npc) }
                2 -> if (!isNpcOpBound(FarmingNpcs.leprechaun, 2)) onOpNpc2(FarmingNpcs.leprechaun) { toolStore(it.npc) }
                3 -> if (!isNpcOpBound(FarmingNpcs.leprechaun, 3)) onOpNpc3(FarmingNpcs.leprechaun) { toolStore(it.npc) }
                4 -> if (!isNpcOpBound(FarmingNpcs.leprechaun, 4)) onOpNpc4(FarmingNpcs.leprechaun) { toolStore(it.npc) }
                5 -> if (!isNpcOpBound(FarmingNpcs.leprechaun, 5)) onOpNpc5(FarmingNpcs.leprechaun) { toolStore(it.npc) }
            }
        }
        val notable = FarmingData.crops.filter { it.kind !in FarmingData.unnotedKinds }.map { it.produce }
        for (produce in notable.distinct()) {
            val obj = FarmingObjs.byName.getValue(produce)
            onOpNpcU(FarmingNpcs.leprechaun, obj) { noteProduce(it.objType.id) }
        }
        // Gardeners: "Pay" (and "Pay (north)/(south)") protect a planted patch for the Wiki fee.
        for (gardener in FarmingNpcs.gardeners) {
            for ((index, text) in npcTypes[gardener].op.withIndex()) {
                if (text?.startsWith("Pay", ignoreCase = true) != true) continue
                val op = index + 1
                val which = if (text.contains("south", ignoreCase = true)) 1 else 0
                if (isNpcOpBound(gardener, op)) continue
                when (op) {
                    1 -> onOpNpc1(gardener) { pay(it.npc, which) }
                    2 -> onOpNpc2(gardener) { pay(it.npc, which) }
                    3 -> onOpNpc3(gardener) { pay(it.npc, which) }
                    4 -> onOpNpc4(gardener) { pay(it.npc, which) }
                    5 -> onOpNpc5(gardener) { pay(it.npc, which) }
                }
            }
        }
        // Alexandra's "Pay (Redwood tree)" (Wiki Transcript:Alexandra, "Pay (Redwood tree) option").
        val alexandra = RedwoodNpcs.alexandra
        for ((index, text) in npcTypes[alexandra].op.withIndex()) {
            if (text?.startsWith("Pay", ignoreCase = true) != true || isNpcOpBound(alexandra, index + 1)) continue
            when (index + 1) {
                1 -> onOpNpc1(alexandra) { payAlexandra(it.npc) }
                2 -> onOpNpc2(alexandra) { payAlexandra(it.npc) }
                3 -> onOpNpc3(alexandra) { payAlexandra(it.npc) }
                4 -> onOpNpc4(alexandra) { payAlexandra(it.npc) }
                5 -> onOpNpc5(alexandra) { payAlexandra(it.npc) }
            }
        }
        bindKeldaPatch()
        bindScarecrowBuild()
        bindUltracompost()
        onPlayerLogin { refresh(player) }
        onPlayerSoftTimer(FarmingTimers.refresh) { refresh(player) }
        installHooks()
        logger.info {
            "Farming: ${FarmingData.patches.size} patches, ${FarmingData.bins.size} bins, " +
                "${children.size} stage locs " +
                "($childOps ops), ${FarmingData.crops.size} crops."
        }
    }

    /* Registration */

    /** Quest hooks ([FarmingHooks]): read a patch by key, refresh on demand. */
    private fun installHooks() {
        val byKey = FarmingData.patches.associateBy { it.key }
        FarmingHooks.cropReader = { player, key -> byKey[key]?.let { player.state(it).crop?.key } }
        FarmingHooks.grownReader = { player, key ->
            val patch = byKey[key]
            val crop = patch?.let { player.state(it).crop }
            patch != null && crop != null && player.isGrown(patch, crop)
        }
        FarmingHooks.refresher = { refresh(it) }
    }

    private fun ScriptContext.bindItems(patch: Patch, base: LocType) {
        if (patch.kind == Kind.Flower) onOpLocU(base, ScarecrowObjs.scarecrow) { if (vetoed(patch)) return@onOpLocU; placeScarecrow(patch) }
        onOpLocU(base, FarmingObjs.rake) { if (vetoed(patch)) return@onOpLocU; rake(it.loc, patch, opIndex(it.type, "rake")) }
        // Disease is brought up to now before acting (the refresh can be REFRESH_TICKS stale).
        onOpLocU(base, FarmingObjs.spade) {
            if (vetoed(patch)) return@onOpLocU
            player.advanceDisease(patch)
            clear(patch)
        }
        onOpLocU(base, FarmingObjs.compost) {
            if (vetoed(patch)) return@onOpLocU
            player.advanceDisease(patch)
            compost(patch, supercompost = false)
        }
        onOpLocU(base, FarmingObjs.supercompost) {
            if (vetoed(patch)) return@onOpLocU
            player.advanceDisease(patch)
            compost(patch, supercompost = true)
        }
        onOpLocT(base, FertileSoilComps.spell) {
            if (vetoed(patch)) return@onOpLocT
            player.advanceDisease(patch)
            fertileSoil(patch)
        }
        onOpLocT(base, CurePlantComps.spell) { if (vetoed(patch)) return@onOpLocT; curePlantSpell(patch) }
        if (!isLocUBound(base, DiseaseObjs.plant_cure)) {
            onOpLocU(base, DiseaseObjs.plant_cure) { if (vetoed(patch)) return@onOpLocU; plantCure(patch) }
        }
        if (patch.kind in FarmingData.pruneKinds && patch.kind != Kind.Tree) {
            // Trees: the secateurs binding below also cuts willow branches (and prunes first).
            for (tool in listOf(FarmingObjs.secateurs, FarmingObjs.magic_secateurs)) {
                if (!isLocUBound(base, tool)) {
                    onOpLocU(base, tool) { if (vetoed(patch)) return@onOpLocU; prune(patch) }
                }
            }
        }
        onOpLocU(base, SeedlingObjs.empty_pot) { if (vetoed(patch)) return@onOpLocU; fillPot(patch) }
        if (patch.kind.wateredOffset > 0) {
            for (can in FarmingObjs.watering_cans.drop(1)) {
                onOpLocU(base, can) { if (vetoed(patch)) return@onOpLocU; water(patch, it.objType.id) }
            }
        }
        for (crop in FarmingData.crops.filter { it.kind == patch.kind }) {
            onOpLocU(base, FarmingObjs.byName.getValue(crop.seed)) { if (vetoed(patch)) return@onOpLocU; plant(patch, crop) }
        }
        if (patch.kind == Kind.Tree) {
            val willow = FarmingData.crops.first { it.kind == Kind.Tree && it.key == "willow" }
            if (!isLocUBound(base, FarmingObjs.auguste_sapling)) {
                onOpLocU(base, FarmingObjs.auguste_sapling) {
                    if (vetoed(patch)) return@onOpLocU
                    plant(patch, willow, seedObj = FarmingObjs.auguste_sapling, auguste = true)
                }
            }
            if (!isLocUBound(base, FarmingObjs.secateurs)) {
                onOpLocU(base, FarmingObjs.secateurs) { if (vetoed(patch)) return@onOpLocU; cutBranches(patch) }
            }
            if (!isLocUBound(base, FarmingObjs.magic_secateurs)) {
                onOpLocU(base, FarmingObjs.magic_secateurs) { if (vetoed(patch)) return@onOpLocU; cutBranches(patch) }
            }
        }
    }

    private suspend fun ProtectedAccess.vetoed(patch: Patch): Boolean =
        with(FarmingHooks) { vetoesPatch(patch.key) }

    private fun ScriptContext.isLocUBound(loc: LocType, obj: ObjType): Boolean =
        eventBus.isClaimed(LocUEvents.Op::class.java, EventBus.composeLongKey(loc.id, obj.id))

    /** Child (stage) locs are shared by every patch of a kind; the event's base loc picks it. */
    private fun ScriptContext.bindChildOps(
        type: UnpackedLocType,
        takes: (String) -> Boolean = { it in PATCH_OPS || it.startsWith("pick") },
    ): Int {
        var bound = 0
        for ((index, text) in type.op.withIndex()) {
            val label = text?.trim()?.lowercase() ?: continue
            if (!takes(label)) continue
            val op = index + 1
            val event =
                when (op) {
                    1 -> LocEvents.Op1::class.java
                    2 -> LocEvents.Op2::class.java
                    3 -> LocEvents.Op3::class.java
                    4 -> LocEvents.Op4::class.java
                    else -> LocEvents.Op5::class.java
                }
            if (eventBus.isClaimed(event, type.id)) continue
            when (op) {
                1 -> if (!isLocOpBound(type, 1)) onOpLoc1(type) { if (!vetoedAt(it.loc)) patchOp(it.loc, label, op) }
                2 -> if (!isLocOpBound(type, 2)) onOpLoc2(type) { if (!vetoedAt(it.loc)) patchOp(it.loc, label, op) }
                3 -> if (!isLocOpBound(type, 3)) onOpLoc3(type) { if (!vetoedAt(it.loc)) patchOp(it.loc, label, op) }
                4 -> if (!isLocOpBound(type, 4)) onOpLoc4(type) { if (!vetoedAt(it.loc)) patchOp(it.loc, label, op) }
                5 -> if (!isLocOpBound(type, 5)) onOpLoc5(type) { if (!vetoedAt(it.loc)) patchOp(it.loc, label, op) }
            }
            bound++
        }
        return bound
    }

    private suspend fun ProtectedAccess.vetoedAt(loc: BoundLocInfo): Boolean =
        patchesByLoc[loc.id]?.let { vetoed(it) } ?: false

    private fun ProtectedAccess.patchOp(loc: BoundLocInfo, label: String, op: Int) {
        val bin = binsByLoc[loc.id]
        if (bin != null) {
            when (label) {
                "close" -> closeBin(bin)
                "open" -> openBin(bin)
                "take" -> takeCompost(loc, bin, op)
                "dump" -> dumpBin(bin)
            }
            return
        }
        val patch = patchesByLoc[loc.id] ?: return
        // Act on the patch as it is now (a cycle may have ended since the last refresh).
        player.advanceDisease(patch)
        when (label) {
            "rake" -> rake(loc, patch, op)
            "harvest",
            "pick" -> harvest(loc, patch, op)
            "check-health" -> checkHealth(patch)
            "chop",
            "chop down",
            "chop-down",
            "cut" -> chop(loc, patch, op)
            "clear" -> clear(patch)
            "cure" -> plantCure(patch)
            "prune" -> prune(patch)
            "inspect" -> if (patch.kind == Kind.Anima) inspectAnima(patch) else inspect(patch)
            "guide" -> openSkillGuide(SkillGuideIds.FARMING, guideTab(patch.kind))
            else -> if (label.startsWith("pick")) harvest(loc, patch, op)
        }
    }

    /* Patch state: [state varp] bits 0-1 weeds (3 = clear), 2-7 crop (index + 1), 8-9 compost,
     * 10 watered (trees: health checked), 11-14 harvest lives, 15 tree stump, 16 protected, 17 a
     * scarecrow stands in the (flower) patch; [time varp] minute
     * the crop was planted (trees, once checked: minute the tree was cut down; the checked redwood:
     * the sides' respawn base tick, see [redwoodCutSides]).
     * Disease (Wiki "Disease (Farming)"; bits that older saves hold as 0 = healthy, never rolled):
     * 18 diseased, 19 dead, 20-23 the stage it caught disease at (frozen there), 24-27 the last
     * stage whose end-of-cycle disease roll is done (so a roll is never made twice), 28 disease
     * tracked: set when planted from this build on, so a crop already in an older save is never
     * rolled for retroactively (it grows on healthy, as it was saved). */

    private class State(
        var weeds: Int,
        var crop: Crop?,
        var compost: Int,
        var watered: Boolean,
        var lives: Int,
        var stump: Boolean = false,
        var protected: Boolean = false,
        var scarecrow: Boolean = false,
        var diseased: Boolean = false,
        var dead: Boolean = false,
        var diseaseStage: Int = 0,
        var rolledStage: Int = 0,
        var tracked: Boolean = false,
    ) {
        fun pack(): Int =
            (weeds and 3) or
                ((crop?.let { FarmingData.crops.indexOf(it) + 1 } ?: 0) shl 2) or
                ((compost and 3) shl 8) or
                ((if (watered) 1 else 0) shl 10) or
                ((lives and 15) shl 11) or
                ((if (stump) 1 else 0) shl 15) or
                ((if (protected) 1 else 0) shl 16) or
                ((if (scarecrow) 1 else 0) shl 17) or
                ((if (diseased) 1 else 0) shl 18) or
                ((if (dead) 1 else 0) shl 19) or
                ((diseaseStage and 15) shl 20) or
                ((rolledStage and 15) shl 24) or
                ((if (tracked) 1 else 0) shl 28)

        /** A fresh planting: no disease, nothing rolled, rolls from now on. */
        fun startDisease() {
            diseased = false
            dead = false
            diseaseStage = 0
            rolledStage = 0
            tracked = true
        }
    }

    private fun unpack(value: Int): State =
        State(
            weeds = value and 3,
            crop = FarmingData.crops.getOrNull(((value shr 2) and 63) - 1),
            compost = (value shr 8) and 3,
            watered = (value shr 10) and 1 == 1,
            lives = (value shr 11) and 15,
            stump = (value shr 15) and 1 == 1,
            protected = (value shr 16) and 1 == 1,
            scarecrow = (value shr 17) and 1 == 1,
            diseased = (value shr 18) and 1 == 1,
            dead = (value shr 19) and 1 == 1,
            diseaseStage = (value shr 20) and 15,
            rolledStage = (value shr 24) and 15,
            tracked = (value shr 28) and 1 == 1,
        )

    private fun Player.state(patch: Patch): State =
        unpack(vars[FarmingVarps.byName.getValue(patch.stateVarp)])

    private fun Player.planted(patch: Patch): Int =
        vars[FarmingVarps.byName.getValue(patch.timeVarp)]

    private fun Player.save(patch: Patch, state: State, planted: Int? = null) {
        val stateVarp = FarmingVarps.byName.getValue(patch.stateVarp)
        VarPlayerIntMapSetter.set(this, stateVarp, state.pack())
        if (planted != null) {
            VarPlayerIntMapSetter.set(this, FarmingVarps.byName.getValue(patch.timeVarp), planted)
        }
        refresh(this)
    }

    private fun nowMinutes(): Int = FarmingClock.nowMinutes()

    /**
     * Growth cycles completed (capped at the crop's cycles = fully grown). A diseased or dead crop
     * stays at the stage it caught disease at (Wiki: "the crop stops growing").
     */
    private fun Player.stage(patch: Patch, crop: Crop): Int {
        val state = state(patch)
        if (state.diseased || state.dead) return state.diseaseStage
        return elapsedCycles(patch, crop)
    }

    /** Cycles since planting, as if healthy (capped at fully grown). */
    private fun Player.elapsedCycles(patch: Patch, crop: Crop): Int =
        (max(0, nowMinutes() - planted(patch)) / crop.minutesPerCycle).coerceAtMost(crop.cycles)

    /**
     * Brings [patch]'s disease up to now, offline time included: one roll (the seeded game random)
     * for each growing stage whose cycle has ended since the last roll, then death. Saved without
     * a client refresh (the caller refreshes).
     *
     * Wiki "Disease (Farming)": "When a healthy crop ends a growth cycle, there is a chance it may
     * become diseased"; compost/supercompost/ultracompost lower the chance (the table); a farmer
     * paid to watch the patch ([State.protected]) prevents it; listed patches are immune.
     * Death: a crop left uncured dies when its diseased cycle ends, this server's reading of "may
     * die at the end of the diseased cycle if left uncured" (no odds are given, so it always dies).
     * The diseased cycle starts as the cycle that turned it diseased ends and lasts one growth tick
     * tier slower than the crop's (Wiki: "The cycle length of a diseased crop will tend to become
     * one tier slower than if it were healthy", Mod Ash 3 February 2023).
     */
    private fun Player.advanceDisease(patch: Patch) {
        val state = state(patch)
        val crop = state.crop ?: return
        val spec = FarmingData.disease[crop.key] ?: return
        if (!state.tracked || state.dead || state.stump || state.watered) return
        val elapsed = elapsedCycles(patch, crop)
        var changed = false
        if (!state.diseased && !diseaseFree(patch, state)) {
            val from = max(state.rolledStage + 1, spec.stages.first)
            // A stage's roll comes when its cycle has ended (elapsed > stage).
            val to = minOf(spec.stages.last, elapsed - 1)
            for (stage in from..to) {
                state.rolledStage = stage
                changed = true
                val base = spec.chances[state.compost.coerceIn(0, spec.chances.lastIndex)]
                // A living iasor counts as it is now, also for rolls of offline cycles (a reading:
                // the plant's life is not tracked per cycle).
                val chance = if (animaAlive("iasor")) FarmingData.iasorChance(base) else base
                if (random.of(DISEASE_ROLL) < chance) {
                    state.diseased = true
                    state.diseaseStage = stage
                    break
                }
            }
        }
        val diseasedFrom = (state.diseaseStage + 1) * crop.minutesPerCycle
        val diesAt = diseasedFrom + FarmingData.diseasedCycleMinutes(crop.minutesPerCycle)
        if (state.diseased && nowMinutes() - planted(patch) >= diesAt) {
            state.diseased = false
            state.dead = true
            changed = true
        }
        if (changed) {
            VarPlayerIntMapSetter.set(this, FarmingVarps.byName.getValue(patch.stateVarp), state.pack())
        }
    }

    /** Wiki "Eliminating disease risk": a paid farmer, the immune patches, Falador Park (elite). */
    private fun Player.diseaseFree(patch: Patch, state: State): Boolean =
        state.protected ||
            patch.key in FarmingData.diseaseFreePatches ||
            (patch.key == FarmingData.FALADOR_PARK_TREE && diaries.claimed(this, DiaryRegion.Falador, DiaryTier.Elite))

    private fun Player.isGrown(patch: Patch, crop: Crop): Boolean =
        (crop.kind in TREE_LIKE && state(patch).watered) || stage(patch, crop) >= crop.cycles

    /** Fruit/berries now on a health-checked fruit kind: stored count + regrowth since [planted]. */
    private fun Player.fruits(patch: Patch, state: State, crop: Crop): Int {
        // Wiki "Celastrus tree": "Regrow: No".
        if (crop.kind == Kind.Celastrus) return state.lives.coerceIn(0, crop.maxFruit)
        val regrown = max(0, nowMinutes() - planted(patch)) / max(1, crop.regrowMinutes)
        return (state.lives + regrown).coerceAtMost(crop.maxFruit)
    }

    /** A cut-down tree stays a stump for [FarmingData.STUMP_MINUTES], then regrows. */
    private fun Player.isStump(patch: Patch, state: State): Boolean =
        state.stump && nowMinutes() - planted(patch) < FarmingData.STUMP_MINUTES

    private fun Player.displayValue(patch: Patch): Int {
        val state = state(patch)
        if (state.scarecrow) return SCARECROW_VALUE
        val crop = state.crop ?: return state.weeds
        val disease = FarmingData.disease[crop.key]
        if (disease != null && (state.diseased || state.dead)) {
            val base = if (state.dead) disease.deadValue else disease.diseasedValue
            return base + state.diseaseStage - 1
        }
        if (crop.kind == Kind.Redwood && state.watered) {
            val cut = redwoodCutSides(this)
            return if (cut == 0) crop.checkedValue else FarmingData.REDWOOD_SIDES_BASE + cut
        }
        if (crop.kind in FarmingData.woodKinds && state.watered) {
            return if (isStump(patch, state)) crop.stumpValue else crop.checkedValue
        }
        if (crop.kind in FarmingData.fruitKinds) {
            if (!state.watered) {
                return if (stage(patch, crop) >= crop.cycles) crop.checkedValue
                else crop.seedValue + stage(patch, crop)
            }
            if (state.stump) return crop.stumpValue
            val fruit = fruits(patch, state, crop)
            if (crop.kind == Kind.Celastrus) return FarmingData.CELASTRUS_EMPTY - fruit
            return if (fruit == 0) crop.grownValue else crop.fruitValue + fruit - 1
        }
        val stage = stage(patch, crop)
        if (stage >= crop.cycles) return crop.grownValue
        val watered = if (state.watered) patch.kind.wateredOffset else 0
        return crop.seedValue + stage + watered
    }

    /* Client visuals */

    /**
     * Rewrites the area's transmit varbits every time (4 varbits every few seconds) so the client
     * is always in sync, including right after login.
     */
    private fun refresh(player: Player) {
        player.softTimer(FarmingTimers.refresh, REFRESH_TICKS)
        Seedlings.grow(player, nowMinutes())
        keldaGrow(player)
        FarmingHooks.onRefresh.forEach { it(player) }
        QuestPatches.advance(player, random)
        // Disease runs for every patch, near or not (crops grow while the player is away).
        for (patch in FarmingData.patches) player.advanceDisease(patch)
        val coords = player.coords
        // Every area in range; the nearest is written last so it wins a shared transmit letter.
        // In range: within AREA_RADIUS of the area's 64x64 map square, which holds all its patches
        // (FarmingData.allAreas joins patches by square). Measured from the centre alone, a patch
        // far from it fell out: the Gnome Stronghold's fruit tree (2475,3445) is 39-40 tiles from
        // the centre (the tree patch, 2436,3415), so a player east of it at 2477 saw no updates
        // (rsmod-backlog#1232).
        val inRange =
            FarmingData.allAreas
                .filter {
                    coords.level in it.levels &&
                        squareGap(coords.x, it.centre.x) <= FarmingData.AREA_RADIUS &&
                        squareGap(coords.z, it.centre.z) <= FarmingData.AREA_RADIUS
                }
                // The player's own square first (gap 0), then the nearest centre.
                .sortedWith(
                    compareByDescending<FarmingData.Area> {
                            squareGap(coords.x, it.centre.x) + squareGap(coords.z, it.centre.z)
                        }
                        .thenByDescending { abs(coords.x - it.centre.x) + abs(coords.z - it.centre.z) }
                )
        for (area in inRange) {
            for (patch in area.patches) {
                val varbit = FarmingVarBits.byName.getValue(patch.transmit)
                VarPlayerIntMapSetter.set(player, varbit, player.displayValue(patch))
            }
            val bin = area.bin ?: continue
            val binVarbit = FarmingVarBits.byName.getValue(bin.transmit)
            VarPlayerIntMapSetter.set(player, binVarbit, player.binValue(bin))
        }
    }

    /** Tiles from [at] to the 64-tile map square holding [centre] on one axis; 0 inside it. */
    private fun squareGap(at: Int, centre: Int): Int {
        val low = centre and 63.inv()
        val high = low + 63
        return when {
            at < low -> low - at
            at > high -> at - high
            else -> 0
        }
    }

    /* The Kelda Hops Patch (Forgettable Tale...; see [KeldaHopsHooks]) */

    private fun ScriptContext.bindKeldaPatch() {
        for (child in KeldaLocs.weeds) onOpLoc1(child) { keldaRake(it.loc) }
        onOpLocU(KeldaLocs.patch, KeldaObjs.seed) { keldaPlant() }
        onOpLocU(KeldaLocs.patch, FarmingObjs.compost) { keldaCompost() }
        onOpLocU(KeldaLocs.patch, FarmingObjs.supercompost) { keldaCompost() }
        for (child in KeldaLocs.growing) onOpLoc2(child) { keldaInspect() }
        onOpLoc1(KeldaLocs.grown) { keldaHarvest() }
        onOpLoc2(KeldaLocs.grown) { keldaInspect() }
    }

    private fun Player.kelda(): Int = vars[KeldaVarBits.patch]

    private fun Player.setKelda(value: Int) {
        VarPlayerIntMapSetter.set(this, KeldaVarBits.patch, value)
    }

    private fun ProtectedAccess.keldaRake(loc: BoundLocInfo) {
        if (player.kelda() >= KeldaData.WEEDED) {
            mes("This patch doesn't need weeding right now.")
            return
        }
        if (!player.hasTool(FarmingObjs.rake)) {
            mes("You need a rake to weed a farming patch.")
            return
        }
        if (skillAnimDelay <= mapClock) {
            skillAnimDelay = mapClock + 4
            anim(FarmingSeqs.rake)
        }
        if (actionDelay < mapClock) {
            actionDelay = mapClock + RAKE_TICKS
        } else if (actionDelay == mapClock) {
            val next = player.kelda() + 1
            player.setKelda(next)
            invAddOrDropWeeds()
            statAdvance(stats.farming, FarmingData.RAKE_XP * xpMods.get(player, stats.farming))
            if (next >= KeldaData.WEEDED) {
                resetAnim()
                mes("You've cleared the hops patch of weeds.")
                return
            }
            actionDelay = mapClock + RAKE_TICKS
        }
        reop(loc, 1)
    }

    private suspend fun ProtectedAccess.keldaPlant() {
        val value = player.kelda()
        if (value < KeldaData.WEEDED) {
            mes("This hops patch needs weeding first.")
            return
        }
        if (value > KeldaData.WEEDED) {
            mes("You can only plant kelda seeds in an empty hops patch.")
            return
        }
        if (!KeldaHopsHooks.mayPlant(player)) {
            KeldaHopsHooks.refused.invoke(this)
            return
        }
        if (player.farmingLvl < KeldaData.LEVEL) {
            mes("You must be a Level ${KeldaData.LEVEL} Farmer to plant those.")
            return
        }
        if (!player.hasTool(FarmingObjs.dibber)) {
            mes("You need a seed dibber to plant that.")
            return
        }
        if (invTotal(inv, KeldaObjs.seed) < KeldaData.SEEDS) {
            mes("You need ${KeldaData.SEEDS} seeds to plant a hops patch.")
            return
        }
        invDel(inv, KeldaObjs.seed, KeldaData.SEEDS)
        anim(FarmingSeqs.dibbing)
        VarPlayerIntMapSetter.set(player, KeldaVarps.planted, nowMinutes())
        player.setKelda(KeldaData.SEEDED)
        statAdvance(stats.farming, KeldaData.PLANT_XP * xpMods.get(player, stats.farming))
        mes("You plant ${KeldaData.SEEDS} kelda seeds in the hops patch.")
        KeldaHopsHooks.onPlanted(player)
    }

    private suspend fun ProtectedAccess.keldaCompost() {
        // Wiki (Transcript:Forgettable Tale..., "Attempting to compost the Kelda hops patch").
        mesbox("The soil in this patch is very rich - it's doesn't need compost.")
    }

    private suspend fun ProtectedAccess.keldaInspect() {
        keldaGrow(player)
        if (player.kelda() >= KeldaData.GROWN) {
            // Wiki (Transcript:Forgettable Tale..., "Inspecting the fully grown Kelda hops").
            mesbox("This is a hops patch. The soil has not been treated. The patch (Crop) is fully grown.")
            return
        }
        mesbox("This is a hops patch. The soil has not been treated. The patch has something growing in it.") // authored
    }

    private fun ProtectedAccess.keldaHarvest() {
        keldaGrow(player)
        if (player.kelda() < KeldaData.GROWN) {
            mes("The Kelda hops aren't ready to harvest yet.")
            return
        }
        if (invFullForGathering(objTypes, listOf(KeldaObjs.hops))) {
            mes("You don't have enough room in your inventory.")
            return
        }
        anim(FarmingSeqs.pick)
        invAdd(inv, KeldaObjs.hops)
        statAdvance(stats.farming, KeldaData.HARVEST_XP * xpMods.get(player, stats.farming))
        player.setKelda(KeldaData.WEEDED)
        mes("You harvest the Kelda hops.")
        KeldaHopsHooks.onHarvested(player)
    }

    /** Seeds -> grown in 4 stages of 5 minutes from the planting minute (also while logged out). */
    private fun keldaGrow(player: Player) {
        val value = player.kelda()
        if (value < KeldaData.SEEDED || value >= KeldaData.GROWN) return
        val minutes = max(0, nowMinutes() - player.vars[KeldaVarps.planted])
        val stage = (KeldaData.SEEDED + minutes / KeldaData.STAGE_MINUTES).coerceAtMost(KeldaData.GROWN)
        if (stage <= value) return
        player.setKelda(stage)
        if (stage == KeldaData.GROWN) {
            player.mes(KeldaData.GROWN_MESSAGE)
            KeldaHopsHooks.onGrown(player)
        }
    }

    /* Actions */

    private fun ProtectedAccess.rake(loc: BoundLocInfo, patch: Patch, op: Int = 0) {
        val state = player.state(patch)
        if (state.crop != null || state.weeds >= 3) {
            mes("This patch doesn't need weeding right now.")
            return
        }
        if (!player.hasTool(FarmingObjs.rake)) {
            mes("You need a rake to weed a farming patch.")
            return
        }
        if (skillAnimDelay <= mapClock) {
            skillAnimDelay = mapClock + 4
            anim(FarmingSeqs.rake)
        }
        if (actionDelay < mapClock) {
            actionDelay = mapClock + RAKE_TICKS
        } else if (actionDelay == mapClock) {
            state.weeds++
            invAddOrDropWeeds()
            statAdvance(stats.farming, FarmingData.RAKE_XP * xpMods.get(player, stats.farming))
            player.save(patch, state)
            if (state.weeds >= 3) {
                resetAnim()
                mes("You've cleared the ${patch.kind.noun} of weeds.")
                return
            }
            actionDelay = mapClock + RAKE_TICKS
        }
        reop(loc, op)
    }

    private fun ProtectedAccess.invAddOrDropWeeds() {
        // Noted gathering: a full inventory still takes weeds onto a held note stack.
        if (!invFullForGathering(objTypes, listOf(FarmingObjs.weeds))) invAddGathered(FarmingObjs.weeds)
    }

    private fun ProtectedAccess.compost(patch: Patch, supercompost: Boolean) {
        val state = player.state(patch)
        if (state.compost > 0) {
            mes("This ${patch.kind.noun} has already been treated with compost.")
            return
        }
        val crop = state.crop
        if (crop != null && player.isGrown(patch, crop)) {
            mes("This ${patch.kind.noun} doesn't need compost now.")
            return
        }
        val bucket = if (supercompost) FarmingObjs.supercompost else FarmingObjs.compost
        invDel(inv, bucket)
        invAdd(inv, FarmingObjs.bucket)
        anim(FarmingSeqs.compost)
        state.compost = if (supercompost) 2 else 1
        if (crop != null) state.lives += state.compost
        player.save(patch, state)
        val what = if (supercompost) "supercompost" else "compost"
        mes("You treat the ${patch.kind.noun} with $what.")
        statAdvance(
            stats.farming,
            (if (supercompost) 26.0 else 18.0) * xpMods.get(player, stats.farming),
        )
    }

    /**
     * Wiki "Fertile Soil" (Lunar, 83 Magic, 87 Magic xp + 18 Farming xp; 3 astral, 2 nature, 15
     * earth): treats the targeted patch with supercompost. Ultracompost (ash covered tome) isn't
     * built. Morytania Elite: "Fertilize the Morytania herb patch using Lunar Magic."
     */
    private fun ProtectedAccess.fertileSoil(patch: Patch) {
        val state = player.state(patch)
        val crop = state.crop
        if (crop != null && player.isGrown(patch, crop)) {
            mes("Composting it isn't going to make it any bigger.")
            return
        }
        if (state.compost > 0) {
            mes("This ${patch.kind.noun} has already been treated with compost.")
            return
        }
        val spell = spells.getObjSpell(FertileSoilObjs.spell) ?: return
        if (runes.attemptCast(player, spell) is CastResult.Failure) return
        anim(FertileSoilSeqs.cast)
        spotanim(FertileSoilSpots.spot)
        state.compost = 2
        if (crop != null) state.lives += state.compost
        player.save(patch, state)
        mes("You treat the ${patch.kind.noun} with supercompost.")
        statAdvance(stats.magic, spell.castXp * xpMods.get(player, stats.magic))
        statAdvance(stats.farming, FERTILE_SOIL_FARMING_XP * xpMods.get(player, stats.farming))
        if (patch.key == MORYTANIA_HERB) diaries.complete(player, DiaryTask.MorytaniaFertilizeHerb)
    }

    /* Disease cures (Wiki "Disease (Farming)", "Plant cure", "Secateurs", "Cure Plant") */

    /**
     * Wiki "Plant cure": on a diseased plant it restores it "to a healthy state so it continues to
     * grow"; "This will not work on dead plants". Only the Wiki's plant-cure patch kinds
     * ([FarmingData.plantCureKinds]); trees and bushes are pruned instead. The empty vial stays
     * (Wiki changes, 6 August 2020: vials "smashed upon use if auto-smashing vials is enabled").
     * No xp: the Wiki gives none for a plant cure.
     */
    private fun ProtectedAccess.plantCure(patch: Patch) {
        player.advanceDisease(patch)
        val state = player.state(patch)
        val crop = state.crop
        if (crop == null || !state.diseased) {
            // Authored (not Wiki): the Cure Plant spell's refusal lines, reused for the plant cure.
            mes(cureRefusal(patch, state, spell = false))
            return
        }
        if (patch.kind !in FarmingData.plantCureKinds) {
            mes("Nothing interesting happens.")
            return
        }
        if (invTotal(inv, DiseaseObjs.plant_cure) < 1) {
            mes("You need a plant cure to cure this ${patch.kind.noun}.") // Authored, unsourced.
            return
        }
        if (invDel(inv, DiseaseObjs.plant_cure).failure) return
        invAdd(inv, DiseaseObjs.vial)
        anim(DiseaseSeqs.plant_cure)
        heal(patch, state, crop)
        // Authored (not Wiki): no Wiki page gives a plant cure success line. Adapted from the quest
        // line "You treat the diseased grapevines with plant cure ..." (Transcript:Garden of
        // Tranquillity).
        mes("You treat the ${patch.kind.noun} with plant cure.") // Authored (not Wiki).
    }

    /**
     * Wiki "Disease (Farming)": secateurs (or magic secateurs) prune a diseased tree, fruit tree,
     * spirit tree or bush; 75% of attempts succeed, each with the Wiki message. A pruned plant
     * drops 1 leaves: maple and magic trees their own, the rest plain ([DiseaseObjs]). Unsourced: one attempt per click (the
     * Wiki's attempt time, "randomized ... decreases with Farming level", has no numbers), no xp.
     */
    private fun ProtectedAccess.prune(patch: Patch) {
        player.advanceDisease(patch)
        val state = player.state(patch)
        val crop = state.crop
        if (crop == null || !state.diseased) {
            // Authored (not Wiki): the Cure Plant spell's refusal lines, reused for secateurs.
            mes(cureRefusal(patch, state, spell = false))
            return
        }
        if (patch.kind !in FarmingData.pruneKinds) {
            mes("Nothing interesting happens.")
            return
        }
        val magic = player.hasTool(FarmingObjs.magic_secateurs)
        if (!magic && !player.hasTool(FarmingObjs.secateurs)) {
            mes("You need a pair of secateurs to prune this.") // Authored, unsourced.
            return
        }
        anim(if (magic) DiseaseSeqs.prune_magic else DiseaseSeqs.prune)
        if (random.of(100) >= FarmingData.PRUNE_SUCCESS_PERCENT) {
            mes("There are still some diseased leaves left.")
            return
        }
        heal(patch, state, crop)
        val leaves = DiseaseObjs.leaves[crop.key] ?: DiseaseObjs.plain_leaves
        invAddGatheredOrDrop(objTypes, objRepo, leaves, 1)
        mes("You have successfully removed all the diseased leaves.")
    }

    /**
     * Wiki "Cure Plant" (Lunar, 66 Magic, 1 astral + 8 earth; 60 Magic and 91.5 Farming xp): cures
     * a diseased patch of any kind. The refusals are the Wiki's trivia lines. No success message:
     * the Wiki gives none.
     */
    private fun ProtectedAccess.curePlantSpell(patch: Patch) {
        player.advanceDisease(patch)
        val state = player.state(patch)
        val crop = state.crop
        if (crop == null || !state.diseased) {
            mes(cureRefusal(patch, state, spell = true))
            return
        }
        val spell = spells.getObjSpell(CurePlantObjs.spell) ?: return
        if (runes.attemptCast(player, spell) is CastResult.Failure) return
        anim(CurePlantSeqs.cast)
        spotanim(CurePlantSpots.spot)
        heal(patch, state, crop)
        statAdvance(stats.magic, spell.castXp * xpMods.get(player, stats.magic))
        statAdvance(stats.farming, CURE_PLANT_FARMING_XP * xpMods.get(player, stats.farming))
    }

    /**
     * Wiki "Cure Plant" trivia: "It's growing just fine." (a growing, healthy plant), "That's not
     * diseased." (fully grown), "The weeds are healthy enough already.", "There's nothing there to
     * cure." and, dead, "It says 'Cure' not 'Resurrect'. ...". Authored (not Wiki): every use with
     * spell = false (the plant cure and secateurs reuse the spell's lines; the Wiki has none for
     * those), and "That's not diseased." for a dead plant there.
     */
    private fun ProtectedAccess.cureRefusal(patch: Patch, state: State, spell: Boolean): String {
        val crop = state.crop
        return when {
            // Wiki when spell; Authored (not Wiki) when !spell.
            crop == null && state.weeds < 3 -> "The weeds are healthy enough already."
            // Wiki when spell; Authored (not Wiki) when !spell.
            crop == null -> "There's nothing there to cure."
            state.dead && spell ->
                "It says 'Cure' not 'Resurrect'. Although death may arise from disease, it is not in " +
                    "itself a disease and hence cannot be cured. So there."
            // Authored (not Wiki) for a dead plant (plant cure, secateurs).
            state.dead -> "That's not diseased."
            // Wiki when spell; Authored (not Wiki) when !spell.
            player.isGrown(patch, crop) -> "That's not diseased."
            // Wiki when spell; Authored (not Wiki) when !spell.
            else -> "It's growing just fine."
        }
    }

    /**
     * Healthy again at the stage it caught disease at; it grows on from there (Wiki: curing "may
     * let the crop advance to the next growth stage normally upon the end of the cycle, although
     * it is possible that it may become diseased again"): the cycle restarts now and that stage's
     * end-of-cycle roll is due again.
     */
    private fun ProtectedAccess.heal(patch: Patch, state: State, crop: Crop) {
        state.diseased = false
        state.rolledStage = state.diseaseStage - 1
        player.save(patch, state, planted = nowMinutes() - state.diseaseStage * crop.minutesPerCycle)
    }

    private fun ProtectedAccess.plant(
        patch: Patch,
        crop: Crop,
        seedObj: ObjType = FarmingObjs.byName.getValue(crop.seed),
        auguste: Boolean = false,
    ) {
        val state = player.state(patch)
        if (state.crop != null || state.scarecrow) {
            mes("You can only plant ${crop.key} seeds in an empty ${patch.kind.noun}.")
            return
        }
        if (state.weeds < 3) {
            mes("This ${patch.kind.noun} needs weeding first.")
            return
        }
        if (player.farmingLvl < crop.level) {
            mes("You must be a Level ${crop.level} Farmer to plant those.")
            return
        }
        val sapling = crop.kind in FarmingData.saplingKinds
        val tool = if (sapling) FarmingObjs.spade else FarmingObjs.dibber
        val planting = player.vars[FarmingBarbarianVarBits.planting]
        // Barbarian Training: seeds go in barehanded once Otto has taught it.
        val barehanded = !sapling && !player.hasTool(tool) && planting >= BARBARIAN_TAUGHT
        if (!barehanded && !player.hasTool(tool)) {
            val name = if (sapling) "spade" else "seed dibber"
            mes("You need a $name to plant that.")
            return
        }
        val seed = seedObj
        if (invTotal(inv, seed) < crop.seedsPer) {
            mes("You need ${crop.seedsPer} seeds to plant a ${patch.kind.noun}.")
            return
        }
        invDel(inv, seed, crop.seedsPer)
        if (barehanded && planting == BARBARIAN_TAUGHT && barehandedFails()) {
            anim(FarmingSeqs.dibbing)
            mes("You push too hard and crush the seed into the soil.") // Authored (not Wiki)
            return
        }
        val smashed = sapling && smashesPots()
        if (sapling) {
            if (smashed) {
                mes("You smash the empty plant pot into dust.") // Authored (not Wiki)
            } else {
                invAdd(inv, FarmingObjs.plantpot)
            }
            anim(FarmingSeqs.dig)
        } else {
            anim(FarmingSeqs.dibbing)
        }
        state.crop = crop
        state.watered = false
        state.startDisease()
        state.lives = if (crop.fixedYield > 0) 1 else crop.baseLives + state.compost
        state.protected = false
        player.save(patch, state, planted = nowMinutes())
        statAdvance(stats.farming, crop.plantXp * xpMods.get(player, stats.farming))
        FarmingHooks.firePlanted(player, patch.key, crop.key)
        // Kandarin Easy: "Plant jute seeds in the farming patch north of McGrubor's Wood."
        if (patch.key == "hops_mcgrubor" && crop.key == "jute") diaries.complete(player, DiaryTask.KandarinJute)
        if (auguste) {
            // Wiki (Transcript:Enlightened Journey, "Planting the sapling").
            VarPlayerIntMapSetter.set(player, FarmingQuestVarBits.zep_sapling_check, 1)
            mes("You have now planted Auguste's sapling. He will not give you any more.")
            mes("You plant the special willow sapling in the tree patch.")
            return
        }
        val seeds =
            when {
                sapling -> "the ${crop.key} sapling"
                crop.seedsPer > 1 -> "${crop.seedsPer} ${crop.key} seeds"
                // "an attas" (the Wiki's own "An Attas plant ..." examine); the line itself is the
                // framework's authored plant message, like every seed's.
                crop.key.first() in "aeiou" -> "an ${crop.key} seed"
                else -> "a ${crop.key} seed"
            }
        mes("You plant $seeds in the ${patch.kind.noun}.")
        if (barehanded && planting == BARBARIAN_TAUGHT) advanceBarbarian(FarmingBarbarianVarBits.planting)
        if (smashed && player.vars[FarmingBarbarianVarBits.smashing] == BARBARIAN_TAUGHT) {
            advanceBarbarian(FarmingBarbarianVarBits.smashing)
        }
    }

    /**
     * Barbarian planting while still learning: half the attempts crush the seed (authored rate, not
     * Wiki), and the third attempt after two failures always takes (`brut_dibber_failed_attempts`).
     */
    private fun ProtectedAccess.barehandedFails(): Boolean {
        val failed = player.vars[FarmingBarbarianVarBits.dibber_failed]
        if (failed >= BARBARIAN_MAX_FAILS || random.of(0, 1) == 1) return false
        VarPlayerIntMapSetter.set(player, FarmingBarbarianVarBits.dibber_failed, failed + 1)
        return true
    }

    /** Barbarian pot smashing: during the lesson, then while the player's toggle is on. */
    private fun ProtectedAccess.smashesPots(): Boolean {
        val smashing = player.vars[FarmingBarbarianVarBits.smashing]
        return when {
            smashing == 0 -> false
            smashing < BARBARIAN_REPORTED -> true
            else -> player.vars[FarmingBarbarianVarBits.smash_automatically] == 1
        }
    }

    private fun ProtectedAccess.advanceBarbarian(varbit: VarBitType) {
        VarPlayerIntMapSetter.set(player, varbit, BARBARIAN_DONE)
        mes("You feel you have learned more of barbarian ways. Otto might wish to talk to you more.")
    }

    /** Wiki "Plant pot": an empty pot used on a weeded, empty patch with a gardening trowel. */
    private fun ProtectedAccess.fillPot(patch: Patch) {
        val state = player.state(patch)
        if (state.crop != null || state.scarecrow || state.weeds < 3) {
            mes("This ${patch.kind.noun} needs to be weeded and empty to fill a plant pot.")
            return
        }
        if (SeedlingObjs.trowel !in inv) {
            mes("You need a gardening trowel to do that.")
            return
        }
        invDel(inv, SeedlingObjs.empty_pot)
        invAdd(inv, SeedlingObjs.filled_pot)
        anim(FarmingSeqs.dibbing)
        mes("You fill the plant pot with soil.")
    }

    private fun ProtectedAccess.hasMagicSecateurs(): Boolean {
        if (FarmingObjs.magic_secateurs in inv) return true
        val held = player.righthand ?: return false
        return held.id == objTypes[FarmingObjs.magic_secateurs].id
    }

    private fun ProtectedAccess.water(patch: Patch, canId: Int) {
        val state = player.state(patch)
        val crop = state.crop
        if (crop == null || player.isGrown(patch, crop)) {
            mes("This ${patch.kind.noun} doesn't need watering.")
            return
        }
        if (state.watered) {
            mes("This ${patch.kind.noun} has already been watered.")
            return
        }
        val cans = FarmingObjs.watering_cans
        val charges = cans.indexOfFirst { it.id == canId }
        if (charges <= 0) return
        invDel(inv, cans[charges])
        invAdd(inv, cans[charges - 1])
        anim(FarmingSeqs.watering)
        state.watered = true
        player.save(patch, state)
        mes("You water the ${patch.kind.noun}.")
    }

    private fun ProtectedAccess.harvest(loc: BoundLocInfo, patch: Patch, op: Int) {
        val state = player.state(patch)
        val crop = state.crop ?: return
        if (crop.kind in FarmingData.woodKinds) return
        if (crop.kind in FarmingData.fruitKinds) {
            pickFruit(loc, patch, state, crop, op)
            return
        }
        if (!player.isGrown(patch, crop)) {
            mes("The ${crop.key} isn't ready to harvest yet.")
            return
        }
        if (patch.kind == Kind.Allotment && !player.hasTool(FarmingObjs.spade)) {
            mes("You need a spade to harvest your crops.")
            return
        }
        val produce = FarmingObjs.byName.getValue(crop.produce)
        if (invFullForGathering(objTypes, listOf(produce))) {
            mes("You don't have enough room in your inventory.")
            return
        }
        // Ardougne Medium: "Harvest some strawberries from the Ardougne farming patch."
        if (crop.key == "strawberry" && patch.key.startsWith("ardougne_veg")) {
            diaries.complete(player, DiaryTask.ArdyStrawberries)
        }
        // Ardougne Elite: "Pick some Torstol from the patch north of Ardougne."
        if (crop.key == "torstol" && patch.key == "ardougne_herb") diaries.complete(player, DiaryTask.ArdyTorstol)
        // Morytania Hard: "Harvest some Watermelon from the Allotment patch on Harmony Island."
        if (crop.key == "watermelon" && patch.key == "veg_harmony") {
            diaries.complete(player, DiaryTask.MorytaniaWatermelon)
        }
        // Lumbridge & Draynor Hard: "Pick some Belladonna from the farming patch at Draynor Manor."
        if (crop.key == "belladonna" && patch.key == "belladonna_draynor") {
            diaries.complete(player, DiaryTask.LumbBelladonna)
        }
        if (crop.fixedYield > 0) {
            anim(FarmingSeqs.pick)
            invAddGatheredOrDrop(objTypes, objRepo, produce, crop.fixedYield)
            statAdvance(stats.farming, crop.harvestXp * xpMods.get(player, stats.farming))
            mes("You harvest the ${patch.kind.noun}.")
            // Kandarin Medium: "Pick some Limpwurt root from the farming patch in Catherby." (Wiki:
            // the flower patch next to Dantaera)
            if (patch.key == "catherby_flower" && crop.key == "limpwurt") diaries.complete(player, DiaryTask.KandarinLimpwurt)
            empty(patch)
            return
        }
        if (skillAnimDelay <= mapClock) {
            skillAnimDelay = mapClock + 4
            anim(if (patch.kind == Kind.Allotment) FarmingSeqs.dig else FarmingSeqs.pick)
        }
        if (actionDelay < mapClock) {
            actionDelay = mapClock + HARVEST_TICKS
            spam("You begin to harvest the ${patch.kind.noun}.")
        } else if (actionDelay == mapClock) {
            invAddGathered(produce)
            statAdvance(stats.farming, crop.harvestXp * xpMods.get(player, stats.farming))
            // Morytania Hard: "Harvest some Bittercap Mushrooms from the patch in Canifis."
            if (patch.key == "mushroom_canifis" && crop.key == "bittercap") {
                diaries.complete(player, DiaryTask.MorytaniaBittercap)
            }
            // Kandarin Elite: "Pick some Dwarf weed from the herb patch at Catherby."
            if (patch.key == "catherby_herb" && crop.key == "dwarf_weed") diaries.complete(player, DiaryTask.KandarinDwarfWeed)
            // Wiki "Magic secateurs": +10% chance to save a life on herbs, allotments and hops
            // (worn or in the inventory).
            val secateurs = patch.kind in SECATEURS_KINDS && hasMagicSecateurs()
            // Wiki "Kandarin Diary" medium reward: "5% increased chance to save a harvest life at
            // the herb patch in Catherby" (once the medium reward is claimed).
            val catherby = patch.key == "catherby_herb" && diaries.claimed(player, DiaryRegion.Kandarin, DiaryTier.Medium)
            // Wiki "Attas plant": a living attas plant adds 5% of the base chance.
            val attas = if (player.attasAlive()) FarmingData.ATTAS_SAVE_MULTIPLIER else 1.0
            val save =
                crop.saveChance(player.farmingLvl) * (if (secateurs) 1.1 else 1.0) * (if (catherby) 1.05 else 1.0) * attas
            if (random.of(10_000) >= (save * 100).toInt()) {
                state.lives--
            }
            if (state.lives <= 0) {
                resetAnim()
                mes("The ${patch.kind.noun} is now empty.")
                empty(patch)
                return
            }
            player.save(patch, state)
            actionDelay = mapClock + HARVEST_TICKS
        }
        reop(loc, op)
    }

    /** One fruit/berry per [HARVEST_TICKS]; the stored count is re-based on every pick. */
    private fun ProtectedAccess.pickFruit(loc: BoundLocInfo, patch: Patch, state: State, crop: Crop, op: Int) {
        if (!state.watered) {
            mes("You should check the health of the ${patch.kind.noun.removeSuffix(" patch")} first.")
            return
        }
        val fruit = player.fruits(patch, state, crop)
        if (fruit == 0) {
            mes("There's nothing left to pick.")
            return
        }
        // Wiki "Celastrus tree": the grown tree "can then be chopped with an axe" for its bark.
        if (crop.kind == Kind.Celastrus && Woodcutting.findAxe(player, objTypes) == null) {
            mes("You need an axe to harvest the bark from this tree.") // Authored (not Wiki).
            return
        }
        val produce = FarmingObjs.byName.getValue(crop.produce)
        if (invFullForGathering(objTypes, listOf(produce))) {
            mes("You don't have enough room in your inventory.")
            return
        }
        if (actionDelay < mapClock) {
            actionDelay = mapClock + HARVEST_TICKS
            anim(FarmingSeqs.pick)
        } else if (actionDelay == mapClock) {
            invAddGathered(produce)
            statAdvance(stats.farming, crop.harvestXp * xpMods.get(player, stats.farming))
            // Ardougne Hard: "Pick some Poison Ivy berries from the patch south of Ardougne."
            if (crop.key == "poison_ivy" && patch.key == "bush_ardougne") {
                diaries.complete(player, DiaryTask.ArdyPoisonIvy)
            }
            state.lives = fruit - 1
            player.save(patch, state, planted = nowMinutes())
            if (fruit - 1 == 0) {
                resetAnim()
                return
            }
            actionDelay = mapClock + HARVEST_TICKS
            anim(FarmingSeqs.pick)
        }
        reop(loc, op)
    }

    /**
     * Wiki farmer payments: the gardener nearest the patch takes the crop's fee and looks after
     * it, so a protected crop never catches disease ([advanceDisease]; disease is live for herbs,
     * fruit trees, maple and magic, off for the rest). A crop already diseased or dead is refused
     * (Wiki: the farmer will "ensure that it grows to completion", which he cannot promise then).
     */
    private suspend fun ProtectedAccess.pay(npc: Npc, which: Int) {
        if (with(FarmingHooks) { vetoesPay(npc) }) return
        val area =
            FarmingData.allAreas.minByOrNull {
                abs(it.centre.x - npc.coords.x) + abs(it.centre.z - npc.coords.z)
            } ?: return
        // The refresh can be up to REFRESH_TICKS stale: bring disease up to now first.
        for (patch in area.patches) player.advanceDisease(patch)
        val ownKind = FarmingData.GARDENER_KINDS[npc.type.internalName]
        val planted =
            area.patches.filter { (ownKind == null || it.kind == ownKind) && player.state(it).crop != null }
        val patch = planted.getOrNull(which) ?: planted.firstOrNull()
        if (patch == null) {
            startDialogue(npc) { chatNpc(neutral, "You don't have anything planted that I can look after.") }
            return
        }
        val state = player.state(patch)
        val crop = state.crop ?: return
        if (state.protected) {
            startDialogue(npc) { chatNpc(happy, "I'm already looking after that patch for you.") }
            return
        }
        if (state.diseased || state.dead) {
            // Authored, unsourced: no farmer transcript covers a diseased or dead patch.
            startDialogue(npc) { chatNpc(neutral, "That patch is too far gone for me to look after.") }
            return
        }
        val fee = crop.payment?.let { FarmingObjs.byName.getValue(it) }
        if (fee == null || crop.paymentCount <= 0) {
            startDialogue(npc) { chatNpc(neutral, "That doesn't need looking after.") }
            return
        }
        if (invTotal(inv, fee) < crop.paymentCount) {
            val name = objTypes[fee].name.lowercase()
            startDialogue(npc) {
                chatNpc(neutral, "I'll look after that for ${crop.paymentCount} $name.")
            }
            return
        }
        if (invDel(inv, fee, crop.paymentCount).failure) return
        state.protected = true
        player.save(patch, state)
        // Western Provinces Elite: "Have Prissy Scilla protect your Magic tree." (the Gnome Stronghold patch)
        if (patch.key == "tree_gnome" && crop.key == "magic") diaries.complete(player, DiaryTask.WesternPrissyScilla)
        startDialogue(npc) {
            chatNpc(happy, "That'll do nicely. Leave it with me - I'll make sure it grows for you.")
        }
    }

    /* Scarecrow (Wiki "Scarecrow") */

    /**
     * An empty sack on a haystack or hay bale makes a hay sack; a bronze spear goes into it, then a
     * watermelon on top (Farming 23, 25 xp). Messages are authored (the Wiki gives none), except
     * the wrong-spear line (Wiki trivia).
     */
    private fun ScriptContext.bindScarecrowBuild() {
        for (hay in ScarecrowLocs.hay) onOpLocU(hay, ScarecrowObjs.sack) { fillHaySack() }
        onOpHeldU(ScarecrowObjs.hay_sack, ScarecrowObjs.bronze_spear) { addSpear() }
        for (spear in ScarecrowObjs.other_spears) {
            onOpHeldU(ScarecrowObjs.hay_sack, spear) {
                mes("Waste this spear on a scarecrow? I think not - maybe I should find a bronze spear instead.")
            }
        }
        onOpHeldU(ScarecrowObjs.torso_spear, ScarecrowObjs.watermelon) { addWatermelon() }
    }

    /**
     * Wiki "Ultracompost": "players must use two volcanic ash on a bucket of supercompost" (level 1, 1.1 xp; one bucket
     * per use here). The compost-bin method (25 / 50 ash) isn't built.
     */
    private fun ScriptContext.bindUltracompost() {
        onOpHeldU(FarmingObjs.supercompost, FarmingObjs.volcanic_ash) { makeUltracompost() }
    }

    private fun ProtectedAccess.makeUltracompost() {
        if (invTotal(inv, FarmingObjs.volcanic_ash) < ULTRACOMPOST_ASH) {
            mes("You need two volcanic ash to make ultracompost.") // Authored (not Wiki).
            return
        }
        if (invDel(inv, FarmingObjs.supercompost).failure) return
        invDel(inv, FarmingObjs.volcanic_ash, count = ULTRACOMPOST_ASH)
        invAdd(inv, FarmingObjs.ultracompost)
        statAdvance(stats.farming, ULTRACOMPOST_XP * xpMods.get(player, stats.farming))
    }

    private fun ProtectedAccess.fillHaySack() {
        if (invDel(inv, ScarecrowObjs.sack).failure) return
        invAdd(inv, ScarecrowObjs.hay_sack)
        mes("You fill the sack with hay.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.addSpear() {
        if (invDel(inv, ScarecrowObjs.bronze_spear).failure) return
        invDel(inv, ScarecrowObjs.hay_sack)
        invAdd(inv, ScarecrowObjs.torso_spear)
        mes("You push the spear through the hay sack.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.addWatermelon() {
        if (player.farmingLvl < SCARECROW_LEVEL) {
            mes("You need a Farming level of $SCARECROW_LEVEL to make a scarecrow.") // Authored (not Wiki).
            return
        }
        if (invDel(inv, ScarecrowObjs.watermelon).failure) return
        invDel(inv, ScarecrowObjs.torso_spear)
        invAdd(inv, ScarecrowObjs.scarecrow)
        statAdvance(stats.farming, SCARECROW_XP * xpMods.get(player, stats.farming))
        mes("You stick the watermelon on top of the spear, finishing your scarecrow.") // Authored (not Wiki).
    }

    /** Wiki "Scarecrow": used on a flower patch; it protects nearby sweetcorn (allotment disease is off: no Wiki rate). */
    private fun ProtectedAccess.placeScarecrow(patch: Patch) {
        val state = player.state(patch)
        if (state.crop != null || state.scarecrow || state.weeds < 3) {
            mes("This ${patch.kind.noun} needs to be weeded and empty first.") // Authored (not Wiki).
            return
        }
        if (invDel(inv, ScarecrowObjs.scarecrow).failure) return
        state.scarecrow = true
        player.save(patch, state, planted = 0)
        mes("You place the scarecrow in the ${patch.kind.noun}.") // Authored (not Wiki).
        // Morytania Easy: "Place a Scarecrow in the Morytania flower patch."
        if (patch.key == "morytania_flower") diaries.complete(player, DiaryTask.MorytaniaScarecrow)
        // Falador Medium: "Place a Scarecrow in the Falador farm flower patch."
        if (patch.key == "falador_flower") diaries.complete(player, DiaryTask.FaladorScarecrow)
    }

    /** Wiki "Scarecrow": a spade on the flower patch returns it to the inventory. */
    private fun ProtectedAccess.digUpScarecrow(patch: Patch) {
        if (!player.hasTool(FarmingObjs.spade)) {
            mes("You need a spade to clear this ${patch.kind.noun}.")
            return
        }
        if (inv.isFull()) {
            mes("You don't have enough inventory space to take the scarecrow.") // Authored (not Wiki).
            return
        }
        anim(FarmingSeqs.dig)
        empty(patch)
        invAdd(inv, ScarecrowObjs.scarecrow)
        mes("You dig up the scarecrow.") // Authored (not Wiki).
    }

    private fun ProtectedAccess.empty(patch: Patch) {
        val cleared = State(weeds = 3, crop = null, compost = 0, watered = false, lives = 0)
        if (patch.kind == Kind.Redwood) player.setRedwoodSides(0)
        player.save(patch, cleared, planted = 0)
    }

    private fun ProtectedAccess.clear(patch: Patch) {
        val state = player.state(patch)
        if (state.scarecrow) {
            digUpScarecrow(patch)
            return
        }
        val crop = state.crop
        if (crop == null) {
            mes("There's nothing to dig up in this ${patch.kind.noun}.")
            return
        }
        if (crop.kind == Kind.Redwood && player.isGrown(patch, crop)) {
            // Wiki "Redwood tree (Farming)" (the page source's quote of the game message): only
            // Alexandra removes a grown redwood. A still-growing one digs up like any patch
            // (unsourced: the Wiki only covers the grown tree).
            mes("Fully grown redwood trees are too large to clear by yourself - Alexandra can clear it for you for a fee.")
            return
        }
        if (!player.hasTool(FarmingObjs.spade)) {
            mes("You need a spade to clear this ${patch.kind.noun}.")
            return
        }
        anim(FarmingSeqs.dig)
        val roots = if (crop.kind == Kind.Tree && player.isStump(patch, state)) FarmingObjs.roots[crop.key] else null
        empty(patch)
        if (roots != null) {
            // Wiki "Tree roots (Farming)": 1 root at the tree's level, one more every 8 Farming
            // levels above it, at most 4 (a boosted level counts).
            val count = minOf(MAX_ROOTS, 1 + (player.farmingLvl - crop.level).coerceAtLeast(0) / ROOT_LEVEL_STEP)
            invAddGatheredOrDrop(objTypes, objRepo, roots, count)
            mes("You dig up the tree stump and find ${if (count == 1) "a root" else "$count roots"}.") // Authored.
            // Falador Elite: "Find at least 3 magic roots at once when digging up your magic tree in
            // Falador." (the Falador Park tree patch)
            if (crop.key == "magic" && patch.key == "tree_falador" && count >= 3) {
                diaries.complete(player, DiaryTask.FaladorMagicRoots)
            }
            // Varrock Hard: "Collect at least 2 yew roots from the tree patch in Varrock Palace."
            if (crop.key == "yew" && patch.key == "tree_varrock" && count >= 2) {
                diaries.complete(player, DiaryTask.VarrockYewRoots)
            }
            return
        }
        mes("You dig up the ${patch.kind.noun}.")
    }

    private fun ProtectedAccess.inspect(patch: Patch) {
        val state = player.state(patch)
        val crop = state.crop
        val compost =
            when (state.compost) {
                1 -> "compost"
                2 -> "supercompost"
                else -> "no compost"
            }
        if (state.scarecrow) {
            mes("A scarecrow stands in this ${patch.kind.noun}.") // Authored (not Wiki).
            return
        }
        if (crop == null) {
            val weeds = if (state.weeds >= 3) "is empty" else "needs weeding"
            mes("This ${patch.kind.noun} $weeds and has been treated with $compost.")
            return
        }
        val status =
            // Unsourced, authored like the rest of this framework line: the Wiki "Disease (Farming)"
            // page gives no Inspect text for a diseased or dead crop.
            if (state.dead) "has died"
            else if (state.diseased) "is diseased"
            else if (player.isGrown(patch, crop)) "is fully grown"
            else {
                val total = crop.cycles * crop.minutesPerCycle
                val left = total - (nowMinutes() - player.planted(patch))
                "is growing (about ${max(1, left)} minutes left)"
            }
        val guarded = if (state.protected) " A gardener is looking after it." else ""
        mes("The ${crop.key} in this ${patch.kind.noun} $status (treated with $compost).$guarded")
    }

    /* Trees */

    private fun ProtectedAccess.checkHealth(patch: Patch) {
        val state = player.state(patch)
        val crop = state.crop ?: return
        if (crop.kind !in TREE_LIKE || state.watered || !player.isGrown(patch, crop)) return
        anim(FarmingSeqs.check)
        state.watered = true
        if (crop.kind in FarmingData.fruitKinds) {
            // Grown with a full load; [planted] becomes the regrowth reference.
            state.lives = crop.maxFruit
            player.save(patch, state, planted = nowMinutes())
        } else if (crop.key == "willow") {
            // Branches start growing once the health is checked (Wiki "Willow branch").
            player.save(patch, state, planted = nowMinutes())
        } else if (crop.kind == Kind.Redwood) {
            // All four sides standing; the time varp becomes the sides' respawn base.
            player.setRedwoodSides(0)
            player.save(patch, state, planted = 0)
        } else {
            player.save(patch, state)
        }
        statAdvance(stats.farming, crop.checkXp * xpMods.get(player, stats.farming))
        mes("You examine the tree for signs of disease and find that it is in perfect health.")
        // Ardougne Hard: "Check the health of a Palm tree near tree gnome village."
        if (crop.key == "palm" && patch.key == "fruit_tree_gnome_village") {
            diaries.complete(player, DiaryTask.ArdyPalmTree)
        }
        // Karamja Elite: "Check the health of a palm tree in Brimhaven."
        if (crop.key == "palm" && patch.key == "fruit_brimhaven") {
            diaries.complete(player, DiaryTask.KaramjaPalmHealth)
        }
        // Karamja Elite: "Check the health of your Calquat tree patch." (Tai Bwo Wannai, the only one).
        if (crop.key == "calquat") diaries.complete(player, DiaryTask.KaramjaCalquatHealth)
        // Karamja Medium: "Grow a healthy fruit tree in the patch near Brimhaven."
        if (patch.key == "fruit_brimhaven" && crop.kind in FarmingData.fruitKinds) {
            diaries.complete(player, DiaryTask.KaramjaFruitTree)
        }
        // Western Hard: "Check the health of your Palm tree in Lletya."
        if (patch.key == "fruit_lletya" && crop.key == "palm") diaries.complete(player, DiaryTask.WesternLletyaPalm)
    }

    /**
     * Secateurs on a grown, health-checked willow: Wiki "Willow branch", one branch every 5 minutes
     * up to 6. The tree's time varp is the branch clock (minute of the last cut, the health check,
     * or the chop that made it a stump: chopping resets the branches).
     */
    private fun ProtectedAccess.cutBranches(patch: Patch) {
        player.advanceDisease(patch)
        val state = player.state(patch)
        if (state.diseased) {
            prune(patch)
            return
        }
        val crop = state.crop
        if (crop == null || crop.kind != Kind.Tree || crop.key != "willow") {
            mes("Nothing interesting happens.")
            return
        }
        if (!state.watered) {
            // Authored (not Wiki): branches only grow after the health check.
            mes("You should check the health of the tree before cutting any branches.")
            return
        }
        if (player.isStump(patch, state)) {
            mes("This tree has been cut down.") // Authored (not Wiki).
            return
        }
        val elapsed = max(0, nowMinutes() - player.planted(patch))
        val grown = (elapsed / BRANCH_MINUTES).coerceAtMost(MAX_BRANCHES)
        if (grown == 0) {
            mes("There are no branches ready to cut yet.") // Authored (not Wiki).
            return
        }
        val count = minOf(grown, inv.freeSpace())
        if (count == 0) {
            mes("You don't have enough inventory space.") // Authored (not Wiki).
            return
        }
        anim(FarmingSeqs.pick)
        invAddGathered(FarmingObjs.willow_branch, count)
        // Branches left on the tree stay counted: wind the clock back by them.
        player.save(patch, state, planted = nowMinutes() - (grown - count) * BRANCH_MINUTES)
        mes(if (count == 1) "You cut a willow branch." else "You cut $count willow branches.") // Authored.
    }

    private fun ProtectedAccess.chop(loc: BoundLocInfo, patch: Patch, op: Int) {
        val state = player.state(patch)
        val crop = state.crop ?: return
        if (crop.kind == Kind.Redwood) {
            cutRedwood(loc, patch, state, crop, op)
            return
        }
        if (crop.kind == Kind.Celastrus && state.watered && !state.stump) {
            // Wiki: the fully harvested tree has "Chop", leaving a stump to "Clear".
            if (player.fruits(patch, state, crop) > 0) return
            if (Woodcutting.findAxe(player, objTypes) == null) {
                mes("You need an axe to chop down this tree.")
                return
            }
            anim(FarmingSeqs.dig)
            state.stump = true
            player.save(patch, state)
            mes("You chop down the tree; dig up the stump with a spade.")
            return
        }
        if (crop.kind == Kind.FruitTree && state.watered && !state.stump) {
            if (Woodcutting.findAxe(player, objTypes) == null) {
                mes("You need an axe to chop down this tree.")
                return
            }
            anim(FarmingSeqs.dig)
            state.stump = true
            player.save(patch, state)
            mes("You chop down the tree; dig up the stump with a spade.")
            return
        }
        if (crop.kind !in FarmingData.woodKinds || !state.watered || crop.logs.isEmpty()) return
        if (player.isStump(patch, state)) {
            mes("This tree has already been cut down.")
            return
        }
        val axe = Woodcutting.findAxe(player, objTypes)
        if (axe == null) {
            mes("You need an axe to chop down this tree.")
            mes("You do not have an axe which you have the Woodcutting level to use.")
            return
        }
        if (player.woodcuttingLvl < crop.woodLevel) {
            mes("You need a Woodcutting level of ${crop.woodLevel} to chop down this tree.")
            return
        }
        if (invFullForGathering(objTypes, listOf(FarmingObjs.byName.getValue(crop.logs)))) {
            mes("Your inventory is too full to hold any more logs.")
            return
        }
        if (skillAnimDelay <= mapClock) {
            skillAnimDelay = mapClock + 4
            anim(objTypes[axe].axeWoodcuttingAnim)
        }
        if (actionDelay < mapClock) {
            actionDelay = mapClock + CHOP_TICKS
            spam("You swing your axe at the tree.")
        } else if (actionDelay == mapClock) {
            // Approximation of the Woodcutting curve: better odds the further above the tree.
            val chance = (40 + (player.woodcuttingLvl - crop.woodLevel) * 2).coerceIn(20, 90)
            if (random.of(100) < chance) {
                invAddGathered(FarmingObjs.byName.getValue(crop.logs))
                statAdvance(stats.woodcutting, crop.woodXp * xpMods.get(player, stats.woodcutting))
                spam("You get some ${crop.key} logs.")
                if (random.of(STUMP_CHANCE) == 0) {
                    resetAnim()
                    state.stump = true
                    player.save(patch, state, planted = nowMinutes())
                    mes("You chop down the tree.")
                    return
                }
            }
            actionDelay = mapClock + CHOP_TICKS
        }
        reop(loc, op)
    }

    /* The Farming Guild's redwood (Wiki "Redwood tree (Farming)") */

    /*
     * Sides: Wiki "player-grown redwoods have four spaces for chopping, each with a 1/11 chance to be
     * depleted per log cut. When a slot is depleted, it will take 200 ticks (2 minutes) to respawn."
     * Kept in game ticks (the Wiki's unit): the redwood's time varp holds a base map-clock tick and
     * [FarmingData.REDWOOD_SIDES_VARP] one byte per side: 0 standing, n = cut out at base + n - 1.
     * Every side still out was cut less than 200 ticks ago, and the base moves up to the earliest
     * of them on each cut, so a byte never passes 200 (read back with `ushr`/`and 0xFF`). The map
     * clock restarts with the server: a base ahead of it means a restart, and every side is back.
     */

    private fun Player.redwoodSides(): Int = vars[FarmingVarps.byName.getValue(FarmingData.REDWOOD_SIDES_VARP)]

    private fun Player.setRedwoodSides(value: Int) {
        VarPlayerIntMapSetter.set(this, FarmingVarps.byName.getValue(FarmingData.REDWOOD_SIDES_VARP), value)
    }

    /** The mask of sides cut out right now (bit = [FarmingData.REDWOOD_SIDE_LOCS] index). */
    private fun redwoodCutSides(player: Player): Int {
        val patch = redwoodPatch
        val base = player.planted(patch)
        val bytes = player.redwoodSides()
        val now = clock.cycle
        // Restart guard: the map clock started over, so every side has long respawned.
        if (bytes == 0 || base > now) return 0
        var mask = 0
        for (side in 0 until REDWOOD_SIDES) {
            val n = (bytes ushr (side * 8)) and 0xFF
            if (n != 0 && now < base + n - 1 + FarmingData.REDWOOD_RESPAWN_TICKS) mask = mask or (1 shl side)
        }
        return mask
    }

    /** Cuts out [side] now: drops respawned sides, re-bases on the earliest still out. */
    private fun ProtectedAccess.cutOutRedwoodSide(patch: Patch, state: State, side: Int) {
        val now = clock.cycle
        val out = redwoodCutSides(player)
        val oldBase = player.planted(patch)
        val bytes = player.redwoodSides()
        val cutAt =
            IntArray(REDWOOD_SIDES) { s ->
                if (out and (1 shl s) != 0) oldBase + ((bytes ushr (s * 8)) and 0xFF) - 1 else -1
            }
        cutAt[side] = now
        val base = cutAt.filter { it >= 0 }.min()
        var packed = 0
        for (s in 0 until REDWOOD_SIDES) {
            if (cutAt[s] >= 0) packed = packed or ((cutAt[s] - base + 1) shl (s * 8))
        }
        player.setRedwoodSides(packed)
        player.save(patch, state, planted = base)
    }

    private val redwoodPatch: Patch by lazy { FarmingData.patches.first { it.key == FarmingData.REDWOOD_PATCH } }

    /**
     * Cut on one of the checked redwood's four sides (level 1): the woodcutting module's redwood
     * tree params (Woodcutting 90, 380 xp, the redwood axe success rates) and its messages; each log
     * cuts the side out with a 1/11 chance. No stump: the tree stays until Alexandra removes it.
     */
    private fun ProtectedAccess.cutRedwood(loc: BoundLocInfo, patch: Patch, state: State, crop: Crop, op: Int) {
        if (!state.watered) return
        val side = redwoodSideByLoc[loc.id] ?: return
        if (redwoodCutSides(player) and (1 shl side) != 0) return
        val axe = Woodcutting.findAxe(player, objTypes)
        if (axe == null) {
            mes("You need an axe to chop down this tree.")
            mes("You do not have an axe which you have the woodcutting level to use.")
            return
        }
        if (player.woodcuttingLvl < crop.woodLevel) {
            mes("You need a Woodcutting level of ${crop.woodLevel} to chop down this tree.")
            return
        }
        val logs = FarmingObjs.byName.getValue(crop.logs)
        if (invFullForGathering(objTypes, listOf(logs))) {
            mes("Your inventory is too full to hold any more ${objTypes[logs].name.lowercase()}.")
            return
        }
        val tree = locTypes[FarmingLocs.guild_redwood]
        if (skillAnimDelay <= mapClock) {
            skillAnimDelay = mapClock + 4
            anim(objTypes[axe].axeWoodcuttingAnim)
        }
        if (actionDelay < mapClock) {
            actionDelay = mapClock + 3
            spam("You swing your axe at the tree.")
        } else if (actionDelay == mapClock) {
            val (low, high) = Woodcutting.cutSuccessRates(tree, axe, enumTypes)
            if (statRandom(stats.woodcutting, low, high, invisibleLvls)) {
                invAddGathered(logs)
                statAdvance(stats.woodcutting, tree.treeXp * xpMods.get(player, stats.woodcutting))
                spam("You get some ${objTypes[logs].name.lowercase()}.")
                // Kourend & Kebos Elite: "Chop some Redwood logs."
                diaries.complete(player, DiaryTask.KourendRedwood)
                if (random.of(FarmingData.REDWOOD_DEPLETE_CHANCE) == 0) {
                    resetAnim()
                    cutOutRedwoodSide(patch, state, side)
                    return
                }
            }
        }
        reop(loc, op)
    }

    /**
     * Alexandra's "Pay (Redwood tree)" (Wiki Transcript:Alexandra, "Pay (Redwood tree) option"):
     * 6 dragonfruit to protect a growing redwood; once grown, 2,000 coins to remove it.
     */
    private suspend fun ProtectedAccess.payAlexandra(npc: Npc) {
        val patch = redwoodPatch
        val state = player.state(patch)
        val crop = state.crop
        if (crop == null) {
            startDialogue(npc) {
                chatNpc(neutral, "You don't have a sapling planted in that patch. Plant one and I might agree to look after it for you.")
            }
            return
        }
        if (!player.isGrown(patch, crop)) {
            if (state.protected) {
                startDialogue(npc) { chatNpc(neutral, "I'm already looking after that patch for you.") }
                return
            }
            val fee = FarmingObjs.byName.getValue(crop.payment ?: return)
            if (invTotal(inv, fee) < crop.paymentCount) {
                startDialogue(npc) { chatNpc(neutral, "I want ${crop.paymentCount} dragonfruit for that.") }
                return
            }
            // Protected only once the fee is really gone.
            if (invDel(inv, fee, crop.paymentCount).failure) return
            state.protected = true
            player.save(patch, state)
            startDialogue(npc) {
                chatNpc(happy, "That'll do nicely, sir. Leave it with me - I'll make sure that patch grows for you.")
            }
            return
        }
        val coins = FarmingData.REDWOOD_REMOVAL_COINS
        if (invTotal(inv, RedwoodObjs.coins) < coins) {
            startDialogue(npc) { chatNpc(neutral, "I'll want 2000 Coins to chop down your redwood. These take ages!") }
            return
        }
        val pay = choice2("Yes.", true, "No.", false, title = "Pay 2000 Coins to have your tree chopped down?")
        if (!pay || invTotal(inv, RedwoodObjs.coins) < coins) return
        if (invDel(inv, RedwoodObjs.coins, coins).failure) return
        mes("Alexandra sets to work...")
        empty(patch)
    }

    /* The Farming Guild's anima patch (Wiki "Anima seed") */

    /**
     * Inspect on the anima patch. Unsourced: the Wiki gives no Inspect text for it, so this shows
     * the plant's Wiki examine line for its stage ("Attas plant" / "Iasor plant" / "Kronos plant"
     * infoboxes, examine1-7: sapling, growing, grown, withering, dead), or the framework's
     * empty-patch line.
     */
    private fun ProtectedAccess.inspectAnima(patch: Patch) {
        val crop = player.state(patch).crop
        if (crop == null) {
            inspect(patch)
            return
        }
        val name = crop.key.replaceFirstChar { it.uppercase() }
        val article = if (crop.key.first() in "aeiou") "An" else "A"
        val stage = player.stage(patch, crop)
        mes(
            when {
                stage == 0 -> "$article $name plant sapling has been planted in this anima patch."
                stage < ANIMA_GROWN_STAGE -> "$article $name plant is growing in this anima patch."
                stage < ANIMA_WITHERING_STAGE -> "A fully grown $name plant"
                stage < crop.cycles -> "This $name plant looks like it is almost out of energy."
                else -> "This $name plant has died."
            }
        )
    }

    /**
     * Wiki "Attas plant": while it lives the chance to save a harvest life is raised by 5% of its
     * base ("the benefits will remain until death": the dead stage comes after 8 x 640 min).
     *
     * A living iasor lowers disease odds ([advanceDisease], [FarmingData.iasorChance]).
     * Deferred: Kronos's chance to skip a growth stage (the Wiki gives no rate, and growth here is
     * computed from the planting minute, not rolled per cycle). It grows, shows, inspects and
     * clears like the attas.
     */
    private fun Player.attasAlive(): Boolean = animaAlive("attas")

    /** The anima patch holds [key] and it has not died (8 x 640 min). */
    private fun Player.animaAlive(key: String): Boolean {
        val patch = animaPatch
        val crop = state(patch).crop ?: return false
        return crop.key == key && stage(patch, crop) < crop.cycles
    }

    private val animaPatch: Patch by lazy { FarmingData.patches.first { it.key == FarmingData.ANIMA_PATCH } }

    /* Compost bins: [state varp] bits 0-3 count, 4-5 phase (0 filling, 1 closed, 2 open), 6 super;
     * [time varp] minute the bin was closed. */

    private fun Player.binState(bin: Bin): Int = vars[FarmingVarps.byName.getValue(bin.stateVarp)]

    private fun Player.saveBin(bin: Bin, count: Int, phase: Int, closed: Int? = null, superBin: Boolean = isSuperBin(bin)) {
        val stateVarp = FarmingVarps.byName.getValue(bin.stateVarp)
        val flag = if (superBin && count > 0) BIN_SUPER_FLAG else 0
        VarPlayerIntMapSetter.set(this, stateVarp, count or (phase shl 4) or flag)
        if (closed != null) {
            VarPlayerIntMapSetter.set(this, FarmingVarps.byName.getValue(bin.timeVarp), closed)
        }
        refresh(this)
    }

    private fun Player.isSuperBin(bin: Bin): Boolean = (binState(bin) and BIN_SUPER_FLAG) != 0

    private fun Player.binRotted(bin: Bin): Boolean {
        val minutes = if (isSuperBin(bin)) FarmingData.SUPER_ROT_MINUTES else FarmingData.ROT_MINUTES
        return nowMinutes() - vars[FarmingVarps.byName.getValue(bin.timeVarp)] >= minutes
    }

    private fun Player.binValue(bin: Bin): Int {
        val state = binState(bin)
        val count = state and 15
        // Cache multiloc (farming_compost_bin_*): supercompost fills 33+, opens 48+, rots 95, ready 112+.
        val sup = (state and BIN_SUPER_FLAG) != 0
        return when ((state shr 4) and 3) {
            0 -> if (count == 0) 0 else if (sup) BIN_SUPER_FILL + count - 1 else count
            1 ->
                when {
                    !binRotted(bin) -> if (sup) BIN_SUPER_ROTTING else BIN_ROTTING
                    sup -> BIN_SUPER_READY + count - 1
                    else -> BIN_READY + count - 1
                }
            else -> if (count == 0) 0 else if (sup) BIN_SUPER_OPEN + count - 1 else BIN_OPEN + count - 1
        }
    }

    private fun ProtectedAccess.fillBin(bin: Bin, objId: Int, superItem: Boolean) {
        val state = player.binState(bin)
        val count = state and 15
        if (((state shr 4) and 3) != 0 || count >= BIN_SIZE) {
            mes("The compost bin is too full to put anything else in it.")
            return
        }
        val type = objTypes[objId] ?: return
        val added = minOf(BIN_SIZE - count, invTotal(inv, type))
        if (added <= 0) return
        invDel(inv, type, added)
        anim(FarmingSeqs.bin)
        // Any regular compostable turns the whole bin into regular compost (Wiki).
        val superBin = superItem && (count == 0 || player.isSuperBin(bin))
        player.saveBin(bin, count + added, 0, superBin = superBin)
        mes("You fill the compost bin with ${type.name.lowercase()}.")
    }

    private fun ProtectedAccess.closeBin(bin: Bin) {
        val state = player.binState(bin)
        if (((state shr 4) and 3) != 0 || (state and 15) < BIN_SIZE) return
        anim(FarmingSeqs.bin)
        player.saveBin(bin, BIN_SIZE, 1, closed = nowMinutes())
        mes("You close the compost bin, and the contents start to rot.")
    }

    private fun ProtectedAccess.openBin(bin: Bin) {
        val state = player.binState(bin)
        if (((state shr 4) and 3) != 1) return
        if (!player.binRotted(bin)) {
            mes("The compost bin is still rotting; give it a while longer.")
            return
        }
        anim(FarmingSeqs.bin)
        player.saveBin(bin, state and 15, 2)
        mes("You open the compost bin.")
    }

    private fun ProtectedAccess.takeCompost(loc: BoundLocInfo, bin: Bin, op: Int) {
        val state = player.binState(bin)
        val count = state and 15
        if (((state shr 4) and 3) != 2 || count == 0) {
            mes("There is no compost ready to take.")
            return
        }
        if (invTotal(inv, FarmingObjs.bucket) == 0) {
            mes("You need an empty bucket to take compost.")
            return
        }
        if (actionDelay > mapClock) {
            reop(loc, op)
            return
        }
        anim(FarmingSeqs.bin)
        invDel(inv, FarmingObjs.bucket)
        val sup = player.isSuperBin(bin)
        invAdd(inv, if (sup) FarmingObjs.supercompost else FarmingObjs.compost)
        val takeXp = if (sup) SUPERCOMPOST_TAKE_XP else COMPOST_TAKE_XP
        statAdvance(stats.farming, takeXp * xpMods.get(player, stats.farming))
        player.saveBin(bin, count - 1, if (count - 1 == 0) 0 else 2)
        actionDelay = mapClock + 2
        if (count - 1 > 0 && invTotal(inv, FarmingObjs.bucket) > 0) reop(loc, op)
    }

    private fun ProtectedAccess.dumpBin(bin: Bin) {
        player.saveBin(bin, 0, 0)
        mes("You empty the compost bin.")
    }

    /**
     * Wiki "Compost potion" / "Compost Bin" / Transcript:Compost potion: one dose on an opened bin
     * of regular compost turns all of it into supercompost; an empty bin or one of any other
     * compost is refused with the transcript's boxes.
     */
    private suspend fun ProtectedAccess.compostPotion(bin: Bin, potion: ObjType, next: ObjType) {
        val state = player.binState(bin)
        val count = state and 15
        val phase = (state shr 4) and 3
        if (count == 0) {
            mesbox("The compost bin is empty.")
            return
        }
        if (phase == 0) {
            mes("The compost bin doesn't contain any compost yet.") // Authored (not Wiki)
            return
        }
        if (phase == 1) {
            // Wiki "Compost Bin": compost is upgraded once the bin has been opened.
            mes("You need to open the compost bin first.") // Authored (not Wiki)
            return
        }
        if (player.isSuperBin(bin)) {
            mesbox("You can only apply supercompost potion to a bin containing normal compost.")
            return
        }
        invDel(inv, potion)
        // Unsourced: the last dose leaves an empty vial, as other potions do.
        invAdd(inv, next)
        player.saveBin(bin, count, 2, superBin = true)
        mes("You apply the potion to the compost in the compost bin.")
        mes("The compost transforms into supercompost.")
    }

    /* Tool leprechaun store: [store varp] bits 0-4 rake/dibber/spade/secateurs/trowel,
     * 5-8 watering can (charges + 1, 0 = none), 9-13 buckets, 14-21 compost, 22-29 supercompost. */

    private val storeTools by lazy {
        listOf(
            FarmingObjs.rake,
            FarmingObjs.dibber,
            FarmingObjs.spade,
            FarmingObjs.secateurs,
            FarmingObjs.trowel,
        )
    }

    /** Counted store slots: obj, bit shift, bit width. */
    private val storeCounts: List<Triple<() -> ObjType, Int, Int>> =
        listOf(
            Triple({ FarmingObjs.bucket }, 9, 5),
            Triple({ FarmingObjs.compost }, 14, 8),
            Triple({ FarmingObjs.supercompost }, 22, 8),
        )

    private fun Player.store(): Int = vars[FarmingVarps.byName.getValue(FarmingData.STORE_VARP)]

    private fun Player.saveStore(value: Int) {
        VarPlayerIntMapSetter.set(this, FarmingVarps.byName.getValue(FarmingData.STORE_VARP), value)
    }

    private fun field(value: Int, shift: Int, bits: Int): Int =
        (value shr shift) and ((1 shl bits) - 1)

    private fun withField(value: Int, shift: Int, bits: Int, field: Int): Int {
        val mask = ((1 shl bits) - 1) shl shift
        return (value and mask.inv()) or ((field shl shift) and mask)
    }

    private suspend fun ProtectedAccess.toolStore(npc: Npc) {
        var choice = 0
        startDialogue(npc) {
            chatNpc(happy, "Ah, 'tis a grand day to be farming! Want me to look after your tools?")
            choice =
                choice3(
                    "Yes, store my farming tools and compost.",
                    1,
                    "I'd like some tools back, please.",
                    2,
                    "No thanks.",
                    3,
                )
        }
        when (choice) {
            1 -> storeAll()
            2 -> withdrawMenu(npc)
        }
    }

    private fun ProtectedAccess.storeAll() {
        var value = player.store()
        var stored = 0
        for ((index, tool) in storeTools.withIndex()) {
            if (field(value, index, 1) == 0 && invTotal(inv, tool) > 0) {
                invDel(inv, tool)
                value = withField(value, index, 1, 1)
                stored++
            }
        }
        if (field(value, 5, 4) == 0) {
            val cans = FarmingObjs.watering_cans
            val best = cans.indices.reversed().firstOrNull { invTotal(inv, cans[it]) > 0 }
            if (best != null) {
                invDel(inv, cans[best])
                value = withField(value, 5, 4, best + 1)
                stored++
            }
        }
        for ((obj, shift, bits) in storeCounts) {
            val updated = storeCount(value, obj(), shift, bits)
            if (updated != value) stored++
            value = updated
        }
        player.saveStore(value)
        if (stored > 0) {
            mes("The leprechaun stores your items.")
        } else {
            mes("You have nothing the leprechaun can store.")
        }
    }

    private fun ProtectedAccess.storeCount(value: Int, obj: ObjType, shift: Int, bits: Int): Int {
        val have = field(value, shift, bits)
        val room = (1 shl bits) - 1 - have
        val moved = minOf(room, invTotal(inv, obj))
        if (moved <= 0) return value
        invDel(inv, obj, moved)
        return withField(value, shift, bits, have + moved)
    }

    private suspend fun ProtectedAccess.withdrawMenu(npc: Npc) {
        var pick = 0
        startDialogue(npc) {
            pick =
                choice5("Rake", 1, "Seed dibber", 2, "Spade", 3, "Secateurs", 4, "More...", 5)
            if (pick == 5) {
                pick =
                    choice5(
                        "Gardening trowel",
                        5,
                        "Watering can",
                        6,
                        "All my buckets",
                        7,
                        "All my compost",
                        8,
                        "All my supercompost",
                        9,
                    )
            }
        }
        var value = player.store()
        when (pick) {
            in 1..5 -> {
                val index = pick - 1
                if (field(value, index, 1) == 0) {
                    mes("The leprechaun isn't storing one of those for you.")
                    return
                }
                if (inv.isFull()) {
                    mes("You don't have enough inventory space.")
                    return
                }
                value = withField(value, index, 1, 0)
                invAdd(inv, storeTools[index])
            }
            6 -> {
                val can = field(value, 5, 4)
                if (can == 0 || inv.isFull()) {
                    mes("You can't take a watering can back right now.")
                    return
                }
                value = withField(value, 5, 4, 0)
                invAdd(inv, FarmingObjs.watering_cans[can - 1])
            }
            7 -> value = withdrawCount(value, FarmingObjs.bucket, 9, 5)
            8 -> value = withdrawCount(value, FarmingObjs.compost, 14, 8)
            9 -> value = withdrawCount(value, FarmingObjs.supercompost, 22, 8)
            else -> return
        }
        player.saveStore(value)
    }

    private fun ProtectedAccess.withdrawCount(
        value: Int,
        obj: ObjType,
        shift: Int,
        bits: Int,
    ): Int {
        val have = field(value, shift, bits)
        val moved = minOf(have, inv.freeSpace())
        if (moved <= 0) {
            mes("You can't take any of those back right now.")
            return value
        }
        invAdd(inv, obj, moved)
        return withField(value, shift, bits, have - moved)
    }

    private fun ProtectedAccess.noteProduce(objId: Int) {
        val type = objTypes[objId] ?: return
        if (type.certlink <= 0 || type.certtemplate > 0) {
            mes("The leprechaun can't note that.")
            return
        }
        val count = invTotal(inv, type)
        invDel(inv, type, count)
        invAdd(inv, type, count, cert = true)
        mes("The leprechaun exchanges your items for banknotes.")
    }

    private fun opIndex(type: UnpackedLocType, label: String): Int =
        type.op.indexOfFirst { it.equals(label, ignoreCase = true) } + 1

    private fun ProtectedAccess.reop(loc: BoundLocInfo, op: Int) {
        when (op) {
            1 -> opLoc1(loc)
            2 -> opLoc2(loc)
            3 -> opLoc3(loc)
            4 -> opLoc4(loc)
        }
    }

    private companion object {
        /** Wiki "Fertile Soil": 18 Farming xp per cast. */
        const val FERTILE_SOIL_FARMING_XP = 18.0
        /** Wiki "Cure Plant": "awards the player with 91.5 Farming experience and 60 Magic". */
        const val CURE_PLANT_FARMING_XP = 91.5
        /** FarmingData's Morytania herb patch (Port Phasmatys, "morytania" area). */
        const val MORYTANIA_HERB = "morytania_herb"
        /** Wiki "Tree roots (Farming)": at most 4 roots, one more per 8 levels above the tree's. */
        const val MAX_ROOTS = 4
        const val ROOT_LEVEL_STEP = 8
        /** The flower patches' multiloc child for a scarecrow (farming_scarecrow; 33-35 are it with weeds). */
        const val SCARECROW_VALUE = 36
        /** Wiki "Scarecrow": Farming 23, 25 xp. */
        const val SCARECROW_LEVEL = 23
        const val SCARECROW_XP = 25.0
        const val ULTRACOMPOST_ASH = 2
        const val ULTRACOMPOST_XP = 1.1
        /** Barbarian Training lesson states (cache varbits, content/quests barbariantraining). */
        const val BARBARIAN_TAUGHT = 1
        const val BARBARIAN_DONE = 2
        const val BARBARIAN_REPORTED = 3
        const val BARBARIAN_MAX_FAILS = 2

        /** The diseased stage locs' ops (cache: herbs "Cure", trees and fruit trees "Prune"). */
        val DISEASE_OPS = setOf("cure", "prune")

        val PATCH_OPS =
            setOf(
                "rake",
                "harvest",
                "pick",
                "clear",
                "inspect",
                "guide",
                "check-health",
                // The fully harvested celastrus tree (Wiki: "Chop").
                "chop",
                "chop down",
                "chop-down",
                // The checked redwood's four sides (Wiki "Redwood tree (Farming)": "Cut").
                "cut",
                "close",
                "open",
                "take",
                "dump",
            )
        /** Farming guide tab (`skill_guide_subsections`) per kind; 8 is "Special". */
        fun guideTab(kind: Kind): Int =
            when (kind) {
                Kind.Allotment -> 1
                Kind.Hops -> 2
                Kind.Tree -> 3
                Kind.FruitTree -> 4
                Kind.Bush -> 5
                Kind.Flower -> 6
                Kind.Herb -> 7
                Kind.Cactus,
                Kind.Hardwood,
                Kind.Belladonna,
                Kind.Mushroom,
                Kind.SpiritTree,
                Kind.Celastrus,
                // The guide's special tab rows (dbrows skill_feature_farming_special_redwood_logs
                // and skill_feature_farming_special_anima_*).
                Kind.Redwood,
                Kind.Anima -> 8
            }

        /** Kinds with a health check once grown. */
        val TREE_LIKE =
            setOf(
                Kind.Tree, Kind.FruitTree, Kind.Bush, Kind.Cactus, Kind.Hardwood, Kind.SpiritTree, Kind.Celastrus,
                Kind.Redwood,
            )

        /** The redwood's choppable sides (Wiki: "four spaces for chopping"). */
        const val REDWOOD_SIDES = 4

        /**
         * Anima stages by growth cycles done (cache farming_transmit_m: +0 seedling, +1..+3 growing,
         * +4..+6 grown, +7 withering, +8 dead; the plant pages' examine1-7 follow the same order).
         */
        const val ANIMA_GROWN_STAGE = 4
        const val ANIMA_WITHERING_STAGE = 7
        const val CHOP_TICKS = 4
        const val STUMP_CHANCE = 8
        const val BRANCH_MINUTES = 5
        const val MAX_BRANCHES = 6
        const val BIN_SIZE = 15
        const val BIN_OPEN = 16
        const val BIN_ROTTING = 31
        const val BIN_READY = 80
        const val COMPOST_TAKE_XP = 4.5
        const val SUPERCOMPOST_TAKE_XP = 8.5
        val SECATEURS_KINDS = setOf(Kind.Herb, Kind.Allotment, Kind.Hops)
        const val BIN_SUPER_FLAG = 64
        const val BIN_SUPER_FILL = 33
        const val BIN_SUPER_OPEN = 48
        const val BIN_SUPER_ROTTING = 95
        const val BIN_SUPER_READY = 112
        const val REFRESH_TICKS = 8

        /** Wiki "Disease (Farming)": chances are out of 128 (a roll of 0-127). */
        const val DISEASE_ROLL = 128
        const val RAKE_TICKS = 4
        const val HARVEST_TICKS = 3
    }
}
