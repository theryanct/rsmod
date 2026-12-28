package org.rsmod.content.skills.magic.utility

import jakarta.inject.Inject
import org.rsmod.api.combat.NpcAttackStats
import org.rsmod.api.combat.commons.npc.attackRate
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.combat.manager.MagicRuneManager.CastResult
import org.rsmod.api.combat.maxhit.npc.NpcMeleeMaxHit
import org.rsmod.api.config.aliases.ParamInt
import org.rsmod.api.config.refs.categories
import org.rsmod.api.config.npc.NpcAttributeTable
import org.rsmod.api.config.refs.params
import org.rsmod.content.generic.poison.PoisonImmunity
import org.rsmod.content.generic.poison.VenomImmunity
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.script.onApNpcT
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.api.type.refs.comp.ComponentReferences
import org.rsmod.api.type.refs.interf.InterfaceReferences
import org.rsmod.api.type.refs.obj.ObjReferences
import org.rsmod.api.type.refs.seq.SeqReferences
import org.rsmod.api.type.refs.spot.SpotanimReferences
import org.rsmod.content.skills.magic.utility.DreamMentorSpellGate.dreamMentorLocked
import org.rsmod.game.entity.Npc
import org.rsmod.game.type.category.isType
import org.rsmod.game.type.npc.UnpackedNpcType
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Lunar spell Monster Examine (Wiki: 66 Magic, 1 astral + 1 cosmic + 1 mind, 61 xp). Cast on an
 * npc, it opens `dream_monster_stat` and fills its four tabs through client script
 * `dream_monster_populate` (one string, `stats|aggressive|defensive|other|name`; each tab's lines
 * joined by `<br>`). The fields are the Wiki's per tab: Stats (combat level, current hitpoints /
 * attack / defence / strength / magic / ranged, max hit, main attack style), Aggressive (attack
 * speed and the non-zero bonuses), Defensive (the non-zero bonuses and armour) and Other
 * attributes (only those the npc has). The line wording is authored: the Wiki shows the fields,
 * not the text. Kourend & Kebos Hard: a mountain troll south of Mount Quidamortem (Quest Helper
 * KourendHard: death_troll_melee 1-4/6; the spawns at 1216-1279 x 3456-3583).
 */
