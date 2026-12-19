package org.rsmod.content.quests.playthrough

import java.io.File
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.annotations.InternalApi
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.stats
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.stat
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.quests.bigchompy.BigChompy
import org.rsmod.content.quests.framework.BuiltQuests
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.applyCompletionVars
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.monkeymadness1.MonkeyMadnessI
import org.rsmod.content.quests.recipefordisaster.RecipeForDisaster
import org.rsmod.content.quests.recipefordisaster.amik.RfdAmik
import org.rsmod.content.quests.recipefordisaster.awowogei.HotRocks
import org.rsmod.content.quests.recipefordisaster.awowogei.RfdAwowogei
import org.rsmod.content.quests.recipefordisaster.awowogei.SnakePit
import org.rsmod.content.quests.recipefordisaster.dave.RfdDave
import org.rsmod.content.quests.recipefordisaster.ogre.RfdOgre
import org.rsmod.content.quests.recipefordisaster.pirate.RfdPirate
import org.rsmod.game.entity.Npc
import org.rsmod.game.hit.HitType
import org.rsmod.game.obj.Obj
import org.rsmod.game.obj.ObjEntity
import org.rsmod.game.obj.ObjScope
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.varbit.UnpackedVarBitType
import org.rsmod.map.CoordGrid
import org.rsmod.map.zone.ZoneKey

/**
 * What the Recipe for Disaster playthroughs shorten, done as a player does it, with every live script: the
 * monsters are attacked with a click and fought until they die, hitting back, and what the quest needs is
 * taken from the floor; the rocks are picked up; the cat catches a hell-rat; the hot coals are walked over.
 *
 * Level 75 stats, ordinary gear, sharks and prayer potions, used with a click; health is never refilled in a fight.
 * Monsters and rocks stand where the world's spawn files put them (the test world doesn't load those files
 * itself); the Evil Chicken and the Jubbly are brought by the quest. The finale's difficulty is not judged.
 */
@Execution(ExecutionMode.SAME_THREAD)
class RfdRealFightsTest {
    @Test
    fun GameTestState.`pirate pete's rocks, mudskippers and crab`() = play { w ->
        w.state(RfdPirate.RFD_PIRATE, RfdPirate.GEARED)
        w.teleport(RfdPirate.PORT_KHAZARD)
        for (obj in listOf("hundred_pirate_diving_helmet", "hundred_pirate_diving_backpack", "rune_scimitar")) w.wear(obj)
        w.must("give shark 10")
        w.must("npc murphy Talk-to \"Talk about Recipe for Disaster.\" \"Yes, Let's go diving.\"")
        w.near(RfdPirate.SEABED_ARRIVAL, 2)
        w.must("npc 100_pirate_mogre_nung Talk-to")
        w.expectState(RfdPirate.RFD_PIRATE, RfdPirate.NUNG_TASK)

        val rocks = spawnedObjs("hundred_pirate_rock")
        check(rocks.size >= ROCKS) { "only ${rocks.size} rocks in the spawn files" }
        w.session.handle("walk ${RfdPirate.CAVE_OUTSIDE.x} ${RfdPirate.CAVE_OUTSIDE.z} ${RfdPirate.CAVE_OUTSIDE.level}")
        val rock = w.obj("hundred_pirate_rock")
        for (tile in rocks) {
            val entity = ObjEntity(rock.id, count = 1, scope = ObjScope.Perm.id)
            w.deps.objRepo.add(Obj(tile, entity, creationCycle = 0, receiverId = Obj.NULL_OBSERVER_ID), Int.MAX_VALUE)
        }
        for (n in 1..ROCKS) {
            val lying = checkNotNull(w.onFloor(rock, w.at, 12)) { "no rock left on the floor for number $n" }
            w.click { w.player.opObj3(lying) }
            w.until(20, "rock $n at ${lying.coords} picked up") { w.varbit("hundred_pirate_rocks") == n }
            w.say("rock $n taken from ${lying.coords}, standing at ${w.at}")
            w.tick(3)
            w.session.handle("close")
        }

        w.must("loc seabed2_cavewall_mudskipper_caveentrancel Enter")
        w.near(RfdPirate.CAVE_INSIDE, 1)
        val skippers = w.placeSpawns("hundred_pirate_giant_mudskipper")
        var hurt = 0
        for (i in 0 until HIDES) {
            hurt += w.fight(skippers[i])
            w.take("hundred_pirate_mudskipper_hide", near = skippers[i].coords)
        }
        check(hurt > 0) { "no mudskipper ever hurt the player" }
        w.must("loc seabed2_cavewall_mudskipper_caveexitl Exit")
        w.must("npc 100_pirate_mogre_nung Talk-to")
        w.expectState(RfdPirate.RFD_PIRATE, RfdPirate.HIDES_DONE)
        w.must("give needle")
        w.must("give bronzecraftwire 3")
        w.must("npc 100_pirate_mogre_nung Talk-to")
        w.expectState(RfdPirate.RFD_PIRATE, RfdPirate.PEN_OPEN)

        w.session.handle("walk ${RfdPirate.PEN_OUTSIDE.x} ${RfdPirate.PEN_OUTSIDE.z} ${RfdPirate.PEN_OUTSIDE.level}")
        w.must("loc pen_wall_doorl Open")
        w.near(RfdPirate.PEN_INSIDE, 1)
        hurt = 0
        for ((i, crab) in w.placeSpawns("hundred_pirate_giant_crab").withIndex()) {
            if (i > 0 && hurt > 0) break // One is enough; more only until one has hit back.
            hurt += w.fight(crab)
            if (i == 0) w.take("hundred_pirate_giant_crab_meat", near = crab.coords)
        }
        check(hurt > 0) { "no crab ever hurt the player" }
        w.must("loc pen_wall_doorl Open")
        w.near(RfdPirate.PEN_OUTSIDE, 1)
    }

