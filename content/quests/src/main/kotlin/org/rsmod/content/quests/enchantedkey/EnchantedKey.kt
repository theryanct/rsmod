package org.rsmod.content.quests.enchantedkey

import jakarta.inject.Inject
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDigSpots
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.makinghistory.MakingHistory.Companion.MAKING_HISTORY
import org.rsmod.content.quests.makinghistory.MakingHistoryKeyHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * The Enchanted Key (OSRS Wiki miniquest; needs Making History). Quest-list varbit `enchantedkey`
 * (varp 3403 bits 8-9; dbrow `miniquest_enchantedkey`, end state 2): 0 not started, 1 the key
 * felt (or a treasure dug up) after Making History, 2 all eleven found (the key dissolves). The treasure state is Making History's
 * own cache varbits (varp 604, otherwise unused): `makinghistory_locstatus` (11 bits) is the mask
 * of treasures found, in [SITES] order, and `makinghistory_minikeynxt_old` is the site the key
 * points at now. The first is always south of Rellekka; after each find the next is a random one
 * of those left (the Wiki: "a random order for each player").
 *
 * Erin's key "Feel"s (bound by Making History, which hands it here through [MakingHistoryKeyHooks]
 * once the quest is complete) give the Wiki's eight temperature readings from the Chebyshev
 * distance to that site, plus "warmer/colder/same as last time" against the last reading since
 * logging in or the last find. A spade (the shared SpadeDig, via [QuestDigSpots]) within 4 squares
 * of it, with the key carried, digs up its Wiki loot. Lose the key and Erin (the silver merchant,
 * East Ardougne) sells another for 500 coins (Wiki "Transcript:Silver merchant").
 *
 * Simplified (Authored, not Wiki): the stackless loot (pure essence, ores) comes noted; the dig
 * and key-dissolving messages are authored; the Lumbridge Swamp zombie head isn't dug up first; the
 * steel key ring isn't built (its Erin branch is never true); other levels count by x/z only.
 */
