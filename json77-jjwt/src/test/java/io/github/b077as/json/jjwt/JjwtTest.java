package io.github.b077as.json.jjwt;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Encoders;
import io.jsonwebtoken.security.Jwks;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Neither jjwt-gson nor jjwt-jackson is on this classpath: jjwt has to find json77. */
class JjwtTest {

    @Test
    void signsAndVerifiesWithTheClaimsKeptExactly() {
        KeyPair keys = Jwts.SIG.ES384.keyPair().build();
        Instant expiry = Instant.now().plus(5, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        String userId = UUID.randomUUID().toString();
        String token = Jwts.builder()
                .subject(userId)
                .claim("userId", userId)
                .claim("type", "access")
                .claim("roles", List.of("a", "b"))
                .claim("nested", Map.of("n", 1, "big", 9007199254740993L, "text", "</script> é 😀"))
                .expiration(Date.from(expiry))
                .signWith(keys.getPrivate(), Jwts.SIG.ES384)
                .compact();
        Claims claims = Jwts.parser().verifyWith(keys.getPublic()).build().parseSignedClaims(token).getPayload();
        assertEquals(userId, claims.getSubject());
        assertEquals("access", claims.get("type", String.class));
        assertEquals(List.of("a", "b"), claims.get("roles"));
        assertEquals(Date.from(expiry), claims.getExpiration());
        Map<?, ?> nested = claims.get("nested", Map.class);
        assertEquals(Long.valueOf(9007199254740993L), nested.get("big"));
        assertEquals("</script> é 😀", nested.get("text"));
    }

    private static String sign(SecretKey key, String header, String payload) throws Exception {
        Base64.Encoder base64 = Base64.getUrlEncoder().withoutPadding();
        String body = base64.encodeToString(header.getBytes(StandardCharsets.UTF_8)) + "."
                + base64.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(key);
        return body + "." + base64.encodeToString(mac.doFinal(body.getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void correctlySignedButHostileTokensAreRefused() throws Exception {
        SecretKey key = Jwts.SIG.HS256.key().build();
        var parser = Jwts.parser().verifyWith(key).build();
        String header = "{\"alg\":\"HS256\"}";
        assertEquals("a", parser.parseSignedClaims(sign(key, header, "{\"sub\":\"a\"}")).getPayload().getSubject());
        for (String payload : List.of(
                "{\"sub\":\"a\",\"sub\":\"b\"}",
                "{\"x\":" + "[".repeat(100) + "]".repeat(100) + "}",
                "{\"x\":\"" + "a".repeat(200_000) + "\"}",
                "{\"x\":1e999999999}")) {
            String token = sign(key, header, payload);
            assertThrows(JwtException.class, () -> parser.parseSignedClaims(token),
                    payload.substring(0, Math.min(40, payload.length())));
        }
        String doubled = sign(key, "{\"alg\":\"HS256\",\"alg\":\"none\"}", "{\"sub\":\"a\"}");
        assertThrows(JwtException.class, () -> parser.parseSignedClaims(doubled));
    }

    @Test
    void jsonWebKeysAreWritten() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        var jwk = Jwks.builder().key(Jwts.SIG.HS256.key().build()).build();
        new Json77JwtSerializer<Object>().serialize(jwk, out);
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("\"kty\":\"oct\"") && text.contains("\"k\":\""
                + Encoders.BASE64URL.encode(jwk.toKey().getEncoded()) + "\""), "the key value is unwrapped");
    }
}
