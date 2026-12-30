# Releasing Poa

## Once: give GitHub the signing key

On the repository page, open **Settings → Secrets and variables → Actions** and add two repository
secrets:

| Name | Value |
| --- | --- |
| `SIGNING_KEY` | the output of the command below |
| `SIGNING_PASSWORD` | the text after `password=` in `signing.properties` |

```bash
base64 -w0 tidemark.jks
```

The key file keeps the app's first name, Tidemark. Keep your own backup: GitHub never shows a secret
again, and without the key no update can be installed over an existing Poa.

## Every release

1. In `app/build.gradle.kts`, raise `versionName` (1.3 → 1.3.1 for fixes, 1.4 for features) and add 1 to
   `versionCode`.
2. Add a section such as `## 1.4` at the top of `CHANGELOG.md`. It becomes the release notes.
3. Commit, push, and wait for the **Test** check to pass.
4. Tag that commit and push the tag:

   ```bash
   git tag v1.4 && git push origin v1.4
   ```

5. When the **Release** workflow is done, open the draft under **Releases**, install its APK over your
   current Poa, and try it.
6. Publish the draft.

If the workflow fails, its message says what to fix. Then delete the tag, commit the fix and tag again:

```bash
git push --delete origin v1.4 && git tag -d v1.4
```

Never reuse the number of a published release.
