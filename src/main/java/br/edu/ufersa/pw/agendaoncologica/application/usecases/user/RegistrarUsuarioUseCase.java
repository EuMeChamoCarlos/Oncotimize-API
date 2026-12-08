package br.edu.ufersa.pw.agendaoncologica.application.usecases.user;

import br.edu.ufersa.pw.agendaoncologica.application.api.user.dto.UserRegistrationRequest;
import br.edu.ufersa.pw.agendaoncologica.domain.auth.AuthService;
import br.edu.ufersa.pw.agendaoncologica.domain.exception.DocumentoInvalidoException;
import br.edu.ufersa.pw.agendaoncologica.domain.exception.RecursoDuplicadoException;
import br.edu.ufersa.pw.agendaoncologica.domain.exception.RecursoNaoEncontradoException;
import br.edu.ufersa.pw.agendaoncologica.domain.profile.Profile;
import br.edu.ufersa.pw.agendaoncologica.domain.role.Role;
import br.edu.ufersa.pw.agendaoncologica.domain.role.RoleRepository;
import br.edu.ufersa.pw.agendaoncologica.domain.role.RoleType;
import br.edu.ufersa.pw.agendaoncologica.domain.user.User;
import br.edu.ufersa.pw.agendaoncologica.domain.user.UserRepository;
import br.edu.ufersa.pw.agendaoncologica.infrastructure.services.utils.DocumentValidatorUtil;
import br.edu.ufersa.pw.agendaoncologica.infrastructure.services.utils.StringSanitizer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Caso de uso: registrar usuário. Único dono de @Transactional na escrita.
 */
@Service
public class RegistrarUsuarioUseCase {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final AuthService authService;

    public RegistrarUsuarioUseCase(
            UserRepository userRepository,
            RoleRepository roleRepository,
            AuthService authService) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.authService = authService;
    }

    @Transactional
    public User executar(UserRegistrationRequest request) {
        String sanitizedUsername = StringSanitizer.sanitizeString(request.getUsername());

        if (userRepository.existsByAuthUsername(sanitizedUsername)) {
            throw new RecursoDuplicadoException("Usuário", "email", sanitizedUsername);
        }

        User newUser = new User();

//        if (request.getStatus() != null) {
//            newUser.setStatus(request.getStatus());
//        }

        Profile profile = new Profile();
        profile.setName(request.getName());
        profile.setDocument(request.getDocument());
        profile.setPhone(request.getPhone());
        profile.setBirthDate(request.getBirthDate());
        newUser.setProfile(profile);

        if (profile.getDocument() != null) {
            String document = profile.getDocument();
            if (document.length() == 11 && !new DocumentValidatorUtil().checkCpf(document)) {
                throw new DocumentoInvalidoException(document);
            } else if (document.length() == 14 && !new DocumentValidatorUtil().checkCnpj(document)) {
                throw new DocumentoInvalidoException(document);
            }
        }

        // Registro público nasce sempre USER; ADMIN só via UPDATE manual no banco.
        String roleName = RoleType.ROLE_USER.getName();
        Role role = roleRepository.findByName(roleName)
                .orElseThrow(() -> new RecursoNaoEncontradoException("Role", roleName));
        newUser.setRole(role);

        newUser.setAuth(authService.createAuth(sanitizedUsername, request.getPassword()));

        return userRepository.save(newUser);
    }
}
