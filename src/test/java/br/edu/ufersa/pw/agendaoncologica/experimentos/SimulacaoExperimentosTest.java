package br.edu.ufersa.pw.agendaoncologica.experimentos;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import br.edu.ufersa.pw.agendaoncologica.domain.services.PlanejadorAgenda;
import br.edu.ufersa.pw.agendaoncologica.domain.services.PlanejadorAgenda.AplicacaoPlanejada;
import br.edu.ufersa.pw.agendaoncologica.domain.services.PlanejadorAgenda.Sugestao;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.LinhaDeBase;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Apresentacao;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Catalogo;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Dose;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Instancia;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Plano;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloGe;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloSilva;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Experimentos da seção 4 do artigo: simulação calibrada pela rotina da LMECC. Não faz parte da suíte —
 * só roda com {@code .\mvnw.cmd test -Dtest=SimulacaoExperimentosTest -Dexperimentos=true} e grava CSV em
 * {@code target/experimentos}. Sem banco: usa direto os modelos e o planejador do domínio. Roda os dois modelos
 * (Gê e Silva) sobre os mesmos dias sorteados; {@code -Dexperimentos.modelo=ge} ou {@code silva} roda só um.
 *
 * <p>Premissas (declaradas no artigo):
 * <ul>
 *   <li>Volume: 70, 135 e 150 preparos por dia útil (mínimo, típico e máximo informados pela farmácia, 19/11/2026).</li>
 *   <li>Parcela de cada medicamento: proporção na Tabela 4 de Gê et al. (2023), LMECC, 1 a 10/11/2019 — 288
 *       administrações, das quais paclitaxel 39, carboplatina 23, doxorrubicina 20, ciclofosfamida 13, metotrexato 2.</li>
 *   <li>Apresentações e preços: tabela da farmácia (nov. 2026); estoque folgado (não restringe).</li>
 *   <li>Doses: dose por m² dos esquemas usuais × superfície corporal ~ N(1,70; 0,18) limitada a [1,30; 2,30];
 *       carboplatina pela fórmula de Calvert, AUC 5, com taxa de filtração ~ N(90; 25) limitada a [30; 125].</li>
 *   <li>Horário: cada protocolo tem um horário sorteado entre 7h e 18h45, de 15 em 15 min, o mesmo em todas as
 *       aplicações. Estabilidade após a abertura (h): tabela da farmácia (17/11/2026). Só o
 *       modelo de Silva usa os dois.</li>
 * </ul>
 */
class SimulacaoExperimentosTest {

    private static final long SEMENTE = 2026L;
    private static final Path SAIDA = Path.of("target", "experimentos");

    // ---------------------------------------------------------------- medicamentos e frascos (tabela da farmácia)
    private enum Med {
        PACLITAXEL(27, new Apresentacao(300, 79.89, 1000)),
        CARBOPLATINA(8, new Apresentacao(450, 208.13, 1000)),
        CICLOFOSFAMIDA(24, new Apresentacao(1000, 108.00, 1000)),
        DOXORRUBICINA(48, new Apresentacao(50, 41.70, 1000)),
        METOTREXATO(48, new Apresentacao(50, 16.02, 1000), new Apresentacao(1000, 56.40, 1000));

        final List<Apresentacao> tipos;
        final Catalogo catalogo;
        final UUID id = UUID.nameUUIDFromBytes(name().getBytes(StandardCharsets.UTF_8));

        Med(double estabilidadeHoras, Apresentacao... tipos) {
            this.tipos = List.of(tipos);
            this.catalogo = new Catalogo(this.tipos, estabilidadeHoras);
        }
    }

    /** Os modelos comparados: os dois, ou só o de -Dexperimentos.modelo. */
    private static List<ModeloFracionamento> modelos() {
        String so = System.getProperty("experimentos.modelo");
        List<ModeloFracionamento> m = Stream.<ModeloFracionamento>of(new ModeloGe(), new ModeloSilva())
                .filter(x -> so == null || x.nome().equals(so)).toList();
        m.forEach(x -> x.resolver(new Instancia(List.of(Dose.semHorario(100)), Med.PACLITAXEL.catalogo)));  // aquece
        return m;
    }

