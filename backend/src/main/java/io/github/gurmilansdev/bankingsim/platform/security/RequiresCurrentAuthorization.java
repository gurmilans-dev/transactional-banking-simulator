package io.github.gurmilansdev.bankingsim.platform.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an endpoint that must not run with an access token issued before its user's last change of
 * password, roles or status (DI-19, NFR-S8): the ones that move money, open accounts or change
 * credentials. Before the controller method runs, the token's security version is compared with the
 * current one; a superseded token gets {@code 401 ACCESS_TOKEN_OUTDATED}.
 *
 * <p>Every endpoint under {@code /api/v1/ops/} is checked too, annotated or not. Plain reads of one's
 * own data are not: for those the ten-minute window of an issued token is accepted and documented.
 *
 * <p>The check is a read before the operation, not a lock held through it: a revocation committed in
 * the few milliseconds between the check and the operation's commit is not seen. That residual
 * window is declared in ADR-0008.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RequiresCurrentAuthorization {
}
