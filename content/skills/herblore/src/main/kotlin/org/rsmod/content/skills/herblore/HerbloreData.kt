package org.rsmod.content.skills.herblore

/**
 * Herblore PR1 data. Levels and xp: OSRS Wiki recipe bucket (uses_skill = Herblore); potion
 * effects: the Wiki potion pages. Obj names are the cache symbols.
 */
internal object HerbloreData {
    class Herb(val grimy: String, val clean: String, val level: Int, val xp: Double)

    /** Clean [herb] + [base] (vial of water, or coconut milk for the antidotes) -> [unf]. */
    class Unfinished(
        val herb: String,
        val unf: String,
        val level: Int,
        val base: String = HerbloreData.VIAL_WATER,
    )

    class Potion(
        val name: String,
        val unf: String,
        val secondary: String,
        /** The potion made (3 doses; 4 for the antidotes). */
        val product: String,
        val level: Int,
        val xp: Double,
    )

    val herbs: List<Herb> =
        listOf(
            Herb("unidentified_guam", "guam_leaf", 3, 2.5),
            Herb("unidentified_marentill", "marentill", 5, 3.8),
            Herb("unidentified_tarromin", "tarromin", 11, 5.0),
            Herb("unidentified_harralander", "harralander", 20, 6.3),
            Herb("unidentified_ranarr", "ranarr_weed", 25, 7.5),
            Herb("unidentified_toadflax", "toadflax", 30, 8.0),
            Herb("unidentified_irit", "irit_leaf", 40, 8.8),
            Herb("unidentified_avantoe", "avantoe", 48, 10.0),
            Herb("unidentified_kwuarm", "kwuarm", 54, 11.3),
            Herb("unidentified_snapdragon", "snapdragon", 59, 11.8),
            Herb("unidentified_cadantine", "cadantine", 65, 12.5),
            Herb("unidentified_lantadyme", "lantadyme", 67, 13.1),
            Herb("unidentified_dwarf_weed", "dwarf_weed", 70, 13.8),
            Herb("unidentified_torstol", "torstol", 75, 15.0),
            // Wiki "Huasca": 58, 11.8 xp.
            Herb("unidentified_huasca", "huasca", 58, 11.8),
        )

    val unfinished: List<Unfinished> =
        listOf(
            Unfinished("guam_leaf", "guamvial", 3),
            Unfinished("marentill", "marrentillvial", 5),
            Unfinished("tarromin", "tarrominvial", 12),
            Unfinished("harralander", "harralandervial", 22),
            Unfinished("ranarr_weed", "ranarrvial", 30),
            Unfinished("toadflax", "toadflaxvial", 34),
            Unfinished("irit_leaf", "iritvial", 45),
            Unfinished("avantoe", "avantoevial", 50),
            // PR2 (Wiki: unfinished potion level = its first potion's level).
            Unfinished("kwuarm", "kwuarmvial", 55),
            Unfinished("snapdragon", "snapdragonvial", 63),
            Unfinished("cadantine", "cadantinevial", 66),
            Unfinished("lantadyme", "lantadymevial", 69),
            Unfinished("dwarf_weed", "dwarfweedvial", 72),
            Unfinished("torstol", "torstolvial", 78),
            // Venom batch (Wiki "Antidote+" / "Antidote++"): coconut milk, not water.
            Unfinished("toadflax", "unfinished_antidote+", 68, "vial_coconut_milk"),
            Unfinished("irit_leaf", "unfinished_antidote++", 79, "vial_coconut_milk"),
            // Zogre Flesh Eaters (Wiki "Relicym's balm"): rogue's purse unfinished potion.
            Unfinished("rogues_purse", "rogues_purse_sol", 8),
            // Fairytale II (Wiki "Magic essence (unf)"): star flower + vial of water, 57, no xp.
            Unfinished("fairytale2_flower_herbs", "fairytale2_starflowervial", 57),
            // New potions batch (Wiki unfinished potion pages; no xp).
            Unfinished("huasca", "huascavial", 58),
            Unfinished("coral_pillar", "pillarvial", 62),
            Unfinished("cadantine", "cadantine_bloodvial", 80, "vial_blood"),
            Unfinished("cactus_spine", "unfinished_weapon_poison+", 73, "vial_coconut_milk"),
            Unfinished("nightshade", "unfinished_weapon_poison++", 82, "vial_coconut_milk"),
        )

