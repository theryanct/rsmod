package org.rsmod.content.bosses

import org.junit.jupiter.api.Test
import org.rsmod.api.config.refs.categories
import org.rsmod.api.config.refs.params
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.bosses.spec.BossSpec
import org.rsmod.content.bosses.spec.BossSpecException
import org.rsmod.content.bosses.spec.BossSpecLoader
import org.rsmod.content.bosses.spec.SoloScale
import org.rsmod.content.bosses.spec.SpecForm
import org.rsmod.content.bosses.spec.SpecHitByItem
import org.rsmod.content.bosses.spec.SpecPrayerSwitch
import org.rsmod.content.bosses.toolkit.BossAttackOrders
import org.rsmod.content.bosses.toolkit.BossAttackRules
import org.rsmod.content.bosses.toolkit.BossForms
import org.rsmod.content.bosses.toolkit.BossMeleeTypes
import org.rsmod.content.bosses.toolkit.PartialPrayerHitModifier
import org.rsmod.content.bosses.toolkit.SpecialStandardHitModifier
import org.rsmod.content.bosses.toolkit.SpecialThroughPrayerHitModifier
import org.rsmod.content.bosses.toolkit.SpellElement
import org.rsmod.game.entity.npc.NpcMode
import org.rsmod.game.hit.HitType
import org.rsmod.game.type.category.isType
import org.rsmod.map.CoordGrid
import org.rsmod.plugin.scripts.PluginScript
import org.rsmod.plugin.scripts.ScriptContext

/**
 * Static checks on every boss spec: it matches schema.toml (unknown keys/enums fail), every cache
 * name it uses resolves (npcs, seqs, spotanims, objs), boss indexes are unique, and a typo is rejected. Wiki drift is
 * checked by tools/bosses/wiki_boss_spec.py --check --offline in batch-boot.
 */
class BossSpecLoadTest {
    /** `undying` and `[top_damage_reward]` (BossUndying, BossTopDamage): his keys, no other boss's (GemstoneCrabTest). */
    @Test
    fun `only the gemstone crab uses undying and top_damage_reward`() {
        val users = BossSpecLoader.loadAll().filter { it.npc.undying || it.topDamageReward != null }.map { it.key }.toSet()
        check(users == setOf("gemstone_crab")) { "bosses using undying or top_damage_reward: $users" }
    }

    /** `[arena] refuse` `part_of` (BossArenaPartOfTest): Galvek's key, no other boss's, listed or a quest's. */
    @Test
    fun `only galvek sets refuse part_of`() {
        val users = (BossSpecLoader.loadAll() + BossSpecLoader.loadQuestBosses()).filter { "part_of" in it.arena.refuse }.map { it.key }
        check(users == listOf("galvek")) { "specs with refuse.part_of: $users" }
    }

    /**
     * Only the spec_attacks hook (BossSpecAttacks.registerAttacks) reads an attack's `special`, `cooldown_attacks`,
     * `distance`, `when_prayer`, `unless_prayer` and `melee_reach`, and runs a special's chained hits: a listed boss
     * without it swings his npc's plain melee and none of them ever comes (the Blue Moon's chain, never run until the
     * hook was added). A quest's boss runs his attacks through QuestBossFight, which needs no hook.
     */
    @Test
    fun `a listed boss using a key only spec_attacks reads has the spec_attacks hook`() {
        fun uses(spec: BossSpec): List<String> {
            val keys = ArrayList<String>()
            for (a in spec.attacks) {
                if (a.special != null) keys += "${a.name}.special"
                if (a.cooldownAttacks != 0) keys += "${a.name}.cooldown_attacks"
                if (a.distance != null) keys += "${a.name}.distance"
                if (a.whenPrayer != null) keys += "${a.name}.when_prayer"
                if (a.unlessPrayer != null) keys += "${a.name}.unless_prayer"
                if (a.meleeReach != null) keys += "${a.name}.melee_reach"
            }
            for (s in spec.specials) if (s.effects.any { it.params["chain"] == true }) keys += "${s.name}.chain"
            return keys
        }
        val missing = BossSpecLoader.loadAll().filter { "spec_attacks" !in it.hooks }.associate { it.key to uses(it) }.filterValues { it.isNotEmpty() }
        check(missing.isEmpty()) { "keys only hooks = [\"spec_attacks\", ...] reads, without it: $missing" }
    }

    @Test
    fun GameTestState.`every spec loads and its cache names resolve`() = runGameTest {
        val specs = BossSpecLoader.loadAll() + BossSpecLoader.loadQuestBosses()
        val npcs = cacheTypes.npcs.values.mapNotNull { it.internalName }.toSet()
        val seqs = cacheTypes.seqs.values.mapNotNull { it.internalName }.toSet()
        val spots = cacheTypes.spotanims.values.mapNotNull { it.internalName }.toSet()
        val objs = cacheTypes.objs.values.mapNotNull { it.internalName }.toSet()
        val missing = ArrayList<String>()
        for (spec in specs) {
            for (n in spec.npc.names + spec.forms.map { it.npc }) {
                if (n !in npcs) missing += "${spec.key}: npc $n"
            }
            val anims =
                spec.attacks.mapNotNull { it.anim } +
                    spec.specials.flatMap {
                        listOfNotNull(
                            it.telegraphAnim,
                            it.params["out_anim"] as? String,
                            it.params["in_anim"] as? String,
                            it.params["anim"] as? String,
                        )
                    }
            for (a in anims) if (a !in seqs) missing += "${spec.key}: seq $a"
            val effects = spec.specials.mapNotNull { it.params["tile_spotanim"] as? String }
            for (s in spec.attacks.flatMap { listOfNotNull(it.projectile, it.impactSpotanim, it.missSpotanim) } + effects) {
                if (s !in spots) missing += "${spec.key}: spotanim $s"
            }
            for (o in spec.specials.flatMap { it.unlessWorn }) if (o !in objs) missing += "${spec.key}: obj $o"
            missing += BossAttackRules.problems(spec).map { "${spec.key}: $it" }
        }
        check(missing.isEmpty()) { "unresolved cache names: $missing" }
        // Combat runs off the cache npc type: Normal (exact Wiki) must equal it, or the fight
        // differs from the spec. A mismatch is a source decision for the manager, not an override.
        val mismatched = ArrayList<String>()
        val unused = WIKI_CACHE_DIFFS.keys.toMutableSet()
        for (spec in specs) {
            val type = cacheTypes.npcs.values.first { it.internalName == spec.npc.main }
            val cache =
                mapOf(
                    "hitpoints" to type.hitpoints,
                    "attack" to type.attack,
                    "strength" to type.strength,
                    "defence" to type.defence,
                    "ranged" to type.ranged,
                    "magic" to type.magic,
                )
            for ((k, v) in cache) {
                val wiki = (spec.normal[k] as? Number)?.toInt() ?: continue
                val known = WIKI_CACHE_DIFFS["${spec.key}.$k"]
                if (known == wiki to v) unused -= "${spec.key}.$k"
                else if (known != null || wiki != v) mismatched += "${spec.key}.$k wiki=$wiki cache=$v"
            }
            val knownSize = WIKI_CACHE_DIFFS["${spec.key}.size"]
            if (knownSize == spec.npc.size to type.size) unused -= "${spec.key}.size"
            else if (knownSize != null || spec.npc.size != type.size) mismatched += "${spec.key}.size wiki=${spec.npc.size} cache=${type.size}"
        }
        check(mismatched.isEmpty()) { "spec vs cache npc: $mismatched" }
        check(unused.isEmpty()) { "WIKI_CACHE_DIFFS that no spec has: $unused" }
        val dupes = specs.filter { !it.questBoss }.groupBy { it.index }.filterValues { it.size > 1 }.keys
        check(dupes.isEmpty()) { "duplicate boss index: $dupes" }
    }

