package org.rsmod.content.travel.desert

import jakarta.inject.Inject
import org.rsmod.api.config.refs.objs
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.isNpcOpBound
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.travel.ships.nearestWalkable
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext
import org.rsmod.routefinder.collision.CollisionFlagMap

/**
 * Ali Morrisane's magic carpets (Wiki "Magic carpet", Transcript:Rug Merchant). Two hubs: the
 * Shantay Pass (to Uzer, the Bedabin Camp and north Pollnivneach) and south Pollnivneach (to
 * Nardah, Sophanem and Menaphos); every other station only flies back to its hub. Fare 200 coins;
 * Uzer needs The Golem, Sophanem and Menaphos Icthlarin's Little Helper (Wiki). Travel holds the
 * player for the Wiki's ride time between a fade out and in.
 *
 * "Talk-to" runs the transcript; "Travel" goes straight to the destination choice (Wiki changelog:
 * the Travel option "now has less dialogue").
 *
 * Desert Easy: "Travel from the Shantay Pass to Pollnivneach by magic carpet."
 *
 * Not built: the Rogue Trader / Ring of Charos(a) discounts and the Desert Hard free rides.
 */
class MagicCarpets
@Inject
constructor(
    private val collision: CollisionFlagMap,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        for (station in Station.entries) {
            val seller = CarpetNpcs.sellers.getValue(station)
            if (!isNpcOpBound(seller, 1)) onOpNpc1(seller) { talk(it.npc) }
            if (!isNpcOpBound(seller, 3)) onOpNpc3(seller) { travel(it.npc, greet = false) }
        }
    }

    private fun stationOf(npc: Npc): Station? =
        Station.entries.minByOrNull { it.merchant.chebyshev(npc.coords) }?.takeIf {
            it.merchant.chebyshev(npc.coords) <= STATION_RADIUS
        }

    private suspend fun ProtectedAccess.talk(npc: Npc) {
        var yes = false
        startDialogue(npc) {
            chatPlayer(neutral, "Hello.")
            if (stationOf(npc) == Station.Uzer && player.stormBrewing()) {
                // Wiki: Transcript:Shadow of the Storm, "Talking to the Rug Merchant".
                chatNpc(
                    neutral,
                    "Good heavens! I've never seen a weather like this before! It looks like a real sandstorm is coming up!",
                )
                chatNpc(neutral, "Ali Morrisane's carpet fleet flies in any weather, though! Do you require our services?")
            } else {
                chatNpc(
                    neutral,
                    "Greetings, desert traveler. Do you require the services of Ali Morrisane's flying carpet fleet?",
                )
            }
            yes = choice2("Yes please.", true, "No thanks.", false)
            if (yes) chatPlayer(neutral, "Yes please.") else chatPlayer(neutral, "No thanks.")
        }
        if (yes) travel(npc, greet = true)
    }

    private suspend fun ProtectedAccess.travel(npc: Npc, greet: Boolean) {
        val from = stationOf(npc) ?: return
        var dest: Station? = null
        startDialogue(npc) { dest = destination(from, greet) }
        val to = dest ?: return
        fly(from, to)
    }

    /** Transcript:Rug Merchant, "Yes please." by station. */
    private suspend fun Dialogue.destination(from: Station, greet: Boolean): Station? {
        val refuse = "Fair enough, magic carpet travel isn't for everyone. Enjoy the walk."
        when (from) {
            Station.Shantay -> {
                if (greet) {
                    chatNpc(neutral, "From here you can travel to Uzer, to the Bedabin camp or to the North of Pollnivneach.")
                    chatNpc(
                        neutral,
                        "The second major carpet hub station, to the south of Pollnivneach is in easy walking " +
                            "distance from there.",
                    )
                }
                val uzer = player.golemDone()
                val pick =
                    if (uzer) {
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
                return said(pick, refuse, ANY_OF_THOSE) { it.optionText }
            }
            Station.PollnivneachSouth -> {
                if (greet) {
                    chatNpc(neutral, "From here you can travel to Nardah and the Menaphite cities of Sophanem and Menaphos.")
                }
                val pick =
                    if (player.ilhDone()) {
                        choice4(
                            "I want to travel to Nardah.", Station.Nardah,
                            "I want to travel to Menaphos.", Station.Menaphos,
                            "I want to travel to Sophanem.", Station.Sophanem,
                            "I don't want to travel to any of those places.", null,
                        )
                    } else {
                        choice2(
                            "I want to travel to Nardah.", Station.Nardah,
                            "I don't want to travel to any of those places.", null,
                        )
                    }
                return said(pick, refuse, ANY_OF_THOSE) { it.optionText }
            }
            else -> {
                val hub = from.hub
                if (greet) chatNpc(neutral, from.backLine)
                val pick = choice2(from.backOption, hub, "I don't want to travel there.", null)
                return said(pick, refuse, "I don't want to travel there.") { from.backOption }
            }
        }
    }

    private suspend fun Dialogue.said(pick: Station?, refuse: String, no: String, text: (Station) -> String): Station? {
        if (pick == null) {
            chatPlayer(neutral, no)
            chatNpc(neutral, refuse)
            return null
        }
        chatPlayer(neutral, text(pick))
        return pick
    }

    private suspend fun ProtectedAccess.fly(from: Station, to: Station) {
        if (invTotal(inv, objs.coins) < FARE) {
            mes("You need $FARE coins to travel on a magic carpet.") // Authored (not Wiki).
            return
        }
        val arrival = collision.nearestWalkable(to.merchant.translate(1, 0))
        invDel(inv, objs.coins, FARE)
        mes("You hop onto the magic carpet.") // Authored (not Wiki).
        fadeOverlay(startColour = 0, startTransparency = 255, endColour = 0, endTransparency = 0, clientDuration = 50)
        delay(rideTicks(from, to))
        telejump(arrival)
        delay(1)
        fadeOverlay(startColour = 0, startTransparency = 0, endColour = 0, endTransparency = 255, clientDuration = 50)
        closeFadeOverlay()
        if (from == Station.Shantay && to == Station.PollnivneachNorth) {
            diaries.complete(player, DiaryTask.DesertCarpet)
        }
        // Desert Medium: "Travel to Uzer via Magic Carpet."
        if (to == Station.Uzer) diaries.complete(player, DiaryTask.DesertCarpetUzer)
    }

    /** Wiki "Magic carpet" travel times (ticks). */
    private fun rideTicks(from: Station, to: Station): Int =
        when (from to to) {
            Station.Shantay to Station.Uzer -> 67
            Station.Shantay to Station.Bedabin -> 77
            Station.Shantay to Station.PollnivneachNorth -> 63
            Station.Uzer to Station.Shantay -> 63
            Station.Bedabin to Station.Shantay -> 73
            Station.PollnivneachNorth to Station.Shantay -> 58
            Station.PollnivneachSouth to Station.Sophanem -> 72
            Station.PollnivneachSouth to Station.Menaphos -> 87
            Station.PollnivneachSouth to Station.Nardah -> 36
            Station.Sophanem to Station.PollnivneachSouth -> 72
            Station.Menaphos to Station.PollnivneachSouth -> 85
            Station.Nardah to Station.PollnivneachSouth -> 36
            else -> DEFAULT_RIDE
        }

    private fun Player.golemDone(): Boolean = vars[CarpetVarBits.golem] >= GOLEM_COMPLETE

    private fun Player.ilhDone(): Boolean = vars[CarpetVarBits.ilh] >= ILH_COMPLETE

    /** Shadow of the Storm started and not complete: the sandstorm over Uzer. */
    private fun Player.stormBrewing(): Boolean = vars[CarpetVarBits.sots] in 1 until SOTS_COMPLETE

    private fun CoordGrid.chebyshev(other: CoordGrid): Int =
        if (level != other.level) Int.MAX_VALUE else maxOf(kotlin.math.abs(x - other.x), kotlin.math.abs(z - other.z))

    private companion object {
        /** Wiki "Magic carpet": 200 coins. */
        const val FARE = 200
        const val ANY_OF_THOSE = "I don't want to travel to any of those places."
        const val STATION_RADIUS = 12
        const val DEFAULT_RIDE = 60
        /** The Golem's, Icthlarin's Little Helper's and Shadow of the Storm's complete values. */
        const val GOLEM_COMPLETE = 10
        const val ILH_COMPLETE = 26
        const val SOTS_COMPLETE = 125
    }
}

