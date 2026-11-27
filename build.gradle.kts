import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.2.21"
    // No version here: settings.gradle.kts applies org.jetbrains.intellij.platform.settings 2.20.1,
    // which already puts this plugin on the classpath. Repeating the version makes Gradle fail with
    // "plugin is already on the classpath with an unknown version".
    id("org.jetbrains.intellij.platform")
}

val pluginVersion = providers.gradleProperty("pluginVersion").get()

group = "com.kfiross"
version = pluginVersion

dependencies {
    intellijPlatform {
        intellijIdea(providers.gradleProperty("platformVersion"))
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        // since-build 242 guarantees only the Kotlin 1.9 stdlib API; don't call newer stdlib functions.
        apiVersion.set(KotlinVersion.KOTLIN_1_9)
    }
}

/** Turns the CHANGELOG.md section for [version] into simple HTML for the IDE's "What's New". */
fun changeNotesFor(version: String): String {
    val lines = file("CHANGELOG.md").readLines()
    val start = lines.indexOfFirst { it.startsWith("## [$version]") }
    if (start == -1) return "<p>Version $version</p>"
    val section = lines.drop(start + 1).takeWhile { !it.startsWith("## [") }
    val html = StringBuilder()
    var inList = false
    for (raw in section) {
        val line = raw.trim()
        val esc = line.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace(Regex("`([^`]+)`"), "<code>$1</code>")
            .replace(Regex("\\*\\*([^*]+)\\*\\*"), "<b>$1</b>")
        when {
            line.startsWith("- ") -> {
                if (!inList) { html.append("<ul>"); inList = true }
                html.append("<li>").append(esc.removePrefix("- ")).append("</li>")
            }
            else -> {
                if (inList) { html.append("</ul>"); inList = false }
                if (line.startsWith("### ")) html.append("<h3>").append(esc.removePrefix("### ")).append("</h3>")
                else if (line.isNotEmpty()) html.append("<p>").append(esc).append("</p>")
            }
        }
    }
    if (inList) html.append("</ul>")
    return html.toString()
}

intellijPlatform {
    pluginConfiguration {
        id = "com.kfiross.pigeon-helper"
        name = "Flutter Pigeon Helper"
        version = pluginVersion
        description = """
            Live templates and one-click code generation for Flutter
            <a href="https://pub.dev/packages/pigeon">Pigeon</a> schema files
            (<code>@ConfigurePigeon</code>).
            <ul>
              <li><b>New › Pigeon Schema File</b> with output paths and Android package filled in</li>
              <li><b>Generate</b> (Alt+Insert): data class, <code>@HostApi</code>, <code>@FlutterApi</code>, enum</li>
              <li>Banner on schema files with one-click generate</li>
              <li>Templates: <code>pigeoncfg</code>, <code>pigeonfile</code>,
                  <code>pigeonhost</code>, <code>pigeonflutter</code></li>
              <li><b>Generate Pigeon Files</b> (Ctrl+Alt+P) runs
                  <code>dart run pigeon --input &lt;file&gt;</code></li>
            </ul>
        """.trimIndent()
        changeNotes = changeNotesFor(pluginVersion)
        vendor {
            name = "kfiross"
            url = "https://github.com/kfiross"
        }
        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
            untilBuild = provider { null }
        }
    }
}

// ./gradlew runAndroidStudio — launches YOUR installed Android Studio with the plugin in a sandbox
// (separate config/plugins dir, so your normal setup is untouched). Override the path with
// -PandroidStudioPath=/path/to/Android\ Studio.app if it's installed elsewhere.
intellijPlatformTesting {
    runIde {
        register("runAndroidStudio") {
            localPath = file(
                providers.gradleProperty("androidStudioPath")
                    .getOrElse("/Applications/Android Studio.app")
            )
        }
    }
}

tasks {
    // Ensure a version bump always comes with a changelog entry.
    register("checkChangelog") {
        val changelog = file("CHANGELOG.md")
        val v = pluginVersion
        inputs.file(changelog)
        doLast {
            check(changelog.readLines().any { it.startsWith("## [$v]") }) {
                "CHANGELOG.md has no '## [$v]' section. Add release notes for $v."
            }
        }
    }
    named("buildPlugin") { dependsOn("checkChangelog") }
}
