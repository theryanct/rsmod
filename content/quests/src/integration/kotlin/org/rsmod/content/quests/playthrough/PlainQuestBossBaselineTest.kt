package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.varps
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.toolkit.QuestBossFight // Not used here: makes affected_tests.py run this test when the boss template changes.
import org.rsmod.content.bosses.toolkit.SelfStartingBosses
import org.rsmod.content.areas.misc.worldspawns.WikiAggression
import org.rsmod.content.quests.ascentofarceuus.ArcTracking
import org.rsmod.content.quests.betweenarock.RockMine
import org.rsmod.content.quests.corsaircurse.CorsairCurse
import org.rsmod.content.quests.demonslayer.DemonSlayer
import org.rsmod.content.quests.depthsofdespair.DepthsOfDespair
import org.rsmod.content.quests.deserttreasure.DesertTreasureIce
import org.rsmod.content.quests.deserttreasure.DesertTreasureShadow
import org.rsmod.content.quests.deserttreasure.DesertTreasureSmoke
import org.rsmod.content.quests.dragonslayer.DragonSlayer
import org.rsmod.content.quests.dreammentor.DreamMentor
import org.rsmod.content.quests.dttd.DeathToTheDorgeshuun
import org.rsmod.content.quests.fairytale1.FairytaleI
import org.rsmod.content.quests.familycrest.FamilyCrest
import org.rsmod.content.quests.fightarena.FightArena
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.fremenniktrials.FremennikTrials
import org.rsmod.content.quests.grandtree.GrandTree
import org.rsmod.content.quests.hauntedmine.HauntedMine
import org.rsmod.content.quests.holygrail.HolyGrail
import org.rsmod.content.quests.insearchofthemyreque.InSearchOfTheMyreque
import org.rsmod.content.quests.legends.LegendsQuest
import org.rsmod.content.quests.lostcity.LostCity
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy
import org.rsmod.content.quests.mountaindaughter.MountainDaughter
import org.rsmod.content.quests.onesmallfavour.OsfWorld
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik
import org.rsmod.content.quests.shadowofthestorm.ShadowOfTheStorm
import org.rsmod.content.quests.shilovillage.ShiloDungeons
import org.rsmod.content.quests.slugmenace.SlugMenace
import org.rsmod.content.quests.soulsbane.SoulsBane
import org.rsmod.content.quests.swansong.SwanSong
import org.rsmod.content.quests.taleoftherighteous.TotrCave
import org.rsmod.content.quests.tarnslair.TarnsLair
import org.rsmod.content.quests.templeofikov.TempleOfIkov
import org.rsmod.content.quests.treegnomevillage.TreeGnomeVillage
import org.rsmod.content.quests.vampyreslayer.VampyreSlayer
import org.rsmod.content.quests.whatliesbelow.WhatLiesBelow
import org.rsmod.content.quests.witchshouse.WitchsHouse
import org.rsmod.content.quests.zogre.ZogreFleshEaters
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Quest bosses with one attack fight on the boss template exactly as they did before it ([BossFightLog],
 * `boss-baseline/<npc>.txt`, recorded on the code before the change). The random numbers are the same every time, so any
 * difference is one a player notices. On an empty field, with their quest's script loaded.
 *
 * To record one on purpose: run its test, and keep what it prints between BOSS-BASELINE-BEGIN and -END.
 */
@Execution(ExecutionMode.SAME_THREAD)
class PlainQuestBossBaselineTest {
    @Test fun GameTestState.khazard_warlord() = recorded("khazard_warlord_combat", TreeGnomeVillage::class)

    @Test fun GameTestState.witchs_experiment_1() = recorded("shapeshifterglob", WitchsHouse::class)

    @Test fun GameTestState.witchs_experiment_2() = recorded("shapeshifterspider", WitchsHouse::class)

    @Test fun GameTestState.witchs_experiment_3() = recorded("shapeshifterbear", WitchsHouse::class)

    @Test fun GameTestState.witchs_experiment_4() = recorded("shapeshifterwolf", WitchsHouse::class)

    @Test fun GameTestState.nazastarool_zombie() = recorded("zq_mainzombie1", ShiloDungeons::class)

    @Test fun GameTestState.nazastarool_skeleton() = recorded("zq_mainzombie2", ShiloDungeons::class)

    @Test fun GameTestState.nazastarool_ghost() = recorded("zq_mainzombie3", ShiloDungeons::class)

    @Test fun GameTestState.the_kendal() = recorded("mdaughter_bearman_fighter", MountainDaughter::class)

    @Test fun GameTestState.sand_snake() = recorded("hosidiusquest_snake", DepthsOfDespair::class)

    @Test fun GameTestState.trapped_soul() = recorded("arcquest_soul", ArcTracking::class)

