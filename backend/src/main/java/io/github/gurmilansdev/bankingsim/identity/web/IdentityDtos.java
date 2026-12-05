package io.github.gurmilansdev.bankingsim.identity.web;

import java.util.List;

import io.github.gurmilansdev.bankingsim.identity.application.AuthenticationResults.Session;
import io.github.gurmilansdev.bankingsim.identity.application.AuthenticationResults.UserView;
import io.github.gurmilansdev.bankingsim.platform.web.ApiFormat;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request and response bodies of the authentication API (specification §11.1, §11.2). */
final class IdentityDtos {

    private IdentityDtos() {
    }

    record RegisterRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotNull @Size(min = 12, max = 128) String password,
            @NotBlank @Size(max = 120) @Pattern(regexp = "[^\\p{Cntrl}]*") String fullName) {
    }

    record LoginRequest(@NotBlank @Size(max = 254) String email, @NotBlank @Size(max = 128) String password) {
    }

    record UpdateProfileRequest(@NotBlank @Size(max = 120) @Pattern(regexp = "[^\\p{Cntrl}]*") String fullName) {
    }

    /** The same length rule as at registration; both passwords are bounded before any hash is computed. */
    record ChangePasswordRequest(@NotBlank @Size(max = 128) String currentPassword,
            @NotNull @Size(min = 12, max = 128) String newPassword) {
    }

    record UserResponse(String id, String email, String fullName, List<String> roles, String createdAt) {

        static UserResponse of(UserView user) {
            return new UserResponse(user.id().toString(), user.email(), user.fullName(),
                    user.roles().stream().map(Enum::name).sorted().toList(), ApiFormat.instant(user.createdAt()));
        }
    }

    record TokenResponse(String accessToken, String tokenType, long expiresIn, UserResponse user) {

        static TokenResponse of(Session session) {
            return new TokenResponse(session.accessToken().value(), "Bearer",
                    session.accessToken().expiresIn().toSeconds(), UserResponse.of(session.user()));
        }
    }
}
