package org.rsmod.content.quests.ratcatchers

import jakarta.inject.Inject
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.script.onIfModalButton
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.npc.NpcReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.varbit.VarBitReferences
import org.rsmod.content.other.pets.PetFormObjs
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestRewards
import org.rsmod.content.quests.framework.QuestTalk
import org.rsmod.content.quests.framework.SimpleQuestHooks
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.ratcatchers.Ratcatchers.Companion.COMPLETE
import org.rsmod.content.quests.ratcatchers.Ratcatchers.Companion.RATCATCHERS
import org.rsmod.content.quests.thefeud.TheFeud
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.npc.NpcTypeList
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Ratcatchers part 5: Port Sarim (OSRS Wiki walkthrough and Transcript:Ratcatchers; Quest Helper
 * RatCatchers stages 105-125 and RatCharming).
 *
 * - The Face sends you down to Felkrash (110: rid the port of every rat at once). Goading The Face
 *   ("I just don't think Felkrash was that impressive.") lets slip the magic flute (115).
 * - A coin in Ali the snake charmer's money pot (The Feud's pot, via [TheFeud.coinInPotHooks])
 *   starts the animal-charming talk: offering money, then walking away slowly and stopping, buys
 *   the lesson for 100 coins (50 with the ring of Charos (a) worn). Ali gives the music scroll and
 *   a snake charm unless you already own one (120). Lost gear is replaced for free.
 * - The snake charm's Play opens the flute (ratcatcher_flute): one note per page, a fingering per
 *   hole button (Quest Helper's per-button note values), Raise an Octave for the fifth note, and
 *   PLAY. The tune is D, G, E, F#, D (raised), B, C#, A; played within [DOCKS_RANGE] of the rat
 *   pits' manhole (Quest Helper's tile; Wiki "stand on the docks") it drowns the rats (125).
 * - Felkrash finishes the quest; an overgrown cat carried then is trained into a wily cat.
 *
 * Authored: the docks radius, the C button's fingering (0; Quest Helper never presses it), the cat
 * name in Felkrash's line ("Cat"), and the not-enough-coins message.
 */