    /** Horário sorteado entre 07:00 e 18:45, de 15 em 15 minutos. */
    private static LocalTime horario(Random r) {
        return LocalTime.of(7, 0).plusMinutes(15L * r.nextInt(48));
    }

    /** {custo, frascos, volume} de uma combinação de frascos inteiros. */
    private static double[] somar(int[] n, List<Apresentacao> tipos) {
        double[] t = new double[3];
        for (int j = 0; j < n.length; j++) {
            t[0] += n[j] * tipos.get(j).custo();
            t[1] += n[j];
            t[2] += n[j] * tipos.get(j).volumeMg();
        }
        return t;
    }

    // ---------------------------------------------------------------- esquemas (calibrados pela Tabela 4 de Gê)
    /** parcela288 = administrações do esquema em 288 (Gê et al., 2023, Tabela 4). */
    private enum Esquema {
        CARBO_PACLI(21, 19, 23),   // carboplatina AUC 5 + paclitaxel 175 mg/m²: frequência da carboplatina
        TAX_W(7, 5, 16),           // paclitaxel 80 mg/m² semanal: o restante do paclitaxel (39 − 23)
        AC(21, 19, 13),            // doxorrubicina 60 + ciclofosfamida 600 mg/m²: frequência da ciclofosfamida
        DOXO(21, 19, 7),           // doxorrubicina 60 mg/m² em outros esquemas: o restante (20 − 13)
        MTX(7, 5, 2);              // metotrexato 40 mg/m² semanal

        final int intervalo;
        final int intervaloMinimo;
        final int parcela288;

        Esquema(int intervalo, int intervaloMinimo, int parcela288) {
            this.intervalo = intervalo;
            this.intervaloMinimo = intervaloMinimo;
            this.parcela288 = parcela288;
        }

        /** Aplicações esperadas por dia útil, para um volume total de preparos. */
        double porDia(int volume) {
            return volume * parcela288 / 288.0;
        }

        Map<Med, Double> doses(Random r) {
            double sc = limitar(1.70 + 0.18 * r.nextGaussian(), 1.30, 2.30);
            Map<Med, Double> d = new LinkedHashMap<>();
            switch (this) {
                case CARBO_PACLI -> {
                    double tfg = limitar(90 + 25 * r.nextGaussian(), 30, 125);
                    d.put(Med.CARBOPLATINA, (double) Math.round(5 * (tfg + 25)));
                    d.put(Med.PACLITAXEL, (double) Math.round(175 * sc));
                }
                case TAX_W -> d.put(Med.PACLITAXEL, (double) Math.round(80 * sc));
                case AC -> {
                    d.put(Med.DOXORRUBICINA, (double) Math.round(60 * sc));
                    d.put(Med.CICLOFOSFAMIDA, (double) Math.round(600 * sc));
                }
                case DOXO -> d.put(Med.DOXORRUBICINA, (double) Math.round(60 * sc));
                case MTX -> d.put(Med.METOTREXATO, (double) Math.round(40 * sc));
                default -> throw new IllegalStateException();
            }
            return d;
        }
    }

