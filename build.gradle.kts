plugins {
// Uncomment if you are using IntelliJ.
//  idea
    java
    id("com.azuredoom.hytale-tools") version "1.+"
}


tasks.withType<Javadoc>().configureEach {
    (options as org.gradle.external.javadoc.StandardJavadocDocletOptions).addStringOption("Xdoclint:-missing", "-quiet")
}

group = project.property("group").toString()

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(property("java_version").toString().toInt()))
}

hytaleTools {
    javaVersion = property("java_version").toString().toInt()
    hytaleVersion = property("hytale_version").toString()
    manifestServerVersion = property("manifestServerVersion").toString()
    manifestGroup = property("manifest_group").toString()
    modId = property("mod_id").toString()
    modDescription = property("mod_description").toString()
    modUrl = property("mod_url").toString()
    mainClass = property("main_class").toString()
    modCredits = property("mod_author").toString()
    manifestDependencies = property("manifest_dependencies").toString()
    manifestOptionalDependencies = property("manifest_opt_dependencies").toString()
    curseforgeId = property("curseforgeID").toString()
    disabledByDefault = property("disabled_by_default").toString().toBoolean()
    includesPack = property("includes_pack").toString().toBoolean()
    patchline = property("patchline").toString()
    injectServerJavadocsIntoSources = property("injectServerJavadocsIntoSources").toString().toBoolean()
    generateAssetsBinary = property("generateAssetsBinary").toString().toBoolean()
    hytaleHomeOverride = property("hytaleHomeOverride").toString()
}

repositories {
    mavenCentral()
}

// Test skeleton so :test is not NO-SOURCE. JUnit is test-only; it never
// goes into the mod JAR. Bump only with the owner's say-so (AGENTS.md).
// The Hytale server JAR is added to the test runtime because the settings
// store's static logger and utilities need it to load outside a server;
// it stays compileOnly-equivalent for the mod itself.
dependencies {
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly(files(
        layout.buildDirectory.file("hytale-test/server.jar")
    ))
}

// Copies the server JAR the project compiles against into the build folder,
// for the test runtime only. No production or packaging change.
val hytaleVersionForTests = property("hytale_version").toString()
val cacheServerJar by tasks.registering(Copy::class) {
    description = "Copies the cached Hytale server JAR for unit tests."
    from(configurations.detachedConfiguration(
        dependencies.create("com.hypixel.hytale:Server:$hytaleVersionForTests")
    ))
    into(layout.buildDirectory.dir("hytale-test"))
    // Only one server JAR per version should exist; keep the first match.
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    rename { "server.jar" }
}
tasks.test {
    useJUnitPlatform()
    dependsOn(cacheServerJar)
    // HytaleLogger refuses to initialise under the default log manager (the
    // server normally installs its own at startup). systemProperty() is too
    // late — the worker JVM has already cached java.util.logging.LogManager
    // — so this goes on the command line instead. Test-only; production and
    // packaging are untouched.
    jvmArgs("-Djava.util.logging.manager=com.hypixel.hytale.logger.backend.HytaleLogManager")
}

tasks.named<Jar>("jar") {
    archiveBaseName.set(project.property("mod_name").toString())
    archiveVersion.set(project.property("version").toString())
}

// Uncomment if you are using IntelliJ.
// idea {
//     module {
//         isDownloadSources = true
//         isDownloadJavadoc = true
//     }
// }
