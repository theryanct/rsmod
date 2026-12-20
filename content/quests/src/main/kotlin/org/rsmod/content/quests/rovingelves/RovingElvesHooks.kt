package org.rsmod.content.quests.rovingelves

// HOOK-owned (one op handler per id; the spec binds none of these):
//   roving_new_consecration_seed  Plant (held op): the ritual by the Chalice of Eternity (stage 4)
// Shared with Waterfall Quest (WaterfallQuest.kt owns them; Roving Elves only walks through):
//   glarials_tombstone_waterfall_quest, lograft_waterfall_quest, the rock / dead tree ropes,
//   waterfall_ledge_door (no amulet needed after Waterfall Quest), baxtorian_crate / _door_2.

import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.rsmod.api.combat.commons.player.combatPlayDefendAnim
import org.rsmod.api.combat.commons.types.MeleeAttackType
import org.rsmod.api.combat.formulas.AccuracyFormulae
import org.rsmod.api.npc.events.NpcAttackHitEvent
import org.rsmod.api.player.hit.modifier.StandardPlayerHitModifier
import org.rsmod.api.player.hit.modifier.ThroughPrayerHitModifier
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.random.GameRandom
import org.rsmod.api.script.onOpHeld1
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.bosses.toolkit.QuestBossFight
import org.rsmod.content.quests.framework.QuestDef
import org.rsmod.content.quests.framework.QuestDialogue
import org.rsmod.content.quests.framework.carries
import org.rsmod.content.quests.framework.completeQuest
import org.rsmod.content.quests.framework.questState
import org.rsmod.content.quests.framework.runQuestSection
import org.rsmod.content.quests.framework.setQuestState
import org.rsmod.content.quests.framework.spec.QuestSpecHooks
import org.rsmod.events.EventBus
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Roving Elves' scenes. The anchor wires them in:
 * ```
 * with(roving) { bindScenes(ROVING_ELVES) }
 * with(spec) { bind(ROVING_ELVES, SPEC, RovingElves::class.java, roving.hooks()) }
 * ```
 *
 * Everything else is spec or data: Islwyn / Eluned talks (the seed enchant, a lost seed replaced,
 * the bow-or-shield reward), the Moss Guardian in Glarial's tomb (a world spawn, QH 2515,9844; spec
 * `moss_guardian`, [blow] here) and its seed ([[drops]]), and Eluned beside each of Islwyn's two camps (quests npcs.toml).
 *
 * Stages (varp roving_elves_quest, Quest Helper): 3 the seed fetched, 4 enchanted (plant it), 5
 * planted (back to Islwyn), 6 complete.
 */
@Singleton
class RovingElvesHooks
@Inject
constructor(
    private val fight: QuestBossFight,
    private val accuracy: AccuracyFormulae,
    private val random: GameRandom,
    private val objTypes: ObjTypeList,
    private val eventBus: EventBus,
) {
    private val dialogue: QuestDialogue by lazy { QuestDialogue.load(RovingElvesHooks::class.java, DIALOGUE) }

    private lateinit var quest: QuestDef

    /** Islwyn's reward choice: the bow or the shield, only with room for it (Wiki transcript). */
    fun hooks(): QuestSpecHooks =
        QuestSpecHooks().apply {
            action(REWARD_BOW) { reward(RovingObjs.crystal_bow) }
            action(REWARD_SHIELD) { reward(RovingObjs.crystal_shield) }
        }

    private fun ProtectedAccess.reward(obj: ObjType) {
        if (inv.freeSpace() == 0) return // the section's "you don't have enough room" box
        // inline-rewards: allow the bow or shield is the player's pick in Islwyn's dialogue ([rewards] choice)
        invAdd(inv, obj)
        completeQuest(quest)
    }

    fun ScriptContext.bindScenes(quest: QuestDef) {
        this@RovingElvesHooks.quest = quest
        onOpHeld1(RovingObjs.enchanted_seed) { plant() }
        fight.start(this, "moss_guardian", hooks = mapOf("blow" to ::blow))
    }

    /**
     * Wiki (Mod Ash): "First it tries standard melee. If that accuracy roll fails, it rolls its melee accuracy against your
     * magical defence to do magical damage", which goes through Protect from Magic. The splash is the Wiki's "magical
     * splashing effect when they attack"; that it is this graphic is inferred from its name in the cache.
     */
    private fun blow(npc: Npc, target: Player) {
        target.spotanim(RovingSpots.impact)
        val melee = accuracy.rollMeleeAccuracy(npc, target, MeleeAttackType.Crush, random)
        val magic = !melee && accuracy.rollMagicalMeleeAccuracy(npc, target, random)
        val type = if (magic) HitType.Magic else HitType.Melee
        val damage = if (melee || magic) random.of(0..BLOW_MAX) else 0
        val modifier = if (magic) ThroughPrayerHitModifier else StandardPlayerHitModifier
        val hit = target.queueHit(npc, 1, type, damage, modifier = modifier)
        target.combatPlayDefendAnim(objTypes)
        eventBus.publish(NpcAttackHitEvent(npc, target, type, hit.damage, melee || magic))
    }

    /** Wiki: "Bury the seed anywhere next to the chalice"; a spade is needed. */
    private suspend fun ProtectedAccess.plant() {
        if (!carries(RovingObjs.spade)) {
            runQuestSection(null, dialogue, "Trying to plant the seed without a spade")
            return
        }
        val here = player.coords
        val inCavern = here.level == 0 && here.x in CAVERN_X && here.z in CAVERN_Z
        if (!inCavern || player.questState(quest) != ENCHANTED) {
            runQuestSection(null, dialogue, "Trying to plant the seed at an incorrect location")
            return
        }
        invDel(inv, RovingObjs.enchanted_seed)
        runQuestSection(null, dialogue, "Planting the seed in the Chalice of Eternity cavern")
        player.setQuestState(quest, PLANTED)
    }

    companion object {
        const val DIALOGUE = "roving_elves"
        const val REWARD_BOW = "roving_reward_bow"
        const val REWARD_SHIELD = "roving_reward_shield"

        private const val ENCHANTED = 4
        internal const val PLANTED = 5

        /** The spec's max_hit. */
        private const val BLOW_MAX = 14

        /** Authored: the Chalice of Eternity cavern around the chalice (Quest Helper 2604,9911). */
        private val CAVERN_X = 2595..2613
        private val CAVERN_Z = 9900..9920
    }
}

internal object RovingSpots : SpotanimReferences() {
    val impact = find("roving_mossgiant_impact")
}

internal object RovingObjs : ObjReferences() {
    val enchanted_seed = find("roving_new_consecration_seed")
    val spade = find("spade")
    // Charges (500 on the Wiki) wait for crystal-equipment charges (not built).
    val crystal_bow = find("crystal_bow")
    val crystal_shield = find("crystal_shield")
}