class RatcatchersFelkrash
@Inject
constructor(
    private val npcTypes: NpcTypeList,
    private val objTypes: ObjTypeList,
    private val objRepo: ObjRepository,
    private val xpMods: XpModifiers,
) : PluginScript() {
    private val dialogue by lazy { QuestDialogue.load(Ratcatchers::class.java, "ratcatchers") }

    override fun ScriptContext.startup() {
        QuestRewards.register(RATCATCHERS) {
            statAdvance(stats.thieving, REWARD_XP * xpMods.get(player, stats.thieving))
        }
        with(QuestTalk) {
            register(npcTypes, RfkNpcs.face, RATCATCHERS, wants = { state in SENT_TO_FACE..RATS_CHARMED }) { talkFace(it) }
            register(npcTypes, RfkNpcs.felkrash, RATCATCHERS, wants = { state in SENT_TO_FACE..RATS_CHARMED }) {
                talkFelkrash(it)
            }
        }
        TheFeud.coinInPotHooks["ratcatchers"] = { access -> access.coinInPot() }
        onOpHeld1(RfkObjs.snake_charm) { playCharm() }
        onOpHeld1(RfkObjs.music) { ifOpenMainModal(RfkInterfaces.music) }
        for ((i, hole) in RfkComponents.holes.withIndex()) onIfModalButton(hole) { finger(HOLE_NOTES[i]) }
        for ((i, note) in RfkComponents.notes.withIndex()) onIfModalButton(note) { finger(NAMED_NOTES[i]) }
        onIfModalButton(RfkComponents.octave) { toggleOctave() }
        for (c in RfkComponents.next) onIfModalButton(c) { turnPage(+1) }
        for (c in RfkComponents.prev) onIfModalButton(c) { turnPage(-1) }
        onIfModalButton(RfkComponents.play) { playTune() }
    }

    private val ProtectedAccess.state: Int
        get() = player.questState(RATCATCHERS)

    private fun ProtectedAccess.setState(value: Int) {
        player.setQuestState(RATCATCHERS, value)
    }

    /* The Face and Felkrash */

    private suspend fun ProtectedAccess.talkFace(npc: Npc) {
        when (state) {
            SENT_TO_FACE -> runQuestSection(npc, dialogue, "The Face")
            PORT_TASK_SET -> {
                var told = false
                val hooks =
                    SimpleQuestHooks(options = mapOf("I just don't think Felkrash was that impressive." to { told = true }))
                runQuestSection(npc, dialogue, "Returning to The Face for ideas", hooks, speakers())
                if (told && state == PORT_TASK_SET) setState(STORY_HEARD)
            }
            STORY_HEARD,
            CHARM_LEARNT -> runQuestSection(npc, dialogue, "After hearing the story")
            RATS_CHARMED -> runQuestSection(npc, dialogue, "Talking to The Face after charming the rats")
        }
    }

    private suspend fun ProtectedAccess.talkFelkrash(npc: Npc) {
        when (state) {
            SENT_TO_FACE -> {
                runQuestSection(npc, dialogue, "Meeting Felkrash")
                if (state == SENT_TO_FACE) setState(PORT_TASK_SET)
            }
            PORT_TASK_SET -> runQuestSection(npc, dialogue, "Speaking with Felkrash again before ridding the port of rats")
            STORY_HEARD,
            CHARM_LEARNT -> runQuestSection(npc, dialogue, "Speaking to Felkrash after hearing The Face's story")
            RATS_CHARMED -> {
                val overgrown = overgrownCat()
                val hooks =
                    SimpleQuestHooks(
                        conditions =
                            mapOf(
                                "If the player does not have an overgrown cat:" to { overgrown == null },
                                "If the player has an overgrown cat:" to { overgrown != null },
                            ),
                        rewrites = { it.replace("[Cat name]", CAT_NAME) },
                    )
                runQuestSection(npc, dialogue, "Returning to Felkrash", hooks)
                if (state != RATS_CHARMED) return
                if (overgrown != null && overgrown.first in inv) {
                    invDel(inv, overgrown.first, 1)
                    // inline-rewards: allow the carried overgrown cat becomes a wily cat (a form change, not a reward)
                    invAdd(inv, overgrown.second, 1)
                }
                completeQuest(RATCATCHERS)
            }
        }
    }

    /** A carried overgrown cat and the wily cat of its colour (pet_forms.tsv names). */
    private fun ProtectedAccess.overgrownCat() =
        PetFormObjs.byName.entries
            .filter { it.key.startsWith(OVERGROWN) && it.value in inv }
            .firstNotNullOfOrNull { (name, obj) ->
                PetFormObjs.byName[WILY + name.removePrefix(OVERGROWN)]?.let { obj to it }
            }

    private fun speakers() = mapOf("Bellemorde" to npcTypes[RfkNpcs.bellemorde])

    /* Ali the snake charmer */

    private suspend fun ProtectedAccess.coinInPot(): Boolean {
        val s = state
        if (s !in STORY_HEARD..RATS_CHARMED || RfkObjs.coins !in inv) return false
        invDel(inv, RfkObjs.coins, 1)
        val speakers = mapOf("Ali the Snake Charmer" to npcTypes[RfkNpcs.snake_charmer])
        val hide = mapOf<String, () -> Boolean>("Wow, a snake charmer! Can I have a go? Can I have a go? Please?" to { false })
        if (s >= CHARM_LEARNT) {
            val flute = has(RfkObjs.snake_charm)
            val music = has(RfkObjs.music)
            val section = if (flute && music) "Talking to the snake charmer again" else "Reclaiming the snake charm if lost"
            val hooks =
                SimpleQuestHooks(
                    conditions =
                        mapOf(
                            "if the player lost the flute:" to { !flute && music },
                            "if the player lost the music:" to { flute && !music },
                            "if the player lost both the flute and the music:" to { !flute && !music },
                        ),
                    visibility = hide,
                )
            runQuestSection(null, dialogue, section, hooks, speakers)
            if (!flute) invAddOrDrop(objRepo, RfkObjs.snake_charm)
            if (!music) invAddOrDrop(objRepo, RfkObjs.music)
            return true
        }
        var price = 0
        val charm = has(RfkObjs.snake_charm)
        val hooks =
            SimpleQuestHooks(
                conditions =
                    mapOf(
                        "If the player has beer with them" to { RfkObjs.beer in inv },
                        "If the player does not have beer with them" to { RfkObjs.beer !in inv },
                        "If the player has the ring of Charos equipped" to { RfkObjs.charos_a in worn },
                        "If the player does not have the ring of Charos equipped" to { RfkObjs.charos_a !in worn },
                        "If the player has a Snake charm in their inventory:" to { charm },
                    ),
                options =
                    mapOf(
                        "(Charm) How about I give you 50 coins?" to { price = CHARM_PRICE },
                        "Stop" to { price = PRICE },
                    ),
                actions = mapOf("The snake charmer takes the beer" to { invDel(inv, RfkObjs.beer, 1) }),
                rewrites = { it.replace("[amount]", "$PRICE") },
                visibility = hide,
            )
        runQuestSection(null, dialogue, "Using a coin on the snake charmer's money pot", hooks, speakers)
        if (price == 0 || state != STORY_HEARD) return true
        if (inv.count(objTypes[RfkObjs.coins]) < price) {
            mes("You don't have enough coins.") // Authored (not Wiki).
            return true
        }
        invDel(inv, RfkObjs.coins, price)
        if (!charm) invAddOrDrop(objRepo, RfkObjs.snake_charm)
        invAddOrDrop(objRepo, RfkObjs.music)
        setState(CHARM_LEARNT)
        return true
    }

    private fun ProtectedAccess.has(obj: ObjType): Boolean = obj in inv || obj in worn || obj in bank

    /* The flute */

    private suspend fun ProtectedAccess.playCharm() {
        if (state != CHARM_LEARNT || RfkObjs.music !in inv) return
        if (player.coords.chebyshevDistance(DOCKS) > DOCKS_RANGE) {
            runQuestSection(null, dialogue, "Attempting to charm the rats at the wrong location")
            return
        }
        vars[RfkVarBits.page] = 0
        vars[RfkVarBits.octave] = 0
        vars[RfkVarBits.current] = vars[RfkVarBits.notes[0]]
        ifOpenMainModal(RfkInterfaces.flute)
    }

    private fun ProtectedAccess.finger(note: Int) {
        val value = if (vars[RfkVarBits.octave] == 1) note or OCTAVE_BIT else note
        vars[RfkVarBits.current] = value
        vars[RfkVarBits.notes[vars[RfkVarBits.page]]] = value
    }

    private fun ProtectedAccess.toggleOctave() {
        vars[RfkVarBits.octave] = 1 - vars[RfkVarBits.octave]
        val current = vars[RfkVarBits.current]
        if (current != 0) finger(current and OCTAVE_BIT.inv())
    }

    private fun ProtectedAccess.turnPage(step: Int) {
        val page = (vars[RfkVarBits.page] + step).coerceIn(0, TUNE.size - 1)
        vars[RfkVarBits.page] = page
        val note = vars[RfkVarBits.notes[page]]
        vars[RfkVarBits.current] = note
        vars[RfkVarBits.octave] = if (note and OCTAVE_BIT != 0) 1 else 0
    }

    private suspend fun ProtectedAccess.playTune() {
        ifClose()
        val right = TUNE.indices.all { vars[RfkVarBits.notes[it]] == TUNE[it] }
        for (v in RfkVarBits.notes) vars[v] = 0
        if (!right || state != CHARM_LEARNT) return
        runQuestSection(null, dialogue, "Charming the rats")
        setState(RATS_CHARMED)
    }

    companion object {
        const val SENT_TO_FACE = 105
        const val PORT_TASK_SET = 110
        const val STORY_HEARD = 115
        const val CHARM_LEARNT = 120
        const val RATS_CHARMED = 125

        const val PRICE = 100
        const val CHARM_PRICE = 50
        const val REWARD_XP = 4500.0
        const val CAT_NAME = "Cat"
        const val OVERGROWN = "overgrowncatobject"
        const val WILY = "wileycatobject"

        /** Quest Helper's Port Sarim tile beside the rat pits' manhole; the docks lie within 8. */
        val DOCKS = CoordGrid(3019, 3232, 0)
        const val DOCKS_RANGE = 8

        const val OCTAVE_BIT = 64

        /** Quest Helper RatCharming: vc_note1-8 for D, G, E, F#, D (raised), B, C#, A. */
        val TUNE = listOf(63, 56, 62, 60, 127, 32, 1, 48)

        /** Fingerings of the hole buttons ratcatcher_mini_flute1-7 (Quest Helper's clicks). */
        val HOLE_NOTES = listOf(63, 62, 60, 56, 48, 32, 1)

        /** The note-name buttons rc_flute_d, e, fsharp, g, a, b, csharp, c. */
        val NAMED_NOTES = listOf(63, 62, 60, 56, 48, 32, 1, 0)
    }
}