    @Test
    fun GameTestState.`the evil chicken and a black dragon`() = play { w -> lair(w, chicken = true, dragon = "black_dragon") }

    /** The lair's spawn files hold four looks of the same dragon: any of them must give the token. */
    @Test
    fun GameTestState.`the other black dragons of the lair give the token too`() = play { w -> lair(w, chicken = false, dragon = "black_dragon2") }

    private fun lair(w: World, chicken: Boolean, dragon: String) {
        w.state(RfdAmik.RFD_AMIK, RfdAmik.COOK_TOLD)
        w.setVarbit("chickenquest_wom_warning", 1)
        w.teleport(CoordGrid(2453, 4475, 0))
        for (obj in ARMOUR + "antidragonbreathshield" + "abyssal_whip") w.wear(obj)
        w.must("give raw_chicken")
        w.must("give 4doseprayerrestore 4")
        w.must("give shark 18")
        w.must("use raw_chicken loc fairy_chicken_shrine")
        w.near(CoordGrid(2459, 4357, 0), 1)
        val dragons = DRAGONS.flatMap { name -> w.placeSpawns(name) { it.level == 0 && it.x in 2430..2492 && it.z in 4355..4407 } }

        if (chicken) {
            val bird = w.waitFor("chickenquest_evil_chicken", 10)
            w.approach(bird)
            check(w.fight(bird) > 0) { "the Evil Chicken never hurt the player" }
            w.take("chickenquest_evil_chicken_egg", near = bird.coords, radius = 45)
        }
        val target = dragons.filter { it.type.internalName == dragon }.minBy { it.coords.chebyshevDistance(w.at) }
        w.approach(target)
        check(w.fight(target, pray = "protect_from_melee") > 0) { "the $dragon never hurt the player" }
        w.take("chickenquest_dragon_coin", near = target.coords)
    }

    @Test
    fun GameTestState.`the jubbly with an ogre bow and ogre arrows`() = play { w -> jubbly(w, "ogre_bow", "ogre_arrow") }

    @Test
    fun GameTestState.`an ogre bow refuses iron arrows and the jubbly stays alive`() = play { w ->
        val bird = lureJubbly(w, "ogre_bow", "iron_arrow")
        val full = bird.hitpoints
        w.heard.clear()
        w.clickNpc(bird, "Attack")
        w.until(20, "the bow refusing iron arrows") { w.heard.any { "You can't use that ammo with your bow." in it } }
        repeat(10) { w.tick() }
        check(bird.isSlotAssigned && bird.hitpoints == full) { "the jubbly has ${bird.hitpoints} of $full health after a refused shot" }
    }

