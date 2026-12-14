// Copyright 2000-2026 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package org.jetbrains.intellij.build

import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.plus
import org.jetbrains.intellij.build.BuildPaths.Companion.COMMUNITY_ROOT
import org.jetbrains.intellij.build.impl.createBuildContext
import org.jetbrains.intellij.build.impl.qodana.QodanaProductProperties
import org.jetbrains.intellij.build.io.copyDir
import org.jetbrains.intellij.build.io.copyFileToDir
import org.jetbrains.intellij.build.kotlin.KotlinBinaries
import org.jetbrains.intellij.build.productLayout.CommunityModuleSets
import org.jetbrains.intellij.build.productLayout.CommunityProductFragments
import org.jetbrains.intellij.build.productLayout.ProductModulesContentSpec
import org.jetbrains.intellij.build.productLayout.productModules
import java.nio.file.Path

val MAVEN_ARTIFACTS_ADDITIONAL_MODULES: PersistentList<String> = persistentListOf(
  "intellij.tools.jps.build.standalone",
  "intellij.devkit.jps",
  "intellij.idea.community.build.tasks",
  "intellij.platform.debugger.testFramework",
  "intellij.platform.vcs.testFramework",
  "intellij.platform.externalSystem.testFramework",
  "intellij.platform.uast.testFramework",
  "intellij.maven.testFramework",
  "intellij.tools.reproducibleBuilds.diff",
  "intellij.space.java.jps",
) + JewelMavenArtifacts.STANDALONE.keys

// LightJet: `-Dlightjet.variant=dev` builds "LightJet Dev", a second install for testing LightJet changes.
// It has its own app name, bundle id and config/system folders, so it runs next to the daily LightJet.
val LIGHTJET_DEV: Boolean = System.getProperty("lightjet.variant") == "dev"

// LightJet keeps all its data in one home folder. See docs/lightjet-versioning.md.
val LIGHTJET_HOME: String = if (LIGHTJET_DEV) "~/.lightjet-dev" else "~/.lightjet"

// LightJet: bundled plugins removed from the product, by release. See docs/lightjet-plugin-removal.md.
private val LIGHTJET_EXCLUDED_PLUGINS: List<String> = listOf(
  // r1: learning, keymaps, optional tools
  "intellij.featuresTrainer",
  "intellij.keymap.eclipse",
  "intellij.keymap.visualStudio",
  "intellij.keymap.netbeans",
  "intellij.performanceTesting",
  "intellij.grazie",
  "intellij.copyright",
  "intellij.vcs.gitlab",
  // r2: Java optional tools
  "intellij.java.byteCodeViewer",
  "intellij.java.decompiler",
  "intellij.java.i18n",
  "intellij.java.coverage",
  "intellij.eclipse",
  "intellij.javaFX.community",
  // r3: build tool integration
  "intellij.android.gradle.declarative.lang.ide",
  "intellij.android.gradle.dsl",
  "intellij.gradle.java.plugin",
  "intellij.gradle.plugin",
  "intellij.maven.plugin",
  "intellij.repository.search",
  // r4: test framework integrations
  "intellij.junit",
  "intellij.testng",
  // r5: Groovy and Properties
  "intellij.groovy",
  "intellij.groovy.live.templates",
  "intellij.groovy.scripting",
  "intellij.properties",
  // r6: Kotlin
  "kotlin.plugin",
  "intellij.compose.ide.plugin",
  // r7: platform extra tools
  "intellij.platform.execution.serviceView.plugin",
)

// LightJet: plugin folders that have class version rules in CE_CLASS_VERSIONS.
// The build fails on a rule that matches no file, so the rules of excluded plugins are dropped.
private val LIGHTJET_CLASS_VERSION_RULE_DIRS: Map<String, String> = mapOf(
  "intellij.java.coverage" to "java-coverage",
  "intellij.junit" to "junit",
  "intellij.gradle.plugin" to "gradle-plugin",
  "intellij.maven.plugin" to "maven-plugin",
  "intellij.groovy" to "Groovy",
)

