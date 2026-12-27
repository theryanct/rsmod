plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    implementation(projects.api.death)
    implementation(projects.api.npc)
    // Boss specs (content/bosses/specs/*.toml) are parsed with Jackson TOML.
    implementation(projects.api.parsers.toml)
    // Auto protection prayer goes through the prayer tab's own toggle (requirements, drain, overhead).
    implementation(projects.content.interfaces.prayerTab)
    // Hybrid attackers (Obor) pick their style through api/combat NpcAttackChoosers.
    implementation(projects.api.combat.combatScripts)
    // A boss mid-special retaliates once it ends (BossSpecEngine), through the default retaliation.
    implementation(projects.api.combat.combatCommons)
    // A special's hit that can miss (`accuracy`) asks the game's own accuracy rules.
    implementation(projects.api.combat.combatFormulas)
    // Hespori's patch: its Guide option opens the Farming guide (skill guides).
    implementation(projects.content.interfaces.skillGuides)
    // Vorkath's zombified spawn dies to a landed Crumble Undead (api/spells SpellHitEvent).
    implementation(projects.api.spells)
    // A logout in an arena moves the player out through PlayerRegistry.relocate (their npc block and zone entry go with them).
    implementation(projects.api.registry)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.combat.combatScripts)
    integrationImplementation(projects.api.combat.combatCommons)
    // ThermyFightTest: his elemental weakness through the game's own max-hit rules.
    integrationImplementation(projects.api.combat.combatFormulas)
    integrationImplementation(projects.api.hitPlugin)
    integrationImplementation(projects.api.deathPlugin)
    integrationImplementation(libs.guice)
    integrationImplementation(projects.api.spells)
    integrationImplementation(projects.content.interfaces.prayerTab)
    integrationImplementation(projects.content.interfaces.collectionLog)
    integrationImplementation(projects.engine.routefinder)
    integrationImplementation(projects.api.registry)
    // BossArenaRelocateTest: a real logout through PlayerLogoutProcessor.
    integrationImplementation(projects.api.gameProcess)
    // AlchemicalHydraAnimRigsTest: each seq his script plays, on his form's rig (SeqSkeletons reads the cache).
    integrationImplementation(projects.content.other.animLog)
    integrationImplementation(libs.openrs2.cache)
    // LeviathanFightTest: the player picks up its loot (the default Take).
    integrationImplementation(projects.api.objPlugin)
    // LeviathanShadowCastTest: a real Shadow Rush through the client's cast path (OpNpcT), the spell and rune
    // scripts and modules loaded by name as the spell suite's own tests do.
    integrationImplementation(libs.rsprot.api)
    integrationImplementation(projects.api.net)
    integrationImplementation(projects.api.spellsRunes)
    integrationImplementation(projects.content.skills.magic.spellAttacks)
    integrationImplementation(projects.server.shared)
}

// The boss specs live beside the module (content/bosses/specs) and ship as resources.
tasks.named<ProcessResources>("processResources") {
    from("specs") {
        include("*.toml")
        into("org/rsmod/content/bosses/specs")
    }
}
