package org.rsmod.content.quests.fairytale2

import jakarta.inject.Inject
import org.rsmod.api.config.constants
import org.rsmod.api.config.refs.stats
import org.rsmod.api.death.NpcKilledEvent
import org.rsmod.api.player.dialogue.Dialogue
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.stat.farmingLvl
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.random.GameRandom
import org.rsmod.api.repo.npc.NpcRepository
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onOpHeldU
import org.rsmod.api.script.onOpLocU
import org.rsmod.api.script.onOpNpc1
import org.rsmod.api.script.onOpNpc3
import org.rsmod.api.script.onOpNpcU
import org.rsmod.api.script.onPlayerLogin
import org.rsmod.api.script.onPlayerLogout
import org.rsmod.api.script.onPlayerSoftTimer
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.other.skillcapes.skillcapeTalk
import org.rsmod.content.quests.fairytale1.FairytaleI.Companion.FAIRYTALE_I
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestDialogueHooks
import org.rsmod.content.quests.framework.QuestDialogueRunner
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.commitOnClose
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.isQuestComplete
import org.rsmod.content.quests.framework.onHeldOpLabel
import org.rsmod.content.quests.framework.onLocOpLabel
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.skills.thieving.ThievingHooks
import org.rsmod.content.travel.fairyrings.FairyRingHooks
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.obj.Obj
import org.rsmod.game.type.loc.LocTypeList
import org.rsmod.game.type.npc.NpcType
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.varbit.VarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Fairytale II - Cure a Queen (OSRS Wiki: the quest page, its Quick guide and Transcript). Cache
 * quest varbit `fairy2_queencure_quest`, end state 100. The stages are the values the cache's
 * multinpcs/multilocs switch on (10/20/30/40/45/50/70/75/80/90/100):
 * - 10 Martin the Master Gardener (Draynor) sends you away until his crops grow: about five
 *   minutes of logged-in time (`playtime`, stored in the server varp `ft2_martin_start`). 20 back
 *   at Martin: "Yes." starts the quest; Fairy Nuff's grotto is ransacked (shelves break, Nuff and
 *   the sleeping Queen are gone, her certificate is on the floor).
 * - 30 the certificate taken. Study it (its back has strange marks) and read the Rune temple
 *   sign south of the Cosmic Altar to decipher them. 40 the Fairy Godfather gives permission to
 *   use the fairy rings (`fairyring_permission`, read by content/travel/fairy-rings) on "Yes,
 *   okay." (or "Oh, okay then." after refusing). The Co-ordinator and Fairy Fixit explain.
 * - The ring sequence AIR, DLR, DJQ, AJS with the certificate (studied + sign read) leads to the
 *   Fairy Resistance Hideout instead of AJS ([FairyRingHooks]); after the quest no certificate is
 *   needed. 45 Fairy Nuff and Fairy Very Wise: get the Queen's secateurs back (the Godfather turns
 *   into his Pick-pocket variant, `fairy_godfather_check` 2). 50 pickpocketed (Thieving 40,
 *   Thieving's own success roll via ThievingHooks; a failure throws you out of Zanaris).
 * - 70 the secateurs given to Nuff: she needs a magic essence. Star flowers grow on the cosmic
 *   plane (CKP, 2-5 minutes after you arrive, Farming 49, the certificate needed until the quest
 *   is done); goraks on DIR drop gorak claws. Herblore's own recipes make the potion (57). 75
 *   Nuff after visiting both planes (optional).
 * - A dose used on the Queen: the scene plays, then the lamp: 100 (no room: 90, talk to her
 *   again; she stands by her stretcher at 80-90). Rewards: 2 QP, 3,500 Herblore, 2,500 Thieving, an antique lamp (2,500 XP, skill 30+),
 *   fairy ring access.
 *
 * Simplified (authored): no grotto cutscene (taking the certificate counts), the Godfather's
 * henchmen don't watch (only the Thieving roll), the contract scroll isn't shown, star flowers
 * grow per player, and the gorak claw drop is certain. Fairy Fixit's shop isn't gated on the
 * quest (generic-shops spawns his trading variant).
 *
 * Ring access migration ([migrateRings]): rings used to open on Fairytale I complete; at login,
 * once per account (`fairy2_varbits_changed`), an account that already had Fairytale I done keeps
 * them (`fairyring_permission` = 1). New accounts get the OSRS behaviour.
 */
class FairytaleII
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val locTypes: LocTypeList,
    private val objTypes: ObjTypeList,
    private val npcRepo: NpcRepository,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
    private val random: GameRandom,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(FairytaleII::class.java, "fairytale_2") }

    private val speakers: Map<String, NpcType> by lazy {
        mapOf(
            "Fairy Very Wise" to Ft2Npcs.advisor,
            "Fairy Nuff" to Ft2Npcs.nuff2,
            "Fairy Queen" to Ft2Npcs.queen2,
            "Fairy Godfather" to Ft2Npcs.godfather,
        )
    }

    /** Progress through the hideout code sequence (codes matched so far), by player uid. */
    private val sequence = HashMap<Int, Int>()

    /** Each player's grown star flower, by player uid. */
    private val flowers = HashMap<Int, Npc>()

    override fun ScriptContext.startup() {
        with(QuestTalk) {
            register(npcTypes, Ft2Npcs.martin, FAIRYTALE_II, wants = { wantsMartin() }) { talkMartin(it) }
            forwardBase(npcTypes, Ft2Npcs.godfather_multi, Ft2Npcs.godfather)
            register(npcTypes, Ft2Npcs.godfather, FAIRYTALE_II, wants = { state in GROTTO until COMPLETE }) {
                talkGodfather(it)
            }
            register(npcTypes, Ft2Npcs.coordinator, FAIRYTALE_II, wants = { wantsCoordinator() }) {
                talkCoordinator(it)
            }
            register(npcTypes, Ft2Npcs.fixit, FAIRYTALE_II, wants = { state in PERMISSION until COMPLETE }) {
                runQuestSection(it, dialogue, "Fairy Fixit")
            }
            register(npcTypes, Ft2Npcs.nuff, FAIRYTALE_II, wants = { wantsNuff() }) { talkNuff(it) }
            forwardBase(npcTypes, Ft2Npcs.advisor_multi, Ft2Npcs.advisor)
            forwardBase(npcTypes, Ft2Npcs.advisor_multi2, Ft2Npcs.advisor)
            register(npcTypes, Ft2Npcs.advisor, FAIRYTALE_II, wants = { state >= MET_NUFF }) { talkAdvisor(it) }
            forwardBase(npcTypes, Ft2Npcs.queen_multi2, Ft2Npcs.queen2)
            forwardBase(npcTypes, Ft2Npcs.queen_multi3, Ft2Npcs.queen2)
            register(npcTypes, Ft2Npcs.queen2, FAIRYTALE_II, wants = { state >= COMPLETE && player.vars[Ft2VarBits.reward_given] == 0 }) {
                talkQueen(it)
            }
            forwardBase(npcTypes, Ft2Npcs.fairy_multi, Ft2Npcs.fairy)
            default(npcTypes, Ft2Npcs.fairy) { runQuestSection(it, dialogue, "Talking to the fairies") }
            default(npcTypes, Ft2Npcs.cosmic_being) { talkCosmicBeing(it) }
        }

        // Martin's crops and the grotto.
        onLocOpLabel(locTypes, Ft2Locs.cert_floor, "Take") { takeCertificate() }
        for (shelf in Ft2Locs.shelves) onLocOpLabel(locTypes, shelf, "Search") { searchShelves() }
        onHeldOpLabel(objTypes, Ft2Objs.certificate, "Read") { ifOpenMainModal(Ft2Interfaces.certificate) }
        onHeldOpLabel(objTypes, Ft2Objs.certificate, "Study") { studyCertificate() }
        onLocOpLabel(locTypes, Ft2Locs.sign, "Read") { readSign() }

        // The certificate shown to the Zanaris folk.
        for (godfather in listOf(Ft2Npcs.godfather_multi, Ft2Npcs.godfather, Ft2Npcs.godfather2)) {
            onOpNpcU(godfather, Ft2Objs.certificate) { showCertificate(it.npc, "Fairy Godfather") }
        }
        onOpNpcU(Ft2Npcs.chef, Ft2Objs.certificate) { showCertificate(it.npc, "Fairy chef") }
        onOpNpcU(Ft2Npcs.gatekeeper, Ft2Objs.certificate) { showCertificate(it.npc, "Gatekeeper") }
        onOpNpcU(Ft2Npcs.coordinator, Ft2Objs.certificate) { showCertificate(it.npc, "Co-ordinator (2)") }
        onOpNpcU(Ft2Npcs.nuff, Ft2Objs.certificate) { showCertificate(it.npc, "Fairy Nuff") }
        // B2-12: Zanaris's cows and sheep (Wiki: "Any Zanaris cow but the dairy cow"; the dairy cow
        // is a loc, so every fairy_cow npc answers).
        onOpNpcU(Ft2Npcs.fairy_cow, Ft2Objs.certificate) { showCertificate(it.npc, "Any Zanaris cow but the dairy cow") }
        for (sheep in Ft2Npcs.sheep) onOpNpcU(sheep, Ft2Objs.certificate) { showCertificate(it.npc, "Sheep") }

        // The secateurs.
        onOpNpc3(Ft2Npcs.godfather_multi) { pickpocket(it.npc) }
        onOpNpc3(Ft2Npcs.godfather2) { pickpocket(it.npc) }

        // The fairy rings: the hideout sequence and the two planes.
        FairyRingHooks.register("fairytale2") { access, code, destination -> access.dialled(code, destination) }
        onPlayerSoftTimer(Ft2Timers.starflower) { growStarflower(player) }
        onOpNpc1(Ft2Npcs.starflower) { pickStarflower(it.npc) }
        onEvent<NpcKilledEvent> { gorakKilled(this) }

        // The cure.
        for (stretcher in listOf(Ft2Locs.stretcher_queen, Ft2Locs.stretcher_queen2)) {
            for (dose in ESSENCE) onOpLocU(stretcher, dose()) { useEssence(dose()) }
        }

        onPlayerLogin { migrateRings(player) }
        onPlayerLogout {
            sequence.remove(player.uid.packed)
            flowers.remove(player.uid.packed)?.let { if (it.isSlotAssigned) npcRepo.del(it, Int.MAX_VALUE) }
        }
    }

    /* State */

    private val ProtectedAccess.state: Int
        get() = player.questState(FAIRYTALE_II)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(FAIRYTALE_II, value)
    }

    private fun ProtectedAccess.bit(varbit: VarBitType): Boolean = player.vars[varbit] != 0

    private fun ProtectedAccess.setBit(varbit: VarBitType, value: Int = 1) {
        VarPlayerIntMapSetter.set(player, varbit, value)
    }

    private fun ProtectedAccess.flag(bit: Int): Boolean = (player.vars[Ft2Varps.flags] and (1 shl bit)) != 0

    private fun ProtectedAccess.setFlag(bit: Int) {
        VarPlayerIntMapSetter.set(player, Ft2Varps.flags, player.vars[Ft2Varps.flags] or (1 shl bit))
    }

    private fun ProtectedAccess.deciphered(): Boolean = bit(Ft2VarBits.cert_studied) && bit(Ft2VarBits.sign_read)

    private fun ProtectedAccess.carriesEssence(): Boolean = ESSENCE.any { carries(it()) }

    /* Martin */

    private fun ProtectedAccess.wantsMartin(): Boolean = player.isQuestComplete(FAIRYTALE_I) && state < COMPLETE

    private fun ProtectedAccess.cropsGrown(): Boolean =
        player.vars[Ft2Varps.playtime] - player.vars[Ft2Varps.martin_start] >= CROP_TICKS

    private suspend fun ProtectedAccess.talkMartin(npc: Npc) {
        when {
            state == 0 -> {
                var asked = false
                val hooks = martinHooks(mapOf(QUEST_OPTION to { asked = true }))
                commitOnClose({ if (asked && state == 0) sendAway() }) {
                    runQuestSection(npc, dialogue, "Talking to Martin", hooks)
                }
            }
            state == SENT_AWAY && !cropsGrown() ->
                runQuestSection(npc, dialogue, "Talking to Martin before 5 minutes have passed", martinHooks())
            state == SENT_AWAY -> {
                var agreed = false
                val hooks = martinHooks(mapOf("Yes." to { agreed = true }))
                commitOnClose({ if (agreed && state == SENT_AWAY) start() }) {
                    runQuestSection(npc, dialogue, "Talking to Martin after 5 minutes have passed", hooks)
                }
            }
            else -> runQuestSection(npc, dialogue, "Talking to Martin again after starting the quest")
        }
    }

    /** Martin's standard menu: his skillcape (content/other/skillcapes) or the quest. */
    private fun martinHooks(options: Map<String, () -> Unit> = emptyMap()): QuestDialogueHooks =
        object : QuestDialogueHooks {
            override suspend fun Dialogue.onOption(label: String) {
                if (label == CAPE_OPTION) skillcapeTalk(stats.farming)
                options[label]?.invoke()
            }
        }

    private fun ProtectedAccess.sendAway() {
        VarPlayerIntMapSetter.set(player, Ft2Varps.martin_start, player.vars[Ft2Varps.playtime])
        setState(SENT_AWAY)
    }

    /** "Yes.": Fairy Nuff's grotto is ransacked; she and the sleeping Queen are gone. */
    private fun ProtectedAccess.start() {
        setBit(Ft2VarBits.queen_check, 0)
        // Fairytale I shows the Godfather in his throne room (fairy_godfather_check 1); keep him there.
        if (player.vars[Ft2VarBits.godfather_check] == 0) setBit(Ft2VarBits.godfather_check, 1)
        setBit(Ft2VarBits.nuff_hidden)
        setBit(Ft2VarBits.cert_taken, CERT_ON_FLOOR)
        setState(STARTED)
    }

    /* The grotto, the certificate and the sign */

    private suspend fun ProtectedAccess.takeCertificate() {
        if (player.vars[Ft2VarBits.cert_taken] != CERT_ON_FLOOR) return
        if (inv.freeSpace() == 0) {
            // authored: the transcript has no full-inventory line for the floor certificate
            mes("You don't have enough inventory space to take that.")
            return
        }
        invAdd(inv, Ft2Objs.certificate)
        setBit(Ft2VarBits.cert_taken, CERT_TAKEN)
        setBit(Ft2VarBits.grotto_seen)
        if (state == STARTED) setState(GROTTO)
    }

    private suspend fun ProtectedAccess.searchShelves() {
        val lost = state in GROTTO until COMPLETE && !carries(Ft2Objs.certificate)
        val room = inv.freeSpace() > 0
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Searching the wrong shelves:" to { !lost },
                        "Searching the right shelves with a free inventory space:" to { lost && room },
                        "Searching the right shelves without a free inventory space:" to { lost && !room },
                    ),
                boxes =
                    mapOf(
                        "Hidden inside a vial you find a copy of Fairy Nuff's certificate." to {
                            invAdd(inv, Ft2Objs.certificate)
                            false
                        }
                    ),
            )
        runQuestSection(null, dialogue, "Searching for Fairy Nuff's certificate", hooks)
    }

    private fun ProtectedAccess.studyCertificate() {
        setBit(Ft2VarBits.cert_studied)
        ifOpenMainModal(Ft2Interfaces.certificate_back)
    }

    private fun ProtectedAccess.readSign() {
        if (state in GROTTO until COMPLETE) setBit(Ft2VarBits.sign_read)
        ifOpenMainModal(Ft2Interfaces.sign)
    }

    /** The Wiki's "Using the certificate on various NPCs" (Fairy chef: the sign's hint). */
    private suspend fun ProtectedAccess.showCertificate(npc: Npc, section: String) {
        val studied = bit(Ft2VarBits.cert_studied)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Before studying the certificate:" to { !studied },
                        "After studying the certificate:" to { studied },
                    )
            )
        runQuestSection(npc, dialogue, section, hooks)
        if (section == "Fairy chef" && studied) setBit(Ft2VarBits.chef_chat)
    }

    /* Zanaris: the Godfather, the Co-ordinator */

    private suspend fun ProtectedAccess.talkGodfather(npc: Npc) {
        when {
            state >= PERMISSION ->
                runQuestSection(
                    npc,
                    dialogue,
                    "Talking to the Fairy Godfather after getting permission to use the fairy rings",
                )
            flag(FLAG_REFUSED) -> {
                var agreed = false
                val hooks = SimpleQuestHooks(options = mapOf("Oh, okay then." to { agreed = true }))
                commitOnClose({ if (agreed) grantRings() }) {
                    runQuestSection(npc, dialogue, "Talking to Fairy Godfather again after denying his request", hooks)
                }
            }
            else -> {
                var agreed = false
                val hooks =
                    SimpleQuestHooks(
                        conditions = mapOf("With Fairy Nuff's certificate:" to { carries(Ft2Objs.certificate) }),
                        options =
                            mapOf(
                                "Yes, okay." to { agreed = true },
                                "No, I'll rescue her myself." to { setFlag(FLAG_REFUSED) },
                            ),
                    )
                commitOnClose({ if (agreed) grantRings() }) {
                    runQuestSection(npc, dialogue, "Talking to the Fairy Godfather", hooks)
                }
            }
        }
    }

    /** The Godfather's "you may use-a da fairyreengs": content/travel/fairy-rings opens. */
    private fun ProtectedAccess.grantRings() {
        setBit(Ft2VarBits.permission)
        if (state < PERMISSION) setState(PERMISSION)
    }

    private fun ProtectedAccess.wantsCoordinator(): Boolean =
        state in GROTTO until COMPLETE && (state >= PERMISSION || carries(Ft2Objs.certificate))

    private suspend fun ProtectedAccess.talkCoordinator(npc: Npc) {
        val studied = bit(Ft2VarBits.cert_studied)
        val certHooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "Before studying the certificate:" to { !studied },
                        "After studying the certificate:" to { studied },
                    )
            )
        val permitted = state >= PERMISSION
        val carrying = carries(Ft2Objs.certificate)
        val hooks =
            object : QuestDialogueHooks {
                override fun visible(label: String): Boolean =
                    when (label) {
                        "Fairy Nuff's certificate." -> carrying
                        "The fairy rings." -> permitted
                        else -> true
                    }

                override suspend fun Dialogue.onOption(label: String) {
                    if (label == "The fairy rings." && permitted) setBit(Ft2VarBits.ring_use)
                }

                override suspend fun Dialogue.onAction(tag: String) {
                    // "below": the certificate's own section (shown to the Co-ordinator).
                    if (tag == "below") {
                        QuestDialogueRunner(certHooks, speakers).run(this, dialogue.section("Co-ordinator (2)"))
                    }
                }

                override fun takesOver(tag: String): Boolean = tag == "below"
            }
        runQuestSection(npc, dialogue, "Co-ordinator", hooks)
    }

    /* The hideout */

    /** The hideout's Fairy Nuff (her grotto spawn is a multinpc that hides from 20). */
    private fun ProtectedAccess.wantsNuff(): Boolean = state in PERMISSION until COMPLETE

    private suspend fun ProtectedAccess.talkNuff(npc: Npc) {
        when {
            state == PERMISSION -> {
                var heard = false
                val hooks =
                    SimpleQuestHooks(
                        actions = emptyMap(),
                        boxes = mapOf("You see a fairy approaching ..." to { heard = true; false }),
                    )
                commitOnClose({ if (heard) metNuff() }) {
                    runQuestSection(npc, dialogue, "Talking to Fairy Nuff", hooks, speakers)
                }
            }
            state in MET_NUFF..SECATEURS && carries(Ft2Objs.secateurs) -> {
                var given = false
                val hooks =
                    SimpleQuestHooks(
                        boxes =
                            mapOf(
                                "You hand fairy Nuff the Queen's enchanted secateurs." to {
                                    if (carries(Ft2Objs.secateurs)) {
                                        invDel(inv, Ft2Objs.secateurs)
                                        given = true
                                    }
                                    false
                                }
                            )
                    )
                commitOnClose({ if (given) setState(SECATEURS_GIVEN) }) {
                    runQuestSection(npc, dialogue, "Bringing Fairy Nuff the secateurs", hooks)
                }
            }
            state == SECATEURS -> runQuestSection(npc, dialogue, "Returning to Fairy Nuff after losing the secateurs")
            state == MET_NUFF -> runQuestSection(npc, dialogue, "Talking to Fairy Nuff again")
            state == SECATEURS_GIVEN && bit(Ft2VarBits.cosmic_plane) && bit(Ft2VarBits.gorak_plane) &&
                !carriesEssence() -> {
                runQuestSection(npc, dialogue, "Talking to Fairy Nuff after visiting the Cosmic Plane and Gorak Plane")
                if (state == SECATEURS_GIVEN) setState(INGREDIENTS)
            }
            else -> {
                val essence = carriesEssence()
                val unf = carries(Ft2Objs.essence_unf)
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "With no potion:" to { !essence && !unf },
                                "After making an unfinished magic essence potion:" to { !essence && unf },
                                "With a magic essence potion:" to { essence },
                            )
                    )
                runQuestSection(npc, dialogue, "Talking to Fairy Nuff again (2)", hooks)
            }
        }
    }

    /** Nuff and Fairy Very Wise want the secateurs: orks in Zanaris, the Godfather's Pick-pocket. */
    private fun ProtectedAccess.metNuff() {
        if (state != PERMISSION) return
        setBit(Ft2VarBits.godfather_check, GODFATHER_PICKPOCKET)
        setState(MET_NUFF)
    }

    private suspend fun ProtectedAccess.talkAdvisor(npc: Npc) {
        val section =
            if (state >= COMPLETE) "Talking to Fairy Very Wise after curing the queen"
            else "Talking to Fairy Very Wise again"
        runQuestSection(npc, dialogue, section)
    }

    /* The Godfather's pockets */

    private suspend fun ProtectedAccess.pickpocket(npc: Npc) {
        if (state !in MET_NUFF..SECATEURS) {
            // authored: the Godfather has nothing for you outside the quest's secateurs step
            mes("You can't find anything worth taking from the Godfather.")
            return
        }
        // Wiki: Thieving 40, not boostable.
        if (statBase(stats.thieving) < THIEVING_LEVEL) {
            // authored: the standard Thieving level message
            mes("You need a Thieving level of $THIEVING_LEVEL to pick the Godfather's pocket.")
            return
        }
        mes("You attempt to pickpocket the Fairy Godfather.")
        when {
            carries(Ft2Objs.secateurs) ->
                mesbox(
                    "You already have the Queen's secateurs. You don't need to risk getting caught " +
                        "in the Godfather's pockets again."
                )
            inv.freeSpace() == 0 -> mes("You don't have space to carry the secateurs")
            with(ThievingHooks) { thievingRoll(PICKPOCKET_LOW, PICKPOCKET_HIGH) } -> {
                invAdd(inv, Ft2Objs.secateurs)
                statAdvance(stats.thieving, PICKPOCKET_XP * xpMods.get(player, stats.thieving))
                if (state == MET_NUFF) setState(SECATEURS)
                objbox(Ft2Objs.secateurs, "You pick-pocket the Fairy Godfather and get the Queen's enchanted secateurs!")
            }
            else -> {
                npc.say("Rocco, teach-a thees thief a lesson!")
                telejump(THROWN_OUT)
                mesbox("You slowly wake up in an unknown place.")
            }
        }
    }

    /* The fairy rings */

    private fun ProtectedAccess.dialled(code: String, destination: CoordGrid?): CoordGrid? {
        val uid = player.uid.packed
        val matched = sequence[uid] ?: 0
        val next =
            when (code) {
                HIDEOUT_SEQUENCE[matched] -> matched + 1
                HIDEOUT_SEQUENCE[0] -> 1
                else -> 0
            }
        if (next < HIDEOUT_SEQUENCE.size) {
            sequence[uid] = next
            if (destination != null) arrivingAt(code)
            return null
        }
        sequence.remove(uid)
        if (state >= COMPLETE) return HIDEOUT
        if (state < PERMISSION) return null
        if (!carries(Ft2Objs.certificate)) {
            mes("Maybe you should bring that certificate with you.")
            return null
        }
        if (!deciphered()) {
            // wiki: Fairytale II - Cure a Queen (walkthrough: the sign was skipped)
            mes("Maybe you need to investigate further first..")
            return null
        }
        return HIDEOUT
    }

    private fun ProtectedAccess.arrivingAt(code: String) {
        when (code) {
            COSMIC_CODE -> {
                setBit(Ft2VarBits.cosmic_plane)
                if (flowers[player.uid.packed]?.isSlotAssigned != true) {
                    player.softTimer(Ft2Timers.starflower, random.of(GROW_MIN_TICKS, GROW_MAX_TICKS))
                }
            }
            GORAK_CODE -> setBit(Ft2VarBits.gorak_plane)
        }
    }

    /** A star flower grows near the ring for the player still on the cosmic plane. */
    private fun growStarflower(player: Player) {
        player.clearSoftTimer(Ft2Timers.starflower)
        val coords = player.coords
        if (coords.level != COSMIC_LEVEL || coords.chebyshevDistance(COSMIC_RING) > COSMIC_RADIUS) return
        val current = flowers[player.uid.packed]
        if (current != null && current.isSlotAssigned) return
        val flower = Npc(npcTypes[Ft2Npcs.starflower], STARFLOWER_SPOT)
        npcRepo.add(flower, STARFLOWER_TICKS)
        flowers[player.uid.packed] = flower
    }

    private fun ProtectedAccess.pickStarflower(npc: Npc) {
        if (player.farmingLvl < FARMING_LEVEL) {
            // authored: the Wiki gives the level (49 Farming), not the message
            mes("You need a Farming level of $FARMING_LEVEL to pick the star flower.")
            return
        }
        val inQuest = state < COMPLETE
        if (inQuest && !carries(Ft2Objs.certificate)) {
            // authored: the Wiki says the certificate is needed, not what you see without it
            mes("The star flower fades away as you reach for it.")
            return
        }
        if (inQuest && carries(Ft2Objs.star_flower)) {
            // wiki: Star flower
            mes("You already have a Star flower, you don't need another one.")
            return
        }
        if (inv.freeSpace() == 0) {
            // authored: the standard full-inventory message
            mes("You don't have enough inventory space to pick that.")
            return
        }
        invAdd(inv, Ft2Objs.star_flower)
        // authored: the transcript has no message for picking the flower
        mes("You pick a star flower.")
        if (npc.isSlotAssigned) npcRepo.del(npc, Int.MAX_VALUE)
        flowers.remove(player.uid.packed)
    }

    /** Goraks drop their claws (the Wiki: a common drop; certain here, authored). */
    private fun gorakKilled(event: NpcKilledEvent) {
        if (event.npc.type.id != Ft2Npcs.gorak.id) return
        val player = event.hero
        if (player.questState(FAIRYTALE_II) >= SECATEURS_GIVEN) {
            VarPlayerIntMapSetter.set(player, Ft2VarBits.gorak_killed, 1)
        }
        val drop = Obj.fromOwner(player, event.npc.coords, Ft2Objs.gorak_claws, 1)
        objRepo.add(drop, constants.lootdrop_duration)
    }

    private suspend fun ProtectedAccess.talkCosmicBeing(npc: Npc) {
        val hooks =
            object : QuestDialogueHooks {
                override suspend fun Dialogue.onOption(label: String) {
                    when (label) {
                        // Authored lines: the Wiki leaves these options blank.
                        "I'm just looking around, thanks." -> chatPlayer(neutral, "I'm just looking around, thanks.")
                        "Who are you?" -> {
                            chatPlayer(neutral, "Who are you?")
                            chatNpc(neutral, "I am a being of this plane, as old as the stars that light it.")
                        }
                    }
                }
            }
        runQuestSection(npc, dialogue, "Talking to the Cosmic Being", hooks)
    }

    /* The cure */

    private suspend fun ProtectedAccess.useEssence(dose: ObjType) {
        if (state in MET_NUFF until SECATEURS_GIVEN) {
            // Wiki: without the secateurs given back the dose is lost and she sleeps on.
            drinkDose(dose)
            // authored: the Wiki gives the outcome, not the message
            mes("The potion has no effect on the sleeping queen.")
            return
        }
        if (state in SECATEURS_GIVEN until COMPLETE) cureScene(dose)
    }

    private fun ProtectedAccess.drinkDose(dose: ObjType) {
        if (!carries(dose)) return
        val index = ESSENCE.indexOfFirst { it().id == dose.id }
        invDel(inv, dose)
        invAdd(inv, if (index == ESSENCE.lastIndex) Ft2Objs.vial else ESSENCE[index + 1]())
    }

    private suspend fun ProtectedAccess.talkQueen(npc: Npc) {
        // authored: the transcript only records the lamp on the first try
        startDialogue(npc) { chatNpc(neutral, "Ah, ${player.displayName}. Do you have room for my thanks now?") }
        giveLamp()
    }

    /**
     * The Queen wakes. The dose and the outcome commit together at the lamp (or at "no room"):
     * a scene closed before then leaves the dose and the stage as they were (authored: in OSRS the
     * dose goes as the scene starts), so using the potion again replays it.
     */
    private suspend fun ProtectedAccess.cureScene(dose: ObjType) {
        var lamp = false
        var noRoom = false
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has no room in their inventory:" to {
                            (inv.freeSpace() == 0).also { if (it) noRoom = true }
                        },
                        "With free inventory space:" to { inv.freeSpace() > 0 },
                    ),
                boxes =
                    mapOf(
                        "The Fairy Queen gives you an XP lamp." to {
                            lamp = true
                            false
                        }
                    ),
            )
        val commit: ProtectedAccess.() -> Unit = {
            if ((lamp || noRoom) && state in SECATEURS_GIVEN until COMPLETE && carries(dose)) {
                drinkDose(dose)
                // QH sync / cache endstate 90: curing completes the quest; the lamp follows
                // (fairy2_rewardgiven), now or when there's room.
                cured()
                if (lamp) giveLamp()
            }
        }
        commitOnClose(commit) {
            runQuestSection(null, dialogue, "After using the magic essence potion on the Fairy Queen", hooks, speakers)
        }
    }

    private fun ProtectedAccess.giveLamp() {
        if (player.vars[Ft2VarBits.reward_given] != 0) return
        if (inv.freeSpace() == 0) {
            // authored: still no room for the lamp
            mes("You don't have enough inventory space for the lamp.")
            return
        }
        invAdd(inv, Ft2Objs.lamp)
        setBit(Ft2VarBits.reward_given)
    }

    /** The Queen cured: the quest completes (cache endstate 90) with its XP; the lamp is separate. */
    private fun ProtectedAccess.cured() {
        if (state >= COMPLETE) return
        statAdvance(stats.herblore, HERBLORE_XP * xpMods.get(player, stats.herblore))
        statAdvance(stats.thieving, THIEVING_XP * xpMods.get(player, stats.thieving))
        completeQuest(FAIRYTALE_II)
    }

    companion object {
        const val SENT_AWAY = 10
        const val STARTED = 20
        const val GROTTO = 30
        const val PERMISSION = 40
        const val MET_NUFF = 45
        const val SECATEURS = 50
        // Quest Helper's values (QH sync): 65 talk to Nuff after the secateurs, 70-73 the star flower,
        // the gorak claw and the essence, 75-80 the Queen.
        const val SECATEURS_GIVEN = 65
        const val INGREDIENTS = 70

        // Cache endstate (dbtable quest col 19) 90: the Queen cured; the lamp is fairy2_rewardgiven.
        const val COMPLETE = 90


        /** ft2_flags bits. */
        private const val FLAG_REFUSED = 0

        /** Martin's crops: "approximately five and a half minutes of logged in time" (ticks). */
        const val CROP_TICKS = 500
        private const val CERT_ON_FLOOR = 1
        private const val CERT_TAKEN = 2
        private const val GODFATHER_PICKPOCKET = 2
        private const val THIEVING_LEVEL = 40
        private const val FARMING_LEVEL = 49
        private const val PICKPOCKET_XP = 47.0
        /** authored: the Wiki gives no success chart for the Godfather (40: ~75%, 99: certain). */
        private const val PICKPOCKET_LOW = 150
        private const val PICKPOCKET_HIGH = 255
        private const val HERBLORE_XP = 3500.0
        private const val THIEVING_XP = 2500.0
        private const val QUEST_OPTION = "Ask about the quest."
        private const val CAPE_OPTION = "Ask about the Skillcape of Farming."

        val HIDEOUT_SEQUENCE = listOf("AIR", "DLR", "DJQ", "AJS")
        private const val COSMIC_CODE = "CKP"
        private const val GORAK_CODE = "DIR"

        /** The Fairy Resistance Hideout's fairy ring (map loc fairyring_minorhub). */
        val HIDEOUT = CoordGrid(2328, 4426, 0)
        /** authored: where a failed pickpocket throws you (outside Zanaris, the Lumbridge Swamp shed). */
        private val THROWN_OUT = CoordGrid(3202, 3169, 0)

        /**
         * The cosmic plane's ring (CKP; level 0 as the fairyring dbtable says, the map stores the plane
         * on a bridged level 1) and the star flower's tile; 2-5 minutes to grow (Wiki).
         */
        private val COSMIC_RING = CoordGrid(2075, 4848, 0)
        private const val COSMIC_LEVEL = 0
        private const val COSMIC_RADIUS = 32
        val STARFLOWER_SPOT = CoordGrid(2074, 4846, 0)
        private const val GROW_MIN_TICKS = 200
        private const val GROW_MAX_TICKS = 500
        private const val STARFLOWER_TICKS = 300

        private val ESSENCE: List<() -> ObjType> =
            listOf({ Ft2Objs.essence4 }, { Ft2Objs.essence3 }, { Ft2Objs.essence2 }, { Ft2Objs.essence1 })

        val FAIRYTALE_II =
            QuestDef(
                name = "Fairytale II - Cure a Queen",
                varbit = { Ft2VarBits.quest },
                complete = COMPLETE,
                questPoints = 2,
                rewards =
                    listOf(
                        "3,500 Herblore XP",
                        "2,500 Thieving XP",
                        "An antique lamp",
                        "Access to the fairy rings",
                    ),
                scrollObj = { Ft2Objs.essence3 },
                listRow = "quest_fairytale2",
            )

        /**
         * One-time (2026-11-29) ring-access migration: before Fairytale II was built the rings
         * opened on Fairytale I complete, so an account that already had it done keeps the rings.
         * Runs once per account; a new account is marked on its first login (no grant).
         */
        fun migrateRings(player: Player) {
            if (player.vars[Ft2VarBits.migrated] != 0) return
            if (player.vars[Ft2VarBits.ft1_quest] >= FAIRYTALE_I.complete && player.vars[Ft2VarBits.permission] == 0) {
                VarPlayerIntMapSetter.set(player, Ft2VarBits.permission, 1)
            }
            VarPlayerIntMapSetter.set(player, Ft2VarBits.migrated, 1)
        }
    }
}
