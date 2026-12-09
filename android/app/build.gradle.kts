plugins { id("com.android.application") }
android {
    namespace = "org.uwb.radio"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.uwb.radio"
        minSdk = 33
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets.getByName("main").assets.srcDir("../../firmware")
}
