plugins {
 id("com.android.application")
 id("org.jetbrains.kotlin.android")
 id("org.jetbrains.kotlin.plugin.compose")
}
android {
 namespace = "com.umv.app"
 compileSdk = 35
 buildToolsVersion = "35.0.0"
 defaultConfig {
  applicationId = "com.umv.app"
  minSdk = 23
  testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  targetSdk = 35
  versionCode = 4
  versionName = "0.4.0"
  ndk { abiFilters += setOf("arm64-v8a", "armeabi-v7a", "x86_64") }
 }
 buildTypes {
  getByName("debug") {
   // Debug certificates from clean CI runners may differ. Keep the QA build
   // alongside the original install, rather than replacing/deleting its vault.
   applicationIdSuffix = ".qa"
   versionNameSuffix = "-qa"
   resValue("string", "app_name", "UMV QA")
  }
  getByName("release") {
   resValue("string", "app_name", "UMV")
  }
  // Distribution starts a separate lineage: existing original and QA vaults remain intact.
  // The protected release workflow signs the unsigned APK after the build.
  create("stable") {
   initWith(getByName("release"))
   matchingFallbacks += listOf("release")
   applicationIdSuffix = ".stable"
   resValue("string", "app_name", "UMV")
   signingConfig = null
  }
 }
 buildFeatures { compose = true }
 compileOptions {
  sourceCompatibility = JavaVersion.VERSION_17
  targetCompatibility = JavaVersion.VERSION_17
 }
 kotlinOptions { jvmTarget = "17" }
}
dependencies {
 implementation(platform("androidx.compose:compose-bom:2024.12.01"))
 implementation("androidx.activity:activity-compose:1.10.0")
 implementation("androidx.compose.material3:material3")
 implementation("androidx.compose.foundation:foundation")
 implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
 implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
 implementation("com.squareup.okhttp3:okhttp:4.12.0")
 implementation("io.coil-kt:coil-compose:2.7.0")
 implementation("io.coil-kt:coil-video:2.7.0")
 implementation("androidx.media3:media3-exoplayer:1.5.1")
 implementation("androidx.media3:media3-ui:1.5.1")
 testImplementation("junit:junit:4.13.2")
 androidTestImplementation("androidx.test:runner:1.6.2")
 androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
