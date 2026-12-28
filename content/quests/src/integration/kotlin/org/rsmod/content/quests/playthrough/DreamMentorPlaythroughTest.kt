package org.rsmod.content.quests.playthrough

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.features.setSkillXpOverride
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.locs.water.WaterSources
import org.rsmod.content.quests.deathplateau.DeathPlateau.Companion.DEATH_PLATEAU
import org.rsmod.content.quests.dreammentor.DreamMentor
import org.rsmod.content.quests.dreammentor.DreamMentor.Companion.DREAM_MENTOR
import org.rsmod.content.quests.dreammentor.DreamMentorHooks
import org.rsmod.content.quests.druidicritual.DruidicRitual.Companion.DRUIDIC_RITUAL
import org.rsmod.content.quests.eadgarsruse.EadgarsRuse.Companion.EADGARS_RUSE
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.framework.questPoints
import org.rsmod.content.quests.framework.syncQuestPoints
import org.rsmod.content.quests.fremenniktrials.FremennikTrials.Companion.FREMENNIK_TRIALS
import org.rsmod.content.quests.junglepotion.JunglePotion.Companion.JUNGLE_POTION
import org.rsmod.content.quests.lostcity.LostCity.Companion.LOST_CITY
import org.rsmod.content.quests.lunardiplomacy.LunarDiplomacy.Companion.LUNAR_DIPLOMACY
import org.rsmod.content.quests.runemysteries.RuneMysteries.Companion.RUNE_MYSTERIES
import org.rsmod.content.quests.shilovillage.ShiloVillage.Companion.SHILO_VILLAGE
import org.rsmod.content.quests.trollstronghold.TrollStronghold.Companion.TROLL_STRONGHOLD
import org.rsmod.map.CoordGrid

/**
 * Dream Mentor, start to finish (OSRS Wiki walkthrough + Quick guide, Quest Helper stages):
 * Cyrisus in the Lunar Isle mine is fed (20 pieces, never a type from his last two) and talked
 * round (the transcript's conversations in order, the positive answer each time) through Quest
 * Helper's stages 4 -> 10 -> 12 -> 14 -> 16; 'Bird's-Eye' Jack's chest carries his armour (melee:
 * max stats make him a melee fighter); fully restored he is 18. Out of the cave (20), the
 * Oneiromancer's dream vial and the Potion of Shared Dreaming (24), the brazier, the dream: his four
 * fears killed in turn (26), and the Oneiromancer's ending.
 *
 * Requirements (Wiki): Lunar Diplomacy and its own chain, completed as prereqs.
 *
 * Same-thread: the quest framework's `QuestTalk` registry is global and reset per playthrough.
 */
@Execution(ExecutionMode.SAME_THREAD)
class DreamMentorPlaythroughTest {
    @Test
    fun GameTestState.`dream mentor playthrough`() =
        runPlaythrough(
            playthrough(DREAM_MENTOR, DreamMentor::class, WaterSources::class, TempSpawnsScript::class) {
                requirements()
                restoreCyrisus()
                makePotion()
                theDream()
                finish()
            }
        )

    private fun PlaythroughBuilder.requirements() {
        for (quest in listOf(LUNAR_DIPLOMACY, FREMENNIK_TRIALS, LOST_CITY, RUNE_MYSTERIES, SHILO_VILLAGE, JUNGLE_POTION, EADGARS_RUSE, DRUIDIC_RITUAL, TROLL_STRONGHOLD, DEATH_PLATEAU)) {
            completeOtherQuest(quest)
        }
        // Lunar Diplomacy's reward: the Moon Clan only talks to a seal holder (LunarIsleHooks).
        give("lunar_seal_of_passage")
        // Combat 85 (Wiki): 99 melee stats; melee outweighs ranged/magic, so he wants the melee set.
        for (stat in listOf("attack", "strength", "defence", "hitpoints")) setLevel(stat, 99)
        // Brought into the dream (Wiki, "The battles": "Strong melee armour, a shield with high ranged defence, and
        // plenty of high-healing food are recommended"; no item limit, prayers can't be used). Armour and weapon a
        // player with these requirements can wear (no quest needed): the four fears hit for real in strict mode
        // (strict run 52150026607: unarmed and bare, the Inadequacy killed him from 99 right after the scene).
        for (item in GEAR) {
            give(item)
            wear(item)
        }
        // Auto Retaliate off (the combat tab's own setting, kept with the save): he stands while the scene's last
        // line closes instead of walking into the Inadequacy with the talk still running.
        setVarp("option_nodef", 1)
    }

