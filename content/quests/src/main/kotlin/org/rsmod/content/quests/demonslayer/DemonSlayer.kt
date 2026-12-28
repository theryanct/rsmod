package org.rsmod.content.quests.demonslayer

import jakarta.inject.Inject
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onArea
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.type.builders.area.AreaBuilder
import org.rsmod.api.type.builders.map.area.MapAreaBuilder
import org.rsmod.api.type.builders.varp.VarpBuilder
import org.rsmod.api.type.refs.area.AreaReferences
import org.rsmod.api.type.refs.loc.LocReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.api.type.refs.varp.VarpReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.JournalStages
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.cutscene.CutsceneRunner
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.onNpcOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.rewardupdates.QuestRewardUpdates
import org.rsmod.content.quests.shadowofthestorm.ShadowOfTheStorm.Companion.SHADOW_OF_THE_STORM
import org.rsmod.game.area.polygon.VertexCoord
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.PlayerList
import org.rsmod.game.entity.player.PlayerUid
import org.rsmod.game.hit.HitBuilder
import org.rsmod.game.inv.isType
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Demon Slayer (OSRS Wiki). Varbit `demonslayer_main` (cache db end state 3): 0, 1 Aris's vision
 * (her random five-word incantation goes in `delrith_incantation_1..5`), 2 Sir Prysin handed over
 * Silverlight, 3 Delrith banished (3 QP, Silverlight kept).
 *
 * The three keys: Captain Rovin's (palace guard), the drain key (a bucket of water down the
 * kitchen drain washes it into the sewers; `delrith_drain_key` 0 in the drain / 1 in the mud /
 * 2 taken, which the cache multilocs follow) and Wizard Traiborn's (25 bones, counted in server
 * varp `ds_traiborn_bones`).
 *
 * The fight: entering the stone circle south of Varrock (custom map area `delrith_circle`) with
 * Silverlight plays the summoning cutscene (dark wizards, Delrith appears; `delrith_seen_summoning
 * _cutscene`) and sets Delrith on you. He fights from the boss template (specs/delrith.toml): any attack
 * hurts him, and with Silverlight wielded each hit does double (Wiki);
 * at 0 hitpoints he becomes Weakened Delrith, whose Banish op takes the incantation - the right
 * five words banish him, a wrong word lets him recover.
 * Not done: the dark wizards fighting alongside, Aris's antique lamp, the wardrobe animation.
 */
