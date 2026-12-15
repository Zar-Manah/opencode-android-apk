## Summary

<!-- Describe what this PR changes and why. Note that this is an unofficial Android wrapper for anomalyco/opencode-rune + anomalyco/opencode. -->

## Checklist

- [ ] Tested on `minSdkVersion 24` compatibility (`CompatUtils` where needed)
- [ ] `./gradlew :app:lintRelease` passes with 0 errors
- [ ] Any C changes in `app/src/main/jni/` compile with `-Wall -Wextra -Werror` and `-Wl,-z,max-page-size=16384`
- [ ] No API keys, keystores, personal paths, or hardware-specific workarounds included
- [ ] Documentation updated if behavior or permissions changed