    val potions: List<Potion> =
        listOf(
            // Wiki "Relicym's balm": 8 Herblore, 40 xp; needs Sithik's cure (Zogre Flesh Eaters).
            Potion("Relicym's balm", "rogues_purse_sol", "snake_weed", RELICYMS_BALM, 8, 40.0),
            Potion("Attack potion", "guamvial", "eye_of_newt", "3dose1attack", 3, 25.0),
            Potion(
                "Antipoison",
                "marrentillvial",
                "unicorn_horn_dust",
                "3doseantipoison",
                5,
                37.5,
            ),
            Potion("Strength potion", "tarrominvial", "limpwurt_root", "3dose1strength", 12, 50.0),
            Potion(
                "Restore potion",
                "harralandervial",
                "red_spiders_eggs",
                "3dosestatrestore",
                22,
                62.5,
            ),
            Potion("Energy potion", "harralandervial", "chocolate_dust", "3dose1energy", 26, 67.5),
            Potion("Defence potion", "ranarrvial", "white_berries", "3dose1defense", 30, 75.0),
            Potion("Agility potion", "toadflaxvial", "toads_legs", "3dose1agility", 34, 80.0),
            Potion(
                "Combat potion",
                "harralandervial",
                "ground_desert_goat_horn",
                "3dosecombat",
                36,
                84.0,
            ),
            Potion("Prayer potion", "ranarrvial", "snape_grass", "3doseprayerrestore", 38, 87.5),
            Potion("Super attack", "iritvial", "eye_of_newt", "3dose2attack", 45, 100.0),
            Potion(
                "Superantipoison",
                "iritvial",
                "unicorn_horn_dust",
                "3dose2antipoison",
                48,
                106.3,
            ),
            Potion("Fishing potion", "avantoevial", "snape_grass", "3dosefisherspotion", 50, 112.5),
            Potion("Super energy", "avantoevial", "mortmyremushroom", "3dose2energy", 52, 117.5),
            // PR2 (OSRS Wiki Herblore). Antifire (69) comes from world's quest branch.
            Potion("Super strength", "kwuarmvial", "limpwurt_root", "3dose2strength", 55, 125.0),
            Potion("Super restore", "snapdragonvial", "red_spiders_eggs", "3dose2restore", 63, 142.5),
            Potion("Super defence", "cadantinevial", "white_berries", "3dose2defense", 66, 150.0),
            Potion(
                "Antifire potion",
                "lantadymevial",
                "dragon_scale_dust",
                "3dose1antidragon",
                69,
                157.5,
            ),
            Potion("Ranging potion", "dwarfweedvial", "wine_of_zamorak", "3doserangerspotion", 72, 162.5),
            Potion("Magic potion", "lantadymevial", "cactus_potato", "3dose1magic", 76, 172.5),
            Potion("Zamorak brew", "torstolvial", "jangerberries", "3dosepotionofzamorak", 78, 175.0),
            Potion("Saradomin brew", "toadflaxvial", "crushed_bird_nest", "3dosepotionofsaradomin", 81, 180.0),
            // Venom batch (Wiki): antidotes make four doses. Anti-venoms: HerbloreMixes.
            Potion("Antidote+", "unfinished_antidote+", "yew_roots", "antidote+4", 68, 155.0),
            Potion("Antidote++", "unfinished_antidote++", "magic_roots", "antidote++4", 79, 177.5),
            // Fairytale II (Wiki "Magic essence"): + gorak claw powder, 57, 130 xp, 3 doses.
            Potion(
                "Magic essence",
                "fairytale2_starflowervial",
                "fairytale2_ground_gorak_claws",
                "3dosemagicess",
                57,
                130.0,
            ),
            // New potions batch (OSRS Wiki potion pages, Creation sections).
            Potion("Compost potion", "harralandervial", "fossil_volcanic_ash", "supercompost_potion_3", 22, 60.0),
            Potion("Hunter potion", "avantoevial", "huntingbeast_sabreteeth_dust", "3dosehunting", 53, 120.0),
            Potion("Prayer regeneration potion", "huascavial", "aldarium", "3dose1prayer_regeneration", 58, 132.0),
            Potion("Weapon poison", "kwuarmvial", "dragon_scale_dust", "weapon_poison", 60, 137.5),
            Potion("Super fishing potion", "pillarvial", "haddock_eye", "3dose2fisherspotion", 62, 140.5),
            Potion("Weapon poison(+)", "unfinished_weapon_poison+", "red_spiders_eggs", "weapon_poison+", 73, 190.0),
            Potion("Bastion potion", "cadantine_bloodvial", "wine_of_zamorak", "3dosebastion", 80, 155.0),
            Potion("Battlemage potion", "cadantine_bloodvial", "cactus_potato", "3dosebattlemage", 80, 155.0),
            Potion("Weapon poison(++)", "unfinished_weapon_poison++", "poisonivy_berries", "weapon_poison++", 82, 190.0),
            // Antifire(4) / extended antifire(4) + crushed superior dragon bones (4 doses out).
            Potion("Super antifire potion", "4dose1antidragon", "crushed_dragon_bones", "4dose3antidragon", 92, 130.0),
            Potion("Extended super antifire", "4dose2antidragon", "crushed_dragon_bones", "4dose4antidragon", 98, 180.0),
        )

