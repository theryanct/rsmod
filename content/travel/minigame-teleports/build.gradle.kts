plugins {
    id("base-conventions")
}

dependencies {
    implementation(projects.api.pluginCommons)
    // WildernessLevel: the one Wilderness check every teleport shares.
    implementation(projects.content.other.teleportJewellery)
}