    // ================================================================ E1 e E3: plano do dia e tempo do solver
    @Test
    void planoDoDia() throws IOException {
        assumeTrue(Boolean.getBoolean("experimentos"), "experimentos desligados (use -Dexperimentos=true)");
        Files.createDirectories(SAIDA);
        List<ModeloFracionamento> modelos = modelos();
        try (PrintWriter csv = new PrintWriter(Files.newBufferedWriter(SAIDA.resolve("e1_plano_do_dia.csv")))) {
            csv.println("modelo,volume,dia,medicamento,pacientes,dose_total_mg,sem_custo,sem_frascos,sem_sobra_mg,"
                    + "seq_custo,seq_frascos,seq_sobra_mg,oti_custo,oti_frascos,oti_sobra_mg,oti_otima,oti_ms");
            for (int volume : new int[] {70, 135, 150}) {
                Random r = new Random(SEMENTE + volume);
                for (int dia = 1; dia <= 30; dia++) {
                    Map<Med, List<Dose>> doses = new LinkedHashMap<>();
                    for (Esquema e : Esquema.values()) {
                        int n = poisson(e.porDia(volume), r);
                        for (int k = 0; k < n; k++) {
                            LocalTime h = horario(r);
                            e.doses(r).forEach((m, d) -> doses.computeIfAbsent(m, x -> new ArrayList<>()).add(new Dose(d, h)));
                        }
                    }
                    for (Med m : Med.values()) {
                        List<Dose> d = doses.getOrDefault(m, List.of());
                        if (d.isEmpty()) {
                            continue;
                        }
                        double total = d.stream().mapToDouble(Dose::doseMg).sum();
                        // sem compartilhamento (linha de base): cada paciente com a combinação mais barata só para ele
                        double[] sem = new double[3];
                        for (Dose di : d) {
                            double[] c = somar(LinhaDeBase.combinacao(di.doseMg(), m.tipos), m.tipos);
                            for (int k = 0; k < 3; k++) {
                                sem[k] += c[k];
                            }
                        }
                        // compartilhamento sequencial: a combinação de menor custo para a soma das doses do dia, com a
                        // sobra passada de um preparo ao seguinte (o farmacêutico que conhece a dose total do dia)
                        double[] seq = somar(LinhaDeBase.combinacao(total, m.tipos), m.tipos);
                        for (ModeloFracionamento modelo : modelos) {
                            long t0 = System.nanoTime();
                            Plano o = modelo.resolver(new Instancia(d, m.catalogo));
                            double ms = (System.nanoTime() - t0) / 1e6;
                            csv.printf(Locale.ROOT, "%s,%d,%d,%s,%d,%.0f,%.2f,%.0f,%.0f,%.2f,%.0f,%.0f,%.2f,%d,%.0f,%b,%.2f%n",
                                    modelo.nome(), volume, dia, m, d.size(), total, sem[0], sem[1], sem[2] - total,
                                    seq[0], seq[1], seq[2] - total, o.custoTotal(), o.abertos().size(), o.sobraMg(),
                                    o.otimo(), ms);
                        }
                    }
                }
            }
        }
    }

