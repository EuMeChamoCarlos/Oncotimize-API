package br.edu.ufersa.pw.oncotimize.domain.services;

import br.edu.ufersa.pw.oncotimize.domain.services.fracionamento.ModeloFracionamento;
import br.edu.ufersa.pw.oncotimize.domain.services.fracionamento.ModeloFracionamento.Catalogo;
import br.edu.ufersa.pw.oncotimize.domain.services.fracionamento.ModeloFracionamento.Dose;
import br.edu.ufersa.pw.oncotimize.domain.services.fracionamento.ModeloFracionamento.Instancia;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Agenda: heurística gulosa que sugere remarcar aplicações para dias em que dividam frascos com outras.
 * A aplicação se move inteira: no AC, doxorrubicina e ciclofosfamida mudam de data juntas, e o ganho é a
 * soma do ganho de cada medicamento, cada um com seus frascos e com os outros pacientes do dia. Mede o
 * custo com o {@link ModeloFracionamento} recebido (qualquer modelo serve: a heurística só compara custos) e só
 * simula: nenhuma data real muda aqui. Lógica pura.
 *
 * <p>Limitações conhecidas (documentar no artigo): estoque avaliado por dia, sem consumo entre dias do
 * período; busca local sem garantia de ótimo global; cada aplicação move no máximo uma vez.
 */
public final class PlanejadorAgenda {

    /**
     * Aplicação no cenário. doses: mg por medicamento no dia (vazio = não entra no custo, ex: NAO_APTO).
     * movivel = false: só serve de vizinha no intervalo mínimo ou como demanda fixa do dia.
     * Canceladas não entram no cenário. horario: horário previsto da aplicação (nulo = sem horário); remarcada,
     * ela mantém o mesmo horário no dia novo.
     */
    public record AplicacaoPlanejada(UUID id, UUID protocoloId, String codigoProtocolo, int numero,
                                     Map<UUID, Double> doses, LocalDate data, LocalDate inicioJanela,
                                     LocalDate fimJanela, int intervaloMinimoDias, boolean movivel, LocalTime horario) {

        Dose dose(UUID medicamento) {
            return new Dose(doses.get(medicamento), horario);
        }
    }

    public record Sugestao(UUID aplicacaoId, String codigoProtocolo, int numero,
                           LocalDate origem, LocalDate destino, double ganho) {}

    private record Chave(UUID medicamentoId, List<Dose> doses) {}

    private static final Comparator<Dose> ORDEM = Comparator.comparingDouble(Dose::doseMg)
            .thenComparing(Dose::horario, Comparator.nullsFirst(Comparator.naturalOrder()));
    private static final Catalogo SEM_FRASCOS = new Catalogo(List.of(), null);

    private static final double EPS = 1e-2;  // ganho mínimo: um centavo

    private PlanejadorAgenda() {}

