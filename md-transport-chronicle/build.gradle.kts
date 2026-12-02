description = "Chronicle Queue implementation of MdTransport."

dependencies {
    api(project(":md-transport-api"))
    implementation(libs.chronicle.queue)
    implementation(libs.slf4j.api)
    testImplementation(project(":md-test-support"))
    testRuntimeOnly(libs.logback.classic)
}
