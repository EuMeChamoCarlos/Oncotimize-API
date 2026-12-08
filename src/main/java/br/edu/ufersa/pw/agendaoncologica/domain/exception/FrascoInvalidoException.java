package br.edu.ufersa.pw.agendaoncologica.domain.exception;

/**
 * Frasco (apresentação) com valor inválido (→ 400). Invariante violada no nascimento ou em comportamento.
 */
public class FrascoInvalidoException extends DomainException {

    public FrascoInvalidoException(String campo, String motivo) {
        super("Frasco inválido! campo=" + campo + " motivo=" + motivo);
    }
}
