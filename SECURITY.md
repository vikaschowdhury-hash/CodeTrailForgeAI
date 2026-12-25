# Security Policy

## Supported versions
Only the latest release on the default branch receives fixes.

## Reporting a vulnerability
Use GitHub's private vulnerability reporting: **Security → Report a vulnerability** on the repository (enable it in repository settings before publishing). Do not open a public issue. Do not include real credentials or private source code in reports.

## Security model and known limits
- The server binds to `127.0.0.1` and has **no authentication**; do not expose it to a network.
- Repository files are only read, never executed. Symlinks are not followed; dot-files, dot-directories, binary and sensitive-looking files are skipped.
- Secret detection and redaction are **heuristic defense in depth, not a guarantee**. Do not index confidential code you are not allowed to send to an external provider.
- In AI modes, selected snippets are sent to Anthropic. Search-only mode stays local.
- Prompt-injection defenses (trusted/untrusted separation, delimiter escaping) reduce but do not eliminate risk; verify answers against cited sources.
- Cost and token limits are application-level safeguards, not hard billing guarantees.