    /**
     * #1600: every spec's plain melee type (BossMeleeTypes) is its npc's type in the game (npc_attack_type, the editor's
     * over the enriched cache), and npcs.toml (the repo file) gives none of those npcs another: TzTok-Jad's bite stab
     * (Wiki infobox "Stab"). Bosses whose Kotlin rolls its own type are refused another (byNpc). Sarachnis and the
     * Tormented Demon (no source names a type) keep the game's.
     */
    @Test
    fun GameTestState.`a plain melee style is its npc's melee type in the game, and npcs toml agrees`() = runGameTest {
        var dir: java.io.File? = java.io.File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !java.io.File(dir, BossMeleeTypes.NPCS_TOML_FILE).isFile) dir = dir.parentFile
        val toml = java.io.File(checkNotNull(dir) { "no ${BossMeleeTypes.NPCS_TOML_FILE} above ${System.getProperty("user.dir")}" }, BossMeleeTypes.NPCS_TOML_FILE)
        val specs = BossMeleeTypes.specs()
        val byNpc = BossMeleeTypes.byNpc(specs, BossMeleeTypes.attackTypes(toml.readText()))
        check(byNpc["tzhaar_fightcave_swarm_boss"] == "stab") { "Jad: ${byNpc["tzhaar_fightcave_swarm_boss"]}" }
        val wrong = ArrayList<String>()
        for ((npc, type) in byNpc) {
            val category = npcTypes.values.first { it.internalName == npc }.paramOrNull(params.npc_attack_type)
            val got =
                when {
                    category == null -> "none"
                    category.isType(categories.attacktype_stab) -> "stab"
                    category.isType(categories.attacktype_slash) -> "slash"
                    category.isType(categories.attacktype_crush) -> "crush"
                    else -> "other"
                }
            if (got != type) wrong += "$npc: spec $type, game $got"
        }
        check(wrong.isEmpty()) { "melee types: $wrong" }
        for (key in BossMeleeTypes.HARD_CODED.keys) check(specs.any { it.key == key }) { "$key: no such spec" }
        for (key in BossMeleeTypes.UNSOURCED) check(specs.any { it.key == key }) { "$key: no such spec" }
    }

    /**
     * A plain melee (a melee style, no `melee_reach`, no `special`) runs at its spec `speed` (rsmod-backlog#1585; before,
     * at the npc's attack rate). Every npc it is fought as is compared: its `when` form, else main, variants, spawns_as
     * and `[[forms]]`, each with its own cache `attackrate`. A difference is named in [MELEE_SPEED_DIFFS], else red.
     * Left out: an attack with a `special` ran at its spec speed before #1585 too (NpcAttackChoice.Special), so nothing
     * changed there; one with `melee_reach` is the engine's LongMelee, which runs at the npc's own attack rate and never
     * reads the spec's (Araxxor, the jungle demon: rsmod-backlog#1591).
     */
    @Test
    fun GameTestState.`a plain melee's speed is its npc's attack rate, or a named difference`() = runGameTest {
        val wrong = ArrayList<String>()
        val unused = MELEE_SPEED_DIFFS.keys.toMutableSet()
        for (spec in (BossSpecLoader.loadAll() + BossSpecLoader.loadQuestBosses()).distinctBy { it.key }) {
            val forms = (spec.npc.fought + spec.npc.variants + spec.forms.map { it.npc }).distinct()
            for (a in spec.attacks.filter { it.style.startsWith("melee") && it.meleeReach == null && it.special == null }) {
                for (form in a.whenForm?.let { listOf(it) } ?: forms) {
                    val rate = cacheTypes.npcs.values.first { it.internalName == form }.param(params.attackrate)
                    val key = "${spec.key}.${a.name}@$form"
                    val known = MELEE_SPEED_DIFFS[key]
                    if (known == a.speed to rate) unused -= key
                    else if (known != null || a.speed != rate) wrong += "$key: spec ${a.speed}, cache $rate"
                }
            }
        }
        check(wrong.isEmpty()) { "plain melee speed vs the npc's attack rate: $wrong" }
        check(unused.isEmpty()) { "MELEE_SPEED_DIFFS that no spec has: $unused" }
    }

    /**
     * A melee `max_hit` only tells: the game takes it from the npc's strength and its bonus (NpcMeleeMaxHit, whose
     * sum this is). For the quest bosses; the Wiki check can't compare a max hit without a style beside it.
     */
    @Test
    fun GameTestState.`a quest boss's melee max hit is the one the game uses`() = runGameTest {
        val wrong = ArrayList<String>()
        for (spec in BossSpecLoader.loadQuestBosses()) {
            val type = cacheTypes.npcs.values.first { it.internalName == spec.npc.main }
            val used = ((type.strength + 9) * ((type.paramOrNull(params.melee_strength) ?: 0) + 64) + 320) / 640
            for (attack in spec.attacks.filter { it.style.startsWith("melee") }) {
                val diff = WIKI_MAX_HIT_DIFFS["${spec.key}.${attack.name}"]
                if (diff == attack.maxHit to used) continue
                if (diff != null || attack.maxHit != used) wrong += "${spec.key}.${attack.name}: spec ${attack.maxHit}, game $used"
            }
        }
        check(wrong.isEmpty()) { "melee max_hit: $wrong" }
    }

    /** `[arena] stand_ins` and `notices` (SCHEMA.md) load as tables; anything else in them fails the load. */
    @Test
    fun `arena stand-ins and notices load, and a non-table fails`() {
        val spec = BossSpecLoader.load("vardorvis")
        check(spec.arena.standIns.map { it["into"] } == listOf("dt2_stranglewood_boss_entry_op", "dt2_stranglewood_boat_vis", "vardorvis_scoreboard_vis", "dt2_stranglewood_boss_entry_op")) {
            "${spec.arena.standIns}"
        }
        check(spec.arena.notices.count { it["scoreboard"] == "vardorvis_scoreboard" } == 3) { "${spec.arena.notices}" }
        check(spec.arena.notices.single { it["awakened"] == true }["op"] == "Read (Awakened)") { "${spec.arena.notices}" }
        val base = "key = \"x\"\nindex = 99\ndisplay = \"X\"\nkc_key = \"x\"\nwiki_page = \"X\"\n[npc]\nmain = \"x\"\n[arena]\n"
        for (key in listOf("stand_ins", "notices")) {
            val error = runCatching { BossSpecLoader.parseText("bad_$key", "$base$key = [\"rocks\"]\n") }.exceptionOrNull()
            check(error is BossSpecException && key in error.message!!) { "$key of strings: $error" }
        }
    }

    @Test
    fun `a typo in a spec fails`() {
        val bad =
            """
            key = "x"
            index = 99
            display = "X"
            kc_key = "x"
            wiki_page = "X"
            [arena]
            reset = ["on_deth"]
            [npc]
            main = "x"
            sizee = 3
            """
                .trimIndent()
        val error = runCatching { BossSpecLoader.parseText("typo", bad) }.exceptionOrNull()
        check(error is BossSpecException) { "a typo spec loaded: $error" }
        check("on_deth" in error.message!! && "sizee" in error.message!!) { error.message!! }
    }

    @Test
    fun `a quest boss with something nobody runs fails`() {
        fun problems(body: String, boss: String = QUEST_BOSS): String {
            val spec = BossSpecLoader.parseText("quest", boss + "\n[[specials]]\nname = \"s\"\n" + body)
            return BossAttackRules.problems(spec).joinToString("; ")
        }
        val now = "immediate = true\ntrigger = { passive = true }\n"
        val bolts = "effect = \"hits\"\nparams = { hits = [{ delay = 2 }] }"
        check(problems(now + bolts) == "") { problems(now + bolts) }
        val bad =
            mapOf(
                "trigger = { on_hit_chance = 5 }\neffect = \"heal\"" to "needs the boss engine",
                "trigger = { passive = true }\n" + bolts to "needs the boss engine",
                "trigger = { on_attack_percent = 100, hp_between = [0, 50] }\neffect = \"unequip\"" to "hp_between",
                "trigger = { on_attack_percent = 100 }\ntelegraph_ticks = 2\neffect = \"unequip\"" to "announced",
                "trigger = { on_attack_percent = 100 }\n" + bolts to "can't follow an attack",
                now + "effect = \"burrow\"" to "can't be immediate",
                now + "telegraph_ticks = 2\n" + bolts to "announced",
                now + "unless_worn = [\"ice_gloves\"]\n" + bolts to "unless_worn",
                now + "effect = \"hits\"\nparams = { hits = [{ style = \"magic\" }] }" to "projectile",
                now + "effect = \"hits\"\nparams = { hits = [{ delay = 2 }], land_one_in = 3 }" to "land_one_in",
                now + "effect = \"hits\"\nparams = { hits = [{ delay = 2 }], lands_one_in = 0 }" to "lands_one_in is",
                now + "effect = \"hits\"\nparams = { hits = [{ delay = 2 }], as_attack = 1 }" to "as_attack is",
                now + "effect = \"hits\"\nparams = { hits = [{ delay = 2, max_hit = \"7\" }] }" to "max_hit is a number",
                now + "effect = \"hits\"\nparams = { hits = [{ delay = 2, always_max = 1 }] }" to "always_max is",
                now + "effect = \"stat_drain\"\nparams = { stat = \"attack\" }" to "stat_drain does nothing without amount or percent",
                now + "effect = \"energy_drain\"" to "energy_drain does nothing without percent",
                now + "effect = \"special_energy_drain\"" to "special_energy_drain does nothing without percent",
                now + "effect = \"freeze\"" to "freeze does nothing without ticks",
                // The effects read numbers, and a name where one is needed (CI 51191323876: a name was taken as missing).
                now + "effect = \"freeze\"\nparams = { ticks = \"3\" }" to "freeze does nothing without ticks",
                now + "effect = \"sweeping_hazards\"\nparams = { npc = 5 }" to "sweeping_hazards does nothing without npc",
                now + "effect = \"gaze\"\nparams = { npc = \" \" }" to "gaze does nothing without npc",
                "trigger = { on_attack_percent = 100 }\neffect = \"unequip\"" to "special s isn't immediate",
            )
        for ((body, why) in bad) check(why in problems(body)) { "expected '$why': '${problems(body)}' for\n$body" }
        for (body in listOf(now + "effect = \"sweeping_hazards\"\nparams = { npc = \"x\" }", now + "effect = \"gaze\"\nparams = { npc = \"x\" }")) {
            check("does nothing" !in problems(body)) { "a named npc is given: '${problems(body)}' for\n$body" }
        }

        // An attack for afar that can't reach: with a melee style, or with the range forgotten.
        val farSwing = QUEST_BOSS.replace("distance = \"near\"", "distance = \"far\"")
        val shortSpell = QUEST_BOSS.replace("range = 10\n", "distance = \"far\"\n")
        for ((boss, name) in mapOf(farSwing to "swing", shortSpell to "spell")) {
            check("attack $name: can never be used" in problems(now + bolts, boss)) { "$name: '${problems(now + bolts, boss)}'" }
        }

        // from_afar: not for a listed boss, with one range, and once only with attacks that tell when they are done.
        val afar = QUEST_BOSS.replace("main = \"x\"\n", "main = \"x\"\nfrom_afar = \"once\"\n")
        check(problems(now + bolts, afar) == "") { problems(now + bolts, afar) }
        val twoRanges = afar + "[[attacks]]\nname = \"dart\"\nstyle = \"ranged\"\nmax_hit = 1\nrange = 7\nspeed = 3\n"
        val badAfar =
            mapOf(
                afar.replace("quest_boss = true", "index = 99\nkc_key = \"quest\"") to "from_afar needs a quest_boss",
                afar.replace("range = 10\n", "") to "no attack reaches from afar",
                twoRanges to "one range",
                twoRanges.replace("range = 7", "range = 10") to "attack dart: from_afar once needs an immediate special",
            )
        for ((boss, why) in badAfar) check(why in problems(now + bolts, boss)) { "expected '$why': '${problems(now + bolts, boss)}'" }
        // Nor with an attack that isn't always possible.
        for ((key, why) in mapOf("cooldown_attacks = 2" to "cooldown_attacks", "when = \"x_2\"" to "always possible")) {
            val boss = afar.replace("range = 10\n", "range = 10\n$key\n")
            check(why in problems(now + bolts, boss)) { "expected '$why': '${problems(now + bolts, boss)}'" }
        }
        val skips = now + "effect = \"unequip\"\nparams = { max = 1, skip_if_inv_full = true }"
        check("always possible" in problems(skips, afar)) { problems(skips, afar) }

        val listed = runCatching { BossSpecLoader.parseText("quest", "index = 40\n" + QUEST_BOSS + "\n[tips]\nlines = []") }.exceptionOrNull()
        check(listed is BossSpecException && "index" in listed.message!! && "tips" in listed.message!!) { "$listed" }
    }

    /** What a quest's boss can do after a number of attacks (BossDelayedSpecials), and what would never work. */
    @Test
    fun `a quest boss's special after attacks is refused when the player can't step away or nobody runs it`() {
        val boss = QUEST_BOSS.replace("special = \"s\"\n", "")
        fun problems(special: String, of: String = boss): String =
            BossAttackRules.problems(BossSpecLoader.parseText("quest", of + "\n[[specials]]\nname = \"s\"\n" + special)).joinToString("; ")
        val charge = "trigger = { after_attacks = [1, 6], first_after = 3, cycle = \"alternate\" }\ntelegraph_ticks = 3\neffect = \"charge\"\n"
        val rock = "trigger = { after_attacks = [4, 5] }\neffect = \"aoe_target\"\n"
        val hurts = "params = { damage = [15, 19], damage_percent = [30, 40] }"
        val falls = "params = { damage = [12, 16], land_ticks = 5 }"
        for (good in listOf(charge + hurts, rock + falls)) check(problems(good) == "") { problems(good) }
        val bad =
            mapOf(
                charge.replace("telegraph_ticks = 3\n", "") + hurts to "nobody could step away: it needs telegraph_ticks",
                rock + falls.replace(", land_ticks = 5", "") to "nobody could step away: it needs land_ticks",
                charge to "damage is [lo, hi]",
                charge + hurts.replace("[30, 40]", "40") to "damage_percent is [lo, hi]",
                charge + hurts.replace("[15, 19]", "[19, 15]") to "damage is [lo, hi]",
                charge + hurts.replace("damage_percent", "damage_procent") to "damage_procent",
                charge + "params = { damage = [1, 2], repeats = [0, 2] }" to "repeats is [lo, hi], from 1",
                charge.replace("[1, 6]", "[0, 6]") + hurts to "after_attacks is [lo, hi], from 1",
                charge.replace("first_after = 3", "first_after = 0") + hurts to "first_after is a number from 1",
                charge.replace("first_after = 3", "on_hit_chance = 3") + hurts to "needs the boss engine",
                charge.replace("charge", "burrow") + hurts to "burrow can't come after_attacks",
                charge + hurts + "\n[[specials]]\nname = \"t\"\n" + rock + falls to "they share one count",
            )
        for ((special, why) in bad) check(why in problems(special)) { "expected '$why': '${problems(special)}' for\n$special" }
        val afar = boss.replace("main = \"x\"\n", "main = \"x\"\nfrom_afar = \"every_attack\"\n")
        check("after_attacks can't go with from_afar" in problems(charge + hurts, afar)) { problems(charge + hurts, afar) }
    }

    /** A special's damage: the fixed range, or the share of the Hitpoints level where that is lower. */
    @Test
    fun `damage by hitpoints level never goes above the fixed range`() {
        val params = mapOf("damage" to listOf(15, 19), "damage_percent" to listOf(30, 40))
        val expected = mapOf(1 to 0..0, 10 to 3..4, 15 to 4..6, 40 to 12..16, 48 to 14..19, 50 to 15..19, 99 to 15..19)
        for ((level, range) in expected) check(BossAttackRules.damage(params, level) == range) { "$level: ${BossAttackRules.damage(params, level)}" }
        check(BossAttackRules.damage(params - "damage_percent", 10) == 15..19) { "without a share: ${BossAttackRules.damage(params - "damage_percent", 10)}" }
        check(BossAttackRules.damage(emptyMap(), 99) == null) { "no damage" }
    }

    @Test
    fun `forms that would never work are refused`() {
        fun problems(boss: String): String =
            BossAttackRules.problems(BossSpecLoader.parseText("quest", boss)).joinToString("; ")
        val change = "main = \"x\"\nform_ticks = 30\nform_damage = 60\n"
        val white = "[[forms]]\nnpc = \"x\"\nhurt_by = [\"air_spell\"]\n"
        val green = "[[forms]]\nnpc = \"y\"\nhurt_by = [\"ranged\", \"typeless\"]\n"
        val boss = VOLLEY_BOSS.replace("main = \"x\"\n", change)
        val good = boss + white + green
        check(problems(good) == "") { problems(good) }
        for (only in listOf("form_ticks = 30\n", "form_damage = 60\n")) check(problems(good.replace(only, "")) == "") { problems(good.replace(only, "")) }
        val bad =
            mapOf(
                boss to "need [[forms]]",
                boss + white to "at least two",
                boss + white + green + green to "twice",
                boss + green + white to "has to be main",
                VOLLEY_BOSS + white + green to "never change",
                good.replace("form_ticks = 30", "form_ticks = 0") to "from 1",
                good.replace("form_damage = 60", "form_damage = 0") to "from 1",
                good.replace("[\"air_spell\"]", "[]") to "form x: nothing hurts it",
                good.replace("main = \"x\"\n", "main = \"x\"\nvariants = [\"y\"]\n") to "variants can't go",
                good.replace("main = \"x\"\n", "main = \"x\"\nfrom_afar = \"every_attack\"\n") to "from_afar can't go",
                good.replace("range = 10\n", "range = 10\nwhen = \"z\"\n") to "when names none",
                good.replace("quest_boss = true", "index = 99\nkc_key = \"quest\"") to "[[forms]] need a quest_boss",
                good.replace("accuracy = true", "accuracy = 1") to "accuracy is true or false",
                good.replace("accuracy = true", "accuracy = true, always_max = true") to "accuracy can't go with always_max",
                good.replace("accuracy = true", "accuracy = true, style = \"typeless\"") to "a typeless hit with accuracy needs against",
                good.replace("accuracy = true", "accuracy = true, style = \"melee_slash\"") to "accuracy is for a ranged, a magic or a typeless hit",
                good.replace("accuracy = true", "accuracy = true, against = \"slash\"") to "against is for a typeless hit with accuracy",
                good.replace("accuracy = true", "style = \"typeless\", against = \"slash\"") to "against is for a typeless hit with accuracy",
                good.replace("accuracy = true", "accuracy = true, style = \"typeless\", against = \"bite\"") to "a hit's against is one of",
                good.replace("accuracy = true", "accuracy = true, lands_if = 1") to "lands_if names one of his hooks",
                good.replace("delay = 2, accuracy = true", "delay = 0, accuracy = true, lands_if = \"g\"") to "a lands_if hit needs a delay from 1",
                good.replace("accuracy = true", "accuracy = true, lands_if = \"g\", unless_hidden = true") to "one landing rule",
                good.replace("accuracy = true }] }", "accuracy = true, lands_if = \"g\" }], as_attack = true }") to "a lands_if hit can't be as_attack",
                good.replace("accuracy = true }] }", "accuracy = true }], chain = true }") to "chain needs two hits or more",
                good.replace("accuracy = true }] }", "accuracy = true }, { delay = 2 }], chain = true }") to "chain needs accuracy on every hit",
                good.replace("accuracy = true }] }", "accuracy = true }, { delay = 2, accuracy = true }], chain = 1 }") to "chain is true, or left out",
                good.replace("accuracy = true }] }", "accuracy = true }], lands_one_in = 2 }") to "accuracy can't go with lands_one_in",
                good.replace("accuracy = true", "accuracy = true, against_magic_defence = 1") to "against_magic_defence is true or false",
                good.replace("accuracy = true", "against_magic_defence = true") to "against_magic_defence is for a ranged hit with accuracy",
                good.replace("accuracy = true", "accuracy = true, against_magic_defence = true, style = \"magic\"") to
                    "against_magic_defence is for a ranged hit with accuracy",
            )
        val magicalRanged = good.replace("accuracy = true", "accuracy = true, against_magic_defence = true")
        check("against_magic_defence" !in problems(magicalRanged)) { problems(magicalRanged) }
        // The Moons of Peril's three hits: typeless, each rolled against slash, a miss ending the rest.
        val moons = good.replace("accuracy = true }] }", "accuracy = true, style = \"typeless\", against = \"slash\" }, " +
            "{ delay = 2, accuracy = true, style = \"typeless\", against = \"slash\", lands_if = \"g\" }], chain = true }")
        check(problems(moons) == "") { problems(moons) }
        for ((spec, why) in bad) check(why in problems(spec)) { "expected '$why': '${problems(spec)}' for\n$spec" }
        // forms_chosen_by = "quest" (the Arzinian avatar): the quest picks the form, and a form may heal full on a hit.
        val chosenBoss = VOLLEY_BOSS.replace("main = \"x\"\n", "main = \"x\"\nspawns_as = [\"y\"]\nforms_chosen_by = \"quest\"\n")
        val healer = "[[forms]]\nnpc = \"x\"\nhit_heals_full = true\nsay = [\"Not a scratch!\"]\n"
        val chosen = chosenBoss + healer + green
        check(problems(chosen) == "") { problems(chosen) }
        val badChosen =
            mapOf(
                chosenBoss to "forms_chosen_by needs [[forms]]",
                chosen.replace("forms_chosen_by = \"quest\"\n", "forms_chosen_by = \"quest\"\nform_ticks = 30\n") to
                    "forms_chosen_by can't go with form_ticks or form_damage",
                chosen.replace("spawns_as = [\"y\"]\n", "") to "spawns_as names the [[forms]] after main, and only them",
                good.replace(white, "[[forms]]\nnpc = \"x\"\nhit_heals_full = true\n") to "form x: hit_heals_full needs forms_chosen_by",
                chosen.replace("hit_heals_full = true\n", "hit_heals_full = true\nhurt_by = [\"melee\"]\n") to
                    "form x: hit_heals_full can't go with hurt_by",
                good.replace(green, green + "say = [\"Hm.\"]\n") to "form y: say needs hit_heals_full",
                chosen.replace("[\"Not a scratch!\"]", "[\"\"]") to "form x: say has an empty line",
            )
        for ((spec, why) in badChosen) check(why in problems(spec)) { "expected '$why': '${problems(spec)}' for\n$spec" }
        val kind = runCatching { BossSpecLoader.parseText("quest", good.replace("air_spell", "ice_spell")) }.exceptionOrNull()
        check(kind is BossSpecException && "ice_spell" in kind.message!!) { "$kind" }
    }

    @Test
    fun `flat armour changes a player's melee and ranged hits above 0 and nothing else`() {
        fun hit(armour: Int?, type: HitType, fromPlayer: Boolean, damage: Int) = BossAttackRules.armoured(armour, type, fromPlayer, damage)
        // Without the key: every hit as it was.
        for (type in HitType.entries) for (damage in listOf(0, 1, 10)) check(hit(null, type, true, damage) == damage) { "no armour: $type $damage" }
        check(hit(-5, HitType.Melee, true, 10) == 15 && hit(-5, HitType.Ranged, true, 1) == 6) { "negative armour adds to a hit" }
        check(hit(6, HitType.Melee, true, 10) == 4 && hit(6, HitType.Ranged, true, 3) == 0) { "positive armour takes off, never below 0" }
        check(hit(-5, HitType.Melee, true, 0) == 0) { "a miss stays 0" }
        check(hit(-5, HitType.Magic, true, 10) == 10 && hit(6, HitType.Typeless, true, 10) == 10) { "magic and typeless are left alone" }
        check(hit(-5, HitType.Melee, false, 10) == 10) { "an npc's hit is left alone" }
        fun problems(boss: String): String = BossAttackRules.problems(BossSpecLoader.parseText("quest", boss)).joinToString("; ")
        val listed = VOLLEY_BOSS.replace("quest_boss = true\n", "index = 99\nkc_key = \"quest\"\n").replace("main = \"x\"\n", "main = \"x\"\nflat_armour = -5\n")
        check("flat_armour" !in problems(listed)) { problems(listed) }
        check("flat_armour 0" in problems(listed.replace("flat_armour = -5", "flat_armour = 0"))) { "0 is refused" }
        check("one rule for hits on him" in problems(listed.replace("flat_armour = -5", "flat_armour = -5\nhurt_by = [\"melee\"]"))) { "with hurt_by" }
        check("one rule for hits on him" in problems(VOLLEY_BOSS.replace("main = \"x\"\n", "main = \"x\"\nflat_armour = 4\n"))) { "a quest_boss" }
    }

    @Test
    fun `a last blow that could never work is refused`() {
        fun problems(boss: String): String = BossAttackRules.problems(BossSpecLoader.parseText("quest", boss)).joinToString("; ")
        val good = VOLLEY_BOSS.replace("main = \"x\"\n", "main = \"x\"\nlast_blow_back_to = 12\n") + "[stats.normal]\nhitpoints = 95\n"
        check(problems(good) == "") { problems(good) }
        val form = "[[forms]]\nnpc = \"x\"\nhurt_by = [\"melee\"]\n"
        val bad =
            mapOf(
                good.replace("back_to = 12", "back_to = 0") to "from 1 to his hitpoints",
                good.replace("back_to = 12", "back_to = 96") to "from 1 to his hitpoints",
                good + form to "last_blow_back_to can't go with [[forms]]",
                good.replace("quest_boss = true", "index = 99\nkc_key = \"quest\"") to "last_blow_back_to needs a quest_boss",
            )
        for ((boss, why) in bad) check(why in problems(boss)) { "expected '$why': '${problems(boss)}' for\n$boss" }
    }

    /** Dessous (BossHitSpecials): what comes as a player's hit lands, and what would never work. */
    @Test
    fun `a special when he is hit that could never work is refused`() {
        val boss = QUEST_BOSS.replace("special = \"s\"\n", "")
        fun problems(special: String, of: String = boss): String =
            BossAttackRules.problems(BossSpecLoader.parseText("quest", of + "\n[[specials]]\nname = \"s\"\n" + special)).joinToString("; ")
        val beside = "trigger = { hit_from_afar = 1 }\neffect = \"appear_beside\"\nparams = { goes_after = 3, goes_say = \"Bored.\" }\n"
        check(problems(beside) == "") { problems(beside) }
        val bad =
            mapOf(
                beside.replace("hit_from_afar = 1", "hit_from_afar = 0") to "hit_from_afar is a number from 1",
                beside.replace("hit_from_afar = 1", "hit_from_afar = 1, on_hit_chance = 2") to "can't go with another trigger",
                beside.replace("appear_beside", "knockback") to "needs the one effect appear_beside",
                beside.replace("goes_after = 3", "goes_after = 0") to "goes_after is a number from 1",
                beside.replace("goes_say", "goes_sey") to "goes_sey",
                beside + "telegraph_ticks = 2\n" to "can't be announced",
            )
        for ((special, why) in bad) check(why in problems(special)) { "expected '$why': '${problems(special)}' for\n$special" }
        val listed = boss.replace("quest_boss = true", "index = 99\nkc_key = \"quest\"")
        check("hit_from_afar needs a quest_boss" in problems(beside, listed)) { problems(beside, listed) }
        val lastBlow = boss.replace("main = \"x\"\n", "main = \"x\"\nlast_blow_back_to = 1\n")
        check("can't go with last_blow_back_to" in problems(beside, lastBlow)) { problems(beside, lastBlow) }
        // gives_up_at holds the same onNpcHit (EventBus: one handler per npc type).
        val givesUp = boss.replace("main = \"x\"\n", "main = \"x\"\ngives_up_at = 1\n")
        check("can't go with gives_up_at" in problems(beside, givesUp)) { problems(beside, givesUp) }
        val twice = boss + "[[specials]]\nname = \"t\"\n" + beside
        check("one hit_from_afar special at most" in problems(beside, twice)) { problems(beside, twice) }
    }

    @Test
    fun `giving up that could never work is refused`() {
        fun problems(boss: String): String = BossAttackRules.problems(BossSpecLoader.parseText("quest", boss)).joinToString("; ")
        val good = VOLLEY_BOSS.replace("main = \"x\"\n", "main = \"x\"\ngives_up_at = 10\n") + "[stats.normal]\nhitpoints = 95\n"
        check(problems(good) == "") { problems(good) }
        check(BossSpecLoader.parseText("quest", good).npc.givesUpAt == 10) { "gives_up_at isn't read" }
        val form = "[[forms]]\nnpc = \"x\"\nhurt_by = [\"melee\"]\n"
        val bad =
            mapOf(
                good.replace("up_at = 10", "up_at = 0") to "from 1 to below his hitpoints",
                good.replace("up_at = 10", "up_at = 95") to "from 1 to below his hitpoints",
                good + form to "gives_up_at can't go with [[forms]]",
                good.replace("gives_up_at = 10\n", "gives_up_at = 10\nlast_blow_back_to = 12\n") to "can't go with last_blow_back_to",
                good.replace("quest_boss = true", "index = 99\nkc_key = \"quest\"") to "gives_up_at needs a quest_boss",
            )
        for ((boss, why) in bad) check(why in problems(boss)) { "expected '$why': '${problems(boss)}' for\n$boss" }
    }

    @Test
    fun `a prayer switch that could never work is refused`() {
        fun problems(boss: String): String = BossAttackRules.problems(BossSpecLoader.parseText("quest", boss)).joinToString("; ")
        val key = "prayer_switch = { in_a_row = 4, say = [\"Shield me!\"] }\n"
        val good = VOLLEY_BOSS.replace("main = \"x\"\n", "main = \"x\"\n$key") + "[stats.normal]\nhitpoints = 95\n"
        check(problems(good) == "") { problems(good) }
        val read = BossSpecLoader.parseText("quest", good).npc.prayerSwitch
        check(read == SpecPrayerSwitch(4, listOf("Shield me!"))) { "prayer_switch isn't read: $read" }
        check(BossSpecLoader.parseText("quest", VOLLEY_BOSS).npc.prayerSwitch == null) { "without the key he prays against nothing" }
        val byStyle = good.replace("in_a_row = 4, say = [\"Shield me!\"]", "in_a_row = 1, say_by_style = { melee = \"Not melee!\", magic = \"Not magic!\" }")
        check(problems(byStyle) == "") { problems(byStyle) }
        val readByStyle = BossSpecLoader.parseText("quest", byStyle).npc.prayerSwitch
        check(readByStyle == SpecPrayerSwitch(1, emptyList(), mapOf("melee" to "Not melee!", "magic" to "Not magic!"))) { "say_by_style isn't read: $readByStyle" }
        val form = "[[forms]]\nnpc = \"x\"\nhurt_by = [\"melee\"]\n"
        val bad =
            mapOf(
                good.replace("in_a_row = 4", "in_a_row = 0") to "in_a_row is a number from 1",
                good.replace("say = [\"Shield me!\"]", "say = [\"Shield me!\"], say_by_style = { melee = \"No!\" }") to "say or say_by_style, not both",
                good.replace("say = [\"Shield me!\"]", "say_by_style = { stab = \"No!\" }") to "say_by_style.stab is not one of melee, ranged, magic",
                good.replace("say = [\"Shield me!\"]", "say_by_style = { magic = \" \" }") to "say_by_style.magic is an empty line",
                good.replace("\"Shield me!\"", "\" \"") to "say has an empty line",
                good.replace("quest_boss = true", "index = 99\nkc_key = \"quest\"") to "prayer_switch needs a quest_boss",
                good.replace(key, key + "hurt_by = [\"melee\"]\n") to "can't go with hurt_by",
                good + form to "can't go with [[forms]]",
                good.replace(key, key + "gives_up_at = 10\n") to "can't go with gives_up_at",
                good.replace(key, key + "last_blow_back_to = 12\n") to "can't go with last_blow_back_to",
                good.replace(key, key + "hit_hook = \"blood_hits\"\n") to "can't go with hit_hook",
                good.replace(key, key + "flat_armour = 6\n") to "can't go with flat_armour",
                good.replace(key, key + "shielded_by = [\"y\"]\n") to "can't go with shielded_by",
                good + "[[specials]]\nname = \"afar\"\ntrigger = { hit_from_afar = 1 }\neffect = \"appear_beside\"\nparams = { goes_after = 3, goes_say = \"Bored.\" }\n" to
                    "can't go with hit_from_afar",
            )
        for ((boss, why) in bad) check(why in problems(boss)) { "expected '$why': '${problems(boss)}' for\n$boss" }
    }

    @Test
    fun `hits by item that could never work are refused`() {
        fun problems(boss: String): String = BossAttackRules.problems(BossSpecLoader.parseText("quest", boss)).joinToString("; ")
        val otherwise = "hit_otherwise_percent = 25\n"
        val rows = "[[npc.hit_by_items]]\nobjs = [\"y\"]\nslot = \"ammo_or_spell\"\npercent = 100\n"
        val good = VOLLEY_BOSS.replace("main = \"x\"\n", "main = \"x\"\n$otherwise") + "[stats.normal]\nhitpoints = 95\n" + rows
        check(problems(good) == "") { problems(good) }
        val read = BossSpecLoader.parseText("quest", good).npc
        check(read.hitByItems == listOf(SpecHitByItem(listOf("y"), "ammo_or_spell", 100)) && read.hitOtherwisePercent == 25) { "not read: $read" }
        val plain = BossSpecLoader.parseText("quest", VOLLEY_BOSS).npc
        check(plain.hitByItems.isEmpty() && plain.hitOtherwisePercent == null) { "without the keys every hit is as it was" }
        val bad =
            mapOf(
                // No silent default: what any other hit does is written down, 0 included.
                good.replace(otherwise, "") to "hit_by_items needs hit_otherwise_percent",
                VOLLEY_BOSS.replace("main = \"x\"\n", "main = \"x\"\n$otherwise") to "hit_otherwise_percent is for [[npc.hit_by_items]]",
                good.replace("= 25", "= 101") to "hit_otherwise_percent is from 0 to 100",
                good.replace("= 25", "= -1") to "hit_otherwise_percent is from 0 to 100",
                good.replace("objs = [\"y\"]", "objs = []") to "hit_by_items[0] names no obj",
                good.replace("percent = 100", "percent = 0") to "hit_by_items[0] percent is from 1 to 1000",
                good.replace("percent = 100", "percent = 1001") to "hit_by_items[0] percent is from 1 to 1000",
                good.replace("percent = 100", "percent = 25") to "the row changes nothing",
                good.replace("quest_boss = true", "index = 99\nkc_key = \"quest\"") to "hit_by_items needs a quest_boss",
                good.replace(otherwise, otherwise + "hurt_by = [\"melee\"]\n") to "can't go with hurt_by",
                good + "[[forms]]\nnpc = \"x\"\nhurt_by = [\"melee\"]\n" to "can't go with [[forms]]",
                good.replace(otherwise, otherwise + "prayer_switch = { in_a_row = 4, say = [\"Shield me!\"] }\n") to "can't go with prayer_switch",
                good.replace(otherwise, otherwise + "gives_up_at = 10\n") to "can't go with gives_up_at",
                good.replace(otherwise, otherwise + "last_blow_back_to = 12\n") to "can't go with last_blow_back_to",
                good.replace(otherwise, otherwise + "flat_armour = 6\n") to "can't go with flat_armour",
            )
        for ((boss, why) in bad) check(why in problems(boss)) { "expected '$why': '${problems(boss)}' for\n$boss" }
        // A row without its slot or share is refused as it is read.
        val noSlot = runCatching { BossSpecLoader.parseText("quest", good.replace("slot = \"ammo_or_spell\"\n", "")) }.exceptionOrNull()
        check(noSlot is BossSpecException) { "a row without slot: $noSlot" }
        // A slot outside the three: schema.toml's enum refuses it as it is read, before BossAttackRules.problems.
        val shield = runCatching { BossSpecLoader.parseText("quest", good.replace("\"ammo_or_spell\"", "\"shield\"")) }.exceptionOrNull()
        check(shield is BossSpecException && "hit_by_items[0].slot" in shield.message.orEmpty() && "'shield'" in shield.message.orEmpty()) {
            "a slot outside the schema: $shield"
        }
    }

    @Test
    fun `a hit by item takes its share of the player's hit, rounded down`() {
        val npc = BossSpecLoader.parseText("quest", VOLLEY_BOSS).npc.copy(hitOtherwisePercent = 25)
        val double = SpecHitByItem(listOf("y"), "weapon", 200)
        val tenfold = SpecHitByItem(listOf("y"), "weapon", 1000)
        check(BossAttackRules.itemDamage(npc, double, 7) == 14 && BossAttackRules.itemDamage(npc, tenfold, 5) == 50) { "x2 and x10" }
        // Mod Ash (Slash Bash): "Damage divided by 4. I didn't see any sign of a floor."
        check(BossAttackRules.itemDamage(npc, null, 3) == 0 && BossAttackRules.itemDamage(npc, null, 13) == 3) { "a quarter, rounded down" }
        check(BossAttackRules.itemDamage(npc, double, 0) == 0) { "a miss stays a miss" }
        check(BossAttackRules.itemDamage(npc.copy(hitOtherwisePercent = null), null, 9) == 9) { "without the keys a hit is as it was" }
    }

    @Test
    fun `a prayer that only blocks part of a hit is checked`() {
        fun problems(boss: String): String = BossAttackRules.problems(BossSpecLoader.parseText("quest", boss)).joinToString("; ")
        val good = VOLLEY_BOSS.replace("delay = 2, accuracy = true", "delay = 2, accuracy = true, prayer_blocks = 50")
        check(problems(good) == "") { problems(good) }
        val plain = VOLLEY_BOSS.replace("speed = 4\n", "speed = 4\nprayer_blocks = 75\n")
        check(problems(plain) == "") { problems(plain) }
        // An attack that runs a special may leave it out: its special hits by its own params (Vardorvis's axes).
        val bolt = "[[attacks]]\nname = \"bolt\"\nstyle = \"ranged\"\nmax_hit = 7\nrange = 10\nspeed = 4\n"
        val special = plain.replace("speed = 4\nprayer_blocks = 75\nspecial = \"s\"\n", "speed = 4\nprayer_blocks = 75\n") +
            bolt + "special = \"s\"\n"
        check(problems(special) == "") { problems(special) }
        val bad =
            mapOf(
                good.replace("prayer_blocks = 50", "prayer_blocks = 100") to "a share from 0 to 99",
                good.replace("prayer_blocks = 50", "prayer_blocks = 50, through_prayer = true") to "not both",
                plain.replace("prayer_blocks = 75", "prayer_blocks = 120") to "prayer_blocks is a share from 0 to 99",
                plain.replace("style = \"ranged\"", "style = \"typeless\"") to "a style a prayer protects from",
                plain + "[[attacks]]\nname = \"bolt\"\nstyle = \"ranged\"\nmax_hit = 7\nrange = 10\nspeed = 4\nprayer_blocks = 25\n" to
                    "different shares",
                special + bolt.replace("\"bolt\"", "\"bolt2\"") to
                    "every plain Ranged attack gives the same share (one has none)",
            )
        for ((boss, why) in bad) check(why in problems(boss)) { "expected '$why': '${problems(boss)}' for\n$boss" }
        // Each hit says how the prayer meets it.
        val rules = BossAttackRules.hits(BossSpecLoader.parseText("quest", good).attacks.single(), mapOf("hits" to listOf(mapOf("prayer_blocks" to 50))))
        check(rules.single().modifier is PartialPrayerHitModifier) { "a prayer_blocks hit isn't partial: ${rules.single()}" }
        // Every special's hit is marked one, so a plain attack's give-back of the same style is never taken by it.
        val attack = BossSpecLoader.parseText("quest", good).attacks.single()
        val others = BossAttackRules.hits(attack, mapOf("hits" to listOf(emptyMap<String, Any>(), mapOf("through_prayer" to true)))).map { it.modifier }
        check(others == listOf(SpecialStandardHitModifier, SpecialThroughPrayerHitModifier)) { "a special's hits aren't marked: $others" }
    }

    @Test
    fun `a hit whose prayer counts as it lands needs a delay`() {
        fun problems(boss: String): String = BossAttackRules.problems(BossSpecLoader.parseText("quest", boss)).joinToString("; ")
        val good = VOLLEY_BOSS.replace("delay = 2, accuracy = true", "delay = 2, accuracy = true, prayer_at_landing = true")
        check(problems(good) == "") { problems(good) }
        val bad =
            listOf(
                good.replace("delay = 2, accuracy = true", "delay = 1, accuracy = true") to "needs a delay from 2",
                good.replace("delay = 2, accuracy = true", "accuracy = true") to "needs a delay from 2",
                good.replace("prayer_at_landing = true", "prayer_at_landing = true, through_prayer = true") to "through_prayer or prayer_at_landing",
            )
        for ((boss, why) in bad) check(why in problems(boss)) { "expected '$why': '${problems(boss)}' for\n$boss" }
        // No delay, but the attack's projectile: it lands with the flight (the Phantom Muspah's orb).
        val flown =
            good.replace("delay = 2, accuracy = true", "accuracy = true")
                .replace("speed = 4\n", "speed = 4\nprojectile = \"projectile_muspah_attack_magic_01\"\n")
        check(problems(flown) == "") { "with the projectile: ${problems(flown)}" }
        val attack = BossSpecLoader.parseText("quest", good).attacks.single()
        val hit = BossAttackRules.hits(attack, mapOf("hits" to listOf(mapOf("delay" to 5, "prayer_at_landing" to true)))).single()
        check(hit.prayerAtLanding && hit.modifier == SpecialStandardHitModifier) { "$hit" }
    }

    /** `[stats.solo]` (SCHEMA.md): read where a spec has it; every spec without it is unchanged (all 100). */
    @Test
    fun `stats solo scales only the specs that have it, by shares from 1 to 100`() {
        val corp = BossSpecLoader.load("corporeal_beast")
        check(corp.solo == SoloScale(30, 50, 25)) { "corporeal_beast solo ${corp.solo}" }
        val scaled = BossSpecLoader.loadAll().filter { it.solo != SoloScale.NONE }.map { it.key }
        check(scaled == listOf("corporeal_beast")) { "specs scaled for one player: $scaled" }
        check(!SoloScale.NONE.scales && SoloScale.NONE.heal(17) == 17) { "NONE changes something" }
        check(corp.solo.heal(75) == 37 && corp.solo.heal(1) == 1) { "heal 75 -> ${corp.solo.heal(75)}, 1 -> ${corp.solo.heal(1)}" }
        val base = "key = \"x\"\nindex = 99\ndisplay = \"X\"\nkc_key = \"x\"\nwiki_page = \"X\"\n[npc]\nmain = \"x\"\n[stats.solo]\n"
        check(BossSpecLoader.parseText("solo", base + "hp_percent = 40\n").solo == SoloScale(40, 100, 100)) { "a missing share isn't 100" }
        for (bad in listOf("hp_percent = 0", "heal_percent = 101", "damage_percent = -5")) {
            val error = runCatching { BossSpecLoader.parseText("solo", "$base$bad\n") }.exceptionOrNull()
            check(error is BossSpecException && "[stats.solo]" in error.message!!) { "$bad: $error" }
        }
        val quest = runCatching { BossSpecLoader.parseText("quest", QUEST_BOSS + "\n[stats.solo]\nhp_percent = 50\n") }.exceptionOrNull()
        check(quest is BossSpecException && "stats.solo does nothing" in quest.message!!) { "a quest boss with [stats.solo]: $quest" }
    }

    @Test
    fun `a heal that could never work is refused`() {
        fun spec(heal: String) =
            "key = \"x\"\nindex = 99\ndisplay = \"X\"\nkc_key = \"x\"\nwiki_page = \"X\"\n[arena]\nheal = $heal\n[npc]\nmain = \"x\"\n"
        val good = "{ target = \"a\", op = \"Eat\", cooldown_ticks = 1000, out_of_combat = true, message = \"m\", too_soon = \"s\", in_combat = \"c\" }"
        BossSpecLoader.parseText("heal", spec(good))
        val bad =
            mapOf(
                good.replace("cooldown_ticks = 1000", "cooldown_ticks = 0") to "cooldown_ticks above 0",
                good.replace(", too_soon = \"s\"", "") to "arena.heal needs too_soon",
                good.replace("op = \"Eat\", ", "") to "arena.heal needs op",
            )
        for ((heal, why) in bad) {
            val error = runCatching { BossSpecLoader.parseText("heal", spec(heal)) }.exceptionOrNull()
            check(error is BossSpecException && why in error.message!!) { "expected '$why': $error for $heal" }
        }
    }

    @Test
    fun `a confirm_skip that could never be saved is refused`() {
        fun spec(index: Int, entry: String) =
            "key = \"x\"\nindex = $index\ndisplay = \"X\"\nkc_key = \"x\"\nwiki_page = \"X\"\n[arena]\nentry = $entry\n[npc]\nmain = \"x\"\n"
        val good = "{ kind = \"loc_op\", target = \"a\", op = \"Release\", confirm = \"Go?\", confirm_skip = true }"
        BossSpecLoader.parseText("skip", spec(1, good))
        val bad =
            mapOf(
                spec(32, good) to "index from 0 to 31",
                spec(1, good.replace("confirm = \"Go?\", ", "")) to "confirm_skip needs confirm",
                spec(1, good.replace("= true", "= \"yes\"")) to "confirm_skip is true or false",
            )
        for ((text, why) in bad) {
            val error = runCatching { BossSpecLoader.parseText("skip", text) }.exceptionOrNull()
            check(error is BossSpecException && why in error.message!!) { "expected '$why': $error for $text" }
        }
    }

    @Test
    fun `a peek that could never work is refused`() {
        fun spec(entry: String) =
            "key = \"x\"\nindex = 99\ndisplay = \"X\"\nkc_key = \"x\"\nwiki_page = \"X\"\n[arena]\nentry = $entry\n[npc]\nmain = \"x\"\n"
        val good = "{ kind = \"loc_op\", target = \"a\", op = \"Use\", peek = \"Peek\", peek_npc = \"b\", peek_npc_op = \"Listen\" }"
        BossSpecLoader.parseText("peek", spec(good))
        val bad =
            mapOf(
                good.replace("\"loc_op\"", "\"dig\"") to "peek needs kind",
                good.replace(", peek_npc_op = \"Listen\"", "") to "peek_npc and peek_npc_op go together",
                good.replace("peek = ", "peak = ") to "peak",
            )
        for ((entry, why) in bad) {
            val error = runCatching { BossSpecLoader.parseText("peek", spec(entry)) }.exceptionOrNull()
            check(error is BossSpecException && why in error.message!!) { "expected '$why': $error for $entry" }
        }
    }

    @Test
    fun `a knockback that would do nothing is refused`() {
        fun problems(boss: String): String = BossAttackRules.problems(BossSpecLoader.parseText("quest", boss)).joinToString("; ")
        val swing = "[[specials]]\nname = \"swing\"\ntrigger = { on_attack_percent = 33 }\neffect = \"knockback\"\nparams = { tiles = 3, stun_ticks = 3 }\n"
        val good = VOLLEY_BOSS + swing
        check(problems(good) == "") { problems(good) }
        val bad =
            mapOf(
                good.replace("tiles = 3, stun_ticks = 3", "tiles = 0") to "does nothing without tiles or stun_ticks",
                good.replace("stun_ticks = 3", "stun = 3") to "has no param [stun]",
                good.replace("{ on_attack_percent = 33 }", "{ passive = true }\nimmediate = true") to "immediate, but no attack names it",
                good.replace("{ on_attack_percent = 33 }", "{ after_attacks = [3, 5] }") to "effect knockback can't come after_attacks",
            )
        for ((boss, why) in bad) check(why in problems(boss)) { "expected '$why': '${problems(boss)}' for\n$boss" }
    }

    @Test
    fun `hurt_by for a boss with one form`() {
        fun problems(boss: String): String = BossAttackRules.problems(BossSpecLoader.parseText("quest", boss)).joinToString("; ")
        val good = VOLLEY_BOSS.replace("main = \"x\"\n", "main = \"x\"\nhurt_by = [\"melee\", \"water_spell\"]\n")
        check(problems(good) == "") { problems(good) }
        val kinds = BossSpecLoader.parseText("quest", good).npc.hurtBy
        check(BossAttackRules.hurts(kinds, HitType.Magic, SpellElement.Water)) { "a water spell" }
        check(!BossAttackRules.hurts(kinds, HitType.Magic, SpellElement.Fire)) { "a fire spell" }
        val forms = "form_damage = 9\n" to "[[forms]]\nnpc = \"x\"\nhurt_by = [\"melee\"]\n[[forms]]\nnpc = \"y\"\nhurt_by = [\"ranged\"]\n"
        val bad =
            mapOf(
                good.replace("main = \"x\"\n", "main = \"x\"\n${forms.first}") + forms.second to "can't go with [[forms]]",
            )
        for ((boss, why) in bad) check(why in problems(boss)) { "expected '$why': '${problems(boss)}' for\n$boss" }
        // The boss engine reads it too now (BossSpecEngine): the Kraken, hurt by magic only.
        val engineBoss = problems(good.replace("quest_boss = true", "index = 99\nkc_key = \"quest\""))
        check("hurt_by" !in engineBoss) { engineBoss }
        val kind = runCatching { BossSpecLoader.parseText("quest", good.replace("water_spell", "ice_spell")) }.exceptionOrNull()
        check(kind is BossSpecException && "ice_spell" in kind.message!!) { "$kind" }
        val lists = listOf("npc", "forms[]").map { BossSpecLoader.schema.getValue(it).getValue("hurt_by")["values"] }
        check(lists.distinct().size == 1) { "the two lists of names in schema.toml differ: $lists" }
    }

    /** The Kraken (Wiki): hurt by magic; ranged does 1/7 of its damage, at least 1 when it hits; melee nothing. */
    @Test
    fun `hurt_less_by divides the damage of those attacks`() {
        fun problems(boss: String): String = BossAttackRules.problems(BossSpecLoader.parseText("quest", boss)).joinToString("; ")
        val good = VOLLEY_BOSS.replace(
            "main = \"x\"\n",
            "main = \"x\"\nhurt_by = [\"magic\"]\nhurt_less_by = [\"ranged\"]\nhurt_less_divisor = 7\n",
        )
        check(problems(good) == "") { problems(good) }
        val npc = BossSpecLoader.parseText("quest", good).npc
        fun damage(type: HitType, dealt: Int) = BossAttackRules.damage(npc, type, null, dealt)
        val got =
            listOf(
                damage(HitType.Magic, 30), damage(HitType.Ranged, 30), damage(HitType.Ranged, 13), damage(HitType.Ranged, 6),
                damage(HitType.Ranged, 0), damage(HitType.Melee, 30), damage(HitType.Typeless, 5),
            )
        check(got == listOf(30, 4, 1, 1, 0, 0, 0)) { "magic 30, ranged 30/13/6/0, melee 30, typeless 5: $got" }
        val everyKind = BossSpecLoader.parseText("quest", VOLLEY_BOSS).npc
        check(BossAttackRules.damage(everyKind, HitType.Ranged, null, 30) == 30) { "no hurt_by: everything hurts fully" }
        val bad =
            mapOf(
                good.replace("hurt_less_divisor = 7\n", "") to "need each other",
                good.replace("hurt_less_by = [\"ranged\"]\n", "") to "need each other",
                good.replace("hurt_by = [\"magic\"]\n", "") to "hurt_less_by needs hurt_by",
                good.replace("[\"ranged\"]", "[\"magic\"]") to "in hurt_by too",
                good.replace("divisor = 7", "divisor = 1") to "a number from 2",
            )
        for ((boss, why) in bad) check(why in problems(boss)) { "expected '$why': '${problems(boss)}' for\n$boss" }
        val lists = listOf("hurt_by", "hurt_less_by").map { BossSpecLoader.schema.getValue("npc").getValue(it)["values"] }
        check(lists.distinct().size == 1) { "hurt_by and hurt_less_by name the kinds differently: $lists" }
    }

    @Test
    fun `sight and starts_itself where they would do nothing are refused`() {
        fun problems(boss: String): String = BossAttackRules.problems(BossSpecLoader.parseText("quest", boss)).joinToString("; ")
        val good =
            VOLLEY_BOSS.replace("quest_boss = true\n", "quest_boss = true\nstarts_itself = true\n")
                .replace("main = \"x\"\n", "main = \"x\"\naggressive = true\nsight = 8\n")
        check(problems(good) == "") { problems(good) }
        val listed = good.replace("quest_boss = true", "index = 99\nkc_key = \"quest\"")
        val bad =
            listOf(
                good.replace("aggressive = true\n", "") to "sight needs aggressive",
                good.replace("sight = 8", "sight = 0") to "from 1",
                listed to "sight needs a quest_boss",
                listed to "starts_itself needs a quest_boss",
            )
        for ((boss, why) in bad) check(why in problems(boss)) { "expected '$why': '${problems(boss)}' for\n$boss" }
    }

    /** What only the world can tell: whether a form exists, and the npc's timer. */
    @Test
    fun GameTestState.`forms with an unknown npc or another timer are refused`() =
        runInjectedGameTest(BossForms::class, null, ScriptProbe::class) { forms ->
            fun refused(second: String, change: String): String {
                val text =
                    VOLLEY_BOSS.replace("main = \"x\"\n", "main = \"vetion\"\n$change") +
                        "[[forms]]\nnpc = \"vetion\"\nhurt_by = [\"melee\"]\n[[forms]]\nnpc = \"$second\"\nhurt_by = [\"ranged\"]\n"
                val spec = BossSpecLoader.parseText("quest", text)
                return runCatching { forms.start(ScriptProbe.context, spec) { _, _ -> } }.exceptionOrNull()?.message.orEmpty()
            }
            val typo = refused("vetion_22", "form_damage = 9\n")
            check("unknown npc 'vetion_22'" in typo) { typo }
            // Vet'ion has no timer.
            val timer = refused("vetion_2", "form_ticks = 30\n")
            check("form_ticks = 30, but his npc has timer" in timer) { timer }
        }

    /** A script's context, to register with. */
    class ScriptProbe : PluginScript() {
        override fun ScriptContext.startup() {
            context = this
        }

        companion object {
            lateinit var context: ScriptContext
                private set
        }
    }

    /** What each name in `hurt_by` lets through. */
    @Test
    fun `hurt_by tells which attacks hurt a form`() {
        val attacks =
            mapOf(
                "melee" to (HitType.Melee to null),
                "ranged" to (HitType.Ranged to null),
                "air" to (HitType.Magic to SpellElement.Air),
                "water" to (HitType.Magic to SpellElement.Water),
                "earth" to (HitType.Magic to SpellElement.Earth),
                "fire" to (HitType.Magic to SpellElement.Fire),
                "other magic" to (HitType.Magic to null),
                "recoil or poison" to (HitType.Typeless to null),
            )
        fun hurtBy(vararg kinds: String): String {
            val form = SpecForm("x", kinds.toList())
            return attacks.filterValues { (type, spell) -> BossAttackRules.hurts(form, type, spell) }.keys.joinToString()
        }
        val expected =
            mapOf(
                "melee" to "melee",
                "ranged" to "ranged",
                "air_spell" to "air",
                "water_spell" to "water",
                "earth_spell" to "earth",
                "fire_spell" to "fire",
                "magic" to "air, water, earth, fire, other magic",
                "typeless" to "recoil or poison",
            )
        check(expected.keys.toList().sorted() == hurtByNames().sorted()) { "names in schema.toml: ${hurtByNames()}" }
        for ((kind, hurts) in expected) check(hurtBy(kind) == hurts) { "$kind: ${hurtBy(kind)}" }
        check(hurtBy("melee", "typeless") == "melee, recoil or poison") { hurtBy("melee", "typeless") }
    }

    private fun hurtByNames(): List<String> =
        (BossSpecLoader.schema.getValue("forms[]").getValue("hurt_by")["values"] as List<*>).map { it.toString() }

    /** The choice itself, without a world: what a boss's weights and distances come to. */
    @Test
    fun `attacks are chosen by weight and distance`() {
        val spec = BossSpecLoader.parseText("quest", QUEST_BOSS)
        fun picks(of: Int, close: Boolean) =
            (0 until of).map { rolled -> BossAttackRules.choose(spec.attacks, spec.byDistance, close) { check(it == of); rolled }?.name }
        check(picks(of = 3, close = true) == listOf("spell", "swing", "swing")) { "${picks(of = 3, close = true)}" }
        val far = BossAttackRules.choose(spec.attacks, spec.byDistance, close = false) { error("a roll for one attack") }
        check(far?.name == "spell") { "$far" }
        val swings = spec.attacks.filter { it.name == "swing" }
        check(BossAttackRules.choose(swings, true, close = false) { error("a roll for none") } == null)
        // Without `distance` one attack is rolled for too: today's bosses always did.
        var rolls = 0
        BossAttackRules.choose(swings, false, close = true) { rolls++; 0 }
        check(rolls == 1) { "$rolls rolls" }
        // Only a quest's boss with one attack in all doesn't.
        val one = BossSpecLoader.parseText("quest", VOLLEY_BOSS)
        val listed = BossSpecLoader.parseText("listed", VOLLEY_BOSS.replace("quest_boss = true", "index = 99\nkc_key = \"quest\""))
        check(one.singleWithoutRoll && !listed.singleWithoutRoll) { "quest ${one.singleWithoutRoll}, listed ${listed.singleWithoutRoll}" }
        check(BossSpecLoader.loadAll().none { it.singleWithoutRoll }) { "a listed boss no longer rolls for a single attack" }
    }

    /** Agrith-Naar's: the Wiki says which attack he uses for where the player is and what they pray. */
    @Test
    fun `attacks are chosen by the player's protection prayer`() {
        val spec = BossSpecLoader.load("agrith_naar")
        fun picks(close: Boolean, prayer: String?): String? {
            val usable = spec.attacks.filter { attack -> BossAttackRules.suits(attack) { it == prayer } }
            return BossAttackRules.choose(usable, spec.singleWithoutRoll, close) { error("a roll for one attack") }?.name
        }
        val close = listOf(null, "melee", "ranged", "magic").map { picks(close = true, it) }
        check(close == listOf("melee", "fire_blast", "melee", "melee")) { "next to the player: $close" }
        val afar = listOf(null, "melee", "ranged", "magic").map { picks(close = false, it) }
        check(afar == listOf("fire_blast_from_afar", "fire_blast_from_afar", "fire_blast_from_afar", "grab")) { "from afar: $afar" }
        fun without(name: String) = BossAttackRules.problems(spec.copy(attacks = spec.attacks.filter { it.name != name }))
        check(without("fire_blast") == listOf("no attack next to the player against Protect from melee")) { "${without("fire_blast")}" }
        check(BossAttackRules.problems(spec).isEmpty()) { "${BossAttackRules.problems(spec)}" }
    }

    /** Elvarg's: a style without its effect would be refused only at the first attack, or do nothing. */
    @Test
    fun `dragonfire is a style and an effect that need each other`() {
        val spec = BossSpecLoader.load("elvarg")
        check(BossAttackRules.problems(spec).isEmpty()) { "${BossAttackRules.problems(spec)}" }
        fun styled(style: String) = spec.copy(attacks = spec.attacks.map { if (it.name == "fire") it.copy(style = style) else it })
        val magic = BossAttackRules.problems(styled("magic"))
        check(magic == listOf("attack fire: the effect dragonfire needs style dragonfire")) { "$magic" }
        val plain = spec.copy(attacks = spec.attacks.map { it.copy(special = null) }, specials = emptyList())
        val without = BossAttackRules.problems(plain)
        check(without == listOf("attack fire: style dragonfire needs a special with the effect dragonfire")) { "$without" }
        val drain = spec.specials.single().effects.single { it.effect == "stat_drain" }.params
        val left = listOf(99, 57, 19, 9).map { BossAttackRules.afterDrain(it, 99, drain) }
        check(left == listOf(90, 52, 18, 9)) { "$left" }
    }

    /**
     * Vorkath's: he isn't in dragonfire.tsv (its npcs breathe with the shared dragon anim, which isn't on his rig), so
     * his fires name their family and each its own anim. Without the anim, or with a family that isn't one, refused.
     */
    @Test
    fun `a dragonfire family needs the attack's own anim`() {
        val spec = BossSpecLoader.load("vorkath")
        check(BossAttackRules.problems(spec).isEmpty()) { "${BossAttackRules.problems(spec)}" }
        val fires = spec.attacks.filter { it.style == "dragonfire" }.map { it.name }
        check(fires == listOf("dragonfire", "venom_dragonfire", "corrupting_dragonfire")) { "$fires" }
        val bare = BossAttackRules.problems(spec.copy(attacks = spec.attacks.map { if (it.name == "dragonfire") it.copy(anim = null) else it }))
        check(bare == listOf("attack dragonfire: a dragonfire family needs the attack's own anim")) { "$bare" }
        fun named(family: String) =
            spec.copy(
                specials =
                    spec.specials.map { s ->
                        if (s.name != "dragonfire") s
                        else s.copy(effects = s.effects.map { if (it.effect == "dragonfire") it.copy(params = mapOf("family" to family)) else it })
                    }
            )
        check(BossAttackRules.problems(named("kbd")) == listOf("attack dragonfire: unknown dragonfire family 'kbd'")) { "${BossAttackRules.problems(named("kbd"))}" }
        check(BossAttackRules.problems(named("nope")) == listOf("attack dragonfire: unknown dragonfire family 'nope'")) { "${BossAttackRules.problems(named("nope"))}" }
    }

    /** `melee_reach`: two tiles and no further, and without it only next to the player. */
    @Test
    fun `a melee attack can reach two tiles, if the spec says so`() {
        val text = QUEST_BOSS.replace("main = \"x\"\n", "main = \"x\"\nfrom_afar = \"every_attack\"\n").replace("special = \"s\"\n", "")
        val reach = text.replace("distance = \"near\"", "melee_reach = 2")
        fun swings(boss: String) =
            BossSpecLoader.parseText("quest", boss).attacks.single { it.name == "swing" }.let { swing ->
                (1..3).filter { BossAttackRules.reaches(swing, close = it == 1, tiles = it) }
            }
        check(swings(text) == listOf(1) && swings(reach) == listOf(1, 2)) { "without ${swings(text)}, with ${swings(reach)}" }
        fun problems(boss: String) = BossAttackRules.problems(BossSpecLoader.parseText("quest", boss)).joinToString("; ")
        check(problems(reach) == "") { problems(reach) }
        // 1: beside him, diagonals too (Araxxor), with no from_afar; without it a diagonal tile is out of reach.
        val beside = text.replace("distance = \"near\"", "melee_reach = 1").replace("from_afar = \"every_attack\"\n", "")
        check(problems(beside) == "") { problems(beside) }
        check(swings(beside) == listOf(1)) { "melee_reach 1: ${swings(beside)}" }
        val diagonal = BossSpecLoader.parseText("quest", beside).attacks.single { it.name == "swing" }
        check(BossAttackRules.reaches(diagonal, close = false, tiles = 1)) { "melee_reach 1 doesn't reach a diagonal tile" }
        val plain = BossSpecLoader.parseText("quest", text).attacks.single { it.name == "swing" }
        check(!BossAttackRules.reaches(plain, close = false, tiles = 1)) { "without melee_reach a diagonal tile is in reach" }
        // A boss that is no quest_boss (Araxxor): within a melee_reach his "far" attacks wait; out of it, and in any
        // other spec (a quest_boss, or no melee_reach), they are used as before.
        val far = text.replace("quest_boss = true\n", "index = 99\nkc_key = \"quest\"\n").replace("from_afar = \"every_attack\"\n", "").replace("range = 10\n", "range = 10\ndistance = \"far\"\n")
        fun used(boss: String, tiles: Int, reachOf: Int) = BossSpecLoader.parseText("quest", boss.replace("distance = \"near\"", "melee_reach = $reachOf")).let { spec ->
            BossAttackRules.farWaits(spec, spec.attacks.filter { BossAttackRules.reaches(it, close = false, tiles = tiles) }, tiles).map { it.name }
        }
        check(used(far, tiles = 1, reachOf = 1) == listOf("swing")) { "beside, melee_reach 1: ${used(far, 1, 1)}" }
        check(used(far, tiles = 2, reachOf = 2) == listOf("swing")) { "two off, melee_reach 2: ${used(far, 2, 2)}" }
        check(used(far, tiles = 2, reachOf = 1) == listOf("spell")) { "two off, melee_reach 1: ${used(far, 2, 1)}" }
        check(used(far, tiles = 3, reachOf = 2) == listOf("spell")) { "three off, melee_reach 2: ${used(far, 3, 2)}" }
        val questFar = far.replace("index = 99\nkc_key = \"quest\"\n", "quest_boss = true\n").replace("[npc]\nmain = \"x\"\n", "[npc]\nmain = \"x\"\nfrom_afar = \"every_attack\"\n")
        check(used(questFar, tiles = 2, reachOf = 2) == listOf("spell", "swing")) { "a quest_boss changed: ${used(questFar, 2, 2)}" }
        check(problems(far.replace("distance = \"near\"", "melee_reach = 2\nspecial = \"s\"")).let { "can't go with a special" !in it }) { "a special refused with melee_reach on a boss that is no quest_boss" }
        // A boss that is no quest_boss stops as far off as npc_hybrid.tsv says: from 2 he needs a row there (araxxor
        // has one, the made-up npc x none); and never with a special that comes on a count of his attacks.
        val noRow = problems(far.replace("distance = \"near\"", "melee_reach = 2"))
        check("needs his npc_hybrid.tsv row" in noRow) { noRow }
        check("npc_hybrid" !in problems(far.replace("distance = \"near\"", "melee_reach = 2").replace("main = \"x\"", "main = \"araxxor\""))) { "araxxor's row isn't read" }
        check("npc_hybrid" !in problems(far.replace("distance = \"near\"", "melee_reach = 1"))) { "melee_reach 1 asked for a row" }
        for (trigger in listOf("every_attacks = 3", "between_attacks = [2, 4]")) {
            val counted = far.replace("distance = \"near\"", "melee_reach = 1\nspecial = \"s\"") +
                "[[specials]]\nname = \"s\"\nimmediate = true\ntrigger = { $trigger }\neffect = \"hits\"\nparams = { hits = [{ delay = 1 }] }\n"
            check("can't go with an every_attacks or between_attacks special" in problems(counted)) { "$trigger: ${problems(counted)}" }
        }
        val bad =
            mapOf(
                reach.replace("melee_reach = 2", "melee_reach = 0") to "a number from 1",
                reach.replace("melee_reach = 2", "melee_reach = 2\ndistance = \"near\"") to "can't go with distance",
                reach.replace("melee_reach = 2", "melee_reach = 11") to "further than he attacks from afar",
                reach.replace("melee_reach = 2", "melee_reach = 2\nspecial = \"s\"") to "can't go with a special on a quest_boss",
                reach.replace("melee_crush", "ranged") to "for a melee style",
                reach.replace("from_afar = \"every_attack\"\n", "") to "melee_reach needs from_afar",
                text.replace("every_attack\"\n", "once\"\nstands_until_moved = true\n") to "stands_until_moved needs from_afar",
            )
        for ((boss, why) in bad) check(why in problems(boss)) { "expected '$why': '${problems(boss)}'" }
    }

    /** `stands_until_moved`: the order to attack from where he stands, also between two attacks, until the player has moved once. */
    @Test
    fun GameTestState.`a boss can stand still until the player moves, if the spec says so`() =
        runInjectedGameTest(BossAttackOrders::class) { orders ->
            val text = QUEST_BOSS.replace("main = \"x\"\n", "main = \"x\"\nfrom_afar = \"every_attack\"\n").replace("special = \"s\"\n", "")
            val start = CoordGrid(6400, 6400)
            for (dx in -8..8 step 8) allocZoneCollision(start.translate(dx, 0))
            fun modes(boss: String): List<NpcMode?> {
                val spec = BossSpecLoader.parseText("quest", boss)
                player.placeAt(start)
                val npc = spawnNpc(start.translate(5, 0), npcTypes.values.first { it.internalName == "man" })
                npc.actionDelay = npc.currentMapClock + 10 // His next attack is far off: any other boss walks up now.
                npc.opPlayer2(player)
                return listOf(0, 1, 0).map { moved ->
                    player.placeAt(start.translate(0, moved))
                    orders.everyTick(spec, npc)
                    npc.mode
                }
            }
            val walks = NpcMode.OpPlayer2
            val normal = modes(text)
            check(normal == listOf(walks, walks, walks)) { "without it: $normal" }
            val stands = modes(text.replace("every_attack\"\n", "every_attack\"\nstands_until_moved = true\n"))
            check(stands == listOf(NpcMode.ApPlayer2, walks, walks)) { "stands, the player moves, and goes back: $stands" }
        }

    /** Both are off for everyone else (Araxxor's melee_reach is his own): who may use what from where is what it was before them. */
    @Test
    fun `only the jungle demon and araxxor stand still or reach two tiles`() {
        val specs = BossSpecLoader.loadAll() + BossSpecLoader.loadQuestBosses()
        val using = specs.filter { spec -> spec.npc.standsUntilMoved || spec.attacks.any { it.meleeReach != null } }
        check(using.map { it.key }.sorted() == listOf("araxxor", "jungle_demon")) { "${using.map { it.key }}" }
        for (spec in specs - using.toSet()) {
            for (attack in spec.attacks) {
                val upClose = attack.style.startsWith("melee") || attack.range <= 1 || attack.distance == "near"
                for (tiles in listOf(1, 2, 3, Int.MAX_VALUE)) {
                    check(BossAttackRules.reaches(attack, close = true, tiles) == (attack.distance != "far")) { "${spec.key} ${attack.name}, close, $tiles" }
                    check(BossAttackRules.reaches(attack, close = false, tiles) == !upClose) { "${spec.key} ${attack.name}, away, $tiles" }
                }
            }
        }
    }

    /** Ithoi's Curse, and Kamil's spell through Protect from Magic. */
    @Test
    fun `a drain can spare who is lowered already, and a hit can ignore prayer`() {
        val curse = BossSpecLoader.load("ithoi").specials.single().effects.single { it.effect == "stat_drain" }.params
        val levels = listOf(60 to 60, 59 to 60, 99 to 99, 19 to 19, 65 to 60).map { (level, base) -> BossAttackRules.afterDrain(level, base, curse) }
        check(levels == listOf(57, 59, 95, 19, 62)) { "$levels" }
        val kamil = BossSpecLoader.load("kamil")
        for (attack in kamil.attacks.filter { it.special != null }) {
            val effect = kamil.specials.single { it.name == attack.special }.effects.single { it.effect == "hits" }
            val hits = BossAttackRules.hits(attack, effect.params)
            check(hits.size == 2 && hits.all { it.throughPrayer && it.alwaysMax && it.maxHit == 5 }) { "${attack.name}: $hits" }
        }
    }

    /** Nezikchened's two drains: never up, and of what is left. */
    @Test
    fun `a drain can go down to a share of the level, or take a share of what is left`() {
        val spec = BossSpecLoader.load("nezikchened")
        fun after(name: String, level: Int) = BossAttackRules.afterDrain(level, 60, spec.specials.single { it.name == name }.params)
        check(listOf(70, 60, 40, 6, 3, 0).map { after("drain", it) } == listOf(6, 6, 6, 6, 3, 0))
        check(listOf(70, 60, 41, 1, 0).map { after("drain_half", it) } == listOf(35, 30, 21, 1, 0))
    }

    /** Damis: 5% of what is left and 1 more, each tick next to the player. */
    @Test
    fun `a drain every tick takes a share of what is left and a fixed amount`() {
        val drain = BossSpecLoader.load("damis_second_form").specials.single()
        check(listOf(99, 43, 20, 19, 1, 0).map { BossAttackRules.afterDrain(it, 43, drain.params) } == listOf(94, 40, 18, 18, 0, 0))
        val text = QUEST_BOSS.replace("special = \"s\"\n", "projectile = \"x\"\n") + "\n[[specials]]\nname = \"s\"\n"
        fun problems(body: String) = BossAttackRules.problems(BossSpecLoader.parseText("quest", text + body)).joinToString("; ")
        val drains = "effect = \"stat_drain\"\nparams = { stat = \"prayer\", amount = 1 }"
        check(problems("trigger = { every_ticks = 1 }\n$drains") == "") { problems("trigger = { every_ticks = 1 }\n$drains") }
        val bad =
            mapOf(
                "trigger = { every_ticks = 0 }\n$drains" to "a number from 1",
                "trigger = { every_ticks = 1, needs_hit = true }\n$drains" to "another trigger",
                "trigger = { every_ticks = 1 }\neffect = \"freeze\"\nparams = { ticks = 2 }" to "can't come every_ticks",
                "trigger = { every_ticks = 1 }\ntelegraph_text = \"Hah!\"\n$drains" to "announced",
            )
        for ((body, why) in bad) check(why in problems(body)) { "expected '$why': '${problems(body)}' for\n$body" }
    }

    @Test
    fun `a scene that would never work is refused`() {
        val boss = QUEST_BOSS.replace("special = \"s\"\n", "projectile = \"x\"\n")
        fun problems(body: String, of: String = boss): String =
            BossAttackRules.problems(BossSpecLoader.parseText("quest", of + "\n[[specials]]\nname = \"s\"\n" + body)).joinToString("; ")
        val scene = "trigger = { scene_ticks = 4 }\n"
        val hit = "effect = \"hits\"\nparams = { hits = [{ style = \"melee_slash\", max_hit = 5, delay = 3 }] }"
        check(problems(scene + hit) == "") { problems(scene + hit) }
        val bad =
            mapOf(
                "trigger = { scene_ticks = 2 }\n" + hit to "lands after the scene",
                "trigger = { scene_ticks = -1 }\n" + hit to "a number from 0",
                "trigger = { scene_ticks = 4, hp_between = [0, 50] }\n" + hit to "another trigger",
                scene + "telegraph_ticks = 2\n" + hit to "announced",
                scene + "unless_worn = [\"ice_gloves\"]\n" + hit to "unless_worn",
                scene + "effect = \"burrow\"" to "can't be in a scene",
                scene + hit.replace("delay = 3", "delay = 0") to "a delay from 1",
                scene + hit.replace("params = { ", "params = { lands_one_in = 2, ") to "just land",
            )
        for ((body, why) in bad) check(why in problems(body)) { "expected '$why': '${problems(body)}' for\n$body" }
        check("an attack too" in problems(scene + hit, QUEST_BOSS)) { problems(scene + hit, QUEST_BOSS) }
        val listed = boss.replace("quest_boss = true", "index = 99\nkc_key = \"quest\"")
        check("needs a quest_boss" in problems(scene + hit, listed)) { problems(scene + hit, listed) }
    }

    private companion object {
        const val QUEST_BOSS =
            "key = \"quest\"\nquest_boss = true\ndisplay = \"Quest\"\nwiki_page = \"Quest\"\n[npc]\nmain = \"x\"\n" +
                "[[attacks]]\nname = \"spell\"\nstyle = \"magic\"\nmax_hit = 7\nrange = 10\nspeed = 3\nspecial = \"s\"\n" +
                "[[attacks]]\nname = \"swing\"\nstyle = \"melee_crush\"\nmax_hit = 5\nspeed = 3\nweight = 2\ndistance = \"near\"\n"

        /** One attack, a ranged hit that can miss; the sections that follow are the test's. */
        const val VOLLEY_BOSS =
            "key = \"quest\"\nquest_boss = true\ndisplay = \"Quest\"\nwiki_page = \"Quest\"\n[npc]\nmain = \"x\"\n" +
                "[[attacks]]\nname = \"volley\"\nstyle = \"ranged\"\nmax_hit = 7\nrange = 10\nspeed = 4\nspecial = \"s\"\n" +
                "[[specials]]\nname = \"s\"\nimmediate = true\ntrigger = { passive = true }\neffect = \"hits\"\n" +
                "params = { hits = [{ delay = 2, accuracy = true }] }\n"

        /**
         * Known differences, the Wiki's number and the cache's (a stat or the size): the spec keeps the Wiki's (the drift gate checks it
         * against the Wiki snapshot). Any other number is red. The Evil Chicken only uses Magic, so nothing in his
         * fight depends on his three.
         */
        val WIKI_CACHE_DIFFS =
            mapOf(
                "dagannoth_prime.magic" to (255 to 254),
                "dagannoth_supreme.ranged" to (255 to 254),
                "evil_chicken.attack" to (1 to 0),
                "evil_chicken.strength" to (1 to 0),
                "evil_chicken.ranged" to (1 to 0),
                // The Kraken's infobox gives 1 for both (the live game's, kraken/Kraken.kt sleep); the cache keeps 150/390.
                "kraken.defence" to (1 to 150),
                "kraken.magic" to (1 to 390),
                // The game's size is the cache's, which the client shares (reach, position); the Wiki says 1.
                "angry_giant_rat.size" to (1 to 2),
            )

        /**
         * A plain melee's spec speed (the Wiki's) and its npc's cache attack rate, where they differ: the game runs the
         * spec's. Delrith: infobox "attack speed = 6". Artio: infobox "attack speed = 5" (WildBears runs it, as his
         * ranged). Vorkath asleep: he never attacks as `vorkath_sleeping` (he fights only awake, Vorkath.kt retaliates).
         */
        val MELEE_SPEED_DIFFS =
            mapOf(
                "delrith.melee@delrith" to (6 to 4),
                "artio.melee@callisto_singles" to (5 to 4),
                "vorkath.melee@vorkath_sleeping" to (5 to 4),
            )

        /**
         * The Wiki's max hit and the game's, where the page doesn't fit its own Strength level. The spec keeps the Wiki's.
         * The warlord has Strength 78 and no bonus, like "Me" of Lunar Diplomacy, whose page does say 9.
         * Glod: the infobox's 25 against 13 from Strength 120 and no bonus (16 even boosted).
         */
        val WIKI_MAX_HIT_DIFFS =
            mapOf("khazard_warlord.melee" to (10 to 9), "glod.melee" to (25 to 13), "sea_troll_queen.melee" to (16 to 13))
    }
}