    // ================================================================ E2: agenda
    @Test
    void agenda() throws IOException {
        assumeTrue(Boolean.getBoolean("experimentos"), "experimentos desligados (use -Dexperimentos=true)");
        Files.createDirectories(SAIDA);
        List<ModeloFracionamento> modelos = modelos();
        LocalDate segunda = LocalDate.of(2027, 3, 1);  // semana planejada: 01 a 05/03/2027
        LocalDate sexta = segunda.plusDays(4);
        int volume = Integer.getInteger("experimentos.volume", 135);
        int sementes = Integer.getInteger("experimentos.sementes", 30);
        try (PrintWriter csv = new PrintWriter(Files.newBufferedWriter(SAIDA.resolve("e2_agenda.csv")))) {
            csv.println("modelo,volume,semente,janela,aplicacoes_semana,sugestoes,ms_planejador,ganho_estimado_agenda,nao_apto,"
                    + "aceite,aceitas,custo_base_previsto,custo_previsto,ganho_previsto,custo_base_realizado,custo_realizado,"
                    + "ganho_realizado,frascos_base_realizado,frascos_realizado");
            for (int s = 0; s < sementes; s++) {
                List<AplicacaoPlanejada> base = gerarAgenda(volume, new Random(SEMENTE * 31 + s), segunda);
                for (int janela : new int[] {1, 2}) {
                    // A agenda planeja uma vez, sem modelo (estimativa própria); cada modelo só mede o resultado.
                    List<AplicacaoPlanejada> apl = comJanela(base, janela, segunda, sexta);
                    long t0 = System.nanoTime();
                    List<Sugestao> sug = PlanejadorAgenda.planejar(apl, Map.of(), catalogos(), segunda, sexta,
                            segunda.minusDays(1), fimDeSemanaFechado(segunda.minusDays(30), sexta.plusDays(30)));
                    double ms = (System.nanoTime() - t0) / 1e6;
                    double estimado = sug.stream().mapToDouble(Sugestao::ganho).sum();
                    Map<UUID, LocalDate> movidas = new HashMap<>();
                    sug.forEach(x -> movidas.put(x.aplicacaoId(), x.destino()));
                    long naSemana = apl.stream().filter(a -> !a.data().isBefore(segunda) && !a.data().isAfter(sexta)).count();
                    for (ModeloFracionamento modelo : modelos) {
                        double baseP = custoSemana(modelo, apl, Map.of(), Set.of(), segunda, sexta)[0];
                        double comP = custoSemana(modelo, apl, movidas, Set.of(), segunda, sexta)[0];
                        for (double naoApto : new double[] {0.0, 0.10, 0.20}) {
                            for (double aceite : new double[] {1.0, 0.5}) {
                                // Números aleatórios comuns: os mesmos não aptos em todas as janelas e taxas de aceite da
                                // semana (gerador por semana e taxa), e os aceites com um gerador próprio.
                                Random rInaptos = new Random(SEMENTE * 97 + s * 1000L + Math.round(naoApto * 100));
                                Set<UUID> inaptos = new HashSet<>();
                                for (AplicacaoPlanejada a : base) {
                                    if (rInaptos.nextDouble() < naoApto) {
                                        inaptos.add(a.id());
                                    }
                                }
                                Random rAceite = new Random(SEMENTE * 89 + s * 1000L + Math.round(aceite * 100));
                                Map<UUID, LocalDate> aceitas = new HashMap<>();
                                for (Sugestao x : sug) {
                                    if (rAceite.nextDouble() < aceite) {
                                        aceitas.put(x.aplicacaoId(), x.destino());
                                    }
                                }
                                double[] baseR = custoSemana(modelo, apl, Map.of(), inaptos, segunda, sexta);
                                double[] comR = custoSemana(modelo, apl, aceitas, inaptos, segunda, sexta);
                                csv.printf(Locale.ROOT, "%s,%d,%d,%d,%d,%d,%.0f,%.2f,%.2f,%.1f,%d,%.2f,%.2f,%.2f,%.2f,%.2f,%.2f,%.0f,%.0f%n",
                                        modelo.nome(), volume, s, janela, naSemana, sug.size(), ms, estimado, naoApto, aceite,
                                        aceitas.size(), baseP, comP, baseP - comP, baseR[0], comR[0], baseR[0] - comR[0],
                                        baseR[1], comR[1]);
                            }
                        }
                    }
                    csv.flush();
                }
            }
        }
    }

