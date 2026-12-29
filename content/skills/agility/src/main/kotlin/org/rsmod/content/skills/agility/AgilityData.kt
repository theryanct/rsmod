package org.rsmod.content.skills.agility

/** Agility courses and shortcuts from the hand-authored `agility.tsv` resource (see its header). */
internal object AgilityData {
    /** A coordinate where `null` x/z means "keep the player's current value". */
    class Target(val x: Int?, val z: Int?, val level: Int)

    class Course(
        val key: String,
        val title: String,
        val lapBonusXp: Double,
        val markChance: Int,
        val markSpawn: Target?,
    )

    class Obstacle(
        val course: String,
        val step: Int,
        val locs: List<String>,
        val level: Int,
        val xp: Double,
        val climb: Boolean,
        val anim: String,
        val ticks: Int,
        val end: Target,
        val start: Target?,
    )

    class Shortcut(
        val locs: List<String>,
        val level: Int,
        val xp: Double,
        val anim: String,
        val ticks: Int,
        val sideA: Target,
        val sideB: Target,
        /** Quest completion the Wiki requires, or null. */
        val quest: QuestGate? = null,
        /** The Wiki's failure chance, damage and fall tile, or null (never fails). */
        val failure: Failure? = null,
        /** Items the Wiki requires (agility.tsv column 13), or null for none. */
        val items: Items? = null,
        /** Other skills' levels the Wiki requires (column 14): stat name -> level. */
        val skills: Map<String, Int> = emptyMap(),
        /**
         * The level from side B back to side A when the Wiki gives each direction its own (column 3
         * written `<A to B>/<B to A>`), or null when [level] holds both ways.
         */
        val levelBack: Int? = null,
    )

    /**
     * agility.tsv column 13: `+`-joined `worn:<obj>`, `worn:category:<category>` (one worn obj of
     * that category) or `inv:<obj>` (carried in the inventory), `-` for none.
     */
    class Items(val worn: List<String>, val wornCategories: List<String>, val carried: List<String>)

    private fun items(text: String?): Items? {
        if (text == null || text == "-" || text.isBlank()) {
            return null
        }
        val worn = ArrayList<String>()
        val categories = ArrayList<String>()
        val carried = ArrayList<String>()
        for (token in text.split('+')) {
            val (kind, name) = token.split(':', limit = 2)
            when {
                kind == "worn" && name.startsWith(CATEGORY) ->
                    categories += name.removePrefix(CATEGORY)
                kind == "worn" -> worn += name
                kind == "inv" -> carried += name
                else -> error("Bad shortcut item: $token")
            }
        }
        return Items(worn, categories, carried)
    }

    /** agility.tsv column 14: `+`-joined `<stat>=<level>` (strength, ranged), `-` for none. */
    private fun skills(text: String?): Map<String, Int> {
        if (text == null || text == "-" || text.isBlank()) {
            return emptyMap()
        }
        return text.split('+').associate { token ->
            val (stat, level) = token.split('=')
            require(stat in OTHER_SKILLS) { "Unknown shortcut skill: $token" }
            stat to level.toInt()
        }
    }

    private const val CATEGORY = "category:"

    /** Other skills column 14 may name (Wiki "Mith grapple": Ranged and Strength). */
    val OTHER_SKILLS = setOf("strength", "ranged")

    /**
     * agility.tsv columns 10-12. Chance: `<low>/<high>` (Wiki "Skilling success chart" low / high
     * out of 256, rolled by statRandom on Agility) or `<n>%` (a flat fail chance the Wiki states).
     */
    class Failure(
        val low: Int,
        val high: Int,
        val flatPercent: Int?,
        val minDamage: Int,
        val maxDamage: Int,
        /** Where a fail lands the player, or null to stay on the take-off side. */
        val landing: Target?,
    )

