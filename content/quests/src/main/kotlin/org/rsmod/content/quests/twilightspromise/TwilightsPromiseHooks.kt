package org.rsmod.content.quests.twilightspromise

// HOOK-owned locs: vmq2_temple_stairs_top, vmq2_temple_stairs_bottom, vmq2_temple_gate, vmq2_cothon_crate
// HOOK-owned npcs: vmq2_citizen, quetzal_fortis, quetzal_teomat, vmq2_quetzal_keeper_varrock, vmq2_quetzal_varrock

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.childrenofthesun.ChildrenOfTheSun.Companion.CHILDREN_OF_THE_SUN
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.Followers
import org.rsmod.content.quests.framework.blocks.HandIns
import org.rsmod.content.quests.framework.blocks.LockedPassages.door
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.questTalk
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.CULTISTS
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.CULTISTS_DONE
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.CULTIST_COUNT
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.FEED_RENU
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.FIRST_TRIP_ASKED
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.FIRST_TRIP_DONE
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.FIRST_TRIP_OFFERED
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.FLY
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.FORTIS_LANDING
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.HQ
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.KNIGHTS
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.KNIGHTS_1
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.KNIGHTS_2
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.KNIGHTS_3
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.KNIGHTS_DONE
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.LETTER
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.LETTER_READ
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.METZLI_LIBRARY
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.RENU_FEED
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.RENU_GREEN
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.SPAR_TILE
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TASK_DONE
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TEOMAT
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TEOMAT_LANDING
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TO_CRYPT
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.TWILIGHTS_PROMISE
import org.rsmod.content.quests.twilightspromise.TwilightsPromise.Companion.WEAPONS_CRATE
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Twilight's Promise's Kotlin parts (spec: content/quests/specs/twilights_promise.toml). The anchor wires them in:
 * ```
 * with(tp) { bindScenes() }
 * with(spec) { bind(TWILIGHTS_PROMISE, SPEC, TwilightsPromise::class.java, tp.hooks()) }
 * with(tp) { bindLast() }
 * ```
 * Each is here because the schema can't say it:
 * - the multinpc bases' ops (op events key on the spawned base, whose child carries the op);
 * - the Varrock Regulus Cento: his own Transcript page, and Children of the Sun's reward opens him at login;
 * - the citizen's Pickpocket and Renu's Talk-to / Travel: ops on a multinpc base;
 * - the cothon's single crates: the right one is known by its tile;
 * - the letter's Read: a held op;
 * - the temple's stairs (two of each, by tile) and its gate (a locked door);
 * - `hook:spar`: Mezan's spar, a quest boss (content/bosses/specs/mezan.toml);
 * - `hook:*_done`: the knights' tasks counted into vmq2;
 * - `hook:cultists_start`, `hook:cultists_resume`: eight cultists one after another;
 * - `hook:letter_found`, `hook:any_follower`.
 */
