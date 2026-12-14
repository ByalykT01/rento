package pl.rento.owner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;

@Configuration(proxyBeanMethods = false)
@Profile("private-staging")
class StagingAccounts {
    @Bean
    UserDetailsService stagingUsers(Environment environment) throws IOException {
        if (environment.matchesProfiles("local-owner", "local-renter")
                || environment.containsProperty("RENTO_OWNER_USERNAME") || environment.containsProperty("RENTO_OWNER_PASSWORD")
                || environment.containsProperty("RENTO_RENTER_USERNAME") || environment.containsProperty("RENTO_RENTER_PASSWORD")) {
            throw new IllegalStateException("Remove local demo credentials and profiles from private staging");
        }
        Path roster = Path.of(environment.getRequiredProperty("RENTO_STAGING_ACCOUNTS_FILE"));
        var users = new ArrayList<UserDetails>();
        var usernames = new HashSet<String>();
        var roles = new HashSet<String>();
        int lineNumber = 0;
        for (String line : Files.readAllLines(roster)) {
            lineNumber++;
            if (line.isBlank() || line.stripLeading().startsWith("#")) continue;
            String[] fields = line.strip().split("\\s+");
            if (fields.length != 3 || !Set.of("OWNER", "RENTER").contains(fields[0])
                    || !fields[1].matches("[a-z][a-z0-9._-]{2,63}") || fields[1].startsWith("local-")
                    || !fields[2].matches("\\{bcrypt}\\$2[aby]\\$(1[0-4])\\$[./A-Za-z0-9]{53}")
                    || !usernames.add(fields[1])) {
                throw new IllegalArgumentException("Invalid staging account on line " + lineNumber);
            }
            roles.add(fields[0]);
            users.add(User.withUsername(fields[1]).password(fields[2]).roles(fields[0]).build());
        }
        if (roles.size() != 2) {
            throw new IllegalArgumentException("Private staging requires both owner and renter accounts");
        }
        return new InMemoryUserDetailsManager(users);
    }
}
