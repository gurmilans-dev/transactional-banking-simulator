package io.github.gurmilansdev.bankingsim.platform.security.internal;

import java.util.List;

import io.github.gurmilansdev.bankingsim.platform.security.SecurityVersions;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** What Spring MVC needs from the security of the platform: the current user, and the check of DI-19. */
@Configuration(proxyBeanMethods = false)
class CurrentUserWebConfiguration implements WebMvcConfigurer {

    private final SecurityVersions securityVersions;

    CurrentUserWebConfiguration(SecurityVersions securityVersions) {
        this.securityVersions = securityVersions;
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new CurrentUserArgumentResolver());
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new CurrentAuthorizationInterceptor(securityVersions)).addPathPatterns("/api/v1/**");
    }
}
