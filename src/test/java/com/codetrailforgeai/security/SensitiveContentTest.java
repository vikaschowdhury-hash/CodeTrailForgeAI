package com.codetrailforgeai.security;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for {@link SensitiveContent}; the filter is a heuristic, so these cover common formats only. */
class SensitiveContentTest {
    /** Common credential formats and secret assignments are detected. */
    @Test void detectsCommonSecretFormats() {
        String[] secrets = {
            "-----BEGIN RSA PRIVATE KEY-----\nabc\n-----END RSA PRIVATE KEY-----",
            "key = AKIAIOSFODNN7EXAMPLE",
            "token ghp_abcdefghijklmnopqrstuvwxyz0123456789",
            "sk-ant-api03-abcdefghijklmnopqrstu",
            "Authorization: Bearer abcdefghijklmnopqrstuvwxyz",
            "jdbc:postgresql://admin:hunter2pw@db:5432/app",
            "client.secret = \"abcd1234efgh\"",
            "app.secret=abcdefgh12345",
            "DB_PASSWORD: s3cretvalue99",
            "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abcdefghijkl"
        };
        for (String s : secrets) {
            assertTrue(SensitiveContent.containsSecret(s), s);
        }
    }

    /** Ordinary code, placeholders and property references are not flagged. */
    @Test void ignoresOrdinaryCode() {
        assertFalse(SensitiveContent.containsSecret("class OrderService { void createOrder() {} }"));
        assertFalse(SensitiveContent.containsSecret("password=${DB_PASSWORD}"));
        assertFalse(SensitiveContent.containsSecret("String password = readPassword();"));
        assertFalse(SensitiveContent.containsSecret(null));
    }

    /** Redaction removes the secret but keeps surrounding text. */
    @Test void redactsOnlyTheSecret() {
        String out = SensitiveContent.redact("before AKIAIOSFODNN7EXAMPLE after");
        assertEquals("before " + SensitiveContent.REDACTION + " after", out);
        assertFalse(SensitiveContent.redact("db.password = hunter2hunter2\nnext").contains("hunter2"));
        assertTrue(SensitiveContent.redact("db.password = hunter2hunter2\nnext").contains("next"));
        assertEquals("", SensitiveContent.redact(null));
    }

    /** Key stores, key files, state files and dotenv names are sensitive; source names are not. */
    @Test void classifiesFileNames() {
        for (String n : new String[]{"server.pem", "tls.key", "store.p12", "app.jks", "id_rsa", "id_ed25519.pub",
                "terraform.tfstate", "prod.tfvars", ".env", "credentials.json", "kubeconfig", ".git-credentials"}) {
            assertTrue(SensitiveContent.isSensitiveFileName(n), n);
        }
        for (String n : new String[]{"OrderService.java", "README.md", "pom.xml"}) {
            assertFalse(SensitiveContent.isSensitiveFileName(n), n);
        }
    }
}
