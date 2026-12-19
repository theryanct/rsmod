package org.rsmod.content.skills.magic.spell.attacks

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Scopes
import jakarta.inject.Inject
import kotlin.reflect.KClass
import net.rsprot.protocol.game.incoming.npcs.OpNpcT
import net.rsprot.protocol.game.outgoing.misc.player.MessageGame
import net.rsprot.protocol.util.CombinedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.interfaces
import org.rsmod.api.config.refs.objs
import org.rsmod.api.config.refs.stats
import org.rsmod.api.config.refs.varns
import org.rsmod.api.net.rsprot.handlers.OpNpcTHandler
import org.rsmod.api.spells.MagicSpellModule
import org.rsmod.api.spells.events.SpellHitEvent
import org.rsmod.api.spells.runes.combo.ComboRuneRepository
import org.rsmod.api.spells.runes.combo.ComboRuneScript
import org.rsmod.api.spells.runes.compact.CompactRuneRepository
import org.rsmod.api.spells.runes.compact.CompactRuneScript
import org.rsmod.api.spells.runes.fake.FakeRuneRepository
import org.rsmod.api.spells.runes.fake.FakeRuneScript
import org.rsmod.api.spells.runes.staves.StaffSubstituteRepository
import org.rsmod.api.spells.runes.staves.StaffSubstituteScript
import org.rsmod.api.spells.runes.subs.RuneSubstituteRepository
import org.rsmod.api.spells.runes.subs.RuneSubstituteScript
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneRepository
import org.rsmod.api.spells.runes.unlimited.UnlimitedRuneScript
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.setFeature
import org.rsmod.api.testing.GameTestState
import org.rsmod.api.testing.scope.GameTestScope
import org.rsmod.game.entity.Npc
import org.rsmod.game.inv.InvObj
import org.rsmod.game.type.TypeListMap
import org.rsmod.game.type.category.CategoryTypeList
import org.rsmod.game.type.clientscript.ClientScriptTypeList
import org.rsmod.game.type.comp.UnpackedComponentType
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.game.type.gameval.GameValNameMap
import org.rsmod.game.type.headbar.HeadbarTypeList
import org.rsmod.game.type.hitmark.HitmarkTypeList
import org.rsmod.game.type.interf.IfEvent
import org.rsmod.game.type.jingle.JingleTypeList
import org.rsmod.game.type.midi.MidiTypeList
import org.rsmod.game.type.model.ModelTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.game.type.spot.SpotanimTypeList
import org.rsmod.game.type.varnbit.VarnBitTypeList
import org.rsmod.game.type.walktrig.WalkTriggerTypeList
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript

/**
 * Crumble Undead through the client's real cast path: the spellbook overlay open, an OpNpcT packet
 * on `magic_spellbook:crumble_undead` queued on the test client and handled by the real
 * [OpNpcTHandler], then PvN combat ([org.rsmod.api.combat.PvNCombat]) looks the spell up in the
 * SpellAttackRegistry that [SpellAttacksModule] fills.
 *
 * The accuracy roll can splash, so the undead test recasts (one cast per attack delay) until a hit
 * lands; the splash path publishes no [SpellHitEvent] by design.
 */
@Execution(ExecutionMode.SAME_THREAD)
class CrumbleUndeadTest {
    class Deps @Inject constructor(val opNpcT: OpNpcTHandler)

