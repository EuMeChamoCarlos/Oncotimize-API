package br.edu.ufersa.pw.oncotimize.application.usecases.agenda;

import br.edu.ufersa.pw.oncotimize.domain.agenda.SugestaoRemarcacao;
import br.edu.ufersa.pw.oncotimize.domain.agenda.SugestaoRemarcacaoRepository;
import br.edu.ufersa.pw.oncotimize.domain.exception.PeriodoInvalidoException;
import br.edu.ufersa.pw.oncotimize.domain.exception.RecursoNaoEncontradoException;
import br.edu.ufersa.pw.oncotimize.domain.frascos.FrascosRepository;
import br.edu.ufersa.pw.oncotimize.domain.medicamento.Medicamento;
import br.edu.ufersa.pw.oncotimize.domain.medicamento.MedicamentoRepository;
import br.edu.ufersa.pw.oncotimize.domain.otimizacao.OtimizacaoRepository;
import br.edu.ufersa.pw.oncotimize.domain.otimizacao.StatusOtimizacao;
import br.edu.ufersa.pw.oncotimize.domain.prescricao.Prescricao;
import br.edu.ufersa.pw.oncotimize.domain.prescricao.PrescricaoRepository;
import br.edu.ufersa.pw.oncotimize.domain.prescricao.StatusPrescricao;
import br.edu.ufersa.pw.oncotimize.domain.protocolo.Aplicacao;
import br.edu.ufersa.pw.oncotimize.domain.protocolo.ProtocoloMedicamento;
import br.edu.ufersa.pw.oncotimize.domain.protocolo.ProtocoloPaciente;
import br.edu.ufersa.pw.oncotimize.domain.protocolo.ProtocoloPacienteRepository;
import br.edu.ufersa.pw.oncotimize.domain.protocolo.StatusAplicacao;
import br.edu.ufersa.pw.oncotimize.domain.services.PlanejadorAgenda;
import br.edu.ufersa.pw.oncotimize.domain.services.PlanejadorAgenda.AplicacaoPlanejada;
import br.edu.ufersa.pw.oncotimize.domain.services.PlanejadorAgenda.Sugestao;
import br.edu.ufersa.pw.oncotimize.domain.services.fracionamento.ModeloFracionamento;
import br.edu.ufersa.pw.oncotimize.domain.services.fracionamento.ModeloFracionamento.Apresentacao;
import br.edu.ufersa.pw.oncotimize.domain.services.fracionamento.ModeloFracionamento.Catalogo;
import br.edu.ufersa.pw.oncotimize.domain.services.fracionamento.ModeloFracionamento.Dose;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Caso de uso: prévia da agenda (só leitura). Monta o cenário do banco e roda o planejador sem gravar nada;
 * {@link GerarSugestoesUseCase} grava as sugestões para decisão.
 *
 * <p>O medicamento (ou todos, se omitido) escolhe quais aplicações podem se mover; a aplicação se move inteira, e o ganho conta
 * todos os quimioterápicos intravenosos dela. Para isso entram também os outros pacientes desses
 * medicamentos no período. Dose de cada medicamento: a da linha da prescrição do dia agendado, se houver;
 * senão, a do protocolo. Prescrição NAO_APTO do dia agendado tira a aplicação do custo e da remarcação.
 * Legado (sem aplicação) é demanda fixa. Nada se move de ou para um dia anterior a hoje.
 */
@Service
public class PreverSugestoesUseCase {

    /** Limita o tempo do solver: cada dia candidato é uma instância do modelo. */
    public static final int MAX_DIAS = 62;

    public record Previa(UUID medicamentoId, LocalDate inicio, LocalDate fim, List<Sugestao> sugestoes, long tempoMs) {}

    /** Tudo que o planejador precisa: aplicações (móveis = AGENDADA e com dose), demanda fixa, frascos e dias fechados. */
    public record Cenario(List<AplicacaoPlanejada> aplicacoes, Map<UUID, Map<LocalDate, List<Dose>>> dosesFixas,
                          Map<UUID, Catalogo> tipos, Map<UUID, Set<LocalDate>> diasFechados) {}

    private final MedicamentoRepository medicamentoRepository;
    private final ProtocoloPacienteRepository protocoloRepository;
    private final PrescricaoRepository prescricaoRepository;
    private final FrascosRepository frascosRepository;
    private final OtimizacaoRepository otimizacaoRepository;
    private final SugestaoRemarcacaoRepository sugestaoRepository;
    private final ModeloFracionamento modelo;