    // ================================================================ seed do banco (perfil dev) com uma semana simulada
    /**
     * Gera {@code src/main/resources/db/seed/afterMigrate__seed_sintetico_simulacao.sql}: uma semana (12 a 16/04/2027) com
     * o volume típico de 135 preparos por dia, pelo mesmo gerador da simulação, para testar a API e o front com volume
     * realista. Roda só com {@code -Dexperimentos.seed=true}; o SQL gerado é versionado.
     */
    @Test
    void gerarSeedDaSimulacao() throws IOException {
        assumeTrue(Boolean.getBoolean("experimentos.seed"), "geração do seed desligada (use -Dexperimentos.seed=true)");
        LocalDate segunda = LocalDate.of(2027, 4, 12);
        LocalDate sexta = segunda.plusDays(4);
        LocalDate de = segunda.minusWeeks(4);
        LocalDate ate = segunda.plusWeeks(4).plusDays(4);
        Random r = new Random(SEMENTE * 13);
        Map<Med, String> nome = Map.of(Med.PACLITAXEL, "Paclitaxel", Med.CARBOPLATINA, "Carboplatina",
                Med.CICLOFOSFAMIDA, "Ciclofosfamida", Med.DOXORRUBICINA, "Doxorrubicina", Med.METOTREXATO, "Metotrexato");
        Map<Esquema, String> subtipo = Map.of(Esquema.CARBO_PACLI, "CARBO-PACLI", Esquema.TAX_W, "TAX W", Esquema.AC, "AC",
                Esquema.DOXO, "DOXORRUBICINA", Esquema.MTX, "MTX");
        List<String> protocolos = new ArrayList<>(), medicamentos = new ArrayList<>(), aplicacoes = new ArrayList<>();
        int seq = 1001;
        int naSemana = 0;
        for (Esquema e : Esquema.values()) {
            List<LocalDate> diasDoCiclo = new ArrayList<>();
            for (LocalDate d = segunda; diasDoCiclo.size() < e.intervalo * 5 / 7; d = d.plusDays(1)) {
                if (util(d)) {
                    diasDoCiclo.add(d);
                }
            }
            for (LocalDate dia : diasDoCiclo) {
                int n = poisson(e.porDia(135), r);
                for (int k = 0; k < n; k++) {
                    String codigo = String.format("PTC2027-%06d", seq++);
                    LocalDate primeira = dia;
                    while (!primeira.minusDays(e.intervalo).isBefore(de)) {
                        primeira = primeira.minusDays(e.intervalo);
                    }
                    int numero = 0;
                    for (LocalDate d = primeira; !d.isAfter(ate); d = d.plusDays(e.intervalo)) {
                        numero++;
                        boolean semana = !d.isBefore(segunda) && !d.isAfter(sexta);
                        naSemana += semana ? 1 : 0;
                        int janela = semana ? 1 : 0;
                        aplicacoes.add(String.format("('%s', %d, '%s', %d, %d)", codigo, numero, d, janela, janela));
                    }
                    protocolos.add(String.format("('%s', '%s', 'Simulação', DATE '%s', %d, %d, %d)",
                            codigo, subtipo.get(e), primeira, numero, e.intervalo, e.intervaloMinimo));
                    e.doses(r).forEach((m, v) -> medicamentos.add(String.format(Locale.ROOT, "('%s', '%s', %.0f)", codigo, nome.get(m), v)));
                }
            }
        }
        Path destino = Path.of("src", "main", "resources", "db", "seed", "afterMigrate__seed_sintetico_simulacao.sql");
        try (PrintWriter sql = new PrintWriter(Files.newBufferedWriter(destino, StandardCharsets.UTF_8))) {
            sql.println("-- =====================================================================");
            sql.println("-- agenda-oncologica-api - seed da SIMULAÇÃO (só profile dev; roda depois de afterMigrate__seed_sintetico.sql)");
            sql.println("-- GERADO por SimulacaoExperimentosTest#gerarSeedDaSimulacao (semente fixa): não editar à mão.");
            sql.println("-- Uma semana com o volume típico da LMECC (135 preparos por dia útil, informado pela farmácia),");
            sql.println("-- de 12 a 16/04/2027, com aplicações de 4 semanas antes a 4 depois (vizinhas para a agenda).");
            sql.println("-- Parcela por medicamento: Gê et al. (2023, Tabela 4). Doses FICTÍCIAS (dose/m² × superfície sorteada;");
            sql.println("-- carboplatina por Calvert, AUC 5). Só a semana de 12 a 16/04 tem prescrições (APTO) e janela de ±1 dia.");
            sql.printf("-- %d protocolos, %d aplicações, %d delas na semana.%n", protocolos.size(), aplicacoes.size(), naSemana);
            sql.println("-- Idempotente: só insere o que falta.");
            sql.println("-- =====================================================================");
            sql.println();
            sql.println("-- O estoque fictício do seed base não cobre um dia com esse volume: sobe para 200 frascos (nunca reduz).");
            sql.println("UPDATE apresentacao_frasco SET quantidade_estoque = 200 WHERE quantidade_estoque < 200;");
            sql.println();
            sql.println("INSERT INTO protocolo_paciente (codigo_protocolo, medicacao_subtipo, grupo, data_inicio, ciclos,");
            sql.println("                                dias_intervalo, intervalo_minimo_dias)");
            sql.println("VALUES");
            sql.println("    " + String.join(",\n    ", protocolos));
            sql.println("ON CONFLICT (codigo_protocolo) DO NOTHING;");
            sql.println();
            sql.println("INSERT INTO protocolo_medicamento (protocolo_id, medicamento_id, dose_mg, via, dias_aplicacao)");
            sql.println("SELECT p.id, m.id, v.dose, 'IV', 'D1'");
            sql.println("FROM (VALUES");
            sql.println("    " + String.join(",\n    ", medicamentos));
            sql.println(") AS v(codigo, nome, dose)");
            sql.println("JOIN protocolo_paciente p ON p.codigo_protocolo = v.codigo");
            sql.println("JOIN medicamento m ON m.nome = v.nome");
            sql.println("ON CONFLICT (protocolo_id, medicamento_id) DO NOTHING;");
            sql.println();
            sql.println("INSERT INTO aplicacao (protocolo_id, numero, ciclo_numero, dia_ciclo, data_prevista, data_agendada,");
            sql.println("                       dias_antes, dias_depois, status)");
            sql.println("SELECT p.id, v.numero, v.numero, 1, v.data::date, v.data::date, v.antes, v.depois, 'AGENDADA'");
            sql.println("FROM (VALUES");
            sql.println("    " + String.join(",\n    ", aplicacoes));
            sql.println(") AS v(codigo, numero, data, antes, depois)");
            sql.println("JOIN protocolo_paciente p ON p.codigo_protocolo = v.codigo");
            sql.println("ON CONFLICT DO NOTHING;");
            sql.println();
            sql.println("-- Prescrições da semana: uma linha por quimioterápico, com o mesmo código (PTC2027-001001 → PRE2027-001001).");
            sql.println("INSERT INTO prescricao (codigo_prescricao, medicamento_id, dose_mg, status, data_prescricao, aplicacao_id)");
            sql.println("SELECT 'PRE2027-' || right(p.codigo_protocolo, 6), pm.medicamento_id, pm.dose_mg, 'APTO', a.data_prevista, a.id");
            sql.println("FROM aplicacao a");
            sql.println("JOIN protocolo_paciente p ON p.id = a.protocolo_id");
            sql.println("JOIN protocolo_medicamento pm ON pm.protocolo_id = p.id");
            sql.printf("WHERE p.codigo_protocolo BETWEEN 'PTC2027-001001' AND 'PTC2027-%06d'%n", seq - 1);
            sql.printf("  AND a.data_prevista BETWEEN DATE '%s' AND DATE '%s'%n", segunda, sexta);
            sql.println("ON CONFLICT DO NOTHING;");
            sql.println();
            sql.println("-- Horário previsto, como no seed base: um por protocolo, tirado do código (07:00 a 18:45, de 15 em 15 min).");
            sql.println("UPDATE aplicacao a");
            sql.println("SET horario_previsto = TIME '07:00' + (abs(hashtext(p.codigo_protocolo)) % 48) * INTERVAL '15 minutes'");
            sql.println("FROM protocolo_paciente p");
            sql.println("WHERE p.id = a.protocolo_id AND a.horario_previsto IS NULL;");
        }
    }

