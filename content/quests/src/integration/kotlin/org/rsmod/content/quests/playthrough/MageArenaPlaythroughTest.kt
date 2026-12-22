package org.rsmod.content.quests.playthrough

import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.death.plugin.PlayerDeathScript
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.generic.food.Eating
import org.rsmod.content.generic.poison.Poison
import org.rsmod.content.quests.framework.blocks.TempSpawnsScript
import org.rsmod.content.quests.magearena.MageArena
import org.rsmod.content.quests.magearena.MageArena.Companion.MAGE_ARENA_I
import org.rsmod.content.quests.magearena.WildernessAccess
import org.rsmod.content.skills.herblore.Herblore
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.interact.InteractionNpcT
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Mage Arena I (Wiki Quick guide): with 60 Magic, talk to Kolodion and duel his five forms, step
 * into the bank's magic pool, pray at a god statue for its cape, show it to the chamber guardian
 * for the god staff, then talk to Kolodion.
 *
 * The duel is fought for real, with the player's own spells (KolodionFightTest's clicks-only pattern). His forms
 * hit back and poison (Wiki "Kolodion"), and faked kills died to them in strict play (B4 strict run 50774040529;
 * 50780100826 and 50781995076 with the Wiki's levels and prayer). The player is the Wiki's: 60 Magic (required),
 * Combat 55 recommended (Mage Arena I infobox: 55 Hitpoints and 40 Defence make 57), 37 Prayer for Protect from
 * Magic with prayer potions, the strongest spell they have (Fire Blast here), and good food (Kolodion, Strategy).
 * Nothing is refilled.
 */
@Execution(ExecutionMode.SAME_THREAD)
class MageArenaPlaythroughTest {
    @Test
    fun GameTestState.`mage arena i playthrough`() {
        val real = realCollision()
        runPlaythrough(
            playthrough(
                MAGE_ARENA_I, MageArena::class, WildernessAccess::class, TempSpawnsScript::class, PlayerDeathScript::class,
                Poison::class, FightWorld::class, CaveMap::class, Herblore::class, Eating::class, MageArenaSips::class,
            ) {
                combat = true
                setLevel("magic", 60)
                setLevel("hitpoints", 55)
                setLevel("defence", 40)
                setLevel("prayer", 37)
                // Auto Retaliate off: the player casts, rather than punching back while the chat with Kolodion is open.
                setVarp("option_nodef", 1)
                // The Wiki's kit (Kolodion, Strategy; Mage Arena I): the strongest spell (Fire Blast at 59 Magic: 4 air,
                // 5 fire and 1 death rune a cast), prayer potions for Protect from Magic, and good food. With Fire Bolt and
                // lobsters alone the player died to the demon, who casts every 4 ticks (strict 50784225502, step 28).
                // Accuracy checked against the Wiki's formula on all five forms (probe/kolodion-accuracy 50785219498).
                give("airrune", 600)
                give("firerune", 750)
                give("deathrune", 150)
                give("4doseprayerrestore", PRAYER_POTIONS)
                // Room left for the god cape and staff after the duel (the Wiki: "making space in your inventory").
                give("shark", 17)
                // In a new test world's first ticks everyone counts as just out of a fight.
                idle(20)
                // A logout ends the duel (KolodionFightTest): no relogs inside it.
                timedRun("a logout ends the duel") {
                    talk("arenamage1", at = KOLODION, options = listOf("Can I fight here?", "Yes indeedy.", "Okay, let's fight."))
                    for ((index, form) in FORMS.withIndex()) {
                        expectState(index + 1)
                        expectNpc(form, near = FORM_SPAWN, radius = 10)
                        // Protect from Magic once each form is out, after a dose if the prayer is low (a player who left
                        // it on through a long chat with Kolodion has drained it: InterruptionTest closedChatGroup10,
                        // focused 50797476735).
                        server("a dose of prayer potion if the prayer is low") { player ->
                            if (player.prayerLvl <= PRAY_LOW) MageArenaSips.drink(player, PRAYER_DOSES)
                        }
                        idle(2)
                        pray("protect_from_magic")
                        var target: Npc? = null
                        var sipped = -SIP_TICKS
                        var tick = 0
                        // The last form's defeat opens Kolodion's chat: paged by the step.
                        val then = if (index == FORMS.lastIndex) emptyList<String>() else null
                        fightUntil(
                            form, "$form is beaten", PLAYER, at = FORM_SPAWN, maxTicks = 1_200, spawned = true, then = then,
                            food = "shark",
                        ) { player, npc ->
                            tick++
                            // A dose of prayer potion before Protect from Magic runs dry (16 points a dose at 37 Prayer).
                            if (player.prayerLvl <= PRAY_LOW && tick - sipped >= SIP_TICKS && MageArenaSips.drink(player, PRAYER_DOSES)) {
                                sipped = tick
                            }
                            // The step itself clicks Attack, with bare hands: the player casts instead, again whenever the
                            // last cast is over (any other interaction is that punch).
                            if (npc.hitpoints > 0 && (target !== npc || player.interaction !is InteractionNpcT)) {
                                CaveMap.cast(player, "fire_blast", npc)
                            }
                            target = npc
                            npc.hitpoints <= 0 || !npc.isSlotAssigned
                        }
                    }
                    expectState(MageArena.DEFEATED)
                    expectNear(BANK, radius = 1)
                }
                locOp("magearena_waterportal1", "Step-into", near = BANK)
                locOp("magearena_statue_saradomin", "Pray-at", near = SARADOMIN_STATUE)
                expectCarrying("saradomin_cape")
                talk("magearena_guardian", at = GUARDIAN)
                expectState(MageArena.STAFF)
                expectCarrying("saradomin_staff")
                locOp("magearena_waterportal2", "Step-into", near = CHAMBER, radius = 16)
                talk("arenamage1", at = KOLODION, options = listOf("I think I've had enough for now."))
                expectComplete()
            }
        ) {
            // The arena's and the bank's real walls (KolodionFightTest).
            real?.let { map ->
                CaveMap.load(map, xs = 3080..3135, zs = 3904..3967)
                CaveMap.load(map, xs = 2528..2551, zs = 4704..4727)
            }
        }
    }

    /** Without 60 Magic Kolodion turns you away and the quest doesn't start. */
    @Test
    fun GameTestState.`mage arena i needs 60 magic`() =
        runPlaythrough(
            playthrough(MAGE_ARENA_I, MageArena::class) {
                setLevel("magic", 59)
                talk("arenamage1", at = KOLODION)
                expectState(0)
            }
        )

    private companion object {
        val KOLODION = coords("0_39_73_41_45")
        val GUARDIAN = coords("0_39_73_13_22")
        val FORM_SPAWN = CoordGrid(3106, 3938, 0)
        val BANK = CoordGrid(2538, 4716, 0)
        val CHAMBER = CoordGrid(2508, 4689, 0)
        /**
         * The god statues are 31 tiles north of the chamber's exit pool (cache map: Saradomin
         * 2500,4720, Guthix 2507,4723, Zamorak 2516,4720; pools 2541,4719 bank / 2508,4686
         * chamber, the Wiki's map-26 pins shifted by +576, +5640, as is the guardian at 2508,4696).
         */
        val SARADOMIN_STATUE = CoordGrid(2500, 4720, 0)
        /** Four potions: 16 doses, sipped as the prayer runs low. */
        const val PRAYER_POTIONS = 4
        /** Lowest doses first, as a player empties one potion before the next. */
        val PRAYER_DOSES = (1..4).map { "${it}doseprayerrestore" }
        const val PRAY_LOW = 10
        const val SIP_TICKS = 3
        /** The Wiki recommended player (see the class doc); ranged and melee unused against him. */
        val PLAYER = CombatStats(attack = 1, strength = 1, defence = 40, hitpoints = 55, ranged = 1, magic = 60, prayer = 37)
        val FORMS = listOf("kolhuman", "kologre", "kolspider", "kolethereal", "koldemon")
    }
}

/**
 * A potion drunk from the backpack during a fight step, as the player clicks it (the inventory's Drink op), for the duel's
 * fightUntil condition that runs every tick (the fight step itself only eats its food). Load it with the playthrough's
 * scripts. Only this test uses it.
 */
internal class MageArenaSips @Inject constructor(private val eventBus: EventBus, private val objTypes: ObjTypeList) : PluginScript() {
    override fun ScriptContext.startup() {
        current = this@MageArenaSips
    }

    companion object {
        private lateinit var current: MageArenaSips

        /** Drinks a dose of the first of [names] the player carries; false when they carry none. */
        fun drink(player: Player, names: List<String>): Boolean {
            for (name in names) {
                val type = current.objTypes.types.getValue(PlaythroughNames.obj(name))
                val slot = player.inv.indices.firstOrNull { player.inv[it]?.id == type.id } ?: continue
                val op = type.iop.indexOfFirst { it.equals("Drink", true) }
                if (op < 0) error("$name has no Drink op (iops=${type.iop.toList()})")
                current.eventBus.publish(IfOverlayButton(player, components.inv_items, slot, type, OPS[op]))
                return true
            }
            return false
        }

        /** The inventory's buttons for iops 1-5 (as PlaythroughRunner's HELD_BUTTON_OPS). */
        private val OPS = listOf(IfButtonOp.Op2, IfButtonOp.Op3, IfButtonOp.Op4, IfButtonOp.Op6, IfButtonOp.Op7)
    }
}