@Singleton
class TwilightsPromiseHooks
@Inject
constructor(
    private val locTypes: LocTypeList,
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val spawns: TempSpawns,
    private val followers: Followers,
    private val mezanFight: QuestBossFight,
) {
    private val dialogue by lazy { QuestDialogue.load(TwilightsPromise::class.java, "twilights_promise") }
    private val regulusTalk by lazy { QuestDialogue.load(TwilightsPromise::class.java, "twilights_promise_regulus") }

    fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            action("spar") { startSpar() }
            action("bazaar_done") { taskDone(TpVarBits.bazaar_knights) }
            action("cothon_done") { taskDone(TpVarBits.cothon_knight) }
            action("pub_done") { taskDone(TpVarBits.pub_knights) }
            action("colosseum_done") { taskDone(TpVarBits.colosseum_knight) }
            action("cultists_start") { cultistsStart(player) }
            action("cultists_resume") { cultistsResume(player) }
            action("letter_found") { if (state == HQ) setState(LETTER) }
            predicate("any_follower") { followers.has(it) }
        }

    fun ScriptContext.bindScenes() {
        mezanFight.start(this, "mezan")
        // Children of the Sun's reward: the Varrock Regulus Cento shows once it is complete.
        onPlayerLogin { firstTravelOpens(player) }
        with(QuestTalk) {
            for ((base, vis) in TpNpcs.forwarded) forwardBase(npcTypes, base, vis)
            register(npcTypes, TpNpcs.regulus_varrock_1op, TWILIGHTS_PROMISE, wants = { true }) { regulusVarrock(it) }
            register(npcTypes, TpNpcs.regulus_varrock_2op, TWILIGHTS_PROMISE, wants = { true }) { regulusVarrock(it) }
            forwardBase(npcTypes, TpNpcs.regulus_varrock, TpNpcs.regulus_varrock_1op)
        }
        // The Varrock Regulus' Travel (after the first trip) and Primio's.
        onOpNpc3(TpNpcs.regulus_varrock) { if (bit(TpVarBits.first_travel) >= FIRST_TRIP_DONE) telejump(FORTIS_LANDING) }
        onOpNpc1(TpNpcs.primio_varrock) { if (bit(TpVarBits.first_travel) >= FIRST_TRIP_DONE) telejump(FORTIS_LANDING) }
        onOpNpc3(TpNpcs.citizen) { pickpocketCitizen() }
        onOpNpc1(TpNpcs.renu_fortis) { renu(fromTeomat = false) }
        onOpNpc3(TpNpcs.renu_fortis) { renu(fromTeomat = false) }
        onOpNpc1(TpNpcs.renu_teomat) { renu(fromTeomat = true) }
        onOpNpc3(TpNpcs.renu_teomat) { renu(fromTeomat = true) }
        // The cache map: tops at (1692, 3088) and (1692, 3084), bottoms at (1691, 9492) and (1691, 9480).
        onLocOpLabel(locTypes, TpLocs.temple_stairs_top, "Climb-down") {
            telejump(if (it.coords.z >= TEMPLE_NORTH_STAIRS_Z) CoordGrid(1694, 9492, 0) else CoordGrid(1694, 9480, 0))
        }
        onLocOpLabel(locTypes, TpLocs.temple_stairs_bottom, "Climb-up") {
            telejump(if (it.coords.z >= CRYPT_NORTH_STAIRS_Z) CoordGrid(1693, 3088, 0) else CoordGrid(1694, 3084, 0))
        }
        onLocOpLabel(locTypes, TpLocs.cothon_crate, "Search") { searchCrate(it.coords) }
        onHeldOpLabel(objTypes, TpObjs.letter, "Read") { readLetter() }
        door(
            locTypes,
            TpLocs.temple_gate,
            TWILIGHTS_PROMISE,
            key = null,
            unlocked = { state >= TO_CRYPT },
            onLocked = { runQuestSection(null, dialogue, "Attempting to open the gate in the temple basement before talking to Metzli") },
        )
    }

    /** After the spec's bind: the amulet used on either bazaar knight's base runs their talk (an op keys on the base). */
    fun ScriptContext.bindLast() {
        with(HandIns) {
            useOnTalk(TpNpcs.knight_1_bazaar, listOf(TpObjs.amulet)) { questTalk(it, TpNpcs.knight_1_vis) }
            useOnTalk(TpNpcs.knight_2_bazaar, listOf(TpObjs.amulet)) { questTalk(it, TpNpcs.knight_2_vis) }
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(TWILIGHTS_PROMISE)

    private fun ProtectedAccess.setState(value: Int) = player.setQuestState(TWILIGHTS_PROMISE, value)

    private fun ProtectedAccess.bit(varbit: VarBitType): Int = vars[varbit]

    private fun ProtectedAccess.setBit(varbit: VarBitType, value: Int) = VarPlayerIntMapSetter.set(player, varbit, value)

    private val speakers: Map<String, NpcType> by lazy { mapOf("Regulus Cento" to TpNpcs.regulus_fortis) }

    private suspend fun ProtectedAccess.section(title: String) = runQuestSection(null, dialogue, title, SimpleQuestHooks(), speakers)

    private fun firstTravelOpens(player: Player) {
        if (player.vars[TpVarBits.first_travel] == 0 && player.isQuestComplete(CHILDREN_OF_THE_SUN)) {
            VarPlayerIntMapSetter.set(player, TpVarBits.first_travel, FIRST_TRIP_OFFERED)
        }
    }

    /* The Varrock Regulus Cento (Transcript:Regulus Cento, "Talking in Varrock") */

    private suspend fun ProtectedAccess.regulusVarrock(npc: Npc) {
        firstTravelOpens(player)
        val first = bit(TpVarBits.first_travel)
        if (first >= FIRST_TRIP_DONE) {
            val hooks = SimpleQuestHooks(options = mapOf("Yes please." to { telejump(FORTIS_LANDING) }))
            runQuestSection(npc, regulusTalk, "Talking after taking the first trip", hooks)
            return
        }
        val fly =
            SimpleQuestHooks(
                actions =
                    mapOf(
                        "fly" to {
                            setBit(TpVarBits.first_travel, FIRST_TRIP_DONE)
                            setBit(TpVarBits.varlamore_visited, 1)
                            telejump(FORTIS_LANDING)
                        }
                    )
            )
        val title = if (first == FIRST_TRIP_ASKED) "Talking again before taking the first trip" else "Talking to take the first trip"
        if (first < FIRST_TRIP_ASKED) setBit(TpVarBits.first_travel, FIRST_TRIP_ASKED)
        runQuestSection(npc, regulusTalk, title, fly, mapOf("Regulus Cento" to TpNpcs.regulus_varrock_1op))
    }

    /* The knights: one step of vmq2 per task done */

    private fun ProtectedAccess.taskDone(varbit: VarBitType) {
        if (bit(varbit) == TASK_DONE) return
        setBit(varbit, TASK_DONE)
        val done = TASKS.count { bit(it) == TASK_DONE }
        if (state !in KNIGHTS until KNIGHTS_DONE) return
        when (done) {
            1 -> setState(KNIGHTS_1)
            2 -> setState(KNIGHTS_2)
            3 -> setState(KNIGHTS_3)
            else -> setState(KNIGHTS_DONE)
        }
    }

    private suspend fun ProtectedAccess.pickpocketCitizen() {
        val bazaar = bit(TpVarBits.bazaar_knights)
        if (bazaar !in 1..2 || carries(TpObjs.amulet)) {
            mes("You can't find anything worth stealing.") // Authored (not Wiki).
            return
        }
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        invAdd(inv, TpObjs.amulet, 1)
        setBit(TpVarBits.bazaar_knights, 2)
        section("Pickpocketing the citizen")
    }

    private suspend fun ProtectedAccess.searchCrate(at: CoordGrid) {
        val nel = bit(TpVarBits.cothon_knight)
        when {
            nel >= 2 -> section("Searching any crate after Nel's work is done")
            nel == 0 -> section("Searching the correct crate before talking to Nel")
            at == WEAPONS_CRATE -> {
                setBit(TpVarBits.cothon_knight, 2)
                section("Searching the correct crate")
            }
            else -> section("Searching an incorrect crate")
        }
    }

    /* Mezan's spar: his prayer is the spec's prayer_switch (QuestBossFight) */

    private fun ProtectedAccess.startSpar() {
        if (bit(TpVarBits.colosseum_knight) != 1) return
        spawns.spawn(
            player,
            MEZAN_KEY,
            TpNpcs.mezan_combat,
            SPAR_TILE,
            SPAR_LIFETIME,
            attack = true,
            onKilled = { killer -> if (killer.vars[TpVarBits.colosseum_knight] == 1) VarPlayerIntMapSetter.set(killer, TpVarBits.colosseum_knight, 2) },
        )
    }

    /* The letter */

    private suspend fun ProtectedAccess.readLetter() {
        // Wiki: the incriminating letter's text is its own page; the quest step is that it was read.
        mesbox(LETTER_TEXT)
        setBit(TpVarBits.message_read, 1)
        if (state == LETTER) setState(LETTER_READ)
    }

    /* Renu */

    private suspend fun ProtectedAccess.renu(fromTeomat: Boolean) {
        if (!fromTeomat && bit(TpVarBits.quetzal_fortis) == RENU_FEED) {
            // Transcript: "Feeding Renu" doesn't need the feed itself.
            if (carries(TpObjs.feed)) invDel(inv, TpObjs.feed, invTotal(inv, TpObjs.feed))
            setBit(TpVarBits.quetzal_fortis, RENU_GREEN)
            if (state == FEED_RENU) setState(FLY)
            section("Feeding Renu")
            return
        }
        if (bit(TpVarBits.quetzal_fortis) < RENU_GREEN) return
        if (fromTeomat) {
            telejump(FORTIS_LANDING)
            return
        }
        if (bit(TpVarBits.quetzal_teomat) == 0) setBit(TpVarBits.quetzal_teomat, 1)
        if (bit(TpVarBits.itzla_teomat_vis) == 0) setBit(TpVarBits.itzla_teomat_vis, 1)
        telejump(TEOMAT_LANDING)
        if (state == FLY) setState(TEOMAT)
    }

    /* The cultists at the Teomat */

    // transient: kills in the current fight; a logout ends the fight, and the next talk starts it again.
    private val cultistKills = java.util.concurrent.ConcurrentHashMap<Long, Int>()

    private fun ProtectedAccess.cultistsStart(player: Player) {
        if (player.questState(TWILIGHTS_PROMISE) == METZLI_LIBRARY) player.setQuestState(TWILIGHTS_PROMISE, CULTISTS)
        cultistKills[player.userId] = 0
        nextCultist(player)
    }

    private fun ProtectedAccess.cultistsResume(player: Player) {
        if (player.questState(TWILIGHTS_PROMISE) != CULTISTS) return
        mes(CULTISTS_ATTACK) // Authored (not Wiki): the battle has no Transcript line.
        if (spawns.active(player, CULTIST_KEY) == null) nextCultist(player)
    }

    private fun nextCultist(player: Player) {
        val done = cultistKills[player.userId] ?: 0
        val type = TpNpcs.cultists[done % TpNpcs.cultists.size]
        val at = player.coords.translate(1, 1, 0)
        spawns.spawn(player, CULTIST_KEY, type, at, CULTIST_LIFETIME, attack = true, onKilled = { owner -> cultistKilled(owner) })
    }

    private fun cultistKilled(player: Player) {
        if (player.questState(TWILIGHTS_PROMISE) != CULTISTS) return
        val done = (cultistKills[player.userId] ?: 0) + 1
        cultistKills[player.userId] = done
        if (done >= CULTIST_COUNT) {
            cultistKills.remove(player.userId)
            player.setQuestState(TWILIGHTS_PROMISE, CULTISTS_DONE)
            return
        }
        spawns.despawn(player, CULTIST_KEY)
        nextCultist(player)
    }

    private companion object {
        const val CULTISTS_ATTACK = "The cultists are attacking the Teomat!"
        const val MEZAN_KEY = "tp_mezan"
        const val CULTIST_KEY = "tp_cultist"
        const val SPAR_LIFETIME = 1_000
        const val CULTIST_LIFETIME = 1_000

        /** The northern of the temple's two stairs (z 3088 / 9492), the other at z 3084 / 9480. */
        const val TEMPLE_NORTH_STAIRS_Z = 3086
        const val CRYPT_NORTH_STAIRS_Z = 9486

        val TASKS by lazy { listOf(TpVarBits.bazaar_knights, TpVarBits.cothon_knight, TpVarBits.pub_knights, TpVarBits.colosseum_knight) }

        /** Authored: the Wiki's letter page isn't in our sources; the quest only needs it read. */
        const val LETTER_TEXT =
            "Velam,<br>The Teokan of Ralos must not return from the mainland. Arrange it. Twilight's Promise must be " +
                "kept, and the Final Dawn will follow."
    }
}
