package org.rsmod.content.quests.recipefordisaster.dwarf

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.hands
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onOpObj3
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.recipefordisaster.DWARF_FREED
import org.rsmod.content.quests.recipefordisaster.RfdLocs
import org.rsmod.content.quests.recipefordisaster.RfdNpcs
import org.rsmod.content.quests.recipefordisaster.RfdObjs
import org.rsmod.content.quests.recipefordisaster.RfdRequirements
import org.rsmod.content.quests.recipefordisaster.RfdRequirements.meets
import org.rsmod.content.quests.recipefordisaster.RfdStatues
import org.rsmod.content.quests.recipefordisaster.councilLeft
import org.rsmod.content.quests.recipefordisaster.freeMember
import org.rsmod.content.quests.recipefordisaster.setVarbit
import org.rsmod.content.quests.recipefordisaster.varbit
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.isType
import org.rsmod.game.obj.Obj
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Recipe for Disaster: Freeing the Mountain Dwarf (OSRS Wiki, Transcript:Recipe for Disaster/Freeing
 * the Mountain Dwarf). Cache row `subquest_rfd_dwarf`, var `hundred_dwarf_quest` (Quest Helper
 * RFDDwarf): 0 not inspected, 10 inspected, 20 met Rohak, 30 Rohak drunk, 40 paid, 50 cake made, 60
 * freed. `hundred_dwarf_beer` = the Rising Sun's Asgoldian ale secret; `hundred_dwarf_multi_dad`
 * picks Rohak's npc (0 "An old Dwarf", 1 Rohak, 2 drunk Rohak).
 *
 * Simplified: the four ales count only while the player stays logged in (Rohak "sobers up" on a
 * logout); OSRS's slow cooling of a banked hot cake is not built (ice gloves or an icefiend).
 */
