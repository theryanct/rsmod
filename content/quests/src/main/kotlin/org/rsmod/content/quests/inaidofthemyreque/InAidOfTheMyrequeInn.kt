package org.rsmod.content.quests.inaidofthemyreque

import jakarta.inject.Inject
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.agilityLvl
import org.rsmod.api.player.stat.baseMiningLvl
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.passThroughWall
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.CELLAR_CLEARED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.FED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.IN_AID_OF_THE_MYREQUE
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.IN_CELLAR
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.RUBBLE_CLEARED
import org.rsmod.content.quests.inaidofthemyreque.InAidOfTheMyreque.Companion.TRAPDOOR_OPEN
import org.rsmod.game.inv.InvObj
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * In Aid of the Myreque, part 2: the inn (QH 60-110).
 *
 * The broken wall of the inn south of Razvan is climbed (25 Agility); a pickaxe clears the rubble
 * over the trapdoor (`burgh_inn_colapsed_wall`, 15 Mining; QH 60/70 -> 80); the trapdoor opens
 * (`burgh_inn_trapdoor`, 90) and leads down to the cellar (100). There each rubble pile is mined
 * (`burgh_rubble_a_1..3` -> `burgh_rubble_a_4`), then scooped with a spade or a pot into a bucket
 * (3 loads a bucket: `burgh_rubble_bucket_1..3`), which can only be emptied on the rubble pile
 * outside the inn. Clearing the cellar (`burgh_inn_rubble_pile` counts the loads) shows the wall
 * plaque (110). Rubble now and then drops rubbish too big for the bucket (nails, a rock, broken
 * glass), and once each the plaster fragment and the dusty scroll.
 *
 * Authored: the Wiki gives the 3-load bucket and the "bring 5 buckets" advice but no count, so the
 * cellar takes 15 loads ([LOADS], `burgh_inn_rubble_pile`'s 4 bits). The cellar's rubble isn't in
 * the map (OSRS spawns it in the cellar the player is in), so [RUBBLE] places six piles on the
 * quest cellar (plane 1, the copy with the dug-up soil); the world is shared, so a scooped pile is
 * put back at once (the Wiki: rubble reappears) and each player's own loads count. The rubbish
 * comes 1 in [RUBBISH_CHANCE] scoops; the climb needs 25 Agility and the trapdoor rubble 15
 * Mining (the quest's requirements; the Wiki doesn't say which step uses them).
 */
class InAidOfTheMyrequeInn
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
    private val random: GameRandom,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(InAidOfTheMyreque::class.java, "inaidofthemyreque") }

    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, InnLocs.climb_over, "Climb-over") { climbWall(it) }
        onOpLocU(InnLocs.rubble_blocked) { useOnTrapdoorRubble(it.objType) }
        onLocOpLabel(locTypes, InnLocs.trapdoor_closed, "Open") { openTrapdoor() }
        onLocOpLabel(locTypes, InnLocs.trapdoor_open, "Close") { vars[InnVarBits.trapdoor] = 0 }
        onLocOpLabel(locTypes, InnLocs.trapdoor_open, "Climb-down") { climbDown() }
        onLocOpLabel(locTypes, InnLocs.ladder_up, "Climb-up") { telejump(INN_FLOOR) }
        for (rubble in InnLocs.rubble) onLocOpLabel(locTypes, rubble, "Mine") { mineRubble(it) }
        onLocOpLabel(locTypes, InnLocs.rubble_mined, "Remove") { removeRubble(it) }
        for (bucket in InnObjs.buckets) {
            onHeldOpLabel(objTypes, bucket, "Empty") { emptyHere() }
            onOpLocU(InnLocs.outside_pile, bucket) { emptyOnPile(it.objType) }
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(IN_AID_OF_THE_MYREQUE)

    private fun ProtectedAccess.advance(to: Int) {
        if (state < to) player.setQuestState(IN_AID_OF_THE_MYREQUE, to)
    }

    private suspend fun ProtectedAccess.section(title: String, hooks: SimpleQuestHooks = SimpleQuestHooks()) =
        runQuestSection(null, dialogue, title, hooks)

    /* Into the inn */

    private suspend fun ProtectedAccess.climbWall(wall: BoundLocInfo) {
        if (player.agilityLvl < AGILITY) {
            mes("You need an Agility level of 25 to climb over this wall.") // Authored (not Wiki).
            return
        }
        passThroughWall(wall)
    }

    private suspend fun ProtectedAccess.useOnTrapdoorRubble(obj: UnpackedObjType) {
        if (!obj.internalName.orEmpty().endsWith("pickaxe")) {
            mes("Nothing interesting happens.")
            return
        }
        if (state < FED || vars[InnVarBits.collapsed_wall] == 1) {
            mes("Nothing interesting happens.")
            return
        }
        if (player.baseMiningLvl < MINING) {
            mes("You need a Mining level of 15 to clear this rubble.") // Authored (not Wiki).
            return
        }
        section("Clearing the entrance to the basement")
        vars[InnVarBits.collapsed_wall] = 1
        // QH 40/50 (Razvan, skippable) and 60/70: the rubble is cleared from the trapdoor.
        if (state < RUBBLE_CLEARED) advance(RUBBLE_CLEARED)
    }

    private fun ProtectedAccess.openTrapdoor() {
        if (vars[InnVarBits.collapsed_wall] == 0) return
        vars[InnVarBits.trapdoor] = 1
        if (state == RUBBLE_CLEARED) advance(TRAPDOOR_OPEN)
    }

    private fun ProtectedAccess.climbDown() {
        placeRubble()
        telejump(CELLAR_LANDING)
        if (state == TRAPDOOR_OPEN) advance(IN_CELLAR)
    }

    /* The cellar */

    /** Puts any missing rubble pile back (spawned locs: the cellar's rubble isn't in the map). */
    private fun placeRubble() {
        for ((index, tile) in RUBBLE.withIndex()) {
            if (InnLocs.allRubble.any { locRepo.findExact(tile, it) != null }) continue
            locRepo.add(tile, variant(index), Int.MAX_VALUE, LocAngle.North, LocShape.CentrepieceStraight)
        }
    }

    private fun variant(index: Int) = InnLocs.rubble[index % InnLocs.rubble.size]

    private suspend fun ProtectedAccess.mineRubble(rubble: BoundLocInfo) {
        if (!carriesPickaxe()) {
            mes("You need a pickaxe to mine this rubble.") // Authored (not Wiki).
            return
        }
        mes("You swing your pickaxe at the rubble...") // Authored (not Wiki).
        delay(MINE_TICKS)
        locRepo.change(rubble, InnLocs.rubble_mined, Int.MAX_VALUE)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Mining rubble:" to { vars[InnVarBits.rubble_pile] > 0 },
                        "Upon clearing the first piece of rubble:" to { vars[InnVarBits.rubble_pile] == 0 },
                    )
            )
        section("Clearing the basement", hooks)
    }

    private fun ProtectedAccess.carriesPickaxe(): Boolean =
        inv.any { it != null && objType(it).internalName.orEmpty().endsWith("pickaxe") } ||
            player.worn.any { it != null && objType(it).internalName.orEmpty().endsWith("pickaxe") }

    private fun objType(obj: InvObj): ObjType = objTypes[obj]

    private suspend fun ProtectedAccess.removeRubble(rubble: BoundLocInfo) {
        val scoop =
            when {
                InnObjs.spade in inv -> "With a spade:"
                InnObjs.pot in inv -> "With a pot:"
                else -> {
                    mes("You need a spade or a pot to scoop up the rubble.") // Authored (not Wiki).
                    return
                }
            }
        val bucket = InnObjs.fillOrder.firstOrNull { it.first in inv }
        if (bucket == null) {
            mes("You need a bucket to put the rubble in.") // Authored (not Wiki).
            return
        }
        invDel(inv, bucket.first, 1)
        invAdd(inv, bucket.second, 1) // inline-rewards: allow the bucket takes a load
        locRepo.change(rubble, variant(RUBBLE.indexOf(rubble.coords).coerceAtLeast(0)), Int.MAX_VALUE)
        val loads = vars[InnVarBits.rubble_pile] + 1
        val counted = state == IN_CELLAR && loads <= LOADS
        if (counted) vars[InnVarBits.rubble_pile] = loads
        val find = if (counted) rubbish(loads) else null
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Scooping out the rubble:" to { true },
                        scoop to { true },
                        "Upon clearing a piece of rubble and receiving items:" to { find == Find.Rubbish },
                        "Upon clearing a piece of rubble and receiving a plaster fragment:" to {
                            find == Find.Plaster
                        },
                        "Upon clearing a piece of rubble and receiving a dusty scroll:" to { find == Find.Scroll },
                        "If inventory is full:" to { inv.isFull() },
                        "If inventory is not full:" to { !inv.isFull() },
                        "Upon clearing the last piece of rubble:" to { counted && loads == LOADS },
                    )
            )
        section("Clearing the basement", hooks)
        when (find) {
            Find.Plaster -> if (!inv.isFull()) invAdd(inv, InnObjs.plaster, 1) // inline-rewards: allow found in the rubble
            Find.Scroll -> if (!inv.isFull()) invAdd(inv, InnObjs.scroll, 1) // inline-rewards: allow found in the rubble
            Find.Rubbish -> {
                val (obj, count) = RUBBISH()[random.of(0, RUBBISH().size - 1)]
                invAddOrDrop(objRepo, obj, count)
            }
            null -> Unit
        }
        if (counted && loads == LOADS && state == IN_CELLAR) advance(CELLAR_CLEARED)
    }

    private enum class Find {
        Rubbish,
        Plaster,
        Scroll,
    }

    /** The plaster fragment and the dusty scroll turn up once each, partway through; else rubbish. */
    private fun ProtectedAccess.rubbish(loads: Int): Find? =
        when {
            loads == PLASTER_LOAD && InnObjs.plaster !in inv -> Find.Plaster
            loads == SCROLL_LOAD && InnObjs.scroll !in inv -> Find.Scroll
            random.of(1, RUBBISH_CHANCE) == 1 -> Find.Rubbish
            else -> null
        }

    /* Getting rid of the rubble */

    private suspend fun ProtectedAccess.emptyHere() {
        val inCellar = player.coords.x in CELLAR_X && player.coords.z in CELLAR_Z
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Trying to drop/empty when in the basement:" to { inCellar },
                        "Trying to drop/empty when in Burgh de Rott:" to { !inCellar },
                    ),
                rewrites = { it.replace("[drop/empty]", "empty") },
            )
        section("Getting rid of the rubble", hooks)
    }

    private fun ProtectedAccess.emptyOnPile(bucket: UnpackedObjType) {
        if (InnObjs.buckets.none { it.id == bucket.id }) return
        invDel(inv, bucket, 1)
        invAdd(inv, InnObjs.bucket, 1) // inline-rewards: allow the emptied bucket
        mes("You empty the bucket of rubble onto the pile.") // Authored (not Wiki).
    }

    companion object {
        private const val AGILITY = 25
        private const val MINING = 15
        const val LOADS = 15
        private const val MINE_TICKS = 3
        private const val RUBBISH_CHANCE = 4
        private const val PLASTER_LOAD = 5
        private const val SCROLL_LOAD = 10

        /** Inside the inn by the trapdoor (QH 3490,3232), and the cellar's foot of the ladder. */
        val INN_FLOOR = CoordGrid(3491, 3232, 0)
        val CELLAR_LANDING = CoordGrid(3490, 9631, 1)
        private val CELLAR_X = 3488..3500
        private val CELLAR_Z = 9620..9634

        /** The quest cellar's rubble (QH newBase 3489-3500 x 9622-9632; dug-up soil, no scenery). */
        val RUBBLE =
            listOf(
                CoordGrid(3491, 9627, 1),
                CoordGrid(3493, 9628, 1),
                CoordGrid(3494, 9626, 1),
                CoordGrid(3496, 9624, 1),
                CoordGrid(3497, 9626, 1),
                CoordGrid(3493, 9631, 1),
            )

        /** Wiki: 10 bronze, 5 iron, 3 steel, 2 black or 1 mithril nails, a rock, broken glass. */
        private val RUBBISH = {
            listOf(
                InnObjs.nails_bronze to 10,
                InnObjs.nails_iron to 5,
                InnObjs.nails_steel to 3,
                InnObjs.nails_black to 2,
                InnObjs.nails_mithril to 1,
                InnObjs.rock to 1,
                InnObjs.broken_glass to 1,
            )
        }
    }
}