    @Test fun GameTestState.tanglefoot() = recorded("fairy_tanglefoot", FairytaleI::class)

    @Test fun GameTestState.black_knight_titan() = recorded("black_knight_titan", HolyGrail::class)

    @Test fun GameTestState.tree_spirit() = recorded("tree_spirit", LostCity::class)

    @Test fun GameTestState.skeleton_hellhound() = recorded("skeleton_hellhound", InSearchOfTheMyreque::class)

    @Test fun GameTestState.me() = recorded("quest_lunar_mirror_of_player", LunarDiplomacy::class)

    @Test fun GameTestState.me_female() = recorded("quest_lunar_mirror_of_player_female", LunarDiplomacy::class)

    @Test fun GameTestState.bouncer() = recorded("arena_bouncer", FightArena::class)

    @Test fun GameTestState.black_demon() = recorded("grandtree_blackdemon", GrandTree::class)

    @Test fun GameTestState.evil_chicken() = recorded("chickenquest_evil_chicken", RfdAmik::class)

    @Test fun GameTestState.the_everlasting() = recorded("dream_everlasting", DreamMentor::class)

    @Test fun GameTestState.the_untouchable() = recorded("dream_untouchable", DreamMentor::class)

    @Test fun GameTestState.chronozon() = recorded("chronozon", FamilyCrest::class)

    @Test fun GameTestState.king_roald() = recorded("surok_king", WhatLiesBelow::class)

    @Test fun GameTestState.fareed() = recorded("firediamond_firewarrior", DesertTreasureSmoke::class)

    @Test fun GameTestState.kamil() = recorded("icediamond_icewarrior", DesertTreasureIce::class)

    @Test fun GameTestState.damis() = recorded("fd_damis_normal", DesertTreasureShadow::class)

    @Test fun GameTestState.damis_second_form() = recorded("fd_damis_tougher", DesertTreasureShadow::class)

    @Test fun GameTestState.nezikchened() = recorded("nezikchened", LegendsQuest::class)

    @Test fun GameTestState.agrith_naar() = recorded("agrith_naar", ShadowOfTheStorm::class)

    @Test fun GameTestState.slagilith() = recorded("slagilith", OsfWorld::class)

    @Test fun GameTestState.corrupt_lizardman() = recorded("shayzienquest_lizardman_boss", TotrCave::class)

    @Test fun GameTestState.ithoi() = recorded("corscurs_navigator_combat", CorsairCurse::class)

    @Test fun GameTestState.count_draynor() = recorded("count_draynor", VampyreSlayer::class)

    @Test fun GameTestState.delrith() = recorded("delrith", DemonSlayer::class)

    @Test fun GameTestState.lucien() = recorded("ikov_lucien2", TempleOfIkov::class)

    @Test fun GameTestState.slash_bash() = recorded("zogre_slash_bash", ZogreFleshEaters::class)

    @Test fun GameTestState.angry_unicorn() = recorded("soulbane_anger_unicorn", SoulsBane::class)

    @Test fun GameTestState.angry_bear() = recorded("soulbane_anger_bear", SoulsBane::class)

    @Test fun GameTestState.angry_giant_rat() = recorded("soulbane_anger_rat", SoulsBane::class)

    @Test fun GameTestState.angry_goblin() = recorded("soulbane_anger_goblin", SoulsBane::class)

    @Test fun GameTestState.sigmund() = recorded("dttd_sigmund_melee", DeathToTheDorgeshuun::class)

    @Test fun GameTestState.arzinian_avatar_strength_125() = recorded("dwarf_rock_avatar_warrior_green", RockMine::class)

    @Test fun GameTestState.arzinian_avatar_strength_75() = recorded("dwarf_rock_avatar_warrior_yellow", RockMine::class)

    @Test fun GameTestState.arzinian_avatar_ranging_125() = recorded("dwarf_rock_avatar_archer_green", RockMine::class)

    @Test fun GameTestState.arzinian_avatar_ranging_75() = recorded("dwarf_rock_avatar_archer_yellow", RockMine::class)

    @Test fun GameTestState.arzinian_avatar_magic_125() = recorded("dwarf_rock_avatar_mage_green", RockMine::class)

    @Test fun GameTestState.arzinian_avatar_magic_75() = recorded("dwarf_rock_avatar_mage_yellow", RockMine::class)

    @Test fun GameTestState.koschei_1() = recorded("viking_enemy1", FremennikTrials::class)

    @Test fun GameTestState.koschei_2() = recorded("viking_enemy2", FremennikTrials::class)

    @Test fun GameTestState.koschei_3() = recorded("viking_enemy3", FremennikTrials::class)

    @Test fun GameTestState.koschei_4() = recorded("viking_enemy4", FremennikTrials::class)

