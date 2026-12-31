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
    ":core:designsystem",
    ":core:datastore",
    ":core:engine-bridge",
    ":core:ai",
    ":feature:viewport",
    ":feature:outliner",
    ":feature:inspector",
    ":feature:timeline",
    ":feature:aiassistant",
    ":feature:mcpconsole",
    ":app",
)