    @Test
    fun GameTestState.`a sword does nothing to the jubbly`() = play { w ->
        val bird = lureJubbly(w, "rune_scimitar", null)
        val full = bird.hitpoints
        // Inside the world: its own combat log takes the listener's place when it starts.
        FinaleHits.recorded { hits ->
            repeat(SWORD_TICKS) {
                if (w.player.interaction == null) w.clickNpc(bird, "Attack")
                w.tick()
            }
            val blows = hits.atNpcs.filter { it.type == HitType.Melee }.map { it.damage }
            w.say("sword blows at the jubbly: $blows, ${bird.hitpoints} of $full health")
            check("melee" in hits.landedAtNpcs) { "no blow landed, so none was cut to 0: $blows\n${w.story()}" }
            check(blows.isNotEmpty() && blows.all { it == 0 }) { "blows at the jubbly: $blows\n${w.story()}" }
        }
        check(bird.isSlotAssigned && bird.hitpoints == full) { "the jubbly has ${bird.hitpoints} of $full health after the sword" }
    }

    private fun lureJubbly(w: World, weapon: String, arrows: String?): Npc {
        w.state(RfdOgre.RFD_OGRE, RfdOgre.TOLD_JUBBLY)
        w.teleport(FELDIP)
        w.wear(weapon)
        if (arrows != null) {
            w.must("give $arrows 100")
            w.must("wear $arrows")
        }
        w.must("give shark 10")
        w.must("give 100_jubbly_balloon_toad_brown")
        w.held("100_jubbly_balloon_toad_brown", "Drop")
        return w.waitFor("100_jubbly_bird", 80)
    }

    private fun jubbly(w: World, weapon: String, arrows: String?) {
        val hurt = w.fight(lureJubbly(w, weapon, arrows))
        // It dies in the field, shot from a distance, so it needn't reach the player.
        w.say("the jubbly took $hurt health")
        val carcass = w.waitFor("100_jubbly_bird_dead", 10)
        w.clickNpc(carcass, "Pluck")
        w.until(20, "the jubbly plucked") { w.holds("100_jubbly_meat_raw") }
        w.expectState(RfdOgre.RFD_OGRE, RfdOgre.JUBBLY_PLUCKED)
    }

    /** Big Chompy Bird Hunting, which this part requires: its bird takes ogre bow hits only. The bait fails 1 in 4. */
    @Test
    fun GameTestState.`the chompy of the quest before it, with an ogre bow and ogre arrows`() = play { w ->
        w.state(BigChompy.BIG_CHOMPY, BigChompy.BOW)
        w.teleport(CoordGrid(2632, 2968, 0))
        w.wear("ogre_bow")
        w.must("give ogre_arrow 100")
        w.must("wear ogre_arrow")
        w.must("give bloated_toad 3")
        var bird: Npc? = null
        for (toad in 1..3) {
            w.held("bloated_toad", "Drop")
            bird = runCatching { w.waitFor("chompybird", 12) }.getOrNull()
            if (bird != null) break
        }
        w.fight(checkNotNull(bird) { "no chompy for three toads\n${w.story()}" })
        val carcass = w.waitFor("chompybird_dead", 10)
        w.expectState(BigChompy.BIG_CHOMPY, BigChompy.KILLED)
        w.clickNpc(carcass, "Pluck")
        w.until(20, "the chompy plucked") { w.holds("raw_chompy") }
    }

    @Test
    fun GameTestState.`a big snake in the pit`() = play { w ->
        w.state(RfdAwowogei.RFD_AWOWOGEI, SnakePit.DISH_KNOWN)
        w.teleport(SnakePit.PIT_MOUTH)
        for (obj in ARMOUR + "rune_kiteshield" + "rune_scimitar") w.wear(obj)
        w.must("give shark 15")
        w.must("loc 100_ilm_snakepit_entrance Enter \"Yes, I'm as hard as nails.\"")
        w.near(SnakePit.PIT_FLOOR, 1)
        var hurt = 0
        for ((i, snake) in w.placeSpawns("hundred_ilm_snake").withIndex()) {
            if (i > 0 && hurt > 0) break // One is enough; more only until one has hit back.
            hurt += w.fight(snake)
            if (i == 0) w.take("hundred_ilm_snake_corpse", near = snake.coords)
        }
        check(hurt > 0) { "no Big Snake ever hurt the player" }
        w.must("loc 100_ilm_light_streaming_with_rope Climb")
        w.near(SnakePit.PIT_MOUTH, 1)
    }

