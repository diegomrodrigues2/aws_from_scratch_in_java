package com.mycloud.security.auth;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

/**
 * Encodes, decodes and verifies JSON Web Tokens using HMAC-SHA256.
 *
 * <p>Token format: Base64URL(header).Base64URL(payload).Base64URL(signature)
 * where the signature covers the bytes of "header.payload".
 */
public final class JWTCodec {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder BASE64URL = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder BASE64URL_DECODER = Base64.getUrlDecoder();

    private JWTCodec() {}

    // -------------------------------------------------------------------------
    // Public API
    // -------------------------------------------------------------------------

    /**
     * Encodes a JWT into a compact Base64URL string.
     *
     * @param jwt    the token to encode
     * @param secret the HMAC-SHA256 signing key
     * @return compact token string: header.payload.signature
     */
    public static String encode(JWT jwt, byte[] secret) {
        String encodedHeader = BASE64URL.encodeToString(
                serializeHeader(jwt.getHeader()).getBytes(StandardCharsets.UTF_8));
        String encodedPayload = BASE64URL.encodeToString(
                serializePayload(jwt.getPayload()).getBytes(StandardCharsets.UTF_8));

        String signingInput = encodedHeader + "." + encodedPayload;
        byte[] signature = computeHmac(signingInput.getBytes(StandardCharsets.UTF_8), secret);
        String encodedSignature = BASE64URL.encodeToString(signature);

        return signingInput + "." + encodedSignature;
    }

    /**
     * Decodes a compact JWT string into a structured {@link JWT} object.
     * Does NOT verify the signature — use {@link #verify} for that.
     *
     * @param token the compact token string
     * @return the decoded JWT
     * @throws JWTParseException if the token is malformed
     */
    public static JWT decode(String token) throws JWTParseException {
        String[] parts = splitToken(token);

        JWTHeader header = parseHeader(base64UrlDecode(parts[0]));
        JWTPayload payload = parsePayload(base64UrlDecode(parts[1]));
        byte[] signature = BASE64URL_DECODER.decode(parts[2]);

        return new JWT(header, payload, signature);
    }

    /**
     * Verifies the HMAC-SHA256 signature of a compact JWT string.
     *
     * @param token  the compact token string
     * @param secret the HMAC-SHA256 verification key
     * @return {@code true} if the signature is valid, {@code false} otherwise
     */
    public static boolean verify(String token, byte[] secret) {
        String[] parts;
        try {
            parts = splitToken(token);
        } catch (JWTParseException e) {
            return false;
        }

        String signingInput = parts[0] + "." + parts[1];
        byte[] expectedSignature = computeHmac(
                signingInput.getBytes(StandardCharsets.UTF_8), secret);
        byte[] actualSignature;
        try {
            actualSignature = BASE64URL_DECODER.decode(parts[2]);
        } catch (IllegalArgumentException e) {
            return false;
        }

        return MessageDigest.isEqual(expectedSignature, actualSignature);
    }

    // -------------------------------------------------------------------------
    // JSON serialization (manual — no external libraries)
    // -------------------------------------------------------------------------

    static String serializeHeader(JWTHeader header) {
        return "{\"alg\":\"" + escapeJson(header.getAlg())
                + "\",\"typ\":\"" + escapeJson(header.getTyp()) + "\"}";
    }

    static String serializePayload(JWTPayload payload) {
        StringBuilder sb = new StringBuilder("{");
        sb.append("\"sub\":\"").append(escapeJson(payload.getSub())).append("\"");
        sb.append(",\"iss\":\"").append(escapeJson(payload.getIss())).append("\"");
        sb.append(",\"org_id\":\"").append(escapeJson(payload.getOrgId())).append("\"");
        sb.append(",\"account_id\":\"").append(escapeJson(payload.getAccountId())).append("\"");
        sb.append(",\"roles\":[");
        boolean first = true;
        for (String role : payload.getRoles()) {
            if (!first) sb.append(",");
            sb.append("\"").append(escapeJson(role)).append("\"");
            first = false;
        }
        sb.append("]");
        sb.append(",\"iat\":").append(payload.getIat());
        sb.append(",\"exp\":").append(payload.getExp());
        sb.append(",\"jti\":\"").append(escapeJson(payload.getJti())).append("\"");
        sb.append("}");
        return sb.toString();
    }

    // -------------------------------------------------------------------------
    // JSON parsing (manual — no external libraries)
    // -------------------------------------------------------------------------

    private static JWTHeader parseHeader(String json) throws JWTParseException {
        try {
            String alg = extractStringField(json, "alg");
            String typ = extractStringField(json, "typ");
            return new JWTHeader(alg, typ);
        } catch (IllegalArgumentException e) {
            throw new JWTParseException("Invalid JWT header: " + e.getMessage(), e);
        }
    }

    private static JWTPayload parsePayload(String json) throws JWTParseException {
        try {
            String sub = extractStringField(json, "sub");
            String iss = extractStringField(json, "iss");
            String orgId = extractStringField(json, "org_id");
            String accountId = extractStringField(json, "account_id");
            Set<String> roles = extractStringArray(json, "roles");
            long iat = extractLongField(json, "iat");
            long exp = extractLongField(json, "exp");
            String jti = extractStringField(json, "jti");
            return new JWTPayload(sub, iss, orgId, accountId, roles, iat, exp, jti);
        } catch (IllegalArgumentException e) {
            throw new JWTParseException("Invalid JWT payload: " + e.getMessage(), e);
        }
    }

