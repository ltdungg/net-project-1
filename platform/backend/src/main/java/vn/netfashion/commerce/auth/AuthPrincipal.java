package vn.netfashion.commerce.auth;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

public record AuthPrincipal(
    String id,
    String email,
    String fullName,
    Set<String> roles,
    int tokenVersion,
    Set<String> permissions
) implements UserDetails {
    public AuthPrincipal {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
        permissions = permissions == null ? Set.of() : Set.copyOf(permissions);
        if (tokenVersion <= 0) tokenVersion = 1;
    }

    public AuthPrincipal(String id, String email, String fullName, Set<String> roles) {
        this(id, email, fullName, roles, 1, Set.of());
    }

    public boolean hasPermission(String permission) {
        return roles.contains("admin") || permissions.contains(permission);
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        List<GrantedAuthority> authorities = new ArrayList<>();
        for (String role : roles) {
            authorities.add(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase()));
        }
        for (String permission : permissions) {
            authorities.add(new SimpleGrantedAuthority("PERM_" + permission));
        }
        return authorities;
    }

    @Override public String getPassword() { return ""; }
    @Override public String getUsername() { return email; }
}
