package org.rsmod.content.travel.carpets

import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Ali Morrisane's magic carpets (OSRS Wiki "Magic carpet", Transcript:Rug Merchant): 200 coins a
 * ride between the Shantay Pass hub (Uzer after The Golem, the Bedabin Camp, north Pollnivneach)
 * and the south Pollnivneach hub (Nardah). Talk-to asks "Yes please." first; Travel goes straight
 * to the station's destinations (the Wiki has no Travel-op dialogue, so it reuses the menu).
 * Desert Easy: "Travel from the Shantay Pass to Pollnivneach by magic carpet."
 *
 * Not built: Menaphos / Sophanem (Icthlarin's Little Helper), the fare discounts (Ring of Charos(a),
 * Rogue Trader, Desert Hard's free rides), the lore options (Ali Morrisane, the fleet, questions)
 * and the ride animation (a fade, as for ships).
 */
class MagicCarpets
@Inject
constructor(private val collision: CollisionFlagMap, private val diaries: AchievementDiaries) : PluginScript() {
    override fun ScriptContext.startup() {
        for (seller in CarpetNpcs.sellers) {
            if (!isNpcOpBound(seller, 1)) onOpNpc1(seller) { talk(it.npc) }
            if (!isNpcOpBound(seller, 3)) onOpNpc3(seller) { destinations(it.npc) }
        }
    }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        var travel = false
        startDialogue(npc) {
            chatPlayer(neutral, "Hello.")
            chatNpc(
                neutral,
                "Greetings, desert traveler. Do you require the services of Ali Morrisane's flying carpet fleet?",
            )
            travel = choice2("Yes please.", true, "No thanks.", false)
            if (travel) {
                chatPlayer(neutral, "Yes please.")
            } else {
                chatPlayer(neutral, "No thanks.")
                chatNpc(neutral, "Come back anytime.")
            }
        }
        if (travel) destinations(npc)
    }

    private suspend fun ProtectedAccess.destinations(npc: Npc) {
        val station = Station.nearest(npc.coords) ?: return
        var dest: Station? = null
        startDialogue(npc) {
            when (station) {
                Station.Shantay -> {
                    chatNpc(neutral, "From here you can travel to Uzer, to the Bedabin camp or to the North of Pollnivneach.")
                    chatNpc(
                        neutral,
                        "The second major carpet hub station, to the south of Pollnivneach is in easy walking " +
                            "distance from there.",
                    )
                    val golem = player.vars[CarpetVarps.golem_quest] >= GOLEM_COMPLETE
                    val pick =
                        if (golem) {
                            choice4(
                                "I want to travel to Uzer.", Station.Uzer,
                                "I want to travel to the Bedabin camp.", Station.Bedabin,
                                "I want to travel to Pollnivneach.", Station.PollnivneachNorth,
                                "I don't want to travel to any of those places.", null,
                            )
                        } else {
                            choice3(
                                "I want to travel to the Bedabin camp.", Station.Bedabin,
                                "I want to travel to Pollnivneach.", Station.PollnivneachNorth,
                                "I don't want to travel to any of those places.", null,
                            )
                        }
                    dest = pick
                    when (pick) {
                        Station.Uzer -> chatPlayer(neutral, "I want to travel to Uzer.")
                        Station.Bedabin -> chatPlayer(neutral, "I want to travel to the Bedabin camp.")
                        Station.PollnivneachNorth -> chatPlayer(neutral, "I want to travel to Pollnivneach.")
                        else -> refuse("I don't want to travel to any of those places.")
                    }
                }
                Station.Uzer -> {
                    chatNpc(neutral, "You can travel from here back to the Shantay Pass.")
                    dest = offer("That sounds good, take me there.", Station.Shantay)
                }
                Station.Bedabin -> {
                    chatNpc(neutral, "From here you can travel to the Shantay Pass.")
                    dest = offer("Take me there.", Station.Shantay)
                }
                Station.PollnivneachNorth -> {
                    chatNpc(neutral, "From here you can travel to the Shantay Pass - the Southern gate of Al Kharid.")
                    dest = offer("Take me to the Pass then.", Station.Shantay)
                }
                Station.PollnivneachSouth -> {
                    chatNpc(
                        neutral,
                        "From here you can travel to Nardah and the Menaphite cities of Sophanem and Menaphos.",
                    )
                    dest = offer("I want to travel to Nardah.", Station.Nardah, "I don't want to travel to any of those places.")
                }
                Station.Nardah -> {
                    chatNpc(neutral, "The carpets here will take you to the south of Pollnivneach.")
                    dest = offer("Let's go then.", Station.PollnivneachSouth)
                }
            }
        }
        val to = dest ?: return
        ride(station, to)
    }

    private suspend fun org.rsmod.api.player.dialogue.Dialogue.offer(
        yes: String,
        to: Station,
        no: String = "I don't want to travel there.",
    ): Station? {
        val go = choice2(yes, true, no, false)
        if (go) {
            chatPlayer(neutral, yes)
            return to
        }
        refuse(no)
        return null
    }

    private suspend fun org.rsmod.api.player.dialogue.Dialogue.refuse(line: String) {
        chatPlayer(neutral, line)
        chatNpc(neutral, "Fair enough, magic carpet travel isn't for everyone. Enjoy the walk.")
    }

    private suspend fun ProtectedAccess.ride(from: Station, to: Station) {
        val dest = collision.nearestWalkable(to.pin)
        if (invTotal(inv, objs.coins) < FARE) {
            mes("You need $FARE coins to travel by magic carpet.") // Authored (not Wiki).
            return
        }
        invDel(inv, objs.coins, FARE)
        mes("You pay $FARE coins and board the magic carpet.") // Authored (not Wiki).
        fadeOverlay(startColour = 0, startTransparency = 255, endColour = 0, endTransparency = 0, clientDuration = 50)
        delay(RIDE_TICKS)
        telejump(dest)
        delay(1)
        fadeOverlay(startColour = 0, startTransparency = 0, endColour = 0, endTransparency = 255, clientDuration = 50)
        closeFadeOverlay()
        if (from == Station.Shantay && to == Station.PollnivneachNorth) {
            diaries.complete(player, DiaryTask.DesertMagicCarpet)
        }
    }

    /** Carpet stations: the Wiki map pins (Magic carpet) and the rug merchant standing by each. */
    internal enum class Station(val pin: CoordGrid, val merchant: CoordGrid) {
        Shantay(CoordGrid(3312, 3108, 0), CoordGrid(3311, 3109, 0)),
        Bedabin(CoordGrid(3184, 3043, 0), CoordGrid(3182, 3043, 0)),
        PollnivneachNorth(CoordGrid(3352, 3002, 0), CoordGrid(3350, 3001, 0)),
        PollnivneachSouth(CoordGrid(3346, 2944, 0), CoordGrid(3348, 2942, 0)),
        Nardah(CoordGrid(3400, 2917, 0), CoordGrid(3401, 2918, 0)),
        Uzer(CoordGrid(3469, 3112, 0), CoordGrid(3467, 3110, 0));

        companion object {
            /** The station whose merchant spawn is within 12 tiles of [at] (merchants barely wander). */
            fun nearest(at: CoordGrid): Station? =
                entries.minByOrNull { it.merchant.chebyshev(at) }?.takeIf { it.merchant.chebyshev(at) <= 12 }

            private fun CoordGrid.chebyshev(o: CoordGrid): Int =
                if (level != o.level) Int.MAX_VALUE else maxOf(kotlin.math.abs(x - o.x), kotlin.math.abs(z - o.z))
        }
    }

    private companion object {
        const val FARE = 200
        const val RIDE_TICKS = 4
        /** The Golem's stored value once complete (content/quests golem: COMPLETE). */
        const val GOLEM_COMPLETE = 10
    }
}

internal object CarpetNpcs : NpcReferences() {
    val sellers: List<NpcType> =
        (1..8).map { find("magic_carpet_seller$it") }
}

internal object CarpetVarps : VarpReferences() {
    val golem_quest = find("golem_quest")
}
