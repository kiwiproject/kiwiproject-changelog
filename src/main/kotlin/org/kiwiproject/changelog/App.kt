package org.kiwiproject.changelog

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.google.common.annotations.VisibleForTesting
import org.kiwiproject.changelog.config.ChangelogConfig
import org.kiwiproject.changelog.config.ConfigHelpers.buildCategoryConfig
import org.kiwiproject.changelog.config.ConfigHelpers.externalConfig
import org.kiwiproject.changelog.config.OutputType
import org.kiwiproject.changelog.config.RepoConfig
import org.kiwiproject.changelog.extension.preview
import org.kiwiproject.changelog.github.GitHubApi
import org.kiwiproject.changelog.github.GitHubMilestone
import org.kiwiproject.changelog.github.GitHubMilestoneManager
import org.kiwiproject.changelog.github.GitHubPagingHelper
import org.kiwiproject.changelog.github.GitHubReleaseManager
import org.kiwiproject.changelog.github.GitHubSearchManager
import io.github.oshai.kotlinlogging.KotlinLogging
import picocli.CommandLine
import picocli.CommandLine.Command
import picocli.CommandLine.ITypeConverter
import picocli.CommandLine.IVersionProvider
import picocli.CommandLine.Model
import picocli.CommandLine.Option
import picocli.CommandLine.ParameterException
import picocli.CommandLine.Spec
import picocli.CommandLine.TypeConversionException
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.io.path.readText
import kotlin.system.exitProcess

private val LOG = KotlinLogging.logger {}

@Command(
    name = "ChangelogGenerator",
    versionProvider = App.VersionProvider::class,
    mixinStandardHelpOptions = true,
    usageHelpAutoWidth = true,
    description = [
        "",
        "Generate a changelog for a specific GitHub milestone.",
        "",
        "Uses the GitHub REST API endpoints to search issues, pull requests, and commits.",
        "Composes the change log from issues and pull requests for a milestone.",
        "Uses the commits between revisions (tags) to find unique commit authors.",
        "",
        "Provides customization of the change log using labels associated with issues",
        "and pull requests, and lets you store that configuration in a YAML file.",
        "Labels can be associated with categories, and an emoji can be provided for",
        "each category. The category order can also be specified, as well as a default",
        "category when a label is not mapped to a category",
        "",
        "Provides various output options including to console, a file, or directly.",
        "to GitHub on the Releases page.",
        "",
        "You can also close the milestone on GitHub and/or create a new milestone.",
        "",
        "By default, a leading 'v' is stripped when creating the next milestone.",
        "This behavior can be disabled via --strip-v-prefix-from-next-milestone",
        "or by setting stripVPrefixFromNextMilestone to false in the external",
        "configuration file.",
        "",
        "Use the --use-tag-date-for-release option to get the release date from",
        "the Git tag. Annotated tags (using git tag -a) are required when using",
        "this option.",
        "",
        "For more information, see the README at",
        "https://github.com/kiwiproject/kiwiproject-changelog",
        "",
        "Options:",
        ""
    ]
)
class App : Runnable {

    class VersionProvider : IVersionProvider {
        override fun getVersion(): Array<String> {
            val implVersion = App::class.java.`package`.implementationVersion
            val version = implVersion ?: "[unknown]"
            return arrayOf(version)
        }
    }

    @Spec
    lateinit var spec: Model.CommandSpec

    // GitHub options
    @Option(
        names = ["-u", "--repo-host-url"],
        description = [$$"GitHub URL (default: ${DEFAULT-VALUE}))"],
        defaultValue = "https://github.com"
    )
    lateinit var repoHostUrl: String

    @Option(
        names = ["-a", "--repo-host-api-url"],
        description = [$$"URL for GitHub API (default: ${DEFAULT-VALUE})"],
        defaultValue = "https://api.github.com"
    )
    lateinit var repoHostApi: String

    // Authentication options
    @Option(
        names = ["-t", "--repo-host-token"],
        description = ["GitHub access token (can also be set via KIWI_CHANGELOG_TOKEN environment variable)"],
    )
    var token: String? = null

    // Repository options
    @Option(
        names = ["-r", "--repository"],
        description = ["Name of the GitHub repository (including organization)"],
        required = true
    )
    lateinit var repository: String

