#!/bin/bash

# Installation/upgrade script for kiwiproject-changelog

# Exit on any error
set -e


# Set default values
install_dir="$HOME/kiwiproject-changelog-script"
changelog_script_name='.generate-kiwi-changelog'
uninstall=0
interactive_user_confirm=1
local_build=0


# Functions
function print_usage() {
    echo "🛠  Usage: $0 -h -d -n -u -y -l"
    echo
    echo "  -h: print this help"
    echo "  -d: the installation directory (default: ${install_dir})"
    echo "  -n: the name of the script (default: ${changelog_script_name})"
    echo "  -u: uninstall the script and remove the installation directory"
    echo "  -y: if there are confirmation prompts, automatically confirm them"
    echo "  -l: build and install the current working tree (unreleased) instead of the latest release;"
    echo "      must be run from a clone of the repository, not piped from curl"
}


# Process arguments
while getopts 'hn:d:uyl' opt; do
  case "$opt" in
    h)
      print_usage
      exit 0
      ;;

    d)
      install_dir=$OPTARG
      ;;

    n)
      changelog_script_name=$OPTARG
      ;;

    u)
      uninstall=1
      ;;

    y)
      interactive_user_confirm=0
      ;;

    l)
      local_build=1
      ;;

    *)
      print_usage
      exit 1
      ;;
  esac
done


# Validate the local build option
if [[ "$local_build" -eq 1 ]]; then
  if [[ "$uninstall" -eq 1 ]]; then
    echo "🛑  The -l option cannot be combined with -u (uninstall)."
    exit 1
  fi

  # BASH_SOURCE[0] is empty when the script is piped to bash, e.g., using curl
  if [[ ! -f "${BASH_SOURCE[0]:-}" ]]; then
    echo "🛑  The -l option requires running the script from a clone of the repository (not piped from curl)."
    exit 1
  fi

  repo_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
  if [[ ! -f "$repo_dir/pom.xml" || ! -f "$repo_dir/etc/install/generate-kiwi-changelog.sh" ]]; then
    echo "🛑  Expected to find the kiwiproject-changelog repository at ${repo_dir} but did not."
    exit 1
  fi
fi


# If we are uninstalling, confirm and then proceed, then exit
if [[ "$uninstall" -eq 1 ]]; then
  echo "🚧  Will uninstall directory ${install_dir}"

  if [[ "$interactive_user_confirm" -eq 1 ]]; then
    read -r -p 'Really uninstall (yes/no)? ' uninstall_confirmation
  else
    uninstall_confirmation='yes'
  fi

  if [[ "$uninstall_confirmation" == 'yes' ]]; then
    echo "⚙️  Uninstalling..."
    rm -rf "${install_dir}"
    echo "✅ Done."
  else
    echo "👌  Uninstall not confirmed. Quitting."
  fi

  exit 0
fi


# Determine if install or upgrade and echo whether we are upgrading or installing for first time
if [[ -d "$install_dir" ]]; then
  echo "⛔  Directory $install_dir exists."

  if [[ "$interactive_user_confirm" -eq 1 ]]; then
    read -r -p 'Overwrite and re-install latest? (yes/no) ' reinstall_confirmation
  else
    reinstall_confirmation='yes'
  fi

  if [[ "$reinstall_confirmation" != 'yes' ]]; then
    echo "👌  Overwrite existing directory not confirmed. Quitting"
    exit 0
  fi
fi


# Gather and report on configuration options
echo "ℹ️️  Using installation directory: ${install_dir}"
echo "ℹ️  Using script name: ${changelog_script_name}"
if [[ "$local_build" -eq 1 ]]; then
  echo "ℹ️  Installing from the local working tree: ${repo_dir}"
fi


# Start installation process
echo "ℹ️️  Installing kiwiproject-changelog generator"

# Create the directory (it it already exists, nothing happens)
mkdir -p "$install_dir"

if [[ "$local_build" -eq 1 ]]; then
  # Build the current working tree in place; no clone is needed
  pushd "$repo_dir" > /dev/null || exit 1
  version=$(mvn -q help:evaluate -Dexpression=project.version -DforceStdout)
  echo "ℹ️️  Using local working tree, version: ${version}"
else
  # Create a working directory to clone and build the JAR
  temp_dir=$(mktemp -d)
  echo "⚙️  Created temporary directory: $temp_dir"
  pushd "$temp_dir" > /dev/null || exit 1

  # Clone the repository
  echo "⚙️  Cloning latest kiwiproject-changelog"
  git clone -q https://github.com/kiwiproject/kiwiproject-changelog.git
  pushd kiwiproject-changelog > /dev/null || exit 1

  # Switch to the latest release version
  latest_tag=$(git for-each-ref --sort=-taggerdate --format '%(refname:strip=2)' refs/tags | head -1)
  echo "ℹ️️  Using latest release: ${latest_tag}"
  git switch --detach "${latest_tag}"
  version="${latest_tag:1}"
fi

# Build the executable JAR
echo "⚙️  Building the shaded JAR (this may take a while...)"
mvn -q package -DskipTests -Pshaded-jar
jar_file="target/changelog-generator-${version}.jar"
check_jar_file=$(ls "$jar_file")
if [ "$jar_file" != "$check_jar_file" ]; then
  echo "🛑  Expected to find JAR file ${jar_file} but did not find it!"
  exit 1
fi
echo "🚀  Built JAR: $jar_file"

# Copy files to the installation directory
echo "📄  Copy files to installation directory"
changelog_script_path="${install_dir}/${changelog_script_name}"
cp "etc/install/README.txt" "$install_dir"
cp "etc/install/generate-kiwi-changelog.sh" "$changelog_script_path"
cp "etc/install/logback-sample.xml" "$install_dir"
cp "$jar_file" "${install_dir}/kiwi-changelog-generator.jar"

# Ensure the changelog script is executable
echo "⚙️  Ensure changelog script is executable"
chmod +x "$changelog_script_path"

# Go back to where we started, then remove the temp dir (if there is one)
popd > /dev/null || exit 1  # pop out of kiwiproject-changelog (or the local repository)

if [[ "$local_build" -eq 0 ]]; then
  popd > /dev/null || exit 1  # pop out of the temporary directory

  echo "⚙️  Removing temporary directory: ${temp_dir}"
  rm -rf "$temp_dir"
fi

# Print some notes about the installation
echo "🍻 Installation complete."
echo
echo "🗒️  Notes:"
echo
echo "✅ Add ${install_dir} to your PATH for the current terminal session using:"
echo
echo "export PATH=\$PATH:${install_dir}"
echo
echo "✅ Or, to use in all terminal sessions, add the following to .bash_profile, .zprofile, etc.:"
echo
echo "# Added by kiwiproject-changelog"
echo "export PATH=\$PATH:${install_dir}"
echo
echo "✅ Execute the changelog script's help command using:"
echo "${changelog_script_path} -h"
echo
echo "Or if you added the changelog script directory to PATH:"
echo "${changelog_script_name} -h"
echo
echo "✅ Confirm the version using:"
echo "${changelog_script_path} -V"
echo
echo "Or if you added the changelog script directory to PATH:"
echo "${changelog_script_name} -h"
echo
echo "✅ To enable custom logging (e.g. log to a file), copy the sample Logback"
echo "configuration to ~/.kiwi-changelog/logback.xml and customize it:"
echo
echo "mkdir -p ~/.kiwi-changelog"
echo "cp ${install_dir}/logback-sample.xml ~/.kiwi-changelog/logback.xml"
echo
echo "See the README for more details on logging configuration."
echo