    /**
     * @param dosesFixas   demanda que não se move, por medicamento e dia (ex: prescrições do legado)
     * @param modelo       modelo de otimização que mede o custo de cada dia
     * @param tipos        frascos (e estabilidade) de cada medicamento
     * @param hoje         nada se move de um dia passado nem para um dia passado
     * @param diasFechados dias com preparo já confirmado, por medicamento: nunca recebem paciente
     */
    public static List<Sugestao> planejar(ModeloFracionamento modelo, List<AplicacaoPlanejada> aplicacoes,
                                          Map<UUID, Map<LocalDate, List<Dose>>> dosesFixas,
                                          Map<UUID, Catalogo> tipos, LocalDate inicio, LocalDate fim,
                                          LocalDate hoje, Map<UUID, Set<LocalDate>> diasFechados) {
        Map<UUID, LocalDate> data = new HashMap<>();
        aplicacoes.forEach(a -> data.put(a.id(), a.data()));
        Map<Chave, Double> cache = new ConcurrentHashMap<>();
        Set<UUID> movidas = new HashSet<>();
        List<Sugestao> sugestoes = new ArrayList<>();
        LocalDate primeiroDia = max(inicio, hoje);

        // Ordem fixa: em empate de ganho vence a primeira (origem, protocolo, número, destino) → resultado reprodutível.
        List<AplicacaoPlanejada> candidatas = aplicacoes.stream()
                .filter(a -> a.movivel() && !a.doses().isEmpty())
                .sorted(Comparator.comparing(AplicacaoPlanejada::data)
                        .thenComparing(AplicacaoPlanejada::codigoProtocolo)
                        .thenComparingInt(AplicacaoPlanejada::numero))
                .toList();

        // ponytail: reavalia todos os movimentos a cada rodada (O(n² · janela)); incremental se o período crescer muito
        Map<UUID, AplicacaoPlanejada> porId = new HashMap<>();
        candidatas.forEach(a -> porId.put(a.id(), a));
        while (true) {
            List<Sugestao> movimentos = new ArrayList<>();
            for (AplicacaoPlanejada a : candidatas) {
                LocalDate origem = data.get(a.id());
                if (movidas.contains(a.id()) || origem.isBefore(primeiroDia) || origem.isAfter(fim)) {
                    continue;
                }
                LocalDate ate = min(a.fimJanela(), fim);
                for (LocalDate destino = max(a.inicioJanela(), primeiroDia); !destino.isAfter(ate); destino = destino.plusDays(1)) {
                    if (!destino.equals(origem) && !fechado(a, destino, diasFechados)
                            && respeitaIntervalo(a, destino, aplicacoes, data)) {
                        movimentos.add(new Sugestao(a.id(), a.codigoProtocolo(), a.numero(), origem, destino, 0));
                    }
                }
            }
            // Cada instância do modelo é independente: os ganhos da rodada saem em paralelo, na ordem dos movimentos,
            // e a escolha abaixo segue sequencial (o resultado não depende do paralelismo).
            List<Double> ganhos = movimentos.parallelStream().map(m -> {
                AplicacaoPlanejada a = porId.get(m.aplicacaoId());
                double ganho = 0;
                for (UUID med : a.doses().keySet()) {
                    Catalogo frascos = tipos.getOrDefault(med, SEM_FRASCOS);
                    List<Dose> naOrigem = doses(med, m.origem(), aplicacoes, data, dosesFixas);
                    List<Dose> origemSem = new ArrayList<>(naOrigem);
                    origemSem.remove(a.dose(med));
                    List<Dose> noDestino = doses(med, m.destino(), aplicacoes, data, dosesFixas);
                    List<Dose> destinoCom = new ArrayList<>(noDestino);
                    destinoCom.add(a.dose(med));
                    ganho += custo(modelo, med, naOrigem, frascos, cache) + custo(modelo, med, noDestino, frascos, cache)
                            - custo(modelo, med, origemSem, frascos, cache) - custo(modelo, med, destinoCom, frascos, cache);
                }
                return ganho;
            }).toList();
            Sugestao melhor = null;
            for (int i = 0; i < movimentos.size(); i++) {
                double ganho = ganhos.get(i);
                // Infinito/NaN = algum dia sem estoque para a demanda: movimento descartado.
                if (Double.isFinite(ganho) && ganho > EPS && (melhor == null || ganho > melhor.ganho() + EPS)) {
                    Sugestao m = movimentos.get(i);
                    melhor = new Sugestao(m.aplicacaoId(), m.codigoProtocolo(), m.numero(), m.origem(), m.destino(), ganho);
                }
            }
            if (melhor == null) {
                return sugestoes;
            }
            data.put(melhor.aplicacaoId(), melhor.destino());
            movidas.add(melhor.aplicacaoId());
            sugestoes.add(melhor);
        }
    }

