package org.rsmod.content.quests.vampyreslayer

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.invtx.invDel
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.stat.statAdvance
import org.rsmod.api.repo.loc.LocRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onAiTimer
import org.rsmod.api.script.onModifyNpcHit
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.editors.npc.NpcEditor
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.bosses.toolkit.RoomBeside
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.TempSpawns
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.grantQuest
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.hit.Hit
import org.rsmod.game.interact.InteractionNpcOp
import org.rsmod.game.interact.InteractionPlayer
import org.rsmod.game.loc.BoundLocInfo
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Vampyre Slayer (OSRS Wiki). `vampire` varp (cache db end state 3): 0, 1 Morgan asked for help,
 * 2 Dr Harlow gave the stake (for a beer), 3 complete. Opening the coffin in the Draynor Manor
 * basement wakes Count Draynor (spec `count_draynor`); a last blow with a stake and a hammer carried
 * finishes the quest (4,825 Attack xp, 3 QP), after any other he is back at full health. Morgan keeps
 * garlic in his upstairs cupboard, which weakens the Count ([garlic]). Maris (Morgan's wife, new in
 * the 243 cache) has her one line.
 *
 * The garlic and his healing follow his own Wiki page, which quotes Mod Ash. The quest's page says the
 * garlic works once, for 30 seconds, and that he heals about 6 times as fast as others; his own says it
 * works again for each level that is back to full, and 1 every 5 ticks. Left out: that he goes back to
 * his coffin when the fight takes too long (no source says how long).
 */