    // -------------------------------------------------------------------------
    // Minimal JSON field extractors
    // -------------------------------------------------------------------------

    /** Extracts the value of a JSON string field: "key":"value" */
    static String extractStringField(String json, String key) {
        String searchKey = "\"" + key + "\"";
        int keyIndex = json.indexOf(searchKey);
        if (keyIndex < 0) {
            throw new IllegalArgumentException("Missing field: " + key);
        }
        int colonIndex = json.indexOf(':', keyIndex + searchKey.length());
        if (colonIndex < 0) {
            throw new IllegalArgumentException("Malformed field: " + key);
        }
        int valueStart = colonIndex + 1;
        while (valueStart < json.length() && json.charAt(valueStart) == ' ') valueStart++;
        if (valueStart >= json.length() || json.charAt(valueStart) != '"') {
            throw new IllegalArgumentException("Expected string value for field: " + key);
        }
        return parseJsonString(json, valueStart);
    }

    /** Extracts the value of a JSON numeric field: "key":123 */
    static long extractLongField(String json, String key) {
        String searchKey = "\"" + key + "\"";
        int keyIndex = json.indexOf(searchKey);
        if (keyIndex < 0) {
            throw new IllegalArgumentException("Missing field: " + key);
        }
        int colonIndex = json.indexOf(':', keyIndex + searchKey.length());
        if (colonIndex < 0) {
            throw new IllegalArgumentException("Malformed field: " + key);
        }
        int valueStart = colonIndex + 1;
        while (valueStart < json.length() && json.charAt(valueStart) == ' ') valueStart++;
        int valueEnd = valueStart;
        while (valueEnd < json.length()
                && (Character.isDigit(json.charAt(valueEnd)) || json.charAt(valueEnd) == '-')) {
            valueEnd++;
        }
        if (valueStart == valueEnd) {
            throw new IllegalArgumentException("Missing numeric value for field: " + key);
        }
        try {
            return Long.parseLong(json.substring(valueStart, valueEnd));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid numeric value for field: " + key, e);
        }
    }

    /** Extracts a JSON string array field: "key":["a","b"] */
    static Set<String> extractStringArray(String json, String key) {
        String searchKey = "\"" + key + "\"";
        int keyIndex = json.indexOf(searchKey);
        if (keyIndex < 0) {
            throw new IllegalArgumentException("Missing field: " + key);
        }
        int colonIndex = json.indexOf(':', keyIndex + searchKey.length());
        if (colonIndex < 0) {
            throw new IllegalArgumentException("Malformed field: " + key);
        }
        int arrayStart = json.indexOf('[', colonIndex);
        int arrayEnd = json.indexOf(']', arrayStart);
        if (arrayStart < 0 || arrayEnd < 0) {
            throw new IllegalArgumentException("Expected array for field: " + key);
        }
        String arrayContent = json.substring(arrayStart + 1, arrayEnd).trim();
        Set<String> result = new HashSet<>();
        if (arrayContent.isEmpty()) {
            return result;
        }
        int pos = 0;
        while (pos < arrayContent.length()) {
            while (pos < arrayContent.length() && arrayContent.charAt(pos) != '"') pos++;
            if (pos >= arrayContent.length()) break;
            String value = parseJsonString(arrayContent, pos);
            result.add(value);
            // advance past the closing quote and the value
            pos += value.length() + 2; // opening + closing quotes
            // skip comma
            while (pos < arrayContent.length()
                    && (arrayContent.charAt(pos) == ',' || arrayContent.charAt(pos) == ' ')) {
                pos++;
            }
        }
        return result;
    }

    /**
     * Parses a JSON string starting at the opening quote at {@code start}.
     * Handles basic escape sequences (\", \\, \n, \r, \t).
     */
    private static String parseJsonString(String json, int start) {
        if (json.charAt(start) != '"') {
            throw new IllegalArgumentException("Expected '\"' at position " + start);
        }
        StringBuilder sb = new StringBuilder();
        int i = start + 1;
        while (i < json.length()) {
            char c = json.charAt(i);
            if (c == '"') {
                return sb.toString();
            } else if (c == '\\') {
                i++;
                if (i >= json.length()) break;
                char escaped = json.charAt(i);
                switch (escaped) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    default: sb.append(escaped);
                }
            } else {
                sb.append(c);
            }
            i++;
        }
        throw new IllegalArgumentException("Unterminated string starting at position " + start);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static String[] splitToken(String token) throws JWTParseException {
        if (token == null || token.isEmpty()) {
            throw new JWTParseException("Token must not be null or empty");
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw new JWTParseException(
                    "Invalid JWT format: expected 3 parts separated by '.', got " + parts.length);
        }
        return parts;
    }

    private static String base64UrlDecode(String encoded) throws JWTParseException {
        try {
            byte[] bytes = BASE64URL_DECODER.decode(encoded);
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new JWTParseException("Invalid Base64URL encoding: " + e.getMessage(), e);
        }
    }

    private static byte[] computeHmac(byte[] data, byte[] secret) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret, HMAC_ALGORITHM));
            return mac.doFinal(data);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("HmacSHA256 not available", e);
        } catch (InvalidKeyException e) {
            throw new IllegalArgumentException("Invalid HMAC key", e);
        }
    }

    /** Escapes special characters in a JSON string value. */
    private static String escapeJson(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }
}
