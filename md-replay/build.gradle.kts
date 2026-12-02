plugins {
    application
}

description = "Deterministic replay tooling and golden tests (md.normalised -> engine -> md.aggregated)."

dependencies {
    implementation(project(":md-engine"))
    implementation(project(":md-normaliser"))
    implementation(project(":md-transport-chronicle"))
    implementation(libs.slf4j.api)
    runtimeOnly(libs.logback.classic)
    testImplementation(project(":md-test-support"))
}

application {
    mainClass.set("com.turing.md.replay.ReplayMain")
    @Suppress("UNCHECKED_CAST")
    applicationDefaultJvmArgs = rootProject.extra["chronicleJvmArgs"] as List<String>
}