internal object RfkNpcs : NpcReferences() {
    val face = find("vc_face")
    val felkrash = find("vc_felkrash_the_bard")
    val bellemorde = find("vc_bellemorde")
    val snake_charmer = find("feud_snakecharmer_multi")
}

internal object RfkObjs : ObjReferences() {
    val coins = find("coins")
    val beer = find("beer")
    val charos_a = find("ring_of_charos_unlocked")
    val snake_charm = find("snake_flute")
    val music = find("ratcatchers_music")
}

internal object RfkInterfaces : InterfaceReferences() {
    val flute = find("ratcatcher_flute")
    val music = find("ratcatcher_flute_music")
}

internal object RfkComponents : ComponentReferences() {
    val holes = (1..7).map { find("ratcatcher_flute:ratcatcher_mini_flute$it") }
    val notes = listOf("d", "e", "fsharp", "g", "a", "b", "csharp", "c").map { find("ratcatcher_flute:rc_flute_$it") }
    val octave = find("ratcatcher_flute:rc_flute_up_octave")
    val next = listOf(find("ratcatcher_flute:rc_flute_next_note"), find("ratcatcher_flute:rc_flute_next_layer"))
    val prev = listOf(find("ratcatcher_flute:rc_flute_prev_note"), find("ratcatcher_flute:rc_flute_prev_layer"))
    val play = find("ratcatcher_flute:rc_flute_play")
}

internal object RfkVarBits : VarBitReferences() {
    val page = find("vc_note_number")
    val current = find("vc_note_current")
    val octave = find("vc_note_current_hi")
    val notes = (1..8).map { find("vc_note$it") }
}
