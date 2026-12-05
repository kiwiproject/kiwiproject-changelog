package org.kiwiproject.changelog.github

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.apache.commons.lang3.RandomStringUtils
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatIllegalStateException
import org.assertj.core.api.Assertions.tuple
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertAll
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.kiwiproject.changelog.MockWebServerExtension
import org.kiwiproject.changelog.config.RepoConfig
import org.kiwiproject.changelog.extension.addGitHubRateLimitHeaders
import org.kiwiproject.changelog.extension.addJsonContentTypeHeader
import org.kiwiproject.changelog.extension.assertNoMoreRequests
import org.kiwiproject.changelog.extension.takeRequestWith1SecTimeout
import org.kiwiproject.changelog.extension.urlWithoutTrailingSlashAsString
import org.kiwiproject.test.junit.jupiter.ClearBoxTest
import org.kiwiproject.test.util.Fixtures.fixture
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.spy

@DisplayName("GitHubSearchManager")
class GitHubSearchManagerTest {

    private lateinit var server: MockWebServer
    private lateinit var repoConfig: RepoConfig
    private lateinit var searchManager: GitHubSearchManager
    private val mapper = jacksonObjectMapper()

    @RegisterExtension
    val mockWebServerExtension = MockWebServerExtension()

    @BeforeEach
    fun setUp() {
        server = mockWebServerExtension.server

        val token = RandomStringUtils.secure().nextAlphanumeric(40)
        repoConfig = RepoConfig(
            "https://fake-github.com",
            server.urlWithoutTrailingSlashAsString(),
            token,
            "kiwiproject/kiwiproject-changelog",
            "v0.11.0",
            "v0.12.0",
            milestone = null
        )

        searchManager = GitHubSearchManager(repoConfig, GitHubApi(token), GitHubPagingHelper(), mapper)
    }

    @Nested
    inner class FindIssuesByMilestone {

        @Test
        fun shouldFindIssuesAndPullRequestsForTheMilestone() {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(fixture("github-search-issues-for-milestone.json"))
                    .addJsonContentTypeHeader()
                    .addGitHubRateLimitHeaders()
            )

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(fixture("github-search-pull-requests-for-milestone.json"))
                    .addJsonContentTypeHeader()
                    .addGitHubRateLimitHeaders()
            )

            val issues = searchManager.findIssuesByMilestone("0.12.0")

            assertAll(
                { assertThat(issues.size).isEqualTo(9) },
                {
                    assertThat(issues)
                        .extracting("title", "number", "labels")
                        .contains(
                            tuple(
                                "Use BOMs for Jackson and Kotlin to prevent dependency convergence errors",
                                193,
                                listOf("enhancement", "dependencies")
                            ),
                            tuple(
                                "Bump org.kiwiproject:kiwi-parent from 3.0.15 to 3.0.16",
                                189,
                                listOf("dependencies", "java")
                            ),
                            tuple(
                                "Add curl-based install instructions to the README",
                                185,
                                listOf("documentation")
                            )
                        )
                }
            )

            val issueRequest = server.takeRequestWith1SecTimeout()
            assertAll(
                { assertThat(issueRequest.method).isEqualTo("GET") },
                {
                    assertThat(issueRequest.path).isEqualTo(
                        "/search/issues?q=repo:kiwiproject/kiwiproject-changelog+milestone:0.12.0+is:issue&per_page=100&page=1"
                    )
                }
            )

            val pullRequestsRequest = server.takeRequestWith1SecTimeout()
            assertAll(
                { assertThat(pullRequestsRequest.method).isEqualTo("GET") },
                {
                    assertThat(pullRequestsRequest.path).isEqualTo(
                        "/search/issues?q=repo:kiwiproject/kiwiproject-changelog+milestone:0.12.0+is:pull-request&per_page=100&page=1"
                    )
                }
            )

