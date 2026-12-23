# Direnv for IntelliJ IDEA

Direnv for IntelliJ IDEA loads the environment produced by [direnv](https://direnv.net/) and
applies it to the processes started by the IDE. You no longer need to copy variables from
`.envrc` into every Run Configuration.

## Why use it?

Many projects use direnv to prepare their shell environment: a virtualenv, language toolchain
paths, `JAVA_HOME`, tool-specific configuration, and secrets loaded from a local file.

IntelliJ IDEA does not automatically see that environment. Running an application, a test, or a
Gradle or Maven task from the IDE can therefore use the wrong JDK, miss tools on `PATH`, or fail
because an expected variable is missing. Setting those values manually in every Run Configuration
is tedious and easy to get out of date.

This plugin uses the environment from `direnv` for the project instead. It also applies key
variables such as `JAVA_HOME`, `GRADLE_HOME`, and `MAVEN_HOME` to the matching IDE and
build-tool settings.

## Requirements

- IntelliJ IDEA 2025.3 or newer
- `direnv` installed and available on `PATH` (or configured in the plugin settings)
- A `.envrc` file approved with `direnv allow`

## Installation

The plugin is distributed as a zip archive attached to GitHub Releases.

1. Download `intellij-direnv-<version>.zip` from the latest release.
2. In IntelliJ IDEA, open **Settings → Plugins**.
3. Click the gear icon and choose **Install Plugin from Disk…**.
4. Select the downloaded zip and restart IntelliJ IDEA when prompted.

## Usage

Open a project containing a `.envrc` in its root directory. The plugin loads the environment in
the background and shows its state in the status bar.

- **Tools → Reload Direnv Environment** reloads the project environment.
- Right-click a `.envrc` inside the project and choose **Reload Direnv for this .envrc** to load
  that file manually. This also works for nested `.envrc` files that are not in the project root.
- Run configurations refresh the environment before they start. If loading fails, the previously
  loaded environment is kept when available.
- The status bar widget shows loading progress, the current state, and gives you a way to cancel
  a load or start a reload.

By default, only a `.envrc` in the project root is used. If you keep your `.envrc` in a parent
directory, enable **Search parent directories for .envrc** in **Settings → Tools → Direnv**.

The same settings page contains:

- **Sync IDE and tool settings from direnv** — applies `JAVA_HOME`, `GRADLE_HOME`, and
  `MAVEN_HOME` to the project SDK, Gradle, and Maven settings.
- **direnv executable** — path to the `direnv` binary, or empty to use `direnv` from `PATH`.
