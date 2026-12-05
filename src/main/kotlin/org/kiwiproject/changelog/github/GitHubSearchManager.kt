package org.kiwiproject.changelog.github

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.google.common.annotations.VisibleForTesting
import io.github.oshai.kotlinlogging.KotlinLogging
import org.kiwiproject.changelog.config.RepoConfig
import org.kiwiproject.changelog.extension.getInt
import org.kiwiproject.changelog.extension.getListOfMaps
import org.kiwiproject.changelog.extension.getMap
import org.kiwiproject.changelog.extension.getString
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicInteger

private val LOG = KotlinLogging.logger {}

class GitHubSearchManager(
    private val repoConfig: RepoConfig,
    private val api: GitHubApi,
    private val githubPagingHelper: GitHubPagingHelper,
    private val mapper: ObjectMapper
) {

    /**
     * Find the issues and pull requests in the given milestone.
     *
     * @param milestoneTitle the milestone title
     * @param expandDependabotGroups whether to find the individual dependency updates in grouped Dependabot
     * pull requests (default: true)
     */
    fun findIssuesByMilestone(milestoneTitle: String, expandDependabotGroups: Boolean = true): List<GitHubIssue> {
        val allIssuesAndPulls = mutableListOf<GitHubIssue>()
        val totalCount = AtomicInteger()

        // Implementation note:
        // Here, we make separate requests for issues and pull requests
        // to avoid getting a 422 Unprocessable Entity. See the Note
        // in the "Search issues and pull requests" section of the
        // "REST API endpoints for search" page in the documentation
        // stating that requests made with a user access token must
        // include "is:issue" or "is:pull-request" in the query (q).
        //
        // ref: https://docs.github.com/en/rest/search/search?apiVersion=2022-11-28#search-issues-and-pull-requests

        accumulateByType(IssueType.ISSUE, milestoneTitle, expandDependabotGroups, allIssuesAndPulls, totalCount)
        accumulateByType(IssueType.PULL_REQUEST, milestoneTitle, expandDependabotGroups, allIssuesAndPulls, totalCount)

        checkExpectedNumberOfIssues(allIssuesAndPulls.size, totalCount.get())

        return allIssuesAndPulls.sortedByDescending { it.createdAt }
    }

    private fun accumulateByType(
        type: IssueType,
        milestoneTitle: String,
        expandDependabotGroups: Boolean,
        allIssues: MutableList<GitHubIssue>,
        totalCount: AtomicInteger
    ) {
        val firstPageUrl = createSearchUrl(milestoneTitle, type)

        githubPagingHelper.paginate(api, firstPageUrl) { page, response ->
            val responseContent = mapper.readValue<Map<String, Any>>(response.content)

            if (page == 1) {
                val count = responseContent["total_count"] as Int
                LOG.debug { "Search for ${type.searchQualifier}s in milestone '$milestoneTitle' found $count total" }
                totalCount.addAndGet(count)
            }

            val items = responseContent.getListOfMaps("items")
            val issues = items.map { item ->
                val title = item.getString("title")
                val number = item.getInt("number")
                val htmlUrl = item.getString("html_url")
                val createdAt = ZonedDateTime.parse(item.getString("created_at"))
                val labelNames = getLabels(item)

                val userMap = item.getMap("user")
                val login = userMap.getString("login")
                val userHtmlUrl = userMap.getString("html_url")
                val user = GitHubUser(login, login, userHtmlUrl)

                val dependencyUpdates = when (type) {
                    IssueType.PULL_REQUEST ->
                        if (expandDependabotGroups) tryParseUpdatesIfGrouped(title, number, item) else emptyList()
                    IssueType.ISSUE -> emptyList()
                }

                GitHubIssue(type, title, number, htmlUrl, labelNames, user, createdAt, dependencyUpdates)
            }

            allIssues.addAll(issues)
        }
    }

    @VisibleForTesting
    internal fun checkExpectedNumberOfIssues(numIssues: Int, totalCount: Int) {
        check(numIssues == totalCount) { "Expected $totalCount issues but have $numIssues" }
    }

    private fun createSearchUrl(milestoneTitle: String, type: IssueType): String =
        "${repoConfig.apiUrl}/search/issues?q=repo:${repoConfig.repository}+milestone:${milestoneTitle}+is:${type.searchQualifier}&per_page=100&page=1"

    private fun getLabels(item: Map<String, Any>): List<String> {
        val labels = item.getListOfMaps("labels")
        return labels.map { it["name"] as String }
    }

    fun findUniqueAuthorsInCommitsBetween(base: String, head: String): CommitAuthorsResult {
        LOG.debug { "Finding unique commit authors between $base and $head" }
        val authors = mutableSetOf<GitHubUser>()
        val firstPageUrl = createCompareCommitsUrl(base, head)
        var totalCommits = 0

        githubPagingHelper.paginate(api, firstPageUrl) { _, response ->
            val responseContent = mapper.readValue<Map<String, Any>>(response.content)

            val commitsOnPage = responseContent["total_commits"] as Int
            totalCommits += commitsOnPage

            val commits: List<Map<String, Any>> = responseContent.getListOfMaps("commits")
            val pageOfUniqueAuthors = commits.map(::gitHubUserFromCommit).toSet()

            authors.addAll(pageOfUniqueAuthors)
        }

        LOG.debug { "Found ${authors.size} unique authors across $totalCommits commits between $base and $head" }
        return CommitAuthorsResult(authors, totalCommits)
    }

    @VisibleForTesting
    internal fun gitHubUserFromCommit(commitContainer: Map<String, Any>): GitHubUser {
        // response schema:
        // commits/commit/author/name
        // commits/author/login
        // commits/author/html_url

        val authorName = getAuthorName(commitContainer)

        // We have seen "author" be null in the "real world", so we have to handle it.
        // The scenario that we observed seems to be the result of commits by the same
        // user, but some commits were under a previous email. Since the user has a
        // different email in GitHub from the earlier commit, maybe this causes the
        // author to be null because it can't be linked by the commit email.
        //
        // We can only get the login and html_url from the "author" directly under each
        // object in the "commits" array. If we can't get them, then create a user
        // that only contains a name.
        return if (commitContainer["author"] != null) {
            gitHubUserFrom(authorName, commitContainer)
        } else {
            val message = "Commit has null author: API: ${commitContainer["url"]}, HTML: ${commitContainer["html_url"]}"
            LOG.warn { message }
            println("⚠️  WARN: $message")
            GitHubUser(authorName, null, null)
        }
    }

    private fun getAuthorName(commitContainer: Map<String, Any>): String {
        return commitContainer.getMap("commit").getMap("author").getString("name")
    }

    private fun gitHubUserFrom(authorName: String, commitContainer: Map<String, Any>): GitHubUser {
        val author = commitContainer.getMap("author")
        val login = author.getString("login")
        val htmlUrl = author.getString("html_url")
        return GitHubUser(authorName, login, htmlUrl)
    }

    data class CommitAuthorsResult(val authors: Set<GitHubUser>, val totalCommits: Int)

    private fun createCompareCommitsUrl(base: String, head: String): String =
        "${repoConfig.apiUrl}/repos/${repoConfig.repository}/compare/${base}...${head}?per_page=100&page=1"

    fun findAnnotatedTag(tagName: String): GitHubTag {
        LOG.debug { "Finding annotated tag '$tagName'" }
        // Get the tag reference and extract the tag object URL
        val tagRefUrl = "${repoConfig.apiUrl}/repos/${repoConfig.repository}/git/refs/tags/$tagName"
        val tagRefResponse = api.get(tagRefUrl)
        check(tagRefResponse.statusCode == 200) {
            "Get tag $tagName was unsuccessful. Status: ${tagRefResponse.statusCode}. Text: ${tagRefResponse.content}"
        }

        val tagRefData = mapper.readValue<Map<String, Any>>(tagRefResponse.content)
        val objectData = tagRefData.getMap("object")
        val type = objectData.getString("type")
        check(type == "tag") {
            "Expected annotated tag for '$tagName' but got type '$type'. Only annotated tags are supported (use git tag -a)."
        }
        val tagUrl = getTagObjectUrl(objectData)

        // Now get the tag object and extract the tag date
        val tagResponse = api.get(tagUrl)
        check(tagResponse.statusCode == 200) {
            "Get tag object was unsuccessful. Status: ${tagResponse.statusCode}. Text: ${tagResponse.content}"
        }

        val tagData = mapper.readValue<Map<String, Any>>(tagResponse.content)
        val tagger = tagData.getMap("tagger")
        val date = ZonedDateTime.parse(tagger.getString("date"))
        LOG.debug { "Annotated tag '$tagName' has date $date" }
        return GitHubTag(tagName, date)
    }

    @VisibleForTesting
    internal fun getTagObjectUrl(objectData: Map<String, Any>): String = objectData.getString("url")
}

