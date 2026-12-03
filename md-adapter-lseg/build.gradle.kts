description = "LSEG Matching (FX CLOB) market data adapter: FIX 4.4, market by price or by order."

dependencies {
    api(project(":md-adapter-fix-common"))
    implementation(libs.slf4j.api)
    testImplementation(project(":md-test-support"))
    testRuntimeOnly(libs.logback.classic)
}
