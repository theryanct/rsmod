package org.rsmod.content.skills.magic.utility

import org.rsmod.content.skills.magic.utility.TeleportQuestGate.teleportQuestLocked

import com.github.michaelbull.logging.InlineLogger
import jakarta.inject.Inject
import org.rsmod.api.combat.commons.magic.MagicSpell
import org.rsmod.api.combat.commons.magic.Spellbook
import org.rsmod.api.combat.manager.MagicRuneManager
import org.rsmod.api.combat.manager.MagicRuneManager.CastResult
import org.rsmod.api.config.Constants
import org.rsmod.api.config.refs.components
import org.rsmod.api.config.refs.params
import org.rsmod.api.config.refs.projanims
import org.rsmod.api.config.refs.stats
import org.rsmod.api.diaries.AchievementDiaries
import org.rsmod.api.diaries.DiaryTask
import org.rsmod.api.invtx.invAdd
import org.rsmod.api.npc.interact.AiPlayerInteractions
import org.rsmod.api.npc.isValidTarget
import org.rsmod.api.npc.opPlayer2
import org.rsmod.api.player.events.interact.NpcTDefaultEvents
import org.rsmod.api.player.events.interact.OpObjTEvent
import org.rsmod.api.player.features.Feature
import org.rsmod.api.player.features.isFeatureOn
import org.rsmod.api.player.output.ClientScripts
import org.rsmod.api.player.output.GameplayLog
import org.rsmod.api.player.output.mes
import org.rsmod.api.player.protect.ProtectedAccess
import org.rsmod.api.player.protect.ProtectedAccessLauncher
import org.rsmod.api.obj.plugin.ObjTakenEvent
import org.rsmod.api.player.hit.queueHit
import org.rsmod.api.player.stat.baseHitpointsLvl
import org.rsmod.api.player.stat.magicLvl
import org.rsmod.api.player.stat.smithingLvl
import org.rsmod.api.player.ui.IfOverlayButton
import org.rsmod.api.repo.obj.ObjRepository
import org.rsmod.api.repo.world.WorldRepository
import org.rsmod.api.script.onApNpcT
import org.rsmod.api.script.onEvent
import org.rsmod.api.script.onIfOverlayButton
import org.rsmod.api.script.onIfOverlayButtonT
import org.rsmod.api.spells.MagicSpellRegistry
import org.rsmod.api.stats.xpmod.XpModifiers
import org.rsmod.content.other.teleportjewellery.WildernessLevel
import org.rsmod.content.skills.magic.utility.AlchemyHooks.alchemyAnswer
import org.rsmod.content.skills.magic.utility.BonesHooks.castDone
import org.rsmod.content.skills.magic.utility.EnchantHooks.enchantAnswer
import org.rsmod.content.skills.magic.utility.TelegrabHooks.afterTaken
import org.rsmod.content.skills.magic.utility.TelegrabHooks.vetoed
import org.rsmod.game.entity.Npc
import org.rsmod.game.entity.NpcList
import org.rsmod.game.entity.Player
import org.rsmod.game.hit.HitType
import org.rsmod.game.obj.Obj
import org.rsmod.game.type.comp.ComponentType
import org.rsmod.game.type.interf.IfButtonOp
import org.rsmod.game.type.obj.ObjType
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.game.type.obj.UnpackedObjType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

private val logger = InlineLogger()

/**
 * Standard spellbook utility spells. Levels, runes and cast xp come from the cache spell objs
 * (via [MagicSpellRegistry]); runes are checked and removed by [MagicRuneManager], which also
 * honours the Infinite runes toggle. Targets are validated before any runes are used.
 * - City teleports (wiki landing tiles).
 * - Low / high alchemy: 40% / 60% of the item's value in coins.
 * - Superheat item: ore -> bar (wiki smithing levels and xp; iron becomes steel with 2 coal).
 * - Bones to bananas / peaches (peaches once unlocked at the Mage Training Arena), Lvl-1 (sapphire) .. Lvl-7 (zenyte) enchant.
 * - Telekinetic Grab on a ground item (spell-on-obj via [OpObjTEvent]): within 10 tiles and in
 *   line of sight, projectile to the item, then it is taken into the inventory if still there.
 * - Authored: Telekinetic Grab on an npc (spell-on-npc, approached from range like the ground
 *   item): only npcs a module owns through [TelegrabHooks.npc] react; the rest do nothing.
 */