    @OptIn(InternalApi::class) // `hidden`: a dead npc that waits to come back.
    @Test
    fun GameTestState.`the cat catches a hell-rat in the cellar`() = play { w ->
        w.state(RfdDave.RFD_DAVE, RfdDave.SPICES)
        w.teleport(CoordGrid(3079, 3493, 0))
        w.must("loc 100_dave_celler_trapdoor_closed Open")
        w.must("loc 100_dave_celler_trapdoor_open Go-down")
        w.near(CoordGrid(3077, 9893, 0), 2)
        val rats = w.placeSpawns("hundred_dave_hellrat")
        w.must("give growncatobject")
        w.held("growncatobject", "Drop")
        val cat = w.waitFor("growncat", 10)
        var tries = 0
        while (w.varbit("hundred_dave_hellrats_caught") == 0) {
            check(++tries <= 25) { "no hell-rat caught in 25 tries; cat at ${cat.coords}, rats at ${rats.map { it.coords }}" }
            w.clickNpc(cat, "Chase")
            w.tick(8)
            w.session.handle("close")
        }
        w.say("a hell-rat caught on try $tries")
        w.tick(5)
        check(w.carried().any { it.startsWith("hundred_dave_spice_") }) { "no spice after the catch: ${w.carried()}" }
        check(rats.any { !it.isSlotAssigned || it.hitpoints <= 0 || it.hidden }) { "every placed hell-rat is still alive" }
    }

    @Test
    fun GameTestState.`over the hot coals to the rock and back by clicks`() = play { w ->
        w.state(RfdAwowogei.RFD_AWOWOGEI, RfdAwowogei.COOKING_TOLD)
        w.teleport(MonkeyMadnessI.TEMPLE_DUNGEON)
        w.must("loc 100_ilm_zombie_cave_crack Enter")
        w.session.handle("close")
        w.near(HotRocks.CAVE_SIDE, 1)
        w.must("give mm_monkey_greegree_for_small_zombie_monkey")
        w.must("give hundred_ilm_correctly_stuffed_snake")
        w.held("mm_monkey_greegree_for_small_zombie_monkey", "Hold")
        w.tick(5)
        val health = w.player.hitpoints

        w.click { w.player.moveGameClick(CoordGrid(HotRocks.EAST_EDGE, 5485, 0)) }
        w.until(20, "carried over the coals to the west") { w.at.x <= HotRocks.WEST_EDGE }
        w.tick(3)
        w.say("over the coals, at ${w.at}")
        w.click { w.player.moveGameClick(ROCK_SIDE) }
        w.until(20, "by the long hot rock") { w.at == ROCK_SIDE }
        w.must("use hundred_ilm_correctly_stuffed_snake loc 100_ilm_long_hot_rock_empty")
        w.session.handle("close")
        check(!w.holds("hundred_ilm_correctly_stuffed_snake")) { "the snake never went on the rock: ${w.carried()}" }

        w.click { w.player.moveGameClick(CoordGrid(HotRocks.WEST_EDGE, 5485, 0)) }
        w.until(20, "carried back over the coals to the east") { w.at.x >= HotRocks.EAST_EDGE }
        w.tick(3)
        check(w.player.hitpoints >= health) { "burnt with the greegree held: ${w.player.hitpoints} of $health" }
        w.must("loc 100_ilm_cavewall_crack Enter")
        w.session.handle("close")
        w.near(HotRocks.TEMPLE_SIDE, 1)
        w.must("loc mm_climbing_rope_bottom_temple Climb")
        w.near(CoordGrid(2806, 2785, 0), 2)
    }

