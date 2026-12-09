plugins { id("com.android.application") }
android {
    namespace = "org.uwb.radio"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.uwb.radio"
        minSdk = 33
        targetSdk = 36
        versionCode = 10
        versionName = "0.5.5"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets.getByName("main").assets.srcDir("../../firmware")
}
dependencies {
    testImplementation("junit:junit:4.13.2")
}
