plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    // Lunar Fertile Soil on patches.
    implementation(projects.api.spells)
    implementation(projects.api.spellsRunes)
    implementation(projects.content.interfaces.skillGuides)
    implementation(projects.content.skills.woodcutting)
    integrationImplementation(projects.api.pluginCommons)
    // LocUOpScript: the item-on-loc bridge, for planting in tests.
    integrationImplementation(projects.api.invPlugin)
    integrationImplementation(projects.api.player)
    // FarmingCureTest casts Lunar Cure Plant (the magic utility tests' spell module setup).
    integrationImplementation(libs.guice)
    integrationImplementation(projects.api.combat.combatCommons)
    integrationImplementation(projects.api.spells)
    integrationImplementation(projects.api.spellsRunes)
}