private fun lightJetClassVersions(): Map<String, String> {
  val removedDirs = LIGHTJET_EXCLUDED_PLUGINS.mapNotNull { LIGHTJET_CLASS_VERSION_RULE_DIRS[it] }
  return CE_CLASS_VERSIONS.filterKeys { path -> removedDirs.none { path.startsWith("plugins/$it/") } }
}

internal suspend fun createCommunityBuildContext(
  options: BuildOptions,
  projectHome: Path = COMMUNITY_ROOT.communityRoot,
): BuildContext {
  return createBuildContext(
    projectHome = projectHome,
    productProperties = IdeaCommunityProperties(COMMUNITY_ROOT.communityRoot),
    setupTracer = true,
    options = options,
  )
}

open class IdeaCommunityProperties(private val communityHomeDir: Path) : JetBrainsProductProperties() {
  init {
    configurePropertiesForAllEditionsOfIntelliJIdea(this)
    platformPrefix = "Idea"
    applicationInfoModule = "intellij.idea.community.customization"
    scrambleMainJar = false
    useSplash = true
    buildCrossPlatformDistribution = true
    buildSourcesArchive = true

    imagesDirectoryPath = communityHomeDir.resolve("build/idea-community-images")

    productLayout.productImplementationModules = listOf(
      "intellij.platform.starter",
      "intellij.idea.community.customization",
    )

    val bundledPlugins = IDEA_BUNDLED_PLUGINS + sequenceOf(
      "intellij.javaFX.community",
      "intellij.lightjet.t3code",
      "intellij.lightjet.latex",
    )
    val unknownExclusions = LIGHTJET_EXCLUDED_PLUGINS - bundledPlugins.toSet()
    check(unknownExclusions.isEmpty()) { "LightJet excludes plugins that are not bundled: $unknownExclusions" }
    productLayout.bundledPluginModules = bundledPlugins.removeAll(LIGHTJET_EXCLUDED_PLUGINS)

    productLayout.prepareCustomPluginRepositoryForPublishedPlugins = false
    productLayout.buildAllCompatiblePlugins = true
    productLayout.pluginLayouts = CommunityRepositoryModules.COMMUNITY_REPOSITORY_PLUGINS + persistentListOf(
      JavaPluginLayout.javaPlugin(),
      CommunityRepositoryModules.groovyPlugin(),
      CommunityRepositoryModules.androidPlugin(allPlatforms = true),
    )

    productLayout.skipUnresolvedContentModules = true

    mavenArtifacts.forIdeModules = true
    mavenArtifacts.additionalModules += MAVEN_ARTIFACTS_ADDITIONAL_MODULES
    mavenArtifacts.squashedModules += persistentListOf(
      "intellij.platform.util.base",
      "intellij.platform.util.base.multiplatform",
      "intellij.platform.util.zip",
    )
    mavenArtifacts.validateForMavenCentralPublication = { module ->
      JewelMavenArtifacts.isPublishedJewelModule(module) || JewelMavenArtifacts.isPublishedPlatformDependency(module)
    }
    mavenArtifacts.patchCoordinates = { module, coordinates ->
      when {
        JewelMavenArtifacts.isPublishedJewelModule(module) -> JewelMavenArtifacts.patchCoordinates(module, coordinates)
        else -> coordinates
      }
    }
    mavenArtifacts.patchDependencies = { module, dependencies ->
      when {
        JewelMavenArtifacts.isPublishedJewelModule(module) -> JewelMavenArtifacts.patchDependencies(module, dependencies)
        else -> dependencies
      }
    }
    mavenArtifacts.addPomMetadata = { module, model ->
      when {
        JewelMavenArtifacts.isPublishedJewelModule(module) -> JewelMavenArtifacts.addPomMetadata(module, model)
        JewelMavenArtifacts.isPublishedPlatformDependency(module) -> JewelMavenArtifacts.addPlatformPomMetadata(module, model)
      }
    }
    mavenArtifacts.isJavadocJarRequired = {
      JewelMavenArtifacts.isPublishedPlatformDependency(it) ||
      (JewelMavenArtifacts.isPublishedJewelModule(it) && it.name != "intellij.platform.jewel.intUi.decoratedWindow")
    }
    mavenArtifacts.validate = { context, artifacts ->
      JewelMavenArtifacts.validate(context, artifacts)
    }

    versionCheckerConfig = lightJetClassVersions()
    baseDownloadUrl = "https://download.jetbrains.com/idea/"
    buildDocAuthoringAssets = true

    @Suppress("SpellCheckingInspection")
    qodanaProductProperties = QodanaProductProperties("QDJVMC", "Qodana Community for JVM")
    additionalVmOptions = persistentListOf("-Dllm.show.ai.promotion.window.on.start=false")
    // LightJet: default max heap 4096m instead of 2048m. Idle memory measured the same with both.
    customJvmMemoryOptions = mapOf("-Xmx" to "4096m")
  }

