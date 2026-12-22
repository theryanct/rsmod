package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.invs
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.quests.childrenofthesun.ChildrenOfTheSun.Companion.CHILDREN_OF_THE_SUN
import org.rsmod.content.quests.playthrough.spec.runSpecPlaythrough
import org.rsmod.content.quests.valetotems.ValeTotemsMiniquest
import org.rsmod.content.quests.valetotems.ValeTotemsMiniquest.Companion.VALE_TOTEMS
import org.rsmod.content.skills.fletching.ValeTotems
import org.rsmod.game.inv.InvObj
import org.rsmod.map.CoordGrid

/**
 * Vale Totems (miniquest, spec vale_totems.toml) and its gate on the minigame (content/skills/fletching ValeTotems.kt):
 * - start to finish: Ranulph's "Yes." (30), the totem at site 1 built, carved (a wrong spirit refused) and decorated
 *   (40), the ents' gift (50), claimed (60), the book (complete); after it the other sites are open;
 * - a half-built totem stays across a relog, and the talk picks up from it;
 * - a player who had a finished totem at site 1 before the gate completes it from there (no decoration to add);
 * - a new player is refused at the other sites; each kind of earlier use lets a player in at 0;
 * - Ranulph's Trade (his form after 60) answers with the research points (the exchange isn't built).
 *
 * It sits in this package, not playthrough.spec, because the strict report only scans this package's *PlaythroughTest
 * classes.
 */
@Execution(ExecutionMode.SAME_THREAD)
class ValeTotemsPlaythroughTest {
    @Test
    fun GameTestState.`vale totems spec playthrough`() =
        runSpecPlaythrough(SPEC, VALE_TOTEMS, ValeTotemsMiniquest::class, ValeTotems::class) { _ ->
            requirements()
            start()
            talk(ISADORA_NPC, at = ISADORA)
            expectHeard("Any luck getting that totem rebuilt?")
            build()
            carve()
            decorate()
            offeringsAndFinish()
            // The minigame is open now: site 2 builds (it needs a knife and logs outside the miniquest).
            give("oak_logs")
            standAt(BY_SITE_2, teleport = true)
            locOp(SITE_2, "Build", near = SITE_2_AT)
            expectVarbit("ent_totems_site_2_base", 1)
        }

    @Test
    fun GameTestState.`a half-built totem stays across a relog`() =
        runSpecPlaythrough(SPEC, VALE_TOTEMS, ValeTotemsMiniquest::class, ValeTotems::class) { _ ->
            requirements()
            start()
            build()
            relogHere()
            expectState(STARTED)
            expectVarbit("ent_totems_site_1_base", 1)
            talk(RANULPH_NPC, at = RANULPH)
            expectHeard("Now you need to carve the animals!")
            expectVarbit("ent_totems_carve_chat", 1)
        }

    /** Before the gate a player could have finished site 1's totem: the miniquest takes it as built, carved and decorated. */
    @Test
    fun GameTestState.`a totem finished before the gate completes the miniquest`() =
        runSpecPlaythrough(SPEC, VALE_TOTEMS, ValeTotemsMiniquest::class, ValeTotems::class) { _ ->
            requirements()
            setVarbit("ent_totems_site_1_base", 1)
            setVarbit("ent_totems_site_1_base_carved", 1)
            setVarbit("ent_totems_site_1_decorations", 4)
            start()
            talk(RANULPH_NPC, at = RANULPH)
            expectVarbit("ent_totems_carve_chat", 1)
            talk(RANULPH_NPC, at = RANULPH)
            expectVarbit("ent_totems_decorate_chat", 1)
            locOp(SITE_1, "Decorate", near = SITE_1_AT, expectDialogue = true)
            expectHeard("You have already fully decorated the totem.")
            expectState(DECORATED)
            offeringsAndFinish()
        }

    @Test
    fun GameTestState.`a new player is refused at the totems`() =
        runSpecPlaythrough(SPEC, VALE_TOTEMS, ValeTotemsMiniquest::class, ValeTotems::class) { _ ->
            tryBuild()
            expectMessage(REFUSAL)
            expectVarbit("ent_totems_site_2_base", 0)
            expectCarrying("oak_logs")
        }

