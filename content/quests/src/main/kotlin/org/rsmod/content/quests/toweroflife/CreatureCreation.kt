package org.rsmod.content.quests.toweroflife

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.diaries.DiaryTier
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.toweroflife.TowerOfLife.Companion.TOWER_OF_LIFE
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Creature Creation (OSRS Wiki "Creature Creation", "Symbol of life", Transcript:Symbol of life):
 * the six Symbols of life in the Tower of Life basement, after the quest.
 *
 * - Use an ingredient on its altar to place it ("You place a/an/some X on the altar."); each
 *   altar's two placed items are saved (cache varbits tol_symbol_obj1-12; which bit is which altar
 *   is authored, Wiki table order). Noted items can't be used.
 * - Activate: places carried ingredients (the first-named item is placed even when the other is
 *   missing - Wiki transcript notes), then with both placed the Homunculus says "Here goes!" and
 *   the creature appears beside the altar and attacks.
 * - Inspect: the placed items and the symbol's text.
 * - Each creature always drops its ingredient (Wiki drops: noted after the Easy or Medium Ardougne
 *   diary); bones, the tea flask and its satchel are drop_tables.tsv.
 * - Killing a swordchick is Ardougne Medium "Kill a swordchick in the Tower of Life."
 *
 * Authored: the creature spawns 2 tiles from its altar towards the room's centre and stays
 * [CREATURE_TICKS]; an incompatible item gets "Nothing interesting happens."
 */
