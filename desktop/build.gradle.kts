import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Shiny for the desktop: the same catalogue (:ytmusic, :sources:youtube) and the same look, laid out
// for a wide screen. The Android app is untouched by anything here.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    id("org.jetbrains.compose")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

// The faces are the Android app's own files (core/designsystem/src/main/res/font), brought in as
// they are: one copy of each in the repository.
val faces = tasks.register<Sync>("faces") {
    from(rootProject.file("core/designsystem/src/main/res/font"))
    into(layout.buildDirectory.dir("faces/font"))
}
sourceSets["main"].resources.srcDir(faces.map { it.destinationDir.parentFile })

// The headphones the equaliser corrects for: the phone's own list (AutoEq's published measurements), as it is.
val catalogues = tasks.register<Sync>("catalogues") {
    from(rootProject.file("core/data/src/main/assets/eq_headphones.json"))
    into(layout.buildDirectory.dir("catalogues"))
}
sourceSets["main"].resources.srcDir(catalogues.map { it.destinationDir })

val javacv = "1.5.14"
val ffmpeg = "8.1.2-$javacv"

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:mix"))
    implementation(project(":core:sync"))
    // The QR code that pairs the phone (drawing it only).
    implementation("com.google.zxing:core:3.5.3")
    implementation(project(":ytmusic"))
    implementation(project(":sources:youtube"))
    implementation(project(":core:lyrics"))
    // Apple's public art: portraits, lettering and films for artists, albums and songs (pure Kotlin, as on the phone).
    implementation(project(":sources:apple"))
    implementation(libs.kotlinx.serialization.json)
    // Windows' own window dressing (a dark title bar), asked for through its DWM.
    implementation("net.java.dev.jna:jna:5.19.1")
    // DJ Lyra: the global key (a low-level keyboard hook) and the keys sealed with Windows' own encryption (DPAPI).
    implementation("net.java.dev.jna:jna-platform:5.19.1")
    // DJ Lyra: speech to text on this computer (whisper.cpp), and Claude to understand what was asked.
    implementation("io.github.givimad:whisper-jni:1.7.1")
    implementation("com.anthropic:anthropic-java:3.8.0")

    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:${libs.versions.coroutines.get()}")
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    // Sound: FFmpeg decodes whatever the catalogue serves (Opus, AAC) to samples, and Java plays them.
    // Holding the samples ourselves is what crossfade and the equaliser will need.
    implementation("org.bytedeco:javacv:$javacv") {
        // Only FFmpeg is used: the rest of JavaCV's presets (OpenCV and the cameras') stay out.
        listOf("opencv", "openblas", "flycapture", "libdc1394", "libfreenect", "libfreenect2", "librealsense", "librealsense2", "videoinput", "artoolkitplus", "leptonica", "tesseract", "flandmark")
            .forEach { exclude(group = "org.bytedeco", module = it) }
    }
    implementation("org.bytedeco:ffmpeg:$ffmpeg")
    runtimeOnly("org.bytedeco:ffmpeg:$ffmpeg:windows-x86_64")
    runtimeOnly("org.bytedeco:javacpp:$javacv:windows-x86_64")

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
}

compose.desktop {
    application {
        mainClass = "app.shiny.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi)
            packageName = "Shiny"
            packageVersion = "2.3.0"
        }
    }
}

// The app and everything it runs on, as plain jars in one folder: what desktop/package-windows.ps1
// puts beside a Java runtime and a launcher to make the portable Shiny.exe.
tasks.register<Sync>("portableLibs") {
    from(tasks.named("jar"))
    from(configurations.named("runtimeClasspath"))
    into(layout.buildDirectory.dir("portable/lib"))
}

// Draws a page into a picture, with the catalogue's real answers (see Snapshot.kt).
tasks.register<JavaExec>("snapshot") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.SnapshotKt")
    args = listOf("page", "out", "playing", "width", "height", "seconds", "lyrics", "boot", "cover", "style", "lyra", "panel", "comets", "switch", "transition", "custom", "suggest", "glow", "place", "menu", "artists").mapNotNull { name -> project.findProperty(name)?.let { "$name=$it" } }
}