class RfdDwarf
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val statues: RfdStatues,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(RfdDwarf::class.java, "rfd_mountain_dwarf") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Aris" to RfdNpcs.aris,
            "Rohak" to DwarfNpcs.rohak,
            "An old Dwarf" to DwarfNpcs.old_dwarf,
        ).mapValues { npcTypes[it.value] }
    }

    /** transient: the Asgoldian ales Rohak has had this session (a logout sobers him up). */
    private val alesDrunk = HashMap<Int, Int>()

    override fun ScriptContext.startup() {
        QuestRewards.register(RFD_DWARF) {
            for (stat in listOf(stats.slayer, stats.cooking)) statAdvance(stat, SKILL_XP * xpMods.get(player, stat))
        }
        statues.register(RfdLocs.statue_dwarf) { inspect() }
        with(QuestTalk) {
            for (rohak in DwarfNpcs.rohaks) {
                register(npcTypes, rohak, RFD_DWARF, wants = { true }) { talkRohak(it) }
            }
            for (barmaid in DwarfNpcs.barmaids) {
                register(npcTypes, barmaid, RFD_DWARF, wants = { state in DWARF_INSPECTED until DWARF_FREED }) {
                    talkBarmaid(it)
                }
            }
        }
        for (rohak in DwarfNpcs.rohaks) {
            onOpNpcU(rohak, DwarfObjs.asgoldian_ale) { talkRohak(it.npc) }
            for (obj in DwarfObjs.cake_ingredients) onOpNpcU(rohak, obj) { talkRohak(it.npc) }
        }
        onOpHeldU(RfdObjs.coins, DwarfObjs.asgarnian_ale) { makeAsgoldian() }
        onOpObj3(DwarfObjs.hot_cake) { takeHotCake(it.obj) }
        onOpLocU(RfdLocs.statue_dwarf, DwarfObjs.cool_cake) { free() }
        onOpLocU(RfdLocs.statue_dwarf, DwarfObjs.hot_cake) { section(null, "Attempting to free the dwarf with a hot rock cake") }
        onEvent<NpcKilledEvent> { icefiendKilled(this) }
        // A logout sobers Rohak up (rsmod-backlog#1263: the count was never cleared).
        onPlayerLogout { alesDrunk.remove(player.uid.packed) }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(RFD_DWARF)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(RFD_DWARF, value)

    private suspend fun ProtectedAccess.section(
        npc: Npc?,
        title: String,
        conditions: Map<String, () -> Boolean> = emptyMap(),
        options: Map<String, suspend () -> Unit> = emptyMap(),
        boxes: Map<String, suspend () -> Boolean> = emptyMap(),
        visibility: Map<String, () -> Boolean> = emptyMap(),
        rewrites: (String) -> String = { it },
    ) {
        val hooks =
            SimpleQuestHooks(
                conditions = conditions,
                options = options,
                boxes = boxes,
                visibility = visibility,
                rewrites = rewrites,
            )
        runQuestSection(npc, dialogue, title, hooks, speakers)
    }

    private fun ProtectedAccess.has(obj: ObjType, count: Int = 1): Boolean = invTotal(inv, obj) >= count

    /* The dining room */

    private suspend fun ProtectedAccess.inspect() {
        if (state == 0) {
            if (!meets(RfdRequirements.DWARF)) {
                mes("You need to have completed Fishing Contest to help the dwarf.") // Authored (not Wiki).
                return
            }
            setState(DWARF_INSPECTED)
        }
        section(null, "Inspecting the dwarf")
    }

    private suspend fun ProtectedAccess.free() {
        if (state != CAKE_MADE || !has(DwarfObjs.cool_cake)) return
        invDel(inv, DwarfObjs.cool_cake, 1)
        freeMember(RFD_DWARF) {
            section(null, "Freeing the dwarf", rewrites = { it.replace("[number]", councilLeft(player).toString()) })
        }
    }

    /* The Rising Sun's secret */

    private suspend fun ProtectedAccess.talkBarmaid(npc: Npc) {
        val known = varbit(DwarfVarBits.beer) == 1
        val learn: suspend () -> Boolean = {
            setVarbit(DwarfVarBits.beer, 1)
            false
        }
        val pay = { obj: ObjType?, coins: Int ->
            suspend {
                if (obj != null) invDel(inv, obj, 1)
                invDel(inv, RfdObjs.coins, coins)
                setVarbit(DwarfVarBits.beer, 1)
                false
            }
        }
        val charos = invTotal(worn, DwarfObjs.ring_of_charos) > 0
        // "If the player (does not) have enough money" sits under each deal: the deal picked sets it.
        var price = SECRET_PRICE
        section(
            npc,
            if (known) "Talking to Emily again" else "Talking to Emily",
            conditions =
                mapOf(
                    "If the player does not have a chocolate bar or a plain pizza in backpack:" to
                        { !has(DwarfObjs.chocolate_bar) && !has(DwarfObjs.plain_pizza) },
                    "If the player has a chocolate bar in their backpack:" to { has(DwarfObjs.chocolate_bar) },
                    "If the player has a plain pizza in their backpack:" to { has(DwarfObjs.plain_pizza) },
                    "If the player does not have enough money:" to { !has(RfdObjs.coins, price) },
                    "If the player has enough money:" to { has(RfdObjs.coins, price) },
                    "If the player has enough money and does not have the Ring of Charos(a) equipped:" to
                        { has(RfdObjs.coins, SECRET_PRICE) && !charos },
                    "If the player has enough money and the Ring of Charos(a) equipped:" to
                        { has(RfdObjs.coins, CHAROS_PRICE) && charos },
                ),
            options =
                mapOf(
                    "(Persuade)I'm really quite trustworthy once you get to know me." to { learn() },
                    "I could offer you some in return, how about 100 gold?" to {
                        price = if (has(DwarfObjs.chocolate_bar)) CHOCOLATE_PRICE else PIZZA_PRICE
                    },
                    "I could offer you some in return, how about 200 gold?" to {
                        price = if (charos) CHAROS_PRICE else SECRET_PRICE
                    },
                ),
            boxes =
                mapOf(
                    "You hand over the chocolate and money." to pay(DwarfObjs.chocolate_bar, CHOCOLATE_PRICE),
                    "You hand over the pizza and money." to pay(DwarfObjs.plain_pizza, PIZZA_PRICE),
                    "You hand over 200 gold." to pay(null, SECRET_PRICE),
                    "You hand over 150 gold." to pay(null, CHAROS_PRICE),
                ),
            // The free secret is the activated ring's persuasion (Wiki); the deals need the coins.
            visibility = mapOf("(Persuade)I'm really quite trustworthy once you get to know me." to { charos }),
        )
    }

    private suspend fun ProtectedAccess.makeAsgoldian() {
        if (varbit(DwarfVarBits.beer) == 0) {
            mes("Nothing interesting happens.")
            return
        }
        invDel(inv, RfdObjs.coins, 1)
        invDel(inv, DwarfObjs.asgarnian_ale, 1)
        invAdd(inv, DwarfObjs.asgoldian_ale, 1)
        mes("You drop a gold coin into the ale.") // Authored (not Wiki).
    }

    /* Rohak */

    private suspend fun ProtectedAccess.talkRohak(npc: Npc) {
        when {
            state < DWARF_INSPECTED -> section(npc, "Talking to Rohak again")
            state == DWARF_INSPECTED -> {
                section(npc, "Talking to \"An old Dwarf\"")
                setState(MET_ROHAK)
                setVarbit(DwarfVarBits.multi_dad, ROHAK)
            }
            state == MET_ROHAK && has(DwarfObjs.asgoldian_ale) -> giveAle(npc)
            state == MET_ROHAK -> section(npc, "Talking to Rohak again")
            state == DRUNK && varbit(DwarfVarBits.multi_dad) == ROHAK_DRUNK -> {
                section(npc, "Talking to Rohak again once he is sufficiently drunk")
                // He sobers up before the next chat: "WHAT?! That wasn't a dream?"
                setVarbit(DwarfVarBits.multi_dad, ROHAK)
            }
            state == DRUNK ->
                section(
                    npc,
                    "Talking to a sober Rohak",
                    conditions =
                        mapOf(
                            "If the player doesn't have enough money" to { !has(RfdObjs.coins, CAKE_PRICE) },
                            "If the player has enough money" to { has(RfdObjs.coins, CAKE_PRICE) },
                        ),
                    boxes =
                        mapOf(
                            "You hand over 100 gold." to {
                                invDel(inv, RfdObjs.coins, CAKE_PRICE)
                                setState(PAID)
                                false
                            }
                        ),
                )
            // The second Wiki heading of that name: the ingredients.
            state == PAID -> ingredients(npc, "Talking to Rohak again (2)")
            state == CAKE_MADE -> ingredients(npc, "Talking to Rohak after he has made the rock cake")
            else -> section(npc, "Talking to Rohak again")
        }
    }

    private suspend fun ProtectedAccess.giveAle(npc: Npc) {
        val key = player.uid.packed
        val drunk = (alesDrunk[key] ?: 0) + 1
        invDel(inv, DwarfObjs.asgoldian_ale, 1)
        alesDrunk[key] = drunk
        val title =
            when (drunk) {
                1 -> "Talking to Rohak with Asgoldian ale in inventory"
                2 -> "Talking to Rohak with a second Asgoldian ale in inventory"
                3 -> "Talking to Rohak with a third Asgoldian ale in inventory"
                else -> "Talking to Rohak with a fourth Asgoldian ale in inventory"
            }
        if (drunk < ALES) {
            section(npc, title)
            return
        }
        // The fourth ale is already drunk: closing its chat must not lose it (rsmod-backlog#1263).
        commitOnClose({
            if (alesDrunk.remove(key) != null) {
                setVarbit(DwarfVarBits.drunk, 1)
                setVarbit(DwarfVarBits.multi_dad, ROHAK_DRUNK)
                setState(DRUNK)
            }
        }) {
            section(npc, title)
        }
    }

    private fun ProtectedAccess.hasCake(): Boolean =
        has(DwarfObjs.hot_cake) || has(DwarfObjs.cool_cake) || invTotal(bank, DwarfObjs.cool_cake) > 0

    private suspend fun ProtectedAccess.ingredients(npc: Npc, title: String) {
        val held = DwarfObjs.cake_ingredients.filter { has(it) }
        val all = held.size == DwarfObjs.cake_ingredients.size
        section(
            npc,
            title,
            conditions =
                mapOf(
                    "If the player has none of the items" to { held.isEmpty() },
                    "If the player only has some of the items" to { held.isNotEmpty() && !all },
                    "If the player has all the items" to { all },
                    "If the player still has the rock cake" to { hasCake() },
                    "If the player has lost the rock cake" to { !hasCake() },
                ),
            boxes =
                mapOf(
                    "You hand over the ingredients and watch the dwarf make the cake." to {
                        bakeRockCake()
                        false
                    }
                ),
            rewrites = { text -> ingredientLine(text, held) },
        )
    }

    /** "[I have the egg/I don't have an egg, ...], [...]": the halves matching what's held. */
    private fun ingredientLine(text: String, held: List<ObjType>): String {
        if (!text.startsWith("[I have the egg")) return text
        val parts = Regex("\\[([^/\\]]*)/([^\\]]*)]").findAll(text).map { it.groupValues }.toList()
        return parts
            .mapIndexed { i, (_, have, lack) ->
                val obj = DwarfObjs.cake_ingredients.getOrNull(i)
                if (obj != null && obj in held) have else lack
            }
            .joinToString(", ")
    }

    private fun ProtectedAccess.bakeRockCake() {
        for (obj in DwarfObjs.cake_ingredients) invDel(inv, obj, 1)
        val at = collision.nearestWalkable(CAKE_TABLE, 1)
        objRepo.add(DwarfObjs.hot_cake, at, CAKE_TICKS, receiver = player)
        if (state == PAID) setState(CAKE_MADE)
    }

    /* The hot rock cake */

    private suspend fun ProtectedAccess.takeHotCake(obj: Obj) {
        val gloves = player.hands
        if (gloves == null) {
            mes("The rock cake is too hot to pick up with your bare hands.") // Authored (not Wiki).
            // Wiki (Dwarven rock cake): bare hands "will deal 2 damage if the player has above 3 Hitpoints remaining
            // (no damage hitsplat occurs if at or below 3 HP), and the cake will drop to the floor" (rsmod-backlog#1263).
            if (player.hitpoints > BARE_HANDS_SAFE_HP) player.queueHit(delay = 0, type = HitType.Typeless, damage = BARE_HANDS_DAMAGE)
            return
        }
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        if (!objRepo.del(obj)) {
            mes("Too late - it's gone!")
            return
        }
        if (gloves.isType(DwarfObjs.ice_gloves)) {
            invAdd(inv, DwarfObjs.cool_cake, 1)
            section(null, "Cooling the rock cake by wearing ice gloves")
        } else {
            invAdd(inv, DwarfObjs.hot_cake, 1)
        }
    }

    private fun icefiendKilled(event: NpcKilledEvent) {
        if (event.npc.type.id != DwarfNpcs.icefiend.id) return
        val player = event.hero
        val slot = player.inv.objs.indexOfFirst { it != null && it.isType(DwarfObjs.hot_cake) }
        if (slot < 0) return
        player.inv[slot] = InvObj(DwarfObjs.cool_cake)
        player.mes("The dying breath of the icefiend cools your hot rock cake.")
    }

    companion object {
        const val DWARF_INSPECTED = 10
        const val MET_ROHAK = 20
        const val DRUNK = 30
        const val PAID = 40
        const val CAKE_MADE = 50

        private const val ROHAK = 1
        private const val ROHAK_DRUNK = 2
        private const val ALES = 4
        private const val CAKE_PRICE = 100
        private const val SECRET_PRICE = 200
        private const val CHAROS_PRICE = 150
        private const val PIZZA_PRICE = 100
        private const val CHOCOLATE_PRICE = 50
        private const val SKILL_XP = 1000.0
        private const val BARE_HANDS_DAMAGE = 2
        private const val BARE_HANDS_SAFE_HP = 3

        /** The hot cake stays on the table a few minutes (Wiki: "likely despawn before you can bank"). */
        private const val CAKE_TICKS = 300

        /** Rohak's table in the bar under White Wolf Mountain (Quest Helper 2865,9876; authored tile). */
        val CAKE_TABLE = CoordGrid(2866, 9876, 0)

        val RFD_DWARF =
            QuestDef(
                name = "Freeing the Mountain Dwarf",
                varbit = { DwarfVarBits.quest },
                complete = DWARF_FREED,
                questPoints = 1,
                rewards = listOf("1,000 Slayer XP", "1,000 Cooking XP"),
                scrollObj = { DwarfObjs.cool_cake },
                listRow = "subquest_rfd_dwarf",
            )
    }
}