/**
 * The kinds of items returned by the GitHub search API, with the value used in the "is:" search qualifier.
 */
enum class IssueType(val searchQualifier: String) {
    ISSUE("issue"),
    PULL_REQUEST("pull-request")
}

data class GitHubIssue(
    val type: IssueType,
    val title: String,
    val number: Int,
    val htmlUrl: String,
    val labels: List<String>,
    val user: GitHubUser?,
    val createdAt: ZonedDateTime,
    /** Populated only for grouped Dependabot pull requests; otherwise empty. */
    val dependencyUpdates: List<DependencyUpdate> = emptyList()
)

data class GitHubUser(
    val name: String,
    val login: String?,
    val htmlUrl: String?
) {

    fun asMarkdown(): String {
        return if (htmlUrl != null) "[$name](${htmlUrl})" else name
    }
}

data class DependencyUpdate(val prefix: String, val groupAndArtifact: String, val from: String, val to: String) {
    /** A single-dependency title, e.g. "chore(deps): bump g:a from 1.0.0 to 1.1.0" */
    fun title() = "$prefix: bump $groupAndArtifact from $from to $to"
}

data class GitHubTag(val name: String,
                     val createdAt: ZonedDateTime)

@VisibleForTesting
internal fun tryParseUpdatesIfGrouped(
    title: String,
    number: Int,
    item: Map<String, Any>
): List<DependencyUpdate> = try {
    parseUpdatesIfGrouped(title, number, item["body"] as? String)
} catch (e: Exception) {
    LOG.warn(e) { "Unable to expand updates for PR #$number; using original PR" }
    emptyList()
}

