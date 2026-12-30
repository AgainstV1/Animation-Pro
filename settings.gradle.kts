pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "AnimationPro"

include(
    ":core:model",
    ":core:scene-protocol",
    ":core:templates",
    ":core:ai",
    ":core:datastore",
    ":core:engine-bridge",
    ":core:export",
    ":core:designsystem",
    ":feature:viewport",
    ":feature:outliner",
    ":feature:inspector",
    ":feature:timeline",
    ":feature:nodeeditor",
    ":feature:aiassistant",
    ":app",
)
