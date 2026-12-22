package com.harolaunch.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.security.core.Authentication;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService authService;

    public AuthController(AuthService authService) { this.authService = authService; }

    private static final String EMAIL_MESSAGE = "Enter a valid email address.";
    private static final String NAME_MESSAGE = "Name must be 2 to 80 characters.";
    private static final String PASSWORD_MESSAGE = "Password must be 12 to 72 characters.";

    public record RegisterRequest(@NotBlank(message = EMAIL_MESSAGE) @Email(message = EMAIL_MESSAGE) String email,
                                 @NotBlank(message = NAME_MESSAGE) @Size(min = 2, max = 80, message = NAME_MESSAGE) String displayName,
                                 @NotBlank(message = PASSWORD_MESSAGE) @Size(min = 12, max = 72, message = PASSWORD_MESSAGE) String password) {}
    public record LoginRequest(@NotBlank(message = EMAIL_MESSAGE) @Email(message = EMAIL_MESSAGE) String email,
                               @NotBlank(message = "Enter your password.") String password) {}
    public record AuthResponse(String accessToken, String tokenType, long expiresInSeconds,
                               DeveloperSummary user) {}
    public record DeveloperSummary(String id, String email, String displayName, String role, String profileSlug) {}

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    AuthResponse register(@Valid @RequestBody RegisterRequest request) {
        return authService.register(request);
    }

    @PostMapping("/login")
    AuthResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    @GetMapping("/me")
    DeveloperSummary me(Authentication authentication) {
        return authService.currentUser(authentication.getName());
    }
}
