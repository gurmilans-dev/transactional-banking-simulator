package io.github.gurmilansdev.bankingsim.identity.web;

import java.time.Clock;
import java.time.Duration;

import io.github.gurmilansdev.bankingsim.identity.application.AuthenticationResults.PasswordChangeResult;
import io.github.gurmilansdev.bankingsim.identity.application.AuthenticationService;
import io.github.gurmilansdev.bankingsim.identity.application.ProfileService;
import io.github.gurmilansdev.bankingsim.identity.web.IdentityDtos.ChangePasswordRequest;
import io.github.gurmilansdev.bankingsim.identity.web.IdentityDtos.UpdateProfileRequest;
import io.github.gurmilansdev.bankingsim.identity.web.IdentityDtos.UserResponse;
import io.github.gurmilansdev.bankingsim.platform.security.CurrentUser;
import io.github.gurmilansdev.bankingsim.platform.security.RequiresCurrentAuthorization;
import io.github.gurmilansdev.bankingsim.platform.web.ApplicationException;
import io.github.gurmilansdev.bankingsim.platform.web.ErrorCode;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The profile of the current user (API specification §11.2). The user is always the one of the
 * access token: no endpoint here takes a user identifier.
 */
@RestController
class ProfileController {

    private final AuthenticationService authentication;

    private final ProfileService profiles;

    private final Clock clock;

    ProfileController(AuthenticationService authentication, ProfileService profiles, Clock clock) {
        this.authentication = authentication;
        this.profiles = profiles;
        this.clock = clock;
    }

    @GetMapping("/api/v1/me")
    UserResponse me(CurrentUser user) {
        return authentication.profile(user.id()).map(UserResponse::of).orElseThrow(ProfileController::unknownUser);
    }

    @PatchMapping("/api/v1/me")
    @RequiresCurrentAuthorization
    UserResponse changeName(@Valid @RequestBody UpdateProfileRequest request, CurrentUser user) {
        return profiles.changeName(user.id(), request.fullName()).map(UserResponse::of)
                .orElseThrow(ProfileController::unknownUser);
    }

    /** 204, and every session is over: the client signs in again with the new password. */
    @PostMapping("/api/v1/me/password")
    @RequiresCurrentAuthorization
    ResponseEntity<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request, CurrentUser user) {
        if (request.newPassword().equals(request.currentPassword())) {
            throw new ApplicationException(ErrorCode.VALIDATION_FAILED, "newPassword: must differ from the current password.");
        }
        return switch (profiles.changePassword(user.id(), request.currentPassword(), request.newPassword())) {
            case PasswordChangeResult.Changed changed -> ResponseEntity.noContent().build();
            case PasswordChangeResult.CurrentPasswordIncorrect incorrect ->
                    throw new ApplicationException(ErrorCode.CURRENT_PASSWORD_INCORRECT, "The current password is not correct.");
            case PasswordChangeResult.Locked locked -> throw new ApplicationException(ErrorCode.LOGIN_TEMPORARILY_LOCKED,
                    "Too many failed attempts. Retry later.", Duration.between(clock.instant(), locked.until()));
            case PasswordChangeResult.Busy busy ->
                    throw new ApplicationException(ErrorCode.SERVICE_UNAVAILABLE, "Too many requests at the same time. Retry shortly.");
        };
    }

    private static ApplicationException unknownUser() {
        return new ApplicationException(ErrorCode.RESOURCE_NOT_FOUND, "Unknown user.");
    }
}
