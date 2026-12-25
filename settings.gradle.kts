pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = "Homefolio"
include(":app", ":core:model", ":core:ledger", ":core:tax", ":core:ingest", ":core:feeds", ":core:privacy", ":core:database")
