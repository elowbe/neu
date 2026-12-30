# Publishing Neu with GitHub Actions

The [Neu releases workflow](.github/workflows/release.yml) publishes stable releases manually from `main` and nightlies from `dev`. Pushing a commit, changing a version or creating a tag alone does not publish a release.

## One-time setup

1. Keep the workflow and [packaging script](scripts/release.py) on both `main` and `dev`. GitHub reads the schedule from the default branch (`main`) and the workflow checks out `dev` for the nightly build.
2. In **Settings → Actions → General**, enable GitHub Actions. Allow the GitHub-owned checkout, setup-java, upload-artifact and download-artifact actions. The workflow pins them to commit IDs.
3. Make sure the repository can use GitHub-hosted Linux, Windows and macOS runners. Only the publishing job requests `contents: write` on GitHub’s built-in token. No personal access token, signing key or external build server is required. If publishing is denied, check organization policy and tag rules for `v*` and `nightly-*`.
4. Go to **Actions → Neu releases → Run workflow**, choose `dev`, select **nightly** and click **Run workflow**. This publishes a real prerelease. After it finishes, check **Releases** for the four ZIPs and `SHA256SUMS.txt`.
5. The desktop updater needs public read access to the releases. A private repository can test the workflow, but the app makes unauthenticated requests. It never embeds a GitHub token. Fork builds use their own repository. Review the [branding policy](TRADEMARK.md) before distributing a fork.

See GitHub’s guides to [Actions permissions](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/enabling-features-for-your-repository/managing-github-actions-settings-for-a-repository), [running a workflow manually](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/manually-run-a-workflow) and [the built-in token](https://docs.github.com/en/actions/tutorials/authenticate-with-github_token).

### Test updates before the first stable release

Extract the first nightly ZIP into an empty, writable folder and launch Neu. Run **nightly** again, or wait for the next scheduled build. With **Stable Only** selected, **Help → Check for Updates** should skip the newer preview. Choose **Help → Update Settings → Include Nightlies** to check again. Accept **Install and Restart**, then confirm the new build timestamp under **Help → About**. Choose **Stable Only** again whenever you want to leave the preview channel.

## Publish a stable or major release

1. Set the top-level version in [pom.xml](pom.xml) to a new numeric `MAJOR.MINOR.PATCH` version. For example, use `2.0.0` for the next major release. For a first release you can use the existing version if it is higher than all previous stable tags.
2. Run `mvn clean verify`. Commit the version change with the code you want to release and merge it into `main`.
3. Go to **Actions → Neu releases → Run workflow**. Select `main` and **stable**, then click **Run workflow**. GitHub tags the tested commit, generates release notes and marks the release as **Latest**. You do not need to create a tag or draft release first.
4. Check the release and try **Help → Check for Updates** in a previously installed desktop release. If the release needs a fix, increment the version and publish a new release. The workflow rejects an existing or lower stable version.

## Nightlies

The schedule requests a build at **06:17 UTC every day**. Each run gets a tag such as `nightly-20261221061700` and is marked as a prerelease. It leaves the latest stable release in place. Edit the cron expression in the workflow to change the time. GitHub may delay scheduled runs and may disable them after 60 days without activity in a public repository. See [GitHub’s schedule documentation](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#schedule).

## What the workflow ships

Maven verifies the project on Linux with JDK 21 and Java2D for headless tests. If verification fails, download the `verification-reports` artifact from the run to inspect any test reports and JVM crash logs. GitHub keeps them for seven days.

Four native jobs build the verified commit for Linux x64, Windows x64, Intel Macs and Apple Silicon. Publication waits for all four jobs and tags that same commit, even if the branch has moved. The ZIPs contain portable applications and a Java runtime. The Mac application is ad hoc signed. Developer ID signing, notarization and Windows publisher signing are not configured.

Keep the generated ZIP names and tags intact. Neu matches the version, build time and platform, checks the size and [SHA-256 digest from GitHub](https://github.blog/changelog/2025-06-03-releases-now-expose-digests-for-release-assets/), and validates the staged application before restarting. This verifies a download against the publishing repository. Protect write access to that repository and review workflow changes.

For local testing without publishing, run `python3 scripts/release.py plan stable` or `python3 scripts/release.py plan nightly` to inspect the proposed tag. A normal `mvn clean verify` makes no release and does not enable editor update checks.