    /** The places whose way back needs a check of its own: the free home teleport takes the player out of each. */
    @Test
    fun GameTestState.`the home teleport works at every far place`() = play { w ->
        val button = checkNotNull(w.deps.componentTypes.types[PlaythroughNames.component("magic_spellbook:teleport_home_standard")])
        val wrong = ArrayList<String>()
        for ((name, place) in FAR) {
            w.teleport(place)
            w.tick(20) // A new world's clock starts near 0, which reads as "in combat a moment ago".
            w.scope.eventBus.publish(IfOverlayButton(w.player, button, -1, null, IfButtonOp.Op1))
            w.tick(30)
            w.say("home teleport from $name $place: at ${w.at}")
            if (w.at.chebyshevDistance(HOME) > 2 || w.at.level != 0) wrong += "$name $place: still at ${w.at}"
        }
        check(wrong.isEmpty()) { wrong.joinToString("\n") }
    }

    /** A fresh live world with the prerequisites done, and the clicks a player makes. */
    private class World(val scope: GameTestScope, val deps: PlaythroughDeps, val session: BotSession) {
        val player
            get() = scope.player

        val at: CoordGrid
            get() = player.coords

        private val lines = ArrayList<String>()

        fun say(line: String) {
            lines += line
            println("RFD-REAL $line")
        }

        /** The chat lines since the last fight began. */
        val heard = LinkedHashSet<String>()

        fun tick(n: Int = 1) =
            repeat(n) {
                scope.advance()
                heard += scope.client.filterIsInstance<MessageGame>().map { it.message }
            }

        fun state(quest: QuestDef, value: Int) = player.setQuestState(quest, value)

        fun expectState(quest: QuestDef, value: Int) {
            val now = player.questState(quest)
            check(now == value) { "${quest.name} is at $now, not $value\n${story()}" }
        }

        fun teleport(to: CoordGrid) {
            session.handle("close")
            session.handle("tele ${to.x} ${to.z} ${to.level}")
        }

        /** A bot command that must work. */
        fun must(command: String) {
            val said = session.handle(command)
            say("$command -> ${said.lines().first().take(300)}")
            check(said.startsWith("ok")) { "$command: $said\n${story()}" }
            tick(3)
        }

        fun wear(obj: String) {
            must("give $obj")
            must("wear $obj")
        }

        fun near(to: CoordGrid, radius: Int) {
            check(at.level == to.level && at.chebyshevDistance(to) <= radius) { "at $at, not within $radius of $to\n${story()}" }
        }

        fun until(ticks: Int, what: String, done: () -> Boolean) {
            repeat(ticks) { if (!done()) tick() }
            check(done()) { "not $what after $ticks ticks; at $at\n${story()}" }
        }

        inline fun click(send: GameTestScope.() -> Unit) = scope.send()

        fun obj(name: String): UnpackedObjType = scope.objTypes.types.getValue(PlaythroughNames.obj(name))

        fun holds(name: String): Boolean = player.inv.count(obj(name)) > 0

        fun carried(): List<String> =
            player.inv.indices.mapNotNull { slot -> player.inv[slot]?.let { scope.objTypes[it].internalName } }

        private fun varbitType(name: String): UnpackedVarBitType = deps.varBitTypes.types.getValue(PlaythroughNames.varbit(name))

        fun varbit(name: String): Int = player.vars[varbitType(name)]

        fun setVarbit(name: String, value: Int) = VarPlayerIntMapSetter.set(player, varbitType(name), value)

        /** The inventory click on [name]'s [op] ("Drop" is the client's own when the item has none). */
        fun held(name: String, op: String) {
            val type = obj(name)
            val slot = player.inv.indices.first { player.inv[it]?.id == type.id }
            var index = type.iop.indexOfFirst { it.equals(op, ignoreCase = true) }
            if (index < 0 && op == "Drop" && type.iop.getOrNull(4) == null) index = 4
            check(index in 0..4) { "$name has no $op (${type.iop.toList()})" }
            check(scope.eventBus.publish(IfOverlayButton(player, components.inv_items, slot, type, HELD_OPS[index]))) {
                "nothing handles $op on $name"
            }
            tick()
        }

        fun npcs(name: String): List<Npc> = deps.npcList.filter { it.type.internalName == name && it.isSlotAssigned }

        /** The nearest [name] within sight, once the game has brought it. */
        fun waitFor(name: String, ticks: Int): Npc {
            fun seen() =
                npcs(name).filter { it.coords.level == at.level && it.coords.chebyshevDistance(at) <= 50 }
                    .minByOrNull { it.coords.chebyshevDistance(at) }
            until(ticks, "a $name came") { seen() != null }
            return seen()!!
        }

