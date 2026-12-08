package br.edu.ufersa.pw.agendaoncologica.application.api.user;

import br.edu.ufersa.pw.agendaoncologica.application.api.user.dto.AuthenticatedUserResponse;
import br.edu.ufersa.pw.agendaoncologica.application.api.user.dto.UserRegistrationRequest;
import br.edu.ufersa.pw.agendaoncologica.application.usecases.user.GerenciarUsuarioUseCase;
import br.edu.ufersa.pw.agendaoncologica.application.usecases.user.RegistrarUsuarioUseCase;
import br.edu.ufersa.pw.agendaoncologica.domain.user.User;
import lombok.RequiredArgsConstructor;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.UUID;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {
    private final RegistrarUsuarioUseCase registrarUsuarioUseCase;
    private final GerenciarUsuarioUseCase gerenciarUsuarioUseCase;

    /** Só ADMIN cadastra: autocadastro dava ROLE_USER a qualquer um, com leitura de prescrições e agenda. */
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping
    public ResponseEntity<AuthenticatedUserResponse> register(@Valid @RequestBody UserRegistrationRequest user) {
        User criado = registrarUsuarioUseCase.executar(user);
        var location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(criado.getId())
                .toUri();
        return ResponseEntity.created(location).body(AuthenticatedUserResponse.fromUser(criado));
    }

    @GetMapping("/me")
    public ResponseEntity<AuthenticatedUserResponse> me(
            @AuthenticationPrincipal User userAuthentication
    ) {
        return ResponseEntity.ok(AuthenticatedUserResponse.fromUser(userAuthentication));
    }

    @DeleteMapping("/me")
    public ResponseEntity<Void> deleteMe(
            @AuthenticationPrincipal User userAuthentication
    ) {
        gerenciarUsuarioUseCase.excluir(userAuthentication.getId());
        return ResponseEntity.noContent().build();
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/{userId}")
    public ResponseEntity<AuthenticatedUserResponse> getUserById(@PathVariable UUID userId) {
        return ResponseEntity.ok(AuthenticatedUserResponse.fromUser(gerenciarUsuarioUseCase.porId(userId)));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @DeleteMapping("/{userId}")
    public ResponseEntity<Void> deleteUser(@PathVariable UUID userId) {
        gerenciarUsuarioUseCase.excluir(userId);
        return ResponseEntity.noContent().build();
    }
}
