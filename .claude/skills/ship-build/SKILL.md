---
name: ship-build
description: Build the Ancient .ipa on GitHub Actions, wait for the result, download the artifact and walk the user through sideloading it to their iPhone with AltStore. Use when the user says "build", "ship", "new ipa", "install on my phone", "app expired", or after app code changes need verification. Also diagnoses CI build failures.
---

# Ship an Ancient build

There is no Mac. The only way to compile the iOS app is the `iOS` workflow (`.github/workflows/ios.yml`) on GitHub Actions.

## 1. Preconditions

- The repo is `pradyotr/ancient` (public, so macOS minutes are free). The `gh` CLI has two accounts on this PC. Run gh commands as **pradyotr** without switching the active account: prefix them with `GH_TOKEN=$(gh auth token -u pradyotr)`.
- **Never commit or push without the user asking.** If there are uncommitted changes, show `git status --short` and ask.

## 2. Run the workflow

- A push to `main` that touches `ios/**` triggers it. Otherwise run `gh workflow run ios.yml --ref <branch>`.
- Find the run: `gh run list --workflow ios.yml --limit 1 --json databaseId,status,headSha`.
- Wait for it with `gh run watch <id> --exit-status`, run in the background. A build takes about 5–10 minutes.

## 3. If it fails

1. `gh run view <id> --log-failed`. Swift errors look like `path/File.swift:LINE:COL: error: ...`.
2. The full log is the `xcodebuild-log` artifact: `gh run download <id> -n xcodebuild-log -D ios/build/`.
3. Fix the cause in the source. `test-core` failures are AncientCore tests; run them locally in Docker (see CLAUDE.md).
4. Don't hide errors with `#if` or by deleting features without telling the user.

## 4. Download and install

```
gh run download <id> -n Ancient-ipa -D ios/build/
```

`ios/build/Ancient.ipa` is ad-hoc signed only; AltStore re-signs it.

1. Copy the .ipa into the user's iCloud Drive folder (usually `%USERPROFILE%\iCloudDrive`). Ask before writing outside the repo.
2. On the iPhone: AltStore → My Apps → **+** → pick `Ancient.ipa`. Installing over an existing copy keeps its data.

Free Apple ID limits: apps expire after 7 days (AltStore → Refresh All while AltServer runs on the PC), and 3 apps at a time including AltStore. Hisaab already uses one slot.

After the first install, the app asks for the server address, token (both printed by `deploy/setup.sh`) and the Friend ID.