    /** Pestle and mortar on [source] grinds it into [amount] [product] (lava scales: [lavaShardRolls]). */
    class Grind(val source: String, val product: String, val amount: Int = 1)

    val grinds: List<Grind> =
        listOf(
            Grind("unicorn_horn", "unicorn_horn_dust"),
            Grind("blue_dragon_scale", "dragon_scale_dust"),
            Grind("chocolate_bar", "chocolate_dust"),
            Grind("desert_goat_horn", "ground_desert_goat_horn"),
            Grind("bird_nest_empty", "crushed_bird_nest"), // Saradomin brew secondary
            Grind("fairytale2_gorak_claws", "fairytale2_ground_gorak_claws"), // Magic essence
            Grind("huntingbeast_sabreteeth", "huntingbeast_sabreteeth_dust"), // Hunter potion
            Grind("dragon_bones_superior", "crushed_dragon_bones"), // Super antifire
            // Wiki "Crystal dust": a crystal shard grinds into 10 crystal dust, no xp (divine potions).
            // The number entered is ground at once (Herblore.grindShards). Needs Song of the Elves
            // (Wiki), locked until that quest is built (HerbloreQuestHooks).
            Grind(CRYSTAL_SHARD, CRYSTAL_DUST, amount = 10),
            // Wiki "Lava scale shard": 3-6 shards a scale, by three Herblore rolls ([lavaShardRolls]), no xp;
            // auto-crushes every scale carried (Herblore.crushScales).
            Grind(LAVA_SCALE, LAVA_SHARD),
        )

    const val CRYSTAL_SHARD = "prif_crystal_shard"
    const val LAVA_SCALE = "lava_scale"

    /**
     * Wiki Module:Lava shard chart: a ground lava scale gives 3 shards plus one for each of three
     * Herblore rolls (low/high out of 256) that hits; the Hard Wilderness Diary gives 50% more,
     * rounded down (Wiki "Lava scale shard": 4, 6, 7 or 9).
     */
    val lavaShardRolls: List<Pair<Int, Int>> = listOf(101 to 301, 58 to 251, -14 to 254)
    const val LAVA_SHARD_BASE = 3

    /**
     * Dose mixes (no make-x): [secondary] used on a potion of n doses ([from], 4 doses first)
     * makes the [to] potion of n doses for `xp[4 - n]`. [perDose]: n secondaries are used, else
     * one. [zogre]: needs Zogre Flesh Eaters (Sanfew serum, QuestGates toggle).
     */
    class DoseMix(
        val name: String,
        val from: List<String>,
        val secondary: String,
        val to: List<String>,
        val level: Int,
        val xp: List<Double>,
        val perDose: Boolean,
        val zogre: Boolean = false,
    )

    /** xp for doses 4..1 at [perDose] xp a dose. */
    private fun perDoseXp(perDose: Double) = (4 downTo 1).map { it * perDose }

    private fun divine(name: String, from: String, to: String, level: Int) =
        DoseMix(name, doses(from), CRYSTAL_DUST, doses(to), level, perDoseXp(0.5), perDose = true)

