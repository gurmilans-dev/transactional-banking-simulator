package io.github.gurmilansdev.bankingsim.identity.application;

import java.util.UUID;

import io.github.gurmilansdev.bankingsim.identity.persistence.UserStore;
import io.github.gurmilansdev.bankingsim.identity.persistence.UserStore.StoredUser;
import io.github.gurmilansdev.bankingsim.platform.security.SecurityVersions;
import org.springframework.stereotype.Service;

/** The port of DI-19, answered by the module that owns users: one read by primary key. */
@Service
class CurrentSecurityVersions implements SecurityVersions {

    private final UserStore users;

    CurrentSecurityVersions(UserStore users) {
        this.users = users;
    }

    @Override
    public boolean isCurrent(UUID userId, long securityVersion) {
        return users.findById(userId)
                .filter(StoredUser::isActive)
                .map(user -> user.securityVersion() == securityVersion)
                .orElse(false);
    }
}
