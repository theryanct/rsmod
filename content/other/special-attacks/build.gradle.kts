plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    implementation(projects.api.specials)
    implementation(projects.api.weapons)
    implementation(projects.content.skills.magic.utility)
    integrationImplementation(projects.api.pluginCommons)
    // ToxicBlowpipeTest: High Alchemy and the Explorer's ring refuse a loaded one.
    integrationImplementation(projects.content.skills.magic.utility)
    integrationImplementation(projects.content.other.achievementDiaries)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.specials)
    integrationImplementation(projects.api.weapons)
    integrationImplementation(projects.api.combat.combatCommons)
    integrationImplementation(projects.api.combat.combatScripts)
    integrationImplementation(projects.api.hitPlugin)
    integrationImplementation(projects.api.registry)
    integrationImplementation(projects.api.deathPlugin)
    integrationImplementation(libs.guice)
    integrationImplementation(libs.fastutil)
    integrationImplementation(projects.api.spells)
    integrationImplementation(projects.content.generic.genericPoison)
    integrationImplementation(libs.rsprot.api)
    integrationImplementation(projects.api.net)
}