internal object DwarfNpcs : NpcReferences() {
    val old_dwarf = find("hundred_dwarf_dad")
    val rohak = find("hundred_dwarf_dad_rohak")
    /**
     * The faces of `hundred_dwarf_dad_multi` / `hundred_dwarf_drunk_multi` (`hundred_dwarf_multi_dad`):
     * the bases have no ops, so Talk-to binds on the children.
     */
    val rohaks = listOf(find("hundred_dwarf_dad"), find("hundred_dwarf_dad_rohak"), find("hundred_dwarf_dad_drunk"))
    /** Emily, Kaylee and Tina at the Rising Sun Inn. */
    val barmaids = listOf(find("risingsun_barmaid"), find("risingsun_barmaid2"), find("risingsun_barmaid3"))
    val icefiend = find("godwars_icefiend_1")
}

internal object DwarfObjs : ObjReferences() {
    val asgarnian_ale = find("asgarnian_ale")
    val asgoldian_ale = find("hundred_dwarf_asgarnian_ale")
    val hot_cake = find("hundred_dwarf_hot_rockcake")
    val cool_cake = find("hundred_dwarf_cool_rockcake")
    val chocolate_bar = find("chocolate_bar")
    val plain_pizza = find("plain_pizza")
    val ring_of_charos = find("ring_of_charos_unlocked")
    val ice_gloves = find("ice_gloves")
    /** In the transcript's order: egg, flour, milk, bowl of water. */
    val cake_ingredients = listOf(find("egg"), find("pot_flour"), find("bucket_milk"), find("bowl_water"))
}

internal object DwarfVarBits : VarBitReferences() {
    val quest = find("hundred_dwarf_quest")
    val beer = find("hundred_dwarf_beer")
    val drunk = find("hundred_dwarf_drunk")
    val multi_dad = find("hundred_dwarf_multi_dad")
}