    @Test fun GameTestState.melzar_the_mad() = recorded("melzar_the_mad", DragonSlayer::class)

    @Test fun GameTestState.mutant_tarn() = recorded("lotr_tran_razorlor_mutant", TarnsLair::class)

    @Test fun GameTestState.tarn_ghost() = recorded("lotr_tran_razorlor_ghost", TarnsLair::class)

    @Test fun GameTestState.sea_troll_queen() = recorded("swan_seatroll_queen", SwanSong::class)

    @Test fun GameTestState.slug_prince() = recorded("slug2_the_slug_prince", SlugMenace::class)

    @Test fun GameTestState.treus_dayth() = recorded("hauntedmine_boss_ghost", HauntedMine::class)

    class Deps @Inject constructor()

    private fun GameTestState.recorded(npc: String, quest: KClass<out PluginScript>) =
        BossBaseline.check(npc, SERIES.map { fight(npc, quest, it) })

    private fun GameTestState.fight(npc: String, quest: KClass<out PluginScript>, series: FightSeries): BossFightLog {
        var log: BossFightLog? = null
        // SelfStartingBosses too: it starts each quest boss whose spec says starts_itself (Melzar), and with it his
        // attack picker. Without it the test fought with the picker another world in the JVM had registered, with that
        // world's random (the booted server's, seeded by the clock, when run alone): r67 focused 52395776885.
        val scripts = CombatScripts.scripts + listOf(SelfStartingBosses::class, FightWorld::class, TempSpawnsScript::class, quest)
        val modules = StrictScripts.childModule(all = false, extra = CombatScripts.MODULES)
        runInjectedGameTest(Deps::class, modules, *scripts.toTypedArray()) {
            for (dx in -32..32 step 8) for (dz in -32..32 step 8) allocZoneCollision(FIELD.translate(dx, dz))
            player.placeAt(FIELD)
            // Auto Retaliate off: only the boss fights.
            player.setVarp(varps.option_nodef, 1)
            advance(ticks = 5)
            // Who attacks on sight, as on the live server. Shared by all tests in this JVM, so not left to the one before.
            WikiAggression.apply(npcTypes.values)
            val type = npcTypes.values.first { it.internalName == npc }
            if (series === SERIES.first()) {
                println(
                    "NPC-STATS $npc hitpoints=${type.hitpoints} attack=${type.attack} strength=${type.strength} " +
                        "defence=${type.defence} ranged=${type.ranged} magic=${type.magic} size=${type.size} timer=${type.timer} " +
                        "speed=${type.paramOrNull(params.attackrate)} strength_bonus=${type.paramOrNull(params.melee_strength)} " +
                        "anims=${listOf(params.attack_anim, params.defend_anim, params.death_anim).map { type.paramOrNull(it)?.internalName }} " +
                        "wander=${type.wanderRange} max=${type.maxRange} move=${type.moveRestrict}"
                )
            }
            val boss = spawnNpc(FIELD.translate(2, 0), type)
            boss.infoProtocol = ShownNpcInfo
            val corners = listOf(-7 to -7, -7 to 9, 9 to -7, 9 to 9).map { (dx, dz) -> FIELD.translate(dx, dz) }
            boss.opPlayer2(player)
            log = BossFightLog(this, boss, FightWorld.repo, series, corners, engage = { boss.opPlayer2(player) }).record()
            assertTrue(boss.isSlotAssigned, "$npc is gone")
        }
        return checkNotNull(log) { "$npc: ${series.name} wasn't recorded" }
    }

    private object ShownNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private companion object {
        val FIELD = CoordGrid(6400, 6400)
        val LOW_DEFENCE = CombatStats(attack = 60, strength = 60, defence = 1, hitpoints = 99, ranged = 60, magic = 1, prayer = 60)
        val ARMOURED = CombatStats(attack = 75, strength = 75, defence = 75, hitpoints = 99, ranged = 75, magic = 75, prayer = 75)
        val RUNE =
            mapOf(
                Wearpos.Hat to "rune_full_helm",
                Wearpos.Torso to "rune_platebody",
                Wearpos.Legs to "rune_platelegs",
                Wearpos.LeftHand to "rune_kiteshield",
                Wearpos.RightHand to "abyssal_whip",
            )
        val SERIES =
            listOf(
                FightSeries("near, no defence", near = true, attacks = 300, levels = LOW_DEFENCE),
                FightSeries("near, rune armour, levels 75", near = true, attacks = 150, levels = ARMOURED, worn = RUNE, start = 1_000),
                FightSeries("near, protection prayers", near = true, attacks = 50, levels = LOW_DEFENCE, protected = true, start = 2_000),
                FightSeries("away, no defence", near = false, attacks = 25, levels = LOW_DEFENCE, start = 3_000),
            )
    }
}