class DemonSlayer
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val aiInteractions: AiPlayerInteractions,
    private val cutscenes: CutsceneRunner,
    private val rewardUpdates: QuestRewardUpdates,
    private val fight: QuestBossFight,
    private val players: PlayerList,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(DemonSlayer::class.java, "demon_slayer") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Delrith" to DsNpcs.delrith,
            "Wally" to DsNpcs.wally,
            "Denath" to DsNpcs.denath,
            "Dark wizard" to DsNpcs.wizards.first(),
            "Dark wizards" to DsNpcs.wizards.first(),
        )
    }

    /** The Delrith (or weakened Delrith) each player is fighting. */
    // transient: the player's Delrith (temp npc), despawned on logout; the progress is the Perm
    // quest state (SWORD) + seen_summoning, and entering the stone circle again respawns him.
    private val demons = HashMap<Int, Npc>()

    override fun ScriptContext.startup() {
        QuestRewards.register(DEMON_SLAYER) {
            with(rewardUpdates) { grantUpdate(DEMON_SLAYER) } // 3 Nov 2026 reward update (shared with the login catch-up)
        }
        JournalStages.register(DEMON_SLAYER) { journalStep(it) }
        // ::questcomplete only: Silverlight comes from Sir Prysin mid-quest.
        QuestRewards.keepItems(DEMON_SLAYER, QuestRewards.KeptItem(DsObjs.silverlight))
        // A relog gets a new uid: banish() only answers the player's own (weakened) Delrith, so an
        // orphan would ignore them. Despawn it on logout; entering the circle again sends a new one.
        onPlayerLogout {
            demons.remove(player.uid.packed)?.let { if (it.isSlotAssigned) npcRepo.del(it, Int.MAX_VALUE) }
        }
        onNpcOpLabel(npcTypes, DsNpcs.aris, "Talk-to") { talkAris(it) }
        for (prysin in DsNpcs.prysins) {
            onNpcOpLabel(npcTypes, prysin, "Talk-to") { talkPrysin(it) }
        }
        onNpcOpLabel(npcTypes, DsNpcs.rovin, "Talk-to") { talkRovin(it) }
        // Tagged: while Temple of the Eye wants Traiborn, the key-and-bones step stays offered.
        with(QuestTalk) {
            default(npcTypes, DsNpcs.traiborn, DEMON_SLAYER, wants = { state == STARTED }) { talkTraiborn(it) }
        }
        onOpNpcU(DsNpcs.traiborn, DsObjs.bones) { talkTraiborn(it.npc) }
        for (drain in DsLocs.drains) {
            onLocOpLabel(locTypes, drain, "Search") { searchDrain() }
            onOpLocU(drain, DsObjs.bucket_water) { pourWater() }
        }
        onLocOpLabel(locTypes, DsLocs.sewer_key, "Take") { takeSewerKey() }
        onArea(DsAreas.delrith_circle) { enterCircle() }
        fight.start(this, "delrith", onHit = { npc, hit -> onlyHisSummoner(npc, hit) })
        onEvent<NpcKilledEvent> { delrithDown(this) }
        onNpcOpLabel(npcTypes, DsNpcs.weakened, "Banish") { banish(it) }
    }

    /**
     * Quick guide steps 2-13 all sit at [STARTED]; the guide's order is walked as a chain, so a
     * later key only counts once the earlier ones are done (never striking a key not yet found):
     * Rovin's key (step 5), the drain key washed down (7) and picked up (9), 25 bones carried
     * (10), bones given to Traiborn (12) and his key (13). Sir Prysin's first talk and the travel
     * steps set nothing. At [SWORD] the summoning cutscene seen is step 15. `null`: the pin.
     */
    private fun journalStep(player: Player): Int? {
        fun count(obj: ObjType): Int =
            player.inv.indices.sumOf { slot -> player.inv[slot]?.takeIf { it.isType(obj) }?.count ?: 0 }
        return when (player.questState(DEMON_SLAYER)) {
            STARTED -> {
                val drain = player.vars[DsVarBits.drain_key]
                val bonesGiven = player.vars[DsVarps.traiborn_bones]
                when {
                    DsObjs.keys[0] !in player.inv -> 2
                    drain == 0 -> 5
                    drain == IN_MUD -> 7
                    DsObjs.keys[2] in player.inv || bonesGiven >= BONES_NEEDED -> 13
                    bonesGiven > 0 -> 12
                    count(DsObjs.bones) >= BONES_NEEDED -> 10
                    else -> 9
                }
            }
            SWORD -> if (player.vars[DsVarBits.seen_summoning] == 1) 15 else 14
            else -> null
        }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(DEMON_SLAYER)

    private fun ProtectedAccess.incantation(): List<String> =
        DsVarBits.incantation.map { WORDS[player.vars[it].coerceIn(WORDS.indices)] }

    private fun ProtectedAccess.tellIncantation() {
        mes("The incantation is: ${incantation().joinToString(" ")}.")
    }

    /* Aris */

    private suspend fun ProtectedAccess.talkAris(npc: Npc) {
        var tell = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player doesn't have any money with them:" to {
                            !carries(DsObjs.coins)
                        },
                    ),
                options =
                    mapOf(
                        // Paying Aris starts the quest (and rolls the words the vision recites):
                        // the start no longer waits for the last menu, which players often leave.
                        "Yes." to { start(announce = false) },
                        "What is the magical incantation?" to { tell = true },
                        "Okay, thanks. I'll do my best to stop the demon." to { start() },
                    ),
                rewrites = { text -> withWords(text) },
            )
        val section =
            when {
                state == 0 -> "Starting off"
                state == STARTED -> "Aris after starting the quest"
                state == SWORD -> "Aris after acquiring the sword"
                else -> "Talking to Aris"
            }
        runQuestSection(npc, dialogue, section, hooks, speakers)
        if (tell && state in STARTED..SWORD) tellIncantation()
    }

    /** The transcript's "[word 1]".."[word 5]" placeholders as this player's incantation. */
    private fun ProtectedAccess.withWords(text: String): String {
        if (!text.contains("[word ") || state == 0) return text
        val words = incantation()
        return WORD_PLACEHOLDER.replace(text) { m ->
            words.getOrNull(m.groupValues[1].toInt() - 1) ?: m.value
        }
    }

    private fun ProtectedAccess.start(announce: Boolean = true) {
        if (state != 0) {
            if (announce && state in STARTED..SWORD) tellIncantation()
            return
        }
        if (carries(DsObjs.coins)) invDel(inv, DsObjs.coins)
        val order = random.ambient().shuffled(WORDS.indices)
        for ((slot, varbit) in DsVarBits.incantation.withIndex()) {
            VarPlayerIntMapSetter.set(player, varbit, order[slot])
        }
        player.setQuestState(DEMON_SLAYER, STARTED)
        if (announce) tellIncantation()
    }

    /* Sir Prysin and the keys */

    private suspend fun ProtectedAccess.talkPrysin(npc: Npc) {
        val keys = DsObjs.keys
        val held = keys.map { carries(it) }
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has the key from Captain Rovin:" to { held[0] },
                        "If the player has the key from the drain:" to { held[1] },
                        "If the player has the key from Wizard Traiborn:" to { held[2] },
                        "If the player has keys from Traiborn and Rovin:" to {
                            held[2] && held[0]
                        },
                        "If the player has keys from Rovin and the drain:" to {
                            held[0] && held[1]
                        },
                        "If the player has keys from Traiborn and the drain:" to {
                            held[2] && held[1]
                        },
                        "If the player has Silverlight:" to { carries(DsObjs.silverlight) },
                        "If the player does not have Silverlight:" to {
                            !carries(DsObjs.silverlight)
                        },
                    ),
            )
        val count = held.count { it }
        val section =
            when {
                state == STARTED && count == keys.size -> PRYSIN_ALL_KEYS
                state == STARTED && count == 2 -> "Talking to Sir Prysin with two keys"
                state == STARTED && count == 1 -> "Returning to Sir Prysin with one key"
                state == STARTED && player.vars[DsVarBits.drain_key] > 0 ->
                    "Talking to Sir Prysin again before getting keys"
                state == STARTED -> "Sir Prysin"
                state == SWORD -> "Talking to Sir Prysin before fighting Delrith"
                else -> null
            }
        if (section == null && state == COMPLETE) {
            afterTheQuest(npc)
            return
        }
        if (section == null) {
            // authored: fallback line, the Wiki transcript has none
            startDialogue(npc) { chatNpc(neutral, "Good day to you.") }
            return
        }
        runQuestSection(npc, dialogue, section, hooks)
        if (section == PRYSIN_ALL_KEYS) {
            for (key in keys) invDel(inv, key)
            invAddOrDrop(objRepo, DsObjs.silverlight)
            VarPlayerIntMapSetter.set(player, DsVarBits.silverlight_case, 1)
            player.setQuestState(DEMON_SLAYER, SWORD)
        }
        if (state == SWORD && !carries(DsObjs.silverlight) && !wieldsSilverlight()) {
            invAddOrDrop(objRepo, DsObjs.silverlight)
            mes("Sir Prysin hands you another Silverlight. Try not to lose this one.")
        }
    }

    /**
     * Wiki Transcript:Sir Prysin "Standard dialogue" (its lines mention Agrith-Naar: after Shadow of
     * the Storm). The lost-sword option shows only when no Silverlight, dyed Silverlight, Darklight
     * or Arclight is in the inventory, worn or banked (Wiki "Darklight"); 1,000 coins buys a Darklight.
     * Before Shadow of the Storm only "Yes, that's right." (the Wiki has no earlier reclaim lines).
     */
    private suspend fun ProtectedAccess.afterTheQuest(npc: Npc) {
        val canReclaim = player.isQuestComplete(SHADOW_OF_THE_STORM) && DsObjs.sword_line.none { owns(it) }
        var reclaim = false
        startDialogue(npc) {
            chatNpc(neutral, "Hello. I've heard you stopped the demon, well done.") // Wiki: Transcript:Sir Prysin
            val lost =
                if (canReclaim) {
                    choice2("Yes, that's right.", false, "Yes, although I'm afraid I've lost Silverlight.", true) // Wiki: Transcript:Sir Prysin
                } else {
                    false
                }
            if (!lost) {
                chatPlayer(neutral, "Yes, that's right.") // Wiki: Transcript:Sir Prysin
                chatNpc(neutral, "A good job well done then.") // Wiki: Transcript:Sir Prysin
                chatPlayer(neutral, "Thank you.") // Wiki: Transcript:Sir Prysin
                return@startDialogue
            }
            chatPlayer(neutral, "Yes, although I'm afraid I've lost Silverlight.") // Wiki: Transcript:Sir Prysin
            chatNpc(
                neutral,
                "Yes, news of your carelessness is almost as widespread as knowledge of your victory. " +
                    "Fortunately for you, Silverlight has come back into my possession.", // Wiki: Transcript:Sir Prysin
            )
            val borrow = choice2("Phew, that's a relief.", false, "Is there any chance of me borrowing it again?", true) // Wiki: Transcript:Sir Prysin
            if (!borrow) {
                chatPlayer(neutral, "Phew, that's a relief.") // Wiki: Transcript:Sir Prysin
                return@startDialogue
            }
            chatPlayer(neutral, "Is there any chance of me borrowing it again?") // Wiki: Transcript:Sir Prysin
            chatNpc(
                neutral,
                "I'm not going to give it away that easily again, it's far too important to be treated so " +
                    "disrespectfully. Especially now its powers have increased after your fight with Agrith-Naar!", // Wiki: Transcript:Sir Prysin
            )
            chatNpc(
                neutral,
                "If you wish to make use of Silverlight again, it will cost you 1000 gold pieces. " +
                    "Maybe that will encourage you to look after it.", // Wiki: Transcript:Sir Prysin
            )
            val pay = choice2("No way, it's not worth that much.", false, "Ok, I'll pay.", true) // Wiki: Transcript:Sir Prysin
            if (!pay) {
                chatPlayer(neutral, "No way, it's not worth that much.") // Wiki: Transcript:Sir Prysin
                return@startDialogue
            }
            chatPlayer(neutral, "Ok, I'll pay.") // Wiki: Transcript:Sir Prysin
            when {
                invTotal(inv, DsObjs.coins) < RECLAIM_COINS -> {
                    chatPlayer(neutral, "But I don't have that much money.") // Wiki: Transcript:Sir Prysin
                }
                inv.freeSpace() == 0 -> {
                    chatNpc(neutral, "You don't even have enough free space to carry it. Stop wasing my time!") // Wiki: Transcript:Sir Prysin
                }
                else -> {
                    reclaim = true
                    chatNpc(neutral, "May you make good use of it.") // Wiki: Transcript:Sir Prysin
                }
            }
        }
        if (reclaim && invTotal(inv, DsObjs.coins) >= RECLAIM_COINS && inv.freeSpace() > 0) {
            invDel(inv, DsObjs.coins, RECLAIM_COINS)
            invAdd(inv, DsObjs.darklight, 1)
        }
    }

    private fun ProtectedAccess.owns(obj: ObjType): Boolean =
        invTotal(inv, obj) + invTotal(worn, obj) + invTotal(bank, obj) > 0

    private fun ProtectedAccess.wieldsSilverlight(): Boolean =
        invTotal(worn, DsObjs.silverlight) > 0

    private suspend fun ProtectedAccess.talkRovin(npc: Npc) {
        var gave = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has the key in their inventory:" to {
                            carries(DsObjs.keys[0])
                        },
                        "If the player has the key in their bank:" to { false },
                    ),
                boxes =
                    mapOf(
                        "Captain Rovin hands you a key." to {
                            gave = true
                            false
                        },
                    ),
            )
        val section =
            if (state == STARTED && !carries(DsObjs.keys[0])) {
                "Getting the key from Captain Rovin"
            } else {
                "Talking to Captain Rovin again after obtaining the key"
            }
        runQuestSection(npc, dialogue, section, hooks)
        if (gave) invAddOrDrop(objRepo, DsObjs.keys[0])
    }

    /* The drain */

    private suspend fun ProtectedAccess.searchDrain() {
        val section =
            if (state == STARTED && player.vars[DsVarBits.drain_key] == 0) {
                "Searching the drain near the palace kitchen"
            } else {
                "Searching the drain after washing down the key/outside the quest"
            }
        runQuestSection(null, dialogue, section)
    }

    private suspend fun ProtectedAccess.pourWater() {
        invDel(inv, DsObjs.bucket_water)
        invAdd(inv, DsObjs.bucket)
        if (state == STARTED && player.vars[DsVarBits.drain_key] == 0) {
            // The water is already poured: a closed chat still washes the key down.
            commitOnClose({ VarPlayerIntMapSetter.set(player, DsVarBits.drain_key, IN_MUD) }) {
                runQuestSection(null, dialogue, "Pouring water in the drain")
            }
        } else {
            runQuestSection(null, dialogue, "Pouring more water down the drain")
        }
    }

    private suspend fun ProtectedAccess.takeSewerKey() {
        if (player.vars[DsVarBits.drain_key] != IN_MUD || carries(DsObjs.keys[1])) return
        runQuestSection(null, dialogue, "Picking up the key from the sewers")
        invAddOrDrop(objRepo, DsObjs.keys[1])
        VarPlayerIntMapSetter.set(player, DsVarBits.drain_key, TAKEN)
    }

    /* Wizard Traiborn's bones */

    private suspend fun ProtectedAccess.talkTraiborn(npc: Npc) {
        val given = player.vars[DsVarps.traiborn_bones]
        val key = DsObjs.keys[2]
        var asked = false
        var handed = 0
        val hooks =
            SimpleQuestHooks(
                options = mapOf("I'll get the bones for you." to { asked = true }),
                rewrites = {
                    val left = (BONES_NEEDED - player.vars[DsVarps.traiborn_bones]).coerceAtLeast(0)
                    it.replace("[X]", handed.toString()).replace("[25-X]", left.toString())
                },
            )
        val carried = invTotal(inv, DsObjs.bones)
        val section =
            when {
                state != STARTED -> null
                carries(key) -> "Traiborn after obtaining the key"
                given >= BONES_NEEDED -> "Traiborn after losing the key"
                given == 0 && carried == 0 && !asked -> "Getting the key from Traiborn"
                carried == 0 -> "Returning with no bones to Traiborn"
                given + carried >= BONES_NEEDED -> TRAIBORN_LAST
                else -> "Returning with some bones to Traiborn"
            }
        if (section == null) {
            startDialogue(npc) { chatNpc(neutral, "Ello young thingummywut.") }
            return
        }
        handed = minOf(carried, BONES_NEEDED - given).coerceAtLeast(0)
        if (section.startsWith("Returning with") && handed > 0) {
            invDel(inv, DsObjs.bones, handed)
            VarPlayerIntMapSetter.set(player, DsVarps.traiborn_bones, given + handed)
        }
        runQuestSection(npc, dialogue, section, hooks)
        val total = player.vars[DsVarps.traiborn_bones]
        if (total >= BONES_NEEDED && !carries(key)) invAddOrDrop(objRepo, key)
    }

    /* The stone circle */

    private suspend fun ProtectedAccess.enterCircle() {
        if (state != SWORD || (!carries(DsObjs.silverlight) && !wieldsSilverlight())) return
        val current = demons[player.uid.packed]
        if (current != null && current.isSlotAssigned) return
        if (player.vars[DsVarBits.seen_summoning] == 0) {
            val finished =
                cutscenes.play(this, template = null, returnTo = player.coords) {
                    val delrith = spawn(DsNpcs.delrith, ALTAR)
                    val denath = spawn(DsNpcs.denath, ALTAR.translate(0, -3))
                    for ((index, wizard) in DsNpcs.wizards.withIndex()) {
                        spawn(wizard, WIZARD_SPOTS[index]).faceTile(ALTAR)
                    }
                    denath.faceTile(ALTAR)
                    camMoveTo(CAMERA, height = 700)
                    camLookAt(ALTAR, height = 200)
                    fadeIn()
                    camShake(axis = 1, random = 0, amplitude = 6, rate = 30)
                    delay(3)
                    conversation {
                        runQuestSection(null, dialogue, "The final battle", speakers = speakers)
                    }
                    despawn(delrith)
                    denath.walkTo(ALTAR.translate(0, -10))
                    fadeOut()
                    delay(2)
                }
            if (!finished) return
            VarPlayerIntMapSetter.set(player, DsVarBits.seen_summoning, 1)
        }
        val delrith = Npc(npcTypes[DsNpcs.delrith], ALTAR)
        npcRepo.add(delrith, DEMON_TICKS)
        demons[player.uid.packed] = delrith
        delrith.opPlayer2(player, aiInteractions)
    }

    /**
     * Wiki (Demon Slayer): "The final part takes place in an instance of the Varrock stone circle", so nobody else
     * reaches a player's Delrith. Ours share the circle: another player's hit on him does nothing.
     */
    private fun onlyHisSummoner(npc: Npc, hit: HitBuilder) {
        if (!hit.isFromPlayer) return
        val owner = summonerOf(npc) ?: return
        if (hit.sourceUid != owner) hit.damage = 0
    }

    /** The player whose Delrith [npc] is (a key of [demons]), or null for one nobody summoned. */
    private fun summonerOf(npc: Npc): Int? = demons.entries.firstOrNull { it.value === npc }?.key

    /** Weakened for the player who summoned him (whoever's blow it was); one nobody summoned: for the killer. */
    private fun delrithDown(event: NpcKilledEvent) {
        if (event.npc.type.id != DsNpcs.delrith.id) return
        val owner = summonerOf(event.npc)
        val player = if (owner != null) PlayerUid(owner).resolve(players) ?: return else event.hero
        if (player.questState(DEMON_SLAYER) != SWORD) return
        val weakened = Npc(npcTypes[DsNpcs.weakened], event.npc.coords)
        npcRepo.add(weakened, WEAKENED_TICKS)
        demons[player.uid.packed] = weakened
        player.mes("Delrith is weakened. Now is your chance to banish him!")
    }

    private suspend fun ProtectedAccess.banish(npc: Npc) {
        if (demons[player.uid.packed] != npc || state != SWORD) return
        val spoken = ArrayList<String>()
        repeat(WORDS.size) {
            var word = ""
            startDialogue {
                // authored: incantation menu title, the Wiki records none
                word = choice5(
                    WORDS[0], WORDS[0],
                    WORDS[1], WORDS[1],
                    WORDS[2], WORDS[2],
                    WORDS[3], WORDS[3],
                    WORDS[4], WORDS[4],
                    title = "Select the next word",
                )
            }
            spoken += word
        }
        chant(spoken)
        if (spoken != incantation()) {
            startDialogue { mesbox("The vortex collapses. That was the wrong incantation.") }
            if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
            demons.remove(player.uid.packed)
            val delrith = Npc(npcTypes[DsNpcs.delrith], npc.coords)
            npcRepo.add(delrith, DEMON_TICKS)
            demons[player.uid.packed] = delrith
            delrith.opPlayer2(player, aiInteractions)
            return
        }
        startDialogue {
            mesbox("Delrith is sucked into the vortex...")
            mesbox("...back into the dark dimension from which he came.")
        }
        if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
        demons.remove(player.uid.packed)
        completeQuest(DEMON_SLAYER)
    }

    private suspend fun ProtectedAccess.chant(words: List<String>) {
        for (word in words) {
            say("$word...")
            delay(1)
        }
    }

    companion object {
        const val STARTED = 1
        const val SWORD = 2
        const val COMPLETE = 3
        /** Wiki "Darklight": "reclaimed from Sir Prysin for a cost of 1,000 coins". */
        const val RECLAIM_COINS = 1_000

        private const val PRYSIN_ALL_KEYS = "Returning to Sir Prysin with all the keys"
        private const val TRAIBORN_LAST = "Returning with the last of the bones to Traiborn"
        private const val IN_MUD = 1
        private const val TAKEN = 2
        private const val BONES_NEEDED = 25
        private const val DEMON_TICKS = 500
        private const val WEAKENED_TICKS = 100

        val WORDS = listOf("Carlem", "Aber", "Camerinthum", "Purchai", "Gabindo")
        private val WORD_PLACEHOLDER = Regex("""\[word ([1-5])]""")

        private val ALTAR = CoordGrid(3227, 3369, 0)
        private val CAMERA = CoordGrid(3227, 3361, 0)
        private val WIZARD_SPOTS =
            listOf(
                CoordGrid(3224, 3369, 0),
                CoordGrid(3230, 3369, 0),
                CoordGrid(3227, 3372, 0),
                CoordGrid(3227, 3366, 0),
            )

        val DEMON_SLAYER =
            QuestDef(
                name = "Demon Slayer",
                varbit = { DsVarBits.main },
                complete = COMPLETE,
                questPoints = 3,
                rewards = listOf("Silverlight", "2 antique lamps (1,000 XP each in a combat skill or Prayer)"),
                scrollObj = { DsObjs.silverlight },
            )
    }
}