        /** Every [name] the spawn files put in the world, on its own tile. */
        fun placeSpawns(name: String, where: (CoordGrid) -> Boolean = { true }): List<Npc> {
            val type = scope.npcTypes.types.getValue(PlaythroughNames.npc(name))
            val tiles = WorldNpcSpawns.byNpc[name].orEmpty().map { it.coords }.filter(where)
            check(tiles.isNotEmpty()) { "no $name in the spawn files" }
            return tiles.map { scope.spawnNpc(it, type) }
        }

        fun clickNpc(npc: Npc, op: String) {
            val shown = deps.npcInteractions.multiNpc(npc.visType, player.vars) ?: npc.visType
            with(scope) {
                when (val slot = shown.op.toList().indexOfFirst { it.equals(op, ignoreCase = true) } + 1) {
                    1 -> player.opNpc1(npc)
                    2 -> player.opNpc2(npc)
                    3 -> player.opNpc3(npc)
                    4 -> player.opNpc4(npc)
                    5 -> player.opNpc5(npc)
                    else -> error("${shown.internalName} has no $op (slot $slot of ${shown.op.toList()})")
                }
            }
        }

        /** Walks towards [npc]; the attack's own click does the last steps. */
        fun approach(npc: Npc) {
            val said = session.handle("walk ${npc.coords.x} ${npc.coords.z - 2} ${npc.coords.level}")
            say("towards ${npc.type.internalName}: ${said.lines().first().take(200)}")
        }

        /** Keeps [name] on with clicks on the prayer tab, and drinks a dose when prayer runs low. */
        private fun pray(name: String) {
            if (player.stat(stats.prayer) < LOW_PRAYER) {
                (1..4).map { "${it}doseprayerrestore" }.firstOrNull(::holds)?.let { held(it, "Drink") }
            }
            val prayers = checkNotNull(ChildInjectorProbe.prayers) { "no prayers in this world" }.prayerComponents
            val (button, prayer) =
                prayers.entries.first { it.value.enabled.internalName in setOf(name, "prayer_" + name.replace("_", "")) }
            if (player.vars[prayer.enabled] == 0 && player.stat(stats.prayer) > 0) {
                scope.eventBus.publish(IfOverlayButton(player, button, -1, null, IfButtonOp.Op1))
            }
        }

        /** Attacks [npc] until it is dead, eating below half health and praying [pray]; the health lost meanwhile. */
        fun fight(npc: Npc, pray: String? = null): Int {
            heard.clear()
            val name = npc.type.internalName
            val start = scope.mapClock.cycle
            val full = npc.hitpoints
            val food = player.inv.count(obj("shark"))
            var lost = 0
            var lowest = player.hitpoints
            clickNpc(npc, "Attack")
            var ticks = 0
            while (npc.isSlotAssigned && npc.hitpoints > 0) {
                val before = player.hitpoints
                if (pray != null) pray(pray)
                tick()
                val now = player.hitpoints
                lost += maxOf(0, before - now)
                lowest = minOf(lowest, now)
                check(now > 0) { "died to $name (${npc.hitpoints} of $full left) after $lost damage and ${food - player.inv.count(obj("shark"))} sharks; chat: $heard\n${story()}" }
                check(++ticks <= FIGHT_TICKS) { "$name has ${npc.hitpoints} of $full left after $FIGHT_TICKS ticks; player at $at, it at ${npc.coords}\n${story()}" }
                if (now * 2 < player.baseHitpointsLvl && holds("shark")) held("shark", "Eat")
                if (npc.hitpoints > 0 && player.interaction == null) clickNpc(npc, "Attack")
            }
            check(npc.hitpoints <= 0) { "$name left with ${npc.hitpoints} of $full health after $ticks ticks; chat: $heard\n${story()}" }
            say(
                "FIGHT $name ($full health) at ${npc.coords}: dead after ${scope.mapClock.cycle - start} ticks, " +
                    "took $lost health (lowest $lowest of ${player.baseHitpointsLvl}), ${food - player.inv.count(obj("shark"))} sharks eaten"
            )
            return lost
        }