    @Option(
        names = ["-p", "--previous-rev"],
        description = ["Starting revision (tag) to search for commit authors"],
        required = true
    )
    lateinit var previousRevision: String

    @Option(
        names = ["-R", "--revision"],
        description = ["Ending revision (tag) to search for commit authors"],
        required = true
    )
    lateinit var revision: String

    // Output options

    @Option(
        names = ["-o", "--output-type"],
        description = [$$"How the changelog should be output: ${COMPLETION-CANDIDATES}"],
        converter = [OutputTypeConverter::class]
    )
    var outputType: OutputType = OutputType.CONSOLE

    class OutputTypeConverter : ITypeConverter<OutputType> {
        override fun convert(value: String): OutputType {
            try {
                return OutputType.valueOf(value.uppercase())
            } catch (_: Exception) {
                throw TypeConversionException(
                    "expected one of ${OutputType.entriesAsString()} (case-insensitive) but was '${value}'")
            }
        }
    }

    @Option(
        names = ["-f", "--output-file"],
        description = ["Location for file to output the change log. Only needed if output type is file."]
    )
    var outputFile: String? = null

    // Category Options
    @Option(
        names = ["-c", "--default-category"],
        description = ["Default category to put issues into if a mapping is not provided"],
    )
    var defaultCategory: String? = null

    @Option(
        names = ["-m", "--mapping"],
        description = ["Map a label to a category (format = label:category)"]
    )
    var labelToCategoryMappings: List<String> = listOf()

    @Option(
        names = ["-O", "--category-order"],
        description = ["The order to display the categories. Order is the order of these options"]
    )
    var categoryOrder: List<String> = listOf()

    @Option(
        names = ["-e", "--emoji-mapping"],
        description = ["Map a category to an emoji"]
    )
    var categoryToEmojiMappings: List<String> = listOf()

    // External configuration

    @Option(
        names = ["-n", "--config-file"],
        description = ["The configuration file to use"]
    )
    var configFile: String? = null

    @Option(
        names = ["-g", "--ignore-config-files"],
        description = ["When set, ignores standard configuration file locations"],
    )
    var ignoreConfigFiles: Boolean = false

    //  Milestone options

    @Option(
        names = ["-C", "--close-milestone"],
        negatable = true,
        description = ["When set, the milestone associated with the revision is closed.",
            "Use --no-close-milestone to override a closeMilestone: true setting in the configuration file."]
    )
    var closeMilestone: Boolean? = null

    @Option(
        names = ["-M", "--milestone"],
        description = [
            "This option lets you specify the milestone.",
            "If not specified, the milestone is assumed to be the revision without a leading 'v'.",
            "For example, the default milestone for revision v1.4.2 is 1.4.2"
        ]
    )
    var milestone: String? = null

    @Option(
        names = ["-N", "--create-next-milestone"],
        description = ["The title of the milestone to create, e.g., 4.2.0.",
            "By default, a leading 'v' is stripped (see --strip-v-prefix-from-next-milestone)."]
    )
    var createNextMilestone: String? = null

    @Option(
        names = ["--strip-v-prefix-from-next-milestone"],
        description = ["Whether to strip a leading 'v' from the next milestone title.",
            "Only applies when --create-next-milestone is specified (default: true)."],
    )
    var stripVPrefixFromNextMilestone: Boolean? = null

    @Option(
        names = ["--add-v-prefix-to-revisions"],
        description = ["Whether to add a leading 'v' to the previous and current revision if not already present (default: false)."]
    )
    var addVPrefixToRevisions: Boolean? = null

    // Output formatting options

    @Option(
        names = ["--hyperlinks"],
        negatable = true,
        description = ["Whether to render URLs as OSC 8 hyperlinks in terminal status messages.",
            "Only takes effect in terminals that support OSC 8 hyperlinks (default: false).",
            "Use --no-hyperlinks to override a hyperlinks: true setting in the configuration file."]
    )
    var hyperlinks: Boolean? = null