/** The stone circle south of Varrock where Delrith is summoned (stone table at 3227,3369). */
internal object DelrithCircleArea : MapAreaBuilder() {
    override fun onPackMapTask() {
        area(DsAreas.delrith_circle) {
            polygon(levels = 0..0) {
                vertex(VertexCoord(50, 52, 21, 34))
                vertex(VertexCoord(50, 52, 36, 34))
                vertex(VertexCoord(50, 52, 36, 50))
                vertex(VertexCoord(50, 52, 21, 50))
            }
        }
    }
}

// Every cache ref Demon Slayer uses (re-check after the rev 243 cutover).

internal object DsAreas : AreaReferences() {
    /** Custom map area (32763). */
    val delrith_circle = find("delrith_circle")
}

/** Creates the custom `delrith_circle` area type (the map polygon only places it). */
internal object DsAreaBuilds : AreaBuilder() {
    init {
        build("delrith_circle")
    }
}

internal object DsNpcs : NpcReferences() {
    val aris = find("aris")
    // `sir_prysin_silverlight` (5084) is no multinpc child and never spawns: bind Sir Prysin only.
    val prysins = listOf(find("sir_prysin"))
    val rovin = find("captain_rovin")
    val traiborn = find("traiborn")
    val delrith = find("delrith")
    val weakened = find("delrith_weakened")
    val wally = find("qip_ds_wally")
    val denath = find("qip_ds_dark_wizard_denath")
    val wizards =
        listOf(
            find("qip_ds_young_dark_wizard1"),
            find("qip_ds_young_dark_wizard2"),
            find("qip_ds_young_dark_wizard3"),
            find("qip_ds_young_dark_wizard4"),
        )
}

