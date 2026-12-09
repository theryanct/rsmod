package org.rsmod.content.quests.totc

import jakarta.inject.Inject
import kotlin.math.atan2
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.other.pets.PetHooks
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.icthlarinslittlehelper.IcthlarinsLittleHelper.Companion.ICTHLARINS_LITTLE_HELPER
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.inv.isType
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * A Tail of Two Cats (OSRS Wiki "A Tail of Two Cats" and its transcript). States are the real
 * `twocats_quest` values (Quest Helper ATailOfTwoCats 0-65; the cache quest row's endstate 70).
 *
 * Built so far (WIP: the quest doesn't ship until a start-to-finish playthrough):
 * - Unferth (0 -> 5) with your cat (following, or carried: it jumps out to talk) and the amulet of
 *   catspeak worn; Hild (5 -> 10), who enchants the amulet for 5 death runes (-> 15).
 * - Finding Bob (15 -> 20, and again at 30 and 60). Scripted from the start (the simplify rule,
 *   agreed up front): the Wiki says he roams "up to 30,000 tiles"; here he waits at one of the
 *   Wiki's three common spots (Catherby archery shop, Draynor Manor's north fence, Varrock west
 *   anvil), chosen per player and per search from the account id, so no extra state is saved.
 *   The amulet (e)'s Open shows the cache's whisker compass: the whiskers turn the nose
 *   (`twocats_locator_direction`) and the eyes and mouth light when it points his way, or always
 *   once he's close (Hild's instructions).
 */