    val doseMixes: List<DoseMix> =
        listOf(
            // Wiki "Extended antifire": n lava scale shards on antifire(n), 84, 27.5 xp a dose.
            DoseMix("extended antifire", doses("1antidragon"), LAVA_SHARD, doses("2antidragon"), 84, perDoseXp(27.5), perDose = true),
            // Wiki "Extended super antifire": n shards on super antifire(n), 98, 40 xp a dose.
            DoseMix("extended super antifire", doses("3antidragon"), LAVA_SHARD, doses("4antidragon"), 98, perDoseXp(40.0), perDose = true),
            // Wiki "Sanfew serum": three steps, one ingredient each, xp by doses (4, 3, 2, 1).
            DoseMix(
                "mixture - step 1",
                doses("2restore"),
                "unicorn_horn_dust",
                (4 downTo 1).map { "sanfew_salve_step_1_${it}_dose" },
                65,
                listOf(57.0, 47.5, 38.0, 28.5),
                perDose = false,
                zogre = true,
            ),
            DoseMix(
                "mixture - step 2",
                (4 downTo 1).map { "sanfew_salve_step_1_${it}_dose" },
                "snake_weed",
                (4 downTo 1).map { "sanfew_salve_step_2_${it}_dose" },
                65,
                listOf(63.0, 52.5, 42.0, 31.5),
                perDose = false,
                zogre = true,
            ),
            DoseMix(
                "sanfew serum",
                (4 downTo 1).map { "sanfew_salve_step_2_${it}_dose" },
                "nail_beast_nail",
                (4 downTo 1).map { "sanfew_salve_${it}_dose" },
                65,
                listOf(72.0, 60.0, 48.0, 36.0),
                perDose = false,
                zogre = true,
            ),
            // Wiki divine potion pages: n crystal dust on the potion(n), 0.5 xp a dose.
            divine("divine super attack potion", "2attack", "divineattack", 70),
            divine("divine super strength potion", "2strength", "divinestrength", 70),
            divine("divine super defence potion", "2defense", "divinedefence", 70),
            divine("divine ranging potion", "rangerspotion", "divinerange", 74),
            divine("divine magic potion", "1magic", "divinemagic", 78),
            divine("divine bastion potion", "bastion", "divinebastion", 86),
            divine("divine battlemage potion", "battlemage", "divinebattlemage", 86),
            divine("divine super combat potion", "2combat", "divinecombat", 97),
        )

    const val PESTLE = "pestle_and_mortar"

    /** What a dose does when drunk (Wiki values). */
    sealed class Effect {
        /** Boost each stat by `constant + percent%` of its base level. */
        data class Boost(val stats: List<String>, val constant: Int, val percent: Int) : Effect()

        /** Restore each stat by `constant + percent%` of its base, up to the base level. */
        data class Restore(val stats: List<String>, val constant: Int, val percent: Int) :
            Effect()

        /** Restore run energy by [percent]% of the maximum. */
        data class Energy(val percent: Int) : Effect()

        /** Stamina potion: see [Stamina] (with an [Energy] restore via [Multi]). */
        object Stamina : Effect()

        /** Antipoisons: cure poison and grant immunity for [immunityTicks] (Wiki durations). */
        data class Cure(val immunityTicks: Int) : Effect()

        /**
         * Anti-venoms: cure venom and poison, venom immunity for [venomImmunityTicks] plus ~11.4
         * minutes more poison immunity (see `cureVenom`).
         */
        data class CureVenom(val venomImmunityTicks: Int) : Effect()

        /**
         * Antifires: dragonfire protection for [minutes] (Wiki durations), counted in the cache
         * varbits `antifire_potion` / `super_antifire_potion` (see Antifire.kt).
         */
        data class Antifire(val superPotion: Boolean, val minutes: Int) : Effect()

        /** Lower each stat by `constant + percent%` (brews). */
        data class Drain(val stats: List<String>, val constant: Int, val percent: Int) : Effect()

        /**
         * Relicym's balm: [periods] fewer 30-tick disease periods (cache varp `disease`, which Zogre
         * Flesh Eaters' disease counts down; 10 per dose, so three doses cure a zogre's).
         */
        data class CureDisease(val periods: Int) : Effect()