    /**
     * Paciente não apto: entre de e ate, o dia em que a aplicação inteira custa menos somada aos outros pacientes
     * dos mesmos medicamentos. Sem janela (o critério é clínico); respeita intervalo mínimo, dias fechados e hoje.
     * Em empate, o mais cedo. ganho = custo da aplicação sozinha − custo marginal no dia escolhido.
     */
    public static Optional<Sugestao> melhorDia(ModeloFracionamento modelo, AplicacaoPlanejada alvo,
                                               List<AplicacaoPlanejada> outras,
                                               Map<UUID, Map<LocalDate, List<Dose>>> dosesFixas,
                                               Map<UUID, Catalogo> tipos, LocalDate de, LocalDate ate,
                                               LocalDate hoje, Map<UUID, Set<LocalDate>> diasFechados) {
        List<AplicacaoPlanejada> todas = new ArrayList<>(outras);
        todas.add(alvo);
        Map<UUID, LocalDate> data = new HashMap<>();
        todas.forEach(a -> data.put(a.id(), a.data()));
        Map<Chave, Double> cache = new HashMap<>();
        Sugestao melhor = null;
        double menorMarginal = Double.POSITIVE_INFINITY;
        for (LocalDate dia = max(de, hoje); !dia.isAfter(ate); dia = dia.plusDays(1)) {
            if (dia.equals(alvo.data()) || fechado(alvo, dia, diasFechados) || !respeitaIntervalo(alvo, dia, todas, data)) {
                continue;
            }
            double marginal = 0;
            double sozinha = 0;
            for (Map.Entry<UUID, Double> dose : alvo.doses().entrySet()) {
                UUID med = dose.getKey();
                Catalogo frascos = tipos.getOrDefault(med, SEM_FRASCOS);
                List<Dose> doDia = doses(med, dia, outras, data, dosesFixas);
                List<Dose> com = new ArrayList<>(doDia);
                com.add(alvo.dose(med));
                marginal += custo(modelo, med, com, frascos, cache) - custo(modelo, med, doDia, frascos, cache);
                sozinha += custo(modelo, med, List.of(alvo.dose(med)), frascos, cache);
            }
            if (Double.isFinite(marginal) && marginal < menorMarginal - EPS) {
                menorMarginal = marginal;
                melhor = new Sugestao(alvo.id(), alvo.codigoProtocolo(), alvo.numero(), alvo.data(), dia, sozinha - marginal);
            }
        }
        return Optional.ofNullable(melhor);
    }

    /** O destino está fechado se algum medicamento da aplicação já teve o preparo confirmado nesse dia. */
    private static boolean fechado(AplicacaoPlanejada a, LocalDate destino, Map<UUID, Set<LocalDate>> diasFechados) {
        return a.doses().keySet().stream().anyMatch(med -> diasFechados.getOrDefault(med, Set.of()).contains(destino));
    }

    /** Mesma regra de ProtocoloPaciente.reagendar, mas contra as datas já simuladas das vizinhas. */
    private static boolean respeitaIntervalo(AplicacaoPlanejada a, LocalDate destino,
                                             List<AplicacaoPlanejada> aplicacoes, Map<UUID, LocalDate> data) {
        List<AplicacaoPlanejada> doProtocolo = aplicacoes.stream().filter(v -> v.protocoloId().equals(a.protocoloId())).toList();
        Optional<AplicacaoPlanejada> anterior = doProtocolo.stream().filter(v -> v.numero() < a.numero())
                .max(Comparator.comparingInt(AplicacaoPlanejada::numero));
        Optional<AplicacaoPlanejada> seguinte = doProtocolo.stream().filter(v -> v.numero() > a.numero())
                .min(Comparator.comparingInt(AplicacaoPlanejada::numero));
        return anterior.map(v -> ChronoUnit.DAYS.between(data.get(v.id()), destino) >= a.intervaloMinimoDias()).orElse(true)
                && seguinte.map(v -> ChronoUnit.DAYS.between(destino, data.get(v.id())) >= a.intervaloMinimoDias()).orElse(true);
    }

    private static List<Dose> doses(UUID med, LocalDate dia, List<AplicacaoPlanejada> aplicacoes, Map<UUID, LocalDate> data,
                                    Map<UUID, Map<LocalDate, List<Dose>>> dosesFixas) {
        List<Dose> doses = new ArrayList<>(dosesFixas.getOrDefault(med, Map.of()).getOrDefault(dia, List.of()));
        for (AplicacaoPlanejada a : aplicacoes) {
            if (a.doses().containsKey(med) && dia.equals(data.get(a.id()))) {
                doses.add(a.dose(med));
            }
        }
        return doses;
    }

    /** Custo ótimo do medicamento no dia; dia sem estoque para a demanda vale infinito. Cache por conjunto de doses. */
    private static double custo(ModeloFracionamento modelo, UUID med, List<Dose> doses, Catalogo tipos,
                                Map<Chave, Double> cache) {
        if (doses.isEmpty()) {
            return 0;
        }
        Chave chave = new Chave(med, doses.stream().sorted(ORDEM).toList());
        Double conhecido = cache.get(chave);
        if (conhecido != null) {
            return conhecido;
        }
        double valor;
        try {
            valor = modelo.resolver(new Instancia(chave.doses(), tipos)).custoTotal();
        } catch (IllegalArgumentException | IllegalStateException semSolucao) {
            valor = Double.POSITIVE_INFINITY;
        }
        cache.put(chave, valor);
        return valor;
    }

    private static LocalDate max(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }
}
