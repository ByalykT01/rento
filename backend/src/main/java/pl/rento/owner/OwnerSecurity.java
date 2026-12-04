package pl.rento.owner;

import java.util.ArrayList;

import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;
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
        boolean localRenter = environment.matchesProfiles("local-renter");
        http.authorizeHttpRequests(requests -> requests
                .requestMatchers("/api/owner/**").hasRole("OWNER")
                .requestMatchers("/api/renter/**").hasRole("RENTER")
                .anyRequest().permitAll());
        http.exceptionHandling(exceptions -> exceptions
                .defaultAuthenticationEntryPointFor(
                        new HttpStatusEntryPoint(localOwner ? HttpStatus.UNAUTHORIZED : HttpStatus.NOT_FOUND),
                        PathPatternRequestMatcher.withDefaults().matcher("/api/owner/**"))
                .defaultAuthenticationEntryPointFor(
                        new HttpStatusEntryPoint(localRenter ? HttpStatus.UNAUTHORIZED : HttpStatus.NOT_FOUND),
                        PathPatternRequestMatcher.withDefaults().matcher("/api/renter/**")));
        http.requestCache(cache -> cache.disable());
        // Quote requests are anonymous and consume JSON. They use no authority from the owner's session.
        http.csrf(csrf -> csrf.ignoringRequestMatchers(
                PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/listings/{id}/stay-quotes")));
        if (localOwner || localRenter) {
            var ownerHome = new SimpleUrlAuthenticationSuccessHandler("/owner");
            var renterHome = new SimpleUrlAuthenticationSuccessHandler("/");
            http.formLogin(login -> login.successHandler((request, response, auth) -> {
                var home = auth.getAuthorities().stream().anyMatch(role -> role.getAuthority().equals("ROLE_OWNER")) ? ownerHome : renterHome;
                home.onAuthenticationSuccess(request, response, auth);
            }));
            http.logout(logout -> logout.logoutSuccessUrl(localRenter ? "/" : "/owner"));
        }
        return http.build();
    }

    @Bean
    @Profile({"local-owner", "local-renter"})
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
