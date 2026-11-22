package com.flowbank.identity.application;

import java.util.UUID;

import com.flowbank.identity.IdentityDirectory;
import com.flowbank.identity.application.AuthenticationResults.RegistrationResult;
import com.flowbank.identity.persistence.UserStore;
import org.springframework.stereotype.Service;

@Service
class IdentityDirectoryService implements IdentityDirectory {

    private final AuthenticationService authentication;

    private final UserStore users;

    IdentityDirectoryService(AuthenticationService authentication, UserStore users) {
        this.authentication = authentication;
        this.users = users;
    }

    @Override
    public UUID ensureUser(String email, String password, String fullName) {
        return switch (authentication.register(email, password, fullName)) {
            case RegistrationResult.Registered registered -> registered.user().id();
            case RegistrationResult.EmailAlreadyRegistered taken -> users.findByEmail(email).orElseThrow().id();
            case RegistrationResult.Busy busy -> throw new IllegalStateException("Too many hashes in progress");
        };
    }
}
