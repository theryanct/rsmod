package org.rsmod.content.quests.playthrough

import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryRegion
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.other.diaries.DiaryTabScript
import org.rsmod.content.other.diaries.KourendEasyScript
import org.rsmod.content.other.diaries.KourendHardScript
import org.rsmod.content.other.diaries.KourendMediumScript
import org.rsmod.content.other.teleportjewellery.XericsTalismanScript
import org.rsmod.content.quests.cooksassistant.CooksAssistant
import org.rsmod.content.quests.cooksassistant.CooksAssistant.Companion.COOKS_ASSISTANT
import org.rsmod.content.skills.magic.utility.MonsterExamineScript
import org.rsmod.content.skills.mining.scripts.SpecialRocks
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Kourend & Kebos Hard (skilling 2026-12-07): each task runs through its REAL hook; the region's
 * task varps (Quest Helper KourendHard: `kourend_achievement_diary` bits 26-31,
 * `kourend_achievement_diary2` bits 0-3 = 32-35) must then hold exactly that task's bit. The
 * Monster Examine is blocked: the claim test sets the bits as a finished diary would.
 */
@Execution(ExecutionMode.SAME_THREAD)
class KourendDiaryHardTest {
    private fun PlaythroughBuilder.expectOnlyBit(bit: Int) {
        server("Kourend task varps == QH bit $bit only") { p ->
            assertEquals(1L shl bit, AchievementDiaries().taskBits(p, DiaryRegion.Kourend), "bits")
        }
        expectVarbit("kourend_hard_count", 1)
    }

    private fun PlaythroughBuilder.expectNoBits() {
        server("no Kourend task bits") { p ->
            assertEquals(0L, AchievementDiaries().taskBits(p, DiaryRegion.Kourend), "bits")
        }
    }

    private fun GameTestState.task(
        vararg scripts: KClass<out PluginScript>,
        block: PlaythroughBuilder.() -> Unit,
    ) =
        runPlaythrough(
            playthrough(
                COOKS_ASSISTANT, CooksAssistant::class, DiaryTabScript::class,
                *scripts, block = block,
            )
        )

    @Test
    fun GameTestState.`26 entering the woodcutting guild`() = task(KourendHardScript::class) {
        setLevel("woodcutting", 60)
        standAt(GUILD_OUTSIDE, teleport = true)
        locOp("wcguild_gatel", "Open", near = GUILD_GATE, radius = 2)
        idle(3)
        server("inside the guild") { p -> assertEquals(GUILD_INSIDE.x, p.coords.x, "x") }
        expectOnlyBit(26)
    }

    @Test
    fun GameTestState.`the woodcutting guild refuses below 60 woodcutting`() = task(KourendHardScript::class) {
        setLevel("woodcutting", 59)
        standAt(GUILD_OUTSIDE, teleport = true)
        locOp("wcguild_gatel", "Open", near = GUILD_GATE, radius = 2)
        idle(3)
        server("still outside the guild") { p -> assertEquals(true, p.coords.x >= GUILD_GATE.x, "x ${p.coords.x}") }
        expectNoBits()
    }

    @Test
    fun GameTestState.`28 a lizardman shaman in the temple`() = task(KourendHardScript::class) {
        npcKilled("molch_lizardshaman_1", at = TEMPLE_SHAMAN)
        expectOnlyBit(28)
    }

