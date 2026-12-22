# Kiwiproject Changelog Generator

[![build](https://github.com/kiwiproject/kiwiproject-changelog/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/kiwiproject/kiwiproject-changelog/actions/workflows/build.yml?query=branch%3Amain)
[![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=kiwiproject_kiwiproject-changelog&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=kiwiproject_kiwiproject-changelog)
[![Coverage](https://sonarcloud.io/api/project_badges/measure?project=kiwiproject_kiwiproject-changelog&metric=coverage)](https://sonarcloud.io/summary/new_code?id=kiwiproject_kiwiproject-changelog)
[![CodeQL](https://github.com/kiwiproject/kiwiproject-changelog/actions/workflows/codeql.yml/badge.svg)](https://github.com/kiwiproject/kiwiproject-changelog/actions/workflows/codeql.yml)
[![javadoc](https://javadoc.io/badge2/org.kiwiproject/changelog-generator/javadoc.svg)](https://javadoc.io/doc/org.kiwiproject/changelog-generator)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](https://opensource.org/licenses/MIT)
[![Maven Central](https://img.shields.io/maven-central/v/org.kiwiproject/changelog-generator)](https://central.sonatype.com/artifact/org.kiwiproject/changelog-generator/)

Generates changelogs between two versions on GitHub.

## Installation

You can install using an installation script or by manually building the JAR. The following sections describe these options.

_For both installation types, the script assumes that Maven is available since it is required to build the JAR file._

### Install directly from GitHub using curl

This is the easiest way to install, but of course you should verify that the script is not malicious first. 🤣

To install using the default directory (`~/kiwiproject-changelog-script`) and script name (`.generate-kiwi-changelog`):

```shell
curl -s  https://raw.githubusercontent.com/kiwiproject/kiwiproject-changelog/main/etc/install/install.sh | bash
```

Or, to install to a custom directory and/or with a custom script name:

```shell
curl -s  https://raw.githubusercontent.com/kiwiproject/kiwiproject-changelog/main/etc/install/install.sh | bash -s -- -d <dir> -n <script-name>
```

Commands that require user confirmation (such as when uninstalling or if you attempt to update an existing installation)
work using a `curl`-based installation, but you must use the `-y` (yes) option to avoid interactive prompts and
auto-confirm.

To uninstall, you can:

```shell
curl -s  https://raw.githubusercontent.com/kiwiproject/kiwiproject-changelog/main/etc/install/install.sh | bash -s -- -u -y
```

To install the latest version and overwrite an existing installation, run the original curl command again with `-y`:

```shell
curl -s  https://raw.githubusercontent.com/kiwiproject/kiwiproject-changelog/main/etc/install/install.sh | bash -s -- -y
```

### Execute the installation script locally

Clone the repository, then navigate to the folder where you cloned it.

From the project root directory, you can install using the default location and script name by doing:

```shell
./etc/install/install.sh
```

This will create a directory `~/kiwiproject-changelog-script` with a script named `.generate-kiwi-changelog` inside.
There is also a `README.txt` and the JAR file which is executed by the script.

You can also run `install.sh` with `-h` to get the command line options.

If you want to install to a custom location and/or change the script name, you can do something like:

```shell
./etc/install/install.sh -d /data/tools/kiwi-changelog -n gkc
```

This will install in the `/data/tools/kiwi-changelog` directory, creating it is necessary, and the script is named `gkc`.

To install unreleased changes for local testing, use the `-l` flag. This builds and installs the current working tree
(including any uncommitted changes) instead of cloning and building the latest release:

```shell
./etc/install/install.sh -l
./etc/install/install.sh -l -d /data/tools/kiwi-changelog -n gkc
```

The `-l` flag requires running the script from a clone of the repository, so it cannot be used with the `curl`-based
installation, and it cannot be combined with `-u`. The installed version is the one in the POM, e.g., `1.6.0-SNAPSHOT`.

You can also _uninstall_ using the `-u` flag. You will be prompted for confirmation, which lets you review the script directory and name are correct.

### Building and running the shaded JAR

If you prefer a manual installation, first clone the repository.

To run the changelog generator from the command line,
you need to build the _shaded_ JAR, which includes all dependencies.

The default Maven build does not include dependencies, so you need to run the build using the `shaded-jar` profile:

```bash
$ mvn package -DskipTests -Pshaded-jar
```

This will build the current SNAPSHOT build in the POM. If you want to build a specific version,
maybe the latest production release, check out the corresponding release tag and build the JAR:

```bash
$ git checkout <release-tag>
$ mvn package -DskipTests -Pshaded-jar
```

`release-tag` must be a valid tag, e.g., `v0.6.0`. You can also build from the latest commit, i.e. `HEAD`.

If you built from a tag, make sure to check out the main branch once you've built the JAR, and it's a good idea to move
the JAR somewhere else so that it doesn't get deleted the next time a `mvn clean` happens.

Now you can run the JAR file with no arguments (or `-h` / `--help` ) to get usage information, for example:

```bash
$ java -jar <path-to-jar>/changelog-generator-0.6.0.jar --help
```

## How it works

Changelogs are generated by finding issues and pull requests that are linked to a specific milestone.
The milestone is derived from the revision (tag), which by default is expected to begin with `"v"`.
For example, revision `v1.4.2` corresponds to milestone `1.4.2` in the GitHub repository.

Revisions can also include pre-release or build metadata, for example `v1.0.0-alpha.1` corresponds
to milestone `1.0.0-alpha.1`.

If the repository uses a different tag format, you need to specify the milestone explicitly.
For example, if tags use a format like `rel-1.4.2` then you can still generate the changelog
as long as you specify the milestone.

If you often forget to include the leading `v` when specifying revisions, you can use the
`--add-v-prefix-to-revisions` option (or set `addVPrefixToRevisions: true` in the configuration
file) to have it added automatically to both `--previous-rev` and `--revision` when not already
present.

Both the revision and the previous revision must be specified. The reason is so the
changelog generator can find the unique _commit_ authors between these two revisions 
and list them as contributors to the release. Note specifically that the contributors are
the people who created the commits, not the people who created the issue or merged the pull
request. Note also that issues and pull requests do not include any information about
commits related to them, so the author information can only be obtained from the commits
that occurred during the milestone.

Labels on the issues and pull requests are mapped to a category.
For example, the label "enhancement" might map to the category "Improvements."
And you can also specify an emoji for each category for a nicer-looking changelog.

By default, the release date shown in the generated changelog is the current UTC date and
time at the moment the changelog is generated. If you want the release date to reflect when
the version was actually tagged, you can use the `--use-tag-date-for-release` option. When
specified, the release date is taken from the annotated Git tag associated with the revision.
Note: This option requires the release tag to be an annotated Git tag. See
[Annotated tags required for `--use-tag-date-for-release`](#annotated-tags-required-for---use-tag-date-for-release).

### Setting up your workflow

To get the most out of this tool, follow these conventions when working with
issues and pull requests in GitHub:

**Milestones** correspond directly to release versions. Create a milestone for
each planned release using the version number without the leading `v` — for
example, milestone `1.4.2` for tag `v1.4.2`. Assign the milestone to the items
you want to appear in that release's changelog.

**Labels** control how items are categorized in the changelog. Assign a label
to each item so the tool knows which section it belongs to — for example,
`enhancement` might map to an "Improvements" category, and `bug` to "Bugs".
Items without a matching label are placed in the default category (if one is
configured), or omitted.

**When an issue has an associated pull request**, assign the milestone and label
to the _issue_ only — not the pull request. The tool searches the milestone for
both issues and pull requests, so assigning both would cause the same work to
appear twice in the release notes. Using `Closes #NNN` or `Fixes #NNN` in the
pull request description links them on GitHub without adding the PR to the
milestone.

**When a pull request has no associated issue** — such as a dependabot
dependency update or a small direct fix — assign the milestone and label
directly to the pull request so it is included in the changelog.

The key rule: link _either_ the issue _or_ the pull request to the milestone,
but _not_ both. Linking both will cause the same work to appear twice in the
generated release notes.

### Annotated tags required for --use-tag-date-for-release

When you use `--use-tag-date-for-release`, the Git tag associated with the release **must** be
an *annotated* tag. Lightweight tags (created with `git tag <name>`) do not contain tagger 
metadata and are not currently supported.

To create an annotated tag:

```bash
git tag -a v1.2.3 -m "Release v1.2.3"
git push origin v1.2.3
```

### Generating the first changelog (initial release)

When generating a changelog for the very first release of a repository, there
is no previous release tag to use as `--previous-rev`. However, a previous
revision is still required because the changelog generator uses the commit
range between the two revisions to discover unique commit authors and list
them as contributors to the release.

The workaround is to create a synthetic annotated tag at the very first commit
in the repository before generating the changelog:

```bash
git tag -a v0.0.0 $(git rev-list --max-parents=0 HEAD) -m "Initial synthetic tag for changelog baseline"
git push origin v0.0.0
```

This creates an annotated tag named `v0.0.0` at the root commit (the very
first commit). Once pushed, you can generate the changelog for your first
real release using `v0.0.0` as the previous revision:

```bash
--previous-rev v0.0.0
--revision v0.5.0
```

Replace `v0.5.0` with whatever your first real release tag is. Because
`v0.0.0` is a synthetic baseline with no real content, it will not appear
as a meaningful release in your history.

### Previewing the changelog before a release

To see what the changelog for the next release will look like, generate it for the current state of the
repository (`HEAD`) without releasing anything. The changelog entries come from the milestone, so the preview
is only as accurate as the milestone you give it. Use the milestone for the upcoming release.

```bash
.generate-kiwi-changelog \
  --repository kiwiproject/kiwi \
  --previous-rev v4.2.0 \
  --revision HEAD \
  --milestone 4.3.0 \
  --use-tag-date-for-release=false \
  --add-v-prefix-to-revisions=false \
  --no-close-milestone
```

The output goes to the console (the default), and nothing is written to GitHub. Do not add `--output-type github`,
`--close-milestone`, or `--create-next-milestone` when previewing.

The last three options only matter if your configuration file enables them, but it is safest to always include them:

- `--use-tag-date-for-release=false` is needed because `HEAD` is not an annotated tag, so there is no tag date.
- `--add-v-prefix-to-revisions=false` is needed because otherwise `HEAD` becomes `vHEAD`.
- `--no-close-milestone` ensures the milestone is not closed if your configuration file sets `closeMilestone: true`.

Because `--add-v-prefix-to-revisions=false` turns off automatic prefixing, `--previous-rev` must be the exact name of
the tag, including the `v` prefix (`v4.2.0`, not `4.2.0`). Without the prefix, GitHub returns a 404 when comparing
the revisions. To find the latest release tag, use `gh release list --limit 1` or look at the repository's releases page.

If you do this often, a shell function saves typing. Add it to `.bashrc`, `.zshrc`, etc. (it is a function, not an alias,
because it takes arguments). Use the name of your installed script if you changed it from the default:

```bash
kiwi-changelog-preview() {
  [ $# -ge 3 ] || { echo "Usage: kiwi-changelog-preview <org/repo> <previous-release-tag> <milestone> [options]" >&2; return 1; }
  local repo="$1" previous_tag="$2" milestone="$3"
  shift 3
  .generate-kiwi-changelog \
    --repository "$repo" \
    --previous-rev "$previous_tag" \
    --revision HEAD \
    --milestone "$milestone" \
    --use-tag-date-for-release=false \
    --add-v-prefix-to-revisions=false \
    --no-close-milestone \
    "$@"
}
```

Then, for example: `kiwi-changelog-preview kiwiproject/kiwi v4.2.0 4.3.0`

## Command line arguments

Here is a sample argument list that generates a changelog for the [kiwi](https://github.com/kiwiproject/kiwi)
project (inside the kiwiproject organization on GitHub) for version 2.5.0.
It creates the changelog comparing from revision v2.4.0 to v2.5.0.

By using the `--use-tag-date-for-release` option, the release date in the
changelog will be the date from the annotated Git tag associated with the revision
instead of the current UTC date and time.

It also maps several labels to categories, e.g., `-m bug:Bugs` maps from the GitHub label `bugs` to the
changelog category "Bugs" (you can also use `--mapping`). The `-O` option (you can also use `--category-order`)
specifies the order of the categories in the generated changelog.


```
--repo-host-token [YOUR_GITHUB_ACCESS_TOKEN]
--repository kiwiproject/kiwi
--previous-rev v2.4.0
--revision v2.5.0
--use-tag-date-for-release
-m bug:Bugs
-m "new feature:Improvements"
-m enhancement:Improvements
-m "dependencies:Dependency Updates"
-m "code cleanup:Assorted"
-m refactoring:Assorted
-O Improvements
-O Bugs
-O Assorted
-O "Dependency Updates"
```

In the `-m` options, the GitHub label comes first, then a colon, and finally the category name.
When a label or category name contains a space, you'll need to enclose the entire argument in
quotes.

Make sure to use the _exact_ same category name in the `-m` and `-O` arguments.

The changelog produced using the above arguments is
[here](https://github.com/kiwiproject/kiwi/releases/tag/v2.5.0).

Note that you need a [GitHub personal access token](https://docs.github.com/en/authentication/keeping-your-account-and-data-secure/managing-your-personal-access-tokens)
that has appropriate access to be able to read issues in the repository.
You can supply this token using the command line (as shown above), or by setting an environment variable
named `KIWI_CHANGELOG_TOKEN`.

## Default category

If you don't specify (or don't want to specify) a mapping for every label, then a default
category is assigned. The default category is _Assorted_ with no emoji.

You can specify the default category using the `--default-category` (or `-c`) command
line argument.

## Emoji support

You can also add some 🌶️ to your change logs using emoji.

Use the `-e` or `--emoji-mapping` command line options to specify the emoji to use for a category.
For example:

```
-m "bug:Bugs"
-m "new feature:Improvements"
-m enhancement:Improvements
-m "dependencies:Dependency Updates"
-m "code cleanup:Assorted"
-m refactoring:Assorted
-e "Bugs:🐛"
-e "Improvements:🚀"
-e "Dependency Updates:⬆️"
-e "Assorted:👜"
-O Improvements
-O Bugs
-O Assorted
-O "Dependency Updates"
```

Make sure to use the same _exact_ category names in the `-m`, `-e`, and `-O` options.

## External configuration

As of version 0.6.0, you can create a `.kiwi-changelog.yml`. Here is a sample configuration
that is equivalent to the above command line arguments:

```yaml
---

categories:

  - name: Improvements
    emoji: 🚀
    labels:
      - new feature
      - enhancement

  - name: Bugs
    emoji: 🐛
    labels:
      - bug

  - name: Assorted
    emoji: 👜
    default: true
    labels:
      - code cleanup
      - refactoring

  - name: Dependency Updates
    emoji: ⬆️
    labels:
      - dependencies
```

### Stripping the `v` prefix when creating the next milestone

When using `--create-next-milestone`, the changelog generator strips a leading
`v` from the milestone title by default. For example, creating a milestone
from `v1.8.2` results in a milestone named `1.8.2`.

If you prefer to keep the `v` prefix (for example, to match your tag naming
convention), you can disable this behavior in the external configuration file:

```yaml
stripVPrefixFromNextMilestone: false
```

### Adding the `v` prefix to revisions automatically

When specifying `--previous-rev` and `--revision`, the values are expected to begin with `v`
(e.g., `v1.4.2`). If you prefer to omit the `v` on the command line, you can enable automatic
prefix addition in the external configuration file:

```yaml
addVPrefixToRevisions: true
```

When enabled, a leading `v` is added to both revisions if not already present. For example,
passing `1.4.2` is treated as `v1.4.2`. This option is disabled by default.

Setting this to `true` is equivalent to specifying `--add-v-prefix-to-revisions` on the
command line.

### Always closing the milestone

By default, the milestone is only closed when `--close-milestone` (or `-C`) is passed on the
command line. If you almost always want to close the milestone, you can enable this by default
in the external configuration file:

```yaml
closeMilestone: true
```

When enabled, the milestone is closed automatically without needing to pass `--close-milestone`
on every run. You can still suppress it for a specific run using `--no-close-milestone`.

Setting this to `true` is equivalent to always specifying `--close-milestone` on the command line.

### Adding a link to the milestone

You can append a link to the milestone's closed issues and pull requests at the end of the generated
changelog, in the form `See associated milestone: <milestone URL>?closed=1`. This is disabled by default.

To enable, set the following in the external configuration file:

```yaml
addMilestoneLink: true
```

The milestone must be open when the changelog is generated, so that it can be found. If it cannot be found,
a warning is printed and the link is not added; the changelog is still generated.

Setting this to `true` is equivalent to specifying `--add-milestone-link` on the command line.
You can override an `addMilestoneLink: true` setting for a specific run using `--no-add-milestone-link`.

### Clickable URLs in terminal output

When running in a terminal that supports [OSC 8 hyperlinks](https://gist.github.com/egmontkob/eb114294efbcd5adb1944c9f3cb5feda)
(such as iTerm2, GNOME Terminal, Windows Terminal, Kitty, and WezTerm), URLs in status
messages can be rendered as clickable links. This is disabled by default since unsupported
terminals may display the raw escape sequences.

To enable, set the following in the external configuration file:

```yaml
hyperlinks: true
```

Setting this to `true` is equivalent to specifying `--hyperlinks` on the command line.
You can override a `hyperlinks: true` setting for a specific run using `--no-hyperlinks`.

### Using the Git annotated tag date as the release date

You can use the `useTagDateForRelease` option in the external configuration file
to set the release date in the changelog to the annotated Git tag date:

```yaml
useTagDateForRelease: true
```

When false or unspecified, the current UTC date and time are used.

Setting this to `true` is equivalent to specifying `--use-tag-date-for-release` on the
command line.

### Expanding grouped Dependabot pull requests

Dependabot can [group](https://docs.github.com/en/code-security/dependabot/dependabot-version-updates/configuration-options-for-the-dependabot.yml-file#groups)
several dependency updates into one pull request, with a title such as
`chore(deps): bump the prod-deps group with 3 updates`. By default, the changelog generator
expands each grouped pull request into one change per dependency update, using the same format
as a Dependabot pull request for a single dependency. Each change links to the original
grouped pull request. For example:

```
chore(deps): bump org.checkerframework:checker-qual from 4.3.0 to 4.3.1 (#1569)
chore(deps): bump org.hibernate.orm:hibernate-core from 6.6.58.Final to 6.6.59.Final (#1569)
chore(deps): bump com.fasterxml.jackson:jackson-bom from 2.22.3 to 2.22.4 (#1569)
```

The individual updates are read from the pull request description. If they cannot be determined,
or the number found does not match the number in the pull request title, the original grouped
pull request is used instead. Identical updates that Dependabot repeats in the description
are counted once. Expanding never causes changelog generation to fail.

Dependabot truncates pull request descriptions that exceed GitHub's limit of 65,535 characters,
which can happen for large groups with long release notes. When that happens, some of the
individual updates are missing from the description, so the count does not match and the
original grouped pull request is used instead.

You can turn this off using the `expandDependabotGroups` option in the external configuration file:

```yaml
expandDependabotGroups: false
```

When true or unspecified, grouped pull requests are expanded. Setting this to `false` is equivalent
to specifying `--no-expand-dependabot-groups` on the command line. You can override an
`expandDependabotGroups: false` setting for a specific run using `--expand-dependabot-groups`.

### Additional configuration examples

Here is another [sample](sample-kiwi-changelog.yml) changelog configuration. This is the one
we are currently using for kiwiproject releases.

Using a configuration file is more convenient when you have a common set of categories. Note that
the default category is specified using the `default` property in _one_ of the categories.
If you specify more than one default category, then the first one is used.

The  `.kiwi-changelog.yml` file is searched for in the following order (relative to the directory
where the changelog generator JAR is executed):

1. current directory
2. parent directory
3. user's home directory

This order lets you have a custom changelog configuration for a repository, or a group of
repositories such as an organization, or a configuration to be used for _any_ repository.

If you don't want any `.kiwi-changelog.yml` configuration files to be used at all, you can
use the `--ignore-config-files` (or `-g`) command line flag.

You can also override the above and specify a custom configuration file using the
`--config-file` (or `-n`) command line option, e.g. `--config-file /path/to/custom/changelog.yml`.

## Logging configuration

By default, logging is written to stdout. Application-level messages are logged at INFO and above;
all other messages are logged at WARN and above.

To customize logging (for example, to log to a file instead of stdout), place a `logback.xml` file
in `~/.kiwi-changelog/`. The launcher script will detect it automatically and use it in place of
the default configuration.

A sample configuration file is included in the installation directory as `logback-sample.xml`. It
configures a rolling file appender that writes to `~/.kiwi-changelog/logs/kiwi-changelog.log`,
keeping up to 5 files of 10MB each (50MB total). To use it:

```shell
mkdir -p ~/.kiwi-changelog
cp ~/kiwiproject-changelog-script/logback-sample.xml ~/.kiwi-changelog/logback.xml
```

Then customize `~/.kiwi-changelog/logback.xml` as needed. See the
[Logback configuration documentation](https://logback.qos.ch/manual/configuration.html) for details.

## Example usage with a configuration file

If you export `KIWI_CHANGELOG_TOKEN` to your environment, and you use a configuration file, then
generating change logs can be as simple as:

```shell
.generate-kiwi-changelog --repository kiwiproject/kiwiproject-changelog \
    --previous-rev v0.11.0 \
    --revision v0.12.0 \
    --output-type GITHUB \
    --close-milestone \
    --create-next-milestone 0.13.0
```

This generates the changelog for the `kiwiproject-changelog` repository for milestone `0.12.0`.
It posts the changelog to GitHub, closes the `0.12.0` milestone, and creates the next milestone, `0.13.0`.

You can also include a summary at the top of the generated changelog.
This can be provided directly on the command line using `--summary`, or
read from a file using `--summary-file` (for longer text or when using an
editor):

```shell
.generate-kiwi-changelog --repository kiwiproject/kiwiproject-changelog \
    --previous-rev v0.11.0 \
    --revision v0.12.0 \
    --summary-file release-summary.md \
    --output-type GITHUB \
    --close-milestone \
    --create-next-milestone 0.13.0
```

Using short argument names, it can be even shorter:

```shell
.generate-kiwi-changelog -r kiwiproject/kiwiproject-changelog -p v0.11.0 -R v0.12.0 -y release-summary.md -o GITHUB -C -N 0.13.0
```

Happy change log generating! 🤪
