# Direnv IntelliJ Plugin — Design & Plan

Status: design decisions aligned; no implementation started yet.

## 1. Goals

- Load the environment produced by `direnv` when a project is opened, keep it as in-memory plugin state, and make it available to launched processes.
- Never edit or persist Run/Debug configuration environments. Inject variables in flight when a process is launched.
- Use key variables (`JAVA_HOME`, `GRADLE_HOME`, Maven home) to set up the relevant IDE/tool settings during import.
- Offer clear visual feedback while an import is running, with the ability to cancel it and fall back to the previous environment (or no environment on the first load).
- Support manual reload at any time, reload before a Run/Debug configuration starts, and discovery of nested `.envrc` files with an optional, off-by-default setting to search parent directories.
- Keep the code small, structured, and easy to follow.

### Chosen direction

- **Option D** is selected: universal launch-time environment injection through `CommandLineEnvCustomizer`, plus explicit tool-settings synchronization.
- **No terminal integration.** Assume the user's terminal handles direnv itself. Do not register `LocalTerminalCustomizer`; do not inject into terminal sessions; terminal changes do not influence plugin state.
- No persisted environment snapshots in project files; no run-configuration mutation; no generic multi-source abstraction yet.
- No automatic `direnv allow` and no silent blocked-env behavior.

### Non-goals for v1

- Remote/WSL target environments.
- Mutating the already-running IDE JVM's environment (not possible/reliable).
- Persisting environment values (potential secrets) into `.idea/` or `workspace.xml`.
- Supporting every language SDK mapping at once (start with Java/Gradle/Maven).
- Terminal environment injection.

## 2. Findings from existing plugins

### Existing fork `intellij-direnv/`

The fork (`al.aoli.intellijdirenv`, based on `fehnomenal/intellij-direnv`) has these problems:

- `DirenvProjectService.importDirenv()` always calls `applyToAllRunConfigurations()`, writing merged direnv values into every persisted Run/Debug configuration.
- `DirenvExecutionListener.processStarting` also mutates `env.runProfile` in place.
- `applyDirenvTo()` never applies `unsetEnvironment`, so `unset FOO` can leave stale values in configurations.
- `executeDirenv()` inherits stale `DIRENV_*` variables from the IDE process; a foreign `DIRENV_DIFF` pollutes output with unrelated nulls or base64 revert errors.
- It only handles a root `.envrc`, persists state in `workspace.xml`, and has no SDK/tool-settings integration.

### How the old upstream plugin handled tools (`EnvironmentService`)

Old versions of `fehnomenal/intellij-direnv` attempted to mutate the IDE JVM's process environment via reflection:

- It obtained `System.getenv()` (a `Collections$UnmodifiableMap`) and made its private backing map field accessible to call `put`/`remove`.
- That made all code reading `System.getenv()` see changes, including some SDK/Gradle resolution paths.
- This no longer works on modern Java/JBR: accessing `Collections$UnmodifiableMap.m` fails with:
  `java.lang.reflect.InaccessibleObjectException: Unable to make field final java.util.Map java.util.Collections$UnmodifiableMap.m accessible: module java.base does not "opens java.util" to unnamed module`
- Even with `--add-opens`, mutating the IDE process environment is unsupported, global across all projects, racy, and cannot reliably unset/restore values. We will not use this hack.

Instead we combine:

1. per-process env injection via `CommandLineEnvCustomizer`; and
2. explicit, targeted IDE/tool settings synchronization (section 5) for settings that resolve paths before/outside process launch.

## 3. Platform capabilities verified (2025.1/2025.3/2026.3)

### 3.1 Launch-time environment hook

`com.intellij.execution.process.CommandLineEnvCustomizer` (`com.intellij.commandLineEnvCustomizer` EP):

```kotlin
interface CommandLineEnvCustomizer {
  fun customizeEnv(commandLine: GeneralCommandLine, environment: MutableMap<String, String>)
}
```