        /**
         * Divine potions (Wiki): the [boosts], held for [ticks] (5 minutes: the boosted stats don't
         * drain below the boost, then drop to base), for 10 Hitpoints. [timer]: the potion's cache
         * client timer varbit, set to [ticks]. See Divine.kt.
         */
        data class Divine(val boosts: List<Boost>, val timer: String, val ticks: Int = 500) : Effect()

        /** Prayer regeneration (Wiki): 1 Prayer point every [interval] ticks, [restores] times. */
        data class PrayerRegen(val restores: Int, val interval: Int) : Effect()

        /** Several effects at once (brews). */
        data class Multi(val effects: List<Effect>) : Effect()
    }

    class Drink(
        val name: String,
        val doses: List<String>,
        val effect: Effect,
        /** Chat message on each sip (default "You drink some of your <name>."). */
        val message: String? = null,
        /** What the last dose leaves: [VIAL], or null for nothing (the Gauntlet's egniol potion). */
        val empty: String? = HerbloreData.VIAL,
    )

    private fun doses(suffix: String) = (4 downTo 1).map { "${it}dose$suffix" }

    /** `antidote+4` .. `antidote+1` style dose names. */
    private fun named(prefix: String) = (4 downTo 1).map { "$prefix$it" }

    private val restoreStats = listOf("attack", "strength", "defence", "ranged", "magic")

    /** Every skill but Hitpoints (Sanfew serum). */
    private val allButHitpoints =
        restoreStats +
            listOf(
                "prayer", "cooking", "woodcutting", "fletching", "fishing", "firemaking", "crafting",
                "smithing", "mining", "herblore", "agility", "thieving", "slayer", "farming",
                "runecrafting", "hunter", "construction",
            )

    private val superAttack = Effect.Boost(listOf("attack"), 5, 15)
    private val superStrength = Effect.Boost(listOf("strength"), 5, 15)
    private val superDefence = Effect.Boost(listOf("defence"), 5, 15)
    private val ranging = Effect.Boost(listOf("ranged"), 4, 10)
    private val magicBoost = Effect.Boost(listOf("magic"), 4, 0)

