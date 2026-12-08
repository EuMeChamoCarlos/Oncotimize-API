package br.edu.ufersa.pw.agendaoncologica.domain.user;

import static org.assertj.core.api.Assertions.assertThat;

import br.edu.ufersa.pw.agendaoncologica.domain.auth.Auth;
import br.edu.ufersa.pw.agendaoncologica.domain.role.Role;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;

class UserTest {

    @Test
    void shouldExposeSecurityDetailsFromUserState() {
        Auth auth = new Auth("admin@agenda.test", "encoded-password");

        Role role = new Role();
        role.setName("ADMIN");

        User user = new User();
        user.setAuth(auth);
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);

        assertThat(user.getUsername()).isEqualTo("admin@agenda.test");
        assertThat(user.getPassword()).isEqualTo("encoded-password");
        assertThat(user.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_ADMIN");
        assertThat(user.isEnabled()).isTrue();
        assertThat(user.isAccountNonExpired()).isTrue();
        assertThat(user.isAccountNonLocked()).isTrue();
        assertThat(user.isCredentialsNonExpired()).isTrue();
    }

    @Test
    void shouldDisableInactiveUser() {
        User user = new User();
        user.setStatus(UserStatus.INACTIVE);

        assertThat(user.isEnabled()).isFalse();
    }
}
