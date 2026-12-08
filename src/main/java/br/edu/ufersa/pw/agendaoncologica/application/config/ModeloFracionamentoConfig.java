package br.edu.ufersa.pw.agendaoncologica.application.config;

import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloGe;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloSilva;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Escolhe o modelo de otimização da API: {@code otimizacao.modelo=ge} (Gê et al., 2023) ou
 * {@code silva} (TBPP-BUD, Silva, 2026). É o único lugar que conhece as implementações; o resto depende de
 * {@link ModeloFracionamento}. Um modelo novo entra na lista abaixo, sem mudar casos de uso nem a agenda.
 */
@Configuration
public class ModeloFracionamentoConfig {

    static final List<ModeloFracionamento> DISPONIVEIS = List.of(new ModeloGe(), new ModeloSilva());

    @Bean
    public ModeloFracionamento modeloFracionamento(@Value("${otimizacao.modelo:silva}") String nome) {
        return DISPONIVEIS.stream()
                .filter(m -> m.nome().equalsIgnoreCase(nome.trim()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Modelo de otimização desconhecido: '" + nome
                        + "'. Opções: " + DISPONIVEIS.stream().map(ModeloFracionamento::nome).toList()));
    }
}