    /** Protocolos com início sorteado e aplicações a cada intervalo, de 4 semanas antes a 4 depois da semana planejada. */
    private static List<AplicacaoPlanejada> gerarAgenda(int volume, Random r, LocalDate segunda) {
        List<AplicacaoPlanejada> out = new ArrayList<>();
        LocalDate de = segunda.minusWeeks(4);
        LocalDate ate = segunda.plusWeeks(4);
        int seq = 0;
        for (Esquema e : Esquema.values()) {
            // dias úteis de um ciclo: cada um recebe Poisson(λ) protocolos que passam por ele
            List<LocalDate> diasDoCiclo = new ArrayList<>();
            for (LocalDate d = segunda; diasDoCiclo.size() < e.intervalo * 5 / 7; d = d.plusDays(1)) {
                if (util(d)) {
                    diasDoCiclo.add(d);
                }
            }
            for (LocalDate dia : diasDoCiclo) {
                int n = poisson(e.porDia(volume), r);
                for (int k = 0; k < n; k++) {
                    LocalTime h = horario(r);
                    Map<UUID, Double> doses = new LinkedHashMap<>();
                    e.doses(r).forEach((m, v) -> doses.put(m.id, v));
                    UUID protocolo = UUID.nameUUIDFromBytes(("p" + seq).getBytes(StandardCharsets.UTF_8));
                    String codigo = String.format("SIM-%05d", seq++);
                    LocalDate primeira = dia;
                    while (!primeira.minusDays(e.intervalo).isBefore(de)) {
                        primeira = primeira.minusDays(e.intervalo);
                    }
                    int numero = 1;
                    for (LocalDate d = primeira; !d.isAfter(ate); d = d.plusDays(e.intervalo)) {
                        UUID id = UUID.nameUUIDFromBytes((codigo + "#" + numero).getBytes(StandardCharsets.UTF_8));
                        out.add(new AplicacaoPlanejada(id, protocolo, codigo, numero++, doses, d, d, d, e.intervaloMinimo, false, h));
                    }
                }
            }
        }
        return out;
    }

