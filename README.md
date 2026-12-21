# Direnv for IntelliJ IDEA

> Status: early development (Phase 0). The plugin is not yet feature-complete.

## Why use it?

Projects often rely on [direnv](https://direnv.net/) to prepare the shell environment for a
repository: a virtualenv, language toolchain paths, `JAVA_HOME`, tool-specific configuration,
and secrets loaded from a local file.

IntelliJ IDEA does not automatically see that environment. As a result, running an application,
a test, or a Gradle/Maven task from the IDE can fail with the wrong JDK, missing tools, or
missing configuration, and setting those variables manually in every Run Configuration is
tedious and fragile.

This plugin lets IntelliJ use the environment produced by `direnv` for the project without
editing your Run Configurations.

## What it will do

- Load the project's `direnv` environment when the project opens and keep it up to date on
  demand and before running configurations.
- Apply the environment to processes launched by the IDE without persisting environment
  variables into Run/Debug configurations.
- Use key environment variables such as `JAVA_HOME` and `GRADLE_HOME` to configure the
  matching IDE and tool settings on import.
- Show when `direnv` is loading and let you cancel or reload the import at any time.
- Keep environment values out of project files.

## How to use it

Project-root `.envrc` files are detected automatically. If your repository relies on a `.envrc`
in a parent directory, enable **Search parent directories for .envrc** in the plugin settings.
You can also right-click any `.envrc` inside the project and choose **Reload Direnv for this
.envrc** to load that file manually.

Detailed usage instructions and settings will be documented as features are implemented.