    @Test
    fun GameTestState.`crumble undead on an undead npc lands a hit, gives xp and uses runes`() =
        runSpellTest { deps ->
            val crumble = crumbleButton()
            assertTrue(crumble.hasEvent(IfEvent.TgtNpc)) { "crumble_undead has no TgtNpc event" }
            prepare()
            val zombie = spawn(npcType("zombie_unarmed"))
            val hits = ArrayList<Npc>()
            eventBus.subscribeUnbound(SpellHitEvent::class.java) {
                if (spell.id == objs.spell_crumble_undead.id && caster === player) {
                    (target as? Npc)?.let { hits += it }
                }
            }
            val xpBefore = player.statMap.getXP(stats.magic)
            val chaosBefore = player.inv.count(obj("chaosrune"))
            val earthBefore = player.inv.count(obj("earthrune"))
            val airBefore = player.inv.count(obj("airrune"))

            val messages = ArrayList<String>()
            var attempts = 0
            while (hits.isEmpty() && attempts < MAX_ATTEMPTS) {
                attempts++
                cast(deps, crumble, zombie)
                // The attack delay is 5 ticks: one cast per window.
                repeat(CAST_WINDOW) {
                    messages += messages()
                    if (hits.isEmpty()) advance()
                }
            }

            assertTrue(messages.none { it == ONLY_UNDEAD }) { "Refused an undead npc: $messages" }
            assertTrue(hits.isNotEmpty()) { "No SpellHitEvent in $attempts casts; messages=$messages" }
            assertTrue(hits.all { it === zombie })
            assertTrue(player.statMap.getXP(stats.magic) > xpBefore) { "No magic xp gained" }
            // Exact cost per cast (Wiki Crumble Undead: 2 air, 2 earth, 1 chaos), one cast per attempt:
            // a double charge or a missing rune shows as a wrong delta.
            assertEquals(attempts, chaosBefore - player.inv.count(obj("chaosrune"))) { "chaos used over $attempts cast(s)" }
            assertEquals(2 * attempts, earthBefore - player.inv.count(obj("earthrune"))) { "earth used over $attempts cast(s)" }
            assertEquals(2 * attempts, airBefore - player.inv.count(obj("airrune"))) { "air used over $attempts cast(s)" }
            println("CRUMBLE: undead hit after $attempts cast(s), zombie hp=${zombie.hitpoints}")
        }

    /**
     * Backlog #1226: a landed hit pays the cast (Wiki: 24.5) and 2 Magic / 1.33 Hitpoints per damage;
     * one flat armour absorbs pays the cast alone. Every roll is pinned to [ROLL], so both land.
     */
    @Test
    fun GameTestState.`crumble undead pays damage xp only for damage dealt`() {
        // Magic 24.5 + 2 x 5; Hitpoints 5 x 1.33 = 6.65 (fine xp: xp x 10, floored).
        assertEquals(CAST_FINE_XP + 100 to 66, firstCastXp(flatArmour = 0), "fine Magic and Hitpoints xp for $ROLL damage")
        assertEquals(CAST_FINE_XP to 0, firstCastXp(flatArmour = 200), "fine Magic and Hitpoints xp for an absorbed hit")
    }

    /** The fine Magic and Hitpoints xp of one landed cast at a zombie with [flatArmour]. */
    private fun GameTestState.firstCastXp(flatArmour: Int): Pair<Int, Int> {
        var gained = 0 to 0
        runSpellTest { deps ->
            val crumble = crumbleButton()
            prepare()
            val zombie = spawn(npcType("zombie_unarmed"))
            zombie.baseHitpointsLvl = 500
            zombie.hitpoints = 500
            zombie.vars[varns.flat_armour] = flatArmour
            // AiSpawnScript (not loaded here) sets this at spawn.
            zombie.combatXpMultiplier = 1000
            var hits = 0
            eventBus.subscribeUnbound(SpellHitEvent::class.java) {
                if (spell.id == objs.spell_crumble_undead.id && caster === player) hits++
            }
            val magic = player.statMap.getFineXP(stats.magic)
            val hitpoints = player.statMap.getFineXP(stats.hitpoints)
            repeat(PINS) { random.next = ROLL }
            cast(deps, crumble, zombie)
            repeat(CAST_WINDOW) { if (hits == 0) advance() }
            random.clearQueued()
            assertEquals(1, hits, "one landed cast")
            gained = player.statMap.getFineXP(stats.magic) - magic to player.statMap.getFineXP(stats.hitpoints) - hitpoints
        }
        return gained
    }