class EnchantedKey
@Inject
constructor(private val npcTypes: NpcTypeList, private val objRepo: ObjRepository) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(EnchantedKey::class.java, "enchanted_key") }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, EkNpcs.erin, ENCHANTED_KEY, wants = { player.isQuestComplete(MAKING_HISTORY) || state > 0 }) {
                talkErin(it)
            }
        }
        MakingHistoryKeyHooks.afterQuestFeel = { feel() }
        // One registration per JVM: DigSpots never forgets a handler, so later boots swap the slot.
        digSlot = { dig() }
        if (digRegistered.compareAndSet(false, true)) {
            QuestDigSpots.register { digSlot?.invoke(this) ?: false }
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(ENCHANTED_KEY)

    private val ProtectedAccess.found: Int
        get() = player.vars[EkVarBits.found]

    private val ProtectedAccess.next: Int
        get() = player.vars[EkVarBits.next].coerceIn(SITES.indices)

    /* The key */

    private fun ProtectedAccess.feel(): Boolean {
        if (state >= COMPLETE) return false
        // Authored: the quest list shows it started from the first reading after Making History.
        if (state == 0) player.setQuestState(ENCHANTED_KEY, STARTED)
        val distance = player.coords.chebyshevDistance(SITES[next].spot)
        if (distance <= DIG_RADIUS) {
            lastDistance[player] = distance
            mes("The key is steaming. It must be right below your feet.") // wiki: Transcript:Making History
            return true
        }
        val reading = reading(distance)
        val previous = lastDistance.put(player, distance)
        when {
            previous == null -> mes(reading)
            distance < previous -> mes("$reading and warmer than last time") // wiki: Transcript:Making History
            distance > previous -> mes("$reading but colder than last time") // wiki: Transcript:Making History
            else -> mes("$reading and the same temperature as last time") // Authored (Wiki: "Same temperature as last time").
        }
        return true
    }

    /** The Wiki's "Temperature readings" table (first part), from the distance in squares. */
    private fun reading(distance: Int): String =
        // wiki: The Enchanted Key (temperature readings)
        when {
            distance > 1000 -> "It's freezing"
            distance > 700 -> "It's very cold"
            distance > 400 -> "It's cold"
            distance > 100 -> "It's warm"
            distance > 60 -> "It's hot"
            distance > 30 -> "It's very hot"
            else -> "Ouch! It's burning hot"
        }

    /* Digging */

    private fun ProtectedAccess.dig(): Boolean {
        if (!player.isQuestComplete(MAKING_HISTORY) || state >= COMPLETE) return false
        if (!carries(EkObjs.key)) return false
        val index = next
        val site = SITES[index]
        if (player.coords.chebyshevDistance(site.spot) > DIG_RADIUS) return false
        val mask = found or (1 shl index)
        if (mask == found) return false
        lastDistance.remove(player)
        mes("You dig and find some treasure!") // Authored (not Wiki).
        for ((obj, count) in site.loot()) invAddOrDrop(objRepo, obj, count)
        VarPlayerIntMapSetter.set(player, EkVarBits.found, mask)
        val left = SITES.indices.filter { mask and (1 shl it) == 0 }
        if (left.isEmpty()) {
            invDel(inv, EkObjs.key, invTotal(inv, EkObjs.key))
            mes("The enchanted key dissolves in your hands.") // Authored (not Wiki).
            completeQuest(ENCHANTED_KEY)
            return true
        }
        VarPlayerIntMapSetter.set(player, EkVarBits.next, left[random.of(left.size)])
        if (state == 0) player.setQuestState(ENCHANTED_KEY, STARTED)
        return true
    }

    /* Erin, the silver merchant */

    private suspend fun ProtectedAccess.talkErin(npc: Npc) {
        val complete = state >= COMPLETE
        val carried = carries(EkObjs.key)
        val banked = invTotal(bank, EkObjs.key) > 0
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player no longer has an Enchanted key:" to { !complete && !carried && !banked },
                        "If the player doesn't have enough money:" to { !carries(EkObjs.coins, KEY_PRICE) },
                        "If the player doesn't have enough inventory space:" to { inv.isFull() },
                        "If the player has inventory space and enough money:" to { true },
                        "If the player still has an Enchanted key on a steel key ring:" to { false },
                        "If the player still has an Enchanted key in the bank:" to { !complete && !carried && banked },
                        "If the player still has an Enchanted key in the inventory:" to { !complete && carried },
                        "After completing The Enchanted Key miniquest and the Enchanted key dissolving:" to { complete },
                    ),
                // Both halves of the sale in one non-suspending step: a close can't split them.
                actions = mapOf("buy key (authored)" to { buyKey() }),
            )
        runQuestSection(npc, dialogue, "After Making History", hooks)
    }

    private fun ProtectedAccess.buyKey() {
        if (carries(EkObjs.key) || !carries(EkObjs.coins, KEY_PRICE) || inv.isFull()) return
        invDel(inv, EkObjs.coins, KEY_PRICE)
        invAdd(inv, EkObjs.key)
    }

    /** A treasure site: the Wiki's co-ordinates and loot (stackless loot noted, see the class doc). */
    private class Site(val name: String, val spot: CoordGrid, val loot: () -> List<Pair<ObjType, Int>>)

    companion object {
        const val STARTED = 1
        const val COMPLETE = 2

        private const val DIG_RADIUS = 4
        private const val KEY_PRICE = 500

        /** Each player's last reading's distance, since logging in or the last find. */
        private val lastDistance = WeakHashMap<Player, Int>()

        @Volatile private var digSlot: (suspend ProtectedAccess.() -> Boolean)? = null
        private val digRegistered = AtomicBoolean(false)

        /** The Wiki's "Treasure locations" table, in its order; the first is always first. */
        private val SITES =
            listOf(
                Site("South of Rellekka", CoordGrid(2716, 3606, 0)) {
                    listOf(EkObjs.steel_arrow to 20, EkObjs.mithril_ore to 10, EkObjs.law_rune to 15)
                },
                Site("South of Ardougne", CoordGrid(2621, 3239, 0)) {
                    listOf(EkObjs.pure_essence to 36, EkObjs.iron_ore to 15, EkObjs.fire_rune to 30)
                },
                Site("North of West Ardougne", CoordGrid(2417, 3382, 0)) {
                    listOf(EkObjs.pure_essence to 40, EkObjs.iron_arrowtips to 20, EkObjs.fire_rune to 20)
                },
                Site("Gnome Stronghold", CoordGrid(2448, 3443, 0)) {
                    listOf(EkObjs.pure_essence to 39, EkObjs.iron_arrowtips to 20, EkObjs.water_rune to 30)
                },
                Site("Body Altar", CoordGrid(3033, 3437, 0)) {
                    listOf(EkObjs.mithril_ore to 10, EkObjs.iron_ore to 15, EkObjs.earth_rune to 45)
                },
                Site("Falador", CoordGrid(2972, 3304, 0)) {
                    listOf(EkObjs.earth_rune to 15, EkObjs.iron_arrow to 20, EkObjs.saradomin_mjolnir to 1)
                },
                Site("Mudskipper Point", CoordGrid(3016, 3166, 0)) {
                    listOf(EkObjs.iron_ore to 15, EkObjs.mithril_arrow to 20, EkObjs.death_rune to 15)
                },
                Site("Lumbridge Swamp", CoordGrid(3161, 3176, 0)) {
                    listOf(EkObjs.pure_essence to 29, EkObjs.mind_rune to 20, EkObjs.steel_arrow to 20)
                },
                Site("Al Kharid", CoordGrid(3291, 3220, 0)) {
                    listOf(EkObjs.pure_essence to 40, EkObjs.mithril_ore to 10, EkObjs.zamorak_mjolnir to 1)
                },
                Site("South-east Varrock mine", CoordGrid(3299, 3349, 0)) {
                    listOf(EkObjs.pure_essence to 40, EkObjs.iron_ore to 15, EkObjs.guthix_mjolnir to 1)
                },
                Site("Grand Exchange", CoordGrid(3160, 3490, 0)) {
                    listOf(EkObjs.pure_essence to 39, EkObjs.mithril_arrow to 10, EkObjs.law_rune to 15)
                },
            )

        /** The sites' spots, in [SITES] order (for tests). */
        val SPOTS: List<CoordGrid>
            get() = SITES.map { it.spot }

        val ENCHANTED_KEY =
            QuestDef(
                name = "The Enchanted Key",
                varbit = { EkVarBits.quest },
                complete = COMPLETE,
                questPoints = 0,
                rewards = listOf("Saradomin, Guthix and Zamorak mjolnirs", "Runes, ores, essence and arrows"),
                scrollObj = { EkObjs.saradomin_mjolnir },
                listRow = "miniquest_enchantedkey",
            )
    }
}

