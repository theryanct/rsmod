package org.rsmod.content.quests.dragonslayer2

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.death.PlayerDeath
import org.rsmod.api.player.events.BossEntryOverrides
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.registry.player.PlayerRegistry
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.content.bosses.galvek.GalvekScript
import org.rsmod.content.bosses.toolkit.BossArenas
import org.rsmod.content.quests.dragonslayer2.DragonSlayerII.Companion.DRAGON_SLAYER_II
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.QuestTicks
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestLeaveHooks
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.fremenniktrials.fremennikName
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.map.CoordGrid

/**
 * Dragon Slayer II's Part V (Wiki "The Final Fight Begins", "End of the Battle"; Quest Helper 200 and 205): Galvek on
 * Varrock's grand ship, on his live script (content/bosses galvek), and the ending.
 *
 * - 200, after the second wave: Sir Tiffy on the deck plays "The Final Fight Begins" and the fight starts ([start]): 201,
 *   and Galvek's arena entered, which brings him out (galvek.toml's `refuse.part_of` 200-201 makes the quester his). One
 *   Galvek in the world: while he is out for anyone, or another quester is on the deck, it is refused, the stage kept.
 * - No checkpoint inside the fight (Wiki): a logout, a death, a teleport or an escape loses it, back to 200 ([lost]); the
 *   arena's own resets take Galvek away once nobody is left in his fight. Torfinn takes a player at 200-201 back to the
 *   deck ([toDeck]), refused the same way while Galvek is out.
 * - The pool's dream is refused while a quester at 200-214 stands on the deck ([questerOnDeck]): the deck is theirs.
 * - His kill (the spec's [[kills]]): 205 and Bob's grave in Burthorpe; a death in the same tick respawns there ([GRAVESIDE])
 *   and nowhere else. "End of the Battle" plays there as soon as the player is free, and again on each login by the
 *   grave at 205 (Quest Helper has no stage between it and Alec's 210, so none is written for it).
 *
 * Authored (not Wiki): where by the grave the player lands, the refusal's line, and that the ending plays by the grave
 * (the Wiki's is a cutscene on the deck, then the grave); Neite isn't at the grave (the cache's is the dream's).
 */
