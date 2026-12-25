## Summary
<!-- What does this change and why? -->

## Checklist
- [ ] `./mvnw -B clean verify` passes (no API key needed)
- [ ] `./mvnw javadoc:javadoc -Dshow=private -Ddoclint=all` passes
- [ ] New or changed classes and methods have JavaDoc
- [ ] Tests added or updated; no test calls a real external API
- [ ] No secrets, local paths or IDE files included
- [ ] Docs / CHANGELOG updated if behavior changed
- [ ] Security checks (secret filtering, symlink, allowlist) are not weakened