class MagicUtilityScript
@Inject
constructor(
    private val spells: MagicSpellRegistry,
    private val runes: MagicRuneManager,
    private val objTypes: ObjTypeList,
    private val xpMods: XpModifiers,
    private val protectedAccess: ProtectedAccessLauncher,
    private val objRepo: ObjRepository,
    private val worldRepo: WorldRepository,
    private val diaries: AchievementDiaries,
    private val npcList: NpcList,
    private val aiInteractions: AiPlayerInteractions,
) : PluginScript() {
    override fun ScriptContext.startup() {
        onEvent<ObjTakenEvent> { wineTakenByHand(player, obj, at) }
        teleport(MagicUtilityComponents.varrock_teleport, MagicUtilitySpells.varrock_teleport, CoordGrid(3213, 3424))
        teleport(MagicUtilityComponents.lumbridge_teleport, MagicUtilitySpells.lumbridge_teleport, CoordGrid(3222, 3218))
        teleport(MagicUtilityComponents.falador_teleport, MagicUtilitySpells.falador_teleport, CoordGrid(2964, 3378))
        teleport(MagicUtilityComponents.camelot_teleport, MagicUtilitySpells.camelot_teleport, CoordGrid(2757, 3479))
        teleport(MagicUtilityComponents.ardougne_teleport, MagicUtilitySpells.ardougne_teleport, CoordGrid(2662, 3305))
        teleport(MagicUtilityComponents.watchtower_teleport, MagicUtilitySpells.watchtower_teleport, CoordGrid(2546, 3114, 2))

        onItem(MagicUtilityComponents.low_alchemy) { slot -> alchemy(slot, high = false) }
        onItem(MagicUtilityComponents.high_alchemy) { slot -> alchemy(slot, high = true) }
        onItem(MagicUtilityComponents.superheat) { slot -> superheat(slot) }
        onItem(MagicUtilityComponents.enchant_1) { slot -> enchant(slot, level = 1) }
        onItem(MagicUtilityComponents.enchant_2) { slot -> enchant(slot, level = 2) }
        onItem(MagicUtilityComponents.enchant_3) { slot -> enchantHigh(slot, level = 3) }
        onItem(MagicUtilityComponents.enchant_4) { slot -> enchantHigh(slot, level = 4) }
        onItem(MagicUtilityComponents.enchant_5) { slot -> enchantHigh(slot, level = 5) }
        onItem(MagicUtilityComponents.enchant_6) { slot -> enchantHigh(slot, level = 6) }
        onItem(MagicUtilityComponents.enchant_7) { slot -> enchantHigh(slot, level = 7) }
        onIfOverlayButton(MagicUtilityComponents.bones_bananas) { launch(player) { bonesToFruit(peaches = false) } }
        onIfOverlayButton(MagicUtilityComponents.bones_peaches) { launch(player) { bonesToFruit(peaches = true) } } // Authored
        onEvent<OpObjTEvent> {
            if (component.isType(MagicUtilityComponents.telegrab)) {
                val target = obj
                launch(player) { telegrab(target) }
            }
        }
        // Authored: spell-on-npc for Telekinetic Grab (Ap, so the caster stays where they stand).
        val telegrabKey = MagicUtilityComponents.telegrab.packed
        if (!eventBus.isClaimed(NpcTDefaultEvents.Ap::class.java, telegrabKey)) {
            onApNpcT(MagicUtilityComponents.telegrab) { telegrabNpc(it.npc) }
        }
        bindOtherTeleports()
    }

    /**
     * Every other teleport spell in all four books (unbound-ifbuttons audit: the Ancient, Lunar and
     * Arceuus teleports and the rest of the standard ones did nothing). The spell objs carry their
     * destination in param `spell_telecoord` (api/spells SpellObjEditor, Wiki tiles). Runs after the
     * explicit binds above, and skips any button another script already handles. Group teleports
     * teleport only the caster. The quest unlocks listed in [TeleportQuestGate] are checked in
     * [castTeleport] (Kourend Castle Teleport, bound here from its cache tile, needs Client of
     * Kourend); other quest unlocks are left to the client's spellbook (the cache
     * spell_questreq_struct params are unnamed).
     */
    private fun ScriptContext.bindOtherTeleports() {
        var bound = 0
        for (type in objTypes.values) {
            val dest = type.paramOrNull(params.spell_telecoord) ?: continue
            // Placeholder destinations (0,0) aren't real tiles (skilling review).
            if (dest.x == 0 && dest.z == 0) continue
            val spell = spells.getObjSpell(type) ?: continue
            val button = spell.component
            if (eventBus.keyed[IfOverlayButton::class.java, button.packed] != null) continue
            onIfOverlayButton(button) {
                if (op != IfButtonOp.Op1) {
                    player.refuseAltDestination(button)
                    return@onIfOverlayButton
                }
                launch(player) { castTeleport(type, dest, spell.spellbook) }
            }
            bound++
        }
        logger.info { "MagicUtility: bound $bound more teleport spells." }
    }

    /**
     * Line of sight to a ground item, as OSRS judges telegrab: the item's own tile may hold a loc
     * that blocks projectiles (Dromund's display table, the Wine of Zamorak's altar), so a clear
     * line to its nearer neighbour tile counts too.
     */
    private fun ProtectedAccess.canSeeObj(at: CoordGrid): Boolean {
        if (lineOfSight(player.coords, at)) return true
        val near = player.coords.chebyshevDistance(at)
        return listOf(at.translate(1, 0), at.translate(-1, 0), at.translate(0, 1), at.translate(0, -1))
            .filter { it.chebyshevDistance(player.coords) < near || it == player.coords }
            .any { it == player.coords || lineOfSight(player.coords, it) }
    }

    private suspend fun ProtectedAccess.telegrab(obj: Obj) {
        if (vetoed(obj)) return
        if (player.coords.chebyshevDistance(obj.coords) > TELEGRAB_RANGE ||
            player.level != obj.coords.level ||
            !canSeeObj(obj.coords)
        ) {
            // Tagged so input.log shows why (Ryan's Varrock mark of grace: OpObjT logged OK, nothing
            // happened; the mark sat on a roof-slate tile no line of sight reaches).
            GameplayLog.refused(player) { "telegrab out of reach/sight: from=${player.coords} obj=${obj.coords}" }
            mes("I can't reach that!")
            return
        }
        val fits = player.invAdd(inv, obj.type, obj.count, autoCommit = false).success
        if (!fits) {
            mes("You don't have enough inventory space to hold that item.")
            return
        }
        val spell = cast(MagicUtilitySpells.telegrab) ?: return
        faceSquare(obj.coords)
        anim(MagicUtilitySeqs.telegrab)
        spotanim(MagicUtilitySpots.telegrab_casting, height = 92)
        soundSynth(MagicUtilitySynths.telegrab)
        val proj =
            worldRepo.projAnim(
                player,
                obj.coords,
                MagicUtilitySpots.telegrab_travel,
                projanims.magic_spell,
            )
        magicXp(spell)
        delay(maxOf(1, proj.durations.serverDelay))
        spotanimMap(worldRepo, MagicUtilitySpots.telegrab_impact, obj.coords)
        if (!objRepo.del(obj)) {
            mes("Too late - it's gone!")
            return
        }
        val take = player.invAdd(inv, obj.type, obj.count, autoCommit = false)
        if (take.success) {
            take.commitAll()
            afterTaken(obj)
            // Falador Medium: "Telegrab some Wine of Zamorak at the Chaos Temple by the
            // Wilderness." (authored bounds: the Asgarnian temple, 2925-2940 x 3510-3522).
            val c = obj.coords
            if (obj.type == MagicUtilityObjs.wine_of_zamorak.id && c.x in 2925..2940 && c.z in 3510..3522) {
                diaries.complete(player, DiaryTask.FaladorTelegrabWine)
                // Wiki "Wine of Zamorak" (oldid 15409878), Obtaining, Telekinetic Grab: "The player will be dealt
                // damage", by the page's one damage table, as by hand (wineDamage).
                player.queueHit(delay = 1, type = HitType.Typeless, damage = wineDamage(player.baseHitpointsLvl))
                // Wiki "Wine of Zamorak": "On the ground floor the monks will become aggressive to the caster."
                if (c.level == 0) monksTurnOn(player)
            }
        } else {
            objRepo.add(objTypes[obj], obj.coords, OBJ_DURATION, player, obj.count)
        }
    }

    /**
     * Wine of Zamorak taken by hand in the Asgarnian Chaos Temple (the diary's bounds, any floor). Wiki "Wine of
     * Zamorak" (oldid 15409878, 20 Nov 2026), Obtaining: "you may physically take it while all of the monks are
     * dead; however the damage and stat-draining effects will still occur".
     * Reading (the table has no label): the hand take's damage is the page's one damage table, since the damage
     * "will still occur" as with Telekinetic Grab. Not built: the stat drain (no amount, only "slightly"), the
     * rule that all monks must be dead (the page doesn't say what happens otherwise), and the Wilderness Chaos
     * Temple (no bounds of ours). Telekinetic Grab deals the same damage (telegrab, by [wineDamage]). The hand take
     * itself is ObjTakePlugin's; Telekinetic Grab doesn't publish [ObjTakenEvent], so neither hits twice.
     */
    private fun wineTakenByHand(player: Player, obj: Int, at: CoordGrid) {
        if (obj != MagicUtilityObjs.wine_of_zamorak.id || at.x !in 2925..2940 || at.z !in 3510..3522) return
        player.queueHit(delay = 1, type = HitType.Typeless, damage = wineDamage(player.baseHitpointsLvl))
    }

    /** The living Monks of Zamorak on the Asgarnian Chaos Temple's ground floor (the diary's bounds) attack [player]. */
    private fun monksTurnOn(player: Player) {
        val monks = setOf(MagicUtilityNpcs.chaosmonk1.id, MagicUtilityNpcs.chaosmonk2.id, MagicUtilityNpcs.chaosmonk3.id)
        for (npc in npcList) {
            if (npc.type.id !in monks || !npc.isValidTarget()) continue
            val at = npc.coords
            if (at.level != 0 || at.x !in 2925..2940 || at.z !in 3510..3522) continue
            npc.opPlayer2(player, aiInteractions)
        }
    }

    // Authored: Telekinetic Grab on an npc a module owns (TelegrabHooks.npc).
    private suspend fun ProtectedAccess.telegrabNpc(npc: Npc) {
        val owner = TelegrabHooks.npcOwner(npc)
        if (owner == null) {
            mes("Nothing interesting happens.")
            return
        }
        if (owner.refuse(this, npc)) return
        val spell = cast(MagicUtilitySpells.telegrab) ?: return
        faceSquare(npc.coords)
        anim(MagicUtilitySeqs.telegrab)
        spotanim(MagicUtilitySpots.telegrab_casting, height = 92)
        soundSynth(MagicUtilitySynths.telegrab)
        val proj =
            worldRepo.projAnim(
                player,
                npc.coords,
                MagicUtilitySpots.telegrab_travel,
                projanims.magic_spell,
            )
        magicXp(spell)
        delay(maxOf(1, proj.durations.serverDelay))
        spotanimMap(worldRepo, MagicUtilitySpots.telegrab_impact, npc.coords)
        owner.grabbed(this, npc)
    }

    private fun ScriptContext.teleport(button: ComponentType, spellObj: ObjType, dest: CoordGrid) {
        onIfOverlayButton(button) {
            if (op != IfButtonOp.Op1) {
                player.refuseAltDestination(button)
                return@onIfOverlayButton
            }
            launch(player) { castTeleport(spellObj, dest) }
        }
    }

    /**
     * Ryan (batch 66): the spells' alternate destination ops (Varrock -> Grand Exchange, Camelot ->
     * Seers' Village, Watchtower -> Yanille, ...) cast the normal teleport. In OSRS each needs an
     * achievement diary (then Toby's toggle); diaries aren't built, so they stay locked.
     */
    private fun Player.refuseAltDestination(button: ComponentType) {
        val diary =
            when {
                button.isType(MagicUtilityComponents.varrock_teleport) -> "the medium Varrock Diary"
                button.isType(MagicUtilityComponents.camelot_teleport) -> "the hard Kandarin Diary"
                button.isType(MagicUtilityComponents.watchtower_teleport) -> "the hard Ardougne Diary"
                else -> "an Achievement Diary"
            }
        mes("You need to complete $diary to use this teleport destination.")
    }

    /** Spell used on an inventory item (selected spell button -> target inventory slot). */
    private fun ScriptContext.onItem(button: ComponentType, action: suspend ProtectedAccess.(Int) -> Unit) {
        onIfOverlayButtonT(button, components.inv_items) {
            val slot = targetSlot
            launch(player) { this.action(slot) }
        }
    }

    private fun launch(player: Player, block: suspend ProtectedAccess.() -> Unit) {
        val started = protectedAccess.launch(player, block = block)
        if (!started) {
            player.mes("Please finish what you're doing first.")
        }
    }

    /** Validates level/spellbook and removes runes; `null` when the cast can't go ahead. */
    private fun ProtectedAccess.cast(spellObj: ObjType): MagicSpell? {
        val spell = spells.getObjSpell(spellObj) ?: return null
        val result = runes.attemptCast(player, spell)
        return if (result is CastResult.Failure) null else spell
    }

    /**
     * OSRS: casting an item spell (alchemy, superheat, enchant) flips the side panel to the
     * inventory to pick the item; once it's cast the panel goes back to the spellbook (Ryan
     * 2026-11-29). Client script `toplevel_sidebutton_switch`.
     */
    private fun ProtectedAccess.backToSpellbook() {
        ClientScripts.toplevelSidebuttonSwitch(player, Constants.toplevel_magic)
    }

    private fun ProtectedAccess.magicXp(spell: MagicSpell) {
        statAdvance(stats.magic, spell.castXp * xpMods.get(player, stats.magic))
    }

    private suspend fun ProtectedAccess.castTeleport(
        spellObj: ObjType,
        dest: CoordGrid,
        book: Spellbook? = Spellbook.Standard,
    ) {
        if (org.rsmod.api.player.area.AreaBlocks.teleportBlocked(player)) return
        // Wiki "Wilderness": no teleport spell above level 20; refused before the runes are taken.
        if (WildernessLevel.of(player.coords) > WildernessLevel.TELEPORT_MAX) {
            mes(WildernessLevel.refusal(WildernessLevel.TELEPORT_MAX))
            return
        }
        // Quest-unlocked teleports (Trollheim, Ardougne, Watchtower, Ape Atoll, Kourend Castle, Civitas,
        // Arceuus West Ardougne): refused, no runes taken.
        if (teleportQuestLocked(spellObj)) return
        val spell = cast(spellObj) ?: return
        when (book) {
            Spellbook.Ancients -> {
                anim(MagicUtilitySeqs.teleport_ancient)
                spotanim(MagicUtilitySpots.teleport_ancient)
            }
            Spellbook.Lunars -> {
                anim(MagicUtilitySeqs.teleport_lunar)
                spotanim(MagicUtilitySpots.teleport_lunar)
            }
            Spellbook.Arceuus -> {
                anim(MagicUtilitySeqs.teleport_arceuus)
                spotanim(MagicUtilitySpots.teleport_arceuus)
            }
            else -> {
                anim(MagicUtilitySeqs.teleport)
                spotanim(MagicUtilitySpots.teleport, height = 92)
            }
        }
        soundSynth(MagicUtilitySynths.teleport)
        delay(if (book == Spellbook.Ancients) 4 else 3)
        telejump(dest)
        // Ryan (batch 66): without this the cast seq's last frame (the player sunk into the
        // ground) kept him invisible after Varrock Teleport. The home teleport resets too.
        resetAnim()
        spotanim(null)
        magicXp(spell)
        // Varrock Medium: "Cast the teleport to Varrock spell."
        if (spellObj.id == MagicUtilitySpells.varrock_teleport.id) diaries.complete(player, DiaryTask.VarrockTeleportSpell)
        // Falador Medium: "Teleport to Falador."
        if (spellObj.id == MagicUtilitySpells.falador_teleport.id) diaries.complete(player, DiaryTask.FaladorTeleport)
        // Ardougne Medium: "Cast the Ardougne Teleport spell."
        if (spellObj.id == MagicUtilitySpells.ardougne_teleport.id) diaries.complete(player, DiaryTask.ArdyTeleport)
        // Ardougne Hard: "Teleport to the Watchtower."
        if (spellObj.id == MagicUtilitySpells.watchtower_teleport.id) diaries.complete(player, DiaryTask.ArdyWatchtowerTeleport)
        // Lumbridge & Draynor Medium: "Cast the Teleport to Lumbridge spell."
        if (spellObj.id == MagicUtilitySpells.lumbridge_teleport.id) diaries.complete(player, DiaryTask.LumbTeleport)
        // Varrock Hard: "Teleport to Paddewwa."
        if (spellObj.id == MagicUtilitySpells.paddewwa_teleport.id) diaries.complete(player, DiaryTask.VarrockPaddewwa)
        // Kandarin Medium: "Teleport to Camelot." (the spell, Quest Helper's tpCam step)
        if (spellObj.id == MagicUtilitySpells.camelot_teleport.id) diaries.complete(player, DiaryTask.KandarinCamelotTeleport)
        // Fremennik Hard: "Teleport to Trollheim." / "Teleport to Waterbirth Island." (the spells;
        // Quest Helper's tpTroll / tpWaterbirth steps; the group Waterbirth spell lands there too)
        if (spellObj.id == MagicUtilitySpells.trollheim_teleport.id) diaries.complete(player, DiaryTask.FremennikTrollheimTeleport)
        // Kandarin Elite: "Teleport to Catherby." (the Lunar spell; Wiki: Tele Group Catherby too)
        if (spellObj.id == MagicUtilitySpells.catherby_teleport.id || spellObj.id == MagicUtilitySpells.catherby_group.id) {
            diaries.complete(player, DiaryTask.KandarinCatherbyTeleport)
        }
        // Western Hard: "Teleport to Ape Atoll." (the spell, Quest Helper's tpApe step)
        if (spellObj.id == MagicUtilitySpells.ape_atoll_teleport.id) diaries.complete(player, DiaryTask.WesternApeTeleport)
        // Wilderness Elite: "Teleport to Ghorrock." (the Ancient Magicks spell)
        if (spellObj.id == MagicUtilitySpells.ghorrock_teleport.id) diaries.complete(player, DiaryTask.WildernessGhorrock)
        if (spellObj.id == MagicUtilitySpells.waterbirth_teleport.id || spellObj.id == MagicUtilitySpells.waterbirth_group.id) {
            diaries.complete(player, DiaryTask.FremennikWaterbirthTeleport)
        }
    }

    private suspend fun ProtectedAccess.alchemy(slot: Int, high: Boolean) {
        val target = inv[slot] ?: return
        // Authored: minigames may price (or refuse) their own items first, see AlchemyHooks.
        val answer = alchemyAnswer(objTypes[target], high)
        if (answer is AlchemyHooks.Answer.Refuse) { // Authored
            mes(answer.message) // Authored
            return // Authored
        } // Authored
        val pay = answer as? AlchemyHooks.Answer.Pay // Authored
        if (target.id == MagicUtilityObjs.coins.id) {
            mes("Coins are already made of gold.")
            return
        }
        val type = objTypes.uncert(objTypes[target])
        val coins = pay?.count ?: if (high) type.cost * 3 / 5 else type.cost * 2 / 5 // Authored (pay)
        val spellObj = if (high) MagicUtilitySpells.high_alchemy else MagicUtilitySpells.low_alchemy
        // Ryan's "Bulk item spells" (::features, default on): the whole stack, one confirm. // authored
        val bulk = pay == null && player.isFeatureOn(Feature.BulkItemSpells)
        val wanted = if (bulk) bulkAlchCount(objTypes[target], coins) else 1
        if (wanted > 1 && !confirmBulkAlch(type, wanted, coins)) return
        val spell = (if (pay?.free == true) freeCast(spellObj) else cast(spellObj)) ?: return // Authored
        val casts = 1 + extraCasts(spell, wanted - 1)
        backToSpellbook()
        if (high) {
            anim(MagicUtilitySeqs.high_alchemy)
            spotanim(MagicUtilitySpots.high_alchemy, height = 92)
            soundSynth(MagicUtilitySynths.high_alchemy)
        } else {
            anim(MagicUtilitySeqs.low_alchemy)
            spotanim(MagicUtilitySpots.low_alchemy, height = 92)
            soundSynth(MagicUtilitySynths.low_alchemy)
        }
        if (casts == 1) invDel(inv, objTypes[target], 1, slot = slot) else invDel(inv, objTypes[target], casts)
        if (coins > 0) {
            invAdd(inv, pay?.coins ?: MagicUtilityObjs.coins, coins * casts) // Authored (pay)
        }
        repeat(casts) { magicXp(spell) }
        // Wilderness Easy: "Cast Low Alchemy at the Fountain of Rune." (Quest Helper's zone
        // 3366-3380 x 3890-3902 around the fountain).
        val at = player.coords
        if (!high && at.level == 0 && at.x in FOUNTAIN_X && at.z in FOUNTAIN_Z) {
            diaries.complete(player, DiaryTask.WildernessLowAlch)
        }
        // Authored: a hooked item (the Alchemists' Playground) gives Low the High cooldown (Wiki).
        delay(if (high || pay != null) 5 else 3)
    }

    /** Up to [more] further casts of [spell] after the first, while the runes last; returns how many. */
    private fun ProtectedAccess.extraCasts(spell: MagicSpell, more: Int): Int {
        var done = 0
        // Silent check: running out part-way just ends the bulk cast (InfiniteRunes respected).
        while (done < more && (player.isFeatureOn(Feature.InfiniteRunes) || runes.validateSpell(player, spell).none { it.isInvalid })) {
            if (runes.delReqs(player, spell) is CastResult.Failure) break
            done++
        }
        return done
    }

    /** The stack (or every copy) of [obj], capped so the coins still fit one stack. */
    private fun ProtectedAccess.bulkAlchCount(obj: ObjType, coinsEach: Int): Int {
        val count = invTotal(inv, obj)
        if (coinsEach <= 0) return count
        val room = (Int.MAX_VALUE.toLong() - invTotal(inv, MagicUtilityObjs.coins)) / coinsEach
        return count.toLong().coerceAtMost(room).toInt().coerceAtLeast(1)
    }

    /**
     * The client's alchemy warning (Settings: `alchemy_warning_forinventory_disabled` off and the
     * item worth at least `alch_warning_value`): one Yes/No for the whole bulk cast, with the count
     * and total. // authored
     */
    private suspend fun ProtectedAccess.confirmBulkAlch(type: UnpackedObjType, count: Int, coinsEach: Int): Boolean {
        if (vars[MagicUtilityVarbits.alch_warning_off] != 0) return true
        // An unset threshold is the client's default (30,000 coins).
        val threshold = vars[MagicUtilityVarps.alch_warning_value].takeIf { it > 0 } ?: DEFAULT_ALCH_WARNING
        if (type.cost < threshold) return true
        var yes = false
        val total = coinsEach.toLong() * count
        startDialogue {
            mesbox("Cast the spell on all $count ${type.name}? You'll get ${"%,d".format(total)} coins.")
            yes = choice2("Yes.", true, "No.", false)
        }
        return yes
    }

    // Authored: a cast that uses no runes (AlchemyHooks free conversions); still level-checked.
    private fun ProtectedAccess.freeCast(spellObj: ObjType): MagicSpell? {
        val spell = spells.getObjSpell(spellObj) ?: return null
        if (player.magicLvl < spell.levelReq) {
            mes("Your Magic level is not high enough for this spell.")
            return null
        }
        return spell
    }

    private suspend fun ProtectedAccess.superheat(slot: Int) {
        val target = inv[slot] ?: return
        val bar = Bar.forOre(target.id, invTotal(inv, MagicUtilityObjs.coal))
        if (bar == null) {
            mes("You need to cast superheat item on ore.")
            return
        }
        if (player.smithingLvl < bar.level) {
            mes("You need a Smithing level of ${bar.level} to smelt that.")
            return
        }
        val missing = bar.ores().firstOrNull { (ore, count) -> invTotal(inv, ore) < count }
        if (missing != null) {
            mes("You haven't got enough ore to make that bar.")
            return
        }
        // Ryan's "Bulk item spells": every full ore set at once (as many as the runes allow). // authored
        val sets =
            if (player.isFeatureOn(Feature.BulkItemSpells)) bar.ores().minOf { (ore, count) -> invTotal(inv, ore) / count } else 1
        val spell = cast(MagicUtilitySpells.superheat) ?: return
        val casts = 1 + extraCasts(spell, sets - 1)
        backToSpellbook()
        anim(MagicUtilitySeqs.superheat)
        spotanim(MagicUtilitySpots.superheat, height = 92)
        soundSynth(MagicUtilitySynths.superheat)
        for ((ore, count) in bar.ores()) {
            invDel(inv, ore, count * casts)
        }
        invAdd(inv, bar.bar(), casts)
        repeat(casts) {
            statAdvance(stats.smithing, bar.smithingXp * xpMods.get(player, stats.smithing))
            magicXp(spell)
        }
        delay(3)
    }

    // Authored: one body for both spells, plus BonesHooks (minigame bones worth 1-4 fruit each).
    private suspend fun ProtectedAccess.bonesToFruit(peaches: Boolean) {
        if (peaches && vars[MagicUtilityVarbits.bones_to_peaches] == 0) {
            // Authored (not Wiki): the spell is bought from the Mage Training Arena's Rewards Guardian.
            mes("You need to unlock this spell at the Mage Training Arena.")
            return
        }
        // Each kind of bones held and the fruit one of them becomes.
        val held = LinkedHashMap<ObjType, Int>()
        var fruit = 0
        for (obj in inv.objs) {
            if (obj == null) continue
            val type = objTypes[obj]
            val each = if (type.id == MagicUtilityObjs.bones.id) 1 else BonesHooks.fruitFor(type) ?: continue
            held[type] = (held[type] ?: 0) + obj.count
            fruit += each * obj.count
        }
        if (held.isEmpty()) {
            mes("You aren't holding any bones!")
            return
        }
        val spell = cast(if (peaches) MagicUtilitySpells.bones_peaches else MagicUtilitySpells.bones_bananas) ?: return
        // Lumbridge & Draynor Hard: "Cast Bones to Peaches in Al Kharid palace." (QH LumbridgeHard
        // palace zone 3282-3303 x 3159-3166).
        val here = player.coords
        if (peaches && here.level == 0 && here.x in 3282..3303 && here.z in 3159..3166) {
            diaries.complete(player, DiaryTask.LumbBonesToPeaches)
        }
        anim(MagicUtilitySeqs.bones_bananas)
        spotanim(MagicUtilitySpots.bones_bananas, height = 92)
        for ((type, count) in held) {
            invDel(inv, type, count)
        }
        // Fruit doesn't stack: what doesn't fit in the freed (and empty) slots is lost (the Wiki's
        // Creature Graveyard strategies, e.g. 13 bones always make a full inventory).
        val made = fruit.coerceAtMost(inv.freeSpace())
        invAdd(inv, if (peaches) MagicUtilityObjs.peach else MagicUtilityObjs.banana, made)
        magicXp(spell)
        castDone(made, peaches)
        delay(2)
    }

    private suspend fun ProtectedAccess.enchant(slot: Int, level: Int) {
        val target = inv[slot] ?: return
        // Authored: minigames may convert (or refuse) their own items first, see EnchantHooks.
        val answer = enchantAnswer(objTypes[target], level) // Authored
        if (answer is EnchantHooks.Answer.Refuse) { // Authored
            mes(answer.message) // Authored
            return // Authored
        } // Authored
        val hooked = answer as? EnchantHooks.Answer.Convert // Authored
        val table = if (level == 1) SAPPHIRE else EMERALD
        val into = hooked?.into ?: table().firstOrNull { (from, _) -> from.id == target.id }?.second
        if (into == null) {
            val gem = if (level == 1) "sapphire" else "emerald"
            mes("This spell can only be cast on $gem amulets, necklaces, rings and bracelets.")
            return
        }
        val spell = cast(if (level == 1) MagicUtilitySpells.enchant_1 else MagicUtilitySpells.enchant_2) ?: return
        backToSpellbook()
        if (level == 1) {
            anim(MagicUtilitySeqs.enchant_1)
            spotanim(MagicUtilitySpots.enchant_1, height = 92)
        } else {
            anim(MagicUtilitySeqs.enchant_2)
            spotanim(MagicUtilitySpots.enchant_2, height = 92)
        }
        invDel(inv, objTypes[target], 1, slot = slot)
        invAdd(inv, into, 1, slot = slot)
        magicXp(spell)
        hooked?.onCast?.invoke(this) // Authored
        delay(2)
    }

    /**
     * Lumbridge & Draynor Hard: "Craft, string and enchant an Amulet of Power in Lumbridge." The
     * last of three parts (Crafting marks the furnace and the string); Quest Helper's Lumbridge zone.
     */
    private fun ProtectedAccess.amuletOfPowerDiary(into: ObjType) {
        if (into.id != MagicUtilityObjs.amulet_of_power.id) return
        val c = player.coords
        if (c.level != 0 || c.x !in LUMBRIDGE_X || c.z !in LUMBRIDGE_Z) return
        if (diaries.progressOf(player, DiaryTask.LumbAmuletOfPower) and 0b11 != 0b11) return
        diaries.progressPart(player, DiaryTask.LumbAmuletOfPower, 2, parts = 3)
    }

    /** Enchant 3-7: ruby, diamond, dragonstone, onyx, zenyte jewellery (Wiki products). */
    private suspend fun ProtectedAccess.enchantHigh(slot: Int, level: Int) {
        val target = inv[slot] ?: return
        // Authored: minigames may convert (or refuse) their own items first, see EnchantHooks.
        val answer = enchantAnswer(objTypes[target], level) // Authored
        if (answer is EnchantHooks.Answer.Refuse) { // Authored
            mes(answer.message) // Authored
            return // Authored
        } // Authored
        val hooked = answer as? EnchantHooks.Answer.Convert // Authored
        val into =
            hooked?.into
                ?: MagicUtilityObjs.enchant_pairs.getValue(level).firstOrNull { (from, _) -> from.id == target.id }?.second
        if (into == null) {
            val gem = listOf("ruby", "diamond", "dragonstone", "onyx", "zenyte")[level - 3]
            mes("This spell can only be cast on $gem amulets, necklaces, rings and bracelets.")
            return
        }
        val spellObj =
            when (level) {
                3 -> MagicUtilitySpells.enchant_3
                4 -> MagicUtilitySpells.enchant_4
                5 -> MagicUtilitySpells.enchant_5
                6 -> MagicUtilitySpells.enchant_6
                else -> MagicUtilitySpells.enchant_7
            }
        val spell = cast(spellObj) ?: return
        backToSpellbook()
        when (level) {
            3 -> {
                anim(MagicUtilitySeqs.enchant_3)
                spotanim(MagicUtilitySpots.enchant_3, height = 92)
            }
            4 -> {
                anim(MagicUtilitySeqs.enchant_4)
                spotanim(MagicUtilitySpots.enchant_4, height = 92)
            }
            5 -> {
                anim(MagicUtilitySeqs.enchant_5)
                spotanim(MagicUtilitySpots.enchant_5, height = 92)
            }
            // Lvl-7 has no own visuals in the cache symbols; it reuses Lvl-6.
            else -> {
                anim(MagicUtilitySeqs.enchant_6)
                spotanim(MagicUtilitySpots.enchant_6, height = 92)
            }
        }
        invDel(inv, objTypes[target], 1, slot = slot)
        invAdd(inv, into, 1, slot = slot)
        magicXp(spell)
        amuletOfPowerDiary(into)
        hooked?.onCast?.invoke(this) // Authored
        delay(2)
    }

    /** Superheat products (OSRS Wiki smithing level / xp per bar). */
    private enum class Bar(
        val level: Int,
        val smithingXp: Double,
        val bar: () -> ObjType,
        val ores: () -> List<Pair<ObjType, Int>>,
    ) {
        Bronze(1, 6.25, { MagicUtilityObjs.bronze_bar }, { listOf(MagicUtilityObjs.copper_ore to 1, MagicUtilityObjs.tin_ore to 1) }),
        Iron(15, 12.5, { MagicUtilityObjs.iron_bar }, { listOf(MagicUtilityObjs.iron_ore to 1) }),
        Silver(20, 13.7, { MagicUtilityObjs.silver_bar }, { listOf(MagicUtilityObjs.silver_ore to 1) }),
        Steel(30, 17.5, { MagicUtilityObjs.steel_bar }, { listOf(MagicUtilityObjs.iron_ore to 1, MagicUtilityObjs.coal to 2) }),
        Gold(40, 22.5, { MagicUtilityObjs.gold_bar }, { listOf(MagicUtilityObjs.gold_ore to 1) }),
        Mithril(50, 30.0, { MagicUtilityObjs.mithril_bar }, { listOf(MagicUtilityObjs.mithril_ore to 1, MagicUtilityObjs.coal to 4) }),
        Adamantite(70, 37.5, { MagicUtilityObjs.adamantite_bar }, { listOf(MagicUtilityObjs.adamantite_ore to 1, MagicUtilityObjs.coal to 6) }),
        Runite(85, 50.0, { MagicUtilityObjs.runite_bar }, { listOf(MagicUtilityObjs.runite_ore to 1, MagicUtilityObjs.coal to 8) });

        companion object {
            /** OSRS: iron ore with at least 2 coal in the inventory becomes steel. */
            fun forOre(ore: Int, coal: Int): Bar? =
                when (ore) {
                    MagicUtilityObjs.copper_ore.id, MagicUtilityObjs.tin_ore.id -> Bronze
                    MagicUtilityObjs.iron_ore.id -> if (coal >= 2) Steel else Iron
                    MagicUtilityObjs.silver_ore.id -> Silver
                    MagicUtilityObjs.gold_ore.id -> Gold
                    MagicUtilityObjs.mithril_ore.id -> Mithril
                    MagicUtilityObjs.adamantite_ore.id -> Adamantite
                    MagicUtilityObjs.runite_ore.id -> Runite
                    else -> null
                }
        }
    }

    private companion object {
        /** Quest Helper LumbridgeHard "lumby" zone (the castle grounds and the furnace). */
        val LUMBRIDGE_X = 3216..3234
        val LUMBRIDGE_Z = 3247..3261
        /** Quest Helper WildernessEasy's Fountain of Rune zone. */
        val FOUNTAIN_X = 3366..3380
        val FOUNTAIN_Z = 3890..3902
        const val TELEGRAB_RANGE = 10
        const val OBJ_DURATION = 200

        val SAPPHIRE: () -> List<Pair<ObjType, ObjType>> = {
            listOf(
                MagicUtilityObjs.sapphire_ring to MagicUtilityObjs.ring_of_recoil,
                MagicUtilityObjs.sapphire_necklace to MagicUtilityObjs.games_necklace_8,
                MagicUtilityObjs.sapphire_amulet to MagicUtilityObjs.amulet_of_magic,
                MagicUtilityObjs.sapphire_bracelet to MagicUtilityObjs.bracelet_of_clay,
            )
        }
        val EMERALD: () -> List<Pair<ObjType, ObjType>> = {
            listOf(
                MagicUtilityObjs.emerald_ring to MagicUtilityObjs.ring_of_dueling_8,
                MagicUtilityObjs.emerald_necklace to MagicUtilityObjs.binding_necklace,
                MagicUtilityObjs.emerald_amulet to MagicUtilityObjs.amulet_of_defence,
                MagicUtilityObjs.emerald_bracelet to MagicUtilityObjs.castle_wars_bracelet_3,
            )
        }
    }
}

/** The client's default alchemy warning value (Settings). */
private const val DEFAULT_ALCH_WARNING = 30_000

/**
 * Wiki "Wine of Zamorak" (oldid 15409878), Obtaining: the page's one damage table (no label; it follows both
 * Telekinetic Grab and the hand take): Hitpoints level 1-19 = 1, 20-39 = 2, 40-59 = 3, 60-79 = 4, 80-99 = 5.
 */
internal fun wineDamage(hitpointsLevel: Int): Int = (hitpointsLevel / 20 + 1).coerceIn(1, 5)
