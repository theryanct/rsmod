plugins {
    id("base-conventions")
}

dependencies {
    implementation(libs.fastutil)
    implementation(projects.api.pluginCommons)
    implementation(projects.api.registry)
    implementation(projects.api.spells)
    implementation(projects.content.interfaces.bank)
    implementation(projects.content.skills.cooking)
    implementation(projects.content.skills.crafting)
    implementation(projects.content.skills.magic.utility)
    implementation(projects.content.skills.mining)
    implementation(projects.content.skills.sailing)
    implementation(projects.content.travel.ships)
}
