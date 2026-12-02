package br.edu.ufersa.pw.oncotimize.domain.services.fracionamento;

import java.time.LocalTime;
import java.util.List;

/**
 * Ponto único para modelos de otimização do fracionamento. Plano do dia, agenda e simulação dependem só desta
 * interface: trocar o modelo é trocar a implementação, sem mexer no resto da API.
 *
 * <p>Todo modelo recebe a mesma {@link Instancia} (um medicamento, os pacientes que podem dividir frascos e as
 * apresentações) e usa o que precisa: dados opcionais (horário de cada dose, estabilidade após a abertura) ficam
 * nulos quando não existem, e cada modelo diz o que faz sem eles.
 *
 * <p>Implementações: {@link ModeloGe} (Gê et al., 2023) e {@link ModeloSilva} (TBPP-BUD, Silva, 2026).
 */
public interface ModeloFracionamento {

    /** Nome curto, gravado em cada plano e usado na configuração ({@code oncotimize.otimizacao.modelo}). */
    String nome();

    /**
     * @throws IllegalArgumentException se o estoque não cobre a demanda (o chamador checa antes)
     * @throws IllegalStateException    se o solver não encontra solução
     */
    Plano resolver(Instancia instancia);

    /** Apresentação j do medicamento: volume (mg), custo do frasco e estoque. */
    record Apresentacao(double volumeMg, double custo, int estoque) {}

    /** Dose de um paciente no dia. horario nulo = sem horário (o modelo trata como no mesmo instante). */
    record Dose(double doseMg, LocalTime horario) {
        public static Dose semHorario(double doseMg) {
            return new Dose(doseMg, null);
        }
    }

    /** Apresentações do medicamento e a estabilidade após a abertura (horas; nulo = não informada). */
    record Catalogo(List<Apresentacao> apresentacoes, Double estabilidadeHoras) {}

    /** Uma instância: um medicamento num grupo de pacientes que podem dividir frascos (ex.: o mesmo dia). */
    record Instancia(List<Dose> doses, Catalogo catalogo) {
        public List<Apresentacao> apresentacoes() {
            return catalogo.apresentacoes();
        }

        public double demandaMg() {
            return doses.stream().mapToDouble(Dose::doseMg).sum();
        }

        public double capacidadeMg() {
            return apresentacoes().stream().mapToDouble(a -> a.volumeMg() * a.estoque()).sum();
        }
    }

    /** Frasco físico (numero) da apresentação (tipo) que foi aberto. */
    record FrascoAberto(int tipo, int numero) {}

    /** Fração do frasco (tipo, numero) que vai para o paciente (índice na lista de doses). */
    record Alocacao(int paciente, int tipo, int numero, double fracao) {}

    /** Resultado: custo segundo o modelo, sobra dos frascos abertos e o destino de cada dose. */
    record Plano(double custoTotal, double sobraMg, boolean otimo, List<FrascoAberto> abertos, List<Alocacao> alocacoes) {}
}
