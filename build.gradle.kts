import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.5.0"
    kotlin("plugin.compose") version "2.5.0"
    id("org.jetbrains.compose") version "1.13.0"
}

// Путь к папке сборки можно укоротить: -PbuildRoot=C:/b
(findProperty("buildRoot") as String?)?.let { layout.buildDirectory.set(file(it)) }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:5.1.0")
    implementation("com.squareup.okio:okio:3.16.0")
    implementation("org.json:json:20240303")
    implementation("org.jsoup:jsoup:1.21.2")
    implementation("androidx.collection:collection:1.5.0")
    implementation("org.apache.pdfbox:pdfbox:3.0.5")
    implementation("io.github.vinceglb:filekit-dialogs:0.17.1")
    implementation("net.java.dev.jna:jna:5.17.0")
    testImplementation(kotlin("test"))
}

kotlin {
    sourceSets["main"].kotlin.setSrcDirs(listOf("src/app", "parsers"))
    sourceSets["test"].kotlin.setSrcDirs(listOf("src/test"))
    compilerOptions.freeCompilerArgs.addAll(
        "-opt-in=kotlin.contracts.ExperimentalContracts",
        "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
        "-opt-in=org.koitharu.kotatsu.parsers.InternalParsersApi",
        "-opt-in=org.koitharu.kotatsu.parsers.DirectParsersAccess",
    )
}
sourceSets["main"].resources.setSrcDirs(listOf("src/res"))

tasks.test { useJUnitPlatform() }

// Снимки экранов без окна: gradlew shots -Pout=папка
tasks.register<JavaExec>("shots") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = findProperty("entry") as String? ?: "sumi.ShotsKt"
    args = listOf(findProperty("out") as String? ?: "shots")
    jvmArgs("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "--enable-native-access=ALL-UNNAMED")
}

compose.desktop.application {
    mainClass = "sumi.MainKt"
    jvmArgs("-Xmx1536m", "--enable-native-access=ALL-UNNAMED")
    nativeDistributions {
        packageName = "Sumi"
        packageVersion = "1.1.0"
        description = "Загрузчик манги и манхвы"
        modules("java.instrument", "java.logging", "java.management", "java.naming", "java.prefs", "java.sql", "jdk.unsupported")
        windows { iconFile = file("icon.ico") }
        targetFormats(TargetFormat.Dmg)
        macOS {
            iconFile = file("icon.icns")
            bundleID = "io.github.sunsettix.sumi"
        }
    }
}