    private val potionDrinks: List<Drink> =
        listOf(
            Drink("attack potion", doses("1attack"), Effect.Boost(listOf("attack"), 3, 10)),
            Drink(
                "strength potion",
                listOf("strength4") + (3 downTo 1).map { "${it}dose1strength" },
                Effect.Boost(listOf("strength"), 3, 10),
            ),
            Drink("defence potion", doses("1defense"), Effect.Boost(listOf("defence"), 3, 10)),
            Drink("super attack", doses("2attack"), Effect.Boost(listOf("attack"), 5, 15)),
            Drink("super strength", doses("2strength"), Effect.Boost(listOf("strength"), 5, 15)),
            Drink("super defence", doses("2defense"), Effect.Boost(listOf("defence"), 5, 15)),
            Drink(
                "combat potion",
                doses("combat"),
                Effect.Boost(listOf("attack", "strength"), 3, 10),
            ),
            Drink("agility potion", doses("1agility"), Effect.Boost(listOf("agility"), 3, 0)),
            Drink("fishing potion", doses("fisherspotion"), Effect.Boost(listOf("fishing"), 3, 0)),
            // Wiki "Magic essence": Magic +3.
            Drink("magic essence", doses("magicess"), Effect.Boost(listOf("magic"), 3, 0)),
            Drink("restore potion", doses("statrestore"), Effect.Restore(restoreStats, 10, 30)),
            Drink(
                "super restore",
                doses("2restore"),
                Effect.Restore(restoreStats + "prayer", 8, 25),
            ),
            Drink(
                "prayer potion",
                doses("prayerrestore"),
                Effect.Restore(listOf("prayer"), 7, 25),
            ),
            Drink("energy potion", doses("1energy"), Effect.Energy(10)),
            Drink("super energy", doses("2energy"), Effect.Energy(20)),
            // Batch B (Wiki): super combat = super attack/strength/defence; stamina = 20% + effect.
            Drink(
                "super combat potion",
                doses("2combat"),
                Effect.Boost(listOf("attack", "strength", "defence"), 5, 15),
            ),
            Drink(
                "stamina potion",
                (4 downTo 1).map { "${it}dosestamina" },
                Effect.Multi(listOf(Effect.Energy(20), Effect.Stamina)),
            ),
            // PR2 (OSRS Wiki potion pages).
            Drink("ranging potion", doses("rangerspotion"), Effect.Boost(listOf("ranged"), 4, 10)),
            Drink("magic potion", doses("1magic"), Effect.Boost(listOf("magic"), 4, 0)),
            Drink(
                "Saradomin brew",
                doses("potionofsaradomin"),
                Effect.Multi(
                    listOf(
                        Effect.Boost(listOf("hitpoints"), 2, 15),
                        Effect.Boost(listOf("defence"), 2, 20),
                        Effect.Drain(listOf("attack", "strength", "ranged", "magic"), 2, 10),
                    )
                ),
            ),
            Drink(
                "Zamorak brew",
                doses("potionofzamorak"),
                Effect.Multi(
                    listOf(
                        Effect.Boost(listOf("attack"), 2, 20),
                        Effect.Boost(listOf("strength"), 2, 12),
                        Effect.Drain(listOf("defence"), 2, 10),
                        // OSRS also deals 12% of current Hitpoints as damage; left out here
                        // (a stat drain could take Hitpoints to 0 without the death flow).
                        Effect.Restore(listOf("prayer"), 0, 10),
                    )
                ),
            ),
            Drink("antipoison", doses("antipoison"), Effect.Cure(immunityTicks = 150)),
            Drink("superantipoison", doses("2antipoison"), Effect.Cure(immunityTicks = 600)),
            // Venom batch (Wiki potion pages; 30-tick periods). Antidote++'s 12 minutes (40
            // periods) also gives 18-36 s venom immunity through the shared encoding.
            Drink("antidote+", named("antidote+"), Effect.Cure(immunityTicks = 900)),
            Drink("antidote++", named("antidote++"), Effect.Cure(immunityTicks = 1200)),
            // Anti-venom 36-54 s (12 min poison), anti-venom+ 216 s (15 min), extended 378 s (17.7).
            Drink("anti-venom", named("antivenom"), Effect.CureVenom(venomImmunityTicks = 90)),
            Drink("anti-venom+", named("antivenom+"), Effect.CureVenom(venomImmunityTicks = 360)),
            Drink(
                "extended anti-venom+",
                named("extended_antivenom+"),
                Effect.CureVenom(venomImmunityTicks = 630),
            ),
            Drink("antifire potion", doses("1antidragon"), Effect.Antifire(false, 6)),
            Drink("extended antifire", doses("2antidragon"), Effect.Antifire(false, 12)),
            Drink("super antifire potion", doses("3antidragon"), Effect.Antifire(true, 3)),
            Drink("extended super antifire", doses("4antidragon"), Effect.Antifire(true, 6)),
            Drink("relicym's balm", named("relicyms_balm"), Effect.CureDisease(10)),
            // New potions batch (OSRS Wiki potion pages).
            Drink("hunter potion", doses("hunting"), Effect.Boost(listOf("hunter"), 3, 0)),
            Drink("super fishing potion", doses("2fisherspotion"), Effect.Boost(listOf("fishing"), 6, 0)),
            // Bastion: ranging + super defence; battlemage: magic + super defence.
            Drink("bastion potion", doses("bastion"), Effect.Multi(listOf(ranging, superDefence))),
            Drink("battlemage potion", doses("battlemage"), Effect.Multi(listOf(magicBoost, superDefence))),
            // Sanfew serum: 4 + 30% in every skill but Hitpoints, superantipoison's 6 minutes, and
            // cures disease (the Wiki's 15 minutes' disease immunity isn't modelled).
            Drink(
                "Sanfew serum",
                (4 downTo 1).map { "sanfew_salve_${it}_dose" },
                Effect.Multi(
                    listOf(
                        Effect.Restore(allButHitpoints, 4, 30),
                        Effect.Cure(immunityTicks = 600),
                        Effect.CureDisease(Int.MAX_VALUE),
                    )
                ),
            ),
            // Prayer regeneration: 1 point every 12 ticks for 8 minutes, 66 in all.
            Drink("prayer regeneration potion", doses("1prayer_regeneration"), Effect.PrayerRegen(66, 12)),
            // Wiki "Egniol potion" (the Gauntlet's): prayer floor(Prayer / 4) + 7, 40% run energy, and a stamina
            // potion's effect. What the last dose leaves isn't on the Wiki: nothing (Authored), so no vial leaves the
            // Gauntlet.
            Drink(
                "egniol potion",
                (4 downTo 1).map { "gauntlet_potion_$it" },
                Effect.Multi(listOf(Effect.Restore(listOf("prayer"), 7, 25), Effect.Energy(40), Effect.Stamina)),
                empty = null,
            ),
            // Timer varbits: the potion's own buff (cache struct_3094..3101, param_1281 = its obj).
            Drink(
                "divine super attack potion",
                doses("divineattack"),
                Effect.Divine(listOf(superAttack), "divineattack_potion_time"),
            ),
            Drink(
                "divine super strength potion",
                doses("divinestrength"),
                Effect.Divine(listOf(superStrength), "divinestrength_potion_time"),
            ),
            Drink(
                "divine super defence potion",
                doses("divinedefence"),
                Effect.Divine(listOf(superDefence), "divinedefence_potion_time"),
            ),
            Drink("divine ranging potion", doses("divinerange"), Effect.Divine(listOf(ranging), "divinerange_potion_time")),
            Drink("divine magic potion", doses("divinemagic"), Effect.Divine(listOf(magicBoost), "divinemagic_potion_time")),
            Drink(
                "divine super combat potion",
                doses("divinecombat"),
                Effect.Divine(listOf(superAttack, superStrength, superDefence), "divinecombat_potion_time"),
            ),
            Drink(
                "divine bastion potion",
                doses("divinebastion"),
                Effect.Divine(listOf(ranging, superDefence), "divinebastion_potion_time"),
            ),
            Drink(
                "divine battlemage potion",
                doses("divinebattlemage"),
                Effect.Divine(listOf(magicBoost, superDefence), "divinebattlemage_potion_time"),
            ),
        )