    public PreverSugestoesUseCase(
            MedicamentoRepository medicamentoRepository,
            ProtocoloPacienteRepository protocoloRepository,
            PrescricaoRepository prescricaoRepository,
            FrascosRepository frascosRepository,
            OtimizacaoRepository otimizacaoRepository,
            SugestaoRemarcacaoRepository sugestaoRepository,
            ModeloFracionamento modelo) {
        this.medicamentoRepository = medicamentoRepository;
        this.protocoloRepository = protocoloRepository;
        this.prescricaoRepository = prescricaoRepository;
        this.frascosRepository = frascosRepository;
        this.otimizacaoRepository = otimizacaoRepository;
        this.sugestaoRepository = sugestaoRepository;
        this.modelo = modelo;
    }

    /** O modelo ativo, que mede o custo de cada dia para a agenda. */
    public ModeloFracionamento modelo() {
        return modelo;
    }

    /** medicamentoId nulo = todos os medicamentos, num só planejamento (a aplicação do AC não é avaliada duas vezes). */
    @Transactional(readOnly = true)
    public Previa executar(UUID medicamentoId, LocalDate inicio, LocalDate fim) {
        if (fim.isBefore(inicio) || ChronoUnit.DAYS.between(inicio, fim) >= MAX_DIAS) {
            throw new PeriodoInvalidoException(inicio, fim, "fim deve ser >= início e o período ter até " + MAX_DIAS + " dias");
        }
        if (medicamentoId != null && !medicamentoRepository.existsById(medicamentoId)) {
            throw new RecursoNaoEncontradoException("Medicamento", medicamentoId);
        }

        Set<UUID> medicamentos = medicamentoId != null ? Set.of(medicamentoId)
                : medicamentoRepository.findAll().stream().map(m -> m.getId()).collect(Collectors.toSet());
        Cenario cenario = montarCenario(medicamentos, inicio, fim);
        // Com medicamento: só se movem as aplicações que o têm; as outras entram como demanda dos seus dias.
        List<AplicacaoPlanejada> aplicacoes = cenario.aplicacoes().stream()
                .map(a -> new AplicacaoPlanejada(a.id(), a.protocoloId(), a.codigoProtocolo(), a.numero(), a.doses(),
                        a.data(), a.inicioJanela(), a.fimJanela(), a.intervaloMinimoDias(),
                        a.movivel() && (medicamentoId == null || a.doses().containsKey(medicamentoId)), a.horario()))
                .toList();

        long t0 = System.nanoTime();
        List<Sugestao> sugestoes = PlanejadorAgenda.planejar(modelo, aplicacoes, cenario.dosesFixas(), cenario.tipos(),
                inicio, fim, LocalDate.now(), cenario.diasFechados());
        long tempoMs = (System.nanoTime() - t0) / 1_000_000;
        return new Previa(medicamentoId, inicio, fim, sugestoes, tempoMs);
    }