    /** Quick guide: crawl into the cave, talk to the fallen man, feed and talk him back to health. */
    private fun PlaythroughBuilder.restoreCyrisus() {
        standAt(MINE_TILE, teleport = true)
        expectNear(MINE_TILE, radius = 0, walkable = true)
        locOp("dream_cave_wall_entrance", "Crawl-through", near = DreamMentorHooks.MINE_ENTRANCE, radius = 2)
        expectNear(DreamMentorHooks.CAVE_SIDE, 2)
        talk("dream_cyrisus_unconscious", at = DreamMentorHooks.CYRISUS_AT, scripted = true, options = listOf("Yes."))
        expectState(DreamMentorHooks.STARTED)
        for (food in FOODS) give(food, 7)

        // 2 -> 4 -> 10: four pieces wake him ("Waking up").
        feed("dream_cyrisus_unconscious", 4)
        expectState(DreamMentorHooks.AWAKE)
        // 10 -> 12: three positive talks, four pieces (the fourth reaches the checkpoint: one more conversation).
        repeat(3) { talkRound("dream_cyrisus_barely_conscious") }
        feed("dream_cyrisus_barely_conscious", 3)
        feed("dream_cyrisus_barely_conscious", 1, options = nextPair())
        expectState(DreamMentorHooks.SITTING)
        // 12 -> 14: two talks, three pieces.
        repeat(2) { talkRound("dream_cyrisus_sitting") }
        feed("dream_cyrisus_sitting", 3)
        expectState(DreamMentorHooks.NAMED)
        // 14 -> 16: three talks, three pieces.
        repeat(3) { talkRound("dream_cyrisus_sitting") }
        feed("dream_cyrisus_sitting", 3)
        expectState(DreamMentorHooks.ARMAMENT)
        // 16: four talks ("Try and raise his Spirit"), the last six pieces, then his armour.
        repeat(4) { talkRound("dream_cyrisus", prefix = listOf("Try and raise his Spirit")) }
        feed("dream_cyrisus", 6)
        expectVarbit("dream_health", 100)
        expectVarbit("dream_spirit", 100)

        // 'Bird's-Eye' Jack in the Lunar Isle bank: the chest, and Cyrisus' bank (dream_armour).
        standAt(BY_JACK, teleport = true)
        talk("dream_birds_eye_jack", at = JACK, from = BY_JACK, options = listOf("Cyrisus in the mine")) // across the booth (ap)
        expectCarrying("dream_chest")
        for (slot in MELEE_SLOTS) ifButton("dream_armour:bank_layer", sub = slot)
        // Back down and through the crack; he takes the chest ("Talk about the Armament").
        standAt(MINE_TILE, teleport = true)
        locOp("dream_cave_wall_entrance", "Crawl-through", near = DreamMentorHooks.MINE_ENTRANCE, radius = 2)
        talk("dream_cyrisus", at = DreamMentorHooks.CYRISUS_AT, scripted = true, options = listOf("Talk about the Armament"))
        expectVarbit("dream_armament", 100)
        expectState(DreamMentorHooks.RESTORED)
    }

