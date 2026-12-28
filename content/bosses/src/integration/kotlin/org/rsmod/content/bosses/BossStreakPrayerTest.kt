package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SpecPrayerSwitch
import org.rsmod.content.bosses.toolkit.BossStreakPrayer
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType
import org.rsmod.map.CoordGrid

/**
 * `prayer_switch` ([BossStreakPrayer]), Mezan's numbers (Wiki "Twilight's Promise": "he will start praying against the
 * one currently being used every four attacks. If no attack style is used 4 times in a row ... then he will never use
 * protection prayers"): no prayer at first, the switch on the 4th hit of one style in a row, a broken row starts again,
 * typeless hits change nothing, his lines in turn. Without the key he has no prayer at all.
 */
class BossStreakPrayerTest {
    @Test
    fun GameTestState.`four in a row of one style and he protects it, from then on`() = runGameTest {
        val npc = anyNpc()
        val prayer = BossStreakPrayer(SpecPrayerSwitch(4, listOf("one", "two")))
        val said = ArrayList<String?>()
        fun hit(type: HitType, damage: Int = 5): Int = prayer.hit(npc, type, damage) { _, line -> said += line }
        check(prayer.protecting(npc) == null) { "a prayer before any hit" }
        repeat(3) { check(hit(HitType.Melee) == 5) { "an early melee hit was blocked" } }
        check(prayer.protecting(npc) == null) { "switched on 3 in a row" }
        // The 4th still lands: he prays as it hits him.
        check(hit(HitType.Melee, 0) == 0 && prayer.protecting(npc) == HitType.Melee) { "no switch on the 4th (a 0 counts)" }
        check(hit(HitType.Melee) == 0) { "melee went through his prayer" }
        check(hit(HitType.Magic) == 5) { "magic was blocked" }
        check(said == listOf("one")) { "his line: $said" }
        repeat(3) { hit(HitType.Magic) }
        check(prayer.protecting(npc) == HitType.Magic && said == listOf("one", "two")) { "${prayer.protecting(npc)}, $said" }
    }

    @Test
    fun GameTestState.`a broken row starts again and typeless hits change nothing`() = runGameTest {
        val npc = anyNpc()
        val prayer = BossStreakPrayer(SpecPrayerSwitch(4, emptyList()))
        var switches = 0
        fun hit(type: HitType): Int = prayer.hit(npc, type, 7) { _, line -> check(line == null) { "a line with no say" }; switches++ }
        // The Wiki's way round it: three melee, one ranged, again and again.
        repeat(5) {
            repeat(3) { hit(HitType.Melee) }
            hit(HitType.Ranged)
        }
        check(switches == 0 && prayer.protecting(npc) == null) { "switched though no style was used 4 times in a row" }
        // The loop ended on a ranged hit: two more make three in a row, one short of his switch.
        repeat(2) { hit(HitType.Ranged) }
        check(hit(HitType.Typeless) == 7 && prayer.protecting(npc) == null) { "typeless counted or blocked" }
        hit(HitType.Ranged)
        check(prayer.protecting(npc) == HitType.Ranged) { "typeless broke the row" }
        prayer.stop(npc)
        check(prayer.protecting(npc) == null) { "stopped, still praying" }
    }

    /**
     * Wiki "Knight of Varlamore (Twilight's Promise)": "This is not the case with magic, where splashing an attack will not
     * contribute to him changing styles." A magic hit of 0 neither counts nor breaks a row; a melee 0 still counts.
     */
    @Test
    fun GameTestState.`a magic splash neither counts nor breaks the row`() = runGameTest {
        val npc = anyNpc()
        val prayer = BossStreakPrayer(SpecPrayerSwitch(4, emptyList()))
        fun hit(type: HitType, damage: Int): Int = prayer.hit(npc, type, damage) { _, _ -> }
        repeat(3) { hit(HitType.Magic, 6) }
        repeat(5) { check(hit(HitType.Magic, 0) == 0) { "a splash did damage" } }
        check(prayer.protecting(npc) == null) { "splashes counted: ${prayer.protecting(npc)}" }
        hit(HitType.Magic, 6)
        check(prayer.protecting(npc) == HitType.Magic) { "the 4th real magic hit didn't switch him" }
        // A splash in a melee row doesn't break it either.
        repeat(3) { hit(HitType.Melee, 4) }
        hit(HitType.Magic, 0)
        hit(HitType.Melee, 4)
        check(prayer.protecting(npc) == HitType.Melee) { "a splash broke the melee row: ${prayer.protecting(npc)}" }
    }

    /** Each npc's row is his own: two players' Mezans count apart, and a despawned one loses his prayer. */
    @Test
    fun GameTestState.`two npcs count apart and a deleted one forgets`() = runGameTest {
        val first = anyNpc()
        val second = spawnNpc(SPOT.translate(3, 0), npcTypes.values.first { it.internalName == "tormented_demon_quest_1" })
        val prayer = BossStreakPrayer(SpecPrayerSwitch(4, emptyList()))
        repeat(3) { prayer.hit(first, HitType.Ranged, 2) { _, _ -> } }
        repeat(3) { prayer.hit(second, HitType.Ranged, 2) { _, _ -> } }
        check(prayer.protecting(first) == null && prayer.protecting(second) == null) { "one npc's hits counted for the other" }
        prayer.hit(first, HitType.Ranged, 2) { _, _ -> }
        check(prayer.protecting(first) == HitType.Ranged && prayer.protecting(second) == null) { "the switch spread" }
        prayer.stop(first)
        check(prayer.protecting(first) == null && prayer.protecting(second) == null) { "stop kept a prayer" }
    }