@Singleton
public class Ds2Finale
@Inject
constructor(
    private val ticks: QuestTicks,
    private val players: PlayerList,
    private val launcher: ProtectedAccessLauncher,
    private val playerDeath: PlayerDeath,
) {
    private val dialogue by lazy { QuestDialogue.load(DragonSlayerII::class.java, "dragon_slayer_ii") }

    private val speakers by lazy {
        mapOf(
            "Zorgoth" to Ds2FinaleNpcs.zorgoth,
            "Jardric" to Ds2FinaleNpcs.jardric,
            "Oneiromancer" to Ds2FinaleNpcs.oneiromancer,
            "Sir Tiffy Cashien" to Ds2FinaleNpcs.sir_tiffy,
            "Wise Old Man" to Ds2FinaleNpcs.wom,
            "Brundt the Chieftain" to Ds2FinaleNpcs.brundt,
            "Achietties" to Ds2FinaleNpcs.achietties,
        )
    }

    // transient: the players whose fight or ending [watch] follows (one job each); a login starts it again.
    private val watching = HashSet<Player>()

    public fun addTo(hooks: QuestSpecHooks) {
        with(hooks) {
            predicate("galvek_busy") { busy(it) }
            action("galvek_fight") { start() }
            // [quest.leave_hooks] battle_ending (205): a login by the grave plays the ending again.
            leave("battle_ending") { player, moment -> if (moment == QuestLeaveHooks.Moment.Login) watch(player) }
        }
        // The pool's dream while a quester is on the deck: refused (their fight is his for now).
        BossEntryOverrides[GalvekScript.KEY] = {
            if (questerOnDeck()) {
                mes(GalvekScript.OUTSIDE_LINE)
                true
            } else {
                false
            }
        }
        playerDeath.registerRespawn { player -> if (diesIntoEnding(player)) GRAVESIDE else null }
        live = this
    }

    /** Galvek is out (a dream's, another quester's), or another quester waits on the deck: no fight for [player]. */
    public fun busy(player: Player): Boolean =
        GalvekScript.live?.isOut() == true || players.any { it !== player && it.isSlotAssigned && Ds2Battle.onGrandShip(it.coords) && it.questState(DRAGON_SLAYER_II) in QUESTERS }

    private fun questerOnDeck(): Boolean = players.any { it.isSlotAssigned && Ds2Battle.onGrandShip(it.coords) && it.questState(DRAGON_SLAYER_II) in QUESTERS }

    /** Sir Tiffy's "The Final Fight Begins" over: 201 and Galvek out, unless someone took the deck meanwhile. */
    private fun ProtectedAccess.start() {
        if (player.questState(DRAGON_SLAYER_II) != READY || !Ds2Battle.onGrandShip(player.coords)) return
        if (busy(player)) {
            mes(BUSY)
            return
        }
        player.setQuestState(DRAGON_SLAYER_II, FIGHTING)
        BossArenas.enter(player, GalvekScript.KEY)
        watch(player)
    }

    /** Torfinn's way back at 200-201: the deck, the fight not yet on (refused while Galvek is out for anyone). */
    public fun ProtectedAccess.toDeck() {
        if (busy(player)) {
            mes(BUSY)
            return
        }
        if (player.questState(DRAGON_SLAYER_II) == FIGHTING) player.setQuestState(DRAGON_SLAYER_II, READY)
        telejump(Ds2Battle.GRAND_SHIP_DECK)
    }

    /** The fight lost (a logout, a login, a death, off the deck): back to 200; Sir Tiffy starts it again. */
    public fun lost(player: Player) {
        if (player.questState(DRAGON_SLAYER_II) == FIGHTING) player.setQuestState(DRAGON_SLAYER_II, READY)
    }

    /**
     * battle_checkpoint at 200-201, after the battle's own move (the deck): the fight is lost; a login onto a deck that is
     * someone else's for now (Galvek out, another quester there) lands at Torfinn's dock instead, so a quester and a
     * dreamer are never both in his fight.
     */
    public fun leave(player: Player, moment: QuestLeaveHooks.Moment, registry: PlayerRegistry) {
        if (player.questState(DRAGON_SLAYER_II) !in READY..FIGHTING) return
        lost(player)
        if (moment == QuestLeaveHooks.Moment.Login && Ds2Battle.onGrandShip(player.coords) && busy(player)) {
            Ds2Battle.moveOnLeave(player, Ds2Ungael.RELLEKKA, moment, registry)
        }
    }

    /**
     * Each tick for [player]: in the fight (201) off the deck by any route it is lost; at 205 the ending plays once they
     * are free (alive, not busy) by the grave. Ends with a logout, the ending started, away from the grave, or any other
     * stage.
     */
    private fun watch(player: Player) {
        if (!watching.add(player)) return
        ticks.add {
            val keep =
                player.isSlotAssigned &&
                    when (player.questState(DRAGON_SLAYER_II)) {
                        FIGHTING -> Ds2Battle.onGrandShip(player.coords).also { if (!it) lost(player) }
                        FINISHING -> player.hitpoints <= 0 || (byGrave(player) && !launcher.launch(player) { ending() })
                        else -> false
                    }
            if (!keep) watching.remove(player)
            keep
        }
    }

    /** Whether [player]'s fight or ending is watched (tests). */
    public fun watched(player: Player): Boolean = player in watching

    /** "End of the Battle". It writes no stage: Quest Helper's next is Alec's (205 to 210). */
    private suspend fun ProtectedAccess.ending() {
        runQuestSection(null, dialogue, ENDING, SimpleQuestHooks(rewrites = { it.replace(FREMENNIK_NAME, player.fremennikName) }), speakers)
    }

    private fun byGrave(player: Player): Boolean = player.coords.level == GRAVESIDE.level && player.coords.chebyshevDistance(GRAVESIDE) <= GRAVE_RADIUS

    /**
     * A death at 205 on the deck (the kill's tele skipped: they were dying) or by the grave (moved there the same tick):
     * the respawn is by the grave, whichever came first.
     */
    private fun diesIntoEnding(player: Player): Boolean =
        player.questState(DRAGON_SLAYER_II) == FINISHING && (Ds2Battle.onGrandShip(player.coords) || byGrave(player))

    public companion object {
        /** The running script (tests). */
        @Volatile public var live: Ds2Finale? = null

        /** Quest Helper: 200 the fight's start (Sir Tiffy), 201 in it; galvek.toml's `refuse.part_of`. */
        public const val READY: Int = 200
        public const val FIGHTING: Int = 201
        /** Galvek dead ([DragonSlayerII.FINISHING]), until Alec. */
        public const val FINISHING: Int = DragonSlayerII.FINISHING

        /** A quester the deck is kept for: from the fight's start to the quest's end. */
        public val QUESTERS: IntRange = READY until DragonSlayerII.COMPLETE

        public const val ENDING: String = "End of the Battle"
        private const val FREMENNIK_NAME = "[Fremennik name]"

        /** Bob's grave (ds2_grave, 2930,3556, east of Unferth's house): two tiles west of it. Authored. */
        public val GRAVESIDE: CoordGrid = CoordGrid(2928, 3556, 0)
        /** Round [GRAVESIDE]: a death here at 205 is the kill's (authored). */
        private const val GRAVE_RADIUS = 8

        /** Authored (not Wiki): the deck is someone else's for now. */
        public const val BUSY: String = "Someone else is fighting Galvek right now."
    }
}

internal object Ds2FinaleNpcs : NpcReferences() {
    val zorgoth = find("zorgoth_fleet")
    val jardric = find("ds2_battle_jardric_final")
    val oneiromancer = find("ds2_battle_oneiromancer_final")
    val sir_tiffy = find("ds2_battle_sir_tiffy_cashien_final")
    val wom = find("ds2_battle_wom_final")
    val brundt = find("ds2_battle_brundt_final")
    val achietties = find("ds2_battle_achietties_final")
}