            server.assertNoMoreRequests()
        }

        @Test
        fun shouldFindIssuesAndPullRequestsForTheMilestone_whenHasGroupedDependabotPullRequests() {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(fixture("github-search-issues-for-milestone-dependabot-grouped.json"))
                    .addJsonContentTypeHeader()
                    .addGitHubRateLimitHeaders()
            )

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(fixture("github-search-pull-requests-for-milestone-dependabot-grouped.json"))
                    .addJsonContentTypeHeader()
                    .addGitHubRateLimitHeaders()
            )

            val issues = searchManager.findIssuesByMilestone("3.3.6")

            assertThat(issues.size).isEqualTo(5)

            assertAll(
                {
                    assertThat(issues)
                        .extracting("type", "title", "number")
                        .containsExactly(
                            tuple(
                                IssueType.ISSUE,
                                "chore(deps): bump org.kiwiproject:kiwi-parent from 3.0.45 to 3.0.46",
                                1571
                            ),
                            tuple(
                                IssueType.PULL_REQUEST,
                                "chore(deps): bump error-prone-annotations, jackson3, okhttp, spring",
                                1570
                            ),
                            tuple(
                                IssueType.PULL_REQUEST,
                                "chore(deps): bump the prod-deps group with 3 updates",
                                1569
                            ),
                            tuple(
                                IssueType.PULL_REQUEST,
                                "chore(deps): bump the prod-deps group with 7 updates",
                                1568
                            ),
                            tuple(
                                IssueType.PULL_REQUEST,
                                "chore(deps): bump org.codehaus.woodstox:stax2-api from 4.3.1 to 4.3.2 in the prod-deps group",
                                1567
                            )
                        )
                },
                { assertThat(issues[0].dependencyUpdates).hasSize(0) },
                { assertThat(issues[1].dependencyUpdates).hasSize(0) },
                { assertThat(issues[2].dependencyUpdates).hasSize(3) },
                { assertThat(issues[3].dependencyUpdates).hasSize(7) },
                { assertThat(issues[4].dependencyUpdates).hasSize(0) },
            )

            val issueRequest = server.takeRequestWith1SecTimeout()
            assertAll(
                { assertThat(issueRequest.method).isEqualTo("GET") },
                {
                    assertThat(issueRequest.path).isEqualTo(
                        "/search/issues?q=repo:kiwiproject/kiwiproject-changelog+milestone:3.3.6+is:issue&per_page=100&page=1"
                    )
                }
            )

            val pullRequestsRequest = server.takeRequestWith1SecTimeout()
            assertAll(
                { assertThat(pullRequestsRequest.method).isEqualTo("GET") },
                {
                    assertThat(pullRequestsRequest.path).isEqualTo(
                        "/search/issues?q=repo:kiwiproject/kiwiproject-changelog+milestone:3.3.6+is:pull-request&per_page=100&page=1"
                    )
                }
            )

            server.assertNoMoreRequests()
        }

        @Test
        fun shouldNotExpandGroupedDependabotPullRequests_whenExpansionIsDisabled() {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(fixture("github-search-issues-for-milestone-dependabot-grouped.json"))
                    .addJsonContentTypeHeader()
                    .addGitHubRateLimitHeaders()
            )

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(fixture("github-search-pull-requests-for-milestone-dependabot-grouped.json"))
                    .addJsonContentTypeHeader()
                    .addGitHubRateLimitHeaders()
            )

            val issues = searchManager.findIssuesByMilestone("3.3.6", expandDependabotGroups = false)

            assertAll(
                { assertThat(issues).hasSize(5) },
                { assertThat(issues).allSatisfy { assertThat(it.dependencyUpdates).isEmpty() } }
            )
        }

        @Test
        fun shouldPaginate() {
            // One "type:issue" request
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(getIssuesSearchResponseJsonForPageOne())
                    .addJsonContentTypeHeader()
                    .addGitHubRateLimitHeaders()
            )

            // Two "type:pull-request" requests

            // Add the "Link" header and inject the MockWebServer URL
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(getPullRequestSearchResponseJsonForPage(1))
                    .addHeader(
                        "Link",
                        "<${server.urlWithoutTrailingSlashAsString()}/search/issues?q=repo:kiwiproject%2Fchampagne-service+milestone:0.1.0+is:pull-request&per_page=5&page=2>; rel=\"next\", <https://api.github.com/search/issues?q=repo:kiwiproject%2Fchampagne-service+milestone:0.1.0&per_page=5&page=93>; rel=\"last\""
                    )
                    .addJsonContentTypeHeader()
                    .addGitHubRateLimitHeaders()
            )

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(getPullRequestSearchResponseJsonForPage(2))
                    .addJsonContentTypeHeader()
                    .addGitHubRateLimitHeaders()
            )

            val issues = searchManager.findIssuesByMilestone("0.12.0")
            assertThat(issues).hasSize(15)

            // Verify we sent two requests
            val request1 = server.takeRequestWith1SecTimeout()
            val request2 = server.takeRequestWith1SecTimeout()
            val request3 = server.takeRequestWith1SecTimeout()
            assertAll(
                { assertThat(request1.method).isEqualTo("GET") },
                {
                    assertThat(request1.path)
                        .startsWith("/search/issues")
                        .contains("is:issue")
                        .endsWith("page=1")
                },
                { assertThat(request2.method).isEqualTo("GET") },
                {
                    assertThat(request2.path)
                        .startsWith("/search/issues")
                        .contains("is:pull-request")
                        .endsWith("page=1")
                },
                { assertThat(request3.method).isEqualTo("GET") },
                {
                    assertThat(request3.path)
                        .startsWith("/search/issues")
                        .contains("is:pull-request")
                        .endsWith("page=2")
                }
            )
            server.assertNoMoreRequests()
        }

        private fun getIssuesSearchResponseJsonForPageOne(): String =
            fixture("github-search-issues-for-milestone-page-1.json")

        private fun getPullRequestSearchResponseJsonForPage(page: Int): String =
            fixture("github-search-pull-requests-for-milestone-page-$page.json")

        @ClearBoxTest
        fun shouldCheckExpectedNumberOfIssues() {
            assertAll(
                {
                    assertThatCode { searchManager.checkExpectedNumberOfIssues(10, 10) }
                        .doesNotThrowAnyException()
                },
                {
                    assertThatIllegalStateException()
                        .isThrownBy { searchManager.checkExpectedNumberOfIssues(10, 11) }
                },
                {
                    assertThatIllegalStateException()
                        .isThrownBy { searchManager.checkExpectedNumberOfIssues(20, 19) }
                }
            )
        }

        @Test
        fun shouldCreateExpectedTitle_forDependencyUpdate() {
            val update = DependencyUpdate("build(deps)", "org.kiwiproject:kiwi", "5.3.0", "5.4.0")
            assertThat(update.title()).isEqualTo("build(deps): bump org.kiwiproject:kiwi from 5.3.0 to 5.4.0")
        }
    }

    @Nested
    inner class UniqueAuthorsInCommitsBetween {

        @Test
        fun shouldFindTheUniqueAuthors() {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(getCompareCommitsResponseJson())
                    .addJsonContentTypeHeader()
                    .addGitHubRateLimitHeaders()
            )

            val authorsResult = searchManager.findUniqueAuthorsInCommitsBetween("v0.11.0", "v0.12.0")

            assertAll(
                { assertThat(authorsResult.totalCommits).isEqualTo(10) },
                { assertThat(authorsResult.authors).hasSize(2) },
                {
                    assertThat(authorsResult.authors)
                        .extracting("name", "login")
                        .containsOnly(
                            tuple("Scott Leberknight", "sleberknight"),
                            tuple("dependabot[bot]", "dependabot[bot]")
                        )
                }
            )

            val request = server.takeRequestWith1SecTimeout()
            assertAll(
                { assertThat(request.method).isEqualTo("GET") },
                {
                    assertThat(request.path).isEqualTo(
                        "/repos/kiwiproject/kiwiproject-changelog/compare/v0.11.0...v0.12.0?per_page=100&page=1"
                    )
                }
            )

            server.assertNoMoreRequests()
        }

        private fun getCompareCommitsResponseJson() =
            fixture("github-get-compare-commits.json")

        @Nested
        inner class GitHubUserFromCommit {

            @Test
            fun shouldReturnCompleteGitHubUser() {
                val commitContainer = mapOf<String, Any>(
                    "commit" to mapOf<String, Any>(
                        "author" to mapOf<String, Any>(
                            "name" to "Jack Tripper"
                        )
                    ),
                    "author" to mapOf<String, Any>(
                        "login" to "jack_tripper",
                        "html_url" to "https://fake-github.com/jack_tripper"
                    )
                )

                val user = searchManager.gitHubUserFromCommit(commitContainer)

                assertAll(
                    { assertThat(user.name).isEqualTo("Jack Tripper") },
                    { assertThat(user.login).isEqualTo("jack_tripper") },
                    { assertThat(user.htmlUrl).isEqualTo("https://fake-github.com/jack_tripper") }
                )
            }

            @Test
            fun shouldReturnGitHubUserWithoutLoginOrHtmlUrl_WhenTopLevelAuthorPropertyIsNull() {
                // Note:
                // We must declare the map value type as Any? (nullable) and then
                // use an unchecked cast later when passing it as an argument.
                val commitContainer = mapOf<String, Any?>(
                    "commit" to mapOf<String, Any>(
                        "author" to mapOf<String, Any>(
                            "name" to "Bob Kramer"
                        )
                    ),
                    "author" to null
                )

                @Suppress("UNCHECKED_CAST")
                val user = searchManager.gitHubUserFromCommit(commitContainer as Map<String, Any>)

                assertAll(
                    { assertThat(user.name).isEqualTo("Bob Kramer") },
                    { assertThat(user.login).isNull() },
                    { assertThat(user.htmlUrl).isNull() }
                )
            }
        }
    }

    @Nested
    inner class GitHubUserDataClass {

        @Test
        fun shouldRenderAsMarkdownLink_WhenHtmlUrlIsPresent() {
            val user = GitHubUser("Bob", "bob42", "https://fake-github.com/bob42")

            assertThat(user.asMarkdown()).isEqualTo("[Bob](https://fake-github.com/bob42)")
        }

        @Test
        fun shouldRenderAsPlainText_WhenHtmlUrlIsAbsent() {
            val user = GitHubUser("Bob", null, null)

            assertThat(user.asMarkdown()).isEqualTo("Bob")
        }
    }

    @Nested
    inner class FindAnnotatedTag {

        val tagUrlPath = "/repos/kiwiproject/kiwiproject-changelog/git/tags/aefc6fb361c707571763ffdef2c2e98927b92732"

        @Test
        fun shouldFindTheTag() {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(getTagRefResponseJson())
                    .addJsonContentTypeHeader()
                    .addGitHubRateLimitHeaders()
            )

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(getTagObjectResponseJson())
                    .addJsonContentTypeHeader()
                    .addGitHubRateLimitHeaders()
            )

            val searchManagerSpy = searchManagerUsingMockServerForTagObject()

            val gitHubTag = searchManagerSpy.findAnnotatedTag("v1.0.0")

            assertAll(
                { assertThat(gitHubTag.name).isEqualTo("v1.0.0") },
                { assertThat(gitHubTag.createdAt).isEqualTo("2024-08-10T18:45:39Z") },
            )

            assertGetTagRefRequest()
            assertTagObjectRequest()
            server.assertNoMoreRequests()
        }

        @Test
        fun shouldThrowIllegalState_IfGetTagRefRequestFails() {
            server.enqueue(
                MockResponse()
                    .setResponseCode(404)
                    .setBody("Not Found")
                    .addGitHubRateLimitHeaders()
            )

            assertThatIllegalStateException()
                .isThrownBy { searchManager.findAnnotatedTag("v1.0.0") }
                .withMessage("Get tag v1.0.0 was unsuccessful. Status: 404. Text: Not Found")

            assertGetTagRefRequest()
            server.assertNoMoreRequests()
        }

        @Test
        fun shouldThrowIllegalState_IfTagObjectTypeIsNotTag() {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(getTagRefWithInvalidTypeResponseJson())
                    .addJsonContentTypeHeader()
                    .addGitHubRateLimitHeaders()
            )

            assertThatIllegalStateException()
                .isThrownBy { searchManager.findAnnotatedTag("v1.0.0") }
                .withMessage("Expected annotated tag for 'v1.0.0' but got type 'THIS_IS_WRONG'. Only annotated tags are supported (use git tag -a).")

            assertGetTagRefRequest()
            server.assertNoMoreRequests()
        }

        @Test
        fun shouldThrowIllegalState_IfGetTagObjectRequestFails() {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(getTagRefResponseJson())
                    .addJsonContentTypeHeader()
                    .addGitHubRateLimitHeaders()
            )

            server.enqueue(
                MockResponse()
                    .setResponseCode(404)
                    .setBody("Not Found")
                    .addGitHubRateLimitHeaders()
            )

            val searchManagerSpy = searchManagerUsingMockServerForTagObject()

            assertThatIllegalStateException()
                .isThrownBy { searchManagerSpy.findAnnotatedTag("v1.0.0") }
                .withMessage("Get tag object was unsuccessful. Status: 404. Text: Not Found")

            assertGetTagRefRequest()
            assertTagObjectRequest()
            server.assertNoMoreRequests()
        }

        fun searchManagerUsingMockServerForTagObject(): GitHubSearchManager {
            // Because the findAnnotatedTag function makes a second request to the URL
            // it finds in the response, we need to tell it to use the URL of the mock server
            // instead of going to the actual URL.
            val searchManagerSpy = spy(searchManager)
            doReturn("${repoConfig.apiUrl}$tagUrlPath")
                .`when`(searchManagerSpy)
                .getTagObjectUrl(anyMap())

            return searchManagerSpy
        }

        private fun assertGetTagRefRequest() {
            val getTagRefRequest = server.takeRequestWith1SecTimeout()
            assertAll(
                { assertThat(getTagRefRequest.method).isEqualTo("GET") },
                {
                    assertThat(getTagRefRequest.path).isEqualTo(
                        "/repos/kiwiproject/kiwiproject-changelog/git/refs/tags/v1.0.0"
                    )
                }
            )
        }

        private fun assertTagObjectRequest() {
            val getTagObjectRequest = server.takeRequestWith1SecTimeout()
            assertAll(
                { assertThat(getTagObjectRequest.method).isEqualTo("GET") },
                { assertThat(getTagObjectRequest.path).isEqualTo(tagUrlPath) }
            )
        }

        @Test
        fun getTagObjectUrl_ShouldReturnValueForUrlKey() {
            val url =
                "https://api.github.com/repos/kiwiproject/kiwiproject-changelog/git/tags/aefc6fb361c707571763ffdef2c2e98927b92732"

            val tagRefObject = mapOf<String, Any>(
                "sha" to "aefc6fb361c707571763ffdef2c2e98927b92732",
                "type" to "tag",
                "url" to url
            )

            assertThat(searchManager.getTagObjectUrl(tagRefObject)).isEqualTo(url)
        }

        private fun getTagRefResponseJson() : String =
            fixture("github-get-tag-ref-response.json")

        private fun getTagRefWithInvalidTypeResponseJson() : String =
            fixture("github-get-tag-ref-invalid-type-response.json")

        private fun getTagObjectResponseJson() : String =
            fixture("github-get-tag-object-response.json")
    }

    @Nested
    inner class ParseUpdatesIfGrouped {

        private val groupedTitle = "chore(deps): bump the prod-deps group with 3 updates"

        private val twoUpdatesBody = """
            Bumps the prod-deps group with 3 updates: [a:b](https://example.com/ab), [c:d](https://example.com/cd) and [e:f](https://example.com/ef).

            Updates `a:b` from 1.0.0 to 1.1.0
            Release notes

            Updates `c:d` from 2.0.0 to 2.0.1
            Release notes
        """.trimIndent()

        @Test
        fun shouldReturnEmpty_whenUpdateCountDoesNotMatchTitle() {
            assertThat(parseUpdatesIfGrouped(groupedTitle, 1569, twoUpdatesBody)).isEmpty()
        }

        @Test
        fun shouldReturnEmpty_whenBodyIsNull() {
            assertThat(parseUpdatesIfGrouped(groupedTitle, 1569, null)).isEmpty()
        }

        @ParameterizedTest
        @ValueSource(strings = ["", "   ", "\n\t "])
        fun shouldReturnEmpty_whenBodyIsBlank(body: String) {
            assertThat(parseUpdatesIfGrouped(groupedTitle, 1569, body)).isEmpty()
        }

        @Test
        fun shouldReturnEmpty_whenBodyHasNoParseableUpdates() {
            val body = "Bumps the prod-deps group with 3 updates:\n\n| Package | From | To |\n| --- | --- | --- |"
            assertThat(parseUpdatesIfGrouped(groupedTitle, 1569, body)).isEmpty()
        }

        @Test
        fun shouldReturnUpdates_whenCountMatchesTitle() {
            val title = "chore(deps): bump the prod-deps group with 2 updates"
            assertThat(parseUpdatesIfGrouped(title, 1569, twoUpdatesBody))
                .containsExactly(
                    DependencyUpdate("chore(deps)", "a:b", "1.0.0", "1.1.0"),
                    DependencyUpdate("chore(deps)", "c:d", "2.0.0", "2.0.1")
                )
        }

        @Test
        fun shouldIgnoreDuplicateUpdateLines() {
            val title = "chore(deps): bump the prod-deps group with 2 updates"
            val body = """
                Updates `a:b` from 1.0.0 to 1.1.0
                Updates `c:d` from 2.0.0 to 2.0.1
                Updates `c:d` from 2.0.0 to 2.0.1
            """.trimIndent()

            assertThat(parseUpdatesIfGrouped(title, 1577, body))
                .containsExactly(
                    DependencyUpdate("chore(deps)", "a:b", "1.0.0", "1.1.0"),
                    DependencyUpdate("chore(deps)", "c:d", "2.0.0", "2.0.1")
                )
        }

        @Test
        fun shouldNotCollapseSameDependencyWithDifferentVersions() {
            val title = "chore(deps): bump the prod-deps group with 2 updates"
            val body = """
                Updates `a:b` from 1.0.0 to 1.1.0
                Updates `a:b` from 2.0.0 to 2.1.0
            """.trimIndent()

            assertThat(parseUpdatesIfGrouped(title, 1577, body)).hasSize(2)
        }

        @Test
        fun shouldReturnEmpty_whenTitleIsNotGrouped() {
            val title = "chore(deps): bump a:b from 1.0.0 to 1.1.0"
            assertThat(parseUpdatesIfGrouped(title, 1569, twoUpdatesBody)).isEmpty()
        }

        @Test
        fun shouldReturnUpdates_whenItemHasBody() {
            val title = "chore(deps): bump the prod-deps group with 2 updates"
            val item = mapOf<String, Any>("body" to twoUpdatesBody)

            assertThat(tryParseUpdatesIfGrouped(title, 1569, item)).hasSize(2)
        }

        @Test
        fun shouldReturnEmpty_whenItemHasNoBody() {
            assertThat(tryParseUpdatesIfGrouped(groupedTitle, 1569, emptyMap())).isEmpty()
        }

        @Test
        fun shouldReturnEmpty_whenItemBodyIsNotAString() {
            val item = mapOf<String, Any>("body" to 42)

            assertThat(tryParseUpdatesIfGrouped(groupedTitle, 1569, item)).isEmpty()
        }

        @Test
        fun shouldFallBackToEmpty_whenParsingThrows() {
            // the count overflows Int, so toInt() throws NumberFormatException
            val title = "chore(deps): bump the prod-deps group with 99999999999 updates"
            val item = mapOf<String, Any>("body" to twoUpdatesBody)

            assertThatCode { parseUpdatesIfGrouped(title, 1569, twoUpdatesBody) }
                .isInstanceOf(NumberFormatException::class.java)

            assertThat(tryParseUpdatesIfGrouped(title, 1569, item)).isEmpty()
        }
    }
}
