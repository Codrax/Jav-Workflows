import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

kotlin { jvmToolchain(21) }

/** The release version: --version, --update compares it with GitHub's latest (tag v<this>). */
val JAV_VERSION = "0.1.0"

dependencies {
    implementation("jav.dcm:core")       // link (TLS, auth, frames) + DcmEngine + Capability + Ini
    implementation("jav.dcm:debug-ui")   // DebugTabs
    implementation(compose.desktop.currentOs)
    implementation(libs.coroutines.swing)
    implementation(libs.serialization.json)
    testImplementation(kotlin("test"))
}

compose.desktop {
    application {
        mainClass = "jav.workflows.MainKt"
        // The packaged app is the release: no debug window (Main checks jav.release).
        jvmArgs += listOf("-Djav.release=true", "-Djava.awt.headless=true", "-Djav.version=$JAV_VERSION")   // a CLI program (owner): no window, runs without a display
        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Msi)
            packageName = "jav-workflows"
            packageVersion = JAV_VERSION
            modules("java.management")
        }
    }
}

tasks.register<JavaExec>("runDebug") {
    group = "application"
    dependsOn("jar")
    mainClass.set("jav.workflows.MainKt")
    classpath = sourceSets["main"].runtimeClasspath
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
    args("--debug-ui")
    workingDir = rootProject.projectDir
}

tasks.register("printClasspath") {
    val cp = sourceSets["main"].runtimeClasspath
    val jar = tasks.named<Jar>("jar").flatMap { it.archiveFile }
    dependsOn("jar")
    doLast { println((listOf(jar.get().asFile) + cp.files).joinToString(":")) }
}

// knowledge.conf and data_knowledge/ are in the folder it runs from: the repo, when run through Gradle.
afterEvaluate { tasks.withType<JavaExec>().configureEach { workingDir = rootProject.projectDir } }

tasks.test { useJUnitPlatform() }