    @Test
    fun GameTestState.`a site's progress lets a player in before the miniquest`() =
        runSpecPlaythrough(SPEC, VALE_TOTEMS, ValeTotemsMiniquest::class, ValeTotems::class) { _ ->
            setVarp("ent_totems_site_3_a", 1)
            tryBuild()
            expectVarbit("ent_totems_site_2_base", 1)
        }

    @Test
    fun GameTestState.`research points let a player in before the miniquest`() =
        runSpecPlaythrough(SPEC, VALE_TOTEMS, ValeTotemsMiniquest::class, ValeTotems::class) { _ ->
            setVarp("ent_totems_research_points", 5)
            tryBuild()
            expectVarbit("ent_totems_site_2_base", 1)
        }

    @Test
    fun GameTestState.`offerings held let a player in before the miniquest`() =
        runSpecPlaythrough(SPEC, VALE_TOTEMS, ValeTotemsMiniquest::class, ValeTotems::class) { _ ->
            give("ent_totems_loot", 10)
            tryBuild()
            expectVarbit("ent_totems_site_2_base", 1)
        }

    @Test
    fun GameTestState.`offerings banked let a player in before the miniquest`() {
        runSpecPlaythrough(SPEC, VALE_TOTEMS, ValeTotemsMiniquest::class, ValeTotems::class) { _ ->
            server("10 offerings in the bank") { p ->
                val bank = p.invMap.getOrPut(cacheTypes.invs[invs.bank])
                bank[0] = InvObj(cacheTypes.objs.getValue(PlaythroughNames.obj("ent_totems_loot")), 10)
            }
            tryBuild()
            expectVarbit("ent_totems_site_2_base", 1)
        }
    }

    @Test
    fun GameTestState.`a collection log item lets a player in before the miniquest`() =
        runSpecPlaythrough(SPEC, VALE_TOTEMS, ValeTotemsMiniquest::class, ValeTotems::class) { _ ->
            server("the greenman mask in the collection log") { p ->
                p.collectionLog.obtained[PlaythroughNames.obj("greenman_mask")] = 1
            }
            tryBuild()
            expectVarbit("ent_totems_site_2_base", 1)
        }

    /** Ranulph's form after 60 has Trade (op3; op coverage: a cache option with no handler fails boot). */
    @Test
    fun GameTestState.`ranulph's trade says the research points`() =
        runSpecPlaythrough(SPEC, VALE_TOTEMS, ValeTotemsMiniquest::class, ValeTotems::class) { _ ->
            setVarp("ent_totems_research_points", 7)
            npcOp(RANULPH_TRADE_NPC, "Trade", at = RANULPH, expectDialogue = false)
            expectMessage(TRADE_LINE)
        }

    private fun PlaythroughBuilder.requirements() {
        completeOtherQuest(CHILDREN_OF_THE_SUN)
        setLevel("fletching", 20)
    }

    private fun PlaythroughBuilder.start() {
        talk(RANULPH_NPC, at = RANULPH, options = listOf("Yes."))
        expectState(STARTED)
        expectVarbit("ent_totems_broken_chat", 1)
        // Ranulph's section has Isadora's lines: [speakers] gives her her own head.
        expectHeard("Uh oh! The funny man broke the totem!")
        expectChathead(ISADORA_NPC)
        expectChathead(RANULPH_NPC)
    }

    /** Transcript "Fixing the totem": any logs, no knife. */
    private fun PlaythroughBuilder.build() {
        give("oak_logs")
        locOp(SITE_1, "Build", near = SITE_1_AT, expectDialogue = true)
        expectHeard("You erect an oak totem.")
        expectVarbit("ent_totems_site_1_base", 1)
        expectNotCarrying("oak_logs")
    }

