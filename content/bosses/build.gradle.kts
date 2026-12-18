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
    // Crumble Undead on the zombified spawn (SpellHitEvent).
    implementation(projects.api.spells)
    // A boss mid-special retaliates once it ends (BossSpecEngine), through the default retaliation.
    implementation(projects.api.combat.combatCommons)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.combat.combatScripts)
    integrationImplementation(projects.api.combat.combatCommons)
    integrationImplementation(projects.api.hitPlugin)
    integrationImplementation(projects.api.deathPlugin)
    integrationImplementation(libs.guice)
    integrationImplementation(projects.api.spells)
    integrationImplementation(projects.content.interfaces.prayerTab)
    integrationImplementation(projects.content.interfaces.collectionLog)
    integrationImplementation(projects.engine.routefinder)
    integrationImplementation(projects.api.registry)
    // VorkathCrumbleCastTest casts through the real OpNpcTHandler and PvN combat, whose scripts and
    // modules are internal to their projects and loaded by name (like spell-attacks' CrumbleUndeadTest).
    integrationImplementation(libs.rsprot.api)
    integrationImplementation(projects.api.net)
    integrationImplementation(projects.api.spellsRunes)
    integrationImplementation(projects.engine.events)
    integrationImplementation(projects.engine.game)
    integrationImplementation(projects.engine.plugin)
    integrationImplementation(projects.server.shared)
}

// The boss specs live beside the module (content/bosses/specs) and ship as resources.
tasks.named<ProcessResources>("processResources") {
    from("specs") {
        include("*.toml")
        into("org/rsmod/content/bosses/specs")
    }
}
