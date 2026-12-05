package io.github.gurmilansdev.bankingsim.platform.web.internal;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Registers the request filters with an explicit order and explicit dispatcher types, instead of
 * relying on defaults.
 *
 * <p>Order: after the character encoding filter ({@code HIGHEST_PRECEDENCE}) and the observation
 * filter ({@code HIGHEST_PRECEDENCE + 1}), well before Spring Security's chain (-100): responses
 * written by security, such as 401 and 403, carry the request identifier too.
 */
@Configuration(proxyBeanMethods = false)
class RequestFilterConfiguration {

    static final int REQUEST_ID_ORDER = Ordered.HIGHEST_PRECEDENCE + 10;

    @Bean
    FilterRegistrationBean<RequestIdFilter> requestIdFilter() {
        FilterRegistrationBean<RequestIdFilter> registration = new FilterRegistrationBean<>(new RequestIdFilter());
        registration.setOrder(REQUEST_ID_ORDER);
        // ERROR too: the container renders /error in a second dispatch, after the first has returned.
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ERROR);
        return registration;
    }

    @Bean
    FilterRegistrationBean<RequestLoggingFilter> requestLoggingFilter() {
        FilterRegistrationBean<RequestLoggingFilter> registration =
                new FilterRegistrationBean<>(new RequestLoggingFilter());
        registration.setOrder(REQUEST_ID_ORDER + 1);
        // REQUEST only: one line per request, not one more for its ERROR dispatch.
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        return registration;
    }

    /**
     * After the request identifier and the log line: a refused body is logged and carries the identifier.
     * The resolver is lazy: filters are created while the server starts, before Spring MVC and what it
     * depends on, down to the database, should be.
     */
    @Bean
    FilterRegistrationBean<RequestSizeLimitFilter> requestSizeLimitFilter(
            @Lazy @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        FilterRegistrationBean<RequestSizeLimitFilter> registration =
                new FilterRegistrationBean<>(new RequestSizeLimitFilter(exceptionResolver));
        registration.setOrder(REQUEST_ID_ORDER + 2);
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        return registration;
    }
}
