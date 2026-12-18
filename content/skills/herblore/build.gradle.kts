plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(projects.api.pluginCommons)
    // PlayerDeath.registerReset: potion effects that end on death (Divine, PrayerRegen).
    implementation(projects.api.death)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
}