/**
 * The stations, at their Rug Merchant's map spawn. [hub] is where a non-hub station flies; its
 * lines and option are Transcript:Rug Merchant's.
 */
internal enum class Station(
    val merchant: CoordGrid,
    val optionText: String,
    val backLine: String = "",
    val backOption: String = "",
) {
    Shantay(CoordGrid(3311, 3109, 0), "I want to travel to the Shantay Pass."),
    Uzer(
        CoordGrid(3467, 3110, 0),
        "I want to travel to Uzer.",
        "You can travel from here back to the Shantay Pass.",
        "That sounds good, take me there.",
    ),
    Bedabin(
        CoordGrid(3182, 3043, 0),
        "I want to travel to the Bedabin camp.",
        "From here you can travel to the Shantay Pass.",
        "Take me there.",
    ),
    PollnivneachNorth(
        CoordGrid(3350, 3002, 0),
        "I want to travel to Pollnivneach.",
        "From here you can travel to the Shantay Pass - the Southern gate of Al Kharid.",
        "Take me to the Pass then.",
    ),
    PollnivneachSouth(CoordGrid(3348, 2942, 0), "I want to travel to Pollnivneach."),
    Nardah(
        CoordGrid(3401, 2918, 0),
        "I want to travel to Nardah.",
        "The carpets here will take you to the south of Pollnivneach.",
        "Let's go then.",
    ),
    Sophanem(
        CoordGrid(3287, 2813, 0),
        "I want to travel to Sophanem.",
        "The carpets here will take you to the south of Pollnivneach. Do you want to take a lift?",
        "Pollnivneach will do.",
    ),
    Menaphos(
        CoordGrid(3243, 2813, 0),
        "I want to travel to Menaphos.",
        "The carpets here will take you to the south of Pollnivneach.",
        "Let's go then.",
    );

    val hub: Station
        get() =
            when (this) {
                Uzer, Bedabin, PollnivneachNorth -> Shantay
                Nardah, Sophanem, Menaphos -> PollnivneachSouth
                else -> this
            }
}

internal object CarpetNpcs : NpcReferences() {
    private val seller1 = find("magic_carpet_seller1")
    private val seller2 = find("magic_carpet_seller2")
    private val seller3 = find("magic_carpet_seller3")
    private val seller5 = find("magic_carpet_seller5")
    private val seller6 = find("magic_carpet_seller6")

    /** Each station's merchant type (map spawns: seller5 and seller6 stand at several stations). */
    val sellers: Map<Station, NpcType> by lazy {
        mapOf(
            Station.Shantay to seller1,
            Station.Bedabin to seller2,
            Station.PollnivneachSouth to seller3,
            Station.PollnivneachNorth to seller5,
            Station.Uzer to seller5,
            Station.Nardah to seller6,
            Station.Sophanem to seller6,
            Station.Menaphos to seller6,
        )
    }
}

internal object CarpetVarBits : VarBitReferences() {
    val golem = find("golem_a")
    val ilh = find("ics_little_var")
    val sots = find("agrith_quest")
}