// Every cache ref The Enchanted Key uses (re-check after cache updates).
internal object EkNpcs : NpcReferences() {
    val erin = find("silver_merchant_ardougne")
}

internal object EkObjs : ObjReferences() {
    val key = find("makinghistory_key")
    val coins = find("coins")
    val saradomin_mjolnir = find("makinghistory_saradomin_polestaff")
    val guthix_mjolnir = find("makinghistory_guthix_polestaff")
    val zamorak_mjolnir = find("makinghistory_zamorak_polestaff")
    val pure_essence = find("cert_blankrune_high")
    val iron_ore = find("cert_iron_ore")
    val mithril_ore = find("cert_mithril_ore")
    val steel_arrow = find("steel_arrow")
    val iron_arrow = find("iron_arrow")
    val mithril_arrow = find("mithril_arrow")
    val iron_arrowtips = find("iron_arrowheads")
    val law_rune = find("lawrune")
    val fire_rune = find("firerune")
    val water_rune = find("waterrune")
    val earth_rune = find("earthrune")
    val death_rune = find("deathrune")
    val mind_rune = find("mindrune")
}

internal object EkVarBits : VarBitReferences() {
    val quest = find("enchantedkey")
    val found = find("makinghistory_locstatus")
    val next = find("makinghistory_minikeynxt_old")
}
