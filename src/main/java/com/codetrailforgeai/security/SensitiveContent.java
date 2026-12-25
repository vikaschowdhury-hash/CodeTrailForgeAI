package com.codetrailforgeai.security;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Heuristic detection and redaction of secrets and sensitive file names.
 *
 * <p><b>Defense in depth, not a guarantee.</b> The patterns catch common credential formats and assignments but
 * cannot find every secret. They are used at two points: {@link com.codetrailforgeai.index.CodeIndex} excludes matching files from the
 * index, and the outbound path to the AI provider redacts matches in evidence and tool results again. Never
 * rely on this class as a data-loss-prevention control; do not index code you may not share.
 *
 * <p>All patterns use bounded or linear-time constructs, and the class is stateless and thread-safe.
 */
public final class SensitiveContent {
    /** Text that replaces every redacted match. */
    public static final String REDACTION = "[REDACTED]";

    /** Secret-bearing keywords that, when assigned a literal value, indicate a credential. */
    private static final String KEYWORDS = "(?:password|passwd|secret(?:[_-]?key)?|api[_-]?key|access[_-]?token|auth[_-]?token"
            + "|refresh[_-]?token|client[_-]?secret|private[_-]?key)";

    /** File names that are never indexed, matched against the complete name. */
    private static final Pattern SENSITIVE_FILE_NAME = Pattern.compile(
            "(?i)(.*(?:credential|secret|password|passwd|private.?key|keystore|[.]env).*"
                    + "|id_(?:rsa|dsa|ecdsa|ed25519).*"
                    + "|.*[.](?:pem|key|p12|pfx|jks|keystore|ppk|kdbx|ovpn|tfstate|tfvars)"
                    + "|kubeconfig|[.]?netrc|[.]?pgpass|[.]?htpasswd|[.]git-credentials)");

    /** Content patterns, each of which marks a match as a likely secret. */
    private static final List<Pattern> CONTENT_PATTERNS = List.of(
            // PEM private key blocks, up to the END line or the end of the text if it is missing.
            Pattern.compile("-----BEGIN (?:[A-Z]+ ){0,3}PRIVATE KEY(?: BLOCK)?-----[\\s\\S]*?(?:-----END (?:[A-Z]+ ){0,3}PRIVATE KEY(?: BLOCK)?-----|$)"),
            // Well-known token formats.
            Pattern.compile("\\b(?:AKIA|ASIA)[0-9A-Z]{16}\\b"),
            Pattern.compile("\\bgh[pousr]_[A-Za-z0-9]{36,}\\b"),
            Pattern.compile("\\bgithub_pat_[A-Za-z0-9_]{50,}"),
            Pattern.compile("\\bsk-ant-[A-Za-z0-9_-]{20,}"),
            Pattern.compile("\\bsk-[A-Za-z0-9]{32,}\\b"),
            Pattern.compile("\\bxox[abprs]-[A-Za-z0-9-]{10,}"),
            Pattern.compile("\\bAIza[0-9A-Za-z_-]{35}\\b"),
            Pattern.compile("\\b[sr]k_(?:live|test)_[A-Za-z0-9]{16,}"),
            Pattern.compile("\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}"),
            Pattern.compile("(?i)\\bbearer\\s+[A-Za-z0-9._~+/=-]{20,}"),
            // Credentials embedded in a URL, such as scheme://user:password@host.
            Pattern.compile("(?i)\\b[a-z][a-z0-9+.-]{1,15}://[^/\\s:@]{1,64}:[^/\\s@]{3,64}@"),
            // Quoted literal assigned to a secret-like name, e.g. apiKey = "abcdefgh1234".
            Pattern.compile("(?i)" + KEYWORDS + "[\"']?\\s*(?::=|=>|[:=])\\s*[\"'][^\"'\\s$]{8,}[\"']"),
            // Unquoted value on a line that starts with a secret-like key, as in .properties, YAML and env files.
            Pattern.compile("(?im)^[ \\t]*[\\w.-]{0,60}?" + KEYWORDS + "[ \\t]*[:=][ \\t]*[^\\s\"'$#()<>{}\\[\\],;]{8,}[ \\t]*$"));

    /** Utility class. */
    private SensitiveContent() {
    }

    /**
     * Tells whether a file name looks like it holds credentials, keys or state files and must not be indexed.
     *
     * @param name file name without directories
     * @return {@code true} for names such as {@code credentials.json}, {@code id_rsa}, {@code *.pem},
     *         {@code *.tfstate} or {@code kubeconfig}
     */
    public static boolean isSensitiveFileName(String name) {
        return SENSITIVE_FILE_NAME.matcher(name).matches();
    }

    /**
     * Tells whether text contains something that looks like a secret.
     *
     * @param text text to inspect; {@code null} is treated as empty
     * @return {@code true} if any secret pattern matches; heuristic, so {@code false} is not proof of absence
     */
    public static boolean containsSecret(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (Pattern pattern : CONTENT_PATTERNS) {
            if (pattern.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Replaces everything that looks like a secret with {@value #REDACTION}.
     *
     * @param text text to clean; {@code null} is treated as empty
     * @return the redacted text; never {@code null}
     */
    public static String redact(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String result = text;
        for (Pattern pattern : CONTENT_PATTERNS) {
            result = pattern.matcher(result).replaceAll(REDACTION);
        }
        return result;
    }
}
