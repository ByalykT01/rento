package pl.rento.owner;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

@Configuration(proxyBeanMethods = false)
class OwnerSecurity {
    @Bean
    SecurityFilterChain security(HttpSecurity http, Environment environment) throws Exception {
        boolean localOwner = environment.matchesProfiles("local-owner");
        http.authorizeHttpRequests(requests -> requests
                .requestMatchers("/api/owner/**").hasRole("OWNER")
                .anyRequest().permitAll());
        http.exceptionHandling(exceptions -> exceptions
                .defaultAuthenticationEntryPointFor(
                        new HttpStatusEntryPoint(localOwner ? HttpStatus.UNAUTHORIZED : HttpStatus.NOT_FOUND),
                        PathPatternRequestMatcher.withDefaults().matcher("/api/owner/**")));
        http.requestCache(cache -> cache.disable());
        // Quote requests are anonymous and consume JSON. They use no authority from the owner's session.
        http.csrf(csrf -> csrf.ignoringRequestMatchers(
                PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/listings/{id}/stay-quotes")));
        if (localOwner) {
            http.formLogin(login -> login.defaultSuccessUrl("/owner", true));
            http.logout(logout -> logout.logoutSuccessUrl("/owner"));
        }
        return http.build();
    }

    @Bean
    @Profile("local-owner")
    UserDetailsService ownerAccount(
            @Value("${RENTO_OWNER_USERNAME}") String username,
            @Value("${RENTO_OWNER_PASSWORD}") String password) {
        if (username.isBlank() || password.isBlank()) {
            throw new IllegalArgumentException("Local owner credentials must be nonempty");
        }
        var encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
        var owner = User.withUsername(username.strip())
                .password(encoder.encode(password))
                .roles("OWNER")
                .build();
        return new InMemoryUserDetailsManager(owner);
    }
}
