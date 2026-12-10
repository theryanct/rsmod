package org.rsmod.content.quests.playthrough

import org.rsmod.api.diaries.DiaryTask
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.stat.statSub
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.water.WaterSources
import org.rsmod.content.generic.npcs.ducks.Ducks
import org.rsmod.content.generic.shops.GenericShopsScript
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.FaladorEasyScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.quests.doricsquest.DoricsQuest.Companion.DORICS_QUEST
import org.rsmod.content.quests.knightssword.KnightsSword.Companion.KNIGHTS_SWORD
import org.rsmod.content.quests.lostcity.LostCity
import org.rsmod.content.skills.agility.Agility
import org.rsmod.content.skills.mining.scripts.Motherlode
import org.rsmod.content.skills.runecraft.Runecraft
import org.rsmod.content.skills.smithing.scripts.Smithing
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * P2b Achievement Diaries: Falador Easy (Ryan 2026-11-30), on the Quest Helper spine. Each task
 * runs through its REAL hook (the npc op / loc op / held use / kill event), then the region's task
 * varps must hold exactly that task's QH bit (FaladorEasy: bits 0-10) and nothing else. The
 * Motherlode strut (8) is driven by a deposit with the 1-in-30 break roll pinned.
 */
@Execution(ExecutionMode.SAME_THREAD)
class FaladorDiaryEasyTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Falador task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Falador), "bits")
        }
        expectVarbit("falador_easy_count", 1)
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, FaladorEasyScript::class, DiaryTabScript::class,
                *scripts, block = block,
            )
        )

    @Test
    fun GameTestState.`0 sir renitee tells your family crest`() = task {
        setLevel("construction", 16)
        talk(
            "poh_herald_of_falador",
            at = RENITEE,
            options =
                listOf("I don't know, what can you do for me?", "Can you see if I have a family crest?", "Thanks!"),
        )
        expectHeard("According to my records, your crest is")
        expectOnlyBit(0)
    }

    @Test
    fun GameTestState.`sir renitee changes your crest to saradomin for 5000 coins`() = task {
        // Transcript:Sir Renitee: "I don't like that crest" -> 5,000 coins; divine symbols need 70 Prayer.
        setLevel("construction", 16)
        setLevel("prayer", 70)
        give("coins", 5_000)
        talk(
            "poh_herald_of_falador",
            at = RENITEE,
            options =
                listOf(
                    "I don't know, what can you do for me?",
                    "Can you see if I have a family crest?",
                    "I don't like that crest. Can I have a different one?",
                    "Saradomin",
                ),
        )
        expectHeard("May he smile on your house")
        server("crest saved, Falador Hard ticked") { p ->
            // family_crest (varp 65818; POH crest shields read it): Saradomin is the 13th crest.
            assertEquals(13, p.vars.backing.get(65818))
            assertTrue(AchievementDiaries().isDone(p, DiaryTask.FaladorSaradominCrest)) { "no Saradomin crest task" }
        }
    }

    @Test
    fun GameTestState.`closing sir renitee's crest chat early gives no credit`() = task {
        // Wiki: "You must finish the dialogue".
        setLevel("construction", 16)
        talk(
            "poh_herald_of_falador",
            at = RENITEE,
            options = listOf("I don't know, what can you do for me?", "Can you see if I have a family crest?"),
            closeAt = CloseAt.AfterPages(3),
        )
        server("no Falador bit") { p -> assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Falador)) }
    }

    @Test
    fun GameTestState.`sir renitee won't look up a crest below construction 16`() = task {
        setLevel("construction", 15)
        talk(
            "poh_herald_of_falador",
            at = RENITEE,
            options = listOf("I don't know, what can you do for me?", "Can you see if I have a family crest?"),
        )
        expectHeard("You should train construction")
        server("no Falador bit") { p -> assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Falador)) }
    }

    @Test
    fun GameTestState.`3 a haircut from the falador hairdresser`() = task {
        talk("hairdresser", at = HAIRDRESSER, options = listOf("I'd like a haircut please."))
        expectOnlyBit(3)
    }

    @Test
    fun GameTestState.`3 a shave from the hairdresser's shave op`() = task {
        npcOp("hairdresser", "Shave", at = HAIRDRESSER, expectDialogue = false)
        expectOnlyBit(3)
    }

    @Test
    fun GameTestState.`no haircut with a hat on`() = task {
        give("bronze_med_helm")
        wear("bronze_med_helm")
        talk("hairdresser", at = HAIRDRESSER, options = listOf("I'd like a haircut please."))
        expectHeard("You should take off your hat if you want to get a haircut!")
        server("no Falador bit") { p -> assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Falador)) }
    }

    @Test
    fun GameTestState.`9 a security book from the port sarim jail guard`() = task {
        talk(
            "sos_guard",
            at = SECURITY_GUARD,
            options = listOf("If you're a security guard, let's talk about security.", "I'll be off now."),
        )
        expectCarrying("sos_security_book")
        expectOnlyBit(9)
    }

    @Test
    fun GameTestState.`sir rebral gives falador shield 1 once all easy tasks are done`() = task {
        // QH FaladorEasy bits 0-10.
        setVarp("falador_achievement_diary", 0x7FF)
        talk("white_knight_diary", at = SIR_REBRAL, options = listOf("Bye!"))
        expectCarrying("falador_shield_easy")
        expectCarrying("diary_easy_lamp")
        expectVarbit("falador_easy_reward", 1)
        // A relog: the task varp is saved and the login recount rebuilds the tab's count.
        relog()
        expectVarbit("falador_easy_count", 11)
        expectVarbit("falador_diary_easy_complete", 1)
        expectVarbit("falador_easy_reward", 1)
    }

    @Test
    fun GameTestState.`falador shield 1 restores a quarter of prayer once a day`() = task {
        setLevel("prayer", 40)
        give("falador_shield_easy")
        server("drain prayer") { it.statSub(stats.prayer, constant = 40, percent = 0) }
        heldOp("falador_shield_easy", "Recharge-prayer")
        server("25% of 40 restored") { assertEquals(10, it.prayerLvl, "prayer") }
        server("drain prayer") { it.statSub(stats.prayer, constant = 40, percent = 0) }
        heldOp("falador_shield_easy", "Recharge-prayer")
        server("no second recharge today") { assertTrue(it.prayerLvl == 0, "${it.prayerLvl}") }
        // The day's use is saved (Perm varbit) across a relog.
        relog()
        expectVarbit("falador_shield_recharge", 1)
    }

    @Test
    fun GameTestState.`1 climbing over the western falador wall`() = task(Agility::class) {
        setLevel("agility", 5)
        standAt(WALL_WEST, teleport = true)
        locOp("fai_falador_castle_crumble_mid", "Climb-over", near = WALL, radius = 3)
        idle(5)
        expectOnlyBit(1)
    }

    /**
     * Ryan's find: Hammer on the broken strut did nothing (the data had it on cache plane 1; it is
     * on level 0 in game). A deposit breaks strut 1 (3742,5669; rolls pinned), Hammer fixes it.
     */
    @Test
    fun GameTestState.`8 repairing a broken motherlode strut`() = task(Motherlode::class) {
        give("paydirt", 5)
        give("hammer")
        standAt(MLM_INSIDE, teleport = true)
        pinRandom(1, 1) // the 1-in-30 break, then the second fixed strut (3742,5669)
        locOp("motherlode_hopper", "Deposit", near = MLM_HOPPER, radius = 2)
        pinRandom(1) // the repair roll
        locOp("motherlode_wheel_strut_broken", "Hammer", near = MLM_STRUT, radius = 2)
        idle(3)
        expectOnlyBit(8)
    }

    /** Using a hammer on the strut repairs it too. */
    @Test
    fun GameTestState.`8 using a hammer on a broken strut`() = task(Motherlode::class) {
        give("paydirt", 5)
        give("hammer")
        standAt(MLM_INSIDE, teleport = true)
        pinRandom(1, 1)
        locOp("motherlode_hopper", "Deposit", near = MLM_HOPPER, radius = 2)
        pinRandom(1)
        useOnLoc("hammer", "motherlode_wheel_strut_broken", near = MLM_STRUT, radius = 2)
        idle(3)
        expectOnlyBit(8)
    }

    @Test
    fun GameTestState.`2 browsing sarah's farm shop`() = task(GenericShopsScript::class) {
        npcOp("farming_shopkeeper_1", "Trade", at = SARAH, expectDialogue = false)
        server("Sarah's shop is open") { check(it.openedShop != null) { "Trade opened no shop" } }
        expectOnlyBit(2)
    }

    @Test
    fun GameTestState.`4 filling a bucket at the falador pump`() = task(WaterSources::class) {
        give("bucket_empty")
        standAt(PUMP_STAND, teleport = true)
        useOnLoc("bucket_empty", "fai_falador_waterpump", near = PUMP, radius = 3)
        idle(4)
        expectCarrying("bucket_water")
        expectOnlyBit(4)
    }

    @Test
    fun GameTestState.`5 killing a duck in falador park`() = task(Ducks::class) {
        // A real fight's death (hit -> the Ducks death queue), on the world-spawned park duck: the
        // kill event the diary counts comes from that path (Ryan b144: it never ticked live).
        kill("duck", at = PARK_POND)
        expectOnlyBit(5)
    }

    @Test
    fun GameTestState.`6 making a mind tiara`() = task(Runecraft::class) {
        give("tiara")
        give("mind_talisman")
        standAt(MIND_ALTAR_ARRIVAL, teleport = true)
        useOnLoc("tiara", "mind_altar", near = MIND_ALTAR, radius = 3)
        expectCarrying("tiara_mind")
        expectOnlyBit(6)
    }

    @Test
    fun GameTestState.`7 taking the boat to entrana`() = task(LostCity::class) {
        // No weapons or armour carried (the monks' rule).
        npcOp("shipmonk", "Take-boat", at = PORT_SARIM_MONK, expectDialogue = false)
        idle(10)
        server("on Entrana") { check(it.coords.x in 2800..2870 && it.coords.z in 3320..3400) { "at ${it.coords}" } }
        expectOnlyBit(7)
    }

    /** Ryan (b142): the park's on-land drake/duck (other npc types) did not tick the task. */
    @Test
    fun GameTestState.`5 killing the park's on-land drake counts too`() = task {
        // The on-land drake has no Attack op in the cache (a player can't fight it), so this only
        // checks the diary's type list: a kill credited to it (another source) still counts.
        npcKilled("duck_update_on_land_drake", at = PARK_DRAKE)
        expectOnlyBit(5)
    }

    @Test
    fun GameTestState.`a lumbridge duck sets no falador bit`() = task {
        npcKilled("duck", at = LUMBRIDGE_DUCK)
        server("no Falador bit outside Falador Park") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Falador))
        }
    }

    @Test
    fun GameTestState.`10 blurite limbs on doric's anvil`() = task(Smithing::class) {
        completeOtherQuest(KNIGHTS_SWORD)
        completeOtherQuest(DORICS_QUEST) // Doric's Quest unlocks his anvils (QuestGates).
        setLevel("smithing", 13)
        give("hammer")
        give("blurite_bar")
        standAt(DORIC_STAND, teleport = true)
        useOnLoc("blurite_bar", "dorics_anvil", near = DORIC_STAND, radius = 6)
        // Blurite uses the skillmulti box; the runner picks its first product (limbs), quantity 1.
        idle(6)
        expectCarrying("xbows_crossbow_limbs_blurite")
        expectOnlyBit(10)
    }

    private companion object {
        /** Doric's house north of Falador (Doric stands at 2952,3452). */
        val DORIC_STAND = CoordGrid(2951, 3451, 0)
        /** Sir Renitee (diaries npcs.toml, Wiki map 2982,3341 plane 1). */
        val RENITEE = CoordGrid(2982, 3341, 1)
        /** World-spawns npcs_infobox.toml: the hairdresser, the jail's Security Guard, Sir Rebral. */
        val HAIRDRESSER = CoordGrid(2945, 3380, 0)
        val SECURITY_GUARD = CoordGrid(3013, 3192, 1)
        val SIR_REBRAL = CoordGrid(2978, 3347, 0)
        /** The crumbling wall (2935,3355); agility.tsv sides 2934,3355 / 2936,3355. */
        val WALL = CoordGrid(2935, 3355, 0)
        val MLM_INSIDE = CoordGrid(3728, 5691, 0)
        /** Cache map tiles: the lower hopper and the strut Ryan hit (level 0 in game). */
        val MLM_HOPPER = CoordGrid(3748, 5672, 0)
        val MLM_STRUT = CoordGrid(3742, 5669, 0)
        val WALL_WEST = CoordGrid(2934, 3355, 0)
        val SARAH = CoordGrid(3036, 3294, 0)
        /** fai_falador_waterpump (2947,3382) and the grass tile north of it. */
        val PUMP = CoordGrid(2947, 3382, 0)
        val PUMP_STAND = CoordGrid(2947, 3383, 0)
        /** Falador Park's pond ducks (world-spawns npcs.toml 2989-2992 x 3383-3384). */
        val PARK_POND = CoordGrid(2992, 3383, 0)
        /** The on-land drake by the park's north pond (npcs.toml 0_46_52_49_58). */
        val PARK_DRAKE = CoordGrid(2993, 3386, 0)
        val LUMBRIDGE_DUCK = CoordGrid(3241, 3230, 0)
        /** The mind altar (2785,4840) and the temple's arrival tile (RunecraftData). */
        val MIND_ALTAR = CoordGrid(2785, 4840, 0)
        val MIND_ALTAR_ARRIVAL = CoordGrid(2793, 4828, 0)
        val PORT_SARIM_MONK = coords("0_47_50_39_35")
    }
}
