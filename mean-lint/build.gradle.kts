plugins {
    // Kotlin 插件已由根项目加入 buildscript classpath。
    id("org.jetbrains.kotlin.jvm")
}

kotlin { jvmToolchain(25) }

dependencies {
    compileOnly(libs.lint.api)
    testImplementation(libs.lint.api)
    testImplementation(libs.lint.tests)
    testImplementation(libs.junit)
}

tasks.jar {
    manifest.attributes["Lint-Registry-v2"] = "io.github.wboat.mean.lint.MeanIssueRegistry"
}

tasks.test {
    useJUnit()
    maxHeapSize = "2g"
    jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED", "--add-opens=java.base/java.util=ALL-UNNAMED")
}
