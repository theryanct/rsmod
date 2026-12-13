package org.rsmod.content.quests.mudfoot

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.other.skillcapes.skillcapeOption
import org.rsmod.content.other.skillcapes.skillcapeTalk
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.blocks.Followers
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Mudfoot's Big Adventure (OSRS Wiki). Quest varbit `mba` (bits 0-8 of `mba_primary`), end state
 * 32. Where Mudfoot stands is `mba_mudfoot_vis` (1 the goblin house, 2 following, 3 windmill,
 * 4 woods, 5 graveyard); the cache multis show the outlaws at the general store (6), the windmill
 * (10-12, no op: Mudfoot starts that fight), the woods (14-18) and the graveyard (20-24).
 * - 2 Captain Harlan (Lumbridge general store) offers the bounty. Mudfoot (south of the cow field)
 *   says humans dumped the loot on the goblins and follows you (6). Confronting the ranger at the
 *   store: he shrugs off Mudfoot's warhammer; Harlan explains the combat triangle (10).
 * - The ranger by the windmill (stab), the mage by the H.A.M. hideout (ranged), the armoured warrior
 *   in the graveyard who prays against melee (magic or ranged) are fought in turn (beaten: 14,
 *   20, 26). Mudfoot's after-battle talk sends you on (16, 22, 28); confronting the mage or the
 *   warrior starts the fight (18, 24); 30 is Harlan's closing conversation.
 * - 32 Harlan: 1 QP, four antique lamps (500 XP in a combat skill each), 500 coins, and his
 *   "Claim-weapons" basic kit every 30 minutes.
 *
 * Simplified: Mudfoot follows only from the goblin house to the store (then waits at each fight);
 * the combat comments ignore your weapon; the claim cooldown isn't saved across logins.
 */
