package org.kiwiproject.changelog.github

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertAll
import org.kiwiproject.changelog.extension.nowUtc

@DisplayName("GitHubChange")
class GitHubChangeTest {

    @Test
    fun shouldCreateFromFactory() {
        val issue = GitHubIssue(
            IssueType.ISSUE,
            "Improve the foo",
            42,
            "https://fake-github.com/fakeorg/fakerepo/issues/43",
            listOf("enhancement"),
            null,
            nowUtc()
        )

        val changes = GitHubChange.from(issue, "Improvements")
        assertThat(changes).hasSize(1)

        val change = changes.first()

        assertAll(
            { assertThat(change.title).isEqualTo(issue.title) },
            { assertThat(change.number).isEqualTo(issue.number) },
            { assertThat(change.htmlUrl).isEqualTo(issue.htmlUrl) },
            { assertThat(change.category).isEqualTo("Improvements") }
        )
    }

    @Test
    fun shouldCreateFromFactory_forGroupedDependabotUpdate() {
        val checkerUpdate = DependencyUpdate("chore(deps)", "org.checkerframework:checker-qual", "4.3.0", "4.3.1")
        val hibernateUpdate =
            DependencyUpdate("chore(deps)", "org.hibernate.orm:hibernate-core", "6.6.58.Final", "6.6.59.Final")
        val jacksonUpdate = DependencyUpdate("chore(deps)", "com.fasterxml.jackson:jackson-bom", "2.22.3", "2.22.4")
        val groupedPr = GitHubIssue(
            IssueType.PULL_REQUEST,
            "chore(deps): bump the prod-deps group with 3 updates",
            1569,
            "https://fake-github.com/fakeorg/fake-bom/pull/1569",
            listOf("dependencies", "java"),
            null,
            nowUtc(),
            listOf(checkerUpdate, hibernateUpdate, jacksonUpdate)
        )

        val category = "Dependency Updates"
        val changes = GitHubChange.from(groupedPr, category)
        assertThat(changes).hasSize(3)

        assertAll(
            { assertThat(changes[0].title).isEqualTo(checkerUpdate.title()) },
            { assertThat(changes[0].number).isEqualTo(groupedPr.number) },
            { assertThat(changes[0].htmlUrl).isEqualTo(groupedPr.htmlUrl) },
            { assertThat(changes[0].category).isEqualTo(category) },

            { assertThat(changes[1].title).isEqualTo(hibernateUpdate.title()) },
            { assertThat(changes[1].number).isEqualTo(groupedPr.number) },
            { assertThat(changes[1].htmlUrl).isEqualTo(groupedPr.htmlUrl) },
            { assertThat(changes[1].category).isEqualTo(category) },

            { assertThat(changes[2].title).isEqualTo(jacksonUpdate.title()) },
            { assertThat(changes[2].number).isEqualTo(groupedPr.number) },
            { assertThat(changes[2].htmlUrl).isEqualTo(groupedPr.htmlUrl) },
            { assertThat(changes[2].category).isEqualTo(category) }
        )
    }

    @Test
    fun shouldRenderAsMarkdown() {
        val change = GitHubChange(
            420,
            "Make the baz better",
            "https://fake-github.com/fakeorg/fakerepo/issues/420",
            "Refactoring"
        )

        assertThat(change.asMarkdown())
            .isEqualTo("Make the baz better [(#420)](https://fake-github.com/fakeorg/fakerepo/issues/420)")
    }
}
