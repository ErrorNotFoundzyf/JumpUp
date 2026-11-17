plugins { id("com.android.application") }
android {
    namespace = "cn.family.jumpcounter"
    compileSdk = 37
    defaultConfig {
        applicationId = "cn.family.jumpcounter"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "0.2.0-test"
        testInstrumentationRunner = "cn.family.jumpcounter.ModelSmokeInstrumentation"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { buildConfig = true }
    val familyDebugKeystore = rootProject.file(".keys/debug.keystore")
    if (familyDebugKeystore.isFile) {
        signingConfigs.getByName("debug") {
            storeFile = familyDebugKeystore
            storePassword = "android"
            keyAlias = "AndroidDebugKey"
            keyPassword = "android"
        }
    }
    androidResources { noCompress += "task" }
    lint { abortOnError = true }
}
dependencies {
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.camera:camera-camera2:1.6.2")
    implementation("androidx.camera:camera-lifecycle:1.6.2")
    implementation("androidx.camera:camera-view:1.6.2")
    implementation("com.google.mediapipe:tasks-vision:0.10.32")
    testImplementation("junit:junit:4.13.2")
}
