package org.rsmod.content.quests.holygrail

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.blocks.ownerKey
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.merlinscrystal.MerlinsCrystal.Companion.MERLINS_CRYSTAL
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.hit.Hit
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Holy Grail (OSRS Wiki). Cache quest varp `grail`, end state 10 (needs Merlin's Crystal); the
 * values are Quest Helper's (2, 3, 4, 8, 9):
 * - 2 King Arthur sent you to Merlin; 3 Merlin (workshop) points to Entrana and Galahad; 4 the
 *   High Priest of Entrana tells of the Fisher King; Galahad (west of McGrubor's Wood) gives his
 *   holy table napkin; the magic whistles lie on the table in Draynor Manor's top floor.
 * - A magic whistle blown between the Brimhaven pillars takes you to the withered Fisher Realm
 *   (back again from inside). The Black Knight Titan (spawned for you) only dies to a last blow with
 *   Excalibur (any other heals him); the Grail bell, rung by the castle's broken bricks, lets you in; 8 the Fisher King
 *   (both talks: the Grail, then his health) asks for his son. The cache has no state for the kill
 *   (Quest Helper keys 4 and 7 to one step and tells them apart by zone), and the Wiki has you fight
 *   him again if you leave before the Fisher King's talks. So the kill is kept for one visit in the
 *   server varp hg_progress (saved: a relog inside keeps it), cleared on leaving the realm and on each
 *   whistle in (rsmod-backlog#1081, Ryan 12-18).
 * - King Arthur's magic gold feather points to the sacks in Goblin Village; 9 Sir Percival takes
 *   a whistle home, and the realm is restored (whistles now go to its restored twin, 128 tiles
 *   west); the Holy grail (a ground item in the eastern tower) goes back to King Arthur: 10
 *   complete, 11,000 Prayer and 15,300 Defence xp, 2 QP.
 *
 * Simplified: the castle's inside is reached by a telejump, the Titan isn't instanced.
 */
class HolyGrail
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val aiInteractions: AiPlayerInteractions,
    private val launcher: ProtectedAccessLauncher,
    private val playerList: PlayerList,
    private val fight: QuestBossFight,
    private val spawns: TempSpawns,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(HolyGrail::class.java, "holy_grail") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Grail Maiden" to HgNpcs.maiden,
            "Black Knight Titan" to HgNpcs.titan,
            "Sir Percival" to HgNpcs.percival,
            "King Percival" to HgNpcs.king_percival,
        )
    }

    /** Beaten the Titan on this visit to the Fisher Realm (hg_progress, saved; a relog is still the same visit). */
    private val Player.titanBeatenThisVisit: Boolean
        get() = vars[HgVarps.progress] == TITAN_BEATEN

    private fun Player.setTitanBeaten(beaten: Boolean) =
        VarPlayerIntMapSetter.set(this, HgVarps.progress, if (beaten) TITAN_BEATEN else 0)

    /** The Fisher King's two talks heard on this visit, by account: [ASKED_GRAIL] and [ASKED_HEALTH] bits. */
    // transient: the Wiki quick guide ("talk to him about both options or you will have to kill the Black Knight
    // Titan again if you leave") ties them to the visit; cleared with [titanBeatenThisVisit]. Kept by account, so
    // a relog keeps them; a server restart forgets them (the saved Titan state stays), so the two talks are heard
    // again, with no fight.
    private val kingTalks = HashMap<Long, Int>()

    override fun ScriptContext.startup() {
        JournalStages.register(HOLY_GRAIL) { journalStep(it) }
        // ::questcomplete only: a magic whistle reaches the Fisher Realm after the quest.
        QuestRewards.keepItems(HOLY_GRAIL, QuestRewards.KeptItem(HgObjs.whistle))
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(HOLY_GRAIL) {
            statAdvance(stats.prayer, 11000.0 * xpMods.get(player, stats.prayer))
            statAdvance(stats.defence, 15300.0 * xpMods.get(player, stats.defence))
        }
        with(QuestTalk) {
            register(npcTypes, HgNpcs.arthur, HOLY_GRAIL, wants = { wantsArthur() }) { talkArthur(it) }
            // Using a hand-in item on the npc runs the same conversation (OSRS takes it either way).
            onOpNpcU(HgNpcs.arthur, HgObjs.grail) { questTalk(it.npc, HgNpcs.arthur) }
            register(npcTypes, HgNpcs.merlin, HOLY_GRAIL, wants = { state == STARTED }) {
                runQuestSection(it, dialogue, "Talking to Merlin")
                setState(MERLIN)
            }
            register(npcTypes, HgNpcs.priest, HOLY_GRAIL, wants = { state == MERLIN }) {
                runQuestSection(it, dialogue, "Talking to the High Priest of Entrana")
                setState(PRIEST)
            }
            register(npcTypes, HgNpcs.galahad, HOLY_GRAIL, wants = { state >= STARTED && state < COMPLETE }) {
                talkGalahad(it)
            }
            for ((title, knight) in HgNpcs.knights) {
                register(npcTypes, knight, HOLY_GRAIL, wants = { state in STARTED until KING }) {
                    runQuestSection(it, dialogue, title)
                }
            }
            // The Fisher Realm's unhappy peasant (Wiki transcript "Peasant").
            default(npcTypes, HgNpcs.peasant) { runQuestSection(it, dialogue, "Peasant") }
            register(npcTypes, HgNpcs.fisherman, HOLY_GRAIL, wants = { state >= PRIEST }) {
                runQuestSection(it, dialogue, "Talking to the Fisherman")
            }
            register(npcTypes, HgNpcs.fisher_king, HOLY_GRAIL, wants = { fisherKingReady() }) {
                talkFisherKing(it)
            }
            register(npcTypes, HgNpcs.titan, HOLY_GRAIL, wants = { true }) { talkTitan(it) }
            register(npcTypes, HgNpcs.king_percival, HOLY_GRAIL, wants = { state >= PERCIVAL }) {
                runQuestSection(it, dialogue, "Talking to Sir Percival at the Fisher Realm", speakers = speakers)
            }
        }
        onHeldOpLabel(objTypes, HgObjs.whistle, "Blow") { blowWhistle() }
        onHeldOpLabel(objTypes, HgObjs.bell, "Ring") { ringBell() }
        onHeldOpLabel(objTypes, HgObjs.feather, "Blow-on") { blowFeather() }
        onLocOpLabel(locTypes, HgLocs.sacks, "Prod") {
            runQuestSection(null, dialogue, "Talking to Sir Percival", sackHooks(open = false), speakers = mapOf("Sir Percival" to HgNpcs.percival))
        }
        onLocOpLabel(locTypes, HgLocs.sacks, "Open") { openSacks() }
        fight.start(this, TITAN, lastBlow = { _, hit -> excaliburOnly(hit) })
        // A logout takes him away: back in the withered realm he guards the bridge again, unless he was beaten.
        onPlayerLogin {
            val at = player.coords
            if (at.z in REALM_Z && at.x in DEAD_X && player.questState(HOLY_GRAIL) == PRIEST) summonTitan(player)
        }
    }

    /**
     * Journal: each state shows the first step it reaches, moved on by the whistle / Grail carried
     * and the spots the code already knows (the Brimhaven pillars, the Fisher Realm, Percival's
     * sacks). The fisherman and the walks with no spot stay on the step before. `null`: the pins.
     */
    private fun journalStep(player: Player): Int? {
        val c = player.coords
        val inRealm = c.z in REALM_Z && (c.x in DEAD_X || c.x in RESTORED_X)
        return when (player.questState(HOLY_GRAIL)) {
            STARTED -> 2
            MERLIN -> 3
            PRIEST ->
                when {
                    HgObjs.whistle !in player.inv && HgObjs.napkin !in player.inv -> 5
                    HgObjs.whistle !in player.inv -> 7
                    inRealm && player.titanBeatenThisVisit -> 13
                    inRealm -> 12
                    c.chebyshevDistance(PILLARS) <= PILLAR_RANGE -> 10
                    else -> 8
                }
            KING ->
                when {
                    HgObjs.feather !in player.inv -> 16
                    c.chebyshevDistance(SACKS) <= FEATHER_CLOSE -> 18
                    else -> 17
                }
            PERCIVAL ->
                when {
                    HgObjs.grail in player.inv -> 22
                    inRealm -> 21
                    else -> 20
                }
            else -> null
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(HOLY_GRAIL)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(HOLY_GRAIL, value)
    }

    /* King Arthur, Merlin and Galahad */

    private fun ProtectedAccess.wantsArthur(): Boolean =
        player.isQuestComplete(MERLINS_CRYSTAL) && state < COMPLETE

    private suspend fun ProtectedAccess.talkArthur(npc: Npc) {
        when {
            state == 0 -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player's combat level is less than 50:" to { false },
                                "If the player's combat level is more than 50:" to { true },
                            ),
                        options = mapOf("Yes." to { if (state == 0) setState(STARTED) }),
                    )
                runQuestSection(npc, dialogue, "Starting off", hooks)
            }
            state == KING && !carries(HgObjs.feather) -> {
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player does not have enough inventory space:" to {
                                    inv.freeSpace() < 1
                                },
                                "If the player has one free inventory space:" to { inv.freeSpace() >= 1 },
                            ),
                        boxes =
                            mapOf(
                                "King Arthur gives you a feather." to {
                                    invAddOrDrop(objRepo, HgObjs.feather)
                                    false
                                }
                            ),
                    )
                runQuestSection(npc, dialogue, "Talking to King Arthur", hooks)
            }
            state == PERCIVAL && carries(HgObjs.grail) -> {
                runQuestSection(npc, dialogue, "Talking to King Arthur (2)")
                invDel(inv, HgObjs.grail)
                completeQuest(HOLY_GRAIL) // Rewards come from the reward hook.
            }
            state == STARTED -> runQuestSection(npc, dialogue, "Subsequent dialogue with King Arthur")
            else -> runQuestSection(npc, dialogue, "Updating King Arthur")
        }
    }

    private suspend fun ProtectedAccess.talkGalahad(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf("If the player talked to the High Priest of Entrana first:" to { state >= PRIEST }),
                boxes =
                    mapOf(
                        "Galahad reluctantly passes you a small cloth." to {
                            if (!carries(HgObjs.napkin)) invAddOrDrop(objRepo, HgObjs.napkin)
                            false
                        }
                    ),
            )
        runQuestSection(npc, dialogue, "Talking to Sir Galahad", hooks)
    }

    /* The magic whistle and the Fisher Realm */

    private fun ProtectedAccess.inRealm(): Boolean {
        val c = player.coords
        return c.z in REALM_Z && (c.x in DEAD_X || c.x in RESTORED_X)
    }

    private suspend fun ProtectedAccess.blowWhistle() {
        when {
            inRealm() -> {
                // Leaving before the Fisher King's talks: the Titan guards the bridge again next time (Wiki).
                if (state == PRIEST) player.setTitanBeaten(false)
                telejump(BRIMHAVEN)
            }
            player.coords.chebyshevDistance(PILLARS) <= PILLAR_RANGE && state >= PRIEST -> {
                if (state >= PERCIVAL) {
                    telejumpNear(RESTORED_ARRIVAL)
                } else {
                    telejump(DEAD_ARRIVAL)
                    // A new visit: the Titan guards the bridge again until the Fisher King's talks.
                    if (state == PRIEST) {
                        player.setTitanBeaten(false)
                        kingTalks.remove(player.ownerKey)
                    }
                    summonTitan(player)
                }
            }
            else ->
                runQuestSection(
                    null,
                    dialogue,
                    "Blowing on the Magic whistle",
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player blows the whistle anywhere besides between the four pillars at Brimhaven:" to
                                    { true }
                            )
                    ),
                )
        }
    }

    private fun summonTitan(player: Player) {
        if (player.questState(HOLY_GRAIL) > PRIEST || player.titanBeatenThisVisit) return
        spawns.spawn(player, TITAN, HgNpcs.titan, TITAN_SPOT, TITAN_TICKS, onKilled = ::titanDown)
    }

    /** Past the Titan: beaten on this visit, or the Fisher King already talked to (8+). */
    private fun ProtectedAccess.titanBeaten(): Boolean =
        state > PRIEST || player.titanBeatenThisVisit

    private fun ProtectedAccess.fisherKingReady(): Boolean =
        state in KING until COMPLETE || (state == PRIEST && player.titanBeatenThisVisit)

    private suspend fun ProtectedAccess.talkTitan(npc: Npc) {
        if (titanBeaten()) {
            runQuestSection(npc, dialogue, "Attempting to talk to the Black Knight Titan again after his defeat")
            return
        }
        var fight = false
        val hooks =
            SimpleQuestHooks(
                options = mapOf("Okay, have at ye oh evil knight!" to { fight = true }),
                defaultCondition = { false },
            )
        runQuestSection(npc, dialogue, "Encountering the Black Knight Titan", hooks, speakers)
        if (fight) npc.opPlayer2(player, aiInteractions)
    }

    /**
     * Any weapon hurts the Titan; a last blow without Excalibur in hand brings him back to full health. Wiki: what counts is
     * the weapon held as it lands, so a spell or an arrow works too when Excalibur is wielded before it hits him.
     */
    private fun excaliburOnly(hit: Hit): Boolean {
        val player = if (hit.isFromPlayer) hit.resolvePlayerSource(playerList) else null
        if (player != null && HgObjs.excalibur in player.worn) return true
        if (player != null && !launcher.launch(player) { mesbox(CANNOT_DEFEAT) }) player.mes(CANNOT_DEFEAT)
        return false
    }

    private fun titanDown(player: Player) {
        player.mes("Well done! You have defeated the Black Knight Titan!")
        if (player.questState(HOLY_GRAIL) == PRIEST) player.setTitanBeaten(true)
    }

    private suspend fun ProtectedAccess.ringBell() {
        val near = player.coords.chebyshevDistance(BRICKS) <= BELL_RANGE
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player rings the Grail bell but is not by the dismantled bricks:" to { !near },
                        "If the player rings the Grail bell and is at least four tiles by the dismantled bricks:" to
                            { near },
                    )
            )
        runQuestSection(null, dialogue, "Ringing the Grail bell", hooks, speakers)
        if (near) telejump(CASTLE_INSIDE)
    }

    private suspend fun ProtectedAccess.talkFisherKing(npc: Npc) {
        // Both talks (Wiki quick guide: "talk to him about both options"), in either order and across talks on this
        // visit: the Grail and his health (he asks for his son): 4 -> 8 (rsmod-backlog#1084).
        fun heard(bit: Int) {
            if (state != PRIEST) return
            val talks = kingTalks.merge(player.ownerKey, bit, Int::or) ?: bit
            if (talks == ASKED_GRAIL or ASKED_HEALTH) {
                player.setTitanBeaten(false)
                kingTalks.remove(player.ownerKey)
                setState(KING)
            }
        }
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "I seek the Holy Grail." to { heard(ASKED_GRAIL) },
                        "You don't look too well." to { heard(ASKED_HEALTH) },
                    )
            )
        runQuestSection(npc, dialogue, "Talking to The Fisher King", hooks)
    }

    /* The feather and Sir Percival */

    private fun ProtectedAccess.blowFeather() {
        val here = player.coords
        val dx = SACKS.x - here.x
        val dz = SACKS.z - here.z
        if (here.z > UNDERGROUND_Z) {
            mes("The feather doesn't seem to work down here.")
            return
        }
        if (here.chebyshevDistance(SACKS) <= FEATHER_CLOSE) {
            mes("The feather points right here!")
            return
        }
        val ns = if (dz > FEATHER_SLACK) "north" else if (dz < -FEATHER_SLACK) "south" else ""
        val ew = if (dx > FEATHER_SLACK) "east" else if (dx < -FEATHER_SLACK) "west" else ""
        mes("The feather points to the $ns$ew.")
    }

    private fun sackHooks(open: Boolean, hasWhistle: Boolean = false): SimpleQuestHooks =
        SimpleQuestHooks(
            conditions =
                mapOf(
                    "If the player prods at the sacks:" to { !open },
                    "If the player attempts to open the sack:" to { open },
                    "If the player does not have the whistle:" to { !hasWhistle },
                    "If the player has the magic whistle:" to { hasWhistle },
                )
        )

    private suspend fun ProtectedAccess.openSacks() {
        if (state != KING || !carries(HgObjs.feather)) {
            // Authored line (not Wiki): the sacks before Arthur's feather.
            mes("You open the sacks but find only old rags.")
            return
        }
        val hasWhistle = carries(HgObjs.whistle)
        runQuestSection(null, dialogue, "Talking to Sir Percival", sackHooks(open = true, hasWhistle), speakers)
        if (hasWhistle && carries(HgObjs.whistle)) {
            invDel(inv, HgObjs.whistle)
            setState(PERCIVAL)
        }
    }

    companion object {
        /* Real OSRS values (RuneLite Quest Helper). Galahad's napkin (4) and Arthur's feather (8)
         * are items within a stage, not stages; 1, 5, 6 and 7 are never written (7 shares QH's
         * Fisher King step with 4, and nothing in the cache or the Wiki says what sets it). */
        const val STARTED = 2
        const val MERLIN = 3
        /** The High Priest: Galahad, the whistles, the Titan and the Fisher King. */
        const val PRIEST = 4
        const val KING = 8
        const val PERCIVAL = 9
        const val COMPLETE = 10

        /** The Titan's spec, and his key among the player's spawns. */
        private const val TITAN = "black_knight_titan"
        private const val TITAN_TICKS = 1000
        /** hg_progress while the Titan is beaten on this visit. */
        private const val TITAN_BEATEN = 1

        /** [kingTalks] bits: the Fisher King asked about the Grail, and told he doesn't look well. */
        private const val ASKED_GRAIL = 1
        private const val ASKED_HEALTH = 2

        private const val CANNOT_DEFEAT = "Puny mortal... You cannot defeat me..."
        private const val PILLAR_RANGE = 4
        private const val BELL_RANGE = 4
        private const val FEATHER_CLOSE = 5
        private const val FEATHER_SLACK = 2
        private const val UNDERGROUND_Z = 6400

        private val PILLARS = CoordGrid(2740, 3232, 0)
        private val BRIMHAVEN = CoordGrid(2741, 3234, 0)
        private val REALM_Z = 4672..4735
        private val DEAD_X = 2752..2815
        private val RESTORED_X = 2624..2687

        /** By the fairy ring (2778,4730) in the withered realm and its restored twin. */
        private val DEAD_ARRIVAL = CoordGrid(2778, 4727, 0)
        private val RESTORED_ARRIVAL = CoordGrid(2650, 4727, 0)
        private val TITAN_SPOT = CoordGrid(2778, 4722, 0)
        /** The Grail bell lies in front of the castle's broken bricks (Wiki 2762,4694). */
        private val BRICKS = CoordGrid(2762, 4693, 0)
        private val CASTLE_INSIDE = CoordGrid(2764, 4688, 0)
        /** Sir Percival's sacks in Goblin Village's east house. */
        private val SACKS = CoordGrid(2962, 3506, 0)

        val HOLY_GRAIL =
            QuestDef(
                name = "Holy Grail",
                varp = { HgVarps.quest },
                complete = COMPLETE,
                questPoints = 2,
                rewards = listOf("11,000 Prayer XP", "15,300 Defence XP"),
                scrollObj = { HgObjs.grail },
                listRow = "quest_holygrail",
            )
    }
}