    /** Quick guide: crawl out, the Oneiromancer's vial, the potion (water, goutweed, ground astral rune). */
    private fun PlaythroughBuilder.makePotion() {
        locOp("dream_cave_wall_entrance", "Crawl-through", near = CAVE_EXIT, radius = 2)
        expectState(DreamMentorHooks.LEFT_CAVE)
        standAt(BY_ONEIROMANCER, teleport = true)
        talk("lunar_oneiromancer", at = ONEIROMANCER, options = speakAbout("Dream Mentor") + "Cyrisus.")
        expectState(DreamMentorHooks.POTION) // Quest Helper 24: from filling the vial to the last fight
        expectCarrying("dream_vial_empty")
        // Any water source fills it (WaterSources): the sink in the Moonclan houses.
        standAt(BY_SINK, teleport = true)
        useOnLoc("dream_vial_empty", "lunar_moonclan_sink_small", near = SINK, radius = 2)
        idle(3)
        expectCarrying("dream_vial_water")
        give("eadgar_goutweed_herb")
        useOnHeld("eadgar_goutweed_herb", "dream_vial_water")
        expectCarrying("dream_vial_weed")
        give("astralrune")
        give("hammer")
        useOnHeld("hammer", "astralrune")
        expectCarrying("dream_astral_shards")
        give("pestle_and_mortar")
        useOnHeld("pestle_and_mortar", "dream_astral_shards")
        expectCarrying("dream_groundastral")
        useOnHeld("dream_groundastral", "dream_vial_weed")
        expectCarrying("dream_vial_full")
        expectState(DreamMentorHooks.POTION)
    }

    /** Light the brazier, give Cyrisus the potion, and fight his fears (Quest Helper's order). */
    private fun PlaythroughBuilder.theDream() {
        // The last bank stop before the dream (Lunar Isle's bank): the Wiki's "good food such as sharks".
        give("shark", SHARKS)
        give("tinderbox")
        standAt(BY_BRAZIER_TILE, teleport = true)
        useOnLoc("tinderbox", "lunar_moonclan_brazier_multi", near = BRAZIER, radius = 2)
        expectVarbit("lunar_brazier_lit", 1)
        talk("dream_cyrisus_outsidebraziermulti", at = DreamMentorHooks.BY_BRAZIER, scripted = true, options = listOf("Yes, let's go!"))
        expectNear(DreamMentorHooks.ARENA_ENTRY, 2)
        // The Inadequacy waits out the 20-line scene ("Cyrisus' Courage"): nobody is hurt in it (strict run 52148031609
        // step 104: he attacked through it and killed a 99 Hitpoints player).
        // He attacks once the last line closes: at most one of his shots (max 20, DreamMentorHooks.SHOT_MAX; the player
        // is 13 tiles off, so ranged) can land in the 2 ticks the talk settles. Through the scene he killed a 99.
        server("unhurt by the scene") { player ->
            check(player.hitpoints >= player.baseHitpointsLvl - INADEQUACY_SHOT_MAX) { "hurt in the scene: ${player.hitpoints}/${player.baseHitpointsLvl}" }
        }
        expectVarbit("dream_cutscene_seen", 1)
        expectNotCarrying("dream_vial_full")
        // The Illusive's death opens "Defeating the Illusive" (killSpawned drives it), then back to
        // Lunar Isle by the brazier.
        // Each fear attacks as it spawns (Wiki max hits 18/20+, 24, 26, 8): a shark first whenever below 60%.
        for (fear in FEARS) {
            eatIfBelow("shark", EAT_BELOW)
            killSpawned(fear, near = DreamMentorHooks.FEAR_POST, radius = 16)
        }
        idle(2)
        expectState(DreamMentorHooks.CONQUERED)
        expectNear(DreamMentorHooks.BY_BRAZIER, 2)
    }

    /** The Oneiromancer: "Cyrisus." ends it. */
    private fun PlaythroughBuilder.finish() {
        // Baseline right before the reward talk (the dream's combat gave hitpoints xp already).
        var qpBefore = 0
        var hpBefore = 0
        var magicBefore = 0
        server("reward baseline at 1x") {
            it.setSkillXpOverride(stats.hitpoints, 1.0)
            it.setSkillXpOverride(stats.magic, 1.0)
            hpBefore = it.statMap.getFineXP(stats.hitpoints)
            magicBefore = it.statMap.getFineXP(stats.magic)
            it.syncQuestPoints() // the setup's prereqs count too; completion recomputes
            qpBefore = it.questPoints
        }
        standAt(BY_ONEIROMANCER, teleport = true)
        talk("lunar_oneiromancer", at = ONEIROMANCER, options = speakAbout("Dream Mentor") + "Cyrisus.")
        expectComplete()
        expectCarrying("dream_lantern")
        server("2 qp, 15,000 hitpoints + 10,000 magic xp (Wiki)") {
            assertEquals(2, it.questPoints - qpBefore)
            assertEquals(150000, it.statMap.getFineXP(stats.hitpoints) - hpBefore)
            assertEquals(100000, it.statMap.getFineXP(stats.magic) - magicBefore)
        }
    }

