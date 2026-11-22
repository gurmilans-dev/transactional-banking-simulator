package com.flowbank.platform.web.internal;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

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
}
