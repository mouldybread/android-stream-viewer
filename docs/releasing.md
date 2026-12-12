# Releasing

A release is a tag. Pushing `vMAJOR.MINOR[.PATCH]` runs `.github/workflows/build-release.yml`,
which builds the signed APK, writes its checksum, attests where it was built and creates a **draft**
release. You read the generated notes and publish the draft yourself.

## One-time setup

1. **Secrets** (Settings > Secrets and variables > Actions): `KEYSTORE_BASE64` (the keystore file,
   base64), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. These are the ones the old workflow used.
2. **Variable** `EXPECTED_CERT_SHA256`: the SHA-256 of the signing certificate. Take it from a release
   you already trust, for example v1.1.6:

   ```powershell
   & "$env:LOCALAPPDATA\Android\Sdk\build-tools\<version>\apksigner.bat" verify --print-certs .\StreamViewer-v1.1.6.apk
   gh variable set EXPECTED_CERT_SHA256 --body "<the SHA-256 digest from the output>"
   ```

   The workflow fails if the APK is signed by any other certificate, so a wrong secret cannot
   produce a release that existing installs refuse to update to.
3. **Tag ruleset** (Settings > Rules > Rulesets): target tags `v*`, restrict updates and deletions, so
   a published tag cannot move.
4. **Branch ruleset** `Protect main`: require a pull request and the `PR gate` check.
5. **Dependency graph** enabled (Settings > Advanced Security), for dependency review.

## Version rules

The version comes only from the tag: `vMAJOR.MINOR` or `vMAJOR.MINOR.PATCH`, no suffix. Minor and patch
are at most 99.

`versionCode = major*1000000 + minor*10000 + patch*100 + build`. A release has build 0. A build from
`main` after a tag has the number of commits since the tag (at most 99), so it installs over the
release it came from. `./gradlew printVersion` shows the name and code.

The workflow refuses a tag that is not above every existing release tag, and a tag whose commit is
not on `main`.

## Dry run

Actions > Build and release > Run workflow, branch `main`, and enter the version (for example
`1.2.0`). It runs the same checks, unit tests, signed build and certificate check as a release, and
publishes nothing. It starts from `main` only, because a run can read the signing secrets.

```powershell
gh workflow run build-release.yml --ref main -f version=1.2.0
```

The attestation and the draft release are tag-only, so a dry run does not test them. A throwaway
pre-release tag is the way to try those; delete the draft release afterwards.

## Steps

1. `main` is green and contains everything for the release.
2. Run the on-device checks from #9 on the 4K Chromecast with Google TV.
3. Tag the commit and push the tag:

   ```powershell
   git switch main
   git pull
   git tag v1.2.0
   git push origin v1.2.0
   ```

4. Wait for the three jobs (build, attest, publish). The publish job downloads the files back from
   the draft and checks them: identical to the build, checksum, signature, certificate, version and
   attestation. If a check fails it deletes the draft.
5. Open the draft on the Releases page, edit the generated notes (what changed, a "Before you upgrade"
   paragraph and the breaking changes) and publish it.

## Verifying a download

The release has the APK and a `.sha256` file.

```powershell
curl.exe -LO https://github.com/mouldybread/android-stream-viewer/releases/download/v1.2.0/StreamViewer-v1.2.0.apk
curl.exe -LO https://github.com/mouldybread/android-stream-viewer/releases/download/v1.2.0/StreamViewer-v1.2.0.apk.sha256
Get-FileHash .\StreamViewer-v1.2.0.apk -Algorithm SHA256
gh attestation verify .\StreamViewer-v1.2.0.apk --repo mouldybread/android-stream-viewer
```

The hash must match the `.sha256` file. `gh attestation verify` proves the APK was built by this
repository's release workflow from the tagged commit.
