// SPDX-License-Identifier: GPL-3.0-or-later
plugins {
    alias(libs.plugins.keepclear.jvm.library)
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(project(":engine:scan"))
    api(project(":core:model"))
    implementation(project(":core:safety"))
    implementation(libs.kotlinx.serialization.json)
    testImplementation(project(":testing:fixtures"))
}