    @Option(
        names = ["--add-milestone-link"],
        negatable = true,
        description = ["When set, appends a link to the closed milestone issues at the end of the generated changelog.",
            "Use --no-add-milestone-link to override an addMilestoneLink: true setting in the configuration file."]
    )
    var addMilestoneLink: Boolean? = null

    @Option(
        names = ["--expand-dependabot-groups"],
        negatable = true,
        description = ["Whether to expand grouped Dependabot pull requests into the individual dependency updates",
            "they contain (default: true).",
            "Use --no-expand-dependabot-groups to list each grouped pull request as a single change, or to",
            "override an expandDependabotGroups: true setting in the configuration file."]
    )
    var expandDependabotGroups: Boolean? = null

    // Summary options

    @Option(
        names = ["-s", "--summary"],
        description = ["Summary text to include at the top of the generated changelog"]
    )
    var summary: String? = null

    @Option(
        names = ["-y", "--summary-file"],
        description = ["Path to a file containing summary text to include at the top of the generated changelog"]
    )
    var summaryFile: String? = null

    @Option(
        names = ["--use-tag-date-for-release"],
        description = ["Use the annotated Git tag date as the release date in the changelog."]
    )
    var useTagDateForRelease: Boolean? = null

    // Debug options

    @Option(
        names = ["-d", "--debug-args"],
        description = ["Prints the value of all arguments that would have been used, then exits"]
    )
    var debugArgs = false

    /**
     * Generate the changelog.
     */
    override fun run() {
        if (debugArgs) {
            printArgValues()
            return
        }

        try {
            runChangelog()
        } catch (e: Exception) {
            LOG.error(e) { "Changelog generation failed: ${e.message}" }
            throw e
        }
    }

    private fun runChangelog() {
        println("⚙️  Generating change log for version $revision")

        val githubToken = token ?: System.getenv("KIWI_CHANGELOG_TOKEN")
        check(githubToken != null) {
            "GitHub token must be provided as command line option or KIWI_CHANGELOG_TOKEN environment variable"
        }

        // Get an external configuration if one exists
        println("🛠️  Getting configuration information")
        val currentDirectory = File(".").absoluteFile.parentFile
        val userHomeDirectory = File(System.getProperty("user.home"))
        val externalConfig = externalConfig(currentDirectory, userHomeDirectory, configFile, ignoreConfigFiles)

        val categoryConfig = buildCategoryConfig(
            labelToCategoryMappings,
            categoryToEmojiMappings,
            categoryOrder,
            defaultCategory,
            externalConfig
        )
        val shouldAddVPrefix = addVPrefixToRevisions ?: externalConfig.addVPrefixToRevisions
        val repoConfig = RepoConfig(
            repoHostUrl,
            repoHostApi,
            githubToken,
            normalizeRepository(repository),
            normalizeRevision(previousRevision, shouldAddVPrefix),
            normalizeRevision(revision, shouldAddVPrefix),
            milestone
        )

        if (outputType == OutputType.FILE) {
            check(outputFile != null) { "output file is required when output type is FILE" }
        }
        val out = outputFile?.let { File(it) }

        val githubApi = GitHubApi(githubToken)
        val mapper = jacksonObjectMapper()
        val milestoneManager = GitHubMilestoneManager(repoConfig, githubApi, mapper)

        val shouldAddMilestoneLink = addMilestoneLink ?: externalConfig.addMilestoneLink
        val milestoneLink = resolveMilestoneLink(shouldAddMilestoneLink, repoConfig, milestoneManager)

        val useTagDate = useTagDateForRelease ?: externalConfig.useTagDateForRelease
        val shouldExpandDependabotGroups = expandDependabotGroups ?: externalConfig.expandDependabotGroups
        val changeLogConfig = ChangelogConfig(
            useTagDateForRelease = useTagDate,
            outputType = outputType,
            outputFile = out,
            categoryConfig = categoryConfig,
            summary = resolveSummary(summary, summaryFile, spec),
            milestoneLink = milestoneLink,
            expandDependabotGroups = shouldExpandDependabotGroups
        )

        val releaseManager = GitHubReleaseManager(repoConfig, githubApi, mapper)
        val gitHubPagingHelper = GitHubPagingHelper()
        val searchManager = GitHubSearchManager(repoConfig, githubApi, gitHubPagingHelper, mapper)

        println("⚙️  Gathering information for change log")
        val generateResult = ChangelogGenerator(repoConfig, changeLogConfig, releaseManager, searchManager).generate()

        println("✅ Generated change log for release ${repoConfig.milestone()}")
        println()
        println("📈 Release stats:")
        println("✔ Number of changes (issues/PRs): ${generateResult.changeCount}")
        println("✔ Unique authors: ${generateResult.uniqueAuthorCount}")
        println("✔ Number of commits: ${generateResult.commitCount}")

        // Optional: close the milestone
        val shouldCloseMilestone = closeMilestone ?: externalConfig.closeMilestone
        val shouldUseHyperlinks = hyperlinks ?: externalConfig.hyperlinks
        if (shouldCloseMilestone) {
            println("⚙️  Closing milestone ${repoConfig.milestone()}")
            when (val result = closeMilestone(repoConfig, milestone, milestoneManager)) {
                is CloseMilestoneResult.Closed ->
                    println("✅ Closed milestone ${result.milestone.title}. See it at ${formatUrl(result.milestone.htmlUrl, shouldUseHyperlinks)}")
                is CloseMilestoneResult.AlreadyClosed ->
                    println("⚠️  Milestone ${result.milestone.title} is already closed. Skipping.")
                is CloseMilestoneResult.NotFound ->
                    println("⚠️  Milestone ${result.title} not found. Skipping.")
            }
        }

        // Optional: create a new milestone
        if (createNextMilestone != null) {
            val shouldStripV = stripVPrefixFromNextMilestone ?: externalConfig.stripVPrefixFromNextMilestone
            val finalNextMilestone = resolveNextMilestone(createNextMilestone!!, shouldStripV)
            val newMilestone = createMilestone(finalNextMilestone, milestoneManager)
            println("✅ Created new milestone ${newMilestone.title}. See it at ${formatUrl(newMilestone.htmlUrl, shouldUseHyperlinks)}")
        }

        println("🍻 Cheers!")
    }

