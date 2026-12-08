package org.rsmod.content.quests.deserttreasure

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.baseThievingLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLoc1
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.COMPLETE
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.DESERT_TREASURE
import org.rsmod.content.quests.deserttreasure.DesertTreasure.Companion.FIND_DIAMONDS
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.questState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Desert Treasure I, the Diamond of Shadow (OSRS Wiki "Desert Treasure I", "Damis";
 * `desert_treasure.dialogue` "Shadow diamond"). `fd_shadowwarrior_quest` follows Quest Helper:
 * 1 declined Rasolo, 2 agreed, 3 the ring of visibility, 4 Damis's first form down, 5 Damis dead.
 * - Rasolo (west of Baxtorian Falls) wants his gilded cross back from Laheeb's secure chest in the
 *   Bandit Camp: three locks picked with a lockpick (`fd_banditchest_disarmed`); a failed lock
 *   resets, and the pick may snap.
 * - With the ring, the Shadow Dungeon (Kandarin Hard's ladders and visibility) holds Damis
 *   (`fd_damis_normal`); beaten, he rises again stronger (`fd_damis_tougher`); killed -> the
 *   Diamond of Shadow.
 *
 * Simplified: the pick odds and the snap chance are authored (the Wiki gives none); Damis's
 * warning voice ("Approaching Damis") is not played (no area trigger yet).
 */
class DesertTreasureShadow
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objRepo: ObjRepository,
    private val npcRepo: NpcRepository,
    private val random: GameRandom,
    private val launcher: ProtectedAccessLauncher,
) : PluginScript() {
    private val dialogue: QuestDialogue by lazy { QuestDialogue.load(DesertTreasure::class.java, "desert_treasure") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf("Rasolo" to DtShadowNpcs.rasolo, "Hadley" to DtShadowNpcs.hadley, "Damis" to DtShadowNpcs.damis)
    }

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, DtShadowNpcs.rasolo, DESERT_TREASURE, wants = { wantsShadow() }) { talkRasolo(it) }
            register(npcTypes, DtShadowNpcs.hadley, DESERT_TREASURE, wants = { wantsShadow() && shadow < RING }) {
                talkHadley(it)
            }
        }
        onOpLoc1(DtShadowLocs.chest) { openChest() }
        onOpNpcU(DtShadowNpcs.rasolo, DtShadowObjs.cross) {
            if (shadow == AGREED) talkRasolo(it.npc) else mes("Nothing interesting happens.")
        }
        onEvent<NpcKilledEvent> {
            when (npc.type.id) {
                DtShadowNpcs.damis.id -> firstFormDown(hero, npc.coords)
                DtShadowNpcs.damis_tough.id -> damisKilled(hero, npc.coords)
            }
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(DESERT_TREASURE)

    private val ProtectedAccess.shadow: Int
        get() = player.vars[DtShadowVarBits.shadow]

    private fun ProtectedAccess.setShadow(value: Int) {
        VarPlayerIntMapSetter.set(player, DtShadowVarBits.shadow, value)
    }

    private fun ProtectedAccess.wantsShadow(): Boolean =
        state in FIND_DIAMONDS until COMPLETE && shadow < KILLED

    private fun ProtectedAccess.owns(obj: ObjType): Boolean = invTotal(inv, obj) + invTotal(bank, obj) > 0

    private suspend fun ProtectedAccess.play(npc: Npc?, section: String, hooks: QuestDialogueHooks = SimpleQuestHooks()) {
        val nodes = dialogue.section(section)
        val run: suspend org.rsmod.api.player.dialogue.Dialogue.() -> Unit = {
            QuestDialogueRunner(hooks, speakers).run(this, nodes)
        }
        if (npc != null) startDialogue(npc, conversation = run) else startDialogue(run)
    }

    /* Rasolo and Hadley */

    private suspend fun ProtectedAccess.talkRasolo(npc: Npc) {
        when {
            shadow == 0 -> askRasolo(npc, "Talking to Rasolo")
            shadow == DECLINED -> askRasolo(npc, "Talking to Rasolo after declining to help him")
            shadow == AGREED && carries(DtShadowObjs.cross) -> {
                play(npc, "Returning to Rasolo")
                if (invDel(inv, DtShadowObjs.cross, 1).success) {
                    invAddOrDrop(objRepo, DtShadowObjs.ring)
                    setShadow(RING)
                }
            }
            shadow == AGREED -> play(npc, "Talking to Rasolo after agreeing to help him")
            else -> {
                val lost = !owns(DtShadowObjs.ring)
                val hooks =
                    SimpleQuestHooks(conditions = mapOf("If the player lost the ring of visibility:" to { lost }))
                play(npc, "Talking to Rasolo again", hooks)
                if (lost) invAddOrDrop(objRepo, DtShadowObjs.ring)
            }
        }
    }

    private suspend fun ProtectedAccess.askRasolo(npc: Npc, section: String) {
        // The top menu's "Yes"/"No" are about his wares; the deal's come after the Diamonds
        // question (the declined section goes straight back to the deal).
        var asked = shadow == DECLINED
        var answer = 0
        val hooks =
            SimpleQuestHooks(
                options =
                    mapOf(
                        "Ask about the Diamonds of Azzanadra" to { asked = true },
                        "Yes" to { if (asked) answer = AGREED },
                        "No" to { if (asked) answer = DECLINED },
                    )
            )
        play(npc, section, hooks)
        if (answer != 0 && shadow < AGREED) setShadow(answer)
    }

    private fun ProtectedAccess.carries(obj: ObjType): Boolean = invTotal(inv, obj) > 0

    private suspend fun ProtectedAccess.talkHadley(npc: Npc) {
        val section = if (shadow >= AGREED) "Talking to Hadley after learning about Damis" else "Talking to Hadley"
        play(npc, dialogue.branch(section, "Ask about Desert Treasure Quest"))
    }

    private suspend fun ProtectedAccess.play(npc: Npc, nodes: List<QuestDialogue.Node>) {
        startDialogue(npc) { QuestDialogueRunner(SimpleQuestHooks(), speakers).run(this, nodes) }
    }

    /* Laheeb's secure chest */

    private suspend fun ProtectedAccess.openChest() {
        if (player.vars[DtShadowVarBits.chest_disarmed] == 1) {
            val lost = shadow == AGREED && !owns(DtShadowObjs.cross)
            startDialogue {
                if (lost) {
                    access.invAddOrDrop(objRepo, DtShadowObjs.cross)
                    mesbox("Inside the chest, hidden under some rags, you find a Gilded Cross.")
                } else {
                    mesbox("You find nothing of interest inside the chest.")
                }
            }
            return
        }
        startDialogue {
            val access = access
            mesbox("Your skill as a thief allows you to see some kind of elaborate booby trapped locking mechanism on this chest.")
            if (!choice2("Yes", true, "No", false, title = "Try to open the chest?")) return@startDialogue
            if (access.invTotal(access.inv, DtShadowObjs.lockpick) == 0) {
                mesbox("You will need a lockpick for this lock.")
                return@startDialogue
            }
            val odds = pickOdds(access.player.baseThievingLvl)
            mesbox("You attempt to pick the first lock...")
            if (!pick(access, odds)) return@startDialogue
            mesbox("...You successfully picked the first lock!")
            mesbox("You attempt to pick the second lock...")
            if (!pick(access, odds)) return@startDialogue
            mesbox("...You successfully picked the second lock!")
            mesbox("You attempt to pick the final lock...")
            if (!pick(access, odds)) return@startDialogue
            mesbox("You manage to pick final lock.")
            VarPlayerIntMapSetter.set(access.player, DtShadowVarBits.chest_disarmed, 1)
            if (access.shadow <= AGREED && !access.owns(DtShadowObjs.cross)) {
                access.invAddOrDrop(objRepo, DtShadowObjs.cross)
                mesbox("Inside the chest, hidden under some rags, you find a Gilded Cross.")
            }
        }
    }

    /** One lock: true when picked; on a miss the mechanism resets and the pick may snap. */
    private suspend fun org.rsmod.api.player.dialogue.Dialogue.pick(access: ProtectedAccess, odds: Int): Boolean {
        if (random.of(1, 100) <= odds) return true
        mesbox("...and fail. The locking mechanism has reset itself.")
        if (random.of(1, SNAP_CHANCE) == 1 && access.invDel(access.inv, DtShadowObjs.lockpick, 1).success) {
            mesbox("Your lock pick snapped while attempting to pick the lock.")
        }
        return false
    }

    private fun pickOdds(thieving: Int): Int = (60 + (thieving - 50)).coerceIn(60, 95)

    /* Damis */

    private fun firstFormDown(player: Player, at: CoordGrid) {
        if (player.vars[DtShadowVarBits.shadow] != RING) return
        if (player.questState(DESERT_TREASURE) !in FIND_DIAMONDS until COMPLETE) return
        VarPlayerIntMapSetter.set(player, DtShadowVarBits.shadow, FIRST_FORM_DOWN)
        val tough = Npc(npcTypes[DtShadowNpcs.damis_tough], at)
        npcRepo.add(tough, TOUGH_TICKS)
        launcher.launch(player) { play(tough, "Upon defeating his first form") }
    }

    private fun damisKilled(player: Player, at: CoordGrid) {
        if (player.vars[DtShadowVarBits.shadow] != FIRST_FORM_DOWN) return
        VarPlayerIntMapSetter.set(player, DtShadowVarBits.shadow, KILLED)
        val given = launcher.launch(player) { invAddOrDrop(objRepo, DtShadowObjs.diamond) }
        if (!given) objRepo.add(DtShadowObjs.diamond, at, DIAMOND_TICKS, receiver = player)
    }

    companion object {
        const val DECLINED = 1
        const val AGREED = 2
        const val RING = 3
        const val FIRST_FORM_DOWN = 4
        const val KILLED = 5

        private const val SNAP_CHANCE = 4
        private const val TOUGH_TICKS = 500
        private const val DIAMOND_TICKS = 300
    }
}

internal object DtShadowNpcs : NpcReferences() {
    val rasolo = find("shadow_warrior_rasool")
    val hadley = find("hadley_waterfall_quest")
    val damis = find("fd_damis_normal")
    val damis_tough = find("fd_damis_tougher")
}

internal object DtShadowLocs : LocReferences() {
    /** Laheeb's chest in the Bandit Camp (QH 3169,2967). */
    val chest = find("fd_bandit_shutchest")
}

internal object DtShadowObjs : ObjReferences() {
    val lockpick = find("lockpick")
    val cross = find("fd_sword_cross")
    val ring = find("fd_ring_visibility")
    val diamond = find("fd_dark_diamond")
}

internal object DtShadowVarBits : VarBitReferences() {
    val shadow = find("fd_shadowwarrior_quest")
    val chest_disarmed = find("fd_banditchest_disarmed")
}
