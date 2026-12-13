package com.harolaunch.auth;

import java.util.Locale;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.harolaunch.auth.AuthController.AuthResponse;
import com.harolaunch.auth.AuthController.DeveloperSummary;
import com.harolaunch.auth.AuthController.LoginRequest;
import com.harolaunch.auth.AuthController.RegisterRequest;

@Service
public class AuthService {
    private final DeveloperAccountRepository accounts;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;

    public AuthService(DeveloperAccountRepository accounts, PasswordEncoder passwordEncoder, TokenService tokenService) {
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        if (accounts.existsByEmail(email)) throw new IllegalArgumentException("An account with this email already exists.");
        DeveloperAccount account = accounts.save(new DeveloperAccount(email, request.displayName().trim(),
                passwordEncoder.encode(request.password())));
        return response(account);
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        DeveloperAccount account = accounts.findByEmail(email)
                .filter(found -> passwordEncoder.matches(request.password(), found.getPasswordHash()))
                .orElseThrow(() -> new IllegalArgumentException("Email or password is incorrect."));
        return response(account);
    }

    private AuthResponse response(DeveloperAccount account) {
        return new AuthResponse(tokenService.issue(account), "Bearer", tokenService.lifetimeSeconds(),
                new DeveloperSummary(account.getId().toString(), account.getEmail(), account.getDisplayName(), account.getRole().name(), account.getProfileSlug()));
    }

    @Transactional(readOnly = true)
    public DeveloperSummary currentUser(String id) {
        DeveloperAccount account = accounts.findById(java.util.UUID.fromString(id))
                .orElseThrow(() -> new IllegalArgumentException("Account was not found."));
        return new DeveloperSummary(account.getId().toString(), account.getEmail(), account.getDisplayName(), account.getRole().name(), account.getProfileSlug());
    }
}
