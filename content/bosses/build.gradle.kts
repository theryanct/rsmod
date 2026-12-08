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
    // Grotesque Guardians roll their special hits' accuracy (MeleeAttackType from combat-commons).
    implementation(projects.api.combat.combatCommons)
    implementation(projects.api.combat.combatFormulas)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
    // Item-on-npc in tests (the Grotesque Guardians' rock hammer): the inventory's OpNpcT bridge.
    integrationImplementation(projects.api.invPlugin)
    integrationImplementation(projects.api.combat.combatScripts)
    integrationImplementation(projects.api.hitPlugin)
    integrationImplementation(projects.api.deathPlugin)
    integrationImplementation(libs.guice)
    integrationImplementation(projects.api.spells)
    integrationImplementation(projects.content.interfaces.prayerTab)
    integrationImplementation(projects.content.interfaces.collectionLog)
    integrationImplementation(projects.engine.routefinder)
    integrationImplementation(projects.api.registry)
}

// The boss specs live beside the module (content/bosses/specs) and ship as resources.
tasks.named<ProcessResources>("processResources") {
    from("specs") {
        include("*.toml")
        into("org/rsmod/content/bosses/specs")
    }
}