    /**
     * Cenário dos medicamentos pedidos e dos outros intravenosos dos mesmos protocolos (no AC, os dois), com
     * todas as aplicações desses protocolos que têm alguma data no período.
     */
    @Transactional(readOnly = true)
    public Cenario montarCenario(Set<UUID> medicamentosIniciais, LocalDate inicio, LocalDate fim) {
        Set<UUID> medicamentos = new LinkedHashSet<>(medicamentosIniciais);
        for (UUID med : medicamentosIniciais) {
            protocoloRepository.buscarComAplicacaoNoPeriodo(med, inicio, fim).forEach(p -> p.getMedicamentos().stream()
                    .filter(PreverSugestoesUseCase::intravenoso)
                    .forEach(m -> medicamentos.add(m.getMedicamento().getId())));
        }

        Map<UUID, ProtocoloPaciente> protocolos = new LinkedHashMap<>();
        for (UUID med : medicamentos) {
            protocoloRepository.buscarComAplicacaoNoPeriodo(med, inicio, fim).forEach(p -> protocolos.putIfAbsent(p.getId(), p));
        }

        List<UUID> aplicacaoIds = protocolos.values().stream()
                .flatMap(p -> p.getAplicacoes().stream()).map(Aplicacao::getId).toList();
        Map<UUID, List<Prescricao>> linhasPorAplicacao = aplicacaoIds.isEmpty() ? Map.of()
                : prescricaoRepository.findByAplicacaoIdIn(aplicacaoIds).stream()
                        .collect(Collectors.groupingBy(p -> p.getAplicacao().getId()));
        // Retorno de não apto aceito: a data veio de uma decisão médica (data mínima), que a aplicação não guarda.
        // A agenda não a move mais (podia devolver o paciente ao dia em que estava inapto); ela segue como demanda.
        Set<UUID> voltaDeNaoApto = aplicacaoIds.isEmpty() ? Set.of()
                : new HashSet<>(sugestaoRepository.aplicacoesCom(aplicacaoIds,
                        SugestaoRemarcacao.Tipo.NAO_APTO, SugestaoRemarcacao.Status.ACEITA));

        List<AplicacaoPlanejada> aplicacoes = new ArrayList<>();
        for (ProtocoloPaciente protocolo : protocolos.values()) {
            for (Aplicacao a : protocolo.getAplicacoes()) {
                if (a.getStatus() == StatusAplicacao.CANCELADA) {
                    continue;
                }
                // Só a prescrição do dia agendado vale: o não apto remarcado volta com outra prescrição.
                List<Prescricao> linhas = linhasPorAplicacao.getOrDefault(a.getId(), List.of()).stream()
                        .filter(p -> p.getDataPrescricao().equals(a.getDataAgendada()))
                        .toList();
                boolean naoApto = linhas.stream().anyMatch(p -> p.getStatus() == StatusPrescricao.NAO_APTO);
                Map<UUID, Double> doses = naoApto ? Map.of() : doses(a, linhas, medicamentos);
                aplicacoes.add(new AplicacaoPlanejada(a.getId(), protocolo.getId(), protocolo.getCodigoProtocolo(),
                        a.getNumero(), doses, a.getDataAgendada(), a.inicioJanela(), a.fimJanela(),
                        protocolo.getIntervaloMinimoDias(),
                        a.getStatus() == StatusAplicacao.AGENDADA && !doses.isEmpty() && !voltaDeNaoApto.contains(a.getId()),
                        a.getHorarioPrevisto()));
            }
        }

        Map<UUID, Map<LocalDate, List<Dose>>> legado = new HashMap<>();
        Map<UUID, Catalogo> tipos = new HashMap<>();
        Map<UUID, Set<LocalDate>> fechados = new HashMap<>();
        for (UUID med : medicamentos) {
            legado.put(med, prescricaoRepository.buscarLegadoNoPeriodo(med, inicio, fim, StatusPrescricao.APTO).stream()
                    .collect(Collectors.groupingBy(Prescricao::getDataPrescricao,
                            Collectors.mapping(p -> Dose.semHorario(p.getDoseMg()), Collectors.toList()))));
            List<Apresentacao> apresentacoes = frascosRepository.findByMedicamentoId(med).stream()
                    .map(f -> new Apresentacao(f.getVolumeMg(), f.getCusto(), f.getQuantidadeEstoque()))
                    .toList();
            Double estabilidade = medicamentoRepository.findById(med).map(Medicamento::getEstabilidadeHoras).orElse(null);
            tipos.put(med, new Catalogo(apresentacoes, estabilidade));
            fechados.put(med, new HashSet<>(
                    otimizacaoRepository.buscarDiasNoPeriodo(med, inicio, fim, StatusOtimizacao.CONFIRMADA)));
        }
        return new Cenario(aplicacoes, legado, tipos, fechados);
    }

    /** mg de cada quimioterápico intravenoso do dia: a da linha da prescrição, se houver; senão, a do protocolo. */
    private static Map<UUID, Double> doses(Aplicacao a, List<Prescricao> linhas, Set<UUID> medicamentos) {
        Map<UUID, Double> doses = new HashMap<>();
        for (ProtocoloMedicamento item : a.medicamentosDoDia()) {
            UUID med = item.getMedicamento().getId();
            if (!intravenoso(item) || !medicamentos.contains(med)) {
                continue;
            }
            double dose = linhas.stream().filter(p -> p.getMedicamento().getId().equals(med))
                    .map(Prescricao::getDoseMg).findFirst().orElse(item.getDoseMg());
            doses.put(med, dose);
        }
        return doses;
    }

    /** O modelo de Gê trata só medicamentos intravenosos (no Tasy, via "IV - Intravenosa"). */
    static boolean intravenoso(ProtocoloMedicamento item) {
        return item.getVia().trim().toUpperCase().startsWith("IV");
    }
}
