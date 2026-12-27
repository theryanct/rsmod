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
 *   and Galvek's arena entered, which brings him out (galvek.toml's `refuse.part_of`, 201 only, makes the quester his).
 *   One Galvek and one fight on the deck: while he is out for anyone (his body too, until it is gone), or anyone else at
 *   185-214 is on the deck, it is refused, the stage kept ([busy]).
 * - No checkpoint inside the fight (Wiki): a logout, a death, a teleport or an escape loses it, back to 200 ([lost]; a
 *   logout saves 201 and the login loses it a tick on, [leave]); the arena's own resets take Galvek away once nobody is
 *   left in his fight. [fighters] last until his fight is over ([endWithFight]). Torfinn takes a player at 200-201 back
 *   to the deck ([toDeck]), refused the same way; at 185-199 Torfinn and a login onto the deck are refused while Galvek
 *   is out ([galvekOut]), the dream's too.
 * - The pool's dream is refused while a quester at 200-214 stands on the deck ([questerOnDeck]): the deck is theirs.
 * - His kill (the spec's [[kills]]): only a player at 201, or one who was at 201 in this same fight and lost it as he died
 *   ([credited]), gets 205 and Bob's grave in Burthorpe. A player dying on the deck or by the grave at 205 respawns by the
 *   grave ([GRAVESIDE]); one whose death began a few ticks before his respawns where any death does. "End of the Battle"
 *   plays by the grave as soon as the player is free there, and again on each login by the grave at 205; one who never
 *   gets there goes on to Alec all the same (Quest Helper has no stage between it and Alec's 210, so none is written).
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

    // transient: the players set to 201 in Galvek's current fight ([start]); a new fight starts it again.
    private val fighters = HashSet<Player>()

    // transient: the number of Galvek's current fight ([start]), so an old fight's end clears nothing of a new one.
    private var fight = 0

    public fun addTo(hooks: QuestSpecHooks) {
        with(hooks) {
            predicate("galvek_busy") { busy(it) }
            predicate("galvek_credit") { credited(it) }
            action("galvek_fight") { start() }
            action("deck_escape") { deckEscape() }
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

    /**
     * Galvek is out (a dream's, another quester's, his body until it is gone), or anyone else at 185-214 is on the deck
     * (the battle's last fights, another quester): no fight for [player].
     */
    public fun busy(player: Player): Boolean =
        galvekOut() || players.any { it !== player && it.isSlotAssigned && Ds2Battle.onGrandShip(it.coords) && it.questState(DRAGON_SLAYER_II) in ON_DECK }

    /** Galvek is out for anyone, the dream included: the battle's way onto the deck at 185-199 is refused. */
    public fun galvekOut(): Boolean = GalvekScript.live?.isOut() == true

    private fun questerOnDeck(): Boolean = players.any { it.isSlotAssigned && Ds2Battle.onGrandShip(it.coords) && it.questState(DRAGON_SLAYER_II) in QUESTERS }

    /** His kill counts for [player]: at 201, or set to 201 in this same fight and lost it as he died (back at 200). */
    private fun credited(player: Player): Boolean =
        when (player.questState(DRAGON_SLAYER_II)) {
            FIGHTING -> true
            READY -> player in fighters
            else -> false
        }

    /** Sir Tiffy's "The Final Fight Begins" over: 201 and Galvek out, unless someone took the deck meanwhile. */
    private fun ProtectedAccess.start() {
        if (player.questState(DRAGON_SLAYER_II) != READY || !Ds2Battle.onGrandShip(player.coords)) return
        if (busy(player)) {
            mes(BUSY)
            return
        }
        // A new fight (nobody's is on: busy): the last one's players are no part of it.
        fighters.clear()
        fighters += player
        val mine = ++fight
        player.setQuestState(DRAGON_SLAYER_II, FIGHTING)
        BossArenas.enter(player, GalvekScript.KEY)
        watch(player)
        endWithFight(mine)
    }

    /**
     * [fighters] cleared once fight [mine] is over: Galvek gone (his body too) for [OUT_WAIT] ticks, so his kill's credit
     * and a death in step with his (both at his death) have been settled; a newer fight clears them itself.
     */
    private fun endWithFight(mine: Int) {
        var gone = 0
        ticks.add {
            if (fight != mine) return@add false
            if (galvekOut()) {
                gone = 0
                return@add true
            }
            if (++gone < OUT_WAIT) return@add true
            fighters.clear()
            false
        }
    }

    /**
     * Sir Tiffy's Escape from 202 on: in the pool's dream, by the pool (the dream's own end, as after his kill); anywhere
     * else the battle's escape to Rellekka. No stage changes. Authored (not Wiki).
     */
    private suspend fun ProtectedAccess.deckEscape() {
        if (GalvekScript.live?.inDream(player) == true) {
            telejump(GalvekScript.POOL)
            return
        }
        Ds2VoyageHooks.live?.run { escape() }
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
     * battle_checkpoint's login at 200-201, after the battle's own move (the deck): a login onto a deck that is someone
     * else's for now (Galvek out, anyone else at 185-214 there) lands at Torfinn's dock instead, so a quester and a
     * dreamer are never both in his fight; at 201 the fight is lost one tick on ([loseAfterLogin]: a leave hook's own
     * stage change is put back). A logout saves 201 for that login; a death is [watch]'s, once off the deck. At 185-199
     * it is [battleRefused]'s, before the battle's fight starts.
     */
    public fun leave(player: Player, moment: QuestLeaveHooks.Moment, registry: PlayerRegistry) {
        if (moment != QuestLeaveHooks.Moment.Login || player.questState(DRAGON_SLAYER_II) !in READY..FIGHTING) return
        if (Ds2Battle.onGrandShip(player.coords) && busy(player)) Ds2Battle.moveOnLeave(player, Ds2Ungael.RELLEKKA, moment, registry)
        if (player.questState(DRAGON_SLAYER_II) == FIGHTING) {
            ticks.add {
                loseAfterLogin(player)
                false
            }
        }
    }

    /** One tick after a login at 201: back to 200 unless they are in his running fight; Sir Tiffy starts it again. */
    private fun loseAfterLogin(player: Player) {
        if (!player.isSlotAssigned || player.questState(DRAGON_SLAYER_II) != FIGHTING) return
        if (player in fighters && galvekOut()) return
        lost(player)
    }

    /**
     * Each tick for [player]: in the fight (201) off the deck by any route it is lost; lost (200), it goes on while his
     * fight does, so a kill credited after it ([credited]) plays the ending at once; at 205 the ending plays once they are
     * free (alive, not busy) by the grave. Ends with a logout, the ending started, away from the grave, his fight over at
     * 200, or any other stage.
     */
    private fun watch(player: Player) {
        if (!watching.add(player)) return
        ticks.add {
            val keep =
                player.isSlotAssigned &&
                    when (player.questState(DRAGON_SLAYER_II)) {
                        FIGHTING -> true.also { if (!Ds2Battle.onGrandShip(player.coords)) lost(player) }
                        READY -> player in fighters && galvekOut()
                        FINISHING -> player.hitpoints <= 0 || (byGrave(player) && !launcher.launch(player) { ending() })
                        else -> false
                    }
            if (!keep) watching.remove(player)
            keep
        }
    }

    /**
     * A login at 185-199 onto the deck (the battle's checkpoint) while Galvek is out, the dream's too: at Torfinn's dock
     * instead, the battle's fight not started; true if so.
     */
    public fun battleRefused(player: Player, moment: QuestLeaveHooks.Moment, registry: PlayerRegistry): Boolean {
        if (player.questState(DRAGON_SLAYER_II) !in Ds2Voyage.GRAND_SHIP until READY) return false
        if (!Ds2Battle.onGrandShip(player.coords) || !galvekOut()) return false
        Ds2Battle.moveOnLeave(player, Ds2Ungael.RELLEKKA, moment, registry)
        return true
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

        /** Quest Helper: 200 the fight's start (Sir Tiffy), 201 in it (galvek.toml's `refuse.part_of`). */
        public const val READY: Int = 200
        public const val FIGHTING: Int = 201
        /** Galvek dead ([DragonSlayerII.FINISHING]), until Alec. */
        public const val FINISHING: Int = DragonSlayerII.FINISHING

        /** A quester the deck is kept for: from the fight's start to the quest's end. */
        public val QUESTERS: IntRange = READY until DragonSlayerII.COMPLETE
        /** Anyone on the deck who keeps another's fight off it: the battle's last fights (185-199) and the questers. */
        public val ON_DECK: IntRange = Ds2Voyage.GRAND_SHIP until DragonSlayerII.COMPLETE

        public const val ENDING: String = "End of the Battle"
        private const val FREMENNIK_NAME = "[Fremennik name]"

        /** Bob's grave (ds2_grave, 2930,3556, east of Unferth's house): two tiles west of it. Authored. */
        public val GRAVESIDE: CoordGrid = CoordGrid(2928, 3556, 0)
        /**
         * Ticks Galvek stays gone before his fight counts as over ([endWithFight]): past his spawn after Sir Tiffy's start
         * and his death's credit (authored).
         */
        private const val OUT_WAIT = 10

        /** Round [GRAVESIDE]: a death here at 205 is the kill's (authored). */
        private const val GRAVE_RADIUS = 8

        /** Authored (not Wiki): the deck is someone else's for now. */
        public const val BUSY: String = "Someone else has the grand ship's deck right now. Try again in a moment."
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