  override val baseFileName: String
    get() = "idea"

  override fun getProductContentDescriptor(): ProductModulesContentSpec = productModules {
    include(intellijCommunityBaseFragment(platformPrefix))
  }

  override suspend fun copyAdditionalFiles(targetDir: Path, context: BuildContext) {
    super.copyAdditionalFiles(targetDir, context)

    copyFileToDir(context.paths.communityHomeDir.resolve("LICENSE.txt"), targetDir)
    copyFileToDir(context.paths.communityHomeDir.resolve("NOTICE.txt"), targetDir)

    copyDir(
      sourceDir = context.paths.communityHomeDir.resolve("build/conf/ideaCE/common/bin"),
      targetDir = targetDir.resolve("bin"),
    )

    bundleExternalPlugins(context, targetDir)
  }

  protected open suspend fun bundleExternalPlugins(context: BuildContext, targetDirectory: Path) {}

  override fun createWindowsCustomizer(projectHome: Path): WindowsDistributionCustomizer = ideaCommunityWindowsCustomizer(communityHomeDir)

  override fun createLinuxCustomizer(projectHome: Path): LinuxDistributionCustomizer = ideaCommunityLinuxCustomizer(communityHomeDir)

  override fun createMacCustomizer(projectHome: Path): MacDistributionCustomizer = ideaCommunityMacCustomizer(communityHomeDir)

  override fun getSystemSelector(appInfo: ApplicationInfoProperties, buildNumber: String): String {
    val prefix = if (LIGHTJET_DEV) "LightJetDev" else "LightJet"
    return "$prefix${appInfo.majorVersion}.${appInfo.minorVersionMainPart}"
  }

  override fun getBaseArtifactName(appInfo: ApplicationInfoProperties, buildNumber: String): String =
    if (LIGHTJET_DEV) "LightJet-Dev-${appInfo.fullVersion}" else "LightJet-${appInfo.fullVersion}"

  override fun getOutputDirectoryName(appInfo: ApplicationInfoProperties): String = "idea-ce"
}

@Suppress("unused")
open class AndroidStudioProperties(communityHomeDir: Path) : IdeaCommunityProperties(communityHomeDir) {
  init {
    platformPrefix = "AndroidStudio"
    applicationInfoModule = "intellij.idea.android.customization"

    productLayout.productImplementationModules += "intellij.idea.android.customization"

    val defaultBundledPlugins = IDEA_BUNDLED_PLUGINS
      .removing("intellij.mcpserver")
      .removing("intellij.featuresTrainer")

    productLayout.bundledPluginModules = defaultBundledPlugins + persistentListOf(
      "intellij.android.compose-ide-plugin",
      "intellij.android.design-plugin.descriptor",
      "intellij.android.plugin.descriptor",
      "intellij.android.smali",
    )
  }

  override fun getProductContentDescriptor(): ProductModulesContentSpec = productModules {
    include(intellijCommunityBaseFragment(platformPrefix))
    // no community extensions
  }
}