class MonsterExamineScript
@Inject
constructor(
    private val spells: MagicSpellRegistry,
    private val runes: MagicRuneManager,
    private val xpMods: XpModifiers,
    private val diaries: AchievementDiaries,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onApNpcT(MonsterExamineComponents.spell) { examine(it.npc) }
    }

    private suspend fun ProtectedAccess.examine(npc: Npc) {
        if (dreamMentorLocked()) return
        val spell = spells.getObjSpell(MonsterExamineObjs.spell) ?: return
        if (runes.attemptCast(player, spell) is CastResult.Failure) return
        faceSquare(npc.coords)
        anim(MonsterExamineSeqs.cast)
        npc.spotanim(MonsterExamineSpots.target, height = 92)
        statAdvance(stats.magic, spell.castXp * xpMods.get(player, stats.magic))
        // The task counts on the cast itself, before the suspension (an attack can cut it short).
        if (isKourendTroll(npc)) diaries.complete(player, DiaryTask.KourendMonsterExamine)
        delay(1)
        ifOpenMainModal(MonsterExamineInterfaces.stats)
        runClientScript(POPULATE, statsString(npc))
    }

    private fun isKourendTroll(npc: Npc): Boolean {
        val name = npc.type.internalName.orEmpty()
        val c = npc.coords
        return name in KOUREND_TROLLS && c.level == 0 && c.x in 1216..1279 && c.z in 3456..3583
    }

    companion object {
        /** `[clientscript,dream_monster_populate]`. */
        private const val POPULATE = 1179

        private val KOUREND_TROLLS =
            setOf("death_troll_melee1", "death_troll_melee2", "death_troll_melee3", "death_troll_melee4", "death_troll_melee6")

        internal fun statsString(npc: Npc): String {
            val type = npc.visType
            return listOf(stats(npc, type), aggressive(npc, type), defensive(type), other(type), type.name)
                .joinToString("|")
        }

        private fun stats(npc: Npc, type: UnpackedNpcType): String {
            val rangedMagic = NpcAttackStats.rangedMagic(type.internalName.orEmpty())
            val maxHit =
                rangedMagic?.maxHit
                    ?: NpcMeleeMaxHit.calculateBaseDamage(
                        NpcMeleeMaxHit.calculateEffectiveStrength(npc.strengthLvl),
                        type.bonus(params.melee_strength),
                    )
            return listOf(
                    "Combat level: ${type.vislevel}",
                    "Hitpoints: ${npc.hitpoints}",
                    "Attack: ${npc.attackLvl}",
                    "Defence: ${npc.defenceLvl}",
                    "Strength: ${npc.strengthLvl}",
                    "Magic: ${npc.magicLvl}",
                    "Ranged: ${npc.rangedLvl}",
                    "Max hit: $maxHit",
                    "Main attack style: ${mainStyle(type)}",
                )
                .joinToString("<br>")
        }

        private fun mainStyle(type: UnpackedNpcType): String {
            val rangedMagic = NpcAttackStats.rangedMagic(type.internalName.orEmpty())
            if (rangedMagic != null) return if (rangedMagic.magic) "Magic" else "Ranged"
            val category = type.paramOrNull(params.npc_attack_type)
            return when {
                category.isType(categories.attacktype_stab) -> "Stab"
                category.isType(categories.attacktype_slash) -> "Slash"
                else -> "Crush"
            }
        }

        private fun aggressive(npc: Npc, type: UnpackedNpcType): String {
            val speed = NpcAttackStats.rangedMagic(type.internalName.orEmpty())?.speed ?: npc.attackRate()
            val lines = mutableListOf("Attack speed: $speed")
            lines += bonusLines(
                type,
                "Stab bonus" to params.attack_stab,
                "Slash bonus" to params.attack_slash,
                "Crush bonus" to params.attack_crush,
                "Ranged bonus" to params.attack_ranged,
                "Magic bonus" to params.attack_magic,
                "Strength bonus" to params.melee_strength,
                "Ranged strength bonus" to params.ranged_strength,
                "Magic strength bonus" to params.npc_magic_damage_bonus,
            )
            return lines.joinToString("<br>")
        }

        private fun defensive(type: UnpackedNpcType): String {
            val lines =
                bonusLines(
                    type,
                    "Stab bonus" to params.defence_stab,
                    "Slash bonus" to params.defence_slash,
                    "Crush bonus" to params.defence_crush,
                    "Magic bonus" to params.defence_magic,
                    "Light ranged bonus" to params.defence_light,
                    "Standard ranged bonus" to params.defence_standard,
                    "Heavy ranged bonus" to params.defence_heavy,
                )
            return lines.ifEmpty { listOf("None") }.joinToString("<br>")
        }

        private fun other(type: UnpackedNpcType): String {
            val lines = mutableListOf<String>()
            if (type.bonus(params.slayer_experience) > 0) lines += "Can be killed for a Slayer task."
            // The param, or generic-poison's Wiki table that WeaponPoison reads too (rsmod-backlog#1370).
            if (type.bonus(params.poison_immunity) > 0 || PoisonImmunity.isImmune(type.internalName)) lines += "Immune to poison."
            // Venom: also the npcs the Wiki lists as immune to venom only (venom_immune_npcs.tsv).
            val name = type.internalName
            if (type.bonus(params.venom_immunity) > 0 || PoisonImmunity.isVenomImmune(name) || VenomImmunity.isImmune(name)) lines += "Immune to venom."
            if (type.bonus(params.cannon_immunity) > 0) lines += "Can't be attacked with a cannon."
            if (type.bonus(params.thrall_immunity) > 0) lines += "Immune to thralls."
            if (type.bonus(params.demon) > 0 || NpcAttributeTable.has(type.internalName, NpcAttributeTable.DEMON)) lines += "Demonic."
            if (type.bonus(params.draconic) > 0 || NpcAttributeTable.has(type.internalName, NpcAttributeTable.DRAGON)) lines += "Draconic."
            if (type.bonus(params.golem) > 0) lines += "Golem."
            if (type.bonus(params.undead) > 0 || NpcAttributeTable.has(type.internalName, NpcAttributeTable.UNDEAD)) lines += "Undead."
            if (type.bonus(params.leafy) > 0 || NpcAttributeTable.has(type.internalName, NpcAttributeTable.LEAFY)) lines += "Leafy."
            if (type.bonus(params.kalphite) > 0 || NpcAttributeTable.has(type.internalName, NpcAttributeTable.KALPHITE)) lines += "Kalphite."
            val weakness = type.bonus(params.elemental_weakness_percent)
            if (weakness > 0) lines += "Elemental weakness: $weakness%"
            return lines.ifEmpty { listOf("None") }.joinToString("<br>")
        }

        private fun bonusLines(type: UnpackedNpcType, vararg rows: Pair<String, ParamInt>): List<String> =
            rows.mapNotNull { (label, param) ->
                val v = type.bonus(param)
                if (v == 0) null else "$label: ${if (v > 0) "+" else ""}$v"
            }

        private fun UnpackedNpcType.bonus(param: ParamInt): Int = paramOrNull(param) ?: 0
    }
}

internal object MonsterExamineComponents : ComponentReferences() {
    val spell = find("magic_spellbook:monster_examine")
}

internal object MonsterExamineInterfaces : InterfaceReferences() {
    val stats = find("dream_monster_stat")
}

internal object MonsterExamineObjs : ObjReferences() {
    val spell = find("66_monster_examine")
}

internal object MonsterExamineSeqs : SeqReferences() {
    val cast = find("dream_player_monsterexam_statspy")
}

internal object MonsterExamineSpots : SpotanimReferences() {
    val target = find("dream_spell_monsterexam_statspy_spotanim")
}
