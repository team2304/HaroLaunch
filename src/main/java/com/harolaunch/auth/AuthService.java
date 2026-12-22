package com.harolaunch.auth;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import com.harolaunch.common.api.ConflictException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import com.harolaunch.auth.AuthController.AuthResponse;
import com.harolaunch.auth.AuthController.DeveloperSummary;
import com.harolaunch.auth.AuthController.LoginRequest;
import com.harolaunch.auth.AuthController.RegisterRequest;

/** Deliberately without transactions: hashing a password is slow, and must not hold a database connection meanwhile. */
@Service
public class AuthService {
    /** BCrypt reads no more than this, so anything longer is refused instead of being cut silently. */
    private static final int MAX_PASSWORD_BYTES = 72;

    private final DeveloperAccountRepository accounts;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;

    public AuthService(DeveloperAccountRepository accounts, PasswordEncoder passwordEncoder, TokenService tokenService) {
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
    }

    public AuthResponse register(RegisterRequest request) {
        if (request.password().getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES)
            throw new IllegalArgumentException("Password is too long. Accented letters and emoji count as two to four characters.");
        String email = normalized(request.email());
        requireUnused(email);
        DeveloperAccount account = new DeveloperAccount(email, request.displayName().trim(), passwordEncoder.encode(request.password()));
        try { return response(accounts.save(account)); }
        catch (DataIntegrityViolationException exception) {
            requireUnused(email); // someone else signed up with it while the password was being hashed
            throw exception;
        }
    }

    public AuthResponse login(LoginRequest request) {
        DeveloperAccount account = accounts.findByEmail(normalized(request.email()))
                .filter(found -> passwordEncoder.matches(request.password(), found.getPasswordHash()))
                .orElseThrow(() -> new BadCredentialsException("Email or password is incorrect."));
        return response(account);
    }

    public DeveloperSummary currentUser(String id) {
        return summary(accounts.findById(UUID.fromString(id))
                .orElseThrow(() -> new BadCredentialsException("This account no longer exists. Sign in again.")));
    }

    private static String normalized(String email) { return email.trim().toLowerCase(Locale.ROOT); }

    private void requireUnused(String email) {
        if (accounts.existsByEmail(email)) throw new ConflictException("An account with this email already exists.");
    }

    private AuthResponse response(DeveloperAccount account) {
        return new AuthResponse(tokenService.issue(account), "Bearer", tokenService.lifetimeSeconds(), summary(account));
    }

    private static DeveloperSummary summary(DeveloperAccount account) {
        return new DeveloperSummary(account.getId().toString(), account.getEmail(), account.getDisplayName(), account.getRole().name(), account.getProfileSlug());
    }
}