- Called from `GeneralCommandLine.setupEnvironment(Map)` after parent env, explicit env params, and override restoration. Present in 252/253/262/263; absent in 243.
- Hook has no `Project`: infer it from `commandLine.getWorkDirectory()` and open projects' base/content roots (longest matching root).
- Invoked for the plugin's own direnv subprocess too: exclude recursion via a thread-local/guard or use `ProcessBuilder`.
- Explicit run-configuration env is available via `commandLine.getEnvironment()`; it wins over direnv. Customizer receives the final map, so compute from the inherited base + snapshot and re-overlay explicit keys, or skip keys present in explicit env.
- Verify in Phase 0 that Gradle/Maven run configurations and test runners pass through `GeneralCommandLine`; add Java-specific fallback (`RunConfigurationExtension`/`JavaProgramPatcher`) only if a gap is proven.

### 3.2 Tool settings APIs

- JDK registration: `ProjectJdkTable` (`findJdk`, `getAllJdks`, `getSdksOfType`, `createSdk`, `addJdk`), Java SDK type `com.intellij.openapi.projectRoots.JavaSdk` (in `plugins/java/lib/modules/intellij.java.jar`). SDK creation/validation and `ProjectJdkTable` mutations need a write action.
- Project SDK: `ProjectRootManager.getInstance(project).setProjectSdk(sdk)` (write action; most modules inherit the project SDK).
- Gradle: `GradleSettings.getInstance(project).getLinkedProjectsSettings()` -> `GradleProjectSettings` with `gradleJvm`, `gradleHome`/`gradleHomePath`, `distributionType` (`BUNDLED`, `WRAPPED`, `LOCAL`, ...). `#JAVA_HOME` tokens resolve from the IDE's own process env, so set `gradleJvm` to a registered SDK name instead of relying on the token.
- Maven: `MavenRunner.getInstance(project).getSettings()` -> `MavenRunnerSettings` with `jreName` (use the registered SDK name, not `#JAVA_HOME`), plus `MavenProjectsManager.getInstance(project).getGeneralSettings().setMavenHome(path)` for Maven home.
- `ProjectJdkTable`/Gradle/Maven APIs are optional-plugin dependent: keep each tool adapter in its own small class and guard loading with optional plugin dependencies/availability checks.
- The terminal EP (`LocalTerminalCustomizer`) exists but is intentionally unused.

### 3.3 Direnv CLI behavior

- `direnv export json` emits a diff: string values = set, `null` = unset, plus internal `DIRENV_*` keys and full `PATH`.
- A foreign/inherited `DIRENV_DIFF` corrupts output; sanitize the child env before invoking direnv.
- `direnv status --json` / stderr reveal blocked `.envrc` (`loadedRC == null`, `allowed == 0`, or exit error containing `is blocked`).
- `DIRENV_WATCHES` in the export payload is the authoritative staleness list; see section 4.
- `direnv export json` executes `.envrc` code and can be slow/hang (nix, network); it needs timeout, cancellation, bounded output, and process-tree termination.

## 4. Direnv import semantics (edge cases to preserve)

### 4.1 Sanitized invocation and launch-diff restore

If the IDE was started from a direnv-activated shell, inherited `DIRENV_DIFF` / outer env changes must not leak into imported project env:

- Decode inherited `DIRENV_DIFF`: urlsafe-base64 zlib-deflated JSON `{ p: pristine, n: new }`.
- Build sanitized child env (allowlist: `HOME`, `USER`, `SHELL`, `TERM`, `LANG`, `PATH`, `TMPDIR`, `XDG_DATA_HOME`, `XDG_CONFIG_HOME`, `XDG_CACHE_HOME`, `NIX_REMOTE`, `NIX_SSL_CERT_FILE`, plus wrappers' PATH entries). Subtract only direnv's launch-time PATH additions.
- On apply: remove keys removed by the new snapshot, restore pristine values for launch-changed variables not overridden by target snapshot (remove if no pristine), then apply snapshot overlay; finally overlay explicit run-config env.
- Keep `DIRENV_*` and nix fallback markers out of the overlay.

### 4.2 Watch list and staleness

- Decode `DIRENV_WATCHES` (urlsafe-base64 zlib JSON array of `{path, modtime (whole seconds), exists}`); do not apply it as an env variable.
- Compare stat `exists` + `floor(mtimeMs/1000)`; newly created watched targets count as changes. Absent/unparseable watch list disables automatic detection (manual/run reload still works).
- Watch list snapshot comes from export payload; files rewritten during export (nix profile rc) must not immediately look stale. Track a revision during reload: a change observed while export runs marks result stale and schedules/permits reload.
- Use for stale status/indication and optional skip logic; manual reload and run-triggered reload remain the primary refresh mechanisms.

### 4.3 Replacement, failures, fallback, concurrency

- A successful export **replaces** the previous overlay; keys absent from new export are removed. Deleting `.envrc` clears/ disables env.
- Blocked/failed/cancelled/timed-out reload keeps the previous usable snapshot (or none on initial load). Never apply partial output.
- Detect blocked by nonzero exit + stderr `/is blocked/i`; show `.envrc needs direnv allow`, never auto-allow. Strip ANSI and extract concise diagnostic lines from stderr.
- **nix-direnv fallback:** exit 0 with `NIX_DIRENV_DID_FALLBACK=1` means dev-shell evaluation failed and the cached old env was re-exported. Treat as error, keep prior snapshot, strip the marker.
- Empty stdout is `{}`; non-object JSON/malformed payload is an error.
- Process handling: stdin from `/dev/null`; bounded stdout (16 MiB) and stderr tail (4 KiB); process tree/group termination SIGTERM -> grace ~5 s -> SIGKILL; timeout/cancel support; no spawn if already cancelled.
- One active reload per project/environment; latest request supersedes/cancels older ones; only swap snapshot on success; superseded callers get cancelled.

### 4.4 Discovery and scope

- Default automatic discovery checks **only `<project base>/.envrc`**. If the project-root `.envrc` exists, use it; do not search anywhere else automatically.
- If `<project base>/.envrc` does not exist and the Settings option **`Search parent directories for .envrc`** is enabled (default **off**), walk up from the project base directory through its parents to find the nearest `.envrc`. If none is found, do not apply any environment (`No .envrc`/disabled).
- Never automatically scan for or pick nested `.envrc` files inside the project.
- A user can manually right-click any `.envrc` inside the project (including nested ones) and choose "Reload Direnv for this .envrc"; this loads that specific `.envrc` as the project's active snapshot. This is the only way nested `.envrc` files are used.
- A loaded env applies to the tree rooted at its `.envrc` directory, not outside it (for a project-root `.envrc`, that covers the project; for a manually selected nested `.envrc`, it covers that nested subtree).
- Parent-search option lives in the simple app-level Settings page (checkbox).

## 5. Tool settings synchronization

This runs automatically after a **successful** import/reload of the project environment, in a write action, only changing settings whose computed value differs. Controlled by a Settings toggle **`Sync IDE and tool settings from direnv`** (default on). If off, direnv variables are only injected into launched processes.

| Direnv variable | Action |
| --- | --- |
| `JAVA_HOME` | Validate canonical directory as a JDK. Find existing registered Java SDK with the same `homePath`; otherwise create/register one with a stable name derived from path (e.g. `direnv: <path>`). Then: set project SDK via `ProjectRootManager.setProjectSdk(sdk)`; for every linked `GradleProjectSettings` set `gradleJvm = sdk.name`; for Maven set `MavenRunner.settings.jreName = sdk.name`. Modules with explicit SDK overrides are left untouched (inheriting modules follow project SDK). |
| `GRADLE_HOME` | Validate directory. For each linked `GradleProjectSettings`, set `distributionType = DistributionType.LOCAL` and `gradleHome = path` (or `setGradleHomePath`). This intentionally overrides wrapper/bundled setting while sync is enabled; disable sync toggle to avoid it. |
| `MAVEN_HOME` (fallback `M2_HOME`) | Validate directory. Set Maven general settings home via `MavenProjectsManager.getInstance(project).getGeneralSettings().setMavenHome(path)`. |
| Any other variable (`PATH`, etc.) | Environment injection only; no IDE setting mapping. |

Notes:

- Only variables actually present/changed by the current snapshot are mapped; if a variable disappears from `.envrc`, do not automatically clear/revert previous tool settings in v1 (keeps behavior predictable; user can change manually).
- Repeated imports must be idempotent: reuse an existing SDK with the same home path rather than registering duplicates; avoid setting values that already match.
- External system refresh behavior after changing Gradle/Maven settings must be verified in the Phase 0 spike; trigger the minimum necessary refresh/notification if settings alone are not picked up.
- SDK registration and project/IDE settings naturally persist as IDE configuration (unlike env values, which are never written to run configs/workspace state).
- Keep adapters tiny and separate (`JavaToolSync`, `GradleToolSync`, `MavenToolSync`) so optional plugin absence cannot break the core plugin.

## 6. User-facing lifecycle and UI

### 6.1 Triggers

1. **Project opened**: startup activity detects applicable `.envrc`, starts initial import automatically in background; on success stores internal snapshot and runs tool sync. If cancelled before first success -> no env applied. If blocked/error -> one actionable notification + no env.
2. **Manual reload**: action "Reload Direnv Environment" (Tools menu / main toolbar / status widget click) and right-click action on `.envrc` files ("Reload Direnv for this .envrc"). User can click `.envrc` action at any time. No editor banner needed initially.
3. **Configuration run**: before each Run/Debug configuration starts, trigger a fresh import for the relevant project; the launch waits for it, then uses fresh snapshot. If cancelled/failed/timed out -> proceed with previous snapshot (or no env if never loaded). Tool sync also runs after successful pre-run import. Reload is not triggered for terminal sessions.
4. **Project closed**: cancel in-flight import and drop cached snapshot.

### 6.2 Visual progress and cancellation

- Status bar widget shows state at a glance:
  - `No .envrc` / disabled
  - `Direnv: loading...` with Cancel action/link
  - `Direnv: loaded (N vars)` (tooltip may list variable names/count, never values)
  - `Direnv: stale` / `Direnv: blocked` / `Direnv: error`
  - A `Reload` action is always reachable from the widget popup/menu when idle; while loading, popup offers `Cancel`.
- Also run import in a cancellable background task/progress so the IDE stays responsive; long nix evaluation shows progress and can be cancelled.
- Cancel semantics: cancel aborts child process/tree and ignores any result; current snapshot is retained if one exists, otherwise no env. For a run-triggered reload, the run proceeds with the fallback snapshot after cancel.
- No notification spam: blocked/error/stale notifications once per episode; state changes update widget instead.

### 6.3 State and precedence

- Child env precedence: inherited base env -> snapshot removals/restores/overlay -> explicit run-config env (explicit wins; direnv unset does not remove an explicitly configured value).
- A process working directory inside a loaded `.envrc` tree uses that snapshot; outside it (or outside project when parent search off) gets no direnv injection.
- Terminal env is out of scope.

## 7. Simple code structure

Keep pure logic separate from IDE wiring; avoid over-abstraction:

- `DirenvSnapshot` / `DirenvStatus`: immutable snapshot (`envrcDir`, loaded map, unset set, watches, timestamp), state enum.
- `DirenvCli`: invoke/parse direnv (sanitized env, JSON, watches, blocked/fallback/error, bounded output, timeout/cancel/process-tree kill). Accept an injectable process runner for tests.
- `EnvironmentMerger`: pure function applying snapshot + launch restore + explicit env precedence.
- `Discovery`: project-root `.envrc` lookup; optional parent-directory lookup when enabled; never auto-scans nested `.envrc` (manual selection is handled by the context action).
- `DirenvEnvironmentService` (project service): single owner of state/snapshot/load coordinator; latest-wins reload; listeners for UI; trigger tool sync on success; resolve env for workdir.
- `DirenvEnvCustomizer`: `CommandLineEnvCustomizer`; project/workdir mapping; applies snapshot via merger; recursion guard.
- `ToolSettingsSync` with small optional-plugin adapters (`JavaToolSync`, `GradleToolSync`, `MavenToolSync`).
- UI: `DirenvStatusWidget`, `ReloadDirenvAction` / `.envrc` context action, `DirenvSettingsConfigurable` (executable path, parent search off by default, sync tool settings on/off).
- Startup activity and run-trigger integration (project service + execution hook) are thin glue.
- No `LocalTerminalCustomizer`, no provider interface hierarchy, no persisted env state.

## 8. Implementation stages

### Phase 0 — Skeleton + test/API spike

- Create `new-impl/` Kotlin IntelliJ Platform Gradle plugin (Gradle plugin 2.20.x, target 253/263; optional Java/Gradle/Maven plugins).
- Verify in test sandbox:
  - `CommandLineEnvCustomizer` called for Java/debug/test, Gradle and Maven run configs; whether explicit env and parent-env flag are visible as expected.
  - `LocalTerminalCustomizer` not needed/not registered.
  - Tool settings APIs mutate and persist as expected (JDK registration, project SDK, Gradle JVM/home, Maven JRE/home) and whether refresh is needed.
  - Reliable pre-run hook/threading for reload on configuration run, with visible progress/cancel.
  - `testUi` Starter/Driver smoke run under Xvfb (see section 9).
- Unit test pure parsing/merging/process behavior.

### Phase 1 — Core environment import + in-flight injection

- `DirenvSnapshot`, `DirenvCli`, discovery, merger, watch/staleness, error/blocked/fallback handling, process cancellation/kill.
- `DirenvEnvironmentService` + startup auto-import + `CommandLineEnvCustomizer` + manual reload action (incl. `.envrc` context) + state widget/progress/cancel.
- Verify run configs receive env without persisted edits, unset/override precedence, launch-from-direnv sanitization, blocked/error/cancel fallback.

### Phase 2 — Tool settings sync

- Implement `JAVA_HOME` JDK/project/Gradle/Maven JVM mapping, `GRADLE_HOME` local distribution, Maven home mapping, settings toggle, optional-plugin isolation.
- Verify idempotence, persistence, refresh behavior, and that disabling sync leaves only process injection.

### Phase 3 — Pre-run refresh, polish, e2e

- Reload-on-configuration-run hook with progress/cancel and fallback.
- Parent-directory search option (off default), `.envrc` click/context action polish, notification/status refinements.
- Full e2e tests + plugin verifier.

## 9. Testing strategy

### Layers

1. **Unit tests (`./gradlew test`)**: pure `DirenvCli` JSON/watches/diff parsing, launch sanitization, blocked/fallback, merger precedence, discovery boundary/parent option, process timeout/kill, cancellation, latest-wins coordinator.
2. **Platform integration tests (IntelliJ test framework)**: plugin loaded in test IDE; fixture project with `.envrc`; assert customizer EP registration and `GeneralCommandLine.setupEnvironment()` behavior; test tool sync (ProjectRootManager, GradleSettings, MavenRunner/general settings); exercise reload/error notifications; use fake direnv scripts.
3. **Real IDE UI integration tests (`testUi` Starter/Driver, IntelliJ Platform Gradle Plugin 2.20.x)**:
   - Starts a real IDE with built plugin, opens fixture project, drives actions/UI via Driver, captures screenshots/logs, fails on IDE exceptions/freezes. Headful; run under Xvfb with `DISPLAY`.
   - Prefer Community target for automated runs to avoid Ultimate license activation; verify 2026.3 separately if needed.
   - Fixture: generated Java/Gradle project with allowed `.envrc`, watched file, `.idea/runConfigurations` containing Java Application (prints env to stdout/file), explicit override variable, a Gradle task, and a `.envrc` set/unset/PATH case. Run `direnv allow` externally in fixture setup.
   - Scenarios: project-open auto-import with visual loading + cancel (initial cancel -> no env); manual reload via action/right-click; run-triggered reload applies changed env; run config env values/path/unset/explicit override/no persisted run-config edits/no `DIRENV_*`; blocked -> notification once -> external allow -> reload; watcher staleness indicator; tool settings sync (project SDK/Gradle JVM/Maven JRE/Gradle home/Maven home) and persistence; parent-search option off/on; launch-from-outer-direnv-shell contamination; settings page/status widget/notifications screenshots.
4. **Ad-hoc `runIde` on Xvfb** with `xdotool`/screenshots for visual debugging; not primary automated gate.

### Environment facts / user involvement

- Current machine: Linux Wayland, Nix available, Java 21/Gradle 9.4.1 in dev shell; installed IntelliJ IDEA Ultimate 2026.3.1. `Xvfb`/`xdotool`/screenshot tools not currently installed but can be obtained via `nix shell nixpkgs#xvfb-run nixpkgs#xdotool nixpkgs#imagemagick nixpkgs#scrot` (or added to dev shell). Use isolated Xvfb/sandboxes/temp config dirs; never the live user config/desktop.
- User interference is not needed for unit/platform tests or automated `testUi`/Xvfb runs. Possible one-time blocker: license/consent in a fresh Ultimate sandbox (avoid with Community target, or user logs in once if Ultimate testing is required). Optional final visual check in user's IDE can be done on request.

### Isolation and assertions

- No network-dependent `.envrc` in fixtures; fake direnv for unit tests, real direnv for e2e.
- Assert via fixture process stdout/output files and platform state, not by reading env values from logs/UI; logs contain no values. Check both success and failure/cancel behavior; verify run-config XML/workspace unchanged and no auto-allow.

### Phase 0 testing deliverable

- Headless platform test launching a `GeneralCommandLine`/Java run config in a fixture project and asserting injected/removed/override env.
- Minimal `testUi` Starter/Driver smoke test under Xvfb that starts the real IDE with built plugin, opens fixture, invokes a run config, verifies env output file and no IDE errors; document exact command and sandbox setup.

## 10. Acceptance criteria for v1

- Opening a project with a project-contained `.envrc` automatically imports it with visible progress/cancel; cancel on first load leaves no env; successful import stores in-memory state and sets up SDK/tool settings.
- Run/Debug configurations receive direnv env in flight (set, unset, PATH, explicit override) without any persisted run-config environment edits; terminal is untouched.
- Manual reload action and right-click `.envrc` reload work at any time; configuration runs trigger a fresh reload and proceed with previous/no env if cancelled or failed.
- Automatic discovery uses only the project-root `.envrc`; if absent and parent-directory search is enabled (off by default), it searches parent directories; nested `.envrc` files are never auto-discovered and can be loaded manually via right-click context action.
- Blocked/error/nix-fallback/cancel/timeout keep previous usable env (or no env initially), never auto-allow or spam notifications.
- `JAVA_HOME`/`GRADLE_HOME`/`MAVEN_HOME` sync updates project/tool settings when enabled, idempotently, without breaking installs lacking optional plugins.
- Launching the IDE from an active direnv shell cannot leak outer env or corrupt imported env.
- All core behavior is covered by unit/platform/e2e tests, and `testUi` smoke path is documented and runnable under Xvfb.