    private fun PlaythroughBuilder.carve() {
        talk(RANULPH_NPC, at = RANULPH)
        expectHeard("Now you need to carve the animals!")
        talk(ISADORA_NPC, at = ISADORA)
        expectHeard("But you won't be able to do it without a knife! Here!")
        expectCarrying("knife")
        // The spirits nearby: buffalo, jaguar and eagle.
        for ((spirit, on) in listOf("a" to 1, "b" to 1, "c" to 1, "d" to 0, "e" to 0)) {
            setVarbit("ent_totems_site_1_multianimal_${spirit}_1", on)
        }
        locOp(SITE_1, "Carve", near = SITE_1_AT, options = listOf("Snake"), expectDialogue = true)
        expectHeard("That's not right!")
        expectVarbit("ent_totems_site_1_animal_1", 0)
        locOp(SITE_1, "Carve", near = SITE_1_AT, options = listOf("Buffalo", "Jaguar", "Eagle"), expectDialogue = true)
        expectHeard("You finish carving the totem, but it still seems to be missing something.")
        expectVarbit("ent_totems_site_1_base_carved", 1)
    }

    private fun PlaythroughBuilder.decorate() {
        talk(RANULPH_NPC, at = RANULPH)
        expectHeard("You've quite the hand at carving, my friend.")
        expectVarbit("ent_totems_decorate_chat", 1)
        // One click places them one by one, 2 ticks apart (longer than a step waits for a dialogue): the first
        // three in a held op, then the last one's dialogue.
        give("oak_shortbow", 3)
        locOpFor(SITE_1, "Decorate", near = SITE_1_AT, ticks = 16)
        expectVarbit("ent_totems_site_1_decorations", 3)
        give("oak_shortbow", 1)
        locOp(SITE_1, "Decorate", near = SITE_1_AT, expectDialogue = true)
        expectHeard("You add the final decoration to the totem.")
        expectState(DECORATED)
        expectNotCarrying("oak_shortbow")
    }

    private fun PlaythroughBuilder.offeringsAndFinish() {
        talk(ISADORA_NPC, at = ISADORA)
        expectHeard("It's a gift! The ents are happy again! They're saying thank you for helping! Go on, take it!")
        expectState(OFFERINGS)
        locOp(OFFERINGS_LOC, "Claim", near = OFFERINGS_AT, expectDialogue = true)
        expectHeard("You collect 100 offerings.")
        expectState(CLAIMED)
        expectCarrying("ent_totems_loot", 100)
        talk(ISADORA_NPC, at = ISADORA)
        expectComplete()
        expectCarrying("ent_totems_intro_book")
    }

    /** Site 2 (not the miniquest's) at 0: a knife, oak logs and the level, so only the gate can refuse. */
    private fun PlaythroughBuilder.tryBuild() {
        setLevel("fletching", 20)
        give("knife")
        give("oak_logs")
        standAt(BY_SITE_2, teleport = true)
        locOp(SITE_2, "Build", near = SITE_2_AT)
    }

    private companion object {
        const val SPEC = "vale_totems"
        const val STARTED = 30
        const val DECORATED = 40
        const val OFFERINGS = 50
        const val CLAIMED = 60
        const val REFUSAL = "You need to complete the Vale Totems miniquest to use the totems."

        const val RANULPH_NPC = "ent_totems_intro_ranulph_1op"
        const val RANULPH_TRADE_NPC = "ent_totems_intro_ranulph_2op"
        const val TRADE_LINE = "You have 7 research points. The Vale Research Exchange isn't open yet."
        const val ISADORA_NPC = "ent_totems_intro_child_vis"
        const val SITE_1 = "ent_totems_site_1_base"
        const val SITE_2 = "ent_totems_site_2_base"
        const val OFFERINGS_LOC = "ent_totems_site_1_offerings"

        val RANULPH = CoordGrid(1366, 3367, 0) // spec [test].npc_at
        val ISADORA = CoordGrid(1366, 3369, 0) // Quest Helper valetotems
        val SITE_1_AT = CoordGrid(1370, 3375, 0) // cache map
        val OFFERINGS_AT = CoordGrid(1370, 3374, 0) // cache map
        val SITE_2_AT = CoordGrid(1346, 3319, 0) // cache map
        val BY_SITE_2 = CoordGrid(1346, 3317, 0)
    }
}