    private fun failure(chance: String?, damage: String?, landing: String?): Failure? {
        if (chance == null || chance == "-" || chance.isBlank()) {
            return null
        }
        val dmg = checkNotNull(damage) { "Shortcut failure without damage: $chance" }.split('-')
        val flat = chance.removeSuffix("%").takeIf { chance.endsWith('%') }?.toInt()
        val (low, high) = if (flat != null) listOf(0, 0) else chance.split('/').map { it.toInt() }
        val fall = landing?.let { target(it) }
        return Failure(low, high, flat, dmg[0].toInt(), dmg.last().toInt(), fall)
    }

    /** `varp:<name>>=<value>:<quest>` or `varbit:<name>>=<value>:<quest>` (agility.tsv column 9). */
    class QuestGate(val varbit: Boolean, val name: String, val complete: Int, val quest: String)

    private fun gate(text: String?): QuestGate? {
        if (text == null || text == "-" || text.isBlank()) {
            return null
        }
        val (kind, rest) = text.split(':', limit = 2)
        val (cond, quest) = rest.split(':', limit = 2)
        val (name, value) = cond.split(">=")
        require(kind == "varp" || kind == "varbit") { "Bad shortcut quest gate: $text" }
        return QuestGate(kind == "varbit", name, value.toInt(), quest)
    }

    private class Parsed(
        val courses: List<Course>,
        val obstacles: List<Obstacle>,
        val shortcuts: List<Shortcut>,
    )

    private val parsed: Parsed by lazy { load() }

    val courses: List<Course>
        get() = parsed.courses

    val obstacles: List<Obstacle>
        get() = parsed.obstacles

    val shortcuts: List<Shortcut>
        get() = parsed.shortcuts

    private fun target(text: String): Target? {
        if (text == "-") {
            return null
        }
        val p = text.split(',')
        return Target(p[0].toIntOrNull(), p[1].toIntOrNull(), p[2].toInt())
    }

    private fun load(): Parsed {
        val input =
            AgilityData::class.java.getResourceAsStream("agility.tsv")
                ?: error("Agility resource not found: agility.tsv")
        val lines = input.bufferedReader().use { it.readLines() }
        val courses = ArrayList<Course>()
        val obstacles = ArrayList<Obstacle>()
        val shortcuts = ArrayList<Shortcut>()
        for (raw in lines) {
            val line = raw.trimEnd()
            if (line.isBlank() || line.startsWith("#")) {
                continue
            }
            val p = line.split('\t')
            when (p[0]) {
                "course" ->
                    courses.add(Course(p[1], p[2], p[3].toDouble(), p[4].toInt(), target(p[5])))
                "obstacle" ->
                    obstacles.add(
                        Obstacle(
                            course = p[1],
                            step = p[2].toInt(),
                            locs = p[3].split(','),
                            level = p[4].toInt(),
                            xp = p[5].toDouble(),
                            climb = p[6] == "climb",
                            anim = p[7],
                            ticks = p[8].toInt(),
                            end = checkNotNull(target(p[9])) { "Obstacle without end: $raw" },
                            start = target(p[10]),
                        )
                    )
                "shortcut" ->
                    shortcuts.add(
                        Shortcut(
                            locs = p[1].split(','),
                            level = p[2].substringBefore('/').toInt(),
                            levelBack = p[2].substringAfter('/', "").takeIf { it.isNotEmpty() }?.toInt(),
                            xp = p[3].toDouble(),
                            anim = p[4],
                            ticks = p[5].toInt(),
                            sideA = checkNotNull(target(p[6])),
                            sideB = checkNotNull(target(p[7])),
                            quest = gate(p.getOrNull(8)),
                            failure = failure(p.getOrNull(9), p.getOrNull(10), p.getOrNull(11)),
                            items = items(p.getOrNull(12)),
                            skills = skills(p.getOrNull(13)),
                        )
                    )
                else -> error("Unknown agility line: $raw")
            }
        }
        return Parsed(courses, obstacles, shortcuts)
    }
}
