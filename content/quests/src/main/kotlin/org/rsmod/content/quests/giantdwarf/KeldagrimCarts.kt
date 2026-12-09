package org.rsmod.content.quests.giantdwarf

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.script.onGameStartup
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.content.quests.fishingcontest.FishingContest.Companion.FISHING_CONTEST
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.game.entity.Player
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.entity.Npc
import org.rsmod.game.loc.LocAngle
import org.rsmod.game.loc.LocShape
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * The Keldagrim minecart system (OSRS Wiki "Keldagrim minecart system", "Cart conductor", "Cart
 * conductor (Dwarven Mine)", "Cart conductor (White Wolf Mountain)" and their transcripts). Needs
 * The Giant Dwarf started.
 * - Keldagrim Carts (south-east of the city): the conductors sell tickets to Ice Mountain (150
 *   coins, track 1) and White Wolf Mountain (100 coins, track 4, Fishing Contest); the Grand
 *   Exchange (track 3) is free. A Ring of Charos(a) worn halves the fare.
 * - The Dwarven Mine (Ice Mountain) and White Wolf Mountain conductors sell the ticket back to
 *   Keldagrim (150 and 100 coins).
 * - The Grand Exchange trapdoor (3140,3504): Inspect has the conductor call up; Travel rides free.
 * - Ride on a train cart uses up the ticket for that track and takes you to the other end.
 *
 * Authored: the ridable carts' tiles and track order at Keldagrim (the cache map places none; the
 * Wiki numbers tracks 1, 3 and 4 only), arrival tiles (nearest walkable to each station), the ride
 * time, and the no-ticket / not-allowed messages. Not built: the riding cutscene, and the
 * conductor's follower warning (Wiki "Watch out... your follower!").
 */