    @Test
    fun GameTestState.`crumble undead on a non-undead npc is refused before runes are used`() =
        runSpellTest { deps ->
            val crumble = crumbleButton()
            prepare()
            val cow = spawn(npcType("cow"))
            var hits = 0
            eventBus.subscribeUnbound(SpellHitEvent::class.java) {
                if (spell.id == objs.spell_crumble_undead.id) hits++
            }
            val xpBefore = player.statMap.getXP(stats.magic)
            val runesBefore = runeCounts()

            cast(deps, crumble, cow)
            val seen = ArrayList<String>()
            for (tick in 1..CAST_WINDOW) {
                seen += messages()
                if (ONLY_UNDEAD in seen) break
                advance()
            }
            // A few more ticks: nothing else may happen (no delayed hit, no rune use).
            repeat(CAST_WINDOW) {
                advance()
                seen += messages()
            }

            assertTrue(ONLY_UNDEAD in seen) { "Expected '$ONLY_UNDEAD', saw $seen" }
            assertEquals(runesBefore, runeCounts(), "runes used on a refused cast")
            assertEquals(xpBefore, player.statMap.getXP(stats.magic), "xp gained on a refused cast")
            assertEquals(0, hits, "SpellHitEvent published for a non-undead npc")
        }

    private fun GameTestScope.prepare() {
        allocZoneCollision(OPEN_FROM)
        player.clearInv()
        // Runes are free by default (Feature.InfiniteRunes); this test pins their use.
        player.setFeature(Feature.InfiniteRunes, false)
        for (stat in listOf(stats.magic, stats.hitpoints)) {
            player.setBaseLevel(stat, 99)
            player.setCurrentLevel(stat, 99)
        }
        player.inv[0] = InvObj(obj("chaosrune"), RUNE_SUPPLY)
        player.inv[1] = InvObj(obj("earthrune"), RUNE_SUPPLY)
        player.inv[2] = InvObj(obj("airrune"), RUNE_SUPPLY)
        player.teleport(OPEN_FROM)
        advance(ticks = 2)
        client.clearOutgoing()
        if (!player.ui.containsOverlay(interfaces.magic_spellbook)) {
            player.ifOpenOverlay(interfaces.magic_spellbook, components.toplevel_target_side6)
        }
        advance()
        // Past the active-combat delay: on a fresh world every combat clock still reads "in combat"
        // ("I'm already under attack."), same as the bot server test.
        advance(ticks = WORLD_WARMUP_TICKS)
    }

    private fun GameTestScope.spawn(type: UnpackedNpcType): Npc =
        spawnNpc(OPEN_FROM.translateX(3), type)

    private fun GameTestState.npcType(internalName: String): UnpackedNpcType =
        cacheTypes.npcs.values.first { it.internalName == internalName }

    private fun GameTestScope.cast(deps: Deps, comp: UnpackedComponentType, npc: Npc) {
        client.clearOutgoing()
        val message = OpNpcT(npc.slotId, false, CombinedId(comp.interfaceId, comp.component), -1, -1)
        client.queue(deps.opNpcT, message)
        advance()
    }

    private fun GameTestScope.messages(): List<String> =
        client.filterIsInstance<MessageGame>().map { it.message }

    private fun GameTestScope.runeCounts(): List<Int> =
        listOf("chaosrune", "earthrune", "airrune").map { player.inv.count(obj(it)) }

    private fun GameTestScope.obj(name: String): UnpackedObjType = firstObjType { it.internalName == name }

    private fun GameTestState.crumbleButton(): UnpackedComponentType =
        cacheTypes.components.values.first { it.internalName == "magic_spellbook:crumble_undead" }

    private fun GameTestState.runSpellTest(body: GameTestScope.(Deps) -> Unit) =
        runInjectedGameTest(Deps::class, SpellTestModule, *scripts()) { body(it) }

    @Suppress("UNCHECKED_CAST")
    private fun scripts(): Array<KClass<out PluginScript>> {
        val internal =
            INTERNAL_SCRIPTS.map { (Class.forName(it) as Class<out PluginScript>).kotlin }
        val runes =
            listOf(
                ComboRuneScript::class,
                CompactRuneScript::class,
                FakeRuneScript::class,
                StaffSubstituteScript::class,
                RuneSubstituteScript::class,
                UnlimitedRuneScript::class,
            )
        return (internal + runes).toTypedArray()
    }