    /** The transcript's conversations run in order (dream_spirit_ques); each pair is the opener and his positive answer. */
    private var conversation = 0

    private fun nextPair(): List<String> = CONVERSATIONS[conversation++ % CONVERSATIONS.size]

    private fun PlaythroughBuilder.talkRound(npc: String, prefix: List<String> = emptyList()) {
        talk(npc, at = DreamMentorHooks.CYRISUS_AT, scripted = true, options = prefix + nextPair())
    }

    /** [count] pieces, rotating three foods (he refuses one of his last two). */
    private var fed = 0

    private fun PlaythroughBuilder.feed(npc: String, count: Int, options: List<String> = emptyList()) {
        repeat(count) { i ->
            val food = FOODS[fed++ % FOODS.size]
            useOnNpc(food, npc, at = DreamMentorHooks.CYRISUS_AT, scripted = true, options = if (i == count - 1) options else emptyList())
        }
    }

    private companion object {
        /**
         * The mine's side of the crack, where the crawl out lands (DreamMentorHooks.MINE_SIDE). It was 2335,10347: north
         * of the crack (2335,10346, the mine's north wall), inside the wall, a tile with no way out (strict run 52079445491).
         */
        val MINE_TILE = DreamMentorHooks.MINE_SIDE
        val JACK = CoordGrid(2099, 3921, 0) // Quest Helper; the cache npc spawn
        val BY_JACK = CoordGrid(2099, 3919, 0)
        val FOODS = listOf("cabbage", "potato", "onion")
        val CAVE_EXIT = CoordGrid(2341, 10355, 2) // the crack's cave side
        val ONEIROMANCER = CoordGrid(2151, 3868, 0) // Quest Helper
        val BY_ONEIROMANCER = CoordGrid(2150, 3866, 0)
        val SINK = CoordGrid(2076, 3899, 0)
        val BY_SINK = CoordGrid(2076, 3898, 0)
        val BRAZIER = CoordGrid(2072, 3911, 0)
        val BY_BRAZIER_TILE = CoordGrid(2072, 3909, 0)
        val FEARS = listOf("dream_inadequacy", "dream_everlasting", "dream_untouchable", "dream_illusive")

        /** Melee armour (no quest needed: rune platebody would need Dragon Slayer), a kiteshield, a whip (70 Attack). */
        val GEAR = listOf("rune_full_helm", "rune_chainbody", "rune_platelegs", "rune_kiteshield", "abyssal_whip")
        const val SHARKS = 10
        const val EAT_BELOW = 60

        /** The Inadequacy's ranged max (DreamMentorHooks.SHOT_MAX; Wiki "20+"). */
        const val INADEQUACY_SHOT_MAX = 20

        /** Bank slots of the melee set: abyssal whip, dragon med helm, Ahrim's robetop, Ahrim's robeskirt, ranger boots. */
        val MELEE_SLOTS = listOf(19, 15, 2, 27, 30)

        val CONVERSATIONS =
            listOf(
                listOf("Just don't worry.", "Of course."),
                listOf("You're looking better now.", "Well, you look and sound more lively."),
                listOf("Are you looking forward to getting out?", "That's the spirit!"),
                listOf("You seem like a nice guy.", "Just being honest."),
                listOf("When we get out of here I'll buy you a drink!", "Whatever and wherever you want - my treat."),
                listOf("I'm very impressed you managed to get into this cave.", "I would have given up personally."),
                listOf("You'll survive this easily.", "Think of all the places you can visit when you get out!"),
                listOf("What are you going to do when you get out of here?", "That's up to you. You could travel with me!"),
                listOf("It's a good thing you have me to look after you.", "Not that I'm bragging or anything."),
                listOf("Not long now and you'll be back on your feet!", "On whether you mind me helping you further."),
                listOf("You're sounding much better.", "If you need anything, just let me know."),
                listOf("It's quite cosy in here.", "The perfect environment for getting back on your feet!"),
                listOf("You're very safe in this little cave.", "The suqah will never fit through that tunnel."),
                listOf("Tell me a bit about yourself.", "Fishing!"),
            )
    }
}