@VisibleForTesting
internal fun parseUpdatesIfGrouped(title: String, number: Int, body: String?): List<DependencyUpdate> {
    if (body.isNullOrBlank()) return emptyList()

    val pr = parseGroupedTitle(title) ?: return emptyList()
    val updates = parseUpdates(body, pr.prefix)
    if (updates.size != pr.updateCount) {
        LOG.warn { "Expected ${pr.updateCount} updates in '${pr.groupName}' (#$number) but parsed ${updates.size}" }
        return emptyList()
    }
    return updates
}

private data class GroupedPr(val prefix: String, val groupName: String, val updateCount: Int)

private val GROUP_TITLE_REGEX = Regex(
    """^(?<prefix>\S+): bump the (?<group>\S+) group (?:across \d+ director(?:y|ies) )?with (?<count>\d+) updates?$"""
)

private fun parseGroupedTitle(title: String): GroupedPr? =
    GROUP_TITLE_REGEX.matchEntire(title)?.let { m ->
        GroupedPr(
            prefix = m.groups["prefix"]!!.value,
            groupName = m.groups["group"]!!.value,
            updateCount = m.groups["count"]!!.value.toInt(),
        )
    }

private val UPDATES_REGEX = Regex("""^Updates `([^`]+)` from (\S+) to (\S+)""", RegexOption.MULTILINE)

private fun parseUpdates(prBody: String, prefix: String): List<DependencyUpdate> =
    UPDATES_REGEX.findAll(prBody)
        .map { it.destructured }
        .map { (ga, from, to) -> DependencyUpdate(prefix, ga, from, to) }
        .distinct() // Dependabot repeats a line when one version property drives several declarations
        .toList()

