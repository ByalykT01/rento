package pl.rento.owner;

import java.io.IOException;
import java.util.ArrayList;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.context.request.async.WebAsyncUtils;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerExceptionResolver;

@Configuration(proxyBeanMethods = false)
class OwnerSecurity {
    @Bean
    SecurityFilterChain security(HttpSecurity http, Environment environment,
                                 @Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver) throws Exception {
        boolean staging = environment.matchesProfiles("private-staging");
        boolean ownerEnabled = staging || environment.matchesProfiles("local-owner");
        boolean renterEnabled = staging || environment.matchesProfiles("local-renter");
        var paths = PathPatternRequestMatcher.withDefaults();
        var stream = paths.matcher(HttpMethod.GET, "/api/conversations/{id}/events");
        http.authorizeHttpRequests(requests -> requests
                // MVC redispatches the authorized stream to finish it, even after logout invalidates the session.
                .requestMatchers(request -> request.getDispatcherType() == DispatcherType.ASYNC
                        && stream.matches(request)
                        && WebAsyncUtils.getAsyncManager(request).hasConcurrentResult()).permitAll()
                .requestMatchers("/api/owner/**").hasRole("OWNER")
                .requestMatchers("/api/renter/**").hasRole("RENTER")
                .requestMatchers("/api/conversations", "/api/conversations/**").hasAnyRole("OWNER", "RENTER")
                .requestMatchers(HttpMethod.GET, "/api/status", "/api/listings", "/api/listings/{id}",
                        "/api/listings/{id}/stay-estimate", "/api/listings/{id}/photos/{photoId}",
                        "/api/stay-quotes/{id}",
                        "/api/overview/{z}/{x}/{y}.mvt").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/listings/{id}/stay-quotes", "/api/payments/payu/notifications").permitAll()
                .requestMatchers("/api/**").denyAll()
                .anyRequest().permitAll());
        var api = paths.matcher("/api/**");
        AccessDeniedHandler browserDenied = new AccessDeniedHandlerImpl();
        AccessDeniedHandler denied = (request, response, cause) -> {
            if (api.matches(request)) {
                writeProblem(resolver, request, response, HttpStatus.FORBIDDEN);
            } else {
                browserDenied.handle(request, response, cause);
            }
        };
        http.exceptionHandling(exceptions -> exceptions
                .accessDeniedHandler(denied)
                .defaultAuthenticationEntryPointFor(
                        (request, response, cause) -> writeProblem(resolver, request, response,
                                ownerEnabled ? HttpStatus.UNAUTHORIZED : HttpStatus.NOT_FOUND),
                        paths.matcher("/api/owner/**"))
                .defaultAuthenticationEntryPointFor(
                        (request, response, cause) -> writeProblem(resolver, request, response,
                                renterEnabled ? HttpStatus.UNAUTHORIZED : HttpStatus.NOT_FOUND),
                        paths.matcher("/api/renter/**"))
                .defaultAuthenticationEntryPointFor(
                        (request, response, cause) -> writeProblem(resolver, request, response, HttpStatus.UNAUTHORIZED),
                        paths.matcher("/api/conversations/**")));
        http.requestCache(cache -> cache.disable());
        // Quote requests are anonymous and consume JSON. They use no authority from the owner's session.
        http.csrf(csrf -> csrf.ignoringRequestMatchers(
                PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/listings/{id}/stay-quotes"),
                PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/payments/payu/notifications")));
        if (ownerEnabled || renterEnabled) {
            var ownerHome = new SimpleUrlAuthenticationSuccessHandler("/owner");
            var renterHome = new SimpleUrlAuthenticationSuccessHandler("/");
            http.formLogin(login -> login.successHandler((request, response, auth) -> {
                var home = auth.getAuthorities().stream().anyMatch(role -> role.getAuthority().equals("ROLE_OWNER")) ? ownerHome : renterHome;
                home.onAuthenticationSuccess(request, response, auth);
            }));
            http.logout(logout -> logout.logoutSuccessUrl(renterEnabled ? "/" : "/owner"));
        }
        return http.build();
    }

    private static void writeProblem(HandlerExceptionResolver resolver, HttpServletRequest request,
                                     HttpServletResponse response, HttpStatus status) throws IOException {
        if (resolver.resolveException(request, response, null, new ResponseStatusException(status)) == null) {
            response.sendError(status.value());
        }
    }

    @Bean
    @Profile("(local-owner | local-renter) & !private-staging")
    UserDetailsService demoAccounts(Environment environment) {
        var accounts = new ArrayList<UserDetails>();
        if (environment.matchesProfiles("local-owner")) accounts.add(account(environment, "OWNER"));
        if (environment.matchesProfiles("local-renter")) accounts.add(account(environment, "RENTER"));
        return new InMemoryUserDetailsManager(accounts);
    }

    private UserDetails account(Environment environment, String role) {
        String prefix = "RENTO_" + role + "_";
        String username = environment.getRequiredProperty(prefix + "USERNAME");
        String password = environment.getRequiredProperty(prefix + "PASSWORD");
        if (username.isBlank() || password.isBlank()) {
            throw new IllegalArgumentException("Local " + role + " credentials must be nonempty");
        }
        return User.withUsername(username.strip())
                .password(PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(password))
                .roles(role)
                .build();
    }
}
