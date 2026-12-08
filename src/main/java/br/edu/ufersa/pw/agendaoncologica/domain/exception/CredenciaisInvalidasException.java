package br.edu.ufersa.pw.agendaoncologica.domain.exception;

/**
 * Credenciais inválidas (→ 401). Fail-fast no login.
 */
public class CredenciaisInvalidasException extends DomainException {

    public CredenciaisInvalidasException() {
        super("Credenciais inválidas");
    }
}
