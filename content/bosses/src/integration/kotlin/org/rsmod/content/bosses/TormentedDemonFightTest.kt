package org.rsmod.content.bosses

import com.google.inject.AbstractModule
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.manager.PlayerAccuracyOverrides
import org.rsmod.api.combat.manager.PlayerAttackManager
import org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript
import org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript
import org.rsmod.api.combat.weapon.styles.AttackStyles
import org.rsmod.api.combat.weapon.types.AttackTypes
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varbits
import org.rsmod.api.death.plugin.NpcDeathScript
import org.rsmod.api.hit.plugin.NpcHitScript
import org.rsmod.api.hit.plugin.PlayerHitScript
import org.rsmod.api.npc.hit.modifier.NpcHitModifier
import org.rsmod.api.npc.hit.queueHit
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.features.BossDifficulty
import org.rsmod.api.player.features.setBossAutoPrayer
import org.rsmod.api.player.features.setBossDifficulty
import org.rsmod.api.player.freeze.isFrozen
import org.rsmod.api.player.stat.hitpoints
import org.rsmod.api.player.stat.prayerLvl
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.player.vars.VarPlayerIntMapSetter
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.content.bosses.tormenteddemon.TdFight
import org.rsmod.content.bosses.tormenteddemon.TormentedDemonScript
import org.rsmod.content.bosses.toolkit.BossArenaScript
import org.rsmod.content.bosses.toolkit.BossSpecEngine
import org.rsmod.content.bosses.toolkit.BossSpecEngineScript
import org.rsmod.content.bosses.toolkit.BossToolkitScript
import org.rsmod.content.interfaces.collection.CollectionLogScript
import org.rsmod.content.interfaces.prayer.tab.PrayerModule
import org.rsmod.content.interfaces.prayer.tab.PrayerRepository
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerDrainScript
import org.rsmod.content.interfaces.prayer.tab.scripts.PrayerTabScript
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.npc.NoopNpcInfo
import org.rsmod.game.entity.npc.NpcInfoProtocol
import org.rsmod.game.hit.HitType
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.Wearpos
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * The Tormented Demon (specs/tormented_demon.toml, tormenteddemon/TormentedDemon.kt) with the real combat scripts and
 * the boss engine, on an empty test map (Wiki "Tormented Demon", "Tormented Demon/Strategies"):
 * - his fire shield cuts 20% until his first attack, is down for the next, and an abyssal whip goes through it;
 * - his prayer blocks one style and switches to the last style that hurt him at exactly 150 damage, with a pause;
 * - 30 ticks into the fight he is defenceless (every attack hits), and only he: a normal npc's accuracy is unchanged;
 * - his 10th attack is the fire bomb: bind, two bombs, 40-45 on the player's tile; shield down, style changed;
 * - a solo kill with ordinary gear for his level (90s, whip and rune crossbow, rune armour), without the shield-down
 *   bonus (rsmod-backlog#1464); kill time and supplies are printed.
 */
@Execution(ExecutionMode.SAME_THREAD)
class TormentedDemonFightTest {
    class Deps
    @Inject
    constructor(
        val ai: AiPlayerInteractions,
        val modifier: NpcHitModifier,
        val attacks: PlayerAttackManager,
        val prayers: PrayerRepository,
    )

    @Test
    fun GameTestState.`his fire shield cuts 20 percent until his first attack and an abyssal weapon goes through`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val td = setUp()
            TormentedDemonScript.PRAYER.start(td, HitType.Magic)
            // Shield up: 20% less; his first attack drops it; the next is whole and puts it back up.
            check(hitFor(deps, td, HitType.Melee, 50) == 40) { "shielded hit: ${state(td)}" }
            check(!script().shieldUp(td)) { "shield still up after his first attack" }
            check(hitFor(deps, td, HitType.Melee, 50) == 50) { "hit with the shield down: ${state(td)}" }
            check(script().shieldUp(td)) { "shield not back up after the attack that found it down" }
            check(hitFor(deps, td, HitType.Melee, 50) == 40) { "shield back: ${state(td)}" }
            wear(Wearpos.RightHand, "abyssal_whip")
            check(hitFor(deps, td, HitType.Melee, 50) == 50) { "an abyssal whip met the shield: ${state(td)}" }
        }

    @Test
    fun GameTestState.`his prayer blocks one style and switches to the last that hurt him at exactly 150`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val td = setUp()
            wear(Wearpos.RightHand, "abyssal_whip") // through his shield: the numbers stay whole
            val prayer = TormentedDemonScript.PRAYER
            prayer.start(td, HitType.Magic)
            check(hitFor(deps, td, HitType.Magic, 30) == 0) { "Magic got through his Protect from Magic" }
            check(hitFor(deps, td, HitType.Ranged, 100) == 100 && hitFor(deps, td, HitType.Ranged, 49) == 49)
            check(prayer.protecting(td) == HitType.Magic && prayer.taken(td) == 149) { "switched before 150: ${prayer.protecting(td)}, ${prayer.taken(td)}" }
            val clock = td.currentMapClock
            check(hitFor(deps, td, HitType.Ranged, 1) == 1)
            check(prayer.protecting(td) == HitType.Ranged && prayer.taken(td) == 0) { "no switch at 150: ${prayer.protecting(td)}" }
            check(td.actionDelay >= clock + TormentedDemonScript.SWITCH_PAUSE_TICKS - HIT_TICKS) { "no 6-tick pause: ${td.actionDelay} at $clock" }
            check(hitFor(deps, td, HitType.Ranged, 30) == 0) { "Ranged got through his new prayer" }
        }

    @Test
    fun GameTestState.`30 ticks into the fight he is defenceless and a normal npc's accuracy is unchanged`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val td = setUp()
            TormentedDemonScript.PRAYER.start(td, HitType.Magic)
            hitFor(deps, td, HitType.Melee, 1)
            check(!script().isDefenceless(td) && !PlayerAccuracyOverrides.isSureHit(player, td)) { "defenceless at once" }
            advance(ticks = TormentedDemonScript.DEFENCELESS_TICKS)
            check(script().isDefenceless(td)) { "not defenceless 30 ticks in" }
            player.setCurrentLevel(stats.attack, 1)
            repeat(ROLLS) { check(deps.attacks.rollMeleeAccuracy(player, td, null, null, null, 1.0)) { "a defenceless roll missed" } }
            // The same stats, not his: the hook leaves its rolls alone (registered or not).
            val other = spawnNpc(SPOT.translate(0, 4), npcTypes.values.first { it.internalName == "tormented_demon_quest_1" })
            check(!PlayerAccuracyOverrides.isSureHit(player, other)) { "the hook took a normal npc" }
            val withHook = (1..ROLLS).count { deps.attacks.rollMeleeAccuracy(player, other, null, null, null, 1.0) }
            PlayerAccuracyOverrides.clear()
            val without = (1..ROLLS).count { deps.attacks.rollMeleeAccuracy(player, other, null, null, null, 1.0) }
            check(withHook < ROLLS && without < ROLLS) { "attack 1 hit def 150 every time: $withHook / $without of $ROLLS" }
        }

    @Test
    fun GameTestState.`his 10th attack is the fire bomb`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val td = setUp()
            TdFight.reset()
            script().startFight(td, HitType.Melee)
            player.placeAt(td.coords.translate(-1, 0))
            // The player fights back (CI 51192841272: left alone he gave up after 5 attacks), praying against his melee.
            pray(HitType.Melee)
            td.opPlayer2(player, deps.ai)
            player.opNpc2(td)
            advanceUntil({ script().bombTiles(td).isNotEmpty() }, timeoutTicks = BOMB_WAIT) {
                holdPlayer()
                "no fire bomb after ${TdFight.attacks} attacks; ${state(td)}"
            }
            check(TdFight.bombAfter == 9) { "the bomb came after ${TdFight.bombAfter} attacks, not 9" }
            val tiles = script().bombTiles(td)
            check(player.coords in tiles && tiles.size == 2) { "bombs $tiles, player at ${player.coords}" }
            check(player.isFrozen()) { "not bound" }
            check(!script().shieldUp(td)) { "shield up after the bomb" }
            check(script().style(td) != HitType.Melee) { "his style didn't change" }
            // He stays still: the bomb on his tile lands (his next style prayed against, so only the bomb hurts).
            pray(checkNotNull(script().style(td)))
            holdPlayer()
            val spot = player.coords
            var lost = 0
            repeat(BOMB_LAND) {
                player.placeAt(spot)
                val before = player.hitpoints
                advance(ticks = 1)
                lost = maxOf(lost, before - player.hitpoints)
                holdPlayer()
            }
            check(lost in 40..45) { "the bomb did $lost, not 40-45" }
            check(script().bombTiles(td).isEmpty()) { "bombs never landed" }
        }

    /**
     * W1 review 12-22: killed with his bombs in the air, the bombs still land (Wiki Strategies), and the demon that
     * respawns starts a new fight: not defenceless at once, his shield up and dropping on the first hit.
     */
    @Test
    fun GameTestState.`killed with bombs in the air the bombs land and he respawns afresh`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS) { deps ->
            val td = setUp()
            // A world spawn respawns (npcRepo.add with no end does this; the test's spawnNpc doesn't: CI 51197217634).
            td.respawns = true
            script().startFight(td, HitType.Melee)
            player.placeAt(td.coords.translate(-1, 0))
            pray(HitType.Melee)
            td.opPlayer2(player, deps.ai)
            player.opNpc2(td)
            advanceUntil({ script().bombTiles(td).isNotEmpty() }, timeoutTicks = BOMB_WAIT) {
                holdPlayer()
                "no fire bomb after ${TdFight.attacks} attacks; ${state(td)}"
            }
            // The last blow lands while the bombs fall.
            pray(checkNotNull(script().style(td)))
            holdPlayer()
            val spot = player.coords
            td.hitpoints = 1
            td.queueHit(player, 1, HitType.Typeless, 5, deps.modifier)
            var lost = 0
            repeat(BOMB_LAND) {
                player.placeAt(spot)
                val before = player.hitpoints
                advance(ticks = 1)
                lost = maxOf(lost, before - player.hitpoints)
                holdPlayer()
            }
            check(td.hitpoints <= 0 || !td.isSlotAssigned) { "he didn't die: ${state(td)}" }
            check(lost in 40..45) { "a bomb in the air at his death did $lost, not 40-45" }
            check(script().bombTiles(td).isEmpty()) { "bombs never landed after his death" }
            check(!script().isDefenceless(td)) { "still defenceless after his death" }
            player.clearInteraction()
            advanceUntil({ td.isSlotAssigned && td.hitpoints == td.baseHitpointsLvl }, timeoutTicks = RESPAWN_WAIT) {
                "no respawn in $RESPAWN_WAIT ticks (respawn rate ${td.type.respawnRate})"
            }
            check(!script().isDefenceless(td)) { "the respawned demon is defenceless at once" }
            check(script().shieldUp(td)) { "the respawned demon's shield is down" }
            TormentedDemonScript.PRAYER.start(td, HitType.Magic)
            check(hitFor(deps, td, HitType.Melee, 50) == 40) { "the respawned demon's shield didn't cut the first hit: ${state(td)}" }
            check(!script().shieldUp(td)) { "the respawned demon's shield didn't drop on the first hit" }
            check(!script().isDefenceless(td)) { "defenceless from his first hit after the respawn" }
        }

    @Test
    fun GameTestState.`a solo kill with ordinary gear for his level`() =
        runInjectedGameTest(Deps::class, FightModule, *SCRIPTS, BossArenaScript::class, CollectionLogScript::class, PrayerDrainScript::class) { deps ->
            val td = setUp()
            for (stat in listOf(stats.attack, stats.strength, stats.defence, stats.ranged)) {
                player.setBaseLevel(stat, 90)
                player.setCurrentLevel(stat, 90)
            }
            player.setBaseLevel(stats.hitpoints, 90)
            player.setCurrentLevel(stats.hitpoints, 90)
            // Prayer 70 for his level; the protection prayers are clicked on the prayer tab and drain (PrayerDrainScript).
            player.setBaseLevel(stats.prayer, PRAYER_LEVEL)
            player.setCurrentLevel(stats.prayer, PRAYER_LEVEL)
            wear(Wearpos.Hat, "rune_full_helm")
            wear(Wearpos.Torso, "rune_platebody")
            wear(Wearpos.Legs, "rune_platelegs")
            wear(Wearpos.Front, "amulet_of_glory")
            wear(Wearpos.Feet, "dragon_boots")
            wear(Wearpos.Quiver, "xbows_crossbow_bolts_runite", 2000)
            var melee = true
            wear(Wearpos.RightHand, "abyssal_whip")
            player.placeAt(td.coords.translate(-1, 0))
            player.opNpc2(td)
            var ticks = 0
            var sharks = 0
            var doses = 0
            var drained = 0
            var lastPrayer = player.prayerLvl
            while (player.collectionLog.kills["tormented demon"] != 1 && ticks < KILL_TICKS) {
                // Pray against his style (his first attack's is melee in reach), with a click on the prayer tab.
                clickProtect(deps, script().style(td) ?: HitType.Melee)
                // His prayer on the style in hand: switch weapons and attack again.
                val style = if (melee) HitType.Melee else HitType.Ranged
                if (TormentedDemonScript.PRAYER.protecting(td) == style && td.hitpoints > 0) {
                    melee = !melee
                    if (melee) {
                        wear(Wearpos.RightHand, "abyssal_whip")
                        player.placeAt(td.coords.translate(-1, 0))
                    } else {
                        wear(Wearpos.RightHand, "xbows_crossbow_runite")
                        player.placeAt(td.coords.translate(-4, 0))
                    }
                    player.opNpc2(td)
                }
                // Step off a bomb once the bind ends (one tile, as a player would).
                val bombs = script().bombTiles(td)
                if (player.coords in bombs && !player.isFrozen()) {
                    val safe = listOf(-1 to 0, 0 to -1, -1 to -1, 0 to 1, -1 to 1).map { (dx, dz) -> player.coords.translate(dx, dz) }
                        .firstOrNull { it !in bombs && !td.occupies(it) }
                    if (safe != null) {
                        player.placeAt(safe)
                        player.opNpc2(td)
                    }
                }
                // Supplies, at the Wiki's numbers (this test world has no food or potion scripts: rsmod-backlog#1469): a
                // shark heals 20 below half, a prayer potion dose restores 7 + 25% of the level below a third.
                if (player.hitpoints < 45) {
                    sharks++
                    player.setCurrentLevel(stats.hitpoints, minOf(90, player.hitpoints + 20))
                }
                drained += maxOf(0, lastPrayer - player.prayerLvl)
                if (player.prayerLvl * 3 < PRAYER_LEVEL) {
                    doses++
                    player.setCurrentLevel(stats.prayer, minOf(PRAYER_LEVEL, player.prayerLvl + 7 + PRAYER_LEVEL / 4))
                }
                lastPrayer = player.prayerLvl
                check(player.hitpoints > 0) { "the player died at tick $ticks; ${state(td)}" }
                advance(ticks = 1)
                ticks++
            }
            val potions = (doses + 3) / 4
            println("TD solo kill: $ticks ticks, $sharks sharks, $doses prayer potion doses ($potions potions), $drained prayer drained")
            check(player.collectionLog.kills["tormented demon"] == 1) {
                "no kill in $KILL_TICKS ticks ($sharks sharks, $doses doses); ${state(td)}"
            }
            check(drained > 0) { "the prayers never drained: not clicked on" }
            // One inventory: 28 slots less the other weapon.
            check(sharks + potions <= INVENTORY - 1) { "$sharks sharks and $potions prayer potions: more than one inventory" }
        }

    /* Helpers */

    private fun GameTestScope.script(): TormentedDemonScript = checkNotNull(TormentedDemonScript.live) { "TD script not booted" }

    /** A player hit of [type] for [damage], landed: what he took. */
    private fun GameTestScope.hitFor(deps: Deps, td: Npc, type: HitType, damage: Int): Int {
        val before = td.hitpoints
        td.queueHit(player, 1, type, damage, deps.modifier)
        advance(ticks = HIT_TICKS)
        val took = before - td.hitpoints
        td.hitpoints = td.baseHitpointsLvl
        return took
    }

    private fun GameTestScope.wear(pos: Wearpos, name: String, count: Int = 1) {
        player.worn[pos.slot] = InvObj(objTypes.values.first { it.internalName == name }, count)
    }

    private fun GameTestScope.pray(style: HitType) {
        VarPlayerIntMapSetter.set(player, varbits.protect_from_melee, if (style == HitType.Melee) 1 else 0)
        VarPlayerIntMapSetter.set(player, varbits.protect_from_missiles, if (style == HitType.Ranged) 1 else 0)
        VarPlayerIntMapSetter.set(player, varbits.protect_from_magic, if (style == HitType.Magic) 1 else 0)
    }

    /** Turns on the protection prayer against [style] with a click on its prayer tab button, as a player does. */
    private fun GameTestScope.clickProtect(deps: Deps, style: HitType) {
        val varbit =
            when (style) {
                HitType.Melee -> varbits.protect_from_melee
                HitType.Ranged -> varbits.protect_from_missiles
                else -> varbits.protect_from_magic
            }
        if (player.vars[varbit] != 0 || player.prayerLvl == 0) return
        val button = deps.prayers.prayerComponents.entries.first { it.value.enabled.internalName == varbit.internalName }.key
        eventBus.publish(IfOverlayButton(player, button, -1, null, IfButtonOp.Op1))
    }

    private fun GameTestScope.holdPlayer() {
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
    }

    private fun Npc.occupies(c: CoordGrid): Boolean {
        val size = visType.size
        return c.level == coords.level && c.x in coords.x until coords.x + size && c.z in coords.z until coords.z + size
    }

    private fun GameTestScope.setUp(): Npc {
        for (dx in -16..16 step 8) for (dz in -16..16 step 8) allocZoneCollision(SPOT.translate(dx, dz))
        PlayerAccuracyOverrides.clear()
        player.placeAt(SPOT.translate(-6, 0))
        player.setBossDifficulty(BossDifficulty.Normal)
        player.setBossAutoPrayer(false)
        player.setBaseLevel(stats.hitpoints, PLAYER_HP)
        player.setCurrentLevel(stats.hitpoints, PLAYER_HP)
        player.setBaseLevel(stats.prayer, 99)
        player.setCurrentLevel(stats.prayer, 99)
        advance(ticks = 10)
        val td = spawnNpc(SPOT, npcTypes.values.first { it.internalName == "tormented_demon_1" })
        td.infoProtocol = ObservedNpcInfo
        advance(ticks = 1)
        // The rule is registered at boot; the setUp above cleared it: boot's own is put back as the script does it.
        PlayerAccuracyOverrides.registerSureHit(TormentedDemonScript.KEY) { _, npc -> script().isDefenceless(npc) }
        return td
    }

    private fun GameTestScope.state(td: Npc): String {
        val prayer = TormentedDemonScript.PRAYER
        val me = "player hp=${player.hitpoints} prayer=${player.prayerLvl} at ${player.coords}"
        val him = "td hp=${td.hitpoints} at ${td.coords} prays=${prayer.protecting(td)} taken=${prayer.taken(td)}"
        return "$me; $him style=${script().style(td)} shield=${script().shieldUp(td)} fired=${BossSpecEngine.fired}"
    }

    private object ObservedNpcInfo : NpcInfoProtocol by NoopNpcInfo {
        override fun isActive(): Boolean = true
    }

    private object FightModule : AbstractModule() {
        override fun configure() {
            bind(AttackStyles::class.java).`in`(Scopes.SINGLETON)
            bind(AttackTypes::class.java).`in`(Scopes.SINGLETON)
            install(MagicSpellModule())
            install(PrayerModule())
        }
    }

    private companion object {
        /** A spot in the Ancient Guthixian Temple's range of pins (the Wiki's 4038-4151, 4363-4467). */
        val SPOT = CoordGrid(4100, 4400)
        const val PLAYER_HP = 99
        const val PRAYER_LEVEL = 70
        const val INVENTORY = 28
        const val HIT_TICKS = 2
        const val ROLLS = 200
        /** Ten attacks at his speed 6, and room for the first to start. */
        const val BOMB_WAIT = 75
        const val BOMB_LAND = 6
        /** His cache respawn and room to spare. */
        const val RESPAWN_WAIT = 150
        /** 15 minutes. */
        const val KILL_TICKS = 1500

        @Suppress("UNCHECKED_CAST")
        fun script(name: String): KClass<out PluginScript> =
            Class.forName("org.rsmod.api.combat.scripts.$name").kotlin as KClass<out PluginScript>

        val SCRIPTS: Array<KClass<out PluginScript>> =
            arrayOf(
                script("PvNCombatScript"),
                script("NvPCombatScript"),
                script("NpcRetaliateScript"),
                WeaponAttackStylesScript::class,
                WeaponAttackTypesScript::class,
                NpcHitScript::class,
                PlayerHitScript::class,
                NpcDeathScript::class,
                PrayerTabScript::class,
                BossToolkitScript::class,
                BossSpecEngineScript::class,
                TormentedDemonScript::class,
            )
    }
}