/**
 * Base IntelliJ Community content fragment.
 * This fragment is composable - subclasses can include this and optionally add community extensions.
 */
fun intellijCommunityBaseFragment(platformPrefix: String? = null): ProductModulesContentSpec = productModules {
  if (platformPrefix == "AndroidStudio") {
    alias("com.intellij.modules.androidstudio")
  }
  else {
    alias("com.intellij.modules.idea")
    alias("com.intellij.modules.idea.community")
  }

  alias("com.intellij.modules.java-capable")
  alias("com.intellij.modules.python-core-capable")
  alias("com.intellij.modules.python-in-non-pycharm-ide-capable")

  if (platformPrefix != "AndroidStudio") {
    alias("com.intellij.platform.ide.provisioner")
  }

  include(CommunityProductFragments.javaIdeBaseFragment())

  // LightJet: no coverage, onboarding tours, settings import or tips of the day
  module("intellij.xml.xmlbeans")
  module("intellij.platform.customization.min")
  module("intellij.idea.customization.base")
  module("intellij.idea.customization.backend")

  if (System.getProperty("idea.platform.prefix") == "AndroidStudio") {
    module("intellij.idea.android.customization")
  }

  moduleSet(CommunityModuleSets.ideCommon())
  moduleSet(CommunityModuleSets.rdCommon())

  deprecatedInclude("intellij.idea.community.customization", "META-INF/community-customization.xml")
}

// LightJet: the same data folders on macOS and Windows. See docs/lightjet-versioning.md.
fun lightJetIdeaProperties(): Map<String, String> = mapOf(
  "idea.config.path" to "$LIGHTJET_HOME/config",
  "idea.plugins.path" to "$LIGHTJET_HOME/plugins",
  "idea.system.path" to "$LIGHTJET_HOME/system",
  "idea.log.path" to "$LIGHTJET_HOME/logs",
  "lightjet.project.config.path" to "$LIGHTJET_HOME/projects",
)

inline fun ideaCommunityWindowsCustomizer(
  projectHome: Path,
  configure: WindowsCustomizerBuilder.() -> Unit = {}
): WindowsDistributionCustomizer = windowsCustomizer(projectHome) {
  fileAssociations = listOf("java", "gradle", "groovy", "kt", "kts", "pom")

  fullName { "LightJet" }
  installDirNameHandler { "LightJet" }
  customIdeaProperties { lightJetIdeaProperties() }

  uninstallFeedbackUrl { appInfo ->
    "https://www.jetbrains.com/idea/uninstall/?edition=IC-${appInfo.majorVersion}.${appInfo.minorVersion}"
  }

  configure()
}

inline fun ideaCommunityMacCustomizer(
  projectHome: Path,
  configure: MacCustomizerBuilder.() -> Unit = {}
): MacDistributionCustomizer = macCustomizer(projectHome) {
  urlSchemes = listOf("idea")
  associateIpr = true
  fileAssociations = FileAssociation.from("java", "groovy", "kt", "kts")
  bundleIdentifier = if (LIGHTJET_DEV) "com.lightjet.dev" else "com.lightjet.app"
  customIdeaProperties { lightJetIdeaProperties() }

  rootDirectoryName { _, _ -> if (LIGHTJET_DEV) "LightJet Dev.app" else "LightJet.app" }

  executableFilePatterns { base, _, _, _ ->
    val kotlinExecutables = KotlinBinaries.kotlinCompilerExecutables
    (base + kotlinExecutables).filterNot { it == "plugins/**/*.sh" }
  }

  configure()
}

inline fun ideaCommunityLinuxCustomizer(
  projectHome: Path,
  configure: LinuxCustomizerBuilder.() -> Unit = {}
): LinuxDistributionCustomizer = linuxCustomizer(projectHome) {

  rootDirectoryName { _, _ -> "lightjet" }

  executableFilePatterns { base, _, _, _, _ ->
    base.plus(KotlinBinaries.kotlinCompilerExecutables).filterNot { it == "plugins/**/*.sh" }
  }

  configure()
}