    /** Só as aplicações da semana planejada se movem, dentro de ±janela dias. */
    private static List<AplicacaoPlanejada> comJanela(List<AplicacaoPlanejada> base, int janela, LocalDate seg, LocalDate sex) {
        List<AplicacaoPlanejada> out = new ArrayList<>(base.size());
        for (AplicacaoPlanejada a : base) {
            boolean naSemana = !a.data().isBefore(seg) && !a.data().isAfter(sex);
            out.add(new AplicacaoPlanejada(a.id(), a.protocoloId(), a.codigoProtocolo(), a.numero(), a.doses(), a.data(),
                    naSemana ? a.data().minusDays(janela) : a.data(), naSemana ? a.data().plusDays(janela) : a.data(),
                    a.intervaloMinimoDias(), naSemana, a.horario()));
        }
        return out;
    }

    /** Custo e frascos da semana: soma do ótimo de cada medicamento em cada dia útil. */
    private static double[] custoSemana(ModeloFracionamento modelo, List<AplicacaoPlanejada> apl, Map<UUID, LocalDate> movidas,
                                        Set<UUID> inaptos, LocalDate seg, LocalDate sex) {
        Map<LocalDate, Map<UUID, List<Dose>>> porDia = new HashMap<>();
        for (AplicacaoPlanejada a : apl) {
            if (inaptos.contains(a.id())) {
                continue;
            }
            LocalDate d = movidas.getOrDefault(a.id(), a.data());
            if (d.isBefore(seg) || d.isAfter(sex)) {
                continue;  // fins de semana estão fechados: nenhum movimento sai da semana útil
            }
            a.doses().forEach((m, v) -> porDia.computeIfAbsent(d, x -> new HashMap<>()).computeIfAbsent(m, x -> new ArrayList<>())
                    .add(new Dose(v, a.horario())));
        }
        double custo = 0, frascos = 0;
        for (Map<UUID, List<Dose>> dia : porDia.values()) {
            for (Map.Entry<UUID, List<Dose>> e : dia.entrySet()) {
                Plano s = modelo.resolver(new Instancia(e.getValue(), catalogos().get(e.getKey())));
                custo += s.custoTotal();
                frascos += s.abertos().size();
            }
        }
        return new double[] {custo, frascos};
    }

    private static Map<UUID, Catalogo> catalogos() {
        Map<UUID, Catalogo> t = new HashMap<>();
        for (Med m : Med.values()) {
            t.put(m.id, m.catalogo);
        }
        return t;
    }

    private static Map<UUID, Set<LocalDate>> fimDeSemanaFechado(LocalDate de, LocalDate ate) {
        Set<LocalDate> fds = new HashSet<>();
        for (LocalDate d = de; !d.isAfter(ate); d = d.plusDays(1)) {
            if (!util(d)) {
                fds.add(d);
            }
        }
        Map<UUID, Set<LocalDate>> m = new HashMap<>();
        for (Med med : Med.values()) {
            m.put(med.id, fds);
        }
        return m;
    }

    private static boolean util(LocalDate d) {
        return d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY;
    }

    private static int poisson(double lambda, Random r) {
        double l = Math.exp(-lambda), p = 1;
        int k = 0;
        do {
            k++;
            p *= r.nextDouble();
        } while (p > l);
        return k - 1;
    }

    private static double limitar(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }
}
