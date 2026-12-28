@file:Suppress("unused")

object Libs {
    // Kotlin
    const val kotlin = "org.jetbrains.kotlin:kotlin-stdlib-jdk7:${Versions.kotlin}"

    // Blueprint
    const val blueprint = "dev.jahir:Blueprint:${Versions.blueprint}@aar"

    // For the pages "Icons" and "Colours". The BOM sets the versions of the Compose libraries
    const val composeBom = "androidx.compose:compose-bom:${Versions.composeBom}"
    const val composeUi = "androidx.compose.ui:ui"
    const val composeMaterial = "androidx.compose.material3:material3"
    const val activityCompose = "androidx.activity:activity-compose:${Versions.activity}"
    const val lifecycleCompose = "androidx.lifecycle:lifecycle-runtime-compose:${Versions.lifecycle}"
}