class CreatureCreation
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val random: GameRandom,
    private val aiInteractions: AiPlayerInteractions,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    /**
     * One altar: [first] is the ingredient Activate places on its own; [drop] the creature always
     * drops ([dropMin]-[dropMax], noted after [notedTier] of the Ardougne diary, if any).
     */
    private class Altar(
        val at: CoordGrid,
        val creature: NpcType,
        val first: Ingredient,
        val second: Ingredient,
        val symbol: String,
        val drop: ObjType,
        val dropMin: Int,
        val dropMax: Int,
        val notedTier: DiaryTier?,
    )

    /** [article] + [label] as in "You place a feather on the altar."; [need] as in "You need ... to do that." */
    private class Ingredient(
        val obj: ObjType,
        val article: String,
        val label: String,
        val placed: String,
        val need: String,
        val flag: VarBitType,
    )

    private val altars by lazy {
        listOf(
            Altar(
                CoordGrid(3058, 4410, 0),
                CcNpcs.newtroost,
                Ingredient(CcObjs.feather, "a", "feather", "There is a feather placed on the altar.", "a feather", CcVarBits.flags[0]),
                Ingredient(CcObjs.eye_of_newt, "an", "eye of newt", "There is an eye of newt placed on the altar.", "an eye of newt", CcVarBits.flags[1]),
                "Feather of chicken and eye of newt...",
                CcObjs.eye_of_newt, 4, 10, DiaryTier.Medium,
            ),
            Altar(
                CoordGrid(3018, 4410, 0),
                CcNpcs.unicow,
                Ingredient(CcObjs.unicorn_horn, "a", "unicorn horn", "There is a unicorn horn placed on the altar.", "a unicorn horn", CcVarBits.flags[2]),
                Ingredient(CcObjs.cow_hide, "a", "cow hide", "There is a cow hide placed on the altar.", "a cow hide", CcVarBits.flags[3]),
                "Horn of unicorn and hide of cow...",
                CcObjs.unicorn_horn, 2, 4, DiaryTier.Medium,
            ),
            Altar(
                CoordGrid(3043, 4361, 0),
                CcNpcs.spidine,
                Ingredient(CcObjs.red_spiders_eggs, "some", "red spider eggs", "There is some red spider eggs placed on the altar.", "some red spider eggs", CcVarBits.flags[4]),
                Ingredient(CcObjs.raw_sardine, "a", "raw sardine", "There is a raw sardine placed on the altar.", "a raw sardine", CcVarBits.flags[5]),
                "Red spider's eggs and a sardine raw...",
                CcObjs.red_spiders_eggs, 3, 6, DiaryTier.Medium,
            ),
            Altar(
                CoordGrid(3034, 4361, 0),
                CcNpcs.swordchick,
                Ingredient(CcObjs.raw_swordfish, "a", "raw swordfish", "There is a raw swordfish placed on the altar.", "a raw swordfish", CcVarBits.flags[6]),
                Ingredient(CcObjs.raw_chicken, "a", "raw chicken", "There is a raw chicken placed on the altar.", "a raw chicken", CcVarBits.flags[7]),
                "Swordfish raw and chicken uncooked...",
                CcObjs.feather, 10, 40, null,
            ),
            Altar(
                CoordGrid(3066, 4380, 0),
                CcNpcs.jubster,
                Ingredient(CcObjs.raw_jubbly, "some", "raw jubbly meat", "There is some raw jubbly meat placed on the altar.", "some raw jubbly meat", CcVarBits.flags[8]),
                Ingredient(CcObjs.raw_lobster, "a", "raw lobster", "There is a raw lobster placed on the altar.", "a raw lobster", CcVarBits.flags[9]),
                "Raw meat of jubbly bird and a lobster raw...",
                CcObjs.raw_jubbly, 3, 7, DiaryTier.Easy,
            ),
            Altar(
                CoordGrid(3012, 4380, 0),
                CcNpcs.frogeel,
                Ingredient(CcObjs.giant_frog_legs, "some", "giant frogs legs", "There is giant frogs legs placed on the altar.", "giant frogs legs", CcVarBits.flags[10]),
                Ingredient(CcObjs.raw_cave_eel, "a", "raw cave eel", "There is a raw cave eel placed on the altar.", "a raw cave eel", CcVarBits.flags[11]),
                "Legs of giant frog and a cave eel uncooked...",
                CcObjs.raw_cave_eel, 5, 10, DiaryTier.Easy,
            ),
        )
    }

    private val byCreature by lazy { altars.associateBy { it.creature.id } }

    override fun ScriptContext.startup() {
        onLocOpLabel(locTypes, CcLocs.altar, "Activate") { activate(it) }
        onLocOpLabel(locTypes, CcLocs.altar, "Inspect") { inspect(it) }
        for (ingredient in INGREDIENT_OBJS) onOpLocU(CcLocs.altar, ingredient) { useOn(it.loc, ingredient) }
        onEvent<NpcKilledEvent> { killed(npc, hero) }
    }

    private fun altarAt(loc: BoundLocInfo): Altar? = altars.firstOrNull { it.at == loc.coords }

    private fun placed(player: Player, ingredient: Ingredient): Boolean = player.vars[ingredient.flag] == 1

    private fun setPlaced(player: Player, ingredient: Ingredient, value: Boolean) {
        VarPlayerIntMapSetter.set(player, ingredient.flag, if (value) 1 else 0)
    }

    private fun ProtectedAccess.place(altar: Altar, ingredient: Ingredient): Boolean {
        if (placed(player, ingredient)) return true
        if (invTotal(inv, ingredient.obj) == 0) return false
        invDel(inv, ingredient.obj, 1)
        setPlaced(player, ingredient, true)
        return true
    }

    private suspend fun ProtectedAccess.useOn(loc: BoundLocInfo, obj: ObjType) {
        val altar = altarAt(loc) ?: return
        if (!player.isQuestComplete(TOWER_OF_LIFE)) {
            mes("Nothing interesting happens.") // Authored (not Wiki): before the quest is done.
            return
        }
        val ingredient = listOf(altar.first, altar.second).firstOrNull { it.obj.id == obj.id }
        if (ingredient == null) {
            mes("Nothing interesting happens.") // Authored (not Wiki).
            return
        }
        if (placed(player, ingredient)) {
            startDialogue { objbox(ingredient.obj, ingredient.placed) }
            return
        }
        place(altar, ingredient)
        val other = if (ingredient === altar.first) altar.second else altar.first
        val text = "You place ${ingredient.article} ${ingredient.label} on the altar."
        startDialogue {
            if (placed(player, other)) {
                objbox(ingredient.obj, "$text You have all the materials necessary to activate this altar!")
            } else {
                objbox(ingredient.obj, text)
            }
        }
    }

    private suspend fun ProtectedAccess.inspect(loc: BoundLocInfo) {
        val altar = altarAt(loc) ?: return
        val first = placed(player, altar.first)
        val second = placed(player, altar.second)
        if (first && second) {
            doubleobjbox(altar.first.obj, altar.second.obj, "You have all the materials necessary to activate this altar!")
        } else if (first) {
            objbox(altar.first.obj, altar.first.placed)
        } else if (second) {
            objbox(altar.second.obj, altar.second.placed)
        }
        doubleobjbox(
            altar.first.obj,
            altar.second.obj,
            "You see some text scrolled above the altar on a symbol: ${altar.symbol}",
        )
    }

    private suspend fun ProtectedAccess.activate(loc: BoundLocInfo) {
        val altar = altarAt(loc) ?: return
        if (!player.isQuestComplete(TOWER_OF_LIFE)) {
            mes("Nothing interesting happens.") // Authored (not Wiki): before the quest is done.
            return
        }
        // Wiki: the first-named item goes on even when the other is missing; the other doesn't.
        val haveFirst = place(altar, altar.first)
        val haveSecond = haveFirst && place(altar, altar.second)
        val homunculus = npcTypes[CcNpcs.homunculus]
        if (!haveFirst || !haveSecond) {
            val missing = if (!haveFirst) altar.first else altar.second
            val noneCarried = !haveFirst && invTotal(inv, altar.second.obj) == 0 && !placed(player, altar.second)
            startDialogue {
                if (noneCarried) {
                    chatNpcSpecific("Homunculus", homunculus, neutral, "You no haveee the two materials need.")
                } else {
                    objbox(missing.obj, "You need ${missing.need} to do that.")
                }
            }
            return
        }
        setPlaced(player, altar.first, false)
        setPlaced(player, altar.second, false)
        startDialogue {
            chatNpcSpecific("Homunculus", homunculus, neutral, "You haveee materials need. Here goes!")
        }
        val toward = CoordGrid(altar.at.x + 2 * sign(CENTRE.x - altar.at.x), altar.at.z + 2 * sign(CENTRE.z - altar.at.z), 0)
        val npc = Npc(npcTypes[altar.creature], toward)
        npcRepo.add(npc, CREATURE_TICKS)
        npc.opPlayer2(player, aiInteractions)
    }

    private fun killed(npc: Npc, hero: Player) {
        val altar = byCreature[npc.type.id] ?: return
        val count = altar.dropMin + random.of(altar.dropMax - altar.dropMin + 1)
        val tier = altar.notedTier
        // PROBE (must-fail sabotage, never merge): the Easy tier no longer notes Jubster/Frogeel drops.
        val noted = tier != null && tier != DiaryTier.Easy && diaries.tierComplete(hero, DiaryRegion.Ardougne, tier)
        val obj = if (noted) objTypes.cert(objTypes[altar.drop]) else altar.drop
        objRepo.add(obj, npc.coords, DROP_TICKS, hero, count)
        if (altar.creature.id == CcNpcs.swordchick.id) diaries.complete(hero, DiaryTask.ArdySwordchick)
    }

    private fun sign(v: Int): Int = if (v > 0) 1 else if (v < 0) -1 else 0

    private companion object {
        /** The basement's middle (Wiki map pin). */
        val CENTRE = CoordGrid(3039, 4384, 0)
        const val CREATURE_TICKS = 500
        const val DROP_TICKS = 200

        val INGREDIENT_OBJS by lazy {
            listOf(
                CcObjs.feather, CcObjs.eye_of_newt, CcObjs.unicorn_horn, CcObjs.cow_hide,
                CcObjs.red_spiders_eggs, CcObjs.raw_sardine, CcObjs.raw_swordfish, CcObjs.raw_chicken,
                CcObjs.raw_jubbly, CcObjs.raw_lobster, CcObjs.giant_frog_legs, CcObjs.raw_cave_eel,
            )
        }
    }
}