    /** Lunar Monster Examine (Wiki: 66 Magic; 1 astral, 1 cosmic, 1 mind) on a mountain troll. */
    @Test
    fun GameTestState.`35 monster examine on a troll south of mount quidamortem`() = task(MonsterExamineScript::class) {
        setLevel("magic", 66)
        setVarbit("spellbook", 2)
        setVarbit("dream_prog", 28) // the spell is a Dream Mentor reward (unlock gate)
        give("astralrune")
        give("cosmicrune")
        give("mindrune")
        standAt(QUIDAMORTEM_TROLLS, teleport = true)
        // Cast from beside the troll: from 3 south the real map blocks the line ("I can't reach that!").
        castOnNpcFrom("magic_spellbook:monster_examine", "death_troll_melee1", dx = 0, dz = -1)
        idle(2)
        server("the spell was cast (61 Magic xp)") { p ->
            val base = org.rsmod.game.stat.PlayerSkillXPTable.getXPFromLevel(66)
            val runes = p.inv.objs.filterNotNull().joinToString { "${it.id}x${it.count}" }
            assertTrue(
                p.statMap.getXP(org.rsmod.api.config.refs.stats.magic) > base,
                "no Magic xp: the cast never ran (inv=$runes at ${p.coords}, book=${p.vars[org.rsmod.api.config.refs.varbits.spellbook]})",
            )
        }
        expectOnlyBit(35)
    }

    @Test
    fun GameTestState.`monster examine on a death plateau troll sets nothing`() = task(MonsterExamineScript::class) {
        setLevel("magic", 66)
        setVarbit("spellbook", 2)
        setVarbit("dream_prog", 28) // the spell is a Dream Mentor reward (unlock gate)
        give("astralrune")
        give("cosmicrune")
        give("mindrune")
        standAt(DEATH_PLATEAU_TROLLS, teleport = true)
        castOnNpcFrom("magic_spellbook:monster_examine", "death_troll_melee1", dx = 0, dz = -3)
        idle(2)
        expectNoBits()
    }

    @Test
    fun GameTestState.`29 mining lovakite`() = task(SpecialRocks::class) {
        setLevel("mining", 99)
        give("bronze_pickaxe")
        give("bronze_bar", 26)
        server("plain gathering") {
            it.setFeature(Feature.NotedGathering, false)
            it.setFeature(Feature.AutoResumeGathering, false)
        }
        locOp("lovakite_rock2", "Mine", near = LOVAKITE, radius = 1)
        idle(120)
        expectCarrying("lovakite_ore")
        expectOnlyBit(29)
    }

    /** Stand-in (Ryan minigame rule): the Tithe Farm's seed table with 74 Farming. */
    @Test
    fun GameTestState.`31 logavano seeds at the tithe farm`() = task(KourendHardScript::class) {
        setLevel("farming", 74)
        locOp("tithe_plant_seed_table", "Search", near = SEED_TABLE, radius = 3)
        idle(3)
        expectOnlyBit(31)
    }

    @Test
    fun GameTestState.`32 xeric's talisman charged and rubbed to xeric's heart`() = task(XericsTalismanScript::class) {
        give("xeric_talisman_empty")
        give("lizardman_fang", 10)
        useOnHeld("lizardman_fang", "xeric_talisman_empty")
        expectCarrying("xeric_talisman")
        expectNotCarrying("lizardman_fang")
        heldOp("xeric_talisman", "Rub", options = listOf("Xeric's Heart"))
        idle(8)
        expectNear(XERICS_HEART, radius = 3)
        expectOnlyBit(32)
    }

    /** Stand-in (Ryan minigame rule): talking to Captain Khaled with 49 Thieving. */
    @Test
    fun GameTestState.`33 an artefact for captain khaled`() = task(KourendHardScript::class) {
        setLevel("thieving", 49)
        talk("piscarilius_captain_khaled_default", at = KHALED)
        expectOnlyBit(33)
    }

    @Test
    fun GameTestState.`30 a zombie in the shayzien crypts`() = task(KourendHardScript::class) {
        // The crypt's lower level (plane 1): Wiki-map placement by area (npcs.toml).
        npcKilled("ds2_zombie_melee", at = CRYPT_ZOMBIE)
        expectOnlyBit(30)
    }

    @Test
    fun GameTestState.`a zombie killed outside the crypt sets nothing`() = task(KourendHardScript::class) {
        npcKilled("ds2_zombie_melee", at = WYRM)
        expectNoBits()
    }

