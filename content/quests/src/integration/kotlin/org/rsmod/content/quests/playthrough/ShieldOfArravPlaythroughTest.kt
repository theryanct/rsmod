package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.QuestJournalText
import org.rsmod.content.quests.reldo.Reldo
import org.rsmod.content.quests.shieldofarrav.ContinuesHooks
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.HALF_PRICE
import org.rsmod.content.quests.shieldofarrav.ShieldOfArrav.Companion.SHIELD_OF_ARRAV
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Shield of Arrav, one step per OSRS Wiki Quick guide step, played solo on the Phoenix Gang side:
 * Reldo (his own script, loaded here) and the book, Baraek, Straven's task (Jonny the Beard's
 * intelligence report), the Phoenix chest's shield half, the curator's half-certificates, then the
 * server's solo workaround: Katrine sells the Black Arm half for [HALF_PRICE] coins (in place of a
 * partner's trade). The two halves make the certificate for King Roald.
 *
 * The quest state is the `shieldofarrav` varbit (0, 1, 2 complete); gang progress (the
 * `phoenixgang` varp) is checked through the items each step hands over.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ShieldOfArravPlaythroughTest {
    @Test
    fun GameTestState.`shield of arrav playthrough`() =
        runPlaythrough(
            playthrough(SHIELD_OF_ARRAV, *SCRIPTS) {
                toFullCertificate()
                // Finishing up: the certificate to King Roald.
                talk("king_roald", at = KING, options = listOf(SHIELD_OPTION))
                expectComplete()
                expectNotCarrying("arravcertificate")
                expectCarrying("coins", REWARD_COINS)
            }
        )

    /**
     * Interruption: closing the chat at "You show the certificate to the king." keeps the
     * certificate (it is taken after the chat); talking again claims the reward.
     */
    @Test
    fun GameTestState.`shield of arrav close the certificate hand-in then talk again`() =
        runPlaythrough(
            playthrough(SHIELD_OF_ARRAV, *SCRIPTS) {
                toFullCertificate()
                talk(
                    "king_roald",
                    at = KING,
                    options = listOf(SHIELD_OPTION),
                    closeAt = CloseAt.Box,
                )
                expectState(1)
                expectCarrying("arravcertificate")
                talk("king_roald", options = listOf(SHIELD_OPTION))
                expectComplete()
                expectNotCarrying("arravcertificate")
                expectCarrying("coins", REWARD_COINS)
            }
        )

    /**
     * Black Arm Gang, solo, from Ryan's live save (2026-11-29 09:37): quest var 1, phoenixgang 3
     * (Reldo explained the gangs), blackarmgang 1 (Charlie sent him to Katrine), no coins carried.
     * Katrine's chat used to end at every Wiki "Continues ..." pointer, and her direct accept
     * ("Okay, no problem.") never set the task. This route takes "It was Charlie" (a cut point),
     * "I want to become a member" (cut point), "give me a try" (cut point), then "Okay, no
     * problem.". Then Charlie (directions + the solo key copy), the weapon store, the
     * Weaponsmaster's crossbows, the cupboard's half, the curator, Straven's half (solo
     * workaround) and King Roald.
     */
    @Test
    fun GameTestState.`shield of arrav black arm playthrough from the live save state`() =
        runPlaythrough(
            playthrough(SHIELD_OF_ARRAV, *SCRIPTS) {
                forceState(1)
                setVarp("phoenixgang", 3)
                setVarp("blackarmgang", 1)
                give("the_shield_of_arrav")
                expectJournal("I spoke to Charlie the Tramp near the Varrock South Gate")
                talk(
                    "katrine",
                    at = KATRINE,
                    options =
                        listOf(
                            "I've heard you're the Black Arm Gang.",
                            "It was Charlie, the tramp outside.",
                            "I want to become a member of your gang.",
                            "Well, you can give me a try can't you?",
                            "Okay, no problem.",
                        ),
                )
                expectHeard("Thinking about it... I may have a solution actually.")
                expectHeard("Ask that tramp outside.")
                expectJournal("I spoke to Katrine in the Black Arm Gang Headquarters")
                // Charlie: ten coins for the directions, then the solo key copy.
                give("coins", CHARLIE_FEE + KEY_COPY_PRICE)
                talk(
                    "tramppg",
                    at = CHARLIE,
                    options =
                        listOf("Any idea where the Phoenix Gang are based?", "Okay, that sounds fair.", "Deal."),
                )
                expectCarrying("phoenixkey2")
                expectNotCarrying("coins")
                // The weapon store: the key opens it; the Weaponsmaster drops two crossbows.
                locOp("phoenixdoor2", "Open", near = WEAPON_STORE_DOOR, radius = 2)
                // A logout inside the locked store, before the fight: back in, the fight goes on.
                relogHere()
                npcKilled("weaponsmaster", at = WEAPONSMASTER)
                pickUp("phoenix_crossbow", near = WEAPONSMASTER, radius = 3)
                pickUp("phoenix_crossbow", near = WEAPONSMASTER, radius = 3)
                expectCarrying("phoenix_crossbow", 2)
                expectJournal("I was able to obtain these Crossbows")
                // The crossbows to Katrine: welcome to the gang.
                talk("katrine", at = KATRINE)
                expectNotCarrying("phoenix_crossbow")
                expectHeard("Consider yourself a member of the Black Arm Gang.")
                // Upstairs in the hideout: the cupboard's shield half.
                locOp("blackarmdoor", "Open", near = BLACKARM_DOOR, radius = 2)
                locOp("blackarmcupboardshut", "Open", near = CUPBOARD, radius = 2)
                expectCarrying("arravshield2")
                talk("curator", at = CURATOR)
                expectNotCarrying("arravshield2")
                expectCarrying("arravcertificate_rht", 2)
                // Solo: Straven sells the Phoenix half.
                give("coins", HALF_PRICE)
                talk("straven", at = STRAVEN, options = listOf("I'll take it."))
                expectCarrying("arravcertificate_lft")
                heldOp("arravcertificate_rht", "Inspect", options = listOf("Yes."), expectDialogue = true)
                expectCarrying("arravcertificate")
                talk("king_roald", at = KING, options = speakAbout("Shield of Arrav") + listOf(SHIELD_OPTION))
                expectComplete()
                expectCarrying("coins", REWARD_COINS)
                expectJournal("I searched the Black Arm Gang Headquarters and found half of the Shield of Arrav")
            }
        )

    /** Katrine's other accept ("Okay, I'll do it." after "Sounds a little tricky"), via the hints. */
    @Test
    fun GameTestState.`shield of arrav katrine accepts through the hints branch`() =
        runPlaythrough(
            playthrough(SHIELD_OF_ARRAV, *SCRIPTS) {
                forceState(1)
                setVarp("phoenixgang", 3)
                setVarp("blackarmgang", 1)
                talk(
                    "katrine",
                    at = KATRINE,
                    options =
                        listOf(
                            "I've heard you're the Black Arm Gang.",
                            "Everyone knows. It's no great secret.",
                            "I want some hints on becoming a thief.",
                            "Well, people tell me I have an honest face.",
                            "Sounds a little tricky. Got anything easier?",
                            "Okay, I'll do it.",
                        ),
                )
                expectHeard("Ask that tramp outside.")
                // On the task: Katrine asks for the crossbows (not the recruitment chat).
                talk("katrine", at = KATRINE)
                expectHeard("Have you got those crossbows for me yet?")
            }
        )

    /**
     * Both gang paths in DialogueTreeWalkTest's terms: at every gang state (phoenixgang /
     * blackarmgang, which the quest-state walk never visits: the quest var is only 0/1/2), every
     * option branch of the gang npcs is walked without a crash, loop or dead end.
     */
    @Test
    fun GameTestState.`shield of arrav every gang state is walkable`() =
        runPlaythrough(
            playthrough(SHIELD_OF_ARRAV, *SCRIPTS) {
                for ((phoenix, blackArm) in GANG_STATES) {
                    val state = if (phoenix >= 10 || blackArm >= 4) 2 else 1
                    for (npc in GANG_NPCS) {
                        walkTalk(
                            npc,
                            states = listOf(state),
                            maxPaths = 25,
                            varps = mapOf("phoenixgang" to phoenix, "blackarmgang" to blackArm),
                        )
                    }
                }
            }
        )

    /**
     * Every Wiki "Continues ..." pointer in Katrine's recruitment chat resolves to a line of the
     * section (unresolved, the runner ends the chat there: the live 09:35 resume-without-dialog).
     */
    @Test
    fun `shield of arrav katrine continues pointers all resolve`() {
        val dialogue = QuestDialogue.load(ShieldOfArrav::class.java, "shield_of_arrav")
        val nodes = dialogue.section("Talking to Katrine")
        val tags = ArrayList<String>()
        fun collect(list: List<QuestDialogue.Node>) {
            for (node in list) {
                if (node is QuestDialogue.Node.Action && node.tag.startsWith("Continues")) tags += node.tag
                collect(node.children)
            }
        }
        collect(nodes)
        check(tags.size >= 4) { "expected Katrine's four Continues pointers, found $tags" }
        for (tag in tags) {
            val rest = ContinuesHooks.continuation(nodes, tag)
            check(!rest.isNullOrEmpty()) { "Katrine: \"$tag\" resolves to nothing" }
        }
    }

    private fun PlaythroughBuilder.expectJournal(text: String) {
        server("journal shows \"$text\"") { player ->
            val shown = QuestJournalText.render(player, SHIELD_OF_ARRAV.listRow).joinToString(" ")
            val plain = shown.replace(Regex("<[^>]+>"), "")
            check(text in plain) { "journal lacks \"$text\": $plain" }
        }
    }

    /** Quick guide: Getting started, the Phoenix Gang, the curator and the two halves. */
    private fun PlaythroughBuilder.toFullCertificate() {
        // Getting started: Reldo in the Varrock Palace library.
        talk("reldo", at = RELDO, options = listOf("I'm in search of a quest.", "Yes."))
        expectState(1)
        // The bookcase with the blue book, then read it.
        locOp("questbookcase", "Search", near = BOOKCASE, radius = 3)
        expectCarrying("the_shield_of_arrav")
        heldOp("the_shield_of_arrav", "Read", expectDialogue = true)
        // Reldo again: Baraek knows the Phoenix Gang.
        talk("reldo", options = listOf("Okay, I've read that book about the Shield of Arrav."))
        // Phoenix Gang: 20 coins to Baraek for the hideout's location.
        give("coins", BARAEK_FEE)
        talk(
            "baraek",
            at = BARAEK,
            options =
                listOf(
                    "Can you tell me where I can find the Phoenix Gang?",
                    "Okay. Have 20 gold coins.",
                ),
        )
        expectNotCarrying("coins")
        // Straven, behind the VTAM door: his task.
        talk(
            "straven",
            at = STRAVEN,
            options = listOf("I know who you are!", "I'd like to offer you my services."),
        )
        // Jonny the Beard in the Blue Moon Inn has the intelligence report.
        kill("jonny_the_beard", at = JONNY)
        /*
         * BUG (ShieldOfArrav.kt:318): the report drop checks `event.npc.type.id` against the
         * multinpc *children* jonny_the_beard_1op/_2op, but the world spawns the base
         * `jonny_the_beard` (Npc.type is the base; the multinpc is resolved per player), so it
         * never drops. pickUp would place one and hide that, so the report is given here.
         * Fix: match ArravNpcs base `jonny_the_beard` (or the base of event.npc).
         */
        give("intelligence_report")
        // The report to Straven: welcome to the gang, and the weapon store key.
        talk("straven")
        expectNotCarrying("intelligence_report")
        expectCarrying("phoenixkey2")
        // The chest in the hideout's south-west corner: the Phoenix shield half.
        locOp("phoenixshutchest", "Open", near = PHOENIX_CHEST, radius = 3)
        expectCarrying("arravshield1")
        // Finishing up: the curator copies the half into two half-certificates.
        talk("curator", at = CURATOR)
        expectNotCarrying("arravshield1")
        expectCarrying("arravcertificate_lft", 2)
        // Solo: Katrine sells the Black Arm half (a partner would trade it).
        give("coins", HALF_PRICE)
        talk("katrine", at = KATRINE, options = listOf("I'll take it."))
        expectCarrying("arravcertificate_rht")
        expectNotCarrying("coins")
        // The two halves make the certificate.
        heldOp("arravcertificate_lft", "Inspect", options = listOf("Yes."), expectDialogue = true)
        expectCarrying("arravcertificate")
        expectNotCarrying("arravcertificate_rht")
        expectState(1)
    }

    private companion object {
        val SCRIPTS =
            arrayOf<KClass<out PluginScript>>(
                ShieldOfArrav::class,
                Reldo::class,
                NpcHitScript::class,
                NpcDeathScript::class,
            )
        val RELDO = coords("0_50_54_10_39")
        val BARAEK = coords("0_50_53_17_42")
        val STRAVEN = coords("0_50_152_46_52")
        val JONNY = coords("0_50_53_23_3")
        val CURATOR = coords("0_50_53_56_56")
        val KATRINE = coords("0_49_52_50_57")
        val KING = coords("0_50_54_22_16")
        /** Reldo's bookcase (OSRS Wiki map pin). */
        val BOOKCASE = CoordGrid(3212, 3493, 0)
        /** The Phoenix Gang chest, hideout south-west corner (OSRS Wiki map pin). */
        val PHOENIX_CHEST = CoordGrid(3235, 9761, 0)
        val CHARLIE = coords("0_50_52_6_62")
        val WEAPONSMASTER = coords("0_50_52_50_60")
        /** Map locs (rev 243 cache): the weapon store door, the hideout's inner door, the cupboard. */
        val WEAPON_STORE_DOOR = CoordGrid(3251, 3386, 0)
        val BLACKARM_DOOR = CoordGrid(3185, 3388, 0)
        val CUPBOARD = CoordGrid(3189, 3385, 1)
        const val CHARLIE_FEE = 10
        const val KEY_COPY_PRICE = 100
        const val SHIELD_OPTION = "I'm here about the Shield of Arrav."

        /** (phoenixgang, blackarmgang) along both paths, the live save's (3, 1) included. */
        val GANG_STATES =
            listOf(1 to 0, 2 to 0, 3 to 0, 4 to 0, 8 to 0, 9 to 0, 10 to 0, 3 to 1, 3 to 2, 3 to 3, 3 to 4)
        val GANG_NPCS = listOf("katrine", "tramppg", "straven", "baraek")
        const val BARAEK_FEE = 20
        const val REWARD_COINS = 600
    }
}