    /**
     * Barbarian mixes (OSRS Wiki Barbarian Training, Herblore table): a two-dose [potion] plus
     * roe or caviar ([caviarOnly]: caviar only) makes [mix2]. Each dose has the potion's effect
     * ([effect], or the potion's own drink) and heals [heal] Hitpoints. Needs Otto's herblore
     * lesson: the attack mix once taught, every mix once he has taken the attack mix.
     */
    class BarbarianMix(
        val name: String,
        val potion: String,
        val mix2: String,
        val mix1: String,
        val level: Int,
        val xp: Double,
        val heal: Int,
        val caviarOnly: Boolean,
        val effect: Effect? = null,
    )

    private fun mix(
        name: String,
        potion: String,
        suffix: String,
        level: Int,
        xp: Double,
        heal: Int,
        caviarOnly: Boolean = true,
        effect: Effect? = null,
    ) =
        BarbarianMix(
            name,
            potion,
            "brutal_2dose$suffix",
            "brutal_1dose$suffix",
            level,
            xp,
            heal,
            caviarOnly,
            effect,
        )

    val mixes: List<BarbarianMix> =
        listOf(
            mix("attack mix", "2dose1attack", "1attack", 4, 8.0, 3, caviarOnly = false),
            mix("antipoison mix", "2doseantipoison", "antipoison", 6, 12.0, 3, caviarOnly = false),
            // Relicym's mix: the balm's disease cure (its drink) plus the heal.
            BarbarianMix(
                "relicym's mix",
                "relicyms_balm2",
                "brutal_relicyms_balm2",
                "brutal_relicyms_balm1",
                9,
                14.0,
                3,
                caviarOnly = false,
            ),
            mix("strength mix", "2dose1strength", "1strength", 14, 17.0, 3, caviarOnly = false),
            mix("restore mix", "2dosestatrestore", "statrestore", 24, 21.0, 3, caviarOnly = false),
            mix("energy mix", "2dose1energy", "1energy", 29, 23.0, 3),
            mix("defence mix", "2dose1defense", "1defense", 33, 25.0, 6),
            mix("agility mix", "2dose1agility", "1agility", 37, 27.0, 6),
            mix("combat mix", "2dosecombat", "combat", 40, 28.0, 3),
            mix("prayer mix", "2doseprayerrestore", "prayerrestore", 42, 29.0, 6),
            mix("superattack mix", "2dose2attack", "2attack", 47, 33.0, 6),
            mix("anti-poison supermix", "2dose2antipoison", "2antipoison", 51, 35.0, 6),
            mix("fishing mix", "2dosefisherspotion", "fisherspotion", 53, 38.0, 6),
            mix("super energy mix", "2dose2energy", "2energy", 56, 39.0, 6),
            // Wiki Hunting mix: Hunter +3.
            mix(
                "hunting mix",
                "2dosehunting",
                "1hunting",
                58,
                40.0,
                6,
                effect = Effect.Boost(listOf("hunter"), 3, 0),
            ),
            mix("super str. mix", "2dose2strength", "2strength", 59, 42.0, 6),
            // Wiki Magic essence mix: Magic +3.
            mix(
                "magic essence mix",
                "2dosemagicess",
                "magicess",
                61,
                43.0,
                6,
                effect = Effect.Boost(listOf("magic"), 3, 0),
            ),
            mix("super restore mix", "2dose2restore", "2restore", 67, 48.0, 6),
            mix("super def. mix", "2dose2defense", "2defense", 71, 50.0, 6),
            // Wiki Antidote+ mix: cures poison, 9 minutes' immunity.
            BarbarianMix(
                "antidote+ mix",
                "antidote+2",
                "brutal_antidote+2",
                "brutal_antidote+1",
                74,
                52.0,
                6,
                caviarOnly = true,
                effect = Effect.Cure(immunityTicks = 900),
            ),
            mix("antifire mix", "2dose1antidragon", "1antidragon", 75, 53.0, 6),
            mix("ranging mix", "2doserangerspotion", "rangerspotion", 80, 54.0, 6),
            mix("magic mix", "2dose1magic", "1magic", 83, 57.0, 6),
            // Wiki Zamorak mix: no direct heal (it deals floor((HP-1)/8) then heals 6); the brew's
            // own damage is left out here, so the mix gives the brew effect only.
            mix("zamorak mix", "2dosepotionofzamorak", "potionofzamorak", 85, 58.0, 0),
            mix("stamina mix", "2dosestamina", "stamina", 86, 60.0, 6),
            mix("extended antifire mix", "2dose2antidragon", "2antidragon", 91, 61.0, 6),
            // Wiki Ancient mix: Magic +2 +5%, Prayer +2 +10%, Attack/Strength/Defence -2 -10%.
            mix(
                "ancient mix",
                "2doseancientbrew",
                "ancientbrew",
                92,
                63.0,
                6,
                effect =
                    Effect.Multi(
                        listOf(
                            Effect.Boost(listOf("magic"), 2, 5),
                            Effect.Restore(listOf("prayer"), 2, 10),
                            Effect.Drain(listOf("attack", "strength", "defence"), 2, 10),
                        )
                    ),
            ),
            mix("super antifire mix", "2dose3antidragon", "3antidragon", 98, 70.0, 6),
            mix("extended super antifire mix", "2dose4antidragon", "4antidragon", 99, 78.0, 6),
        )

    private fun mixDrink(mix: BarbarianMix): Drink {
        val base =
            mix.effect
                ?: potionDrinks.firstOrNull { mix.potion in it.doses }?.effect
                ?: error("Barbarian mix ${mix.name}: no drink for ${mix.potion}")
        val heal = Effect.Restore(listOf("hitpoints"), mix.heal, 0)
        val effect = if (mix.heal > 0) Effect.Multi(listOf(base, heal)) else base
        // Wiki Attack mix: "You drink the lumpy potion".
        return Drink(mix.name, listOf(mix.mix2, mix.mix1), effect, "You drink the lumpy potion.")
    }

    val drinks: List<Drink> = potionDrinks + mixes.map { mixDrink(it) }

    const val ROE = "brut_roe"
    const val CAVIAR = "brut_caviar"

    /** Water sources (by loc name) that fill vials. */
    val waterSources: Set<String> = setOf("sink", "fountain", "well", "water pump", "waterpump")

    const val RELICYMS_BALM = "relicyms_balm3"

    const val CRYSTAL_DUST = "prif_crystal_shard_crushed"
    const val LAVA_SHARD = "lava_shard"

    const val VIAL = "vial_empty"
    const val VIAL_WATER = "vial_water"
}