        fun onFloor(type: UnpackedObjType, near: CoordGrid, radius: Int): Obj? {
            val zones = HashSet<ZoneKey>()
            for (dx in -radius..radius) for (dz in -radius..radius) zones += ZoneKey.from(near.translate(dx, dz))
            return zones.flatMap { deps.objRegistry.findAll(it).toList() }
                .filter { it.type == type.id && it.coords.chebyshevDistance(near) <= radius }
                .minByOrNull { it.coords.chebyshevDistance(at) }
        }

        /** Takes the [name] the monster left on the floor, with a click; the game must have dropped it. */
        fun take(name: String, near: CoordGrid, radius: Int = 3) {
            val type = obj(name)
            val before = player.inv.count(type)
            until(12, "a $name on the floor near $near") { onFloor(type, near, radius) != null }
            val drop = onFloor(type, near, radius)!!
            click { player.opObj3(drop) }
            until(40, "$name taken from ${drop.coords}") { player.inv.count(type) > before }
            say("took $name from ${drop.coords}")
        }

        fun story(): String = lines.takeLast(25).joinToString("\n")
    }

    private fun GameTestState.play(body: (World) -> Unit) {
        PlaythroughMode.reset()
        PlaythroughMode.walkTeleports = false
        try {
            runBotScope { deps, mapLocs, realCollision ->
                val session = BotSession(this, deps, checkNotNull(mapLocs), checkNotNull(realCollision), File("."))
                for ((stat, level) in LEVELS.levels + listOf(stats.cooking to 75, stats.agility to 75)) {
                    player.setBaseLevel(stat, level)
                    player.setCurrentLevel(stat, level)
                }
                repeat(16) { advance() }
                for (quest in BuiltQuests.all) {
                    if (quest.name !in DONE) continue
                    player.setQuestState(quest, quest.complete)
                    player.applyCompletionVars(quest)
                }
                player.setQuestState(RecipeForDisaster.RFD_INTRO, RecipeForDisaster.FROZEN)
                player.clearAllInvs()
                repeat(4) { advance() }
                body(World(this, deps, session))
            }
        } finally {
            PlaythroughMode.reset()
        }
    }

    private companion object {
        val LEVELS = CombatStats(attack = 75, strength = 75, defence = 75, hitpoints = 75, ranged = 75, magic = 75, prayer = 75)
        const val SWORD_TICKS = 60
        const val ROCKS = 5
        const val HIDES = 5
        const val FIGHT_TICKS = 1000
        const val LOW_PRAYER = 25

        val DRAGONS = listOf("black_dragon", "black_dragon2", "black_dragon3", "black_dragon4")

        val ARMOUR = listOf("rune_full_helm", "rune_chainbody", "rune_platelegs")
        val FELDIP = CoordGrid(2648, 2968, 0)
        val ROCK_SIDE = CoordGrid(3058, 5485, 0)
        val HOME = CoordGrid(3221, 3218, 0)

        val FAR =
            listOf(
                "Rohak" to CoordGrid(2865, 9875, 0),
                "Murphy" to CoordGrid(2667, 3162, 0),
                "the vanilla plant" to CoordGrid(2815, 2895, 0),
                "the Jubbly hunt" to FELDIP,
            )

        /** The client's inventory buttons for an item's ops 1 to 5. */
        val HELD_OPS = listOf(IfButtonOp.Op2, IfButtonOp.Op3, IfButtonOp.Op4, IfButtonOp.Op6, IfButtonOp.Op7)

        /** What a player has finished for these parts (RfdPrerequisites), and for the cat. */
        val DONE =
            setOf(
                "Cook's Assistant",
                "Gertrude's Cat",
                "Dragon Slayer I",
                "Big Chompy Bird Hunting",
                "Lost City",
                "Monkey Madness I",
                "The Grand Tree",
                "Tree Gnome Village",
            )

        /** The tiles the world's item file puts [name] on. */
        fun spawnedObjs(name: String): List<CoordGrid> {
            val file = File(WorldNpcSpawns.repoRoot, "content/quests/src/main/resources/org/rsmod/content/quests/objs.toml")
            val spawn = Regex("obj = '$name'\\s+coords = '([^']+)'")
            return spawn.findAll(file.readText()).map { checkNotNull(WorldNpcSpawns.parse(it.groupValues[1])) }.toList()
        }
    }
}