class KeldagrimCarts
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val collision: CollisionFlagMap,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onGameStartup { placeCarts() }
        onPlayerLogin { placeCarts() }
        with(QuestTalk) {
            default(npcTypes, CartNpcs.conductor) { talkCity(it) }
            default(npcTypes, CartNpcs.conductor_mine) { talkMine(it) }
            default(npcTypes, CartNpcs.conductor_wolf) { talkWolf(it) }
        }
        onNpcOpLabel(npcTypes, CartNpcs.conductor, "Tickets") { startDialogue(it) { cityTickets() } }
        onNpcOpLabel(npcTypes, CartNpcs.conductor_mine, "Tickets") { startDialogue(it) { outerTickets(MINE) } }
        onNpcOpLabel(npcTypes, CartNpcs.conductor_wolf, "Tickets") { startDialogue(it) { outerTickets(WOLF) } }
        onLocOpLabel(locTypes, CartLocs.cart, "Ride") { ride(it.coords) }
        onLocOpLabel(locTypes, CartLocs.ge_trapdoor, "Inspect") { inspectTrapdoor() }
        onLocOpLabel(locTypes, CartLocs.ge_trapdoor, "Travel") { travelFromGe() }
    }

    private fun placeCarts() {
        for (track in CARTS) {
            if (locRepo.findExact(track.tile, CartLocs.cart) != null) continue
            locRepo.add(track.tile, CartLocs.cart, Int.MAX_VALUE, LocAngle.North, LocShape.CentrepieceStraight)
        }
    }

    /* Keldagrim conductors (Wiki variant 1). */

    private suspend fun ProtectedAccess.talkCity(npc: Npc) {
        startDialogue(npc) {
            chatNpc(neutral, "Yes ${sirMadam()}? Can I help you at all?")
            while (true) {
                when (choice4("What is this place?", 1, "Where can you take me?", 2, "I'd like to buy a ticket.", 3, "I have to go.", 4)) {
                    1 -> {
                        chatPlayer(quiz, "What is this place?")
                        chatNpc(neutral, "You're in the main waiting area of Keldagrim Carts- station.")
                        chatPlayer(quiz, "Cart-station? What goes on here then?")
                        chatNpc(
                            neutral,
                            "Keldagrim is the hub of all the traffic of the dwarven realm. Almost every dwarven outpost " +
                                "has railtracks leading to Keldagrim, connecting them all for easy travel and " +
                                "transportation of goods.",
                        )
                        chatPlayer(quiz, "Amazing! And what powers the carts? Magic?")
                        chatNpc(
                            neutral,
                            "Oh, no no, we dwarves don't use magic. No, all of this is powered by steam engines, " +
                                "developed during the past few centuries after the Consortium came to power.",
                        )
                        chatPlayer(happy, "Thanks for the info.")
                    }
                    2 -> {
                        chatPlayer(quiz, "Where can you take me?")
                        chatNpc(neutral, "Let's see, we could let you travel to Ice Mountain, or to the Grand Exchange.")
                        if (wolfRoute(player)) {
                            chatNpc(
                                neutral,
                                "I could also let you go to White Wolf Mountain, since you've befriended our brothers there.",
                            )
                        }
                    }
                    3 -> {
                        chatPlayer(neutral, "I'd like to buy a ticket.")
                        if (buyTicketTalk()) return@startDialogue
                    }
                    else -> {
                        chatPlayer(neutral, "I have to go.")
                        chatNpc(neutral, "Just remember, wherever you go, you go there faster through Keldagrim Carts.")
                        return@startDialogue
                    }
                }
            }
        }
    }

    /** "I'd like to buy a ticket." Returns true when the conversation ends. */
    private suspend fun Dialogue.buyTicketTalk(): Boolean {
        chatNpc(neutral, "And where would you like to go?")
        val wolf = wolfRoute(player)
        val pick =
            if (wolf) {
                choice4("To the Grand Exchange.", 1, "To Ice Mountain.", 2, "To White Wolf Mountain.", 3, "Nowhere.", 4)
            } else {
                choice3("To the Grand Exchange.", 1, "To Ice Mountain.", 2, "Nowhere.", 4)
            }
        when (pick) {
            1 -> {
                chatPlayer(neutral, "I'd like to buy a ticket to the Grand Exchange.")
                chatNpc(neutral, "Oh, that service is free. Just hop on a cart on Track 3, and away you go.")
                return true
            }
            2 -> {
                chatPlayer(neutral, "I'd like to buy a ticket to Ice Mountain.")
                chatNpc(neutral, "That'll be 150 gold coins please.")
                return sellCity(
                    CartObjs.kelda_ice,
                    ICE_FARE,
                    "Thanks, carts to Ice Mountain depart from track 1.",
                    "You're alright, I suppose... I can let you go for 75 coins. And remember, carts to Ice " +
                        "Mountain depart from track 1.",
                )
            }
            3 -> {
                chatPlayer(neutral, "I'd like to buy a ticket to White Wolf Mountain.")
                chatNpc(neutral, "That'll be 100 gold coins please.")
                return sellCity(
                    CartObjs.kelda_wolf,
                    WOLF_FARE,
                    "Thanks. Go to track 4 for carts heading to White Wolf Mountain.",
                    "You're a decent human, I suppose... I can let you go for 50 coins. Go to track 4 for the " +
                        "carts heading to White Wolf Mountain.",
                )
            }
            else -> return true
        }
    }

    /** Buy / Don't buy / [Charm] Only pay half. Returns true when the conversation ends. */
    private suspend fun Dialogue.sellCity(ticket: ObjType, fare: Int, thanks: String, charmed: String): Boolean {
        val charm = CartObjs.charos_a in player.worn
        val pick =
            if (charm) {
                choice3("Buy.", 1, "Don't buy.", 2, "[Charm] Only pay half.", 3)
            } else {
                choice2("Buy.", 1, "Don't buy.", 2)
            }
        if (pick == 2) {
            chatPlayer(neutral, "No thanks, I changed my mind.")
            return false
        }
        val price = if (pick == 3) fare / 2 else fare
        if (!canSell(price)) return false
        access.invDel(access.inv, CartObjs.coins, price)
        access.invAdd(access.inv, ticket, 1)
        chatNpc(happy, if (pick == 3) charmed else thanks)
        return true
    }

    /** The Wiki's fail lines: not enough coins, no inventory space. */
    private suspend fun Dialogue.canSell(price: Int): Boolean {
        if (access.invTotal(access.inv, CartObjs.coins) < price) {
            chatPlayer(sad, "I'm sorry, I've run out of money.")
            return false
        }
        if (access.inv.freeSpace() == 0 && access.invTotal(access.inv, CartObjs.coins) != price) {
            chatNpc(neutral, "I'm sorry, ${sirMadam()}, but I don't believe you can hold the ticket.")
            return false
        }
        return true
    }

    /** The Tickets op at Keldagrim. */
    private suspend fun Dialogue.cityTickets() {
        val charm = CartObjs.charos_a in player.worn
        val wolf = wolfRoute(player)
        val ice = "Ice Mountain (${if (charm) ICE_FARE / 2 else ICE_FARE} coins)"
        val white = "White Wolf Mountain (${if (charm) WOLF_FARE / 2 else WOLF_FARE} coins)"
        val pick =
            if (wolf) {
                choice4("Grand Exchange (free)", 1, ice, 2, white, 3, "Cancel", 4)
            } else {
                choice3("Grand Exchange (free)", 1, ice, 2, "Cancel", 4)
            }
        when (pick) {
            1 -> chatNpc(neutral, "That service is free. Just hop on a cart on Track 3, and away you go.")
            2 -> sellQuick(CartObjs.kelda_ice, if (charm) ICE_FARE / 2 else ICE_FARE)
            3 -> sellQuick(CartObjs.kelda_wolf, if (charm) WOLF_FARE / 2 else WOLF_FARE)
        }
    }

    private suspend fun Dialogue.sellQuick(ticket: ObjType, price: Int) {
        if (!canSell(price)) return
        access.invDel(access.inv, CartObjs.coins, price)
        access.invAdd(access.inv, ticket, 1)
    }

    /* The Dwarven Mine conductor (Ice Mountain). */

    private suspend fun ProtectedAccess.talkMine(npc: Npc) {
        startDialogue(npc) {
            while (true) {
                when (choice4("Who are you?", 1, "Where can you take me?", 2, "I'd like to buy a ticket.", 3, "I have to go.", 4)) {
                    1 -> {
                        chatPlayer(quiz, "Who are you?")
                        chatNpc(
                            neutral,
                            "I'm an employee of Keldagrim Carts. I make sure the carts in this area run on time and " +
                                "that people pay their fares.",
                        )
                    }
                    2 -> {
                        chatPlayer(quiz, "Where can you take me?")
                        if (player.gdState < GdStages.STARTED) {
                            chatNpc(
                                neutral,
                                "I don't think I'm allowed to take you into the city of Keldagrim, human. Perhaps " +
                                    "when you find another way into the city and talk to someone of importance there " +
                                    "you will be allowed to.",
                            )
                        } else {
                            chatNpc(neutral, "This track leads right up to Keldagrim. Only stop.")
                        }
                    }
                    3 -> {
                        chatPlayer(neutral, "I'd like to buy a ticket.")
                        chatNpc(neutral, "One ticket to Keldagrim, that's 150 coins then.")
                        if (
                            sellOuter(
                                MINE,
                                "Thanks for your custom!",
                                listOf(
                                    false to "This is only 75 coins, I can't let you have a ticket for that.",
                                    true to "Oh, don't worry. I'll pay you another 75 coins for the next ticket I buy, alright?",
                                    false to "Well... I suppose so.",
                                ),
                            )
                        ) {
                            return@startDialogue
                        }
                    }
                    else -> {
                        chatPlayer(neutral, "I have to go.")
                        chatNpc(neutral, "Just remember, wherever you go, you go there faster through Keldagrim Carts.")
                        return@startDialogue
                    }
                }
            }
        }
    }

    /* The White Wolf Mountain conductor. */

    private suspend fun ProtectedAccess.talkWolf(npc: Npc) {
        startDialogue(npc) {
            while (true) {
                when (choice4("Who are you?", 1, "Where can you take me?", 2, "I'd like to buy a ticket.", 3, "I have to go.", 4)) {
                    1 -> {
                        chatPlayer(quiz, "Who are you?")
                        chatNpc(
                            drunk,
                            "Whooooo? Meeeee? Oh, I make sure *hic* the cart traffic proceedsh *hic* in an orderly " +
                                "fishion. Fashion. Yes.",
                        )
                    }
                    2 -> {
                        chatPlayer(quiz, "Where can you take me?")
                        chatNpc(drunk, "North, north, north *hic* north to Keldagrim!")
                    }
                    3 -> {
                        chatPlayer(neutral, "I'd like to buy a ticket.")
                        chatNpc(drunk, "One ticket to ehm... *hic* Keldagrim. That's 2... 3.... *hic* 100 glittering gold coins!")
                        if (
                            sellOuter(
                                WOLF,
                                "Thanksh a lot human! Remember to come back for more shtout whenever you want! *hic*",
                                listOf(
                                    false to "Waith a shecond... that'sh only 50 coinsh!",
                                    true to "No it's not, you're seeing double from all that drinking, remember? So it's actually 100 coins.",
                                    false to "Errr... yesh, I shuppose you're right.",
                                ),
                            )
                        ) {
                            return@startDialogue
                        }
                    }
                    else -> {
                        chatPlayer(neutral, "I have to go.")
                        chatNpc(drunk, "Just remember, wherever you go... ehm... *hic* oh, forget it.")
                        return@startDialogue
                    }
                }
            }
        }
    }

    /** An outer conductor's Buy / Don't buy / [Charm]; [charmLines] are (isPlayer, text). */
    private suspend fun Dialogue.sellOuter(
        station: Outer,
        thanks: String,
        charmLines: List<Pair<Boolean, String>>,
    ): Boolean {
        if (!station.open(access)) {
            chatNpc(neutral, "I'm sorry, ${sirMadam()}, I can't take you to Keldagrim yet.") // Authored.
            return true
        }
        val charm = CartObjs.charos_a in player.worn
        val pick =
            if (charm) {
                choice3("Buy.", 1, "Don't buy.", 2, "[Charm] Only pay half.", 3)
            } else {
                choice2("Buy.", 1, "Don't buy.", 2)
            }
        if (pick == 2) {
            chatPlayer(neutral, "No thanks, I changed my mind.")
            return false
        }
        val price = if (pick == 3) station.fare / 2 else station.fare
        if (!canSell(price)) return false
        access.invDel(access.inv, CartObjs.coins, price)
        access.invAdd(access.inv, station.ticket(), 1)
        if (pick == 3) {
            for ((isPlayer, line) in charmLines) if (isPlayer) chatPlayer(neutral, line) else chatNpc(neutral, line)
        } else {
            chatNpc(happy, thanks)
        }
        return true
    }

    /** The Tickets op at an outer station. */
    private suspend fun Dialogue.outerTickets(station: Outer) {
        if (!station.open(access)) {
            chatNpc(neutral, "I'm sorry, ${sirMadam()}, I can't take you to Keldagrim yet.") // Authored.
            return
        }
        val price = if (CartObjs.charos_a in player.worn) station.fare / 2 else station.fare
        if (choice2("Keldagrim ($price coins)", 1, "Cancel", 2) != 1) return
        sellQuick(station.ticket(), price)
    }

    /* Grand Exchange trapdoor. */

    private suspend fun ProtectedAccess.inspectTrapdoor() {
        if (player.gdState < GdStages.STARTED) {
            mes("The trapdoor won't open.") // Authored.
            return
        }
        var go = false
        startDialogue {
            chatNpcSpecific(
                "Cart conductor",
                CartNpcs.conductor,
                neutral,
                "Ahoy up there! Would you like to ride our minecart to Keldagrim? It's free.",
            )
            go = choice2("Yes please.", true, "No thanks.", false)
            chatPlayer(if (go) happy else neutral, if (go) "Yes please." else "No thanks.")
        }
        if (go) rideTo(RAIL_TERMINUS)
    }

    private suspend fun ProtectedAccess.travelFromGe() {
        if (player.gdState < GdStages.STARTED) {
            mes("The trapdoor won't open.") // Authored.
            return
        }
        rideTo(RAIL_TERMINUS)
    }

    /* Riding. */

    private suspend fun ProtectedAccess.ride(at: CoordGrid) {
        val track = CARTS.firstOrNull { it.tile == at } ?: return
        if (player.gdState < GdStages.STARTED) {
            mes("You're not allowed to ride the dwarves' carts.") // Authored.
            return
        }
        val ticket = track.ticket?.invoke()
        if (ticket != null) {
            if (ticket !in inv) {
                mes("You need a ticket to ride this cart.") // Authored.
                return
            }
            invDel(inv, ticket, 1)
        }
        rideTo(track.dest)
    }

    private suspend fun ProtectedAccess.rideTo(dest: CoordGrid) {
        mes("You climb into the cart.") // Authored.
        delay(RIDE_TICKS)
        telejump(collision.nearestWalkable(dest))
        delay(1)
    }

    private fun Dialogue.sirMadam(): String =
        if (player.appearance.bodyType == constants.bodytype_a) "sir" else "madam"

    class Track(val tile: CoordGrid, val ticket: (() -> ObjType)?, val dest: CoordGrid)

    class Outer(val fare: Int, val ticket: () -> ObjType, val open: (ProtectedAccess) -> Boolean)

    companion object {
        const val ICE_FARE = 150
        const val WOLF_FARE = 100
        private const val RIDE_TICKS = 4

        val RAIL_TERMINUS = CoordGrid(2914, 10178, 0)
        val ICE_ARRIVAL = CoordGrid(2994, 9838, 0)
        val WOLF_ARRIVAL = CoordGrid(2876, 9868, 0)
        val GE_ARRIVAL = CoordGrid(3141, 3504, 0)

        /** Keldagrim tracks 1-4 (west-end buffers, south to north) and the two outer stations. */
        val CARTS =
            listOf(
                Track(CoordGrid(2911, 10169, 0), { CartObjs.kelda_ice }, ICE_ARRIVAL),
                Track(CoordGrid(2911, 10173, 0), null, GE_ARRIVAL),
                Track(CoordGrid(2911, 10175, 0), { CartObjs.kelda_wolf }, WOLF_ARRIVAL),
                Track(CoordGrid(2995, 9836, 0), { CartObjs.ice_kelda }, RAIL_TERMINUS),
                Track(CoordGrid(2875, 9869, 0), { CartObjs.wolf_kelda }, RAIL_TERMINUS),
            )

        val MINE = Outer(ICE_FARE, { CartObjs.ice_kelda }) { it.player.gdState >= GdStages.STARTED }
        val WOLF =
            Outer(WOLF_FARE, { CartObjs.wolf_kelda }) {
                wolfRoute(it.player)
            }

        /**
         * Wiki "Keldagrim minecart system": the White Wolf Mountain route (Track 3) needs Fishing
         * Contest and The Giant Dwarf complete (checker 12-09).
         */
        internal fun wolfRoute(player: Player): Boolean =
            player.isQuestComplete(FISHING_CONTEST) && player.isQuestComplete(GIANT_DWARF)
    }
}

internal object CartNpcs : NpcReferences() {
    val conductor = find("dwarf_city_train_conductor1")
    val conductor_wolf = find("dwarf_city_train_conductor6")
    val conductor_mine = find("dwarf_city_train_conductor7")
}

internal object CartLocs : LocReferences() {
    val cart = find("keldagrim_train_cart")
    val ge_trapdoor = find("ge_keldagrim_trapdoor")
}

internal object CartObjs : ObjReferences() {
    val coins = find("coins")
    val charos_a = find("ring_of_charos_unlocked")
    val kelda_ice = find("dwarf_minecart_ticket_kelda_ice")
    val ice_kelda = find("dwarf_minecart_ticket_ice_kelda")
    val kelda_wolf = find("dwarf_minecart_ticket_kelda_whitewolf")
    val wolf_kelda = find("dwarf_minecart_ticket_whitewolf_kelda")
}
