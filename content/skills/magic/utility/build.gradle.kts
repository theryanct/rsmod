plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(libs.fastutil)
    implementation(projects.api.pluginCommons)
    implementation(projects.api.spells)
    implementation(projects.api.spellsRunes)
    // TelegrabTargetTest drives Telekinetic Grab through the real OpObjTHandler.
    integrationImplementation(libs.rsprot.api)
    integrationImplementation(libs.guice)
    integrationImplementation(projects.api.net)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.registry)
    integrationImplementation(projects.api.spells)
    integrationImplementation(projects.api.spellsRunes)
}