class MudfootsBigAdventure
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val aiInteractions: AiPlayerInteractions,
    private val protectedAccess: ProtectedAccessLauncher,
    private val followers: Followers,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(MudfootsBigAdventure::class.java, "mudfoots_big_adventure") }

    // transient: a claim cooldown (rate limit only).
    private val lastClaim = HashMap<Int, Long>()

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Mudfoot" to MbaNpcs.mudfoot_vis,
            "Captain Harlan" to MbaNpcs.harlan,
            "Outlaw" to MbaNpcs.outlaw_ranged_vis,
        )
    }

    override fun ScriptContext.startup() {
        JournalStages.register(MUDFOOT) { journalStep(it) }
        // The real ending and ::questcomplete both grant through this.
        QuestRewards.register(MUDFOOT) {
            invAddOrDrop(objRepo, MbaObjs.lamp, LAMPS)
            invAddOrDrop(objRepo, MbaObjs.coins, REWARD_COINS)
        }
        with(QuestTalk) {
            register(npcTypes, MbaNpcs.harlan, MUDFOOT, wants = { state < COMPLETE }) { talkHarlan(it) }
            default(npcTypes, MbaNpcs.harlan) { startDialogue(it) { harlanAfter() } }
        }
        onNpcOpLabel(npcTypes, MbaNpcs.harlan, "Claim-weapons") { claimWeapons() }
        // Mudfoot's and the outlaws' multinpcs have no ops of their own.
        onOpNpc1(MbaNpcs.mudfoot_house) { talkMudfoot(it.npc) }
        onOpNpc1(MbaNpcs.mudfoot_follower) { talkMudfoot(it.npc) }
        onOpNpc1(MbaNpcs.mudfoot_windmill) { talkMudfoot(it.npc) }
        onOpNpc1(MbaNpcs.mudfoot_woods) { talkMudfoot(it.npc) }
        onOpNpc1(MbaNpcs.mudfoot_graveyard) { talkMudfoot(it.npc) }
        onOpNpc1(MbaNpcs.outlaw_store) { confrontStore(it.npc) }
        onOpNpc1(MbaNpcs.outlaw_woods) { fight(MAGE, it.npc) }
        onOpNpc1(MbaNpcs.outlaw_graveyard) { fight(WARRIOR, it.npc) }
        onEvent<NpcKilledEvent> { outlawKilled(this) }
        // QUEST BLOCK 1 (Followers): still following at logout, he is with the player again at login
        // (authored; the Wiki doesn't cover a relog). The quest state is what was saved.
        followers.persist(FOLLOWER_KEY, MbaNpcs.mudfoot_follower) { it.questState(MUDFOOT) == FOLLOWING }
    }

    /**
     * Captain Harlan after the quest (Transcript:Captain Harlan, standard dialogue, subsequent
     * times): the guards question, his cape (content/other/skillcapes) and goodbye. The combat
     * advice tree is not ported; weapons are on his Claim-weapons op.
     */
    private suspend fun Dialogue.harlanAfter() {
        // Authored lines (for the checker): verbatim Wiki text from Transcript:Captain Harlan,
        // which is not this quest's transcript
        chatNpc(happy, "Hello again, adventurer, Is there anything I can do for you?")
        val cape = skillcapeOption(player, stats.defence) ?: "About that cape you're wearing..."
        val picked =
            choice3("If you lead the Lumbridge Guard, where are the other guards?", 1, cape, 2, "I'd better be off.", 3)
        when (picked) {
            1 -> {
                chatPlayer(quiz, "If you lead the Lumbridge Guard, where are the other guards?")
                chatNpc(
                    neutral,
                    "Ah, well, with Lumbridge being a fairly peaceful town, the King requested the " +
                        "Duke send all able bodies up to help in Varrock instead. They have much " +
                        "greater need for guards up there.",
                )
                chatPlayer(quiz, "So it's just you? Does that not cause any problems at all?")
                chatNpc(
                    neutral,
                    "Well, like I say, this is a mostly peaceful town, so we don't have too many " +
                        "issues... though I suppose it is true that one or two problems do crop up " +
                        "from time to time...",
                )
            }
            2 -> skillcapeTalk(stats.defence)
            else -> {
                chatPlayer(neutral, "I'd better be off.")
                chatNpc(happy, "Until next time, adventurer.")
            }
        }
    }

    /**
     * Stage [CONFRONTED] covers the Wiki's steps 4 (talk to Mudfoot by the windmill) and 5 (kill
     * the ranger); the fight leaves no trace until he dies, so it stays on step 4.
     */
    private fun journalStep(player: Player): Int? =
        when (player.questState(MUDFOOT)) {
            CONFRONTED -> 4
            else -> null
        }

    private val ProtectedAccess.state: Int
        get() = player.questState(MUDFOOT)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(MUDFOOT, value)
    }

    private fun ProtectedAccess.setMudfoot(where: Int) {
        VarPlayerIntMapSetter.set(player, MbaVarBits.mudfoot, where)
    }

    /* Captain Harlan */

    private suspend fun ProtectedAccess.talkHarlan(npc: Npc) {
        when (state) {
            0 -> {
                var start = false
                val hooks =
                    SimpleQuestHooks(
                        options =
                            mapOf(
                                // QH 0 -> 2 on "Yes.": a close before Harlan's last line leaves 2.
                                "Yes." to {
                                    start = true
                                    setState(STARTED)
                                    setMudfoot(AT_HOUSE)
                                }
                            )
                    )
                runQuestSection(npc, dialogue, "Starting off", hooks)
                // QH 2 -> 4: Harlan's start chat over, talk to Mudfoot across the river.
                if (start && state == STARTED) setState(SENT)
            }
            STARTED -> {
                runQuestSection(npc, dialogue, "Talking to Harlan again after starting the quest")
                if (state == STARTED) setState(SENT) // QH 2 -> 4.
            }
            in STARTED until FOLLOWING -> runQuestSection(npc, dialogue, "Talking to Harlan again after starting the quest")
            FOLLOWING -> runQuestSection(npc, dialogue, "Talking to Captain Harlan", speakers = speakers)
            in BEATEN_ALL..FINISHING -> finish(npc)
            else -> runQuestSection(npc, dialogue, "Talking to Captain Harlan again without Mudfoot")
        }
    }

    private suspend fun ProtectedAccess.finish(npc: Npc) {
        // 26: Mudfoot's after-battle talk isn't done, so he isn't with you (Harlan sends you back).
        val withMudfoot = state >= RETURNING
        // QH 28 -> 30: the closing conversation; a close mid-way leaves 30 (talk to Harlan again).
        if (state == RETURNING) setState(FINISHING)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has Mudfoot with them:" to { withMudfoot },
                        "If the player does not have Mudfoot with them:" to { !withMudfoot },
                        "If the player has no inventory space:" to { inv.freeSpace() < 2 },
                        "If the player has inventory space:" to { inv.freeSpace() >= 2 },
                    )
            )
        runQuestSection(npc, dialogue, "Finishing up", hooks, speakers)
        if (!withMudfoot) return
        setMudfoot(0)
        completeQuest(MUDFOOT) // Rewards come from the reward hook.
    }

    /** Harlan's basic kit (Wiki: unlocked during the quest, every 30 minutes). */
    private suspend fun ProtectedAccess.claimWeapons() {
        if (state < CONFRONTED && !player.isQuestComplete(MUDFOOT)) {
            mes("Captain Harlan has nothing for you yet.") // Authored (not Wiki).
            return
        }
        // Game ticks, not the wall clock (the cooldown is transient anyway): deterministic in tests.
        val now = mapClock.toLong()
        val last = lastClaim[player.uid.packed] ?: Long.MIN_VALUE / 2
        if (now - last < CLAIM_COOLDOWN_TICKS) {
            mes("You've already received some equipment recently. Come back later.") // Authored.
            return
        }
        var kit = -1
        // authored: custom Claim-weapons menu, not in the Wiki
        startDialogue { kit = choice3("Melee", 0, "Ranged", 1, "Magic", 2, title = "Which equipment?") }
        val items: List<Pair<ObjType, Int>> =
            when (kit) {
                0 -> listOf(MbaObjs.sword to 1)
                1 -> listOf(MbaObjs.shortbow to 1, MbaObjs.arrows to KIT_AMMO)
                2 -> listOf(MbaObjs.air to KIT_AMMO, MbaObjs.mind to KIT_AMMO)
                else -> return
            }
        for ((obj, count) in items) invAddOrDrop(objRepo, obj, count)
        lastClaim[player.uid.packed] = now
        mes("Captain Harlan hands you some equipment.") // Authored (not Wiki).
    }

    /* Mudfoot */

    private suspend fun ProtectedAccess.talkMudfoot(npc: Npc) {
        when (state) {
            STARTED,
            SENT -> {
                val other = followers.has(player)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf("If the player has a follower:" to { other }, "If the player does not have a follower:" to { !other })
                    )
                runQuestSection(npc, dialogue, "Talking to Mudfoot", hooks, speakers)
                setMudfoot(FOLLOWING_VIS)
                spawnFollower(player)
                setState(FOLLOWING)
            }
            FOLLOWING -> runQuestSection(npc, dialogue, "Talking to Mudfoot (2)", speakers = speakers)
            CONFRONTED -> fight(RANGER, null)
            RANGER_BEATEN,
            MAGE_BEATEN,
            BEATEN_ALL -> afterBattle(npc)
            in MAGE_SENT until BEATEN_ALL -> runQuestSection(npc, dialogue, "Talking to Mudfoot again", speakers = speakers)
            RETURNING,
            FINISHING -> runQuestSection(npc, dialogue, "Talking to Mudfoot (3)", speakers = speakers)
            else -> Unit
        }
    }

    /**
     * Mudfoot's talk after each fight (it opens on the kill; talking to him replays it when it was
     * closed): QH 14 -> 16, 20 -> 22 and 26 -> 28, on to the next outlaw or back to Harlan.
     */
    private suspend fun ProtectedAccess.afterBattle(npc: Npc?) {
        val (section, next) =
            when (state) {
                RANGER_BEATEN -> "After the battle" to MAGE_SENT
                MAGE_BEATEN -> "After the battle (2)" to WARRIOR_SENT
                BEATEN_ALL -> "After the battle (3)" to RETURNING
                else -> return
            }
        runQuestSection(npc, dialogue, section, SimpleQuestHooks(), speakers)
        setState(next)
    }

    private fun spawnFollower(player: Player) {
        followers.start(player, FOLLOWER_KEY, MbaNpcs.mudfoot_follower)
    }

    private fun removeFollower(player: Player) {
        followers.stop(player, FOLLOWER_KEY)
    }

    /* The outlaws */

    private suspend fun ProtectedAccess.confrontStore(npc: Npc) {
        if (state != FOLLOWING) {
            runQuestSection(null, dialogue, "Attempting to confront the outlaw without Mudfoot")
            return
        }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player didn't speak with Captain Harlan with Mudfoot before:" to { true },
                        "If the player spoke with Captain Harlan with Mudfoot before:" to { false },
                    )
            )
        runQuestSection(npc, dialogue, "Confronting the outlaw", hooks, speakers)
        removeFollower(player)
        setMudfoot(AT_WINDMILL)
        setState(CONFRONTED)
    }

    private suspend fun ProtectedAccess.fight(which: Int, vis: Npc?) {
        // The ranger's fight is Mudfoot's (QH 10); the mage's and warrior's start on the confront
        // (QH 16 -> 18, 22 -> 24), again after a despawn or relog.
        val allowed =
            when (which) {
                RANGER -> CONFRONTED..CONFRONTED
                MAGE -> MAGE_SENT..MAGE_FIGHTING
                else -> WARRIOR_SENT..WARRIOR_FIGHTING
            }
        if (state !in allowed) {
            // 14 / 20: Mudfoot's after-battle talk first ("I should talk to Mudfoot first.").
            when {
                which == MAGE && state == RANGER_BEATEN ->
                    runQuestSection(null, dialogue, "Attempting to confront the mage outlaw without Mudfoot")
                which == WARRIOR && state == MAGE_BEATEN ->
                    runQuestSection(null, dialogue, "Attempting to confront the armoured outlaw without Mudfoot")
            }
            return
        }
        when (which) {
            MAGE -> setState(MAGE_FIGHTING)
            WARRIOR -> setState(WARRIOR_FIGHTING)
        }
        val section =
            when (which) {
                RANGER -> "Confronting the ranging outlaw again"
                MAGE -> "Confronting the maging outlaw"
                else -> "During the battle"
            }
        runQuestSection(vis, dialogue, section, SimpleQuestHooks(), speakers)
        val type = when (which) { RANGER -> MbaNpcs.ranged_combat; MAGE -> MbaNpcs.magic_combat; else -> MbaNpcs.melee_combat }
        val at = vis?.coords ?: WINDMILL_OUTLAW
        val outlaw = Npc(npcTypes[type], at)
        npcRepo.add(outlaw, FIGHT_TICKS)
        outlaw.opPlayer2(player, aiInteractions)
    }

    private fun outlawKilled(event: NpcKilledEvent) {
        val player = event.hero
        val state = player.questState(MUDFOOT)
        val (next, where) =
            when (event.npc.type.id) {
                MbaNpcs.ranged_combat.id -> if (state == CONFRONTED) RANGER_BEATEN to AT_WOODS else return
                MbaNpcs.magic_combat.id -> if (state == MAGE_FIGHTING) MAGE_BEATEN to AT_GRAVEYARD else return
                MbaNpcs.melee_combat.id -> if (state == WARRIOR_FIGHTING) BEATEN_ALL to AT_GRAVEYARD else return
                else -> return
            }
        player.setQuestState(MUDFOOT, next)
        VarPlayerIntMapSetter.set(player, MbaVarBits.mudfoot, where)
        protectedAccess.launch(player) { afterBattle(null) }
    }

    companion object {
        // Real OSRS values (Quest Helper MudfootsBigAdventure: 2 Harlan, 4 Mudfoot, 6 follows). Ryan
        // unstarted: no migration.
        const val STARTED = 2
        const val SENT = 4
        private const val FOLLOWER_KEY = "mudfoot"
        const val FOLLOWING = 6
        const val CONFRONTED = 10
        // QH 14/20/26 speak to Mudfoot after each fight, 16/22 the next confront, 18/24 its fight,
        // 28/30 back to Harlan. Ryan unstarted (2026-11-30): no migration.
        const val RANGER_BEATEN = 14
        const val MAGE_SENT = 16
        const val MAGE_FIGHTING = 18
        const val MAGE_BEATEN = 20
        const val WARRIOR_SENT = 22
        const val WARRIOR_FIGHTING = 24
        const val BEATEN_ALL = 26
        const val RETURNING = 28
        const val FINISHING = 30
        const val COMPLETE = 32

        private const val AT_HOUSE = 1
        private const val FOLLOWING_VIS = 2
        private const val AT_WINDMILL = 3
        private const val AT_WOODS = 4
        private const val AT_GRAVEYARD = 5

        private const val RANGER = 0
        private const val MAGE = 1
        private const val WARRIOR = 2

        private const val LAMPS = 4
        private const val REWARD_COINS = 500
        private const val KIT_AMMO = 50
        /** 30 minutes of game ticks (0.6 s each). */
        private const val CLAIM_COOLDOWN_TICKS = 30L * 100
        private const val FIGHT_TICKS = 300
        private val WINDMILL_OUTLAW = CoordGrid(3166, 3292, 0)

        val MUDFOOT =
            QuestDef(
                name = "Mudfoot's Big Adventure",
                varbit = { MbaVarBits.quest },
                complete = COMPLETE,
                questPoints = 1,
                rewards = listOf("4 antique lamps (500 combat XP each)", "500 coins", "Basic equipment from Captain Harlan"),
                scrollObj = { MbaObjs.lamp },
                listRow = "quest_mudfootsbigadventure",
            )
    }
}

