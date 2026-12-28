gradle.startParameter.excludedTaskNames.addAll(listOf(":buildSrc:testClasses"))

include(":app", ":engine")

rootProject.name = "sundial-icon-pack"