// Finds Apple's art for a real artist and plays its films, measuring them (see FilmProbe.kt).
tasks.register<JavaExec>("filmProbe") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.FilmProbeKt")
}

// Measures the statues' dot morph off screen: how long it takes to make, and to draw a frame (see StatueProbe.kt).
tasks.register<JavaExec>("statueProbe") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.StatueProbeKt")
}
// Keeps a real song in a folder of its own, checks its file and plays it with no catalogue (see DownloadCheck.kt).
tasks.register<JavaExec>("downloadCheck") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.DownloadCheckKt")
}
tasks.register<JavaExec>("statueWindowProbe") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.StatueWindowProbeKt")
}

// Checks the library, playlists, settings and imports end to end, in a folder of its own (see LibraryCheck.kt).
tasks.register<JavaExec>("libraryCheck") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.LibraryCheckKt")
}

// Resolves a song live and decodes a few seconds of it, to prove the sound path end to end
// (./gradlew :desktop:audioProbe, needs the network; -Pplay=true to hear it).
tasks.register<JavaExec>("audioProbe") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.audio.AudioProbeKt")
    args = listOf("query", "play", "seconds").mapNotNull { name -> project.findProperty(name)?.let { "$name=$it" } }
}

// DJ Lyra's ears and voice on this computer, measured (see lyra/LyraProbe.kt): no network.
tasks.register<JavaExec>("lyraProbe") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.lyra.LyraProbeKt")
}
tasks.register<JavaExec>("searchPeek") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.lyra.SearchPeekKt")
    args((project.findProperty("q") as String?) ?: "")
}

// DJ Lyra through Claude, with the key the listener pasted in Settings (read sealed, never printed): see lyra/ClaudeCheck.kt.
tasks.register<JavaExec>("lyraClaudeCheck") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.lyra.ClaudeCheckKt")
}
tasks.register<JavaExec>("speakerCheck") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.lyra.SpeakerCheckKt")
}
tasks.register<JavaExec>("elevenCheck") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.lyra.ElevenCheckKt")
}
tasks.register<JavaExec>("settingsPeek") {
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.lyra.SettingsPeekKt")
}
tasks.register<JavaExec>("djCheck") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.lyra.DjCheckKt")
}
tasks.register<JavaExec>("lyricsPeek") {
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.lyra.LyricsPeekKt")
    args = listOfNotNull(project.findProperty("q")?.toString())
}
tasks.register<JavaExec>("analysisPeek") {
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.audio.AnalysisPeekKt")
    args = listOfNotNull(project.findProperty("q")?.toString())
}
tasks.register<JavaExec>("beatSyncCheck") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.audio.BeatSyncCheckKt")
    environment("SHINY_MIX_DEBUG", "1")
}
tasks.register<JavaExec>("passageCheck") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.audio.PassageCheckKt")
    environment("SHINY_MIX_DEBUG", "1")
    args = listOfNotNull(
        project.findProperty("library")?.let { "library=$it" },
        project.findProperty("playlist")?.let { "playlist=$it" },
        project.findProperty("from")?.let { "from=$it" },
    )
}
tasks.register<JavaExec>("bendListen") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.audio.BendListenKt")
    environment("SHINY_MIX_DEBUG", "1")
    args = listOfNotNull(
        project.findProperty("library")?.let { "library=$it" },
        project.findProperty("playlist")?.let { "playlist=$it" },
        project.findProperty("from")?.let { "from=$it" },
        project.findProperty("hear")?.let { "hear=$it" },
    )
}
tasks.register<JavaExec>("transitionCheck") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.audio.TransitionCheckKt")
}
tasks.register<JavaExec>("previewCheck") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.audio.PreviewCheckKt")
}
tasks.register<JavaExec>("autoMixCheck") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.AutoMixCheckKt")
}
tasks.register<JavaExec>("mixSuggestCheck") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.MixSuggestCheckKt")
}
tasks.register<JavaExec>("phoneKeys") {
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.lyra.PhoneKeysKt")
    args = listOf("to", "voice", "model").mapNotNull { name -> project.findProperty(name)?.let { "$name=$it" } }
}
tasks.register<JavaExec>("tempoLab") {
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.shiny.desktop.audio.TempoLabKt")

    args = listOfNotNull(project.findProperty("dir")?.toString())

}