// Every cache ref Mudfoot's Big Adventure uses (re-check after cache updates).

internal object MbaNpcs : NpcReferences() {
    val harlan = find("captain_harlan")
    val mudfoot_house = find("mba_mudfoot_ruined_building")
    val mudfoot_follower = find("mba_mudfoot_follower")
    val mudfoot_windmill = find("mba_mudfoot_windmill")
    val mudfoot_woods = find("mba_mudfoot_woods")
    val mudfoot_graveyard = find("mba_mudfoot_graveyard")
    val mudfoot_vis = find("mba_mudfoot_vis")
    val outlaw_store = find("mba_outlaw_ranged_general_store")
    val outlaw_woods = find("mba_outlaw_magic_woods")
    val outlaw_graveyard = find("mba_outlaw_melee_graveyard")
    val outlaw_ranged_vis = find("mba_outlaw_ranged_vis")
    val ranged_combat = find("mba_outlaw_ranged_combat")
    val magic_combat = find("mba_outlaw_magic_combat")
    val melee_combat = find("mba_outlaw_melee_combat")
}

internal object MbaObjs : ObjReferences() {
    val lamp = find("mba_lamp")
    val coins = find("coins")
    val sword = find("bronze_sword")
    val shortbow = find("shortbow")
    val arrows = find("bronze_arrow")
    val air = find("airrune")
    val mind = find("mindrune")
}

internal object MbaVarBits : VarBitReferences() {
    val quest = find("mba")
    val mudfoot = find("mba_mudfoot_vis")
}