    /**
     * The live server's spell, rune and combat bindings. The combat modules and scripts are
     * internal to their projects, so they are created by name.
     */
    private object SpellTestModule : AbstractModule() {
        override fun configure() {
            // The cache type lists GameTestScope's injector does not bind (same list as the quest
            // playthrough runner's strict child module).
            install(TypeListModule)
            install(MagicSpellModule())
            install(SpellAttacksModule())
            bind(ComboRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(CompactRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(FakeRuneRepository::class.java).`in`(Scopes.SINGLETON)
            bind(RuneSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(StaffSubstituteRepository::class.java).`in`(Scopes.SINGLETON)
            bind(UnlimitedRuneRepository::class.java).`in`(Scopes.SINGLETON)
            for (name in INTERNAL_MODULES) {
                val ctor = Class.forName(name).getDeclaredConstructor()
                ctor.isAccessible = true
                install(ctor.newInstance() as AbstractModule)
            }
        }
    }

    private object TypeListModule : AbstractModule() {
        @Provides fun spotanims(map: TypeListMap): SpotanimTypeList = map.spotanims

        @Provides fun jingles(map: TypeListMap): JingleTypeList = map.jingles

        @Provides fun walkTriggers(map: TypeListMap): WalkTriggerTypeList = map.walkTriggers

        @Provides fun varnbits(map: TypeListMap): VarnBitTypeList = map.varnbits

        @Provides fun headbars(map: TypeListMap): HeadbarTypeList = map.headbars

        @Provides fun hitmarks(map: TypeListMap): HitmarkTypeList = map.hitmarks

        @Provides fun categories(map: TypeListMap): CategoryTypeList = map.categories

        @Provides fun midis(map: TypeListMap): MidiTypeList = map.midis

        @Provides fun models(map: TypeListMap): ModelTypeList = map.models

        @Provides fun gameVals(map: TypeListMap): GameValNameMap = map.gameVals

        @Provides fun clientscripts(map: TypeListMap): ClientScriptTypeList = map.clientscripts
    }

    private companion object {
        const val ONLY_UNDEAD = "This spell only works on the undead."
        const val RUNE_SUPPLY = 100

        /** Wiki "Crumble Undead" `exp = 24.5`, in fine xp (xp x 10). */
        const val CAST_FINE_XP = 245

        /** Every pinned roll: the cast lands and deals 5. */
        const val ROLL = 5
        const val PINS = 64

        /** Ticks past the active-combat delay (a fresh world reads "already under attack"). */
        const val WORLD_WARMUP_TICKS = 20
        const val MAX_ATTEMPTS = 20
        const val CAST_WINDOW = 6

        /** An empty zone off the map: nothing in the way of a 3-tile cast. */
        val OPEN_FROM = CoordGrid(1609, 1610, 0)

        /** Same module set the quest playthrough runner's `combat = true` world loads. */
        val INTERNAL_MODULES =
            listOf(
                "org.rsmod.api.spells.attack.SpellAttackModule",
                "org.rsmod.api.combat.weapon.WeaponModule",
                "org.rsmod.api.combat.CombatModule",
                "org.rsmod.api.specials.SpecialAttackModule",
                "org.rsmod.content.other.special.attacks.SpecialAttackModule",
            )

        /** The registry fill and the PvN combat chain (see the quest runner's CombatScripts). */
        val INTERNAL_SCRIPTS =
            listOf(
                "org.rsmod.api.spells.attack.scripts.SpellAttackScript",
                "org.rsmod.api.combat.scripts.PvNCombatScript",
                "org.rsmod.api.combat.scripts.NvPCombatScript",
                "org.rsmod.api.combat.scripts.NpcRetaliateScript",
                "org.rsmod.api.combat.scripts.PlayerRetaliateScript",
                "org.rsmod.api.combat.weapon.scripts.WeaponAttackStylesScript",
                "org.rsmod.api.combat.weapon.scripts.WeaponAttackTypesScript",
                "org.rsmod.api.specials.scripts.SpecialAttackScript",
                "org.rsmod.api.specials.scripts.SpecialEnergyScript",
                "org.rsmod.content.interfaces.combat.tab.CombatTabScript",
                "org.rsmod.api.hit.plugin.PlayerHitScript",
                "org.rsmod.api.hit.plugin.NpcHitScript",
                "org.rsmod.api.death.plugin.NpcDeathScript",
            )
    }
}