internal object CcLocs : LocReferences() {
    val altar = find("tol_lifesymbol_alter")
}

internal object CcNpcs : NpcReferences() {
    val homunculus = find("tol_homonculus_nocage")
    val newtroost = find("tol_newtroost")
    val unicow = find("tol_unicow")
    val spidine = find("tol_spidine")
    val swordchick = find("tol_swordchick")
    val jubster = find("tol_jubster")
    val frogeel = find("tol_frogeel")
}

internal object CcObjs : ObjReferences() {
    val feather = find("feather")
    val eye_of_newt = find("eye_of_newt")
    val unicorn_horn = find("unicorn_horn")
    val cow_hide = find("cow_hide")
    val red_spiders_eggs = find("red_spiders_eggs")
    val raw_sardine = find("raw_sardine")
    val raw_swordfish = find("raw_swordfish")
    val raw_chicken = find("raw_chicken")
    val raw_jubbly = find("100_jubbly_meat_raw")
    val raw_lobster = find("raw_lobster")
    val giant_frog_legs = find("giant_frog_legs")
    val raw_cave_eel = find("raw_cave_eel")
}

/** Cache varbits tol_symbol_obj1-12 (varp tol_main2 bits 10-21): one per altar ingredient. */
internal object CcVarBits : VarBitReferences() {
    val flags = (1..12).map { find("tol_symbol_obj$it") }
}
