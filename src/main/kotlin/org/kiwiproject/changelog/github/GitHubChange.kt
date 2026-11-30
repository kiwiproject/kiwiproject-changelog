package org.kiwiproject.changelog.github

data class GitHubChange(
    val number: Int,
    val title: String,
    val htmlUrl: String,
    val category: String
) {

    companion object {

        /**
         * Create a list of changes from the given issue and category.
         *
         * Grouped dependabot PRs that contain more than one dependency
         * update result in a list of changes, one for each update.
         */
        fun from(issue: GitHubIssue, category: String): List<GitHubChange> {
            if (issue.dependencyUpdates.isEmpty()) {
                return listOf(GitHubChange(issue.number, issue.title, issue.htmlUrl, category))
            }

            return issue.dependencyUpdates
                .map { update -> GitHubChange(issue.number, update.title(), issue.htmlUrl, category) }
        }
    }

    fun asMarkdown() = "$title [(#$number)]($htmlUrl)"
}
