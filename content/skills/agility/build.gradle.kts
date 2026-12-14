plugins {
    id("base-conventions")
    id("integration-test-suite")
}

dependencies {
    implementation(libs.rsprot.api)
    implementation(projects.api.pluginCommons)
    implementation(projects.content.other.skillcapes)
    integrationImplementation(libs.fastutil)
    integrationImplementation(libs.rsprot.api)
    integrationImplementation(projects.api.hitPlugin)
    integrationImplementation(projects.api.pluginCommons)
    integrationImplementation(projects.api.player)
    integrationImplementation(projects.api.registry)
    // ShortcutBindingsTest sees the boot's bindings: the Tar Swamp's decaying trunk is bound there.
    integrationImplementation(projects.content.areas.misc.tarSwamp)
    integrationImplementation(projects.engine.events)
    integrationImplementation(projects.engine.game)
    integrationImplementation(projects.engine.map)
    integrationImplementation(projects.engine.routefinder)
}
