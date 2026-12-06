pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google(); mavenCentral()
        // godot-lib.release.aar built by engine/build_godot_lib.sh
        flatDir { dirs("${rootDir}/engine/out") }
    }
}
rootProject.name = "TwiceBaked"
include(":app", ":godot-plugin")