class TailOfTwoCats
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val spawns: TempSpawns,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(TailOfTwoCats::class.java, "totc") }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, TotcNpcs.unferth, TOTC, wants = { state < COMPLETE }) { unferth(it) }
            register(npcTypes, TotcNpcs.hild, TOTC, wants = { state in STARTED..HILD_TOLD }) { hild(it) }
            default(npcTypes, TotcNpcs.bob) { bob(it) }
        }
        onHeldOpLabel(objTypes, TotcObjs.amulet_e, "Open") { openLocator() }
        onIfModalButton(TotcComponents.l_whisker) { turnNose(-1) }
        onIfModalButton(TotcComponents.r_whisker) { turnNose(1) }
        onPlayerLogin { if (bobSearch(player.questState(TOTC)) != null) spawnBob(player) }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(TOTC)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(TOTC, value)
        if (bobSearch(value) != null) spawnBob(player)
    }

    /* The cat: following, or carried (Wiki: it jumps out for the dialogues). Hellcats work. */

    private fun ProtectedAccess.hasCat(): Boolean = catSpeaker(player) != null

    private fun ProtectedAccess.speakers(): Map<String, NpcType> {
        val map = mutableMapOf("Unferth" to npcTypes[TotcNpcs.unferth], "Hild" to npcTypes[TotcNpcs.hild])
        map["Bob"] = npcTypes[TotcNpcs.bob_vis]
        catSpeaker(player)?.let { map["Cat"] = it }
        return map
    }

    private fun catSpeaker(player: Player): NpcType? {
        PetHooks.follower(player)?.let { if (isCat(it.type.internalName)) return it.type }
        for (obj in player.inv.objs) {
            val name = obj?.let { objTypes[it].internalName } ?: continue
            if (isCatItem(name)) return npcTypes.values.firstOrNull { it.internalName == catNpcFor(name) }
        }
        return null
    }

    private fun ProtectedAccess.wearsCatspeak(): Boolean =
        player.worn.objs.any { it.isType(TotcObjs.amulet) || it.isType(TotcObjs.amulet_e) }

    /* Unferth */

    private suspend fun ProtectedAccess.unferth(npc: Npc) {
        when (state) {
            0 -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "Without the requirements to start the quest:" to { !player.isQuestComplete(ICTHLARINS_LITTLE_HELPER) },
                                "If the player doesn't own a cat:" to { false },
                                "If the player owns a cat but doesn't have it with them:" to {
                                    player.isQuestComplete(ICTHLARINS_LITTLE_HELPER) && !hasCat()
                                },
                                "If the player has their cat with them:" to {
                                    player.isQuestComplete(ICTHLARINS_LITTLE_HELPER) && hasCat()
                                },
                                "If the player isn't wearing an amulet of catspeak:" to { !wearsCatspeak() },
                                "If the player is wearing an amulet of catspeak:" to { wearsCatspeak() },
                            ),
                        options = mapOf("Yes." to { if (state == 0) setState(STARTED) }),
                    )
                runQuestSection(npc, dialogue, "Starting out", hooks, speakers())
            }
            STARTED, HILD_TOLD -> runQuestSection(npc, dialogue, "Talking to Unferth again", SimpleQuestHooks(), speakers())
            else -> Unit
        }
    }

    /* Hild */

    private suspend fun ProtectedAccess.hild(npc: Npc) {
        val runes = mapOf("Without 5 death runes:" to { !hasRunes() }, "With 5 death runes:" to { hasRunes() })
        val enchant =
            SimpleQuestHooks(conditions = runes, boxes = mapOf("Hild gives you the enchanted amulet." to { enchant(); false }))
        if (state == STARTED) {
            setState(HILD_TOLD)
            runQuestSection(npc, dialogue, "Talking to Hild", SimpleQuestHooks(conditions = runes), speakers())
            if (!hasRunes()) return
        }
        runQuestSection(npc, dialogue, "Talking to Hild again before enchanting the amulet", enchant, speakers())
    }

    private fun ProtectedAccess.hasRunes(): Boolean = invTotal(inv, TotcObjs.death_rune) >= DEATH_RUNES

    private fun ProtectedAccess.enchant() {
        if (state != HILD_TOLD || !hasRunes()) return
        // The amulet is worn (Unferth needed it): the enchanted one goes back on.
        val worn = player.worn.objs.indexOfFirst { it.isType(TotcObjs.amulet) }
        if (worn >= 0) {
            invDel(player.worn, TotcObjs.amulet, 1, slot = worn)
            invAdd(player.worn, TotcObjs.amulet_e, 1, slot = worn)
        } else if (TotcObjs.amulet in inv) {
            invDel(inv, TotcObjs.amulet, 1)
            invAdd(inv, TotcObjs.amulet_e, 1)
        } else {
            return
        }
        invDel(inv, TotcObjs.death_rune, DEATH_RUNES)
        setState(AMULET_ENCHANTED)
    }

    /* Bob */

    private suspend fun ProtectedAccess.bob(npc: Npc) {
        when (state) {
            AMULET_ENCHANTED -> {
                setState(BOB_FOUND)
                runQuestSection(npc, dialogue, "Finding Bob", SimpleQuestHooks(), speakers())
            }
            BOB_FOUND -> runQuestSection(npc, dialogue, "Talking to Bob again", SimpleQuestHooks(), speakers())
            else -> Unit
        }
    }

    private fun spawnBob(player: Player) {
        val spot = bobSpot(player) ?: return
        spawns.spawn(player, BOB_KEY, TotcNpcs.bob, spot, lifetime = BOB_LIFETIME)
    }

    private fun bobSpot(player: Player): CoordGrid? {
        val search = bobSearch(player.questState(TOTC)) ?: return null
        return BOB_SPOTS[Math.floorMod(player.userId.toInt() + search, BOB_SPOTS.size)]
    }

    /* The whisker compass (bob_locator_amulet) */

    private fun ProtectedAccess.openLocator() {
        ifOpenMainModal(TotcInterfaces.locator)
        updateLocator()
    }

    private fun ProtectedAccess.turnNose(step: Int) {
        val current = player.vars[TotcVarBits.locator]
        VarPlayerIntMapSetter.set(player, TotcVarBits.locator, Math.floorMod(current + step, DIRECTIONS))
        updateLocator()
    }

    private fun ProtectedAccess.updateLocator() {
        val bob = bobSpot(player)
        val lit =
            bob != null &&
                (player.coords.chebyshev(bob) <= CLOSE ||
                    player.vars[TotcVarBits.locator] == direction(player.coords, bob))
        ifSetHide(TotcComponents.l_eye, !lit)
        ifSetHide(TotcComponents.r_eye, !lit)
        ifSetHide(TotcComponents.mouth, !lit)
    }

    companion object {
        const val STARTED = 5
        const val HILD_TOLD = 10
        const val AMULET_ENCHANTED = 15
        const val BOB_FOUND = 20
        const val COMPLETE = 70

        private const val DEATH_RUNES = 5
        private const val DIRECTIONS = 8
        private const val CLOSE = 8
        private const val BOB_KEY = "totc_bob"
        private const val BOB_LIFETIME = 6000

        /** Wiki: Bob's common spots (the quest page's table). */
        val BOB_SPOTS = listOf(CoordGrid(2817, 3442, 0), CoordGrid(3105, 3385, 0), CoordGrid(3188, 3422, 0))

        /** The searches for Bob: the quest states he's looked for at (one spot each). */
        fun bobSearch(state: Int): Int? =
            when (state) {
                AMULET_ENCHANTED -> 0
                30 -> 1
                60 -> 2
                else -> null
            }

        /** The nose's eight directions, 0 = north, clockwise. */
        fun direction(from: CoordGrid, to: CoordGrid): Int {
            val angle = Math.toDegrees(atan2((to.x - from.x).toDouble(), (to.z - from.z).toDouble()))
            return Math.floorMod(Math.round(angle / 45.0).toInt(), DIRECTIONS)
        }

        fun isCat(npcName: String?): Boolean =
            npcName != null && (npcName.startsWith("kittenpet") || npcName.startsWith("growncat"))

        fun isCatItem(objName: String): Boolean =
            objName.startsWith("kittenobject") || objName.startsWith("growncatobject")

        private fun catNpcFor(objName: String): String =
            if (objName.startsWith("kittenobject")) objName.replace("kittenobject", "kittenpet")
            else objName.replace("growncatobject", "growncat")

        val TOTC =
            QuestDef(
                name = "A Tail of Two Cats",
                varbit = { TotcVarBits.main },
                complete = COMPLETE,
                questPoints = 2,
                rewards =
                    listOf(
                        "2 Quest Points",
                        "2 x 2,500 XP lamps (any skill of level 30 or more)",
                        "Doctor's or nurse hat",
                        "Mouse toy",
                        "5 Kudos",
                    ),
                scrollObj = { TotcObjs.amulet_e },
                listRow = "quest_tailoftwocats",
            )
    }
}