    /** The default switch shows his overhead icon and says his line on a real npc. */
    @Test
    fun GameTestState.`the default switch shows on the npc`() = runGameTest {
        val npc = anyNpc()
        val prayer = BossStreakPrayer(SpecPrayerSwitch(2, listOf("Shield me!")))
        prayer.hit(npc, HitType.Ranged, 3)
        prayer.hit(npc, HitType.Ranged, 3)
        check(prayer.protecting(npc) == HitType.Ranged) { "no switch" }
    }

    /** in_a_row 1 (Sigmund): the first hit of a style lands, the next of it is blocked; each new style lands once. */
    @Test
    fun GameTestState.`one in a row, the first hit of each style lands and its line is the style's`() = runGameTest {
        val npc = anyNpc()
        val prayer = BossStreakPrayer(SpecPrayerSwitch(1, emptyList(), mapOf("melee" to "not melee", "magic" to "not magic")))
        val said = ArrayList<String?>()
        fun hit(type: HitType): Int = prayer.hit(npc, type, 5) { _, line -> said += line }
        check(hit(HitType.Melee) == 5 && prayer.protecting(npc) == HitType.Melee) { "the first melee hit: ${prayer.protecting(npc)}" }
        check(hit(HitType.Melee) == 0) { "a second melee hit went through" }
        check(hit(HitType.Magic) == 5 && prayer.protecting(npc) == HitType.Magic) { "the first magic hit: ${prayer.protecting(npc)}" }
        check(hit(HitType.Magic) == 0) { "a second magic hit went through" }
        // Ranged has no line of its own: he switches and says nothing.
        check(hit(HitType.Ranged) == 5 && prayer.protecting(npc) == HitType.Ranged) { "the first ranged hit: ${prayer.protecting(npc)}" }
        check(said == listOf("not melee", "not magic", null)) { "his lines: $said" }
    }

    /** The quest's lock (Sigmund once Zanik joins): ranged is blocked from then on, melee and magic always land. */
    @Test
    fun GameTestState.`a locked prayer never switches`() = runGameTest {
        val npc = anyNpc()
        val prayer = BossStreakPrayer(SpecPrayerSwitch(1, emptyList()))
        val said = ArrayList<String?>()
        fun hit(type: HitType): Int = prayer.hit(npc, type, 5) { _, line -> said += line }
        hit(HitType.Melee)
        prayer.lock(npc, HitType.Ranged, "the goblin!") { _, line -> said += line }
        check(prayer.protecting(npc) == HitType.Ranged) { "the lock: ${prayer.protecting(npc)}" }
        repeat(3) {
            check(hit(HitType.Melee) == 5) { "melee blocked after the lock" }
            check(hit(HitType.Magic) == 5) { "magic blocked after the lock" }
            check(hit(HitType.Ranged) == 0) { "ranged went through the lock" }
        }
        check(prayer.protecting(npc) == HitType.Ranged) { "switched after the lock: ${prayer.protecting(npc)}" }
        prayer.lock(npc, HitType.Ranged, "the goblin!") { _, line -> said += line }
        check(said == listOf(null, "the goblin!")) { "his lines: $said" }
        prayer.stop(npc)
        check(prayer.protecting(npc) == null) { "the lock outlived him" }
    }

    /** Without the key a quest boss has no prayer: nothing reads one. */
    @Test
    fun `without prayer_switch he prays against nothing`() {
        val without = BossSpecLoader.parseText("quest", BOSS)
        check(without.npc.prayerSwitch == null) { "a prayer from nowhere: ${without.npc.prayerSwitch}" }
        val with = BossSpecLoader.parseText("quest", BOSS.replace("main = \"x\"\n", "main = \"x\"\nprayer_switch = { in_a_row = 4 }\n"))
        check(with.npc.prayerSwitch == SpecPrayerSwitch(4, emptyList())) { "prayer_switch isn't read: ${with.npc.prayerSwitch}" }
    }

    private fun GameTestScope.anyNpc(): Npc {
        allocZoneCollision(SPOT)
        return spawnNpc(SPOT, npcTypes.values.first { it.internalName == "tormented_demon_quest_1" })
    }

    private companion object {
        val SPOT = CoordGrid(6400, 6400)
        const val BOSS =
            "key = \"quest\"\nquest_boss = true\ndisplay = \"Quest\"\nwiki_page = \"Quest\"\n[npc]\nmain = \"x\"\n" +
                "[[attacks]]\nname = \"hit\"\nstyle = \"melee_slash\"\nmax_hit = 7\nrange = 1\nspeed = 4\n"
    }
}
