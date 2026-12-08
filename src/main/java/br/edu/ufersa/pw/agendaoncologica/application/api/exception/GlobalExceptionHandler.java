package br.edu.ufersa.pw.agendaoncologica.application.api.exception;

import br.edu.ufersa.pw.agendaoncologica.domain.exception.ProtocoloInvalidoException;
import br.edu.ufersa.pw.agendaoncologica.domain.exception.CredenciaisInvalidasException;
import br.edu.ufersa.pw.agendaoncologica.domain.exception.DocumentoInvalidoException;
import br.edu.ufersa.pw.agendaoncologica.domain.exception.DomainException;
import br.edu.ufersa.pw.agendaoncologica.domain.exception.FrascoInvalidoException;
import br.edu.ufersa.pw.agendaoncologica.domain.exception.MedicamentoInvalidoException;
import br.edu.ufersa.pw.agendaoncologica.domain.exception.PeriodoInvalidoException;
import br.edu.ufersa.pw.agendaoncologica.domain.exception.PrescricaoInvalidaException;
import br.edu.ufersa.pw.agendaoncologica.domain.exception.RecursoDuplicadoException;
import br.edu.ufersa.pw.agendaoncologica.domain.exception.RecursoNaoEncontradoException;
import java.time.Instant;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.core.PropertyReferenceException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.ErrorResponse;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST, "Um ou mais campos estão inválidos!");
        problem.setTitle("Erro de validação de dados de entrada");
        Map<String, String> camposComErro = ex.getBindingResult().getFieldErrors().stream()
                .collect(Collectors.toMap(
                        f -> f.getField(),
                        f -> f.getDefaultMessage() != null ? f.getDefaultMessage() : "inválido",
                        (a, b) -> a));
        problem.setProperty("erros", camposComErro);
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleNotReadable(HttpMessageNotReadableException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                "Corpo da requisição malformado ou enum incompatível!");
        problem.setTitle("Erro de leitura da requisição");
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }

    @ExceptionHandler(RecursoNaoEncontradoException.class)
    public ProblemDetail handleNotFound(RecursoNaoEncontradoException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        problem.setTitle("Recurso não encontrado");
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }

    @ExceptionHandler(RecursoDuplicadoException.class)
    public ProblemDetail handleConflict(RecursoDuplicadoException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        problem.setTitle("Recurso já existe");
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }

    @ExceptionHandler(CredenciaisInvalidasException.class)
    public ProblemDetail handleUnauthorized(CredenciaisInvalidasException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, ex.getMessage());
        problem.setTitle("Falha de autenticação");
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }

    @ExceptionHandler(AuthenticationException.class)
    public ProblemDetail handleSpringUnauthorized(AuthenticationException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.UNAUTHORIZED, "Não autenticado!");
        problem.setTitle("Não autenticado");
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ProblemDetail handleForbidden(AccessDeniedException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.FORBIDDEN, "Acesso negado! Requer permissão de ADMIN.");
        problem.setTitle("Acesso negado");
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }

    @ExceptionHandler({PrescricaoInvalidaException.class, DocumentoInvalidoException.class,
            MedicamentoInvalidoException.class, ProtocoloInvalidoException.class, PeriodoInvalidoException.class,
            FrascoInvalidoException.class})
    public ProblemDetail handleBadRequest(DomainException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
        problem.setTitle("Violação de regra de negócio");
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }

    @ExceptionHandler(DomainException.class)
    public ProblemDetail handleDomain(DomainException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage());
        problem.setTitle("Violação de regra de negócio");
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }

    /** Restrição do banco (ex: índice único de confirmação em corrida): conflito, não erro interno. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail handleIntegridade(DataIntegrityViolationException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT, "A operação conflita com o estado atual dos dados!");
        problem.setTitle("Conflito");
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }

    /** UUID, data ou enum inválido no path/query (ex: GET /api/prescricoes/abc). */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ProblemDetail handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST, "Parâmetro '" + ex.getName() + "' com valor inválido!");
        problem.setTitle("Erro de leitura da requisição");
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }

    /** ?sort= com campo que não existe na entidade (ex: GET /api/otimizacoes?...&sort=foo): erro do cliente, não 500. */
    @ExceptionHandler(PropertyReferenceException.class)
    public ProblemDetail handleOrdenacaoInvalida(PropertyReferenceException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST, "Não é possível ordenar por '" + ex.getPropertyName() + "'!");
        problem.setTitle("Erro de leitura da requisição");
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleFallback(Exception ex) {
        // Exceções do Spring MVC (rota inexistente 404, método 405, media type 415...) já trazem o status certo.
        if (ex instanceof ErrorResponse erro) {
            ProblemDetail problem = erro.getBody();
            problem.setProperty("timestamp", Instant.now());
            return problem;
        }
        // O cliente recebe só a mensagem genérica; o stacktrace fica no log do servidor.
        log.error("Erro interno não tratado", ex);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR, "Erro interno inesperado!");
        problem.setTitle("Erro interno");
        problem.setProperty("timestamp", Instant.now());
        return problem;
    }
}
