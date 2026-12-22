package com.harolaunch.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import com.harolaunch.support.IntegrationTest;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

class AuthApiTest extends IntegrationTest {

    private Reply register(String email, String password) {
        return send("POST", "/api/v1/auth/register", null, Map.of("email", email, "displayName", "Jane Doe", "password", password));
    }

    private Reply login(String email, String password) {
        return send("POST", "/api/v1/auth/login", null, Map.of("email", email, "password", password));
    }

    private static String signedToken(String subject, Instant expiry) {
        return Jwts.builder().subject(subject).claim("role", "USER").expiration(Date.from(expiry))
                .signWith(Keys.hmacShaKeyFor(Base64.getDecoder().decode(JWT_SECRET))).compact();
    }

    @Test
    void signsUpThenSignsInWithAnyLetterCase() {
        String email = uniqueEmail();
        Reply created = register(email, PASSWORD);
        assertThat(created.status()).isEqualTo(201);
        assertThat(created.json().path("user").path("profileSlug").asString()).startsWith("jane-doe-");

        Reply signedIn = login(email.toUpperCase(), PASSWORD);
        assertThat(signedIn.status()).isEqualTo(200);
        Reply me = get("/api/v1/auth/me", signedIn.json().path("accessToken").asString());
        assertThat(me.status()).isEqualTo(200);
        assertThat(me.json().path("email").asString()).isEqualTo(email);
    }

    @Test
    void missingInvalidAndExpiredTokensAreAll401() {
        String expired = signedToken(UUID.randomUUID().toString(), Instant.now().minusSeconds(60));
        for (String token : new String[]{null, "not-a-token", expired}) {
            Reply reply = get("/api/v1/projects", token);
            assertThat(reply.status()).as("token %s", token).isEqualTo(401);
            assertThat(reply.header("Content-Type")).startsWith("application/problem+json");
            assertThat(reply.header("WWW-Authenticate")).startsWith("Bearer");
            assertThat(reply.json().path("detail").asString()).contains("Sign in");
        }
    }

    @Test
    void tokenOfAnAccountThatNoLongerExistsIs401() {
        String orphan = signedToken(UUID.randomUUID().toString(), Instant.now().plusSeconds(600));
        assertThat(get("/api/v1/auth/me", orphan).status()).isEqualTo(401);
    }

    @Test
    void wrongPasswordAndUnknownEmailAreIndistinguishable() {
        String email = uniqueEmail();
        register(email, PASSWORD);
        Reply wrongPassword = login(email, "not the password");
        Reply unknownEmail = login(uniqueEmail(), PASSWORD);
        assertThat(wrongPassword.status()).isEqualTo(401);
        assertThat(wrongPassword.json().path("detail").asString()).isEqualTo("Email or password is incorrect.");
        assertThat(unknownEmail.status()).isEqualTo(401);
        assertThat(unknownEmail.text()).isEqualTo(wrongPassword.text());
    }

    @Test
    void duplicateEmailIsAConflict() {
        String email = uniqueEmail();
        register(email, PASSWORD);
        Reply second = register(email, PASSWORD);
        assertThat(second.status()).isEqualTo(409);
        assertThat(second.json().path("detail").asString()).isEqualTo("An account with this email already exists.");
    }

    @Test
    void simultaneousSignUpsWithOneEmailCreateOneAccount() throws Exception {
        String email = uniqueEmail();
        List<Integer> statuses = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Future<Reply>> replies = new ArrayList<>();
            for (int i = 0; i < 8; i++) replies.add(pool.submit(() -> register(email, PASSWORD)));
            for (Future<Reply> reply : replies) statuses.add(reply.get().status());
        }
        assertThat(statuses).containsOnlyOnce(201).containsOnly(201, 409);
    }

    @Test
    void validationErrorsSayWhatToFix() {
        Reply reply = send("POST", "/api/v1/auth/register", null, Map.of("email", "nope", "displayName", "Jane Doe", "password", "short"));
        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.json().path("detail").asString())
                .contains("Enter a valid email address.").contains("Password must be 12 to 72 characters.");
        assertThat(reply.json().path("errors")).hasSize(2);
    }

    @Test
    void passwordTooLongForBcryptIsRejectedClearly() {
        Reply reply = register(uniqueEmail(), "é".repeat(40)); // 40 characters, 80 bytes; BCrypt reads 72
        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.json().path("detail").asString()).contains("Password").contains("too long");
    }
}
