plugins {
 id("com.android.application")
 id("org.jetbrains.kotlin.android")
 id("org.jetbrains.kotlin.plugin.compose")
 id("com.google.gms.google-services")
}
android {
 namespace = "com.tutoringbyrksharma.online"
 compileSdk = 36
 defaultConfig { applicationId = "com.tutoringbyrksharma.online"; minSdk = 24; targetSdk = 36; versionCode = 1; versionName = "1.0.0" }
 buildFeatures { compose = true }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin { jvmToolchain(17) }
dependencies {
 implementation(platform("androidx.compose:compose-bom:2025.10.00"))
 implementation("androidx.activity:activity-compose:1.11.0")
 implementation("androidx.compose.ui:ui")
 implementation("androidx.compose.ui:ui-tooling-preview")
 implementation("androidx.compose.material3:material3")
 implementation("androidx.compose.material:material-icons-extended")
 implementation(platform("com.google.firebase:firebase-bom:34.0.0"))
 implementation("com.google.firebase:firebase-auth")
 implementation("com.google.firebase:firebase-firestore")
 implementation("com.google.firebase:firebase-storage")
 implementation("io.coil-kt:coil-compose:2.7.0")
 implementation("com.google.firebase:firebase-functions")
 debugImplementation("androidx.compose.ui:ui-tooling")
}
