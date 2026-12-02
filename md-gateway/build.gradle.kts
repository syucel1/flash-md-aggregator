description = "GUI gateway: WebSocket + static file server for the browser trader view, on top of md.aggregated."

dependencies {
    api(project(":md-transport-api"))
    implementation(libs.slf4j.api)
    testImplementation(project(":md-test-support"))
    testRuntimeOnly(libs.logback.classic)
}