internal object DsLocs : LocReferences() {
    /* Children of the questdrain multiloc (delrith_drain_key). */
    val drains = listOf(find("qip_ds_questdrain_key"), find("qip_ds_questdrain_nokey"))
    val sewer_key = find("qip_ds_rustykey_mud")
}

internal object DsObjs : ObjReferences() {
    /* Rovin's, the drain's, Traiborn's. */
    val keys =
        listOf(find("silverlight_key_1"), find("silverlight_key_2"), find("silverlight_key_3"))
    val silverlight = find("silverlight")
    val darklight = find("darklight")
    /** Silverlight and its upgrades (any of them owned hides Sir Prysin's reclaim option). */
    val sword_line =
        listOf(silverlight, find("agrith_silverlight_dyed"), darklight, find("arclight"))
    val bones = find("bones")
    val bucket_water = find("bucket_water")
    val bucket = find("bucket_empty")
    val coins = find("coins")
}

internal object DsVarBits : VarBitReferences() {
    val main = find("demonslayer_main")
    val incantation =
        listOf(
            find("delrith_incantation_1"),
            find("delrith_incantation_2"),
            find("delrith_incantation_3"),
            find("delrith_incantation_4"),
            find("delrith_incantation_5"),
        )
    val drain_key = find("delrith_drain_key")
    val silverlight_case = find("delrith_silverlight_case")
    val seen_summoning = find("delrith_seen_summoning_cutscene")
}

internal object DsVarps : VarpReferences() {
    /** Server varp (65776): bones given to Traiborn. */
    val traiborn_bones = find("ds_traiborn_bones")
}

internal object DsVarpBuilds : VarpBuilder() {
    init {
        build("ds_traiborn_bones")
    }
}
