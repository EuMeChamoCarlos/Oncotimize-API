package br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Alocacao;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Apresentacao;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Catalogo;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Dose;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Instancia;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Plano;
import java.time.LocalTime;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Regressão dos modelos com os exemplos dos trabalhos de origem, e o que vale para qualquer modelo. */
class ModelosFracionamentoTest {

    private static final List<Apresentacao> FLUOROURACIL = List.of(
            new Apresentacao(250, 74, 20), new Apresentacao(500, 126, 30), new Apresentacao(1000, 400, 50));
    private static final List<Double> DOSES_FLUOROURACIL = List.of(300.0, 570.0, 490.0, 1270.0);
    /** Frascos de 50 e 1000 mg (tabela da farmácia, nov. 2026). */
    private static final List<Apresentacao> METOTREXATO = List.of(new Apresentacao(50, 16.02, 20), new Apresentacao(1000, 56.40, 20));

    private static Instancia semHorario(List<Double> doses, List<Apresentacao> tipos) {
        return new Instancia(doses.stream().map(Dose::semHorario).toList(), new Catalogo(tipos, null));
    }

    // ------------------------------------------------------------------------------------------------ Gê et al. (2023)

    /** Fluorouracil de Gê et al. (2023): 2630 mg, todo pelo frasco de 500 mg (US$ 0,252/mg) = US$ 662,76. */
    @Test
    void geFluorouracilDoArtigo() {
        Plano p = new ModeloGe().resolver(semHorario(DOSES_FLUOROURACIL, FLUOROURACIL));

        assertThat(p.otimo()).isTrue();
        assertThat(p.custoTotal()).isCloseTo(662.76, within(1e-6));
        assertCobreAsDoses(p, DOSES_FLUOROURACIL, FLUOROURACIL);
    }

    /** Gencitabina de 08/11 em Gê et al. (2023): 3488 mg × US$ 0,048/mg (frasco de 1 g) = US$ 167,42. */
    @Test
    void geGencitabinaDoArtigo() {
        List<Apresentacao> tipos = List.of(new Apresentacao(200, 16, 20), new Apresentacao(1000, 48, 20));

        Plano p = new ModeloGe().resolver(semHorario(List.of(3488.0), tipos));

        assertThat(p.custoTotal()).isCloseTo(167.424, within(1e-6));
    }

    // ------------------------------------------------------------------------------------------ TBPP-BUD, Silva (2026)

    /**
     * Exemplo de Silva (2026): seis doses (60, 35, 45, 50, 40, 25 mg) às 8h30, 10h, 11h30, 13h, 14h30 e 15h, frascos de
     * 100 mg. Com BUD de 6 h bastam 3 frascos; com BUD de 1 h só as doses de 14h30 e 15h dividem, e são 5.
     */
    @Test
    void silvaExemploDoTcc() {
        List<Double> mg = List.of(60.0, 35.0, 45.0, 50.0, 40.0, 25.0);
        List<LocalTime> horas = List.of(LocalTime.of(8, 30), LocalTime.of(10, 0), LocalTime.of(11, 30),
                LocalTime.of(13, 0), LocalTime.of(14, 30), LocalTime.of(15, 0));
        List<Dose> doses = IntStream.range(0, mg.size()).mapToObj(i -> new Dose(mg.get(i), horas.get(i))).toList();
        List<Apresentacao> frasco = List.of(new Apresentacao(100, 1, 10));

        Plano seis = new ModeloSilva().resolver(new Instancia(doses, new Catalogo(frasco, 6.0)));
        Plano uma = new ModeloSilva().resolver(new Instancia(doses, new Catalogo(frasco, 1.0)));

        assertThat(seis.otimo()).isTrue();
        assertThat(seis.abertos()).hasSize(3);
        assertThat(seis.custoTotal()).isCloseTo(3, within(1e-6));
        assertThat(uma.abertos()).hasSize(5);
        assertCobreAsDoses(uma, mg, frasco);
    }

    /** Sem estabilidade informada, o horário não restringe: as seis doses (255 mg) cabem em 3 frascos. */
    @Test
    void silvaSemEstabilidadeIgnoraOHorario() {
        Plano p = new ModeloSilva().resolver(semHorario(List.of(60.0, 35.0, 45.0, 50.0, 40.0, 25.0),
                List.of(new Apresentacao(100, 1, 10))));

        assertThat(p.abertos()).hasSize(3);
    }

    /**
     * Passo anterior: 68 mg de metotrexato custam 2 × 50 mg (US$ 32,04) sozinhos. Um frasco de 50 vai inteiro a cada
     * paciente e os restos (18 + 18 mg) dividem um terceiro: US$ 48,06, contra US$ 64,08 sem compartilhar.
     */
    @Test
    void silvaDoseEmVariosFrascosSoMandaORestoAoModelo() {
        List<Double> doses = List.of(68.0, 68.0);

        Plano p = new ModeloSilva().resolver(semHorario(doses, METOTREXATO));

        assertThat(p.custoTotal()).isCloseTo(3 * 16.02, within(1e-6));
        assertThat(LinhaDeBase.semCompartilhar(doses, METOTREXATO)).isCloseTo(4 * 16.02, within(1e-6));
        assertCobreAsDoses(p, doses, METOTREXATO);
    }

    /** Fluorouracil no Silva: nunca custa mais que a linha de base (830 sem dividir frasco). */
    @Test
    void silvaNuncaCustaMaisQueALinhaDeBase() {
        Plano p = new ModeloSilva().resolver(semHorario(DOSES_FLUOROURACIL, FLUOROURACIL));

        assertThat(LinhaDeBase.semCompartilhar(DOSES_FLUOROURACIL, FLUOROURACIL)).isCloseTo(830, within(1e-6));
        assertThat(p.custoTotal()).isLessThanOrEqualTo(830 + 1e-6);
        assertCobreAsDoses(p, DOSES_FLUOROURACIL, FLUOROURACIL);
    }

    // ----------------------------------------------------------------------------------------------- qualquer modelo

    @Test
    void estoqueMenorQueADemandaEhRecusado() {
        for (ModeloFracionamento m : List.of(new ModeloGe(), new ModeloSilva())) {
            assertThatThrownBy(() -> m.resolver(semHorario(List.of(600.0), List.of(new Apresentacao(250, 74, 2)))))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    /** Cada dose sai inteira das alocações, e nenhum frasco entrega mais que o seu volume. */
    private static void assertCobreAsDoses(Plano p, List<Double> doses, List<Apresentacao> tipos) {
        for (int i = 0; i < doses.size(); i++) {
            int paciente = i;
            double recebido = p.alocacoes().stream().filter(a -> a.paciente() == paciente)
                    .mapToDouble(a -> a.fracao() * tipos.get(a.tipo()).volumeMg()).sum();
            assertThat(recebido).as("dose %d", i).isCloseTo(doses.get(i), within(1e-4));
        }
        p.abertos().forEach(f -> assertThat(p.alocacoes().stream()
                .filter(a -> a.tipo() == f.tipo() && a.numero() == f.numero())
                .mapToDouble(Alocacao::fracao).sum()).isLessThanOrEqualTo(1 + 1e-6));
    }
}