    @Test
    fun GameTestState.`34 a wyrm in the karuulm slayer dungeon`() = task(KourendHardScript::class) {
        npcKilled("wyrm_dark", at = WYRM)
        expectOnlyBit(34)
    }

    @Test
    fun GameTestState.`38 elite - defeat skotizo`() = task(KourendHardScript::class) {
        npcKilled("cata_boss", at = SKOTIZO, scripted = true) // no world spawn: the lair spawns him on entry
        server("Kourend task varps == QH bit 38 only") { p ->
            assertEquals(1L shl 38, AchievementDiaries().taskBits(p, DiaryRegion.Kourend), "bits")
        }
        expectVarbit("kourend_elite_count", 1)
    }

    @Test
    fun GameTestState.`elise gives rada's blessing 3 after the medium claim`() =
        task(KourendEasyScript::class, KourendMediumScript::class, KourendHardScript::class) {
            setVarp("kourend_achievement_diary", ALL_EASY_MEDIUM_HARD1)
            setVarp("kourend_achievement_diary2", ALL_HARD2)
            setVarbit("kourend_easy_reward", 1)
            setVarbit("kourend_medium_reward", 1)
            relogHere()
            talk("elise_kourend_kebos_diary", at = ELISE, options = listOf("Bye!"))
            expectCarrying("zeah_blessing_hard")
            expectCarrying("diary_hard_lamp")
            expectVarbit("kourend_hard_reward", 1)
            relog()
            expectVarbit("kourend_hard_count", 10)
            expectVarbit("kourend_diary_hard_complete", 1)
        }

    private companion object {
        /** npcs_members.toml: death_troll_melee1 at 0_19_54_21_62 (south of Mount Quidamortem). */
        val QUIDAMORTEM_TROLLS = CoordGrid(19 * 64 + 21, 54 * 64 + 58, 0)
        /** npcs_members.toml: death_troll_melee1 at 0_44_56_36_7 (Death Plateau). */
        val DEATH_PLATEAU_TROLLS = CoordGrid(44 * 64 + 36, 56 * 64 + 3, 0)
        /** Cache map: wcguild_gatel/_r at 1657,3505/3504; the guild is west. */
        val GUILD_GATE = CoordGrid(1657, 3505, 0)
        val GUILD_OUTSIDE = CoordGrid(1658, 3505, 0)
        val GUILD_INSIDE = CoordGrid(1656, 3505, 0)
        /** Wiki "Lizardman shaman": a Lizardman Temple spawn. */
        val TEMPLE_SHAMAN = CoordGrid(1290, 10098, 0)
        /** Cache map: lovakite_rock2 (Quest Helper's 1438,3816). */
        val LOVAKITE = CoordGrid(1438, 3816, 0)
        /** Cache map: tithe_plant_seed_table. */
        val SEED_TABLE = CoordGrid(1802, 3503, 0)
        /** JewelleryBoxScript.XERIC: Xeric's Heart. */
        val XERICS_HEART = CoordGrid(1644, 3673, 0)
        /** npcs_members_infobox.toml: Captain Khaled at 0_28_58_54_42. */
        val KHALED = CoordGrid(28 * 64 + 54, 58 * 64 + 42, 0)
        /** Quest Helper KourendHard's killWyrm step. */
        val WYRM = CoordGrid(1282, 10189, 0)
        /** The crypt's lower level (plane 1), inside map square 23_155. */
        val CRYPT_ZOMBIE = CoordGrid(1500, 9950, 1)
        /** Skotizo's lair (specs/skotizo.toml spawn). */
        val SKOTIZO = CoordGrid(2271, 5661, 0)
        val ELISE = CoordGrid(1648, 3665, 0)
        /** QH KourendEasy bits 1-12, Medium 13-25, Hard 26-31 (varp 1) and 0-3 (varp 2). */
        const val ALL_EASY_MEDIUM_HARD1 = 0x3FFFFFE or (0x3F shl 26)
        const val ALL_HARD2 = 0xF
    }
}