// Every cache ref Holy Grail uses (re-check after cache updates).

/** By the OSRS Wiki the Titan never moves. */
internal object TitanNpcEditor : NpcEditor() {
    init {
        edit(HgNpcs.titan) {
            wanderRange = 0
            moveRestrict = nomove
        }
    }
}

internal object HgNpcs : NpcReferences() {
    val arthur = find("king_arthur")
    val merlin = find("merlin2")
    val priest = find("high_priest_of_entrana")
    val galahad = find("brother_galahad")
    val fisherman = find("grail_fisherman")
    val peasant = find("unhappy_peasant")
    val fisher_king = find("fisher_king")
    val maiden = find("grail_maiden")
    val titan = find("black_knight_titan")
    val percival = find("sir_percival")
    val king_percival = find("king_percival")

    /** The Wiki's section titles (its spelling) and the knight. */
    val knights: List<Pair<String, NpcType>> =
        listOf(
            "Talking to Sir Palomedes" to find("sir_palomedes"),
            "Talking to Sir Lucan" to find("sir_lucan"),
            "Talking to Sir Gawain" to find("sir_gawain"),
            "Talking to Sir Kay" to find("sir_kay"),
            "Talking to Sir Tristam" to find("sir_tristram"),
            "Talking to Sir Pellas" to find("sir_pelleas"),
            "Talking to Sir Bedivere" to find("sir_bedivere"),
            "Talking to Sir Lancelot" to find("sir_lancelot"),
        )
}

internal object HgLocs : LocReferences() {
    val sacks = find("percy_sacks")
}

internal object HgObjs : ObjReferences() {
    val napkin = find("holy_table_napkin")
    val whistle = find("magic_whistle")
    val bell = find("grail_bell")
    val feather = find("magic_golden_feather")
    val grail = find("holy_grail")
    val excalibur = find("excalibur")
}

internal object HgVarps : VarpReferences() {
    val quest = find("grail")

    /** Server varp (65791): 1 while the Titan is beaten on this visit to the Fisher Realm (saved). */
    val progress = find("hg_progress")
}

internal object HgVarpBuilds : VarpBuilder() {
    init {
        build("hg_progress")
    }
}