private fun CoordGrid.chebyshev(other: CoordGrid): Int =
    if (level != other.level) Int.MAX_VALUE else maxOf(kotlin.math.abs(x - other.x), kotlin.math.abs(z - other.z))

internal object TotcNpcs : NpcReferences() {
    val unferth = find("twocats_unferth")
    val hild = find("death_woman_indoors1")
    /** Bob's base type: shown (the `_vis` child) while `bob_invisible` is 0. */
    val bob = find("death_growncat_black")
    val bob_vis = find("death_growncat_black_vis")
}

internal object TotcObjs : ObjReferences() {
    val amulet = find("ics_little_amulet_of_catspeak")
    val amulet_e = find("twocats_amuletofcatspeak")
    val death_rune = find("deathrune")
}

internal object TotcVarBits : VarBitReferences() {
    val main = find("twocats_quest")
    val locator = find("twocats_locator_direction")
}

internal object TotcInterfaces : InterfaceReferences() {
    val locator = find("bob_locator_amulet")
}

internal object TotcComponents : ComponentReferences() {
    val l_whisker = find("bob_locator_amulet:bob_button_l_whisker")
    val r_whisker = find("bob_locator_amulet:bob_button_r_whisker")
    val l_eye = find("bob_locator_amulet:bob_locator_l_eye")
    val r_eye = find("bob_locator_amulet:bob_locator_r_eye")
    val mouth = find("bob_locator_amulet:bob_locator_mouth")
}