internal object InnLocs : LocReferences() {
    val climb_over = find("burgh_inn_climb_over")
    val rubble_blocked = find("burgh_inn_rubble_blocked")
    val trapdoor_closed = find("burgh_inn_trapdoor_closed")
    val trapdoor_open = find("burgh_inn_trapdoor_open")
    val ladder_up = find("burgh_inn_basement_ladderup")
    val rubble = listOf(find("burgh_rubble_a_1"), find("burgh_rubble_a_2"), find("burgh_rubble_a_3"))
    val rubble_mined = find("burgh_rubble_a_4")
    val allRubble
        get() = rubble + rubble_mined
    val outside_pile = find("burgh_outside_rubble_pile")
}

internal object InnObjs : ObjReferences() {
    val bucket = find("bucket_empty")
    val buckets = listOf(find("burgh_rubble_bucket_1"), find("burgh_rubble_bucket_2"), find("burgh_rubble_bucket_3"))
    /** A bucket with room and what it becomes, fullest first (2 loads -> 3, 1 -> 2, empty -> 1). */
    val fillOrder
        get() = listOf(buckets[1] to buckets[2], buckets[0] to buckets[1], bucket to buckets[0])
    val spade = find("spade")
    val pot = find("pot_empty")
    val plaster = find("burgh_plaster_inscription_ivandis")
    val scroll = find("burgh_efaritay_info_scroll")
    val nails_bronze = find("nails_bronze")
    val nails_iron = find("nails_iron")
    val nails_steel = find("nails")
    val nails_black = find("nails_black")
    val nails_mithril = find("nails_mithril")
    val rock = find("rock")
    val broken_glass = find("broken_glass")
}

internal object InnVarBits : VarBitReferences() {
    val collapsed_wall = find("burgh_inn_colapsed_wall")
    val trapdoor = find("burgh_inn_trapdoor")
    val rubble_pile = find("burgh_inn_rubble_pile")
}
