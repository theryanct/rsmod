package org.rsmod.api.config.npc

/**
 * The OSRS Wiki's per-form monster attributes (`npc_attributes.tsv`: Infobox Monster `attribute`),
 * keyed by npc internal name. A startup table instead of npc type params, so no cache type is
 * edited (the poison-immunity pattern). Readers OR it with the cache's own params (draconic,
 * kalphite, golem come from the cache; demon, undead, leafy, rat, shade, xerician, fiery only from here).
 */
public object NpcAttributeTable {
    public const val DEMON: String = "demon"
    public const val UNDEAD: String = "undead"
    public const val LEAFY: String = "leafy"
    public const val RAT: String = "rat"
    public const val SHADE: String = "shade"
    public const val XERICIAN: String = "xerician"
    public const val DRAGON: String = "dragon"
    public const val KALPHITE: String = "kalphite"
    /** Melee can't hit it, except halberds and salamanders (api/combat FlyingMelee). */
    public const val FLYING: String = "flying"
    public const val FIERY: String = "fiery"

    private val byName: Map<String, Set<String>> by lazy {
        val text =
            NpcAttributeTable::class.java.getResourceAsStream("npc_attributes.tsv")!!.bufferedReader().readText()
        text.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("internal\t") }
            .map { it.split('\t') }
            .associate { it[0] to it[1].split(',').map(String::trim).toSet() }
    }

    /** Whether the Wiki lists [attribute] for the npc form [internalName]. */
    public fun has(internalName: String?, attribute: String): Boolean =
        internalName != null && byName[internalName]?.contains(attribute) == true

    public val size: Int
        get() = byName.size
}