    private fun printArgValues() {
        println()
        println("ℹ️  Arguments:")

        // GitHub options
        println("✔ repoHostUrl = $repoHostUrl")
        println("✔ repoHostApi = $repoHostApi")
        println("✔ token = $token")

        // Repository options
        println("✔ repository = $repository")
        println("✔ previousRevision = $previousRevision")
        println("✔ revision = $revision")

        // Output options
        println("✔ outputType = $outputType")
        println("✔ outputFile = $outputFile")

        // Changelog content options
        println("✔ summary = ${summary?.preview()}")
        println("✔ summaryFile = $summaryFile")

        // Category options
        println("✔ defaultCategory = $defaultCategory")
        println("✔ labelToCategoryMappings = $labelToCategoryMappings")
        println("✔ categoryToEmojiMappings = $categoryToEmojiMappings")
        println("✔ categoryOrder = $categoryOrder")

        // External configuration
        println("✔ configFile = $configFile")
        println("✔ ignoreConfigFiles = $ignoreConfigFiles")

        // Milestone options
        println("✔ milestone = $milestone")
        println("✔ createNextMilestone = $createNextMilestone")
        println("✔ closeMilestone = $closeMilestone")
        println("✔ stripVPrefixFromNextMilestone = $stripVPrefixFromNextMilestone")
        println("✔ addVPrefixToRevisions = $addVPrefixToRevisions")
        println("✔ hyperlinks = $hyperlinks")
        println("✔ addMilestoneLink = $addMilestoneLink")
        println("✔ expandDependabotGroups = $expandDependabotGroups")

        // Debug options
        println("✔ debugArgs = $debugArgs")

        println("----------")
    }