class VampyreSlayer
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val locRepo: LocRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val protectedAccess: ProtectedAccessLauncher,
    private val fight: QuestBossFight,
    private val spawns: TempSpawns,
    private val room: RoomBeside,
    private val playerList: PlayerList,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(VampyreSlayer::class.java, "vampyre_slayer") }

    override fun ScriptContext.startup() {
        JournalStages.register(VAMPYRE_SLAYER) { journalStep(it) }
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(VAMPYRE_SLAYER) {
            statAdvance(stats.attack, ATTACK_XP * xpMods.get(player, stats.attack))
        }
        onNpcOpLabel(npcTypes, VampyreNpcs.morgan, "Talk-to") { talkMorgan(it) }
        onNpcOpLabel(npcTypes, VampyreNpcs.harlow, "Talk-to") { talkHarlow(it) }
        onNpcOpLabel(npcTypes, VampyreNpcs.maris, "Talk-to") {
            runQuestSection(it, dialogue, "Talking to Maris")
        }
        onOpNpcU(VampyreNpcs.harlow, VampyreObjs.beer) { talkHarlow(it.npc) }
        onLocOpLabel(locTypes, VampyreLocs.cupboard_shut, "Open") {
            locRepo.change(it, VampyreLocs.cupboard_open, CUPBOARD_TICKS)
        }
        onLocOpLabel(locTypes, VampyreLocs.cupboard_open, "Close") {
            locRepo.change(it, VampyreLocs.cupboard_shut, CUPBOARD_TICKS)
        }
        onLocOpLabel(locTypes, VampyreLocs.cupboard_open, "Search") { searchCupboard() }
        onLocOpLabel(locTypes, VampyreLocs.coffin, "Open") { openCoffin(it) }
        fight.start(this, "count_draynor", lastBlow = ::staked)
        onAiTimer(VampyreNpcs.count) { heal(npc) }
        // Wiki (Mod Ash): "Garlic will also increase all damage you deal by 1". A miss stays a miss.
        onModifyNpcHit(VampyreNpcs.count) {
            val uid = hit.sourceUid
            if (hit.isFromPlayer && uid != null && hit.damage > 0) {
                val player = PlayerUid(uid).resolve(playerList)
                if (player != null && VampyreObjs.garlic in player.inv) hit.damage++
            }
        }
    }

    /** Every tick of his life. Wiki (Mod Ash): his hitpoints and his drained levels come back by 1 every 5 ticks. */
    private fun heal(count: Npc) {
        if (count.hitpoints <= 0) return
        if (count.currentMapClock % HEAL_TICKS == 0) {
            count.hitpoints = minOf(count.baseHitpointsLvl, count.hitpoints + 1)
            count.attackLvl = minOf(count.baseAttackLvl, count.attackLvl + 1)
            count.strengthLvl = minOf(count.baseStrengthLvl, count.strengthLvl + 1)
            count.defenceLvl = minOf(count.baseDefenceLvl, count.defenceLvl + 1)
        }
        for (player in playerList) {
            // A spell cast by hand is another kind of click: by the Wiki that "will not work".
            val attacked = (player.interaction as? InteractionNpcOp)?.target
            if (attacked === count && VampyreObjs.garlic in player.inv) garlic(count, player)
        }
    }

    /** Wiki (Mod Ash): checked every tick somebody tries to attack him, and each drains only what is full. */
    private fun garlic(count: Npc, player: Player) {
        if (count.attackLvl >= count.baseAttackLvl) {
            count.attackLvl -= GARLIC_DRAIN
            player.mes("The vampyre seems to weaken.")
        }
        if (count.strengthLvl >= count.baseStrengthLvl) count.strengthLvl -= GARLIC_DRAIN
        if (count.defenceLvl >= count.baseDefenceLvl) count.defenceLvl = maxOf(0, count.defenceLvl - GARLIC_DEFENCE_DRAIN)
        if (count.hitpoints >= count.baseHitpointsLvl) count.hitpoints -= GARLIC_DRAIN
    }

    /** Whether his last blow is one with the stake and the hammer. Poison counts for whoever he fights. */
    private fun staked(count: Npc, hit: Hit): Boolean {
        val player =
            (if (hit.isFromPlayer) hit.resolvePlayerSource(playerList) else (count.interaction as? InteractionPlayer)?.target)
                ?: return false
        val stake = VampyreObjs.stake in player.inv
        if (stake && VampyreObjs.hammer in player.inv) return true
        if (stake) player.mes("<col=ff0000>You're unable to push the stake far enough in!</col>")
        player.mes("<col=ff0000>The vampyre seems to regenerate!</col>")
        return false
    }

    /**
     * Stage 1 covers the Wiki's first three snapshots (asked by Morgan, met Dr Harlow, beer handed
     * over); nothing records meeting Dr Harlow, so the journal stays on the first one.
     */
    private fun journalStep(player: Player): Int? =
        when (player.questState(VAMPYRE_SLAYER)) {
            1 -> 1
            else -> null
        }

    private val ProtectedAccess.state: Int
        get() = player.questState(VAMPYRE_SLAYER)

    private suspend fun ProtectedAccess.talkMorgan(npc: Npc) {
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has a combat level less than 20:" to {
                            player.appearance.combatLevel < RECOMMENDED_COMBAT
                        },
                    ),
                options =
                    mapOf("Yes." to { if (state == 0) player.setQuestState(VAMPYRE_SLAYER, 1) }),
            )
        when (state) {
            0 -> runQuestSection(npc, dialogue, "Starting off", hooks)
            1 -> runQuestSection(npc, dialogue, "Talking to Morgan again", hooks)
            2 -> runQuestSection(npc, dialogue, "Returning to Morgan", hooks)
            else ->
                startDialogue(npc) {
                    // authored: fallback line, the Wiki transcript has none
                    chatNpc(happy, "Thank you for slaying Count Draynor, brave adventurer!")
                }
        }
    }

    private suspend fun ProtectedAccess.talkHarlow(npc: Npc) {
        val stake = VampyreObjs.stake
        var gaveStake = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player lost the stake:" to { !carries(stake) },
                        "If the player has the stake:" to { carries(stake) },
                    ),
                boxes =
                    mapOf(
                        // The beer leaves only with the stake (at the stake box), so closing the
                        // chat before it keeps the beer and the next talk asks again.
                        "Dr Harlow hands you a stake." to {
                            if (state == 1 && VampyreObjs.beer in inv) {
                                invDel(inv, VampyreObjs.beer)
                            }
                            gaveStake = true
                            false
                        },
                    ),
            )
        // Closing the chat at or after the stake box still gives the stake (the beer is gone).
        commitOnClose(
            commit = {
                if (gaveStake) {
                    invAddOrDrop(objRepo, stake)
                    if (state == 1) player.setQuestState(VAMPYRE_SLAYER, 2)
                }
            }
        ) {
            when {
                state == 1 && carries(VampyreObjs.beer) ->
                    runQuestSection(npc, dialogue, "Talking to him again", hooks)
                state == 1 -> runQuestSection(npc, dialogue, "Dr Harlow", hooks)
                state == 2 -> runQuestSection(npc, dialogue, AFTER_STAKE, hooks)
                else -> startDialogue(npc) { chatNpc(neutral, "Buy me a drink pleassh...") }
            }
        }
    }

    private fun ProtectedAccess.searchCupboard() {
        if (inv.isFull()) {
            mes("You don't have enough inventory space.")
            return
        }
        invAdd(inv, VampyreObjs.garlic)
        mes("The cupboard contains garlic. You take a clove.")
    }

    private suspend fun ProtectedAccess.openCoffin(coffin: BoundLocInfo) {
        if (state != 2) {
            mes("The coffin is sealed shut.")
            return
        }
        if (spawns.active(player, COUNT_KEY) != null) {
            mes("The coffin is empty.")
            return
        }
        locRepo.change(coffin, VampyreLocs.coffin_open, COFFIN_TICKS)
        mes("The vampyre jumps out of the coffin!")
        delay(1)
        wake(player)
    }

    private fun wake(player: Player) {
        val at = room.find(player.coords, size = 1) ?: player.coords.translate(1, 0)
        spawns.spawn(player, COUNT_KEY, VampyreNpcs.count, at, COUNT_TICKS, attack = true, onKilled = ::countKilled)
    }

    /** He only dies by the stake and the hammer ([staked]). */
    private fun countKilled(player: Player) {
        if (player.questState(VAMPYRE_SLAYER) != 2) return
        player.invDel(player.inv, VampyreObjs.stake)
        player.mes("<col=ff0000>You hammer the stake into the vampyre's chest!</col>")
        // Attack xp comes from the reward hook (completeQuest runs it).
        val scrolled = protectedAccess.launch(player) { completeQuest(VAMPYRE_SLAYER) }
        if (!scrolled) {
            player.grantQuest(VAMPYRE_SLAYER)
            // inline-rewards: allow (busy: no protected access to run the reward hook)
            player.statAdvance(stats.attack, ATTACK_XP * xpMods.get(player, stats.attack))
            player.mes("Congratulations, you've completed a quest: Vampyre Slayer")
        }
    }

    companion object {
        private const val RECOMMENDED_COMBAT = 20
        private const val CUPBOARD_TICKS = 200
        private const val COFFIN_TICKS = 50
        private const val COUNT_KEY = "count"
        private const val COUNT_TICKS = 500
        private const val HEAL_TICKS = 5
        private const val GARLIC_DRAIN = 10
        private const val GARLIC_DEFENCE_DRAIN = 40
        private const val ATTACK_XP = 4825.0
        private const val AFTER_STAKE = "Talking to Dr Harlow after getting the stake"

        val VAMPYRE_SLAYER =
            QuestDef(
                name = "Vampyre Slayer",
                varp = { VampyreVarps.vampire },
                complete = 3,
                questPoints = 3,
                rewards = listOf("4,825 Attack XP"),
                scrollObj = { VampyreObjs.stake },
            )
    }
}

/** His healing is the quest's own ([VampyreSlayer]), so the game's is off; it is also his levels', and decided every tick. */
internal object CountNpcEditor : NpcEditor() {
    init {
        edit(VampyreNpcs.count) {
            timer = 1
            regenRate = 0
        }
    }
}

// Every cache ref Vampyre Slayer uses (re-check after the rev 243 cutover).

internal object VampyreNpcs : NpcReferences() {
    val morgan = find("morgan")
    val harlow = find("dr_harlow")
    val maris = find("maris")
    val count = find("count_draynor")
}

internal object VampyreLocs : LocReferences() {
    val cupboard_shut = find("garliccupboardshut")
    val cupboard_open = find("garliccupboardopen")
    val coffin = find("vampcoffin")
    val coffin_open = find("vampcoffinopen")
}

internal object VampyreObjs : ObjReferences() {
    val stake = find("stake")
    val hammer = find("hammer")
    val garlic = find("garlic")
    val beer = find("beer")
}

internal object VampyreVarps : VarpReferences() {
    val vampire = find("vampire")
}
