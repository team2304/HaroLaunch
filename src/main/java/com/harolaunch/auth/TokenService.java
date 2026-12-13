package com.harolaunch.auth;

import java.time.Instant;
import java.util.Date;
import javax.crypto.SecretKey;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class TokenService {
    private final SecretKey key;
    private final long lifetimeSeconds;

    public TokenService(@Value("${harolaunch.security.jwt-secret}") String secret,
                        @Value("${harolaunch.security.jwt-lifetime:3600}") long lifetimeSeconds) {
        byte[] bytes;
        try { bytes = java.util.Base64.getDecoder().decode(secret); }
        catch (IllegalArgumentException exception) { throw new IllegalStateException("JWT_SECRET must be base64 encoded."); }
        if (bytes.length < 32) throw new IllegalStateException("JWT_SECRET must decode to at least 32 bytes.");
        if (lifetimeSeconds < 60 || lifetimeSeconds > 86_400) throw new IllegalStateException("JWT lifetime must be between 60 and 86400 seconds.");
        this.key = Keys.hmacShaKeyFor(bytes);
        this.lifetimeSeconds = lifetimeSeconds;
    }

    public String issue(DeveloperAccount account) {
        Instant now = Instant.now();
        return Jwts.builder().subject(account.getId().toString()).claim("role", account.getRole().name())
                .issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(lifetimeSeconds)))
                .signWith(key).compact();
    }

    public long lifetimeSeconds() { return lifetimeSeconds; }

    public Claims verify(String token) {
        return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
    }
}