    companion object {
        @JvmStatic
        fun main(args: Array<String>) {
            val appResult = execute(args)
            exitProcess(appResult.exitCode)
        }

        @VisibleForTesting
        internal fun execute(args: Array<String>): AppResult {
            val app = App()
            val exitCode = CommandLine(app).execute(*args)
            return AppResult(exitCode, app)
        }

        @VisibleForTesting
        internal data class AppResult(val exitCode: Int, val app: App)

        @VisibleForTesting
        fun formatUrl(url: String, hyperlinks: Boolean): String =
            if (hyperlinks) "\u001B]8;;$url\u001B\\$url\u001B]8;;\u001B\\" else url

        @VisibleForTesting
        fun normalizeRepository(repository: String): String = repository.trim('/')

        @VisibleForTesting
        fun normalizeRevision(revision: String, addVPrefix: Boolean): String =
            if (addVPrefix && !revision.startsWith("v")) "v$revision" else revision

        @VisibleForTesting
        fun resolveNextMilestone(title: String, stripVPrefix: Boolean): String {
            return if (stripVPrefix && title.startsWith("v")) {
                title.substring(1)
            } else {
                title
            }
        }

        @VisibleForTesting
        fun resolveSummary(summary: String?, summaryFile: String?, spec: Model.CommandSpec): String? {
            val commandLine = spec.commandLine()

            if (summary != null && summaryFile != null) {
                throw ParameterException(commandLine, "Only one of --summary or --summary-file may be specified")
            }

            return when {
                summary != null -> summary
                summaryFile != null -> readSummaryFile(summaryFile, commandLine)
                else -> null
            }
        }

        private fun readSummaryFile(summaryFile: String, commandLine: CommandLine): String {
            val path = Paths.get(summaryFile)
            return when {
                !Files.exists(path) ->
                    throw ParameterException(commandLine, "Summary file does not exist: $summaryFile")

                !Files.isRegularFile(path) ->
                    throw ParameterException(commandLine, "Summary file is not a regular file: $summaryFile")

                !Files.isReadable(path) ->
                    throw ParameterException(commandLine, "Summary file is not readable: $summaryFile")

                else -> path.readText()
            }
        }

        @VisibleForTesting
        fun closeMilestone(
            repoConfig: RepoConfig,
            maybeMilestoneTitle: String?,
            milestoneManager: GitHubMilestoneManager
        ): CloseMilestoneResult {
            val milestoneTitle = maybeMilestoneTitle ?: repoConfig.milestone()

            val openMilestone = milestoneManager.getOpenMilestoneByTitleOrNull(milestoneTitle)
            if (openMilestone != null) {
                val closed = milestoneManager.closeMilestone(openMilestone.number)
                return CloseMilestoneResult.Closed(closed)
            }

            val closedMilestone = milestoneManager.getClosedMilestoneByTitleOrNull(milestoneTitle)
            if (closedMilestone != null) {
                return CloseMilestoneResult.AlreadyClosed(closedMilestone)
            }

            return CloseMilestoneResult.NotFound(milestoneTitle)
        }

        @VisibleForTesting
        fun createMilestone(title: String, milestoneManager: GitHubMilestoneManager): GitHubMilestone {
            println("⚙️  Creating new milestone $title")

            val maybeMilestone = milestoneManager.getOpenMilestoneByTitleOrNull(title)
            if (maybeMilestone != null) {
                println("⚠️  Milestone $title already exists. Returning it.")
                return maybeMilestone
            }

            return milestoneManager.createMilestone(title)
        }

        @VisibleForTesting
        fun resolveMilestoneLink(
            shouldAddMilestoneLink: Boolean,
            repoConfig: RepoConfig,
            milestoneManager: GitHubMilestoneManager
        ): String? {
            if (!shouldAddMilestoneLink) return null

            val milestoneTitle = repoConfig.milestone()
            LOG.debug { "Looking up milestone '$milestoneTitle' to build milestone link" }
            val milestone = milestoneManager.getOpenMilestoneByTitleOrNull(milestoneTitle)

            return if (milestone != null) {
                "${milestone.htmlUrl}?closed=1"
            } else {
                LOG.warn { "Milestone '$milestoneTitle' not found; milestone link will not be added to changelog" }
                println("⚠️  Milestone '$milestoneTitle' not found; milestone link will not be added to changelog")
                null
            }
        }
    }
}

sealed class CloseMilestoneResult {
    data class Closed(val milestone: GitHubMilestone) : CloseMilestoneResult()
    data class AlreadyClosed(val milestone: GitHubMilestone) : CloseMilestoneResult()
    data class NotFound(val title: String) : CloseMilestoneResult()
}
